package com.partita.phone

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

object NoteStore {
    private const val FILE_NAME = "phone_notes.json"
    private const val TOMBSTONE_KEEP_MS = 30L * 86_400_000L
    private val lock = Any()
    private var cacheLoaded = false
    private val cachedMap = LinkedHashMap<String, NoteRecord>()
    private var cachedLastSyncMs = 0L

    private fun storeFile(ctx: Context): File = File(ctx.applicationContext.filesDir, FILE_NAME)

    private fun loadLocked(ctx: Context): Pair<MutableMap<String, NoteRecord>, Long> {
        if (cacheLoaded) return cachedMap to cachedLastSyncMs
        cachedMap.clear()
        cachedLastSyncMs = 0L
        val f = storeFile(ctx)
        if (f.exists()) {
            try {
                val root = JSONObject(f.readText(Charsets.UTF_8))
                cachedLastSyncMs = root.optLong("lastSyncMs", 0L)
                val arr = root.optJSONArray("notes")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val j = arr.optJSONObject(i) ?: continue
                        val n = NoteRecord.fromJson(j) ?: continue
                        cachedMap[n.id] = n
                    }
                }
            } catch (_: Exception) {  }
        }
        cacheLoaded = true
        return cachedMap to cachedLastSyncMs
    }

    private fun saveLocked(ctx: Context, map: Map<String, NoteRecord>, lastSyncMs: Long) {
        val now = System.currentTimeMillis()
        cachedLastSyncMs = lastSyncMs
        val arr = JSONArray()
        val expired = mutableListOf<String>()
        for (n in map.values) {
            if (n.deleted && !n.dirty && now - n.updatedAt > TOMBSTONE_KEEP_MS) {
                expired.add(n.id)
                continue
            }
            arr.put(n.toStorageJson())
        }
        for (id in expired) cachedMap.remove(id)
        val root = JSONObject().put("lastSyncMs", lastSyncMs).put("notes", arr)
        val target = storeFile(ctx)
        val tmp = File(target.parentFile, "$FILE_NAME.tmp")
        tmp.writeText(root.toString(), Charsets.UTF_8)
        if (!tmp.renameTo(target)) {
            target.writeText(root.toString(), Charsets.UTF_8)
            tmp.delete()
        }
    }

    fun listAll(ctx: Context): List<NoteRecord> = synchronized(lock) {
        loadLocked(ctx).first.values.sortedWith(
            compareByDescending<NoteRecord> { it.pinned }.thenByDescending { it.updatedAt },
        )
    }

    fun get(ctx: Context, id: String): NoteRecord? = synchronized(lock) {
        loadLocked(ctx).first[id]?.takeIf { !it.deleted }
    }

    fun lastSyncMs(ctx: Context): Long = synchronized(lock) {
        loadLocked(ctx).second
    }

    fun pendingDirty(ctx: Context): List<NoteRecord> = synchronized(lock) {
        loadLocked(ctx).first.values.filter { it.dirty }.sortedBy { it.updatedAt }
    }

    fun saveLocal(
        ctx: Context,
        id: String? = null,
        title: String = "",
        body: String,
        domain: String = "life",
        localOnly: Boolean = false,
        pinned: Boolean = false,
        archived: Boolean = false,
        source: String = "app",
        originApp: String = "",
    ): NoteRecord {
        val saved = synchronized(lock) {
            val (map, lastSync) = loadLocked(ctx)
            val now = System.currentTimeMillis()
            val cleanId = id?.trim()?.takeIf { it.isNotEmpty() } ?: "pn_${UUID.randomUUID().toString().replace("-", "").take(16)}"
            val prev = map[cleanId]
            val cleanTitle = title.trim().take(80)
            val cleanBody = body.take(16_384)
            val sensitive = NoteSyncModel.containsSensitiveContent(cleanTitle, cleanBody)
            val next = NoteRecord(
                id = cleanId,
                title = cleanTitle,
                body = cleanBody,
                domain = if (domain == "work") "work" else "life",
                localOnly = localOnly || sensitive || PhoneService.privacy,
                tags = prev?.tags ?: emptyList(),
                pinned = pinned,
                archived = archived,
                deleted = false,
                source = prev?.source ?: source,
                originApp = originApp.ifBlank { prev?.originApp ?: "" },
                createdAt = prev?.createdAt ?: now,
                updatedAt = maxOf(now, (prev?.updatedAt ?: 0L) + 1L),
                rev = (prev?.rev ?: 0) + 1,
                dirty = true,
                linkedTodoId = prev?.linkedTodoId,
            )
            map[next.id] = next
            saveLocked(ctx, map, lastSync)
            next
        }
        notifyUiChanged(ctx, kickSync = true)
        return saved
    }

    fun softDelete(ctx: Context, id: String): NoteRecord? {
        val tomb = synchronized(lock) {
            val (map, lastSync) = loadLocked(ctx)
            val prev = map[id] ?: return@synchronized null
            val now = System.currentTimeMillis()
            val next = prev.copy(
                deleted = true,
                updatedAt = maxOf(now, prev.updatedAt + 1L),
                rev = prev.rev + 1,
                dirty = true,
            )
            map[id] = next
            saveLocked(ctx, map, lastSync)
            next
        }
        if (tomb != null) notifyUiChanged(ctx, kickSync = true)
        return tomb
    }

    fun applyAck(ctx: Context, id: String, rev: Int, updatedAt: Long, localOnly: Boolean?) {
        var changed = false
        synchronized(lock) {
            val (map, lastSync) = loadLocked(ctx)
            val cur = map[id] ?: return@synchronized
            if (cur.rev <= rev) {
                map[id] = cur.copy(
                    dirty = false,
                    updatedAt = maxOf(cur.updatedAt, updatedAt),
                    localOnly = localOnly ?: cur.localOnly,
                )
                saveLocked(ctx, map, lastSync)
                changed = true
            }
        }
        if (changed) notifyUiChanged(ctx, kickSync = false)
    }

    fun applyRemoteSync(ctx: Context, notesArr: JSONArray?, serverNow: Long) {
        var changed = false
        synchronized(lock) {
            val (map, prevSync) = loadLocked(ctx)
            if (notesArr != null) {
                for (i in 0 until notesArr.length()) {
                    val j = notesArr.optJSONObject(i) ?: continue
                    val remote = NoteRecord.fromJson(j, defaultDirty = false) ?: continue
                    val local = map[remote.id]
                    if (NoteSyncModel.shouldAcceptRemote(local, remote)) {
                        map[remote.id] = remote.copy(dirty = false)
                        changed = true
                    }
                }
            }
            val nextSync = maxOf(prevSync, serverNow)
            if (changed || nextSync != prevSync) {
                saveLocked(ctx, map, nextSync)
            }
        }
        if (changed) notifyUiChanged(ctx, kickSync = false)
    }

    private fun notifyUiChanged(ctx: Context, kickSync: Boolean) {
        PhoneService.notesVersion++
        QuickNoteWidgetProvider.refreshAll(ctx)
        if (kickSync && Pairing.load(ctx) != null) {
            try {
                PhoneService.start(ctx, PhoneService.ACTION_NOTES_SYNC)
            } catch (_: Exception) {
            }
        }
    }
}
