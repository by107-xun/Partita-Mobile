package com.partita.phone

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

object AutoPrivacyStore {
    private const val FILE_NAME = "auto_privacy_places.json"

    @Volatile
    private var cached: List<AutoPrivacyPlaceModel>? = null

    private fun file(ctx: Context): File = File(ctx.filesDir, FILE_NAME)

    @Synchronized
    fun load(ctx: Context): List<AutoPrivacyPlaceModel> {
        cached?.let { return it }
        val f = file(ctx)
        if (!f.exists()) {
            cached = emptyList()
            return emptyList()
        }
        val list = try {
            val arr = JSONArray(f.readText())
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    AutoPrivacyPlaceModel.fromJson(obj)?.let { add(it) }
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
        cached = list
        return list
    }

    @Synchronized
    fun save(ctx: Context, places: List<AutoPrivacyPlaceModel>) {
        cached = places
        try {
            val arr = JSONArray()
            for (p in places) arr.put(p.toJson())
            val target = file(ctx)
            val tmp = File(ctx.filesDir, "$FILE_NAME.tmp")
            tmp.writeText(arr.toString())
            if (!tmp.renameTo(target)) {
                target.writeText(arr.toString())
                tmp.delete()
            }
        } catch (_: Exception) {
        }
    }

    fun parseFromWire(arr: JSONArray?): List<AutoPrivacyPlaceModel> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                AutoPrivacyPlaceModel.fromJson(obj)?.let { add(it) }
            }
        }
    }

    fun hasEnabledPlaces(ctx: Context): Boolean = load(ctx).any { it.enabled }

    @Volatile
    private var cachedWifiHash: String? = null

    fun updateWifiFromCapabilities(caps: NetworkCapabilities?) {
        if (caps == null || !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
            cachedWifiHash = null
            return
        }
        val hash = hashFromCapabilities(caps)
        if (hash != null) cachedWifiHash = hash
    }

    fun clearCachedWifi() {
        cachedWifiHash = null
    }

    private fun hashFromCapabilities(caps: NetworkCapabilities): String? {
        val info = if (Build.VERSION.SDK_INT >= 29) caps.transportInfo as? WifiInfo else null
        val rawSsid = info?.ssid?.trim()?.removeSurrounding("\"") ?: ""
        val rawBssid = info?.bssid?.trim()?.lowercase() ?: ""
        val key = when {
            rawSsid.isNotEmpty() && !rawSsid.equals("<unknown ssid>", ignoreCase = true) -> "ssid:$rawSsid"
            rawBssid.isNotEmpty() && rawBssid != "02:00:00:00:00:00" -> "bssid:$rawBssid"
            else -> return null
        }
        return sha256Hex16(key)
    }

    fun currentWifiHash(ctx: Context): String? {
        return try {
            val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return null
            val net = cm.activeNetwork ?: run { cachedWifiHash = null; return null }
            val caps = cm.getNetworkCapabilities(net) ?: run { cachedWifiHash = null; return null }
            if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                cachedWifiHash = null
                return null
            }
            val live = hashFromCapabilities(caps)
            if (live != null) {
                cachedWifiHash = live
                return live
            }
            cachedWifiHash
        } catch (_: Exception) {
            null
        }
    }

    private fun sha256Hex16(s: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(16)
        for (i in 0 until 8) {
            val b = digest[i].toInt() and 0xff
            if (b < 16) sb.append('0')
            sb.append(b.toString(16))
        }
        return sb.toString()
    }
}
