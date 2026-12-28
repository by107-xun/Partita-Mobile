package com.partita.phone

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.SecureRandom
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

class PcJournal(private val storeFile: File) {
    data class Batch(val batchId: String, val ids: List<String>, val entries: JSONArray)

    companion object {
        const val MAX_ENTRIES = 600
        const val KEEP_MS = 7L * 24 * 3600_000L
        const val WHERE_MIN_MOVE_M = 180.0
        const val WHERE_ANCHOR_MS = 15 * 60_000L
        const val HR_DELTA_BPM = 12
        const val HEALTH_ANCHOR_MS = 20 * 60_000L
        const val STEPS_FLUSH_MIN = 150
        const val STEPS_FLUSH_MS = 15 * 60_000L

        private val rnd = SecureRandom()

        fun metersBetween(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val r = Math.PI / 180.0
            val dLat = (lat2 - lat1) * r
            val dLon = (lon2 - lon1) * r
            val a = sin(dLat / 2) * sin(dLat / 2) +
                cos(lat1 * r) * cos(lat2 * r) * sin(dLon / 2) * sin(dLon / 2)
            return 6371000.0 * 2.0 * asin(min(1.0, sqrt(a)))
        }

        fun classifyLightEnv(lux: Double?): String? {
            if (lux == null || !lux.isFinite() || lux < 0) return null
            return when {
                lux < 5.0 -> "dark"
                lux >= 1500.0 -> "outdoor"
                else -> "indoor"
            }
        }

        fun shouldFlushSteps(stepsAcc: Int, elapsedMs: Long): Boolean =
            stepsAcc >= STEPS_FLUSH_MIN || (elapsedMs >= STEPS_FLUSH_MS && stepsAcc >= 20)
    }

    private val lock = Any()

    private var lastWhereAt = 0L
    private var lastLat = Double.NaN
    private var lastLon = Double.NaN
    private var lastPlace = ""
    private var lastSpeed = Double.NaN

    private var lastHealthAt = 0L
    private var lastHealthSig = ""
    private var lastBpm: Int? = null

    private var stepsAcc = 0
    private var stepsSince = 0L
    private var lastStepsFlushAt = 0L

    private var lastBtSig = ""

    private fun nextId(at: Long, prefix: String): String {
        val hex = ByteArray(3).also { rnd.nextBytes(it) }.joinToString("") { "%02x".format(it) }
        return "$prefix-$at-$hex"
    }

    private fun readAllLocked(): MutableList<JSONObject> {
        if (!storeFile.exists()) return mutableListOf()
        return try {
            val arr = JSONArray(storeFile.readText())
            val list = ArrayList<JSONObject>(arr.length())
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { list.add(it) }
            }
            list
        } catch (_: Exception) {
            mutableListOf()
        }
    }

    private fun writeAllLocked(list: List<JSONObject>, now: Long) {
        val cutoff = now - KEEP_MS
        val kept = list.filter { it.optLong("at", 0L) >= cutoff }
            .let { if (it.size > MAX_ENTRIES) it.subList(it.size - MAX_ENTRIES, it.size) else it }
        val arr = JSONArray()
        for (item in kept) arr.put(item)
        storeFile.parentFile?.mkdirs()
        val tmp = File(storeFile.parentFile, "${storeFile.name}.tmp")
        tmp.writeText(arr.toString())
        if (!tmp.renameTo(storeFile)) {
            storeFile.writeText(arr.toString())
            tmp.delete()
        }
    }

    private fun appendLocked(entry: JSONObject, now: Long) {
        val list = readAllLocked()
        list.add(entry)
        writeAllLocked(list, now)
    }

    fun recordWhere(raw: JSONObject, deviceKind: String = "phone", now: Long = System.currentTimeMillis()): Boolean = synchronized(lock) {
        val lat = raw.optDouble("lat", Double.NaN)
        val lon = raw.optDouble("lon", Double.NaN)
        if (!lat.isFinite() || !lon.isFinite()) return@synchronized false
        val at = raw.optLong("atMs", now).takeIf { it > 0L } ?: now
        val place = raw.optString("place", "").trim().take(40)
        val speed = if (raw.has("speedMps")) raw.optDouble("speedMps", Double.NaN) else Double.NaN

        val moved = lastLat.isFinite() && lastLon.isFinite() &&
            metersBetween(lastLat, lastLon, lat, lon) >= WHERE_MIN_MOVE_M
        val placeChanged = place.isNotEmpty() && place != lastPlace
        val speedChanged = speed.isFinite() && (!lastSpeed.isFinite() || abs(speed - lastSpeed) >= 2.0)
        val should = lastWhereAt == 0L || moved || placeChanged || speedChanged || (at - lastWhereAt >= WHERE_ANCHOR_MS)
        if (!should) return@synchronized false

        lastWhereAt = at
        lastLat = lat
        lastLon = lon
        if (place.isNotEmpty()) lastPlace = place
        if (speed.isFinite()) lastSpeed = speed

        val e = JSONObject()
            .put("id", nextId(at, "w"))
            .put("kind", "where")
            .put("at", at)
            .put("deviceKind", deviceKind)
            .put("lat", lat)
            .put("lon", lon)
            .put("datum", raw.optString("datum", "wgs84"))
        if (raw.has("accuracyM")) e.put("accuracyM", raw.optDouble("accuracyM"))
        if (place.isNotEmpty()) e.put("place", place)
        if (speed.isFinite() && speed >= 0.0 && speed < 100.0) e.put("speedMps", speed)
        appendLocked(e, now)
        true
    }

    fun recordHealth(raw: JSONObject, deviceKind: String = "watch", now: Long = System.currentTimeMillis()): Boolean = synchronized(lock) {
        val at = raw.optLong("at", now).takeIf { it > 0L } ?: now
        val hrObj = raw.optJSONObject("heartRate")
        val bpm = if (hrObj != null && hrObj.has("bpm")) hrObj.optInt("bpm", -1).takeIf { it in 30..230 } else null
        val hrvObj = raw.optJSONObject("hrv")
        val rmssd = if (hrvObj != null && hrvObj.has("rmssdMs")) hrvObj.optDouble("rmssdMs", Double.NaN).takeIf { it.isFinite() } else null
        val motionHint = raw.optString("motionHint", "").trim()
        val activityState = raw.optString("activityState", "").trim()
        val onWrist = if (raw.has("onWrist")) raw.optBoolean("onWrist") else null
        val charging = if (raw.has("charging")) raw.optBoolean("charging") else null
        val lux = if (raw.has("ambientLux")) raw.optDouble("ambientLux", Double.NaN).takeIf { it.isFinite() } else null
        val lightEnv = classifyLightEnv(lux)
        val altDelta = if (raw.has("altitudeDeltaM")) raw.optDouble("altitudeDeltaM", Double.NaN).takeIf { it.isFinite() } else null
        val sleepArr = raw.optJSONArray("sleep")?.takeIf { it.length() > 0 }
        val cadenceSpm = if (raw.has("cadenceSpm")) raw.optInt("cadenceSpm", -1).takeIf { it > 0 } else null
        val wristTempC = if (raw.has("wristTempC")) raw.optDouble("wristTempC", Double.NaN).takeIf { it.isFinite() } else null

        val climbFlag = altDelta != null && abs(altDelta) >= 5.0
        val sig = "$motionHint|$activityState|$onWrist|$charging|$lightEnv|$climbFlag"
        val hrChanged = bpm != null && (lastBpm == null || abs(bpm - lastBpm!!) >= HR_DELTA_BPM)
        val hasSleep = sleepArr != null
        val anchorDue = lastHealthAt == 0L || (at - lastHealthAt >= HEALTH_ANCHOR_MS)

        if (!hasSleep && sig == lastHealthSig && !hrChanged && !anchorDue) return@synchronized false

        lastHealthAt = at
        lastHealthSig = sig
        if (bpm != null) lastBpm = bpm

        val e = JSONObject()
            .put("id", nextId(at, "h"))
            .put("kind", "health")
            .put("at", at)
            .put("deviceKind", deviceKind)
        if (bpm != null) e.put("bpm", bpm)
        if (rmssd != null) e.put("rmssdMs", rmssd)
        if (wristTempC != null) e.put("wristTempC", wristTempC)
        if (onWrist != null) e.put("onWrist", onWrist)
        if (charging != null) e.put("charging", charging)
        if (activityState.isNotEmpty()) e.put("activityState", activityState)
        if (motionHint.isNotEmpty()) e.put("motionHint", motionHint)
        if (cadenceSpm != null) e.put("cadenceSpm", cadenceSpm)
        if (altDelta != null) e.put("altitudeDeltaM", altDelta)
        if (lux != null) e.put("ambientLux", lux)
        if (lightEnv != null) e.put("lightEnv", lightEnv)
        if (sleepArr != null) e.put("sleep", sleepArr)
        appendLocked(e, now)
        true
    }

    private var stepsDeviceKind = "phone"

    fun recordSteps(delta: Int, sinceMs: Long, atMs: Long, deviceKind: String, now: Long = System.currentTimeMillis()): Boolean = synchronized(lock) {
        if (delta <= 0) return@synchronized false
        if (stepsSince == 0L) stepsSince = sinceMs
        if (lastStepsFlushAt == 0L) lastStepsFlushAt = sinceMs
        stepsDeviceKind = deviceKind
        stepsAcc += delta
        val due = shouldFlushSteps(stepsAcc, atMs - lastStepsFlushAt)
        if (!due) return@synchronized false

        val e = JSONObject()
            .put("id", nextId(atMs, "s"))
            .put("kind", "steps")
            .put("at", atMs)
            .put("deviceKind", deviceKind)
            .put("stepsDelta", stepsAcc)
            .put("stepsSinceMs", stepsSince)
        stepsAcc = 0
        stepsSince = 0L
        lastStepsFlushAt = atMs
        appendLocked(e, now)
        true
    }

    fun flushSteps(now: Long = System.currentTimeMillis()): Boolean = synchronized(lock) {
        if (stepsAcc <= 0) return@synchronized false
        val e = JSONObject()
            .put("id", nextId(now, "s"))
            .put("kind", "steps")
            .put("at", now)
            .put("deviceKind", stepsDeviceKind)
            .put("stepsDelta", stepsAcc)
            .put("stepsSinceMs", if (stepsSince > 0L) stepsSince else now)
        stepsAcc = 0
        stepsSince = 0L
        lastStepsFlushAt = now
        appendLocked(e, now)
        true
    }

    fun recordBluetooth(raw: JSONObject, deviceKind: String = "phone", now: Long = System.currentTimeMillis()): Boolean = synchronized(lock) {
        val at = raw.optLong("at", now).takeIf { it > 0L } ?: now
        val audioPrivate = raw.optBoolean("audioPrivate", false)
        val arr = raw.optJSONArray("connected")
        val names = mutableListOf<String>()
        val cats = mutableListOf<String>()
        if (arr != null) {
            for (i in 0 until min(arr.length(), 6)) {
                val o = arr.optJSONObject(i) ?: continue
                val nm = o.optString("label", "").trim().ifEmpty { o.optString("name", "").trim() }
                val cat = o.optString("kind", "").trim().ifEmpty { o.optString("category", "").trim() }
                if (nm.isNotEmpty()) names.add(nm.take(32))
                if (cat.isNotEmpty()) cats.add(cat.take(24))
            }
        }
        val sig = "${cats.sorted().joinToString(",")}|${names.sorted().joinToString(",")}|$audioPrivate"
        if (sig == lastBtSig) return@synchronized false
        lastBtSig = sig

        val e = JSONObject()
            .put("id", nextId(at, "b"))
            .put("kind", "bluetooth")
            .put("at", at)
            .put("deviceKind", deviceKind)
            .put("btNames", JSONArray(names))
            .put("btCategories", JSONArray(cats))
            .put("audioPrivate", audioPrivate)
        appendLocked(e, now)
        true
    }

    fun count(): Int = synchronized(lock) { readAllLocked().size }

    fun peekBatch(maxCount: Int = 50): Batch? = synchronized(lock) {
        val list = readAllLocked()
        if (list.isEmpty()) return@synchronized null
        val slice = list.take(maxCount)
        val ids = ArrayList<String>(slice.size)
        val arr = JSONArray()
        for (o in slice) {
            ids.add(o.optString("id"))
            arr.put(o)
        }
        val batchId = "jb-${System.currentTimeMillis()}-${ids.size}"
        Batch(batchId, ids, arr)
    }

    fun ackBatch(ids: Collection<String>, now: Long = System.currentTimeMillis()) = synchronized(lock) {
        if (ids.isEmpty()) return@synchronized
        val drop = ids.toHashSet()
        val rest = readAllLocked().filterNot { drop.contains(it.optString("id")) }
        writeAllLocked(rest, now)
    }
}
