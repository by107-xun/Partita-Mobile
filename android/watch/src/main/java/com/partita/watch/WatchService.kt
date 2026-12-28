package com.partita.watch

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import com.partita.phone.DebugLog
import com.partita.phone.Link
import com.partita.phone.MicHub
import com.partita.phone.MicRecorder
import com.partita.phone.Outbox
import com.partita.phone.Pairing
import com.partita.phone.PcJournal
import com.partita.phone.Talk
import com.partita.phone.WatchMicPolicy
import org.json.JSONObject
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

class WatchService : Service() {
    data class WatchTodoItem(
        val id: String,
        val what: String,
        val dueAt: String,
        val watched: Boolean,
        val prepped: Boolean = false,
    )
    data class WatchDailyReport(
        val periodKey: String,
        val title: String,
        val moodLabel: String,
        val todosDone: Int,
        val sleepMin: Int?,
        val screenTotalMin: Int,
        val summaryText: String,
        val personaNote: String,
        val isLivePreview: Boolean,
    )
    data class WatchSmartWatchItem(
        val id: String,
        val kind: String,
        val title: String,
        val state: String,
        val detail: String,
        val latestAlert: String,
        val latestAlertAt: Long,
    )

    companion object {
        private const val TAG = "PartitaWatch"
        private const val CH_LINK = "watch_link"
        private const val CH_GLANCE = "watch_glance"
        private const val NOTE_FG = 1
        private const val NOTE_GLANCE = 2
        private const val NOTE_REMINDER = 3

        const val ACTION_KICK = "kick"
        const val ACTION_RELOAD_PAIR = "reload_pair"
        const val ACTION_MIC_ON = "mic_on"
        const val ACTION_MIC_OFF = "mic_off"
        const val ACTION_MEETING_ON = "meeting_on"
        const val ACTION_MEETING_OFF = "meeting_off"
        const val ACTION_TALK_ON = "talk_on"
        const val ACTION_TALK_OFF = "talk_off"
        const val ACTION_LIVE_ON = "live_on"
        const val ACTION_LIVE_OFF = "live_off"
        const val ACTION_MEASURE_NOW = "measure_now"
        const val ACTION_PROBE_SENSORS = "probe_sensors"
        const val ACTION_PERIODIC_TICK = "com.partita.watch.ACTION_PERIODIC_TICK"

        @Volatile var running = false
        @Volatile private var userStopped = false
        @Volatile var connected = false
        @Volatile var status = "未配对"
        @Volatile var privacy = false
        @Volatile var cloudCore = false
        @Volatile var pcOnline = true
        @Volatile var micOn = false
        @Volatile var micRecording = false
        @Volatile var micNote = ""
        @Volatile var meetingOn = false
        @Volatile var talkOn = false
        @Volatile var talkNote = ""
        @Volatile var muteSpeaker = true
        @Volatile var liveOn = false
        @Volatile var liveNote = ""

        @Volatile var glanceTag = "待命"
        @Volatile var glanceTitle = "抬腕即看"
        @Volatile var glanceBody = "连接桌宠后，实时答题、眼镜预演结果、待办提醒都会静默出现在这里。"
        @Volatile var glanceAt = 0L

        @Volatile var todos: List<WatchTodoItem> = emptyList()
        @Volatile var todosVersion = 0
        @Volatile var todosSyncSeq = 0
        @Volatile var nextTodoTitle = ""
        @Volatile var nextTodoDue = ""
        @Volatile var openTodoCount = 0
        @Volatile var dailyReport: WatchDailyReport? = null
        @Volatile var dailyReportVersion = 0
        @Volatile var smartWatches: List<WatchSmartWatchItem> = emptyList()
        @Volatile var smartWatchVersion = 0
        @Volatile var onUiDirty: (() -> Unit)? = null

        private fun notifyUiDirty() {
            val s = instance ?: return
            s.main.post { onUiDirty?.invoke() }
        }

        @Volatile var weatherTempC: Int? = null
        @Volatile var weatherLowC: Int? = null
        @Volatile var weatherHighC: Int? = null
        @Volatile var weatherCode = "partly_cloudy"
        @Volatile var weatherLabel = ""
        @Volatile var weatherCity = ""
        @Volatile var weatherUpdatedAt = 0L

        @Volatile var pendingAskKind = ""
        @Volatile var pendingAskId = ""
        @Volatile var pendingAskText = ""

        @Volatile var charging = false
        @Volatile var plugged = "none"
        @Volatile var onWrist: Boolean? = null
        @Volatile var heartRateBpm: Int? = null
        @Volatile var hrvRmssdMs: Float? = null
        @Volatile var hrvSdnnMs: Float? = null
        @Volatile var hrvQuality: Float? = null
        @Volatile var activityState = "still"
        @Volatile var motionHint = "still"
        @Volatile var cadenceSpm = 0
        @Volatile var stillMin = 0
        @Volatile var wristTempC: Float? = null
        @Volatile var wristAmbTempC: Float? = null
        @Volatile var wristTempRawNote = ""
        @Volatile var pressureHpa: Float? = null
        @Volatile var altitudeDeltaM: Float = 0f
        @Volatile var ambientLux: Float? = null
        @Volatile var batteryPct = -1
        @Volatile var sensorMeasuring = false
        @Volatile var sensorNote = "传感器未启动"
        @Volatile var uiVersion = 0

        @Volatile private var instance: WatchService? = null

        fun start(ctx: Context, action: String? = null) {
            userStopped = false
            val i = Intent(ctx, WatchService::class.java).setAction(action)
            ctx.startForegroundService(i)
        }

        fun stop(ctx: Context) {
            userStopped = true
            ctx.stopService(Intent(ctx, WatchService::class.java))
        }

        fun triggerRemoteSnap(scene: String = "auto"): Boolean {
            val s = instance ?: return false
            if (privacy) {
                setGlance("隐私拦截", "摄像头已拦截", "电脑开着隐私模式，无法触发抓拍")
                return false
            }
            val l = s.link
            if (l == null || !l.online) {
                DebugLog.i("遥控拍拦截：linkOnline=${l?.online}")
                setGlance("未连线", "还没连上桌宠", "请确认蓝牙代理或 Wi-Fi 正常")
                return false
            }
            DebugLog.i("遥控手机看一眼：scene=$scene")
            s.vibrateLight()
            setGlance("遥控抓拍", "已通知手机看一眼", "等待画面分析结果回到手表…")
            return l.send(JSONObject().put("type", "watch_remote_snap").put("scene", scene).put("at", System.currentTimeMillis()))
        }

        fun replyPendingAsk(ok: Boolean): Boolean {
            val s = instance ?: return false
            val l = s.link ?: return false
            if (!l.online || pendingAskKind.isEmpty()) return false
            val msg = JSONObject().put("type", "answer").put("kind", pendingAskKind).put("ok", ok)
            if (pendingAskId.isNotEmpty()) msg.put("id", pendingAskId)
            val sent = l.send(msg)
            if (sent) {
                s.vibrateLight()
                pendingAskKind = ""
                pendingAskId = ""
                pendingAskText = ""
                uiVersion++
            }
            return sent
        }

        fun updateMuteSpeaker(mute: Boolean) {
            muteSpeaker = mute
            instance?.talk?.muteSpeaker = mute
            uiVersion++
        }

        @Volatile private var lastDashboardSyncAt = 0L

        fun requestDashboardSync(force: Boolean = false): Boolean {
            val l = instance?.link ?: return false
            if (!l.online) return false
            val now = System.currentTimeMillis()
            if (!force && now - lastDashboardSyncAt < 15_000L) return true
            val sent = l.send(JSONObject().put("type", "sync_dashboard"))
            if (sent) lastDashboardSyncAt = now
            return sent
        }

        fun markTodoDone(id: String): Boolean {
            val s = instance ?: return false
            val l = s.link ?: return false
            if (!l.online || id.isBlank()) return false
            val idVal: Any = id.toIntOrNull() ?: id
            val sent = l.send(JSONObject().put("type", "todo_action").put("op", "done").put("id", idVal))
            if (sent) {
                s.vibrateLight()
                val next = todos.filterNot { it.id == id }
                todos = next
                openTodoCount = next.size
                nextTodoTitle = next.firstOrNull()?.what.orEmpty()
                nextTodoDue = next.firstOrNull()?.dueAt.orEmpty()
                todosVersion++
                uiVersion++
                notifyUiDirty()
            }
            return sent
        }

        fun stopSmartWatcher(id: String): Boolean {
            val s = instance ?: return false
            val l = s.link ?: return false
            if (!l.online || id.isBlank()) return false
            val sent = l.send(JSONObject().put("type", "smart_watch_action").put("op", "stop").put("id", id))
            if (sent) {
                s.vibrateLight()
                smartWatches = smartWatches.filterNot { it.id == id }
                smartWatchVersion++
                uiVersion++
                notifyUiDirty()
            }
            return sent
        }

        fun measureSensorsNow(includeHrv: Boolean = true) {
            val s = instance ?: return
            s.sensors?.measureNow(includeHrv)
        }

        private fun setGlance(tag: String, title: String, body: String) {
            glanceTag = tag
            glanceTitle = title
            glanceBody = body
            glanceAt = System.currentTimeMillis()
            uiVersion++
        }
    }

    private lateinit var outbox: Outbox
    private lateinit var pcJournal: PcJournal
    @Volatile private var link: Link? = null
    @Volatile private var sensors: WatchSensorHub? = null
    @Volatile private var mic: MicRecorder? = null
    @Volatile private var talk: Talk? = null
    private var sender: Thread? = null
    @Volatile private var alive = false
    @Volatile private var senderGen = 0
    private val retryLock = Any()
    private val retryAfter = HashMap<String, Long>()
    private val retryCount = HashMap<String, Int>()
    private val seenTimedNotices = LinkedHashSet<String>()
    private val wake = Object()
    private val acks = LinkedBlockingQueue<JSONObject>()
    private val journalAcks = LinkedBlockingQueue<JSONObject>()
    private val main = Handler(Looper.getMainLooper())
    private val replyBuf = StringBuilder()
    private var netCb: ConnectivityManager.NetworkCallback? = null
    private var micWakeLock: PowerManager.WakeLock? = null

    private val hub = MicHub({ frame -> onMicFrame(frame) }) { err ->
        main.post {
            micRecording = false
            micNote = err
            releaseMicWakeLock()
            goForeground(withMic = false)
            uiVersion++
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val journalFile = File(filesDir, "pc_journal.json")
        val legacyJournal = File(filesDir, "outbox/pc_journal.json")
        if (legacyJournal.exists()) {
            try {
                if (!journalFile.exists()) {
                    if (!legacyJournal.renameTo(journalFile)) {
                        legacyJournal.copyTo(journalFile, overwrite = true)
                        legacyJournal.delete()
                    }
                } else {
                    legacyJournal.delete()
                }
            } catch (_: Exception) { }
        }
        outbox = Outbox(this)
        outbox.sweepStaleTemps()
        try {
            val cutoff = System.currentTimeMillis() - 3600_000L
            cacheDir.listFiles()?.forEach { f ->
                if (f.isFile && f.name.startsWith("mic-") && f.name.endsWith(".m4a") && f.lastModified() < cutoff) {
                    f.delete()
                }
            }
        } catch (_: Exception) { }
        pcJournal = PcJournal(journalFile)
        DebugLog.init(this)
        DebugLog.i("手表服务启动")
        loadCachedWeather()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_LINK, "桌宠手表连接", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CH_GLANCE, "桌宠抬腕卡片", NotificationManager.IMPORTANCE_LOW))
        instance = this
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        userStopped = false
        try {
            goForeground()
        } catch (e: SecurityException) {
            Log.w(TAG, "手表前台服务带麦启动受限，先降级无麦模式", e)
            goForeground(withMic = false)
        }
        val justCreatedSensors = sensors == null
        if (sensors == null) {
            sensors = WatchSensorHub(
                this,
                onReport = { j ->
                    if (!privacy) {
                        val pcDirect = (link?.online == true) && (!cloudCore || pcOnline)
                        if (!pcDirect) {
                            pcJournal.recordHealth(j, "watch")
                        }
                        val sent = link?.send(j) ?: false
                        if (!sent && (j.has("heartRate") || j.has("hrv") || j.has("sleep") || j.optInt("stillMin", 0) >= 15 || j.optInt("ongoingSleepMin", 0) >= 12)) {
                            outbox.addEvent(j)
                            poke()
                        }
                    }
                },
                onSteps = { steps, since, at ->
                    if (!privacy) {
                        val pcDirect = (link?.online == true) && (!cloudCore || pcOnline)
                        if (!pcDirect) {
                            pcJournal.recordSteps(steps, since, at, "watch")
                        }
                        outbox.addEvent(
                            JSONObject()
                                .put("type", "steps")
                                .put("delta", steps)
                                .put("source", "watch")
                                .put("sinceMs", since)
                                .put("atMs", at),
                        )
                        poke()
                    }
                },
                onChanged = { syncSensorSnapshot() },
                isPrivacyOn = { privacy },
            ).also { it.start() }
            syncSensorSnapshot()
        }
        if (intent?.action == ACTION_RELOAD_PAIR) {
            reloadPairing()
        } else if (link == null) {
            beginLink()
        }
        when (intent?.action) {
            ACTION_KICK -> {
                sensors?.ensurePermissionSensors()
                sensors?.refreshBatteryAndPush()
                sensors?.recheckWearIfStuck("前台抬腕佩戴复核")
                syncMicWithSensorState()
                requestDashboardSync()
                poke()
            }
            ACTION_RELOAD_PAIR -> { sensors?.refreshBatteryAndPush(); poke() }
            ACTION_MIC_ON -> micOn()
            ACTION_MIC_OFF -> micOff()
            ACTION_MEETING_ON -> meetingStart()
            ACTION_MEETING_OFF -> meetingStop()
            ACTION_TALK_ON -> talkStart()
            ACTION_TALK_OFF -> talkStop("已结束说话", tellBrain = true)
            ACTION_LIVE_ON -> liveAsk(true)
            ACTION_LIVE_OFF -> liveAsk(false)
            ACTION_MEASURE_NOW -> sensors?.measureNow(includeHrv = true)
            ACTION_PROBE_SENSORS -> sensors?.probeRawSensors()
            ACTION_PERIODIC_TICK -> {
                if (!justCreatedSensors) sensors?.onPeriodicAlarmTick()
                poke()
            }
        }
        WatchAlarmReceiver.releaseHandoffWakeLock()
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!userStopped && Pairing.load(this) != null) {
            DebugLog.i("卡片划掉：安排 3 秒后通过静态闹钟自拉起保活")
            sensors?.scheduleReviveSoon(3_000L)
        }
        super.onTaskRemoved(rootIntent)
    }

    private fun syncSensorSnapshot() {
        val s = sensors ?: return
        charging = s.charging
        plugged = s.plugged
        onWrist = s.onWrist
        heartRateBpm = s.heartRateBpm
        hrvRmssdMs = s.hrvRmssdMs
        hrvSdnnMs = s.hrvSdnnMs
        hrvQuality = s.hrvQuality
        activityState = s.activityState
        motionHint = s.motionHint
        cadenceSpm = s.cadenceSpm
        stillMin = s.stillMin
        wristTempC = s.wristTempC
        wristAmbTempC = s.wristAmbTempC
        wristTempRawNote = s.wristTempRawNote
        pressureHpa = s.pressureHpa
        altitudeDeltaM = s.altitudeDeltaM
        ambientLux = s.ambientLux
        batteryPct = s.batteryPct
        sensorMeasuring = s.measuring
        sensorNote = s.statusNote
        syncMicWithSensorState()
        uiVersion++
    }

    private fun watchMicMode(): WatchMicPolicy.Mode {
        val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        val screenOn = try {
            (getSystemService(POWER_SERVICE) as PowerManager).isInteractive
        } catch (_: Exception) {
            false
        }
        val freshLux = sensors?.let { s ->
            if (s.ambientLuxAt > 0L && System.currentTimeMillis() - s.ambientLuxAt <= 25 * 60_000L) s.ambientLux else null
        }
        return WatchMicPolicy.evaluate(
            hour = hour,
            screenOn = screenOn,
            charging = charging,
            onWrist = onWrist,
            activityState = activityState,
            stillMin = stillMin,
            ambientLux = freshLux,
            meetingOn = meetingOn,
            liveOn = liveOn,
        )
    }

    private fun syncMicWithSensorState() {
        if (!micOn) {
            micRecording = false
            return
        }
        if (privacy) {
            if (mic?.recording == true || hub.running || micRecording) {
                mic?.discard()
                updateHub()
            }
            micRecording = false
            return
        }
        if (talkOn) {
            micRecording = false
            return
        }
        val mode = watchMicMode()
        if (mode == WatchMicPolicy.Mode.PAUSE) {
            val wasRec = mic?.recording == true || hub.running || micRecording
            if (wasRec) {
                mic?.stop(sendQuietLast = false)
                updateHub()
            }
            micRecording = false
            val nextPauseNote = if (charging) "充电暂停收音" else "离腕待机（戴回自动恢复）"
            if (micNote != nextPauseNote || wasRec) {
                micNote = nextPauseNote
                DebugLog.i("手表随身听：${micNote}")
                if (glanceTag.contains("随身听")) {
                    setGlance("随身听待机", nextPauseNote, "戴回手腕或离开底座后自动恢复收音")
                }
                goForeground(withMic = false)
                uiVersion++
            }
        } else {
            val nextNote = if (mode == WatchMicPolicy.Mode.NIGHT_QUIET) "夜间严门控收音" else "手腕收音中"
            if (mic?.recording != true || !hub.running) {
                mic?.start()
                val err = updateHub()
                micRecording = (err == null && hub.running)
                micNote = err ?: nextNote
                DebugLog.i("手表随身听：自动恢复收音（${micNote}，recording=$micRecording）")
                if (micRecording && glanceTag.contains("随身听")) {
                    setGlance("随身听", nextNote, "已自动恢复手腕旁听（离腕或充电时会自动暂停）")
                }
                goForeground(withMic = micRecording)
                uiVersion++
            } else {
                micRecording = true
                if (micNote != nextNote && !micNote.startsWith("缺")) {
                    micNote = nextNote
                    if (glanceTag.contains("随身听待机")) {
                        setGlance("随身听", nextNote, "已自动恢复手腕旁听")
                    }
                    goForeground(withMic = true)
                    uiVersion++
                }
            }
        }
    }

    private fun reloadPairing() {
        DebugLog.i("重新加载手表配对信息")
        alive = false
        senderGen++
        connected = false
        poke()
        link?.stop()
        link = null
        val prevSender = sender
        sender = null
        prevSender?.interrupt()
        try { prevSender?.join(1500L) } catch (_: Exception) { }
        netCb?.let { try { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(it) } catch (_: Exception) { } }
        netCb = null
        setGlance("连接中", "正在连接桌宠…", "配对已写入，马上连线")
        beginLink()
    }

    private fun beginLink() {
        val pair = Pairing.load(this)
        if (pair == null) {
            connected = false
            status = "未配对（电脑端「⌚ 手表」页一键写入）"
            setGlance("未配对", "尚未绑定桌宠", "请在电脑控制台「⌚ 手表」页一键 USB 写入")
            running = true
            uiVersion++
            return
        }
        running = true
        alive = true
        link = Link(
            this,
            pair,
            object : Link.Events {
                override fun onState(text: String) {
                    main.post {
                        status = text
                        connected = link?.online == true
                        DebugLog.i("手表连接：$text")
                        uiVersion++
                        goForeground()
                    }
                }

                override fun onWelcome(privacy: Boolean, cloudCore: Boolean, pcOnline: Boolean) {
                    main.post {
                        connected = true
                        WatchService.privacy = privacy
                        WatchService.cloudCore = cloudCore
                        WatchService.pcOnline = pcOnline
                        if (privacy) {
                            mic?.discard()
                            talkStop("电脑开了隐私模式", tellBrain = false)
                            updateHub()
                            setGlance("隐私模式", "已连上（隐私暂停）", "电脑托盘开了隐私模式，暂不同步")
                        } else {
                            if (glanceTag == "未连线" || glanceTag == "待命" || glanceTag == "未配对" || glanceTag == "连接中") {
                                setGlance("已就绪", "已连上桌宠", "可按键说话、开随身听，或遥控手机看一眼")
                            }
                            if (micOn && !talkOn) syncMicWithSensorState()
                            if (meetingOn) {
                                link?.send(JSONObject().put("type", "watch_meeting").put("on", true).put("at", System.currentTimeMillis()))
                            }
                        }
                        sensors?.refreshBatteryAndPush()
                        poke()
                        uiVersion++
                    }
                }

                override fun onTimedNotice(head: JSONObject) {
                    val id = head.optString("id")
                    val title = head.optString("title").ifEmpty { "到点提醒" }
                    val text = head.optString("text")
                    if (!shouldSuppressWatchNotice(id, title, text) && text.isNotBlank()) {
                        main.post {
                            setGlance("⏰ 提醒", title, text)
                            vibrateDouble()
                            showReminderNote(id.ifBlank { "$title|$text" }, title, text)
                        }
                    }
                    if (id.isNotEmpty()) {
                        outbox.addEvent(
                            JSONObject()
                                .put("type", "notice_shown")
                                .put("id", id)
                                .put("at", System.currentTimeMillis()),
                        )
                        poke()
                    }
                }

                override fun onMessage(head: JSONObject, body: ByteArray) {
                    when (head.optString("type")) {
                        "ack" -> acks.offer(head)
                        "journal_ack" -> journalAcks.offer(head)
                        else -> main.post { handleBrainMessage(head, body) }
                    }
                }
            },
            deviceKind = "watch",
            appVersion = "0.2.0",
            alwaysTryLan = true,
        ).also { it.start() }

        val mySenderGen = ++senderGen
        sender = Thread({ senderLoop(mySenderGen) }, "watch-sender-$mySenderGen").also { it.start() }

        val cm = getSystemService(ConnectivityManager::class.java)
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                main.postDelayed({ link?.let { if (!it.online) it.reconnect() } }, 1500L)
            }
        }
        try {
            cm.registerDefaultNetworkCallback(cb)
            netCb = cb
        } catch (_: Exception) { }
    }

    private fun handleBrainMessage(head: JSONObject, body: ByteArray) {
        when (head.optString("type")) {
            "ack" -> acks.offer(head)
            "journal_ack" -> journalAcks.offer(head)
            "pc_state" -> {
                val wasOnline = pcOnline
                cloudCore = head.optBoolean("cloudCore", true)
                pcOnline = head.optBoolean("online", false)
                status = if (cloudCore) (if (pcOnline) "云端 + 电脑在线" else "云端值守（电脑离线）") else status
                if (!wasOnline && pcOnline) {
                    synchronized(retryLock) { retryAfter.clear(); retryCount.clear() }
                    sensors?.refreshBatteryAndPush()
                    poke()
                }
                uiVersion++
            }
            "privacy" -> {
                privacy = head.optBoolean("on")
                if (privacy) {
                    mic?.discard()
                    talkStop("电脑开了隐私模式", tellBrain = false)
                    setGlance("隐私模式", "已暂停同步", "电脑托盘开启了隐私模式")
                } else if (micOn && !talkOn) {
                    syncMicWithSensorState()
                }
                updateHub()
                uiVersion++
            }
            "camera_ambient_note" -> {
                val title = head.optString("title").ifEmpty { "眼镜预演" }
                val summary = head.optString("summary")
                val ocr = head.optString("text")
                if (summary.isNotBlank()) {
                    val full = if (ocr.isNotBlank() && !summary.contains(ocr.take(12))) "$summary\n字：${ocr.take(90)}" else summary
                    val tag = if (head.optBoolean("mandatory")) "⚡ 必看" else "👓 眼镜"
                    setGlance(tag, title, full)
                    vibrateLight()
                    showGlanceNote("👓 $title", summary)
                }
            }
            "live_state" -> {
                liveOn = head.optBoolean("on")
                val hint = head.optString("hint")
                syncMicWithSensorState()
                liveNote = if (liveOn && !(micOn && hub.running)) "请同时打开「手表随身听」收音" else hint
                if (hint.isNotBlank()) setGlance("⚡ 实时答题", if (liveOn) "已开启" else "已关闭", hint)
                uiVersion++
            }
            "live_answer" -> {
                val q = head.optString("q")
                val a = head.optString("a")
                if (a.isNotBlank()) {
                    setGlance("⚡ 实时答题", q.ifEmpty { "课堂解答" }, a)
                    vibrateLight()
                    showGlanceNote("⚡ $q", a)
                }
            }
            "companion_banter" -> {
                val text = head.optString("text")
                val angle = head.optString("angle").ifEmpty { "悄悄说" }
                if (text.isNotBlank()) {
                    setGlance("💬 吐槽", angle, text)
                    vibrateLight()
                    showGlanceNote("💬 桌宠悄悄说", text)
                }
            }
            "notice" -> {
                val id = head.optString("id")
                val title = head.optString("title").ifEmpty { "桌宠提醒" }
                val text = head.optString("text")
                if (!shouldSuppressWatchNotice(id, title, text) && text.isNotBlank()) {
                    setGlance("📣 提醒", title, text)
                    vibrateDouble()
                    showReminderNote(id.ifBlank { "$title|$text" }, title, text)
                }
                if (id.isNotEmpty()) {
                    outbox.addEvent(JSONObject().put("type", "notice_shown").put("id", id).put("at", System.currentTimeMillis()))
                    poke()
                }
            }
            "asks" -> parseTopAsk(head)
            "todos_sync" -> {
                val arr = head.optJSONArray("items")
                val parsed = ArrayList<WatchTodoItem>()
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val what = o.optString("what").trim()
                        if (what.isEmpty()) continue
                        parsed.add(
                            WatchTodoItem(
                                id = o.optString("id"),
                                what = what,
                                dueAt = o.optString("dueAt").take(16).replace("T", " "),
                                watched = o.optBoolean("watched", false),
                                prepped = o.optBoolean("prepped", false),
                            ),
                        )
                    }
                }
                todos = parsed
                openTodoCount = parsed.size
                nextTodoTitle = parsed.firstOrNull()?.what.orEmpty()
                nextTodoDue = parsed.firstOrNull()?.dueAt.orEmpty()
                todosVersion++
                todosSyncSeq++
                uiVersion++
                notifyUiDirty()
            }
            "weather_sync" -> {
                val tempD = if (!head.isNull("tempC")) head.optDouble("tempC", Double.NaN) else Double.NaN
                if (!tempD.isNaN()) {
                    weatherTempC = tempD.roundToInt()
                    val loD = if (!head.isNull("lowC")) head.optDouble("lowC", Double.NaN) else Double.NaN
                    val hiD = if (!head.isNull("highC")) head.optDouble("highC", Double.NaN) else Double.NaN
                    weatherLowC = if (loD.isNaN()) null else loD.roundToInt()
                    weatherHighC = if (hiD.isNaN()) null else hiD.roundToInt()
                    weatherCode = head.optString("code").ifBlank { "partly_cloudy" }
                    weatherLabel = head.optString("label").ifBlank { "多云" }
                    weatherCity = head.optString("city").trim()
                    weatherUpdatedAt = head.optLong("updatedAt", System.currentTimeMillis())
                    saveCachedWeather()
                    uiVersion++
                    notifyUiDirty()
                }
            }
            "daily_report_sync" -> {
                val periodKey = head.optString("periodKey").trim()
                if (periodKey.isNotEmpty()) {
                    dailyReport = WatchDailyReport(
                        periodKey = periodKey,
                        title = head.optString("title", periodKey),
                        moodLabel = head.optString("moodLabel", "平稳"),
                        todosDone = head.optInt("todosDone", 0),
                        sleepMin = if (head.has("sleepMin") && !head.isNull("sleepMin")) head.optInt("sleepMin") else null,
                        screenTotalMin = head.optInt("screenTotalMin", 0),
                        summaryText = head.optString("summaryText", ""),
                        personaNote = head.optString("personaNote", ""),
                        isLivePreview = head.optBoolean("isLivePreview", false),
                    )
                    dailyReportVersion++
                    uiVersion++
                    notifyUiDirty()
                }
            }
            "smart_watch_sync" -> {
                val arr = head.optJSONArray("items")
                val parsed = ArrayList<WatchSmartWatchItem>()
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val id = o.optString("id").trim()
                        val title = o.optString("title").trim()
                        if (id.isEmpty() || title.isEmpty()) continue
                        parsed.add(
                            WatchSmartWatchItem(
                                id = id,
                                kind = o.optString("kind", "stock"),
                                title = title,
                                state = o.optString("state", "active"),
                                detail = o.optString("detail", ""),
                                latestAlert = o.optString("latestAlert", ""),
                                latestAlertAt = o.optLong("latestAlertAt", 0L),
                            ),
                        )
                    }
                }
                smartWatches = parsed
                smartWatchVersion++
                uiVersion++
                notifyUiDirty()
            }
            "answer_result" -> {
                val text = head.optString("text")
                if (text.isNotBlank()) {
                    setGlance("回执", if (head.optBoolean("ok")) "已办妥" else "提示", text)
                }
            }
            "talk_state" -> when (head.optString("state")) {
                "listening" -> { talkNote = "在听，请说…"; uiVersion++ }
                "no_pet" -> talkStop("电脑桌宠未开", tellBrain = false)
                "off" -> {
                    val why = head.optString("why").ifEmpty { "对话结束" }
                    if (head.optBoolean("afterPlay") && talk != null) {
                        talk?.finishThenStop { talkStop(why, tellBrain = false) }
                    } else {
                        talkStop(why, tellBrain = false)
                    }
                }
            }
            "talk_heard" -> {
                talk?.heard()
                talkNote = "听到：${head.optString("text").take(24)}"
                uiVersion++
            }
            "talk_text" -> {
                talk?.touch()
                replyBuf.append(head.optString("text"))
                if (head.optBoolean("done")) {
                    val t = replyBuf.toString().trim()
                    replyBuf.setLength(0)
                    if (t.isNotEmpty()) {
                        setGlance("💬 桌宠", "回复", t)
                        vibrateLight()
                    }
                }
            }
            "talk_audio" -> talk?.play(body)
            "talk_barge_result" -> talk?.bargeResult(head.optBoolean("ok"))
        }
    }

    private fun shouldVibrateForAsk(askKey: String): Boolean {
        if (askKey.isBlank()) return false
        val sp = getSharedPreferences("watch_asks_seen", MODE_PRIVATE)
        val seen = (sp.getString("keys", "") ?: "").split('\n').filter { it.isNotEmpty() }.toMutableList()
        if (askKey in seen) return false
        seen.add(askKey)
        sp.edit().putString("keys", seen.takeLast(80).joinToString("\n")).apply()
        return true
    }

    private fun parseTopAsk(head: JSONObject) {
        val execs = head.optJSONArray("execApprovals")
        if (execs != null && execs.length() > 0) {
            val e = execs.optJSONObject(0)
            if (e != null && e.optString("goal").isNotBlank()) {
                val goal = e.optString("goal")
                val step = e.optString("stepTitle")
                val id = e.optString("id")
                pendingAskKind = "exec"
                pendingAskId = id
                pendingAskText = if (step.isNotBlank()) "$goal · $step" else goal
                if (shouldVibrateForAsk("exec:$id:$pendingAskText")) vibrateDouble()
                uiVersion++
                return
            }
        }
        val pending = head.optJSONObject("pending")
        if (pending != null && pending.optString("what").isNotBlank()) {
            val what = pending.optString("what")
            pendingAskKind = "pending"
            pendingAskId = ""
            pendingAskText = what
            if (shouldVibrateForAsk("pending:$what")) vibrateDouble()
            uiVersion++
            return
        }
        val offers = head.optJSONArray("offers")
        if (offers != null && offers.length() > 0) {
            val o = offers.optJSONObject(0)
            if (o != null && o.optString("ask").isNotBlank()) {
                val id = o.optString("id")
                val ask = o.optString("ask")
                pendingAskKind = "event"
                pendingAskId = id
                pendingAskText = ask
                if (shouldVibrateForAsk("event:$id:$ask")) vibrateDouble()
                uiVersion++
                return
            }
        }
        pendingAskKind = ""
        pendingAskId = ""
        pendingAskText = ""
        uiVersion++
    }

    private fun hubWanted() = talkOn || (!privacy && micOn && watchMicMode() != WatchMicPolicy.Mode.PAUSE)

    private fun acquireMicWakeLock() {
        try {
            val wl = micWakeLock ?: getSystemService(PowerManager::class.java)
                ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "partita:watch_mic")
                ?.also { it.setReferenceCounted(false); micWakeLock = it }
            if (wl != null && !wl.isHeld) wl.acquire(4 * 3600_000L)
        } catch (_: Exception) { }
    }

    private fun releaseMicWakeLock() {
        try {
            val wl = micWakeLock
            if (wl != null && wl.isHeld) wl.release()
        } catch (_: Exception) { }
    }

    private fun updateHub(): String? {
        if (!hubWanted()) {
            hub.release()
            releaseMicWakeLock()
            goForeground(withMic = false)
            return null
        }
        if (hub.running) {
            acquireMicWakeLock()
            return null
        }
        goForeground(withMic = true)
        val err = hub.ensure()
        if (err == null && hub.running) acquireMicWakeLock() else releaseMicWakeLock()
        return err
    }

    private fun onMicFrame(frame: ShortArray) {
        val t = talk
        if (talkOn && t != null) {
            t.onFrame(frame)
            return
        }
        if (privacy) return
        if (micOn) mic?.feed(frame)
        if (liveOn) link?.send(JSONObject().put("type", "live_audio"), pcmBytes(frame))
    }

    private fun micOn() {
        if (privacy) {
            micNote = "隐私模式开着"
            setGlance("隐私模式", "随身听已暂停", "电脑托盘开启了隐私模式")
            uiVersion++
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            micNote = "缺麦克风权限"
            uiVersion++
            return
        }
        micOn = true
        if (mic == null) {
            mic = MicRecorder(
                this,
                outbox,
                nightQuiet = { watchMicMode() == WatchMicPolicy.Mode.NIGHT_QUIET },
                trimMaxBytes = 128L * 1024 * 1024,
                trimMaxAgeMs = 3L * 24 * 3600_000L,
            ) { poke() }
        }
        val mode = watchMicMode()
        if (!privacy && !talkOn && mode != WatchMicPolicy.Mode.PAUSE) mic?.start()
        if (mode == WatchMicPolicy.Mode.PAUSE) {
            updateHub()
            micRecording = false
            micNote = if (charging) "充电暂停收音" else "离腕待机（戴回自动恢复）"
            DebugLog.i("手表随身听已开启，当前处于暂停状态：$micNote")
            setGlance("随身听待机", micNote, "戴回手腕或取下充电座后会自动恢复收音")
        } else {
            val err = updateHub()
            micRecording = (err == null && hub.running)
            micNote = err ?: if (mode == WatchMicPolicy.Mode.NIGHT_QUIET) "夜间严门控收音" else "手腕收音中"
            if (!hub.running) {
                micOn = false
                micRecording = false
                mic?.stop()
                DebugLog.i("手表随身听启动失败：$micNote")
                setGlance("麦克风提示", "随身听没起起来", micNote.ifBlank { "请保持屏幕点亮在前台重试" })
            } else {
                DebugLog.i("手表随身听已开启（持局部唤醒锁防息屏休眠，模式=$mode）")
                setGlance("随身听", "手腕收音中", "息屏持续旁听（离腕或充电时自动暂停）")
            }
        }
        uiVersion++
        goForeground(withMic = micRecording)
    }

    private fun micOff() {
        micOn = false
        micRecording = false
        mic?.stop()
        micNote = ""
        updateHub()
        DebugLog.i("手表随身听已关闭")
        if (glanceTag.contains("随身听")) {
            setGlance("已就绪", "随身听已停止", "最后一段录音会自动上传转写并归档")
        }
        uiVersion++
        goForeground(withMic = false)
    }

    private fun meetingStart() {
        meetingOn = true
        if (!micOn) micOn() else syncMicWithSensorState()
        if (!micOn || !hub.running) {
            meetingOn = false
            return
        }
        vibrateLight()
        val msg = JSONObject().put("type", "watch_meeting").put("on", true).put("at", System.currentTimeMillis())
        val sent = link?.send(msg) ?: false
        if (!sent) { outbox.addEvent(msg); poke() }
        DebugLog.i("📌 已进入开会模式（sent=$sent）")
        setGlance("📌 开会中", "线下会议记录中", "随身听已开启，可按表冠息屏；散会点「结束开会」自动出纪要与待办")
        uiVersion++
        goForeground()
    }

    private fun meetingStop() {
        meetingOn = false
        vibrateDouble()
        val msg = JSONObject().put("type", "watch_meeting").put("on", false).put("at", System.currentTimeMillis())
        val sent = link?.send(msg) ?: false
        if (!sent) { outbox.addEvent(msg); poke() }
        if (micOn) micOff()
        DebugLog.i("📌 已标记散会（sent=$sent）")
        setGlance("📌 已散会", "正在收拢会议纪要", "最后一段录音上传后，几分钟内自动在本机整理纪要与待办")
        uiVersion++
        goForeground()
    }

    private fun talkStart() {
        if (talkOn) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            talkNote = "缺麦克风权限"; uiVersion++; return
        }
        val l = link
        if (l == null || !l.online) {
            talkNote = "还没连上桌宠"
            setGlance("未连线", "还没连上桌宠", "请确认蓝牙代理或 Wi-Fi 正常")
            uiVersion++
            return
        }
        if (privacy) {
            talkNote = "隐私模式开着"
            setGlance("隐私模式", "暂时不能对话", "电脑托盘开了隐私模式")
            uiVersion++
            return
        }
        mic?.stop()
        talkOn = true
        val err = updateHub()
        if (err != null || !hub.running) {
            talkOn = false
            talkNote = err ?: hub.lastError
            DebugLog.i("按键说话启动失败：$talkNote")
            setGlance("麦克风提示", "没能打开麦克风", talkNote.ifBlank { "请摘下充电底座并在前台重试" })
            if (micOn && !privacy) mic?.start()
            uiVersion++
            return
        }
        val t = Talk({ h, b -> link?.send(h, b) ?: false }) { why -> talkStop(why, tellBrain = true) }
        t.muteSpeaker = muteSpeaker
        talkNote = "正在听，请说…"
        replyBuf.setLength(0)
        l.send(JSONObject().put("type", "talk").put("on", true).put("wake", false).put("silent", muteSpeaker))
        t.start(null)
        talk = t
        vibrateLight()
        uiVersion++
    }

    private fun talkStop(why: String, tellBrain: Boolean) {
        if (!talkOn) return
        talkOn = false
        talk?.stop()
        talk = null
        if (tellBrain) link?.send(JSONObject().put("type", "talk").put("on", false))
        talkNote = why
        if (micOn && !privacy) syncMicWithSensorState()
        updateHub()
        uiVersion++
    }

    private fun liveAsk(on: Boolean) {
        val sent = link?.send(JSONObject().put("type", "live").put("on", on)) ?: false
        if (!sent) liveNote = "还没连上桌宠"
        else if (on && !micOn) micOn()
        uiVersion++
    }

    private fun pcmBytes(pcm: ShortArray): ByteArray {
        val b = ByteArray(pcm.size * 2)
        for (i in pcm.indices) {
            val v = pcm[i].toInt()
            b[i * 2] = (v and 0xff).toByte()
            b[i * 2 + 1] = ((v shr 8) and 0xff).toByte()
        }
        return b
    }

    private fun poke() = synchronized(wake) { wake.notifyAll() }
    private fun nap(ms: Long) = synchronized(wake) { wake.wait(ms) }

    private fun senderLoop(myGen: Int) {
        while (alive && senderGen == myGen) {
            try {
                val l = link
                if (l == null || !l.online) { nap(5_000); continue }
                if (privacy) { nap(20_000); continue }
                val ev = outbox.peekEvent()
                if (ev != null) {
                    if (l.send(JSONObject(ev.toString()))) outbox.popEvent(ev) else nap(2_000)
                    continue
                }
                if (!cloudCore || pcOnline) {
                    val jb = pcJournal.peekBatch(50)
                    if (jb != null) {
                        sendJournalBatch(l, jb)
                        continue
                    }
                }
                val now = System.currentTimeMillis()
                val it = outbox.nextItem { item ->
                    if (cloudCore && !pcOnline && item.kind == "audio") return@nextItem false
                    val due = synchronized(retryLock) { retryAfter[item.id] ?: 0L }
                    now >= due
                }
                if (it == null) {
                    val nextDue = synchronized(retryLock) {
                        retryAfter.values.filter { it > now }.minOrNull()
                    }
                    val waitMs = if (nextDue != null) minOf(30_000L, maxOf(2_000L, nextDue - now)) else 30_000L
                    nap(waitMs)
                    continue
                }
                if (!sendItem(l, it)) nap(3_000)
            } catch (_: InterruptedException) {
                return
            } catch (e: Exception) {
                Log.w(TAG, "watch sender error", e)
                nap(5_000)
            }
        }
    }

    private fun sendJournalBatch(l: Link, jb: PcJournal.Batch) {
        journalAcks.clear()
        val msg = JSONObject()
            .put("type", "journal_batch")
            .put("batchId", jb.batchId)
            .put("entries", jb.entries)
        if (!l.send(msg)) { nap(2_000); return }
        val deadline = System.currentTimeMillis() + 25_000L
        while (alive && l.online) {
            val a = journalAcks.poll(1, TimeUnit.SECONDS) ?: if (System.currentTimeMillis() > deadline) break else continue
            if (a.optString("batchId") != jb.batchId) continue
            if (a.optBoolean("ok")) pcJournal.ackBatch(jb.ids)
            else nap(10_000)
            return
        }
        nap(5_000)
    }

    private fun sendItem(l: Link, it: Outbox.Item): Boolean {
        acks.clear()
        val begin = JSONObject().put("type", "item_begin").put("itemId", it.id).put("kind", it.kind)
            .put("name", it.name).put("mime", it.mime).put("size", it.size).put("sha256", it.sha256).put("at", it.at)
        if (it.endAt != null) begin.put("endAt", it.endAt)
        if (!l.send(begin)) return false
        it.file.inputStream().use { input ->
            val buf = ByteArray(256 * 1024)
            var off = 0L
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                while (l.online && l.queued() > 1024 * 1024) Thread.sleep(50)
                if (!l.send(JSONObject().put("type", "item_chunk").put("itemId", it.id).put("offset", off), buf.copyOf(n))) return false
                off += n
            }
        }
        if (!l.send(JSONObject().put("type", "item_end").put("itemId", it.id))) return false
        val deadline = System.currentTimeMillis() + 90_000L
        while (alive && l.online) {
            val a = acks.poll(1, TimeUnit.SECONDS) ?: if (System.currentTimeMillis() > deadline) break else continue
            if (a.optString("itemId") != it.id) continue
            if (a.optBoolean("ok") || !a.optBoolean("retry")) {
                outbox.remove(it.id)
                synchronized(retryLock) { retryAfter.remove(it.id); retryCount.remove(it.id) }
            } else {
                synchronized(retryLock) {
                    val attempts = (retryCount[it.id] ?: 0).coerceAtMost(5)
                    retryCount[it.id] = attempts + 1
                    retryAfter[it.id] = System.currentTimeMillis() + minOf(30_000L * (1L shl attempts), 15 * 60_000L)
                }
            }
            return true
        }
        if (l.online) l.reconnect()
        return false
    }

    @Suppress("DEPRECATION")
    private fun vibrateLight() {
        try {
            getSystemService(Vibrator::class.java)?.vibrate(VibrationEffect.createOneShot(40, 100))
        } catch (_: Exception) { }
    }

    @Suppress("DEPRECATION")
    private fun vibrateDouble() {
        try {
            getSystemService(Vibrator::class.java)?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 55, 80, 55), -1))
        } catch (_: Exception) { }
    }

    private fun normalizeWatchNoticeText(s: String): String =
        s.trim()
            .replace(Regex("\\s+"), " ")
            .replace(Regex("[：:；;，,。.！!？?]"), "")
            .lowercase()
            .take(160)

    private fun shouldSuppressWatchNotice(id: String, title: String, text: String): Boolean {
        val cleanText = text.trim()
        if (cleanText.isEmpty()) return true
        val now = System.currentTimeMillis()
        val cleanId = id.trim()
        val normTitle = normalizeWatchNoticeText(title.ifBlank { "桌宠提醒" })
        val normText = normalizeWatchNoticeText(cleanText)
        val contentFp = "$normTitle|$normText"
        val bodyFp = if (normText.length >= 12) "body:$normText" else ""
        synchronized(seenTimedNotices) {
            val sp = getSharedPreferences("watch_notice_dedup", MODE_PRIVATE)
            if (seenTimedNotices.isEmpty()) {
                (sp.getString("seen_ids", "") ?: "").split('\n').filter { it.isNotEmpty() }.forEach { seenTimedNotices.add(it) }
            }
            if (cleanId.isNotEmpty() && seenTimedNotices.contains(cleanId)) return true

            val recent = LinkedHashMap<String, Long>()
            for (line in (sp.getString("recent_fp", "") ?: "").split('\n')) {
                val sep = line.lastIndexOf('\t')
                if (sep <= 0) continue
                val key = line.substring(0, sep)
                val ts = line.substring(sep + 1).toLongOrNull() ?: continue
                val maxAge = if (key.startsWith("body:")) 5 * 60_000L else 15 * 60_000L
                if (now - ts in 0 until maxAge) recent[key] = ts
            }
            if (recent.containsKey(contentFp)) return true
            if (bodyFp.isNotEmpty() && recent.containsKey(bodyFp)) return true

            if (cleanId.isNotEmpty()) {
                seenTimedNotices.add(cleanId)
                while (seenTimedNotices.size > 200) {
                    val it = seenTimedNotices.iterator()
                    if (it.hasNext()) { it.next(); it.remove() } else break
                }
            }
            recent[contentFp] = now
            if (bodyFp.isNotEmpty()) recent[bodyFp] = now
            val compactRecent = recent.entries.toList().takeLast(60).joinToString("\n") { "${it.key}\t${it.value}" }
            sp.edit()
                .putString("seen_ids", seenTimedNotices.joinToString("\n"))
                .putString("recent_fp", compactRecent)
                .apply()
            return false
        }
    }

    private fun showReminderNote(tagKey: String, title: String, body: String) {
        val open = PendingIntent.getActivity(this, 3, Intent(this, WatchMainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = Notification.Builder(this, CH_GLANCE)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setCategory(Notification.CATEGORY_REMINDER)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        getSystemService(NotificationManager::class.java).notify(tagKey.take(80), NOTE_REMINDER, n)
    }

    private fun showGlanceNote(title: String, body: String) {
        val open = PendingIntent.getActivity(this, 2, Intent(this, WatchMainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = Notification.Builder(this, CH_GLANCE)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        getSystemService(NotificationManager::class.java).notify(NOTE_GLANCE, n)
    }

    private fun goForeground(withMic: Boolean = hubWanted()) {
        val open = PendingIntent.getActivity(this, 1, Intent(this, WatchMainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val sub = buildString {
            append(status)
            if (meetingOn) append(" · 开会中")
            else if (micOn) {
                when (watchMicMode()) {
                    WatchMicPolicy.Mode.PAUSE -> append(if (charging) " · 充电暂停" else " · 离腕暂停")
                    WatchMicPolicy.Mode.NIGHT_QUIET -> append(" · 夜间严门控")
                    WatchMicPolicy.Mode.NORMAL -> append(" · 随身听开")
                }
            }
            heartRateBpm?.let { append(" · ❤️$it") }
        }
        val n = Notification.Builder(this, CH_LINK)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("桌宠手表")
            .setContentText(sub)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setContentIntent(open)
            .build()
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                val type = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or (if (withMic) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0)
                try {
                    startForeground(NOTE_FG, n, type)
                } catch (_: SecurityException) {
                    startForeground(NOTE_FG, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
                }
            } else if (Build.VERSION.SDK_INT >= 30 && withMic) {
                try {
                    startForeground(NOTE_FG, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
                } catch (_: SecurityException) {
                    startForeground(NOTE_FG, n)
                }
            } else {
                startForeground(NOTE_FG, n)
            }
        } catch (e: IllegalStateException) {
            Log.w(TAG, "前台服务启动受限，稍后重试", e)
        }
    }

    private fun loadCachedWeather() {
        try {
            val sp = getSharedPreferences("partita_watch_weather", Context.MODE_PRIVATE)
            if (sp.contains("tempC")) {
                weatherTempC = sp.getInt("tempC", 0)
                weatherLowC = if (sp.contains("lowC")) sp.getInt("lowC", 0) else null
                weatherHighC = if (sp.contains("highC")) sp.getInt("highC", 0) else null
                weatherCode = sp.getString("code", "partly_cloudy") ?: "partly_cloudy"
                weatherLabel = sp.getString("label", "多云") ?: "多云"
                weatherCity = sp.getString("city", "") ?: ""
                weatherUpdatedAt = sp.getLong("updatedAt", 0L)
            }
        } catch (_: Throwable) { }
    }

    private fun saveCachedWeather() {
        try {
            val sp = getSharedPreferences("partita_watch_weather", Context.MODE_PRIVATE)
            val ed = sp.edit()
            val t = weatherTempC
            if (t != null) ed.putInt("tempC", t) else ed.remove("tempC")
            val lo = weatherLowC
            if (lo != null) ed.putInt("lowC", lo) else ed.remove("lowC")
            val hi = weatherHighC
            if (hi != null) ed.putInt("highC", hi) else ed.remove("highC")
            ed.putString("code", weatherCode)
            ed.putString("label", weatherLabel)
            ed.putString("city", weatherCity)
            ed.putLong("updatedAt", weatherUpdatedAt)
            ed.apply()
        } catch (_: Throwable) { }
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        alive = false
        senderGen++
        running = false
        connected = false
        liveOn = false
        micRecording = false
        sensorMeasuring = false
        poke()
        try { pcJournal.flushSteps() } catch (_: Exception) { }
        sensors?.stop(cancelAlarm = userStopped)
        sensors = null
        mic?.release()
        mic = null
        talk?.stop()
        talk = null
        talkOn = false
        micOn = false
        meetingOn = false
        hub.release()
        releaseMicWakeLock()
        WatchAlarmReceiver.releaseHandoffWakeLock()
        link?.stop()
        link = null
        netCb?.let { try { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(it) } catch (_: Exception) { } }
        netCb = null
        instance = null
        super.onDestroy()
    }
}
