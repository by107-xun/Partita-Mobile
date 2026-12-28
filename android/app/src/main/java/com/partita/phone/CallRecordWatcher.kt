package com.partita.phone

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.util.Log
import java.util.concurrent.ConcurrentHashMap

class CallRecordWatcher(
    private val ctx: Context,
    private val outbox: Outbox,
    private val onNew: () -> Unit,
) {
    companion object {
        private const val TAG = "Partita"
        private const val PREFS = "call_rec"
        private const val PERIODIC_SWEEP_MS = 2 * 60_000L
        private const val STABILITY_WAIT_MS = 3_000L
        private const val MIN_AUDIO_BYTES = 4 * 1024L
        private const val MAX_RETRY_PER_KEY = 4
        private const val PENDING_TIMEOUT_MS = 60_000L
        private const val MAX_SAF_SEEN = 500
        private const val HINT_TTL_MS = 30 * 60_000L

        private data class TimedHint(val channel: String, val contact: String, val atMs: Long)
        private val recentCallHints = ConcurrentHashMap<String, TimedHint>()

        fun enabled(ctx: Context): Boolean =
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("auto", false)

        fun setEnabled(ctx: Context, on: Boolean) {
            val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val ed = prefs.edit().putBoolean("auto", on)
            if (on && !prefs.contains("safSinceMs")) {
                ed.putLong("safSinceMs", System.currentTimeMillis())
            }
            ed.apply()
        }

        fun customTreeUri(ctx: Context): Uri? {
            val raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("treeUri", null)?.trim()
            return if (raw.isNullOrEmpty()) null else try { Uri.parse(raw) } catch (_: Exception) { null }
        }

        fun setCustomTreeUri(ctx: Context, uri: Uri?) {
            val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val ed = prefs.edit()
            if (uri == null) ed.remove("treeUri")
            else {
                ed.putString("treeUri", uri.toString())
                ed.putLong("safSinceMs", System.currentTimeMillis())
            }
            ed.apply()
        }

        fun customTreeLabel(ctx: Context): String {
            val uri = customTreeUri(ctx) ?: return ""
            val seg = uri.lastPathSegment ?: return "已选自定义目录"
            return seg.substringAfter(':', seg).ifEmpty { "已选自定义目录" }
        }

        fun permission(): String =
            if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE

        fun hasPermission(ctx: Context): Boolean =
            ctx.checkSelfPermission(permission()) == PackageManager.PERMISSION_GRANTED

        fun hasAnySourceReady(ctx: Context): Boolean =
            hasPermission(ctx) || customTreeUri(ctx) != null

        fun noteCallHintFromNotification(pkg: String, title: String, text: String, now: Long = System.currentTimeMillis()) {
            val hint = CallRecordFilter.extractCallHintFromNotification(pkg, title, text) ?: return
            val contact = hint.contact ?: return
            recentCallHints[hint.channel] = TimedHint(hint.channel, contact, now)
        }

        private fun lookupContactHint(channel: String, now: Long): String? {
            val h = recentCallHints[channel] ?: return null
            if (now - h.atMs > HINT_TTL_MS) {
                recentCallHints.remove(channel)
                return null
            }
            return h.contact
        }
    }

    private val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val thread = HandlerThread("call-rec").apply { start() }
    private val handler = Handler(thread.looper)
    private val mediaUri = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
    private var registered = false
    private val pendingSizes = HashMap<String, Pair<Long, Long>>()
    private val pendingFirstSeen = HashMap<String, Long>()
    private val retryCounts = HashMap<String, Int>()
    private val safSeen = LinkedHashSet<String>()

    private fun markSafSeen(key: String) {
        safSeen.add(key)
        while (safSeen.size > MAX_SAF_SEEN) {
            val it = safSeen.iterator()
            if (it.hasNext()) { it.next(); it.remove() } else break
        }
    }

    private fun pruneStalePending(now: Long) {
        if (pendingFirstSeen.size > 120) {
            val cutoff = now - 10 * 60_000L
            val it = pendingFirstSeen.entries.iterator()
            while (it.hasNext()) {
                val entry = it.next()
                if (entry.value < cutoff) {
                    pendingSizes.remove(entry.key)
                    retryCounts.remove(entry.key)
                    it.remove()
                }
            }
        }
    }

    private val observer = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean) = triggerSoon(2500L)
    }

    private val periodicSweep = object : Runnable {
        override fun run() {
            if (!registered && customTreeUri(ctx) == null) return
            if (enabled(ctx)) {
                try { scanOnce() } catch (e: Exception) { Log.w(TAG, "通话录音：巡检出错", e) }
            }
            handler.postDelayed(this, PERIODIC_SWEEP_MS)
        }
    }

    private val scan = Runnable {
        try { scanOnce() } catch (e: Exception) { Log.w(TAG, "通话录音：扫描出错", e) }
    }

    fun start() {
        if (!enabled(ctx)) {
            stop()
            return
        }
        if (!hasAnySourceReady(ctx)) {
            Log.i(TAG, "通话录音：尚未授予音频权限或录音目录")
            return
        }
        if (hasPermission(ctx)) {
            if (!prefs.contains("lastId")) prefs.edit().putLong("lastId", maxMediaId()).apply()
            if (!registered) {
                ctx.contentResolver.registerContentObserver(mediaUri, true, observer)
                registered = true
            }
        }
        if (!prefs.contains("safSinceMs")) prefs.edit().putLong("safSinceMs", System.currentTimeMillis()).apply()
        handler.removeCallbacks(periodicSweep)
        handler.postDelayed(periodicSweep, PERIODIC_SWEEP_MS)
        triggerSoon(1500L)
    }

    fun stop() {
        handler.removeCallbacks(periodicSweep)
        handler.removeCallbacks(scan)
        if (registered) {
            try { ctx.contentResolver.unregisterContentObserver(observer) } catch (_: Exception) { }
            registered = false
        }
    }

    fun release() {
        stop()
        thread.quitSafely()
    }

    fun triggerSoon(delayMs: Long = 3500L) {
        if (!enabled(ctx) || !hasAnySourceReady(ctx)) return
        handler.removeCallbacks(scan)
        handler.postDelayed(scan, delayMs)
    }

    private fun maxMediaId(): Long = try {
        ctx.contentResolver.query(mediaUri, arrayOf(MediaStore.Audio.Media._ID), null, null, "${MediaStore.Audio.Media._ID} DESC")?.use { c ->
            if (c.moveToFirst()) c.getLong(0) else 0L
        } ?: 0L
    } catch (_: Exception) { 0L }

    private fun isSizeStable(key: String, size: Long, now: Long): Boolean {
        if (size < MIN_AUDIO_BYTES) return false
        val prev = pendingSizes[key]
        if (prev == null || prev.first != size) {
            pendingSizes[key] = size to now
            return false
        }
        if (now - prev.second < STABILITY_WAIT_MS) return false
        pendingSizes.remove(key)
        return true
    }

    private fun scanOnce() {
        if (!enabled(ctx)) return
        val now = System.currentTimeMillis()
        var added = 0
        var needRetry = false

        if (hasPermission(ctx)) {
            val (a, r) = scanMediaStore(now)
            added += a
            if (r) needRetry = true
        }
        val tree = customTreeUri(ctx)
        if (tree != null) {
            val (a, r) = scanSafTree(tree, now)
            added += a
            if (r) needRetry = true
        }

        if (needRetry) triggerSoon(STABILITY_WAIT_MS + 500L)
        if (added > 0) {
            DebugLog.i("通话录音：新的 $added 段进了发件箱")
            onNew()
        }
    }

    private fun scanMediaStore(now: Long): Pair<Int, Boolean> {
        pruneStalePending(now)
        var last = prefs.getLong("lastId", maxMediaId())
        val skipAll = PhoneService.privacy
        val hasQCols = Build.VERSION.SDK_INT >= 29
        val cols = if (hasQCols) {
            arrayOf(
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.DISPLAY_NAME,
                MediaStore.Audio.Media.MIME_TYPE,
                MediaStore.Audio.Media.DATE_ADDED,
                MediaStore.Audio.Media.DATE_MODIFIED,
                MediaStore.Audio.Media.DURATION,
                MediaStore.Audio.Media.SIZE,
                MediaStore.Audio.Media.RELATIVE_PATH,
                MediaStore.Audio.Media.IS_PENDING,
            )
        } else {
            @Suppress("DEPRECATION")
            arrayOf(
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.DISPLAY_NAME,
                MediaStore.Audio.Media.MIME_TYPE,
                MediaStore.Audio.Media.DATE_ADDED,
                MediaStore.Audio.Media.DATE_MODIFIED,
                MediaStore.Audio.Media.DURATION,
                MediaStore.Audio.Media.SIZE,
                MediaStore.Audio.Media.DATA,
            )
        }
        var added = 0
        var shouldRetryLater = false
        ctx.contentResolver.query(
            mediaUri,
            cols,
            "${MediaStore.Audio.Media._ID} > ?",
            arrayOf(last.toString()),
            "${MediaStore.Audio.Media._ID} ASC",
        )?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val key = "ms:$id"
                val isPending = hasQCols && c.getInt(8) == 1
                if (isPending) {
                    val first = pendingFirstSeen.getOrPut(key) { now }
                    if (now - first < PENDING_TIMEOUT_MS) {
                        shouldRetryLater = true
                        break
                    }
                    pendingFirstSeen.remove(key)
                    pendingSizes.remove(key)
                    last = id
                    continue
                }
                val name = c.getString(1) ?: ""
                val mime = c.getString(2) ?: "audio/mp4"
                val dateAddedMs = c.getLong(3) * 1000L
                val dateModMs = c.getLong(4) * 1000L
                val durationMs = c.getLong(5).coerceAtLeast(0L)
                val size = c.getLong(6)
                val relPath = c.getString(7) ?: ""

                val channel = CallRecordFilter.classifyCallRecordPath(relPath, name, fromCustomTree = false)
                if (channel == null || skipAll) {
                    last = id
                    pendingFirstSeen.remove(key)
                    pendingSizes.remove(key)
                    retryCounts.remove(key)
                    continue
                }

                if (!isSizeStable(key, size, now)) {
                    val first = pendingFirstSeen.getOrPut(key) { now }
                    if (now - first < PENDING_TIMEOUT_MS) {
                        shouldRetryLater = true
                        break
                    }
                    pendingFirstSeen.remove(key)
                    pendingSizes.remove(key)
                    last = id
                    continue
                }
                pendingFirstSeen.remove(key)

                val endAt = if (dateModMs > 946_684_800_000L) dateModMs else if (dateAddedMs > 946_684_800_000L) dateAddedMs else now
                val startAt = if (durationMs in 1_000L..12 * 3600_000L) (endAt - durationMs).coerceAtLeast(1L) else endAt
                val hint = lookupContactHint(channel, now)
                val uploadName = CallRecordFilter.buildCallUploadName(channel, name, hint)
                val itemUri = ContentUris.withAppendedId(mediaUri, id)
                val input = try { ctx.contentResolver.openInputStream(itemUri) } catch (_: Exception) { null }
                val err = if (input == null) {
                    "读不出来"
                } else {
                    outbox.addFile(
                        kind = "audio",
                        name = uploadName,
                        mime = mime,
                        src = input,
                        at = startAt,
                        endAt = endAt,
                        origin = "call_record",
                        capturedAt = startAt,
                        timeBasis = "mediastore",
                    )
                }
                if (err == null) {
                    last = id
                    retryCounts.remove(key)
                    added++
                } else {
                    val attempts = (retryCounts[key] ?: 0) + 1
                    if (attempts < MAX_RETRY_PER_KEY && err == "读不出来") {
                        retryCounts[key] = attempts
                        shouldRetryLater = true
                        break
                    } else {
                        retryCounts.remove(key)
                        last = id
                        Log.w(TAG, "通话录音：一条未入队（$err）")
                    }
                }
            }
        }
        prefs.edit().putLong("lastId", last).apply()
        return added to shouldRetryLater
    }

    private fun scanSafTree(treeUri: Uri, now: Long): Pair<Int, Boolean> {
        val sinceMs = prefs.getLong("safSinceMs", now)
        val skipAll = PhoneService.privacy
        var added = 0
        var shouldRetryLater = false
        var newestDoneMs = sinceMs

        val rootDocId = try { DocumentsContract.getTreeDocumentId(treeUri) } catch (_: Exception) { return 0 to false }
        val dirs = ArrayDeque<Pair<String, String>>()
        dirs.add(rootDocId to "")

        val cols = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            DocumentsContract.Document.COLUMN_SIZE,
        )

        var visitedDirs = 0
        while (dirs.isNotEmpty() && visitedDirs < 12) {
            val (docId, relPath) = dirs.removeFirst()
            visitedDirs++
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
            try {
                ctx.contentResolver.query(childrenUri, cols, null, null, null)?.use { c ->
                    while (c.moveToNext()) {
                        val childId = c.getString(0) ?: continue
                        val name = c.getString(1) ?: continue
                        val mime = c.getString(2) ?: ""
                        val lastMod = c.getLong(3)
                        val size = c.getLong(4)

                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                            if (relPath.count { it == '/' } < 2) {
                                val nextRel = if (relPath.isEmpty()) name else "$relPath/$name"
                                dirs.add(childId to nextRel)
                            }
                            continue
                        }
                        if (lastMod <= sinceMs) continue
                        val seenKey = "$childId|$lastMod|$size"
                        if (seenKey in safSeen) continue

                        val channel = CallRecordFilter.classifyCallRecordPath(relPath, name, fromCustomTree = true) ?: continue
                        if (skipAll) {
                            markSafSeen(seenKey)
                            if (lastMod > newestDoneMs) newestDoneMs = lastMod
                            continue
                        }
                        val stableKey = "saf:$childId"
                        if (!isSizeStable(stableKey, size, now)) {
                            val first = pendingFirstSeen.getOrPut(stableKey) { now }
                            if (now - first < PENDING_TIMEOUT_MS) {
                                shouldRetryLater = true
                            } else {
                                pendingFirstSeen.remove(stableKey)
                                pendingSizes.remove(stableKey)
                                markSafSeen(seenKey)
                            }
                            continue
                        }
                        pendingFirstSeen.remove(stableKey)
                        val hint = lookupContactHint(channel, now)
                        val uploadName = CallRecordFilter.buildCallUploadName(channel, name, hint)
                        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId)
                        val input = try { ctx.contentResolver.openInputStream(docUri) } catch (_: Exception) { null }
                        val err = if (input == null) {
                            "读不出来"
                        } else {
                            outbox.addFile(
                                kind = "audio",
                                name = uploadName,
                                mime = mime.ifEmpty { "audio/mp4" },
                                src = input,
                                at = lastMod,
                                endAt = lastMod,
                                origin = "call_record",
                                capturedAt = lastMod,
                                timeBasis = "mediastore",
                            )
                        }
                        if (err == null) {
                            markSafSeen(seenKey)
                            if (lastMod > newestDoneMs) newestDoneMs = lastMod
                            added++
                        } else {
                            val attempts = (retryCounts[stableKey] ?: 0) + 1
                            if (attempts < MAX_RETRY_PER_KEY && err == "读不出来") {
                                retryCounts[stableKey] = attempts
                                shouldRetryLater = true
                            } else {
                                retryCounts.remove(stableKey)
                                markSafSeen(seenKey)
                                Log.w(TAG, "通话录音(目录)：一条未入队（$err）")
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "通话录音：读取自定义目录失败", e)
            }
        }
        if (newestDoneMs > sinceMs && !shouldRetryLater) {
            prefs.edit().putLong("safSinceMs", newestDoneMs).apply()
        }
        return added to shouldRetryLater
    }
}
