package com.partita.phone

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import org.json.JSONObject

class StepReporter(private val ctx: Context, private val outbox: Outbox, private val onNew: () -> Unit) : SensorEventListener {
    companion object {
        private const val PREFS = "steps"
        private const val TICK_MS = 5 * 60_000L
        private const val LATENCY_US = 5 * 60 * 1_000_000
        private const val MIN_DELTA = 30L
        private const val MAX_WAIT_MS = 30 * 60_000L
        fun enabled(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("on", true)
        fun setEnabled(ctx: Context, on: Boolean) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("on", on).apply()
        fun hasPermission(ctx: Context) = Build.VERSION.SDK_INT < 29 ||
            ctx.checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED
    }

    private val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val thread = HandlerThread("steps").apply { start() }
    private val handler = Handler(thread.looper)
    private val sm = ctx.getSystemService(SensorManager::class.java)
    private val sensor: Sensor? = sm.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)
    @Volatile private var latest = -1L
    private var running = false

    private val tick = object : Runnable {
        override fun run() {
            sm.flush(this@StepReporter)
            handler.postDelayed({ evaluate() }, 2_000)
            handler.postDelayed(this, TICK_MS)
        }
    }

    fun start() {
        if (!enabled(ctx)) { stop(); return }
        if (running || !hasPermission(ctx)) return
        if (sensor == null) { DebugLog.i("计步：这台手机没有计步传感器"); return }
        running = sm.registerListener(this, sensor, SensorManager.SENSOR_DELAY_NORMAL, LATENCY_US, handler)
        DebugLog.i(if (running) "计步：开了" else "计步：传感器开不了")
        if (running) handler.postDelayed(tick, 10_000)
    }

    fun stop() {
        if (!running) return
        running = false
        handler.removeCallbacks(tick)
        sm.unregisterListener(this)
    }

    fun release() { stop(); thread.quitSafely() }

    @Volatile var lastStepAt = 0L
        private set
    val active: Boolean get() = running

    override fun onSensorChanged(e: SensorEvent) {
        val v = e.values[0].toLong()
        if (latest >= 0 && v > latest) lastStepAt = System.currentTimeMillis()
        latest = v
    }
    override fun onAccuracyChanged(s: Sensor?, a: Int) {}

    private fun evaluate() {
        val total = latest
        if (total < 0 || !enabled(ctx)) return
        val base = prefs.getLong("base", -1L)
        val now = System.currentTimeMillis()
        val since = prefs.getLong("at", now)
        if (base < 0 || PhoneService.privacy) { prefs.edit().putLong("base", total).putLong("at", now).apply(); return }
        val delta = if (total < base) total else total - base
        if (delta < MIN_DELTA && !(delta > 0 && now - since >= MAX_WAIT_MS)) return
        outbox.addEvent(JSONObject().put("type", "steps").put("delta", delta).put("total", total).put("sinceMs", since).put("atMs", now))
        prefs.edit().putLong("base", total).putLong("at", now).apply()
        DebugLog.i("计步：这段 $delta 步")
        onNew()
    }
}
