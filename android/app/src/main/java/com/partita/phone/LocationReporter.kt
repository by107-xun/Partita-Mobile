package com.partita.phone

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import org.json.JSONObject
import java.util.Locale

class LocationReporter(private val ctx: Context, private val outbox: Outbox, private val onNew: () -> Unit) : LocationListener {
    companion object {
        private const val TAG = "Partita"
        private const val PREFS = "where"
        private const val MIN_MS = 15 * 60_000L
        private const val MOVE_MIN_MS = 2 * 60_000L
        private const val MIN_M = 80f

        fun enabled(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("on", true)
        fun setEnabled(ctx: Context, on: Boolean) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("on", on).apply()
        fun hasPermission(ctx: Context) = ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ctx.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        fun hasBackground(ctx: Context) = Build.VERSION.SDK_INT < 29 ||
            ctx.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
    }

    private val thread = HandlerThread("where").apply { start() }
    private val handler = Handler(thread.looper)
    private val lm = ctx.getSystemService(LocationManager::class.java)
    private var last: Location? = null
    private var running = false

    fun start() {
        val needZone = AutoPrivacyStore.hasEnabledPlaces(ctx)
        if (!enabled(ctx) && !needZone) { stop(); return }
        if (running || !hasPermission(ctx)) return
        val hasFused = Build.VERSION.SDK_INT >= 31 && lm.allProviders.contains(LocationManager.FUSED_PROVIDER)
        val providers = buildList {
            if (hasFused) {
                add(LocationManager.FUSED_PROVIDER)
            } else {
                add(LocationManager.NETWORK_PROVIDER)
                add(LocationManager.GPS_PROVIDER)
            }
        }.filter { lm.allProviders.contains(it) }
        try {
            for (p in providers) lm.requestLocationUpdates(p, MOVE_MIN_MS, MIN_M, this, thread.looper)
            running = true
            handler.post {
                val initLoc = providers.mapNotNull { p -> try { lm.getLastKnownLocation(p) } catch (_: SecurityException) { null } }
                    .maxByOrNull { it.time }?.takeIf { System.currentTimeMillis() - it.time < 30 * 60_000 }
                if (initLoc != null) onLocationChanged(initLoc)
            }
            Log.i(TAG, "定位：开了（${providers.joinToString()}）")
        } catch (e: SecurityException) {
            Log.w(TAG, "定位：没权限", e)
        }
    }

    fun latestKnownForZone(maxAgeMs: Long = 15 * 60_000L): Location? {
        if (!hasPermission(ctx)) return null
        val providers = buildList {
            if (Build.VERSION.SDK_INT >= 31) add(LocationManager.FUSED_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
            add(LocationManager.GPS_PROVIDER)
        }.filter { lm.allProviders.contains(it) }
        val now = System.currentTimeMillis()
        return providers.mapNotNull { p -> try { lm.getLastKnownLocation(p) } catch (_: SecurityException) { null } }
            .maxByOrNull { it.time }
            ?.takeIf { now - it.time <= maxAgeMs }
    }

    fun stop() {
        if (running) lm.removeUpdates(this)
        running = false
    }

    fun release() { stop(); thread.quitSafely() }

    override fun onLocationChanged(loc: Location) {
        PhoneService.evaluateAutoPrivacyLocation(loc)
        if (PhoneService.privacy || !enabled(ctx)) return
        val prev = last
        if (prev != null && loc.time - prev.time < MIN_MS && loc.distanceTo(prev) < MIN_M && loc.accuracy >= prev.accuracy - 25f) return
        last = loc
        val speedMps = if (loc.hasSpeed() && loc.speed >= 0f && loc.speed < 100f) {
            kotlin.math.round(loc.speed * 100.0) / 100.0
        } else null
        val speedAccMps = if (Build.VERSION.SDK_INT >= 26 && loc.hasSpeedAccuracy() && loc.speedAccuracyMetersPerSecond >= 0f && loc.speedAccuracyMetersPerSecond < 50f) {
            kotlin.math.round(loc.speedAccuracyMetersPerSecond * 100.0) / 100.0
        } else null
        placeOf(loc) { place ->
            val e = JSONObject().put("type", "where").put("lat", loc.latitude).put("lon", loc.longitude)
                .put("accuracyM", loc.accuracy.toDouble()).put("datum", "wgs84").put("atMs", loc.time)
            if (speedMps != null) e.put("speedMps", speedMps)
            if (speedAccMps != null) e.put("speedAccMps", speedAccMps)
            if (!place.isNullOrBlank()) e.put("place", place)
            Log.i(TAG, "定位：报一次${if (place.isNullOrBlank()) "（没换出地名）" else "（换出了地名）"}${if (speedMps != null) " speed=${speedMps}m/s" else ""}")
            outbox.addEvent(e)
            onNew()
        }
    }

    private fun placeOf(loc: Location, done: (String?) -> Unit) {
        if (!Geocoder.isPresent()) { done(null); return }
        val g = Geocoder(ctx, Locale.CHINA)
        fun fmt(a: Address?): String? {
            if (a == null) return null
            val parts = listOfNotNull(a.locality, a.subLocality, a.thoroughfare, a.featureName?.takeIf { it != a.thoroughfare && it.length <= 12 })
            val s = parts.distinct().joinToString("").ifBlank { a.getAddressLine(0) ?: "" }
            return s.take(40).ifBlank { null }
        }
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                g.getFromLocation(loc.latitude, loc.longitude, 1, object : Geocoder.GeocodeListener {
                    override fun onGeocode(list: MutableList<Address>) = done(fmt(list.firstOrNull()))
                    override fun onError(errorMessage: String?) = done(null)
                })
            } else {
                @Suppress("DEPRECATION")
                done(fmt(g.getFromLocation(loc.latitude, loc.longitude, 1)?.firstOrNull()))
            }
        } catch (e: Exception) { done(null) }
    }

    @Deprecated("老接口，留空")
    override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) {}
    override fun onProviderEnabled(provider: String) {}
    override fun onProviderDisabled(provider: String) {}
}
