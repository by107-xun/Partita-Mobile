package com.partita.phone

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.security.SecureRandom

class Outbox(ctx: Context, private val onEvent: ((JSONObject) -> Unit)? = null) {
    data class Item(
        val id: String,
        val kind: String,
        val name: String,
        val mime: String,
        val size: Long,
        val sha256: String,
        val at: Long,
        val endAt: Long?,
        val file: File,
        val origin: String? = null,
        val capturedAt: Long? = null,
        val timeBasis: String? = null,
        val groupId: String? = null,
    )

    companion object {
        val MAX = mapOf("shot" to 20L * 1024 * 1024, "photo" to 20L * 1024 * 1024, "file" to 20L * 1024 * 1024, "audio" to 64L * 1024 * 1024)
        private const val MAX_EVENTS = 300
        private val ITEM_META_RE = Regex("^\\d{13}-[0-9a-fA-F]{8}\\.json$")
        private val rnd = SecureRandom()
        private val SHARED_LOCK = Any()
    }

    private val dir = File(ctx.filesDir, "outbox").apply { mkdirs() }
    private val eventsFile = File(dir, "events.json")
    private val lock = SHARED_LOCK

    fun sweepStaleTemps(olderThanMs: Long = 10 * 60_000L): Int = synchronized(lock) {
        val cutoff = System.currentTimeMillis() - olderThanMs
        val list = dir.listFiles { f -> f.name.endsWith(".part") || f.name.endsWith(".tmp") } ?: return@synchronized 0
        var removed = 0
        for (f in list) {
            if (f.lastModified() <= cutoff && f.delete()) removed++
        }
        removed
    }

    private fun writeTextAtomic(target: File, text: String) {
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(target)) {
            target.writeText(text)
            tmp.delete()
        }
    }

    fun addFile(
        kind: String,
        name: String,
        mime: String,
        src: InputStream,
        at: Long,
        endAt: Long? = null,
        origin: String? = null,
        capturedAt: Long? = null,
        timeBasis: String? = null,
        groupId: String? = null,
    ): String? {
        val max = MAX[kind] ?: return "不认这种东西"
        val id = "%013d-%s".format(System.currentTimeMillis(), ByteArray(4).also { rnd.nextBytes(it) }.joinToString("") { "%02x".format(it) })
        val tmp = File(dir, "$id.part")
        val md = MessageDigest.getInstance("SHA-256")
        var size = 0L
        try {
            src.use { input ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        size += n
                        if (size > max) throw TooBig()
                        md.update(buf, 0, n)
                        out.write(buf, 0, n)
                    }
                }
            }
        } catch (e: TooBig) {
            tmp.delete(); return "太大了"
        } catch (e: Exception) {
            tmp.delete(); return "读不出来"
        }
        if (size == 0L) { tmp.delete(); return "是空的" }
        val meta = JSONObject().put("kind", kind).put("name", name.take(200)).put("mime", mime).put("size", size)
            .put("sha256", md.digest().joinToString("") { "%02x".format(it) }).put("at", at)
        if (endAt != null) meta.put("endAt", endAt)
        if (!origin.isNullOrBlank()) meta.put("origin", origin)
        if (capturedAt != null && capturedAt > 0L) meta.put("capturedAt", capturedAt)
        if (!timeBasis.isNullOrBlank()) meta.put("timeBasis", timeBasis)
        if (!groupId.isNullOrBlank()) meta.put("groupId", groupId.take(64))
        val binTarget = File(dir, "$id.bin")
        val moved = synchronized(lock) {
            val ok = tmp.renameTo(binTarget) || try {
                tmp.copyTo(binTarget, overwrite = true)
                tmp.delete()
                true
            } catch (_: Exception) {
                tmp.delete()
                binTarget.delete()
                false
            }
            if (ok) writeTextAtomic(File(dir, "$id.json"), meta.toString())
            ok
        }
        if (!moved) return "落盘失败"
        trim()
        return null
    }

    private class TooBig : Exception()

    fun next(accept: (String) -> Boolean = { true }): Item? = nextItem { accept(it.kind) }

    fun nextItem(accept: (Item) -> Boolean): Item? = synchronized(lock) {
        val metas = dir.listFiles { f -> ITEM_META_RE.matches(f.name) }?.sortedBy { it.name } ?: return null
        for (m in metas) {
            val id = m.name.removeSuffix(".json")
            val bin = File(dir, "$id.bin")
            if (!bin.exists()) { m.delete(); continue }
            val item = try {
                val j = JSONObject(m.readText())
                val kind = j.getString("kind")
                Item(
                    id = id,
                    kind = kind,
                    name = j.optString("name"),
                    mime = j.optString("mime"),
                    size = j.getLong("size"),
                    sha256 = j.getString("sha256"),
                    at = j.getLong("at"),
                    endAt = if (j.has("endAt") && !j.isNull("endAt")) j.getLong("endAt") else null,
                    file = bin,
                    origin = j.optString("origin").takeIf { it.isNotEmpty() },
                    capturedAt = if (j.has("capturedAt") && !j.isNull("capturedAt")) j.optLong("capturedAt").takeIf { it > 0L } else null,
                    timeBasis = j.optString("timeBasis").takeIf { it.isNotEmpty() },
                    groupId = j.optString("groupId").takeIf { it.isNotEmpty() },
                )
            } catch (_: Exception) {
                m.delete(); bin.delete(); continue
            }
            if (!accept(item)) continue
            return item
        }
        null
    }

    fun remove(id: String) = synchronized(lock) {
        File(dir, "$id.bin").delete()
        File(dir, "$id.json").delete()
    }

    fun count(): Int = synchronized(lock) { dir.listFiles { f -> f.name.endsWith(".bin") }?.size ?: 0 }

    fun trim(
        maxBytes: Long = 1L shl 30,
        maxAgeMs: Long = 7L * 24 * 3600_000,
        nonAudioMaxAgeMs: Long = 14L * 24 * 3600_000,
    ): Int = synchronized(lock) {
        val now = System.currentTimeMillis()
        val bins = dir.listFiles { f -> f.name.endsWith(".bin") }?.sortedBy { it.name } ?: return@synchronized 0
        var total = bins.sumOf { it.length() }
        var dropped = 0
        val keptNonAudio = mutableListOf<Pair<File, Long>>()
        for (b in bins) {
            val id = b.name.removeSuffix(".bin")
            val meta = try { JSONObject(File(dir, "$id.json").readText()) } catch (e: Exception) { null }
            val kind = meta?.optString("kind")
            val at = meta?.optLong("at") ?: b.lastModified()
            if (kind != "audio") {
                keptNonAudio.add(b to at)
                continue
            }
            val old = now - at > maxAgeMs
            if (!old && total <= maxBytes) continue
            total -= b.length()
            b.delete(); File(dir, "$id.json").delete()
            dropped++
        }
        for ((b, at) in keptNonAudio) {
            val old = now - at > nonAudioMaxAgeMs
            if (!old && total <= maxBytes) continue
            val id = b.name.removeSuffix(".bin")
            total -= b.length()
            b.delete(); File(dir, "$id.json").delete()
            dropped++
        }
        dropped
    }

    private fun readEvents(): JSONArray = try { JSONArray(eventsFile.readText()) } catch (e: Exception) { JSONArray() }

    fun addEvent(e: JSONObject) {
        synchronized(lock) {
            val a = readEvents()
            a.put(e)
            val keep = JSONArray()
            for (i in maxOf(0, a.length() - MAX_EVENTS) until a.length()) keep.put(a.get(i))
            writeTextAtomic(eventsFile, keep.toString())
        }
        onEvent?.invoke(e)
    }

    fun peekEvent(): JSONObject? = synchronized(lock) { readEvents().optJSONObject(0) }

    fun popEvent(expected: JSONObject? = null) = synchronized(lock) {
        val a = readEvents()
        if (a.length() == 0) return@synchronized
        val expectedStr = expected?.toString()
        var dropIdx = 0
        if (expectedStr != null) {
            dropIdx = -1
            for (i in 0 until a.length()) {
                if (a.optJSONObject(i)?.toString() == expectedStr) {
                    dropIdx = i
                    break
                }
            }
            if (dropIdx < 0) return@synchronized
        }
        val rest = JSONArray()
        for (i in 0 until a.length()) {
            if (i != dropIdx) rest.put(a.get(i))
        }
        writeTextAtomic(eventsFile, rest.toString())
    }
}
