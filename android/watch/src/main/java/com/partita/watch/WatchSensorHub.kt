package com.partita.watch

import android.Manifest
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.TriggerEvent
import android.hardware.TriggerEventListener
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import com.partita.phone.DebugLog
import com.partita.phone.WatchActigraphy
import com.partita.phone.WatchHrv
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

class WatchSensorHub(
    private val ctx: Context,
    private val onReport: (JSONObject) -> Unit,
    private val onSteps: (steps: Int, sinceMs: Long, atMs: Long) -> Unit,
    private val onChanged: () -> Unit,
    private val isPrivacyOn: () -> Boolean = { false },
) : SensorEventListener {

    companion object {
        private const val TYPE_OPPO_WRIST_TEMP = 69815
        private const val TYPE_PPG_SENSOR = 65572
        private const val TYPE_PPG_HRM = 69632
        private const val TYPE_PPG_WEAR = 69634
        private const val TYPE_CAP_POLL = 69635
        private const val TYPE_CAP_SENSOR = 69637
        private const val TYPE_PPG_RAW_G0 = 69801
        private const val TYPE_PPG_RAW_G1 = 69814
        private const val TYPE_OPPO_STATUS = 69818
        private const val TYPE_OPPO_MICRO_MOTION = 69819
        private const val TYPE_WRIST_TILT_GESTURE = 26

        private const val PERIODIC_MS = 10 * 60_000L
        private const val HRV_AUTO_INTERVAL_MS = 30 * 60_000L
        private const val BURST_HR_MS = 18_000L
        private const val BURST_HRV_MS = 36_000L
        private const val PPG_FALLBACK_CHECK_MS = 4_500L
        private const val BARO_WINDOW_MS = 45_000L
        private const val BARO_PERIOD_US = 1_000_000
        private const val BARO_BATCH_US = 10_000_000
        private const val SIG_MOTION_REARM_MS = 45_000L
        private const val WRIST_TILT_DEBOUNCE_MS = 15_000L
        private const val ACCEL_PERIOD_US = 80_000
        private const val ACCEL_BATCH_US = 30_000_000
        private const val PPG_PERIOD_US = 20_000
        private const val PPG_MIN_DT_NS = 14_000_000L
        private const val MAX_PPG_SAMPLES = 4_000
    }

    private val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val main = Handler(Looper.getMainLooper())
    private val actigraphy = WatchActigraphy()

    private val llobSensor: Sensor? = findSensor(Sensor.TYPE_LOW_LATENCY_OFFBODY_DETECT, wakeUpPreferred = true)
    private val hrSensor: Sensor? = findSensor(Sensor.TYPE_HEART_RATE)
    private val wristTempSensor: Sensor? = findSensor(TYPE_OPPO_WRIST_TEMP)
    private val accelSensor: Sensor? = findSensor(Sensor.TYPE_ACCELEROMETER)
    private val stepSensor: Sensor? = findSensor(Sensor.TYPE_STEP_COUNTER)
    private val stepDetectorSensor: Sensor? = findSensor(Sensor.TYPE_STEP_DETECTOR)
    private val sigMotionSensor: Sensor? = findSensor(Sensor.TYPE_SIGNIFICANT_MOTION, wakeUpPreferred = true)
    private val wristTiltSensor: Sensor? = findSensor(TYPE_WRIST_TILT_GESTURE, wakeUpPreferred = true)
    private val pressureSensor: Sensor? = findSensor(Sensor.TYPE_PRESSURE)
    private val lightSensor: Sensor? = findSensor(Sensor.TYPE_LIGHT)
    private val microMotionSensor: Sensor? = findSensor(TYPE_OPPO_MICRO_MOTION)
    private val oppoStatusSensor: Sensor? = findSensor(TYPE_OPPO_STATUS)
    private val ppgWearSensor: Sensor? = findSensor(TYPE_PPG_WEAR)
    private val capPollSensor: Sensor? = findSensor(TYPE_CAP_POLL)
    private val capSensor: Sensor? = findSensor(TYPE_CAP_SENSOR)

    private val ppgCandidates: List<Sensor> = listOfNotNull(
        findSensor(TYPE_PPG_RAW_G0),
        findSensor(TYPE_PPG_RAW_G1),
        findSensor(TYPE_PPG_HRM),
        findSensor(TYPE_PPG_SENSOR),
    ).distinctBy { it.type }

    private var preferredPpgIdx = 0
    private var activePpgSensor: Sensor? = null

    private var llobOnWrist: Boolean? = null
    @Volatile var charging: Boolean = false; private set
    @Volatile var plugged: String = "none"; private set
    @Volatile var onWrist: Boolean? = null; private set
    @Volatile var heartRateBpm: Int? = null; private set
    @Volatile var heartRateAt: Long = 0L; private set
    @Volatile var hrvRmssdMs: Float? = null; private set
    @Volatile var hrvSdnnMs: Float? = null; private set
    @Volatile var hrvQuality: Float? = null; private set
    @Volatile var hrvValidBeats: Int = 0; private set
    @Volatile var hrvAt: Long = 0L; private set
    @Volatile var hrvSourceNote: String = ""; private set
    @Volatile var wristTempC: Float? = null; private set
    @Volatile var wristBodyTempC: Float? = null; private set
    @Volatile var wristAmbTempC: Float? = null; private set
    @Volatile var wristTempAt: Long = 0L; private set
    @Volatile var wristTempRawNote: String = ""; private set
    @Volatile var pressureHpa: Float? = null; private set
    @Volatile var altitudeDeltaM: Float = 0f; private set
    @Volatile var pressureTrend3hHpa: Float? = null; private set
    @Volatile var ambientLux: Float? = null; private set
    @Volatile var ambientLuxAt: Long = 0L; private set
    @Volatile var batteryPct: Int = -1; private set
    @Volatile var activityState: String = WatchActigraphy.STATE_STILL; private set
    @Volatile var motionHint: String = WatchActigraphy.HINT_STILL; private set
    @Volatile var cadenceSpm: Int = 0; private set
    @Volatile var angleDeltaDeg: Float = 0f; private set
    @Volatile var walkRhythm: Float = 0f; private set
    @Volatile var stillMin: Int = 0; private set
    @Volatile var ongoingSleepMin: Int = 0; private set
    @Volatile var motionMg: Float = 0f; private set
    @Volatile var lastWristTiltAt: Long = 0L; private set
    @Volatile var lastSigMotionAt: Long = 0L; private set
    @Volatile var glanceSeenAt: Long = 0L; private set
    @Volatile var measuring: Boolean = false; private set
    @Volatile var lastMeasureAt: Long = 0L; private set
    @Volatile var statusNote: String = "待命"; private set

    private var started = false
    private var stepRegistered = false
    private var wristTiltRegistered = false
    private var probeGen = 0
    private val hrvExec = Executors.newSingleThreadExecutor { r -> Thread(r, "watch-hrv").apply { isDaemon = true } }
    private var burstActive = false
    private var burstWithHrv = false
    private var burstManual = false
    private var burstStartAtMs = 0L
    private var burstHrSum = 0
    private var burstHrCnt = 0
    private var burstValidHrSeen = false
    private var burstSkinTempC: Float? = null
    private var burstAmbTempC: Float? = null
    private var lastMotionSeenAtMs = 0L
    private var baroWindowActive = false
    private var lastBaroWindowStartAt = 0L
    private var lastQuickPushAt = 0L
    private var periodicTickCount = 0
    private var wristTempSamples = 0
    private var lastHrPushAt = 0L
    private var lastStepCounter = -1f
    private var lastStepAt = 0L
    private var batteryReceiverRegistered = false

    private var ppgTs = LongArray(0)
    private var ppgCols = Array(4) { DoubleArray(0) }
    private var ppgCount = 0
    private var ppgColCount = 0
    private var ppgColOffset = 0
    private var ppgLastKeepTsNs = 0L
    private var ppgFirstLogs = 0
    private var ppgTriedMask = 0

    private var probeActive = false
    private val probeLock = Any()
    private class ProbeStats(val name: String, val type: Int, val registered: Boolean) {
        var count = 0
        var firstTsNs = 0L
        var lastTsNs = 0L
        var dims = 0
        val samples = mutableListOf<String>()
        val mins = DoubleArray(6) { Double.POSITIVE_INFINITY }
        val maxs = DoubleArray(6) { Double.NEGATIVE_INFINITY }
        val sums = DoubleArray(6)
        val sumSqs = DoubleArray(6)
    }
    private val probeStats = LinkedHashMap<Int, ProbeStats>()
    private var probeSensorsRegistered = mutableListOf<Sensor>()

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent == null) return
            val prevCharging = charging
            val prevPlugged = plugged
            applyBatteryIntent(intent)
            if (charging != prevCharging || plugged != prevPlugged) {
                syncWristTiltRegistration()
                DebugLog.i("电源状态变化：charging=$charging ($plugged) 电量=$batteryPct% LLOB=$llobOnWrist")
                if (charging && burstActive && !probeActive) {
                    stopBurst("已放上充电座，停止测量省电")
                } else {
                    if (prevCharging && !charging) {
                        llobOnWrist = null
                        onWrist = null
                        actigraphy.updateContext(onWrist = null, charging = false)
                        reregisterLlob()
                        main.postDelayed({
                            if (started && !charging && !probeActive && !burstActive) {
                                startBurst(includeHrv = false, manual = false, reason = "离座佩戴复核")
                            }
                        }, 12_000L)
                    }
                    pushHealthReport()
                    onChanged()
                }
            }
        }
    }

    private var tickWakeLock: PowerManager.WakeLock? = null

    private fun acquireTickWakeLock(timeoutMs: Long = 45_000L) {
        try {
            val pm = ctx.getSystemService(PowerManager::class.java) ?: return
            val wl = tickWakeLock ?: pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "partita:watch_periodic").apply {
                setReferenceCounted(false)
                tickWakeLock = this
            }
            wl.acquire(timeoutMs)
        } catch (_: Exception) { }
    }

    private fun releaseTickWakeLock() {
        try {
            tickWakeLock?.let { if (it.isHeld) it.release() }
        } catch (_: Exception) { }
    }

    private fun periodicAlarmPi(): PendingIntent = PendingIntent.getBroadcast(
        ctx,
        1042,
        Intent(ctx, WatchAlarmReceiver::class.java).setAction(WatchService.ACTION_PERIODIC_TICK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun scheduleNextPeriodic(delayMs: Long = PERIODIC_MS) {
        if (!started && delayMs == PERIODIC_MS) return
        main.removeCallbacks(periodicTask)
        val am = ctx.getSystemService(AlarmManager::class.java)
        if (am != null) {
            try {
                am.setAndAllowWhileIdle(
                    AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    SystemClock.elapsedRealtime() + delayMs,
                    periodicAlarmPi(),
                )
                return
            } catch (_: Exception) { }
        }
        if (started) main.postDelayed(periodicTask, delayMs)
    }

    fun scheduleReviveSoon(delayMs: Long = 3_000L) {
        scheduleNextPeriodic(delayMs)
    }

    fun onPeriodicAlarmTick() {
        if (!started) return
        acquireTickWakeLock(45_000L)
        main.removeCallbacks(periodicTask)
        main.post(periodicTask)
    }

    private fun cancelPeriodicAlarm() {
        main.removeCallbacks(periodicTask)
        try {
            ctx.getSystemService(AlarmManager::class.java)?.cancel(periodicAlarmPi())
        } catch (_: Exception) { }
    }

    private val periodicTask = object : Runnable {
        override fun run() {
            if (!started) return
            acquireTickWakeLock(45_000L)
            periodicTickCount++
            try { accelSensor?.let { sm.flush(this@WatchSensorHub) } } catch (_: Exception) { }
            refreshActigraphySnapshot()
            if (!charging && !probeActive) reregisterLlob()

            val now = System.currentTimeMillis()
            val movedRecently = lastMotionSeenAtMs > 0L && now - lastMotionSeenAtMs <= PERIODIC_MS + 60_000L
            val canMeasureOptical = !charging && (onWrist != false || movedRecently)
            if (canMeasureOptical && !probeActive) {
                val hrvDue = hrvAt == 0L || now - hrvAt >= HRV_AUTO_INTERVAL_MS
                val wantHrv = hrvDue &&
                    onWrist == true &&
                    ppgCandidates.isNotEmpty() &&
                    actigraphy.isStillForPpg()
                startBurst(
                    includeHrv = wantHrv,
                    manual = false,
                    reason = if (wantHrv) "定时静止采样(心率/HRV/腕温)" else "定时低功耗采样",
                )
                if (!burstActive) releaseTickWakeLock()
            } else {
                refreshBatteryAndPush()
                releaseTickWakeLock()
            }
            scheduleNextPeriodic()
        }
    }

    private fun reregisterLlob() {
        val s = llobSensor ?: return
        try { sm.unregisterListener(this, s) } catch (_: Exception) { }
        try { sm.registerListener(this, s, SensorManager.SENSOR_DELAY_NORMAL) } catch (_: Exception) { }
    }

    private val stopBurstTask = Runnable { stopBurst("采样完成") }
    private val stopBaroWindowTask = Runnable { stopBaroWindow() }
    private val rearmSigMotionTask = Runnable { armSigMotion() }

    private val sigMotionListener = object : TriggerEventListener() {
        override fun onTrigger(event: TriggerEvent?) {
            main.post { handleSignificantMotion() }
        }
    }

    private fun armSigMotion() {
        if (!started || probeActive) return
        val s = sigMotionSensor ?: return
        try {
            sm.requestTriggerSensor(sigMotionListener, s)
        } catch (_: Exception) { }
    }

    private fun handleSignificantMotion() {
        if (!started || probeActive) return
        val now = System.currentTimeMillis()
        val prevStillMin = stillMin
        lastSigMotionAt = now
        if (!charging) lastMotionSeenAtMs = now
        actigraphy.onSignificantMotion(now)
        refreshActigraphySnapshot()
        DebugLog.i("⚡ 大幅移动触发 Significant_motion (prevStill=${prevStillMin}m, charging=$charging)")
        if (!charging) {
            startBaroAndLightWindow("大幅移动")
            if (prevStillMin >= 15 && now - lastQuickPushAt >= 60_000L) {
                lastQuickPushAt = now
                pushHealthReport()
                onChanged()
            }
        }
        main.removeCallbacks(rearmSigMotionTask)
        main.postDelayed(rearmSigMotionTask, SIG_MOTION_REARM_MS)
    }

    private fun startBaroAndLightWindow(reason: String) {
        if (!started || probeActive || charging || baroWindowActive) return
        val now = System.currentTimeMillis()
        if (now - lastBaroWindowStartAt < 90_000L) return
        baroWindowActive = true
        lastBaroWindowStartAt = now
        pressureSensor?.let {
            try { sm.registerListener(this, it, BARO_PERIOD_US, BARO_BATCH_US) } catch (_: Exception) { }
        }
        lightSensor?.let {
            try { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) } catch (_: Exception) { }
        }
        DebugLog.i("气压/光线低功耗短窗开启（$reason，45s FIFO）")
        main.removeCallbacks(stopBaroWindowTask)
        main.postDelayed(stopBaroWindowTask, BARO_WINDOW_MS)
    }

    private fun stopBaroWindow() {
        if (!baroWindowActive) return
        baroWindowActive = false
        main.removeCallbacks(stopBaroWindowTask)
        if (!burstActive && !probeActive) {
            pressureSensor?.let { try { sm.unregisterListener(this, it) } catch (_: Exception) { } }
            lightSensor?.let { try { sm.unregisterListener(this, it) } catch (_: Exception) { } }
        }
        refreshActigraphySnapshot()
        val now = System.currentTimeMillis()
        if (!charging && abs(altitudeDeltaM) >= 2.5f && now - lastQuickPushAt >= 45_000L) {
            lastQuickPushAt = now
            pushHealthReport()
            onChanged()
        }
    }

    private val ppgFallbackTask = Runnable {
        if (!burstActive || !burstWithHrv || probeActive) return@Runnable
        if (ppgCount >= 10) return@Runnable
        val cur = activePpgSensor
        DebugLog.i("PPG 通道 ${cur?.name}(${cur?.type}) 无事件输出，尝试切换下一候选通道")
        tryNextPpgCandidate()
    }

    private fun findSensor(type: Int, wakeUpPreferred: Boolean = false): Sensor? {
        if (wakeUpPreferred) {
            sm.getDefaultSensor(type, true)?.let { return it }
        }
        return sm.getDefaultSensor(type) ?: sm.getSensorList(type).firstOrNull()
    }

    fun hasBodySensorsPermission(): Boolean =
        ctx.checkSelfPermission(Manifest.permission.BODY_SENSORS) == PackageManager.PERMISSION_GRANTED

    fun hasActivityPermission(): Boolean =
        ctx.checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED

    fun sensorInventoryNote(): String {
        val list = mutableListOf<String>()
        if (llobSensor != null) list.add("佩戴")
        if (accelSensor != null) list.add("体动")
        if (hrSensor != null) list.add("心率")
        if (ppgCandidates.isNotEmpty()) list.add("PPG(${ppgCandidates.size})")
        if (wristTempSensor != null) list.add("腕温")
        if (pressureSensor != null) list.add("气压")
        if (lightSensor != null) list.add("光线")
        if (stepDetectorSensor != null) list.add("步频")
        if (sigMotionSensor != null) list.add("异动")
        if (wristTiltSensor != null) list.add("抬腕")
        return list.joinToString("/")
    }

    fun start() {
        if (started) return
        started = true
        refreshBattery()
        if (!batteryReceiverRegistered) {
            val f = IntentFilter().apply {
                addAction(Intent.ACTION_BATTERY_CHANGED)
                addAction(Intent.ACTION_POWER_CONNECTED)
                addAction(Intent.ACTION_POWER_DISCONNECTED)
            }
            try {
                ctx.registerReceiver(batteryReceiver, f)
                batteryReceiverRegistered = true
            } catch (_: Exception) { }
        }
        DebugLog.i(
            "手表传感器启动：可用=${sensorInventoryNote()}｜PPG候选=${ppgCandidates.joinToString(",") { "${it.name}:${it.type}" }}" +
                "｜BODY=${hasBodySensorsPermission()}｜ACT=${hasActivityPermission()}｜charging=$charging($plugged)",
        )
        llobSensor?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) }
        accelSensor?.let {
            val ok = sm.registerListener(this, it, ACCEL_PERIOD_US, ACCEL_BATCH_US)
            DebugLog.i("体动传感器 G_Sensor 注册=$ok (12.5Hz, 30s FIFO=${it.fifoMaxEventCount})")
        }
        if (hasActivityPermission()) {
            ensurePermissionSensors()
        }
        syncWristTiltRegistration()
        armSigMotion()
        refreshActigraphySnapshot()
        main.postDelayed({
            if (!started || probeActive) return@postDelayed
            if (!charging && onWrist != false) {
                acquireTickWakeLock(30_000L)
                startBurst(includeHrv = false, manual = false, reason = "开机初测")
                if (!burstActive) releaseTickWakeLock()
            } else {
                statusNote = if (charging) "充电中，已暂停光学采样" else "已摘表，待命"
                pushHealthReport()
                onChanged()
            }
        }, 2_000L)
        scheduleNextPeriodic()
    }

    fun ensurePermissionSensors() {
        if (!started || stepRegistered || !hasActivityPermission()) return
        stepSensor?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) }
        stepDetectorSensor?.let {
            val ok = try { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL, ACCEL_BATCH_US) } catch (_: Exception) { false }
            DebugLog.i("单步检测 Step_detector 注册=$ok (30s FIFO)")
        }
        stepRegistered = true
    }

    private fun syncWristTiltRegistration() {
        val s = wristTiltSensor ?: return
        val want = started && !charging && onWrist != false
        if (want && !wristTiltRegistered) {
            val ok = try { sm.registerListener(this, s, SensorManager.SENSOR_DELAY_NORMAL) } catch (_: Exception) { false }
            wristTiltRegistered = ok
            DebugLog.i("抬腕手势 Wrist_Tilt 注册=$ok")
        } else if (!want && wristTiltRegistered) {
            try { sm.unregisterListener(this, s) } catch (_: Exception) { }
            wristTiltRegistered = false
        }
    }

    fun stop(cancelAlarm: Boolean = true) {
        started = false
        stepRegistered = false
        wristTiltRegistered = false
        probeGen++
        if (cancelAlarm) cancelPeriodicAlarm() else main.removeCallbacks(periodicTask)
        releaseTickWakeLock()
        main.removeCallbacksAndMessages(null)
        baroWindowActive = false
        sigMotionSensor?.let { try { sm.cancelTriggerSensor(sigMotionListener, it) } catch (_: Exception) { } }
        stopProbeQuiet()
        stopBurstQuiet()
        if (batteryReceiverRegistered) {
            try { ctx.unregisterReceiver(batteryReceiver) } catch (_: Exception) { }
            batteryReceiverRegistered = false
        }
        try { sm.unregisterListener(this) } catch (_: Exception) { }
        try { hrvExec.shutdownNow() } catch (_: Exception) { }
    }

    private var lastWearRecheckAt = 0L
    fun recheckWearIfStuck(reason: String = "抬腕复核") {
        if (!started) return
        refreshBattery()
        if (charging) return
        val now = System.currentTimeMillis()
        if (onWrist == false && !burstActive && !probeActive && now - lastWearRecheckAt >= 25_000L) {
            lastWearRecheckAt = now
            reregisterLlob()
            startBurst(includeHrv = false, manual = false, reason = reason)
        }
    }

    fun measureNow(includeHrv: Boolean = true) {
        if (!started) start()
        if (probeActive) stopProbeQuiet()
        refreshBattery()
        if (charging) {
            statusNote = "正在充电，请离开底座戴上手腕再测"
            DebugLog.i("手动点测提示：当前正在充电($plugged)，跳过光学测量")
            pushHealthReport()
            onChanged()
            return
        }
        startBurst(
            includeHrv = includeHrv && ppgCandidates.isNotEmpty(),
            manual = true,
            reason = if (includeHrv) "手动测心率/压力/腕温" else "手动测心率/腕温",
        )
    }

    fun probeRawSensors() {
        if (!started) start()
        stopBurstQuiet()
        stopProbeQuiet()
        probeActive = true
        statusNote = "正在探测真机传感器通道…"
        onChanged()
        DebugLog.i("🔬 开始真机传感器探测（charging=$charging, LLOB=$llobOnWrist, BODY=${hasBodySensorsPermission()}）")

        val phase1 = listOfNotNull(accelSensor, microMotionSensor, oppoStatusSensor, wristTempSensor, capSensor, capPollSensor)
        val opticalList = ppgCandidates + listOfNotNull(ppgWearSensor, hrSensor)

        val stages = mutableListOf<Pair<String, List<Sensor>>>()
        if (phase1.isNotEmpty()) stages.add("基础体动/状态/腕温" to phase1)
        for (s in opticalList) {
            stages.add("光学通道 ${s.name}(${s.type})" to listOf(s))
        }

        val myProbeGen = ++probeGen
        fun runStage(idx: Int) {
            if (!probeActive || probeGen != myProbeGen) return
            unregisterProbeSensors()
            if (idx >= stages.size) {
                finishProbe()
                return
            }
            val (label, list) = stages[idx]
            DebugLog.i("🔬 探测阶段 ${idx + 1}/${stages.size}：$label")
            synchronized(probeLock) {
                for (s in list) {
                    val rate = if (s.type == Sensor.TYPE_ACCELEROMETER) ACCEL_PERIOD_US else SensorManager.SENSOR_DELAY_FASTEST
                    val ok = try {
                        sm.registerListener(this, s, rate)
                    } catch (e: Exception) {
                        DebugLog.i("🔬 注册异常 ${s.name}(${s.type}): ${e.message}")
                        false
                    }
                    probeStats[s.type] = ProbeStats(s.name, s.type, ok)
                    if (ok) probeSensorsRegistered.add(s)
                    DebugLog.i("🔬   register ${s.name}(${s.type}) => $ok")
                }
            }
            main.postDelayed({ runStage(idx + 1) }, 4_000L)
        }
        runStage(0)
    }

    private fun unregisterProbeSensors() {
        val list = synchronized(probeLock) {
            val copy = probeSensorsRegistered.toList()
            probeSensorsRegistered.clear()
            copy
        }
        for (s in list) {
            try { sm.unregisterListener(this, s) } catch (_: Exception) { }
        }
        if (started) {
            accelSensor?.let { sm.registerListener(this, it, ACCEL_PERIOD_US, ACCEL_BATCH_US) }
        }
    }

    private fun stopProbeQuiet() {
        probeGen++
        probeActive = false
        unregisterProbeSensors()
        synchronized(probeLock) { probeStats.clear() }
    }

    private fun finishProbe() {
        unregisterProbeSensors()
        probeActive = false
        val summary = synchronized(probeLock) {
            val sb = StringBuilder()
            for ((_, st) in probeStats) {
                val durSec = if (st.count >= 2 && st.lastTsNs > st.firstTsNs) (st.lastTsNs - st.firstTsNs) * 1e-9 else 0.0
                val hz = if (durSec > 0.1) (st.count - 1) / durSec else 0.0
                val cols = (0 until min(st.dims, 6)).joinToString(" | ") { c ->
                    val mean = if (st.count > 0) st.sums[c] / st.count else 0.0
                    val sd = if (st.count >= 2) sqrt(max(0.0, st.sumSqs[c] / st.count - mean * mean)) else 0.0
                    "v$c:[${"%.1f".format(st.mins[c])}..${"%.1f".format(st.maxs[c])} sd=${"%.1f".format(sd)}]"
                }
                sb.append("🔬 结果 ${st.name}(${st.type}) reg=${st.registered} n=${st.count} hz=${"%.1f".format(hz)} dims=${st.dims}")
                if (cols.isNotEmpty()) sb.append(" $cols")
                if (st.samples.isNotEmpty()) sb.append(" head=${st.samples.joinToString("; ")}")
                sb.append('\n')
            }
            probeStats.clear()
            sb.toString()
        }
        for (line in summary.lines().filter { it.isNotBlank() }) {
            DebugLog.i(line)
        }
        statusNote = "传感器探测完成"
        onChanged()
    }

    private fun startBurst(includeHrv: Boolean, manual: Boolean, reason: String) {
        stopBurstQuiet()
        refreshBattery()
        if (charging) {
            statusNote = "充电中，已暂停光学采样"
            pushHealthReport()
            onChanged()
            return
        }
        burstActive = true
        burstWithHrv = includeHrv && ppgCandidates.isNotEmpty()
        burstManual = manual
        burstStartAtMs = System.currentTimeMillis()
        burstHrSum = 0
        burstHrCnt = 0
        burstValidHrSeen = false
        burstSkinTempC = null
        burstAmbTempC = null
        measuring = true
        wristTempSamples = 0
        ppgCount = 0
        ppgColCount = 0
        ppgFirstLogs = 0
        ppgTriedMask = 0

        statusNote = if (burstWithHrv) "测心率与压力中（保持手腕静止约 35s）" else "正在采样心率/腕温…"
        DebugLog.i("传感器采样开始：$reason（hrv=$burstWithHrv, manual=$manual, bodyPerm=${hasBodySensorsPermission()}）")

        if (hasBodySensorsPermission()) {
            hrSensor?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) }
        } else {
            statusNote = "缺少身体传感器权限，请点底部「授权」"
        }

        if (burstWithHrv) {
            ppgTs = LongArray(MAX_PPG_SAMPLES)
            ppgCols = Array(4) { DoubleArray(MAX_PPG_SAMPLES) }
            accelSensor?.let {
                try { sm.unregisterListener(this, it) } catch (_: Exception) { }
                sm.registerListener(this, it, ACCEL_PERIOD_US, 1_000_000)
            }
            registerPpgAtIndex(preferredPpgIdx)
        }

        wristTempSensor?.let {
            val ok = sm.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL)
            DebugLog.i("传感器 WRIST_TEMP 注册结果=$ok (${it.name})")
        }
        pressureSensor?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) }
        lightSensor?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) }

        main.removeCallbacks(stopBurstTask)
        main.postDelayed(stopBurstTask, if (burstWithHrv) BURST_HRV_MS else BURST_HR_MS)
        onChanged()
    }

    private fun registerPpgAtIndex(idx: Int) {
        activePpgSensor?.let { try { sm.unregisterListener(this, it) } catch (_: Exception) { } }
        activePpgSensor = null
        main.removeCallbacks(ppgFallbackTask)
        if (ppgCandidates.isEmpty()) return
        val clamped = idx.coerceIn(0, ppgCandidates.lastIndex)
        ppgTriedMask = ppgTriedMask or (1 shl clamped)
        val s = ppgCandidates[clamped]
        val ok = try {
            sm.registerListener(this, s, PPG_PERIOD_US)
        } catch (e: Exception) {
            DebugLog.i("PPG 注册异常 ${s.name}(${s.type}): ${e.message}")
            false
        }
        DebugLog.i("传感器 PPG 注册结果=$ok (${s.name}:${s.type})")
        if (ok) {
            activePpgSensor = s
            ppgCount = 0
            ppgColCount = 0
            ppgColOffset = 0
            ppgLastKeepTsNs = 0L
            ppgFirstLogs = 0
            main.postDelayed(ppgFallbackTask, PPG_FALLBACK_CHECK_MS)
        } else {
            tryNextPpgCandidate()
        }
    }

    private fun tryNextPpgCandidate() {
        for (i in ppgCandidates.indices) {
            if ((ppgTriedMask and (1 shl i)) == 0) {
                registerPpgAtIndex(i)
                return
            }
        }
        DebugLog.i("所有 PPG 候选通道均无输出，本轮仅保留心率/腕温")
        activePpgSensor?.let { try { sm.unregisterListener(this, it) } catch (_: Exception) { } }
        activePpgSensor = null
    }

    private fun stopBurstQuiet() {
        main.removeCallbacks(stopBurstTask)
        main.removeCallbacks(ppgFallbackTask)
        hrSensor?.let { try { sm.unregisterListener(this, it) } catch (_: Exception) { } }
        activePpgSensor?.let { try { sm.unregisterListener(this, it) } catch (_: Exception) { } }
        activePpgSensor = null
        wristTempSensor?.let { try { sm.unregisterListener(this, it) } catch (_: Exception) { } }
        if (!baroWindowActive) {
            pressureSensor?.let { try { sm.unregisterListener(this, it) } catch (_: Exception) { } }
        }
        lightSensor?.let { try { sm.unregisterListener(this, it) } catch (_: Exception) { } }
        if (burstWithHrv && started) {
            accelSensor?.let {
                try { sm.unregisterListener(this, it) } catch (_: Exception) { }
                sm.registerListener(this, it, ACCEL_PERIOD_US, ACCEL_BATCH_US)
            }
        }
        burstActive = false
        burstWithHrv = false
        burstManual = false
        measuring = false
        ppgTs = LongArray(0)
        ppgCols = Array(4) { DoubleArray(0) }
        ppgCount = 0
    }

    private data class PpgEvalResult(
        val winner: WatchHrv.Result?,
        val bestLabel: String,
        val lastReason: String,
        val motionNow: Double,
        val rejectedForMotion: Boolean,
    )

    private fun stopBurst(note: String) {
        if (!burstActive) return
        val wasHrv = burstWithHrv
        val curPpg = activePpgSensor
        val nSamples = ppgCount
        val colCount = ppgColCount
        val colOffset = ppgColOffset
        val tsCopy = if (wasHrv && nSamples > 0) ppgTs.copyOf(nSamples) else null
        val colsCopy = if (wasHrv && nSamples > 0 && colCount > 0) {
            Array(colCount) { c -> ppgCols[c].copyOf(nSamples) }
        } else null
        val refHr = if (burstHrCnt > 0) (burstHrSum.toDouble() / burstHrCnt).roundToInt() else heartRateBpm
        val sawHr = burstValidHrSeen
        val skinT = burstSkinTempC
        val ambT = burstAmbTempC
        val startAtMs = burstStartAtMs

        stopBurstQuiet()
        refreshActigraphySnapshot()

        val finishOnMain: (String) -> Unit = { finalNote ->
            if (!charging && !sawHr && hrvAt < startAtMs) {
                val coolSkin = skinT != null && (skinT < 29.5f || (ambT != null && skinT <= ambT + 0.1f))
                val deadStill = motionMg < 5.0f
                if (coolSkin && deadStill && onWrist != false) {
                    llobOnWrist = false
                    onWrist = false
                    actigraphy.updateContext(onWrist = false, charging = false)
                    syncWristTiltRegistration()
                    DebugLog.i("多源佩戴判定：已摘表（无心率 + 腕温=${skinT}°C/环温=${ambT}°C + 静止=${motionMg}mg）")
                }
            }
            lastMeasureAt = System.currentTimeMillis()
            statusNote = finalNote
            pushHealthReport()
            onChanged()
            releaseTickWakeLock()
        }

        if (wasHrv && tsCopy != null && colsCopy != null && !hrvExec.isShutdown) {
            val motionNow = actigraphy.recentMotionMg(windowSec = 28)
            statusNote = "正在计算 HRV 波形…"
            onChanged()
            hrvExec.execute {
                val eval = computePpgOffMain(tsCopy, colsCopy, colOffset, refHr, motionNow)
                main.post {
                    if (!started) { releaseTickWakeLock(); return@post }
                    val finalNote = applyPpgEvalOnMain(eval, tsCopy.size, colsCopy.size, curPpg, refHr, note)
                    finishOnMain(finalNote)
                }
            }
        } else {
            finishOnMain(note)
        }
    }

    private fun computePpgOffMain(
        ts: LongArray,
        cols: Array<DoubleArray>,
        colOffset: Int,
        refHr: Int?,
        motionNow: Double,
    ): PpgEvalResult {
        if (motionNow > 48.0) {
            return PpgEvalResult(null, "", "motion", motionNow, rejectedForMotion = true)
        }
        var bestRes: WatchHrv.Result? = null
        var bestLabel = ""
        var lastReason = "波形无效"
        for (c in cols.indices) {
            val out = WatchHrv.compute(ts, cols[c], refHrBpm = refHr)
            val r = out.result
            if (r != null) {
                val curBest = bestRes
                if (curBest == null || r.quality > curBest.quality) {
                    bestRes = r
                    bestLabel = "v${c + colOffset}"
                }
            } else {
                lastReason = out.reason
            }
        }
        if (cols.size >= 2 && ts.size >= 200) {
            val combined = DoubleArray(ts.size)
            val means = DoubleArray(cols.size) { c -> cols[c].sum() / ts.size }
            for (i in ts.indices) {
                var s = 0.0
                for (c in cols.indices) s += (cols[c][i] - means[c])
                combined[i] = s / cols.size
            }
            val out = WatchHrv.compute(ts, combined, refHrBpm = refHr)
            val r = out.result
            if (r != null) {
                val curBest = bestRes
                if (curBest == null || r.quality > curBest.quality) {
                    bestRes = r
                    bestLabel = "mix(${cols.size})"
                }
            }
        }
        return PpgEvalResult(bestRes, bestLabel, lastReason, motionNow, rejectedForMotion = false)
    }

    private fun applyPpgEvalOnMain(
        eval: PpgEvalResult,
        sampleCount: Int,
        colCount: Int,
        sensor: Sensor?,
        refHr: Int?,
        fallbackNote: String,
    ): String {
        if (eval.rejectedForMotion) {
            DebugLog.i("HRV 拒收：手腕晃动过大 motion=${"%.1f".format(eval.motionNow)}mg (n=$sampleCount)")
            return "手腕晃动较大，未记入压力"
        }
        val winner = eval.winner
        if (winner != null) {
            val now = System.currentTimeMillis()
            hrvRmssdMs = winner.rmssdMs.toFloat()
            hrvSdnnMs = winner.sdnnMs.toFloat()
            hrvQuality = winner.quality.toFloat()
            hrvValidBeats = winner.validBeats
            hrvAt = now
            hrvSourceNote = "${sensor?.name ?: "PPG"}[${eval.bestLabel}]"
            if (!charging && onWrist != true) {
                llobOnWrist = true
                onWrist = true
                actigraphy.updateContext(onWrist = true, charging = false, hrBpm = winner.hrBpm, hrAtMs = now)
                syncWristTiltRegistration()
                DebugLog.i("生理信号确认佩戴中：有效绿光脉搏 HRV(q=${winner.quality}, beats=${winner.validBeats})，纠偏 LLOB 粘滞")
            }
            sensor?.let { s ->
                val found = ppgCandidates.indexOfFirst { it.type == s.type }
                if (found >= 0) preferredPpgIdx = found
            }
            if (heartRateBpm == null) {
                heartRateBpm = winner.hrBpm
                heartRateAt = now
            }
            DebugLog.i(
                "HRV 计算成功：RMSSD=${winner.rmssdMs}ms SDNN=${winner.sdnnMs}ms HR=${winner.hrBpm}(ref=$refHr) " +
                    "beats=${winner.validBeats} q=${winner.quality} fs=${winner.sampleRateHz}Hz inv=${winner.inverted} " +
                    "ch=${sensor?.name}[${eval.bestLabel}] motion=${"%.1f".format(eval.motionNow)}mg",
            )
            return "测量完成 · RMSSD ${winner.rmssdMs.roundToInt()}ms"
        } else {
            DebugLog.i(
                "HRV 未产出（保留心率）：reason=${eval.lastReason} ch=${sensor?.name}(${sensor?.type}) " +
                    "n=$sampleCount cols=$colCount motion=${"%.1f".format(eval.motionNow)}mg refHr=$refHr",
            )
            return if (heartRateBpm != null) "心率已测，HRV 需手腕更稳(${eval.lastReason})" else fallbackNote
        }
    }

    private fun applyBatteryIntent(intent: Intent) {
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        if (level >= 0 && scale > 0) {
            batteryPct = ((level * 100f) / scale).roundToInt().coerceIn(0, 100)
        }
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val pluggedInt = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
        plugged = when (pluggedInt) {
            BatteryManager.BATTERY_PLUGGED_USB -> "usb"
            BatteryManager.BATTERY_PLUGGED_AC -> "ac"
            BatteryManager.BATTERY_PLUGGED_WIRELESS -> "wireless"
            else -> "none"
        }
        charging = pluggedInt != 0 || status == BatteryManager.BATTERY_STATUS_CHARGING
        onWrist = if (charging) false else llobOnWrist
        actigraphy.updateContext(onWrist = onWrist, charging = charging, hrBpm = heartRateBpm, hrAtMs = heartRateAt)
        refreshActigraphySnapshot()
    }

    private fun refreshBattery() {
        val sticky = try {
            ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        } catch (_: Exception) { null }
        if (sticky != null) {
            applyBatteryIntent(sticky)
        } else {
            batteryPct = try {
                ctx.getSystemService(BatteryManager::class.java)
                    ?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
            } catch (_: Exception) { -1 }
        }
    }

    private fun refreshActigraphySnapshot() {
        val snap = actigraphy.snapshot()
        activityState = snap.activityState
        motionHint = snap.motionHint
        cadenceSpm = snap.cadenceSpm
        angleDeltaDeg = snap.angleDeltaDeg.toFloat()
        walkRhythm = snap.walkRhythm.toFloat()
        altitudeDeltaM = snap.altitudeDeltaM.toFloat()
        pressureTrend3hHpa = snap.pressureTrend3hHpa?.toFloat()
        stillMin = snap.stillMin
        ongoingSleepMin = snap.ongoingSleepMin
        motionMg = snap.motionMg.toFloat()
    }

    fun refreshBatteryAndPush() {
        refreshBattery()
        pushHealthReport()
        onChanged()
    }

    private fun pushHealthReport() {
        val now = System.currentTimeMillis()
        refreshActigraphySnapshot()
        val j = JSONObject()
            .put("type", "health")
            .put("source", android.os.Build.MODEL.ifBlank { "WearWatch" })
            .put("at", now)
            .put("charging", charging)
            .put("plugged", plugged)
            .put("activityState", activityState)
            .put("stillMin", stillMin)
            .put("ongoingSleepMin", ongoingSleepMin)
            .put("motionMg", (motionMg * 10f).roundToInt() / 10.0)

        val hr = heartRateBpm
        if (hr != null && heartRateAt > 0L) {
            j.put("heartRate", JSONObject().put("bpm", hr).put("atMs", heartRateAt))
        }
        val rmssd = hrvRmssdMs
        if (rmssd != null && hrvAt > 0L) {
            val hrvObj = JSONObject()
                .put("rmssdMs", (rmssd * 10f).roundToInt() / 10.0)
                .put("atMs", hrvAt)
            hrvSdnnMs?.let { hrvObj.put("sdnnMs", (it * 10f).roundToInt() / 10.0) }
            hrvQuality?.let { hrvObj.put("quality", (it * 100f).roundToInt() / 100.0) }
            if (hrvValidBeats > 0) hrvObj.put("validBeats", hrvValidBeats)
            if (hr != null && abs(hrvAt - heartRateAt) <= 120_000L) hrvObj.put("hrBpm", hr)
            j.put("hrv", hrvObj)
        }
        if (isPrivacyOn()) return
        val sleeps = actigraphy.drainCompletedSleeps()
        if (sleeps.isNotEmpty()) {
            val arr = JSONArray()
            for (s in sleeps) {
                arr.put(
                    JSONObject()
                        .put("startMs", s.startMs)
                        .put("endMs", s.endMs)
                        .put("source", s.source),
                )
            }
            j.put("sleep", arr)
            DebugLog.i("手表体动检出睡眠区间 ${sleeps.size} 段（最近 ${(sleeps.last().endMs - sleeps.last().startMs) / 60_000L} 分钟）")
        }
        wristTempC?.let { j.put("wristTempC", (it * 10f).roundToInt() / 10.0) }
        wristBodyTempC?.let { j.put("wristBodyTempC", (it * 10f).roundToInt() / 10.0) }
        wristAmbTempC?.let { j.put("wristAmbTempC", (it * 10f).roundToInt() / 10.0) }
        onWrist?.let { j.put("onWrist", it) }
        pressureHpa?.let { j.put("pressureHpa", (it * 10f).roundToInt() / 10.0) }
        if (abs(altitudeDeltaM) >= 1.2f) j.put("altitudeDeltaM", (altitudeDeltaM * 10f).roundToInt() / 10.0)
        pressureTrend3hHpa?.let { j.put("pressureTrend3hHpa", (it * 10f).roundToInt() / 10.0) }
        ambientLux?.let { j.put("ambientLux", it.roundToInt()) }
        if (ambientLuxAt > 0L) j.put("ambientLuxAt", ambientLuxAt)
        if (cadenceSpm > 0) j.put("cadenceSpm", cadenceSpm)
        if (angleDeltaDeg > 0f) j.put("angleDeltaDeg", (angleDeltaDeg * 10f).roundToInt() / 10.0)
        if (walkRhythm > 0f) j.put("walkRhythm", (walkRhythm * 100f).roundToInt() / 100.0)
        if (!charging && onWrist != false) j.put("motionHint", motionHint)
        if (lastWristTiltAt > 0L) j.put("lastWristTiltAt", lastWristTiltAt)
        if (lastSigMotionAt > 0L) j.put("lastSigMotionAt", lastSigMotionAt)
        if (batteryPct in 0..100) j.put("batteryPct", batteryPct)
        onReport(j)
    }

    override fun onSensorChanged(event: SensorEvent) {
        val now = System.currentTimeMillis()
        val type = event.sensor.type

        if (probeActive) {
            recordProbeEvent(event)
            if (type != Sensor.TYPE_LOW_LATENCY_OFFBODY_DETECT && type != Sensor.TYPE_ACCELEROMETER) {
                return
            }
        }

        val curPpg = activePpgSensor
        if (burstActive && burstWithHrv && curPpg != null && type == curPpg.type) {
            handlePpgEvent(event)
            return
        }

        when (type) {
            Sensor.TYPE_ACCELEROMETER -> {
                if (event.values.size >= 3) {
                    val ageMs = (SystemClock.elapsedRealtimeNanos() - event.timestamp) / 1_000_000L
                    val wallMs = if (ageMs in -5_000L..600_000L) now - ageMs else now
                    actigraphy.onAccel(wallMs, event.values[0], event.values[1], event.values[2])
                    if (!charging && actigraphy.recentMotionMg(windowSec = 6, nowMs = wallMs) >= 14.0) {
                        lastMotionSeenAtMs = now
                    }
                }
            }
            Sensor.TYPE_LOW_LATENCY_OFFBODY_DETECT -> {
                val worn = event.values.firstOrNull()?.let { it >= 1f } ?: return
                val recentPhysWorn = !charging && (
                    (heartRateAt > 0L && now - heartRateAt <= 120_000L) ||
                        (hrvAt > 0L && now - hrvAt <= 120_000L)
                    )
                if (!worn && recentPhysWorn) return
                if (worn != llobOnWrist) {
                    llobOnWrist = worn
                    onWrist = if (charging) false else worn
                    actigraphy.updateContext(onWrist = onWrist, charging = charging)
                    syncWristTiltRegistration()
                    DebugLog.i("佩戴检测 LLOB：${if (worn) "佩戴中" else "已摘表"} (charging=$charging, raw=${event.values.joinToString()})")
                    if (!worn && burstActive && !burstManual && !probeActive) stopBurst("已摘表，停止测量省电")
                    else { pushHealthReport(); onChanged() }
                }
            }
            Sensor.TYPE_HEART_RATE -> {
                val v = event.values.firstOrNull() ?: return
                val bpm = v.roundToInt()
                if (bpm in 35..220) {
                    heartRateBpm = bpm
                    heartRateAt = now
                    burstHrSum += bpm
                    burstHrCnt++
                    burstValidHrSeen = true
                    if (!charging && event.accuracy >= 1 && onWrist != true) {
                        llobOnWrist = true
                        onWrist = true
                        actigraphy.updateContext(onWrist = true, charging = false, hrBpm = bpm, hrAtMs = now)
                        DebugLog.i("生理信号确认佩戴中：HEART_RATE=$bpm bpm (acc=${event.accuracy})，纠偏 LLOB 粘滞")
                        pushHealthReport()
                        onChanged()
                    } else {
                        actigraphy.updateContext(onWrist = onWrist, charging = charging, hrBpm = bpm, hrAtMs = now)
                    }
                    if (now - lastHrPushAt >= 12_000L) {
                        lastHrPushAt = now
                        DebugLog.i("心率 HEART_RATE：$bpm bpm (acc=${event.accuracy})")
                        pushHealthReport()
                    }
                    onChanged()
                }
            }
            TYPE_OPPO_WRIST_TEMP -> {
                wristTempSamples++
                val v0 = event.values.firstOrNull() ?: return
                val v1 = event.values.getOrNull(1) ?: 0f
                val v2 = event.values.getOrNull(2) ?: 0f
                fun normTemp(v: Float, lo: Float, hi: Float): Float? = when {
                    v in lo..hi -> v
                    v in (lo * 10f)..(hi * 10f) -> v / 10f
                    v in (lo * 100f)..(hi * 100f) -> v / 100f
                    else -> null
                }
                val raw = "${"%.2f".format(v0)},${"%.2f".format(v1)},${"%.2f".format(v2)}"
                wristTempRawNote = raw
                val tempSkin = normTemp(v0, 20f, 45f)
                val tempBody = normTemp(v1, 10f, 45f)
                val tempAmb = normTemp(v2, 5f, 45f) ?: tempBody
                if (tempSkin != null && wristTempSamples >= 3) {
                    wristTempC = tempSkin
                    wristBodyTempC = tempBody
                    wristAmbTempC = tempAmb
                    wristTempAt = now
                    burstSkinTempC = tempSkin
                    burstAmbTempC = tempAmb
                    DebugLog.i("腕温三通道 WRIST_TEMP：表底=${"%.2f".format(tempSkin)}°C 表体=${tempBody?.let { "%.2f".format(it) } ?: "-"}°C 环参=${tempAmb?.let { "%.2f".format(it) } ?: "-"}°C (raw=[$raw])")
                    if (!probeActive) sm.unregisterListener(this, event.sensor)
                    pushHealthReport()
                    onChanged()
                }
            }
            Sensor.TYPE_PRESSURE -> {
                val hpa = event.values.firstOrNull() ?: return
                if (hpa in 300f..1200f) {
                    pressureHpa = hpa
                    actigraphy.onPressure(now, hpa.toDouble())
                    if (!baroWindowActive && !probeActive) {
                        sm.unregisterListener(this, event.sensor)
                    }
                    onChanged()
                }
            }
            Sensor.TYPE_LIGHT -> {
                val lux = event.values.firstOrNull() ?: return
                if (lux >= 0f) {
                    ambientLux = lux
                    ambientLuxAt = now
                    actigraphy.onLight(now, lux.toDouble())
                    if (!probeActive) sm.unregisterListener(this, event.sensor)
                }
            }
            Sensor.TYPE_STEP_DETECTOR -> {
                val ageMs = (SystemClock.elapsedRealtimeNanos() - event.timestamp) / 1_000_000L
                val wallMs = if (ageMs in -5_000L..600_000L) now - ageMs else now
                actigraphy.onStep(wallMs)
                if (!charging) {
                    lastMotionSeenAtMs = now
                    if (!baroWindowActive && now - lastBaroWindowStartAt >= 120_000L && actigraphy.recentCadenceSpm(60, wallMs) >= 35) {
                        startBaroAndLightWindow("持续步行")
                    }
                }
            }
            TYPE_WRIST_TILT_GESTURE -> {
                if (now - lastWristTiltAt >= WRIST_TILT_DEBOUNCE_MS) {
                    lastWristTiltAt = now
                    actigraphy.onWristTilt(now)
                    if (!charging) lastMotionSeenAtMs = now
                    if (WatchService.glanceAt > 0L && now - WatchService.glanceAt <= 120_000L && glanceSeenAt < WatchService.glanceAt) {
                        glanceSeenAt = now
                        DebugLog.i("⌚ 抬腕已看卡片 (${WatchService.glanceTag})")
                    }
                }
            }
            Sensor.TYPE_STEP_COUNTER -> {
                val total = event.values.firstOrNull() ?: return
                if (lastStepCounter < 0f) {
                    lastStepCounter = total
                    lastStepAt = now
                    return
                }
                if (total < lastStepCounter) {
                    val delta = total.roundToInt()
                    val since = lastStepAt
                    lastStepCounter = total
                    lastStepAt = now
                    if (delta >= 20) {
                        if (!charging) lastMotionSeenAtMs = now
                        actigraphy.onStepDelta(delta, since, now)
                        onSteps(delta, since, now)
                    }
                    return
                }
                val delta = (total - lastStepCounter).roundToInt()
                if (delta >= 20 && now - lastStepAt >= 60_000L) {
                    val since = lastStepAt
                    lastStepCounter = total
                    lastStepAt = now
                    if (!charging) lastMotionSeenAtMs = now
                    actigraphy.onStepDelta(delta, since, now)
                    onSteps(delta, since, now)
                }
            }
        }
    }

    private fun handlePpgEvent(event: SensorEvent) {
        if (ppgFirstLogs < 3) {
            ppgFirstLogs++
            val raw = event.values.take(6).joinToString(",") { "%.2f".format(it) }
            DebugLog.i("PPG 采样 ${event.sensor.name}(${event.sensor.type}) #$ppgFirstLogs raw=[$raw] acc=${event.accuracy}")
        }
        if (ppgLastKeepTsNs != 0L && event.timestamp - ppgLastKeepTsNs < PPG_MIN_DT_NS) return
        val idx = ppgCount
        if (idx >= ppgTs.size) return
        val totalDims = event.values.size
        if (totalDims <= 0) return
        if (ppgColCount == 0) {
            val isOppoRawHeader = (event.sensor.type == TYPE_PPG_RAW_G0 || event.sensor.type == TYPE_PPG_RAW_G1) && totalDims >= 5
            ppgColOffset = if (isOppoRawHeader) 1 else 0
            ppgColCount = min(4, totalDims - ppgColOffset).coerceAtLeast(1)
        }
        ppgLastKeepTsNs = event.timestamp
        ppgTs[idx] = event.timestamp
        for (c in 0 until ppgColCount) {
            val srcIdx = ppgColOffset + c
            if (srcIdx < totalDims) ppgCols[c][idx] = event.values[srcIdx].toDouble()
        }
        ppgCount = idx + 1
    }

    private fun recordProbeEvent(event: SensorEvent) {
        synchronized(probeLock) {
            val st = probeStats[event.sensor.type] ?: return
            if (st.count == 0) {
                st.firstTsNs = event.timestamp
                st.dims = event.values.size
            }
            st.lastTsNs = event.timestamp
            st.count++
            if (st.samples.size < 4) {
                st.samples.add(event.values.take(6).joinToString(",") { "%.2f".format(it) })
            }
            val lim = min(event.values.size, 6)
            for (c in 0 until lim) {
                val v = event.values[c].toDouble()
                if (v.isFinite()) {
                    if (v < st.mins[c]) st.mins[c] = v
                    if (v > st.maxs[c]) st.maxs[c] = v
                    st.sums[c] += v
                    st.sumSqs[c] += v * v
                }
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}
