package com.partita.phone

import android.content.Context
import android.content.pm.PackageManager
import android.health.connect.HealthConnectException
import android.health.connect.HealthConnectManager
import android.health.connect.ReadRecordsRequestUsingFilters
import android.health.connect.ReadRecordsResponse
import android.health.connect.TimeInstantRangeFilter
import android.health.connect.datatypes.HeartRateRecord
import android.health.connect.datatypes.SleepSessionRecord
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.OutcomeReceiver
import androidx.annotation.RequiresApi
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.util.concurrent.Executors

class HealthReporter(
    private val ctx: Context,
    private val send: (JSONObject) -> Boolean,
) {
    companion object {
        private const val PREFS = "health_reporter"
        private const val TICK_MS = 30 * 60_000L
        const val PERM_READ_SLEEP = "android.permission.health.READ_SLEEP"
        const val PERM_READ_HR = "android.permission.health.READ_HEART_RATE"
        const val PERM_READ_BG = "android.permission.health.READ_HEALTH_DATA_IN_BACKGROUND"

        fun supported(): Boolean = Build.VERSION.SDK_INT >= 34

        fun requiresBackgroundPermission(): Boolean = Build.VERSION.SDK_INT >= 35

        fun enabled(ctx: Context): Boolean =
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("on", false)

        fun setEnabled(ctx: Context, on: Boolean) {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("on", on).apply()
        }

        fun hasAnyPermission(ctx: Context): Boolean {
            if (!supported()) return false
            return ctx.checkSelfPermission(PERM_READ_SLEEP) == PackageManager.PERMISSION_GRANTED ||
                ctx.checkSelfPermission(PERM_READ_HR) == PackageManager.PERMISSION_GRANTED
        }

        fun hasBackgroundPermission(ctx: Context): Boolean {
            if (!requiresBackgroundPermission()) return true
            return ctx.checkSelfPermission(PERM_READ_BG) == PackageManager.PERMISSION_GRANTED
        }

        fun hasAllPermissions(ctx: Context): Boolean {
            if (!supported()) return false
            return ctx.checkSelfPermission(PERM_READ_SLEEP) == PackageManager.PERMISSION_GRANTED &&
                ctx.checkSelfPermission(PERM_READ_HR) == PackageManager.PERMISSION_GRANTED &&
                hasBackgroundPermission(ctx)
        }
    }

    private val thread = HandlerThread("health-reporter").apply { start() }
    private val handler = Handler(thread.looper)
    private val exec = Executors.newSingleThreadExecutor()
    private var running = false
    private var lastSyncAt = 0L

    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            syncNow(force = false)
            handler.postDelayed(this, TICK_MS)
        }
    }

    fun start() {
        if (!supported() || !enabled(ctx)) {
            stop()
            return
        }
        if (running) {
            handler.post { syncNow(force = true) }
            return
        }
        running = true
        DebugLog.i("健康同步：已开（Health Connect 只读）")
        handler.postDelayed(tick, 5_000)
    }

    fun stop() {
        if (!running) return
        running = false
        handler.removeCallbacks(tick)
    }

    fun release() {
        stop()
        thread.quitSafely()
        exec.shutdownNow()
    }

    fun kick() {
        if (running) handler.post { syncNow(force = true) }
    }

    private fun syncNow(force: Boolean) {
        if (!supported() || !enabled(ctx) || PhoneService.privacy) return
        if (!hasAnyPermission(ctx)) return
        val now = System.currentTimeMillis()
        if (!force && now - lastSyncAt < 10 * 60_000L) return
        if (Build.VERSION.SDK_INT >= 34) {
            readHealthConnect(now)
        }
    }

    @RequiresApi(34)
    private fun readHealthConnect(nowMs: Long) {
        val hc = try { ctx.getSystemService(HealthConnectManager::class.java) } catch (_: Exception) { null }
            ?: return
        val canSleep = ctx.checkSelfPermission(PERM_READ_SLEEP) == PackageManager.PERMISSION_GRANTED
        val canHr = ctx.checkSelfPermission(PERM_READ_HR) == PackageManager.PERMISSION_GRANTED
        if (!canSleep && !canHr) return

        val sleepArr = JSONArray()
        var hrObj: JSONObject? = null
        var remaining = (if (canSleep) 1 else 0) + (if (canHr) 1 else 0)

        val finishOne: () -> Unit = {
            synchronized(this) {
                remaining--
                if (remaining == 0 && running && enabled(ctx) && !PhoneService.privacy) {
                    if (sleepArr.length() > 0 || hrObj != null) {
                        val payload = JSONObject()
                            .put("type", "health")
                            .put("sleep", sleepArr)
                            .put("source", "HealthConnect")
                            .put("at", System.currentTimeMillis())
                        if (hrObj != null) payload.put("heartRate", hrObj)
                        if (send(payload)) {
                            lastSyncAt = System.currentTimeMillis()
                            DebugLog.i("健康同步：已上报 睡眠 ${sleepArr.length()} 段${if (hrObj != null) " · 心率 ${hrObj!!.optInt("bpm")} bpm" else ""}")
                        }
                    }
                }
            }
        }

        if (canSleep) {
            try {
                val filter = TimeInstantRangeFilter.Builder()
                    .setStartTime(Instant.ofEpochMilli(nowMs - 48 * 3_600_000L))
                    .setEndTime(Instant.ofEpochMilli(nowMs))
                    .build()
                val req = ReadRecordsRequestUsingFilters.Builder(SleepSessionRecord::class.java)
                    .setTimeRangeFilter(filter)
                    .build()
                hc.readRecords(req, exec, object : OutcomeReceiver<ReadRecordsResponse<SleepSessionRecord>, HealthConnectException> {
                    override fun onResult(result: ReadRecordsResponse<SleepSessionRecord>) {
                        synchronized(this@HealthReporter) {
                            for (rec in result.records.takeLast(12)) {
                                val s = rec.startTime.toEpochMilli()
                                val e = rec.endTime.toEpochMilli()
                                if (e > s) sleepArr.put(JSONObject().put("startMs", s).put("endMs", e))
                            }
                        }
                        finishOne()
                    }
                    override fun onError(error: HealthConnectException) {
                        DebugLog.i("健康同步：读睡眠失败（${error.message}）")
                        finishOne()
                    }
                })
            } catch (e: Exception) {
                DebugLog.i("健康同步：读睡眠异常（${e.message}）")
                finishOne()
            }
        }

        if (canHr) {
            try {
                val filter = TimeInstantRangeFilter.Builder()
                    .setStartTime(Instant.ofEpochMilli(nowMs - 12 * 3_600_000L))
                    .setEndTime(Instant.ofEpochMilli(nowMs))
                    .build()
                val req = ReadRecordsRequestUsingFilters.Builder(HeartRateRecord::class.java)
                    .setTimeRangeFilter(filter)
                    .build()
                hc.readRecords(req, exec, object : OutcomeReceiver<ReadRecordsResponse<HeartRateRecord>, HealthConnectException> {
                    override fun onResult(result: ReadRecordsResponse<HeartRateRecord>) {
                        var latestBpm = 0L
                        var latestAt = 0L
                        for (rec in result.records) {
                            for (sample in rec.samples) {
                                val at = sample.time.toEpochMilli()
                                if (at >= latestAt && sample.beatsPerMinute in 30..230) {
                                    latestAt = at
                                    latestBpm = sample.beatsPerMinute
                                }
                            }
                        }
                        synchronized(this@HealthReporter) {
                            if (latestBpm > 0 && latestAt > 0) {
                                hrObj = JSONObject().put("bpm", latestBpm.toInt()).put("atMs", latestAt)
                            }
                        }
                        finishOne()
                    }
                    override fun onError(error: HealthConnectException) {
                        DebugLog.i("健康同步：读心率失败（${error.message}）")
                        finishOne()
                    }
                })
            } catch (e: Exception) {
                DebugLog.i("健康同步：读心率异常（${e.message}）")
                finishOne()
            }
        }
    }
}
