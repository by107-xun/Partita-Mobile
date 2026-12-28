package com.partita.phone

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

data class AutoPrivacySchedule(
    val days: List<Int>,
    val startMin: Int,
    val endMin: Int,
) {
    fun matches(dayOfWeekIso: Int, minuteOfDay: Int): Boolean {
        if (days.isEmpty()) {
            return if (startMin <= endMin) minuteOfDay in startMin..endMin
            else minuteOfDay >= startMin || minuteOfDay <= endMin
        }
        return if (startMin <= endMin) {
            dayOfWeekIso in days && minuteOfDay in startMin..endMin
        } else {
            val prevDay = if (dayOfWeekIso == 1) 7 else dayOfWeekIso - 1
            (minuteOfDay >= startMin && dayOfWeekIso in days) ||
                (minuteOfDay <= endMin && prevDay in days)
        }
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("days", JSONArray(days))
        put("startHHMM", formatHHMM(startMin))
        put("endHHMM", formatHHMM(endMin))
    }

    companion object {
        fun formatHHMM(min: Int): String {
            val m = min.coerceIn(0, 1439)
            return "%02d:%02d".format(m / 60, m % 60)
        }

        fun parseHHMM(raw: String): Int? {
            val parts = raw.trim().split(":")
            if (parts.size != 2) return null
            val h = parts[0].toIntOrNull() ?: return null
            val m = parts[1].toIntOrNull() ?: return null
            if (h !in 0..23 || m !in 0..59) return null
            return h * 60 + m
        }

        fun fromJson(j: JSONObject?): AutoPrivacySchedule? {
            if (j == null) return null
            val arr = j.optJSONArray("days") ?: return null
            val days = mutableListOf<Int>()
            for (i in 0 until arr.length()) {
                val d = arr.optInt(i, -1)
                if (d in 1..7) days.add(d)
            }
            if (days.isEmpty()) return null
            val start = parseHHMM(j.optString("startHHMM", "08:30")) ?: (8 * 60 + 30)
            val end = parseHHMM(j.optString("endHHMM", "19:30")) ?: (19 * 60 + 30)
            return AutoPrivacySchedule(days.distinct().sorted(), start, end)
        }
    }
}

data class AutoPrivacyPlaceModel(
    val id: String,
    val name: String,
    val enabled: Boolean = true,
    val lat: Double,
    val lon: Double,
    val radiusM: Int = 200,
    val wifiHashes: List<String> = emptyList(),
    val schedule: AutoPrivacySchedule? = null,
    val exitNoteReminder: Boolean = false,
) {
    val exitRadiusM: Double
        get() = max(radiusM * 1.5, radiusM + 120.0)

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("enabled", enabled)
        put("lat", lat)
        put("lon", lon)
        put("radiusM", radiusM)
        if (wifiHashes.isNotEmpty()) put("wifiHashes", JSONArray(wifiHashes))
        if (schedule != null) put("schedule", schedule.toJson())
        put("exitNoteReminder", exitNoteReminder)
    }

    companion object {
        fun fromJson(j: JSONObject): AutoPrivacyPlaceModel? {
            val id = j.optString("id").trim()
            if (id.isEmpty()) return null
            val lat = j.optDouble("lat", Double.NaN)
            val lon = j.optDouble("lon", Double.NaN)
            if (lat.isNaN() || lon.isNaN() || lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
            val name = j.optString("name", "隐私地点").trim().ifEmpty { "隐私地点" }
            val radiusM = j.optInt("radiusM", 200).coerceIn(50, 2000)
            val hashes = mutableListOf<String>()
            j.optJSONArray("wifiHashes")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val h = arr.optString(i).trim()
                    if (h.isNotEmpty()) hashes.add(h)
                }
            }
            return AutoPrivacyPlaceModel(
                id = id,
                name = name,
                enabled = j.optBoolean("enabled", true),
                lat = lat,
                lon = lon,
                radiusM = radiusM,
                wifiHashes = hashes,
                schedule = AutoPrivacySchedule.fromJson(j.optJSONObject("schedule")),
                exitNoteReminder = j.optBoolean("exitNoteReminder", false),
            )
        }
    }
}

data class ZoneTransition(
    val active: Boolean,
    val placeId: String,
    val placeName: String,
    val reason: String,
    val at: Long,
)

object GeoMath {
    private const val EARTH_RADIUS_M = 6371000.0

    fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val rLat1 = Math.toRadians(lat1)
        val rLat2 = Math.toRadians(lat2)
        val h = sin(dLat / 2.0).let { it * it } + cos(rLat1) * cos(rLat2) * sin(dLon / 2.0).let { it * it }
        return EARTH_RADIUS_M * 2.0 * asin(min(1.0, sqrt(h)))
    }
}

class AutoPrivacyEngine {
    companion object {
        const val ENTER_MAX_ACC_M = 150f
        const val EXIT_MAX_ACC_M = 100f
        const val ENTER_MIN_HITS = 2
        const val ENTER_MIN_DURATION_MS = 60_000L
        const val EXIT_MIN_HITS = 2
        const val EXIT_MIN_DURATION_MS = 5 * 60_000L
    }

    private var places: List<AutoPrivacyPlaceModel> = emptyList()

    var zoneActive: Boolean = false
        private set
    var activePlaceId: String = ""
        private set
    var activePlaceName: String = ""
        private set
    var suppressedPlaceId: String = ""
        private set

    private var pendingEnterPlaceId: String = ""
    private var pendingEnterHits: Int = 0
    private var pendingEnterFirstAt: Long = 0L

    private var pendingExitHits: Int = 0
    private var pendingExitSinceAt: Long = 0L

    private var suppressExitHits: Int = 0
    private var suppressExitSinceAt: Long = 0L

    fun currentPlaces(): List<AutoPrivacyPlaceModel> = places

    fun setPlaces(next: List<AutoPrivacyPlaceModel>, nowMs: Long): ZoneTransition? {
        places = next
        if (suppressedPlaceId.isNotEmpty() && next.none { it.id == suppressedPlaceId }) {
            suppressedPlaceId = ""
            suppressExitHits = 0
            suppressExitSinceAt = 0L
        }
        if (zoneActive) {
            val active = next.firstOrNull { it.id == activePlaceId && it.enabled }
            if (active == null) {
                val prevId = activePlaceId
                val prevName = activePlaceName
                clearActive()
                return ZoneTransition(false, prevId, prevName, "temp_override", nowMs)
            }
            activePlaceName = active.name
        }
        return null
    }

    fun manualOverride(placeId: String? = null, nowMs: Long): ZoneTransition? {
        val targetId = placeId?.trim()?.takeIf { it.isNotEmpty() } ?: activePlaceId
        if (targetId.isNotEmpty()) {
            suppressedPlaceId = targetId
            suppressExitHits = 0
            suppressExitSinceAt = 0L
        }
        clearPendingEnter()
        clearPendingExit()
        if (!zoneActive) return null
        val prevId = activePlaceId
        val prevName = activePlaceName
        clearActive()
        return ZoneTransition(false, prevId, prevName, "temp_override", nowMs)
    }

    fun evaluate(
        lat: Double?,
        lon: Double?,
        accuracyM: Float?,
        wifiHash: String?,
        nowMs: Long,
        dayOfWeekIso: Int,
        minuteOfDay: Int,
    ): ZoneTransition? {
        if (zoneActive) {
            val active = places.firstOrNull { it.id == activePlaceId && it.enabled }
            if (active == null) {
                val prevId = activePlaceId
                val prevName = activePlaceName
                clearActive()
                return ZoneTransition(false, prevId, prevName, "temp_override", nowMs)
            }
            if (active.schedule != null && !active.schedule.matches(dayOfWeekIso, minuteOfDay)) {
                clearActive()
                return ZoneTransition(false, active.id, active.name, "exit", nowMs)
            }
            if (!wifiHash.isNullOrEmpty() && wifiHash in active.wifiHashes) {
                clearPendingExit()
                return null
            }
            if (lat == null || lon == null || (accuracyM != null && accuracyM > EXIT_MAX_ACC_M)) {
                return null
            }
            val dist = GeoMath.haversineMeters(lat, lon, active.lat, active.lon)
            if (dist <= active.exitRadiusM) {
                clearPendingExit()
                return null
            }
            if (pendingExitHits == 0) pendingExitSinceAt = nowMs
            pendingExitHits++
            if (pendingExitHits >= EXIT_MIN_HITS && nowMs - pendingExitSinceAt >= EXIT_MIN_DURATION_MS) {
                clearActive()
                suppressedPlaceId = ""
                return ZoneTransition(false, active.id, active.name, "exit", nowMs)
            }
            return null
        }

        if (suppressedPlaceId.isNotEmpty()) {
            val sup = places.firstOrNull { it.id == suppressedPlaceId }
            if (sup == null) {
                suppressedPlaceId = ""
                suppressExitHits = 0
                suppressExitSinceAt = 0L
            } else {
                val wifiStill = !wifiHash.isNullOrEmpty() && wifiHash in sup.wifiHashes
                if (wifiStill) {
                    suppressExitHits = 0
                    suppressExitSinceAt = 0L
                } else if (lat != null && lon != null && (accuracyM == null || accuracyM <= EXIT_MAX_ACC_M)) {
                    val d = GeoMath.haversineMeters(lat, lon, sup.lat, sup.lon)
                    if (d <= sup.exitRadiusM) {
                        suppressExitHits = 0
                        suppressExitSinceAt = 0L
                    } else {
                        if (suppressExitHits == 0) suppressExitSinceAt = nowMs
                        suppressExitHits++
                        if (suppressExitHits >= EXIT_MIN_HITS && nowMs - suppressExitSinceAt >= EXIT_MIN_DURATION_MS) {
                            suppressedPlaceId = ""
                            suppressExitHits = 0
                            suppressExitSinceAt = 0L
                        }
                    }
                }
            }
        }

        val candidates = places.filter { p ->
            p.enabled &&
                p.id != suppressedPlaceId &&
                (p.schedule == null || p.schedule.matches(dayOfWeekIso, minuteOfDay))
        }
        if (candidates.isEmpty()) {
            clearPendingEnter()
            return null
        }

        if (!wifiHash.isNullOrEmpty()) {
            val wifiHit = candidates.firstOrNull { wifiHash in it.wifiHashes }
            if (wifiHit != null) {
                activate(wifiHit)
                return ZoneTransition(true, wifiHit.id, wifiHit.name, "enter", nowMs)
            }
        }

        if (lat == null || lon == null || (accuracyM != null && accuracyM > ENTER_MAX_ACC_M)) {
            return null
        }
        val gpsHit = candidates
            .map { it to GeoMath.haversineMeters(lat, lon, it.lat, it.lon) }
            .filter { (p, d) -> d <= p.radiusM }
            .minByOrNull { it.second }
            ?.first

        if (gpsHit == null) {
            clearPendingEnter()
            return null
        }

        if (pendingEnterPlaceId == gpsHit.id) {
            pendingEnterHits++
        } else {
            pendingEnterPlaceId = gpsHit.id
            pendingEnterHits = 1
            pendingEnterFirstAt = nowMs
        }

        if (pendingEnterHits >= ENTER_MIN_HITS || nowMs - pendingEnterFirstAt >= ENTER_MIN_DURATION_MS) {
            activate(gpsHit)
            return ZoneTransition(true, gpsHit.id, gpsHit.name, "enter", nowMs)
        }
        return null
    }

    private fun activate(p: AutoPrivacyPlaceModel) {
        zoneActive = true
        activePlaceId = p.id
        activePlaceName = p.name
        clearPendingEnter()
        clearPendingExit()
    }

    private fun clearActive() {
        zoneActive = false
        activePlaceId = ""
        activePlaceName = ""
        clearPendingEnter()
        clearPendingExit()
    }

    private fun clearPendingEnter() {
        pendingEnterPlaceId = ""
        pendingEnterHits = 0
        pendingEnterFirstAt = 0L
    }

    private fun clearPendingExit() {
        pendingExitHits = 0
        pendingExitSinceAt = 0L
    }
}
