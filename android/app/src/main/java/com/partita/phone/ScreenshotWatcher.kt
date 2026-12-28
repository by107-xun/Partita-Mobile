package com.partita.phone

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.provider.MediaStore
import android.util.Log

class ScreenshotWatcher(private val ctx: Context, private val outbox: Outbox, private val onNew: () -> Unit) {
    companion object {
        private const val TAG = "Partita"
        private const val PREFS = "shots"

        fun enabled(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("auto", true)
        fun setEnabled(ctx: Context, on: Boolean) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("auto", on).apply()
        fun photoEnabled(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("photo", true)
        fun setPhotoEnabled(ctx: Context, on: Boolean) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("photo", on).apply()
        private const val PHOTO_MAX_SIDE = 1600

        fun permission(): String =
            if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE

        fun hasPermission(ctx: Context) = ctx.checkSelfPermission(permission()) == PackageManager.PERMISSION_GRANTED

        fun isCameraRelativePath(relPath: String): Boolean {
            val p = relPath.replace('\\', '/').trimStart('/').lowercase()
            return p.startsWith("dcim/camera") ||
                p.startsWith("dcim/opencamera") ||
                p.startsWith("dcim/100andro") ||
                p.startsWith("dcim/100media") ||
                p.startsWith("dcim/restored") ||
                p.startsWith("pictures/camera") ||
                p.startsWith("pictures/edited") ||
                p.startsWith("pictures/snapseed") ||
                p.startsWith("pictures/lightroom")
        }

        private const val PERIODIC_SWEEP_MS = 5 * 60_000L
        private const val MAX_RETRY_PER_ID = 3
        private const val PENDING_TIMEOUT_MS = 60_000L
    }

    private val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val thread = HandlerThread("shots").apply { start() }
    private val handler = Handler(thread.looper)
    private val uri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    private var registered = false
    private val retryCounts = HashMap<Long, Int>()
    private val pendingFirstSeen = HashMap<Long, Long>()

    private val observer = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean) = schedule(1500)
    }

    private val periodicSweep = object : Runnable {
        override fun run() {
            if (!registered) return
            if (!PhoneService.privacy && (enabled(ctx) || photoEnabled(ctx))) {
                try { scanOnce() } catch (e: Exception) { Log.w(TAG, "截图回传：兜底巡检出错", e) }
            }
            handler.postDelayed(this, PERIODIC_SWEEP_MS)
        }
    }

    fun start() {
        if (!enabled(ctx) && !photoEnabled(ctx)) {
            stop()
            return
        }
        if (!hasPermission(ctx)) { Log.i(TAG, "截图回传：没有读相册的权限"); return }
        if (!prefs.contains("lastId")) prefs.edit().putLong("lastId", maxId()).apply()
        if (!registered) {
            ctx.contentResolver.registerContentObserver(uri, true, observer)
            registered = true
            handler.removeCallbacks(periodicSweep)
            handler.postDelayed(periodicSweep, PERIODIC_SWEEP_MS)
        }
        schedule(0)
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

    private fun schedule(delay: Long) {
        handler.removeCallbacks(scan)
        handler.postDelayed(scan, delay)
    }

    private fun maxId(): Long = try {
        ctx.contentResolver.query(uri, arrayOf(MediaStore.Images.Media._ID), null, null, "${MediaStore.Images.Media._ID} DESC")?.use { c ->
            if (c.moveToFirst()) c.getLong(0) else 0L
        } ?: 0L
    } catch (e: Exception) { 0L }

    private val scan = Runnable {
        try { scanOnce() } catch (e: Exception) { Log.w(TAG, "截图回传：扫的时候出错", e) }
    }

    private fun scanOnce() {
        var last = prefs.getLong("lastId", maxId())
        val now = System.currentTimeMillis()
        val skipShot = !enabled(ctx) || PhoneService.privacy
        val skipPhoto = !photoEnabled(ctx) || PhoneService.privacy
        val hasQCols = Build.VERSION.SDK_INT >= 29
        val cols = if (hasQCols) {
            arrayOf(
                MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME, MediaStore.Images.Media.MIME_TYPE,
                MediaStore.Images.Media.DATE_TAKEN, MediaStore.Images.Media.DATE_ADDED,
                MediaStore.Images.Media.RELATIVE_PATH, MediaStore.Images.Media.IS_PENDING,
            )
        } else {
            @Suppress("DEPRECATION")
            arrayOf(
                MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME, MediaStore.Images.Media.MIME_TYPE,
                MediaStore.Images.Media.DATE_TAKEN, MediaStore.Images.Media.DATE_ADDED,
                MediaStore.Images.Media.DATA,
            )
        }
        var added = 0
        var shouldRetryLater = false
        ctx.contentResolver.query(uri, cols, "${MediaStore.Images.Media._ID} > ?", arrayOf(last.toString()), "${MediaStore.Images.Media._ID} ASC")?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                if (hasQCols && c.getInt(6) == 1) {
                    val first = pendingFirstSeen.getOrPut(id) { now }
                    if (now - first < PENDING_TIMEOUT_MS) {
                        shouldRetryLater = true
                        break
                    }
                    pendingFirstSeen.remove(id)
                    last = id
                    continue
                }
                pendingFirstSeen.remove(id)
                val name = c.getString(1) ?: "截图"
                val relPath = c.getString(5) ?: ""
                val isShot = relPath.contains("Screenshot", ignoreCase = true) || name.startsWith("Screenshot", ignoreCase = true)
                val isPhoto = !isShot && isCameraRelativePath(relPath)
                if (!(isShot && !skipShot) && !(isPhoto && !skipPhoto)) {
                    last = id
                    retryCounts.remove(id)
                    continue
                }
                val dateTaken = c.getLong(3)
                val dateAddedMs = c.getLong(4) * 1000L
                val at = if (dateTaken > 946_684_800_000L) dateTaken else if (dateAddedMs > 0L) dateAddedMs else System.currentTimeMillis()
                val timeBasis = if (dateTaken > 946_684_800_000L) "mediastore" else "received"
                val mime = c.getString(2) ?: "image/png"
                val item = ContentUris.withAppendedId(uri, id)
                val err = if (isPhoto) {
                    val small = shrink(item)
                    if (small == null) "读不出来" else outbox.addFile(
                        kind = "photo",
                        name = name.substringBeforeLast('.') + ".jpg",
                        mime = "image/jpeg",
                        src = small.inputStream(),
                        at = at,
                        origin = "camera",
                        capturedAt = at,
                        timeBasis = timeBasis,
                    )
                } else {
                    val input = try { ctx.contentResolver.openInputStream(item) } catch (e: Exception) { null }
                    if (input == null) "读不出来" else outbox.addFile(
                        kind = "shot",
                        name = name,
                        mime = mime,
                        src = input,
                        at = at,
                        origin = "screenshot",
                        capturedAt = at,
                        timeBasis = timeBasis,
                    )
                }
                if (err == null) {
                    last = id
                    retryCounts.remove(id)
                    added++
                } else {
                    val attempts = (retryCounts[id] ?: 0) + 1
                    if (attempts < MAX_RETRY_PER_ID && err == "读不出来") {
                        retryCounts[id] = attempts
                        shouldRetryLater = true
                        Log.w(TAG, "截图回传：id=$id 暂读不出来，第 $attempts 次重试")
                        break
                    } else {
                        retryCounts.remove(id)
                        last = id
                        Log.w(TAG, "截图回传：一张没收进发件箱（$err）")
                    }
                }
            }
        }
        prefs.edit().putLong("lastId", last).apply()
        if (shouldRetryLater) schedule(2500)
        if (added > 0) { DebugLog.i("截图 / 照片：新的 $added 张进了发件箱"); onNew() }
    }

    private fun shrink(item: android.net.Uri): ByteArray? = try {
        val bmp = if (Build.VERSION.SDK_INT >= 28) {
            val src = android.graphics.ImageDecoder.createSource(ctx.contentResolver, item)
            android.graphics.ImageDecoder.decodeBitmap(src) { dec, info, _ ->
                val w = info.size.width; val h = info.size.height
                val scale = minOf(1.0, PHOTO_MAX_SIDE.toDouble() / maxOf(w, h))
                dec.setTargetSize(maxOf(1, (w * scale).toInt()), maxOf(1, (h * scale).toInt()))
                dec.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
            }
        } else {
            val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            ctx.contentResolver.openInputStream(item)?.use { android.graphics.BitmapFactory.decodeStream(it, null, bounds) }
            val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
            var sample = 1
            while (maxDim / sample > PHOTO_MAX_SIDE * 2) sample *= 2
            val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
            ctx.contentResolver.openInputStream(item)?.use { android.graphics.BitmapFactory.decodeStream(it, null, opts) }
                ?: return null
        }
        val out = java.io.ByteArrayOutputStream()
        bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, out)
        bmp.recycle()
        out.toByteArray()
    } catch (e: Throwable) { Log.w(TAG, "照片缩小失败", e); null }
}
