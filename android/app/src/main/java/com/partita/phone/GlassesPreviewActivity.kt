package com.partita.phone

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.graphics.YuvImage
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.MeteringRectangle
import android.media.ExifInterface
import android.media.Image
import android.media.ImageReader
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Range
import android.util.Size
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

class GlassesPreviewActivity : ComponentActivity(), SensorEventListener {
    private data class SceneTuning(
        val key: String,
        val label: String,
        val novelty: Float,
        val still: Float,
        val settleMs: Long,
        val cooldownMs: Long,
        val defaultTrigger: String,
        val autoCapture: Boolean = true,
        val maxPerMin: Int = MAX_PER_MIN,
    )

    private data class FrameSample(
        val gray: ByteArray,
        val grad: ByteArray,
        val meanLuma: Float,
    )

    private val scenes = listOf(
        SceneTuning("auto", "✨ 自动", 0.16f, 0.085f, 1600L, 10_000L, "gaze_dwell", true, 6),
        SceneTuning("classroom", "🎓 课堂/PPT", 0.095f, 0.085f, 850L, 3_800L, "slide_flip", true, 12),
        SceneTuning("outing", "🌿 外出识物", 0.18f, 0.085f, 1600L, 10_000L, "gaze_dwell", true, 6),
        SceneTuning("social", "🤝 社交参考", 0.22f, 0.085f, 2000L, 25_000L, "gaze_dwell", false, 4),
    )

    companion object {
        private const val GRID_W = 12
        private const val GRID_H = 9
        private const val EDGE_GRAD_THR = 20
        private const val DARK_FLOOR = 14f
        private const val BRIGHT_CEIL = 253f
        private const val MAX_PER_MIN = 4
        private const val IMU_MOVING_RAD_S = 0.55f
        private const val MAX_UPLOAD_BYTES = 380 * 1024
        private const val FULL_MAX_LONG_SIDE = 1280
        private const val CROP_MAX_LONG_SIDE = 1440
        private const val CROP_MIN_LONG_SIDE = 960
        private const val STILL_TIMEOUT_MS = 2800L
    }

    @Volatile private var sceneIdx = 0
    @Volatile private var darkCurtain = false
    @Volatile private var useFrontCamera = false
    @Volatile private var cameraClosing = false

    @Volatile private var stabilizerOn = true
    private var hasOis = false
    private var hasPreviewEis = false
    private var hasVideoEis = false
    private var lastGyroNs = 0L
    private var gimbalYaw = 0f
    private var gimbalPitch = 0f
    private var gimbalRoll = 0f
    @Volatile private var instGyroRadS = 0f

    private val zoomSteps = floatArrayOf(1.0f, 2.0f, 3.0f)
    private var zoomIdx = 0
    @Volatile private var zoomRatio = 1.0f
    private var minZoomRatio = 1.0f
    private var maxZoomRatio = 1.0f
    private var hasZoomRatioControl = false

    private val evStepsEv = intArrayOf(0, -1, -2)
    private var evIdx = 0
    @Volatile private var evLevel = 0
    private var userTouchedEv = false
    private var aeCompRange: Range<Int>? = null
    private var aeCompStep = 0.333f

    private enum class RoiMode { OFF, AUTO, MANUAL }

    private var activeArray: Rect? = null
    private var maxAfRegions = 0
    private var maxAeRegions = 0
    @Volatile private var roiMode = RoiMode.OFF
    @Volatile private var viewRoi: RectF? = null
    @Volatile private var sensorRoi: RectF? = null
    @Volatile private var autoHintSensor: PointF? = null
    @Volatile private var autoKindLabel = ""
    @Volatile private var autoHolding = false
    private val autoTracker = AutoScreenTracker()
    private var lastTrackAt = 0L
    private var lastAutoMeterAt = 0L
    private var lastMeteredSensorRoi: RectF? = null
    @Volatile private var autoSubMode = "outing"
    @Volatile private var autoScreenSeenSince = 0L
    private var autoScreenLostSince = 0L
    @Volatile private var autoLastPanAt = 0L
    @Volatile private var lastDetectedScreenRoi: RectF? = null
    private val screenMotionRing = BooleanArray(10)
    private var screenMotionPos = 0
    private var screenMotionCount = 0
    private var screenMotionStreak = 0
    private var screenStaticStreak = 0
    @Volatile private var autoScreenIsVideo = false
    private var lastEffectiveKey = ""
    private var shownBrainSceneVer = -1

    private lateinit var previewStage: FrameLayout
    private lateinit var textureView: TextureView
    private lateinit var roiOverlay: RoiOverlayView
    private lateinit var curtainView: FrameLayout
    private lateinit var curtainStatus: TextView
    private lateinit var curtainResult: TextView
    private lateinit var statusLine: TextView
    private lateinit var sensorLine: TextView
    private lateinit var resultTitle: TextView
    private lateinit var resultBody: TextView
    private lateinit var prevNoteBtn: Button
    private lateinit var nextNoteBtn: Button
    private lateinit var sceneBtn: Button
    private lateinit var darkBtn: Button
    private lateinit var zoomBtn: Button
    private lateinit var evBtn: Button
    private lateinit var roiBtn: Button
    private lateinit var stabBtn: Button
    private var historyIdx = 0
    private var pendingTriggerTask: Runnable? = null

    private var camThread: HandlerThread? = null
    private var camHandler: Handler? = null
    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var previewSurface: Surface? = null
    private var previewReader: ImageReader? = null
    private var stillReader: ImageReader? = null
    private var previewBuilder: CaptureRequest.Builder? = null
    private var sensorOrientation = 90
    private var previewSize = Size(1280, 960)
    private var stillSize = Size(2560, 1920)
    private var smoothFpsRange: Range<Int>? = null
    private var lowPowerFpsRange: Range<Int>? = null
    private var repeatingPaused = false

    private lateinit var sensorManager: SensorManager
    private var gyroSensor: Sensor? = null
    private var linearAccSensor: Sensor? = null
    private var accelSensor: Sensor? = null
    private var proximitySensor: Sensor? = null
    @Volatile private var motionScore = 0f
    @Volatile private var proximityCovered = false
    @Volatile private var hasImuSensor = false
    @Volatile private var deviceRotationDeg = 0

    private var lastTickAt = 0L
    private var lastDiagLogAt = 0L
    private var prevSample: FrameSample? = null
    private var refSample: FrameSample? = null
    private var lastCaptureAt = 0L
    private val captureTimes = ArrayDeque<Long>()
    private var stableSince = 0L
    private var hasAnalyzedOnce = false
    private var sawChangeSinceCapture = false
    private var sawSensorPanSinceCapture = false

    private data class PendingSnap(
        val trigger: String,
        val scene: String,
        val cueText: String,
        val mandatory: Boolean,
        val uprightDeg: Int = 0,
        val cropSensorRoi: RectF? = null,
        val startedAt: Long = 0L,
    )
    private class BurstState(
        val req: PendingSnap,
        val targetCount: Int,
        var received: Int = 0,
        var bestBytes: ByteArray? = null,
        var bestScore: Float = -1f,
        var finished: Boolean = false,
    )
    @Volatile private var pendingSnap: PendingSnap? = null
    @Volatile private var inflightBurst: BurstState? = null
    private val uploading = AtomicBoolean(false)

    private val ui = Handler(Looper.getMainLooper())
    private var shownNoteVer = -1
    private var shownPullVer = PhoneService.ambientPullVersion
    private var lastHeartbeatAt = 0L
    private val pollTask = object : Runnable {
        override fun run() {
            if (PhoneService.privacy) {
                Toast.makeText(this@GlassesPreviewActivity, "隐私模式已开启，眼镜预演已自动停止", Toast.LENGTH_SHORT).show()
                finish()
                return
            }
            val now = System.currentTimeMillis()
            if (PhoneService.brainSceneVersion != shownBrainSceneVer) {
                shownBrainSceneVer = PhoneService.brainSceneVersion
                syncAutoSceneUi(announce = true)
            }
            if (now - lastHeartbeatAt >= 55_000L) {
                lastHeartbeatAt = now
                PhoneService.sendAmbientCameraState(true, wireSceneKey())
            }
            if (PhoneService.ambientPullVersion != shownPullVer) {
                shownPullVer = PhoneService.ambientPullVersion
                val cue = PhoneService.ambientPullCue
                val sc = PhoneService.ambientPullScene.ifEmpty { wireSceneKey() }
                val trig = PhoneService.ambientPullTrigger.ifEmpty { "speech_cue" }
                val isCmd = trig == "command"
                if (!isExamBlocked() && (isCmd || !proximityCovered)) {
                    if (isCmd && repeatingPaused) camHandler?.post { resumeRepeating() }
                    pendingSnap = PendingSnap(trig, sc, cue, isCmd)
                    updateStatusText(if (isCmd) "⚡ 远端高清必看抓拍中…" else "👂 旁听命中，高清静默抽帧：${cue.take(18)}")
                }
            }
            if (PhoneService.ambientNoteVersion != shownNoteVer) {
                shownNoteVer = PhoneService.ambientNoteVersion
                renderLatestNote()
            }
            ui.postDelayed(this, 600L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        gyroSensor = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
        linearAccSensor = if (gyroSensor == null) sensorManager.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION) else null
        accelSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        proximitySensor = sensorManager.getDefaultSensor(Sensor.TYPE_PROXIMITY)
        hasImuSensor = gyroSensor != null || linearAccSensor != null

        buildUi()
        renderLatestNote()
    }

    private fun buildUi() {
        val dp = resources.displayMetrics.density
        val pad = (12 * dp).toInt()
        val root = FrameLayout(this).apply { setBackgroundColor(0xFF07090C.toInt()) }

        previewStage = FrameLayout(this).apply {
            clipChildren = true
            clipToPadding = true
        }
        textureView = TextureView(this)
        previewStage.addView(textureView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        roiOverlay = RoiOverlayView(this)
        previewStage.addView(roiOverlay, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        root.addView(previewStage, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (pad * 1.8f).toInt(), pad, (pad * 0.6f).toInt())
            setBackgroundColor(0xB3080B10.toInt())
        }
        statusLine = TextView(this).apply {
            text = "👓 眼镜视角预演初始化中…"
            textSize = 13.5f
            setTextColor(0xFFE5F6F8.toInt())
        }
        sensorLine = TextView(this).apply {
            text = "传感器：待命 · 点/拖画面锁PPT · 音量下键盲拍"
            textSize = 11.5f
            setTextColor(0xFF9AC2C8.toInt())
            setPadding(0, (3 * dp).toInt(), 0, (6 * dp).toInt())
        }
        val btnRow1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        sceneBtn = Button(this).apply {
            text = scenes[sceneIdx].label
            textSize = 11.5f
            setOnClickListener { cycleScene() }
        }
        darkBtn = Button(this).apply {
            text = "🌑 黑屏"
            textSize = 11.5f
            setOnClickListener { setDarkCurtain(true) }
        }
        val flipBtn = Button(this).apply {
            text = "🔄 镜头"
            textSize = 11.5f
            setOnClickListener { toggleCameraFacing() }
        }
        val exitBtn = Button(this).apply {
            text = "退出"
            textSize = 11.5f
            setOnClickListener { finish() }
        }
        btnRow1.addView(sceneBtn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1.25f))
        btnRow1.addView(darkBtn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 0.95f))
        btnRow1.addView(flipBtn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 0.95f))
        btnRow1.addView(exitBtn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 0.7f))

        val btnRow2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        zoomBtn = Button(this).apply {
            text = "🔍 1×"
            textSize = 11f
            setOnClickListener { cycleZoom() }
        }
        evBtn = Button(this).apply {
            text = "☀️ 曝光 0"
            textSize = 11f
            setOnClickListener { cycleExposure() }
        }
        stabBtn = Button(this).apply {
            text = "⚖️ 防抖开"
            textSize = 11f
            setOnClickListener { toggleStabilizer() }
        }
        roiBtn = Button(this).apply {
            text = "🤖 自动寻PPT"
            textSize = 11f
            setOnClickListener { toggleRoiMode() }
        }
        btnRow2.addView(zoomBtn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 0.78f))
        btnRow2.addView(evBtn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 0.96f))
        btnRow2.addView(stabBtn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 0.96f))
        btnRow2.addView(roiBtn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1.15f))

        topBar.addView(statusLine)
        topBar.addView(sensorLine)
        topBar.addView(btnRow1, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        topBar.addView(btnRow2, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        root.addView(topBar, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.TOP))

        val bottomBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (pad * 0.85f).toInt(), pad, (pad * 1.25f).toInt())
            setBackgroundColor(0xD80A1116.toInt())
        }
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        resultTitle = TextView(this).apply {
            text = "👓 高清双流待命 · 点/拖预览可锁 PPT 对焦测光"
            textSize = 12.5f
            setTextColor(0xFF8BE2EC.toInt())
        }
        prevNoteBtn = Button(this).apply {
            text = "◀"
            textSize = 11f
            minWidth = 0
            minimumWidth = 0
            setPadding((10 * dp).toInt(), (2 * dp).toInt(), (10 * dp).toInt(), (2 * dp).toInt())
            visibility = View.GONE
            setOnClickListener { stepHistory(-1) }
        }
        nextNoteBtn = Button(this).apply {
            text = "▶"
            textSize = 11f
            minWidth = 0
            minimumWidth = 0
            setPadding((10 * dp).toInt(), (2 * dp).toInt(), (10 * dp).toInt(), (2 * dp).toInt())
            visibility = View.GONE
            setOnClickListener { stepHistory(1) }
        }
        titleRow.addView(resultTitle, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        titleRow.addView(prevNoteBtn, LinearLayout.LayoutParams(WRAP_CONTENT, (32 * dp).toInt()))
        titleRow.addView(nextNoteBtn, LinearLayout.LayoutParams(WRAP_CONTENT, (32 * dp).toInt()))

        resultBody = TextView(this).apply {
            text = "提示：按音量下键拍照，点击或拖动画面可框选区域，下方可查看最近记录。"
            textSize = 13f
            setTextColor(0xFFEBE8F5.toInt())
            setPadding(0, (4 * dp).toInt(), 0, (4 * dp).toInt())
        }
        val bodyScroll = ScrollView(this).apply {
            addView(resultBody, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        val snapNowBtn = Button(this).apply {
            text = "⚡ 高清防抖看一眼（或随时按音量下键）"
            textSize = 14f
            setOnClickListener { triggerMandatorySnap() }
        }
        bottomBox.addView(titleRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        bottomBox.addView(bodyScroll, LinearLayout.LayoutParams(MATCH_PARENT, (96 * dp).toInt()).apply {
            topMargin = (4 * dp).toInt()
            bottomMargin = (8 * dp).toInt()
        })
        bottomBox.addView(snapNowBtn, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        root.addView(bottomBox, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))

        curtainView = FrameLayout(this).apply {
            setBackgroundColor(0xFF000000.toInt())
            visibility = View.GONE
            setOnClickListener { setDarkCurtain(false) }
        }
        val curtainCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (pad * 2).toInt(), pad, (pad * 2).toInt())
        }
        curtainStatus = TextView(this).apply {
            text = "🌑 黑屏省电运行中 · 音量下键高清盲拍 · 轻触点亮"
            textSize = 12f
            setTextColor(0xFF3E4E52.toInt())
        }
        curtainResult = TextView(this).apply {
            text = ""
            textSize = 15f
            setTextColor(0xFF7D9BA1.toInt())
            setPadding(0, (14 * dp).toInt(), 0, 0)
        }
        curtainCol.addView(curtainStatus)
        curtainCol.addView(curtainResult)
        curtainView.addView(curtainCol, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))
        root.addView(curtainView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        setContentView(root)
    }

    private inner class RoiOverlayView(ctx: Context) : View(ctx) {
        private val dp = resources.displayMetrics.density
        private val autoBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(190, 68, 242, 184)
            style = Paint.Style.STROKE
            strokeWidth = 1.6f * dp
        }
        private val autoCornerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(250, 74, 255, 198)
            style = Paint.Style.STROKE
            strokeWidth = 3.4f * dp
            strokeCap = Paint.Cap.ROUND
        }
        private val holdBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(215, 242, 214, 102)
            style = Paint.Style.STROKE
            strokeWidth = 2.0f * dp
            pathEffect = DashPathEffect(floatArrayOf(10f * dp, 7f * dp), 0f)
        }
        private val manualBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(235, 92, 214, 255)
            style = Paint.Style.STROKE
            strokeWidth = 2.4f * dp
        }
        private val dragPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(215, 140, 230, 255)
            style = Paint.Style.STROKE
            strokeWidth = 2.0f * dp
            pathEffect = DashPathEffect(floatArrayOf(12f * dp, 8f * dp), 0f)
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(24, 68, 242, 184)
            style = Paint.Style.FILL
        }
        private val textBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(185, 8, 22, 24)
            style = Paint.Style.FILL
        }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(245, 170, 255, 228)
            textSize = 11f * dp
        }

        private var downX = 0f
        private var downY = 0f
        private var dragging = false
        private var dragRectPx: RectF? = null
        private var drawnRoi: RectF? = null

        private fun drawCorners(canvas: Canvas, r: RectF, paint: Paint) {
            val len = min(22f * dp, min(r.width(), r.height()) * 0.28f).coerceAtLeast(8f * dp)
            canvas.drawLine(r.left, r.top, r.left + len, r.top, paint)
            canvas.drawLine(r.left, r.top, r.left, r.top + len, paint)
            canvas.drawLine(r.right, r.top, r.right - len, r.top, paint)
            canvas.drawLine(r.right, r.top, r.right, r.top + len, paint)
            canvas.drawLine(r.left, r.bottom, r.left + len, r.bottom, paint)
            canvas.drawLine(r.left, r.bottom, r.left, r.bottom - len, paint)
            canvas.drawLine(r.right, r.bottom, r.right - len, r.bottom, paint)
            canvas.drawLine(r.right, r.bottom, r.right, r.bottom - len, paint)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat().coerceAtLeast(1f)
            val h = height.toFloat().coerceAtLeast(1f)
            val drag = dragRectPx
            if (drag != null) {
                canvas.drawRect(drag, dragPaint)
                return
            }
            val target = viewRoi
            val isAutoGear = scenes[sceneIdx].key == "auto"
            val autoBoxActive = roiMode == RoiMode.AUTO || (isAutoGear && roiMode == RoiMode.OFF && effectiveSceneKey() == "classroom")
            if (target == null) {
                drawnRoi = null
                if (roiMode == RoiMode.AUTO && !isAutoGear) {
                    val hint = "🤖 自动寻找 PPT / 屏幕中…（轻点画面可引导目标）"
                    val tw = textPaint.measureText(hint)
                    val lh = 18f * dp
                    val x = ((w - tw - 14f * dp) / 2f).coerceAtLeast(8f * dp)
                    val y = h * 0.48f
                    canvas.drawRoundRect(RectF(x, y, x + tw + 14f * dp, y + lh), 6f * dp, 6f * dp, textBgPaint)
                    canvas.drawText(hint, x + 7f * dp, y + 13f * dp, textPaint)
                }
                return
            }
            val cur = drawnRoi
            val roi = if (cur == null || roiMode == RoiMode.MANUAL) {
                RectF(target).also { drawnRoi = it }
            } else {
                val maxDelta = maxOf(
                    abs(cur.left - target.left),
                    abs(cur.top - target.top),
                    abs(cur.right - target.right),
                    abs(cur.bottom - target.bottom),
                )
                if (maxDelta > 0.0018f) {
                    val ease = if (maxDelta > 0.12f) 0.34f else 0.24f
                    cur.left += (target.left - cur.left) * ease
                    cur.top += (target.top - cur.top) * ease
                    cur.right += (target.right - cur.right) * ease
                    cur.bottom += (target.bottom - cur.bottom) * ease
                    postInvalidateOnAnimation()
                } else {
                    cur.set(target)
                }
                cur
            }
            val rect = RectF(roi.left * w, roi.top * h, roi.right * w, roi.bottom * h)
            canvas.drawRect(rect, fillPaint)
            when {
                autoBoxActive -> {
                    if (autoHolding) {
                        canvas.drawRect(rect, holdBorderPaint)
                    } else {
                        canvas.drawRect(rect, autoBorderPaint)
                        drawCorners(canvas, rect, autoCornerPaint)
                    }
                }
                roiMode == RoiMode.MANUAL -> {
                    canvas.drawRect(rect, manualBorderPaint)
                    drawCorners(canvas, rect, manualBorderPaint)
                }
                else -> return
            }
            val label = when {
                autoBoxActive -> when {
                    autoHolding -> "🤖 遮挡保持上一框"
                    isAutoGear -> "✨ 自动识别${autoKindLabel.ifEmpty { "PPT" }} · 防抖锁框"
                    else -> "🤖 自动锁${autoKindLabel.ifEmpty { "PPT" }} · 防抖跟踪"
                }
                roiMode == RoiMode.MANUAL -> if (effectiveSceneKey() == "classroom") "📌 手动PPT框（点按钮可切回自动）" else "📌 手动对焦测光框"
                else -> ""
            }
            val tw = textPaint.measureText(label)
            val lh = 16f * dp
            val labelTop = (rect.top - lh - 4f * dp).coerceAtLeast(4f * dp)
            val labelLeft = rect.left.coerceAtMost((w - tw - 12f * dp).coerceAtLeast(4f * dp))
            canvas.drawRoundRect(
                RectF(labelLeft, labelTop, labelLeft + tw + 10f * dp, labelTop + lh),
                4f * dp,
                4f * dp,
                textBgPaint,
            )
            canvas.drawText(label, labelLeft + 5f * dp, labelTop + 12f * dp, textPaint)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (darkCurtain) return false
            val w = width.toFloat().coerceAtLeast(1f)
            val h = height.toFloat().coerceAtLeast(1f)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.x
                    downY = event.y
                    dragging = false
                    dragRectPx = null
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (hypot((event.x - downX).toDouble(), (event.y - downY).toDouble()) > 24f * dp) {
                        dragging = true
                        dragRectPx = RectF(
                            min(downX, event.x).coerceIn(0f, w),
                            min(downY, event.y).coerceIn(0f, h),
                            max(downX, event.x).coerceIn(0f, w),
                            max(downY, event.y).coerceIn(0f, h),
                        )
                        invalidate()
                    }
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    val drag = dragRectPx
                    dragRectPx = null
                    if (dragging && drag != null && drag.width() >= 36f * dp && drag.height() >= 36f * dp) {
                        setManualViewRoi(RectF(drag.left / w, drag.top / h, drag.right / w, drag.bottom / h))
                    } else {
                        val vx = (event.x / w).coerceIn(0.05f, 0.95f)
                        val vy = (event.y / h).coerceIn(0.08f, 0.92f)
                        if (roiMode == RoiMode.AUTO || scenes[sceneIdx].key == "classroom" || scenes[sceneIdx].key == "auto") {
                            val (sx, sy) = viewPointToSensor(vx, vy)
                            autoHintSensor = PointF(sx, sy)
                            if (scenes[sceneIdx].key == "classroom" && roiMode != RoiMode.AUTO) {
                                setRoiMode(RoiMode.AUTO, keepHint = true)
                            } else {
                                if (roiMode == RoiMode.MANUAL) setRoiMode(RoiMode.OFF, keepHint = true)
                                camHandler?.post { autoTracker.reset() }
                                updateStatusText("🤖 已指定自动寻框引导点，对准屏幕即贴合（拖动可手动框选）")
                            }
                        } else {
                            val isLandscape = deviceRotationDeg == 90 || deviceRotationDeg == 270
                            val rw = if (isLandscape) 0.36f else 0.62f
                            val rh = if (isLandscape) 0.48f else 0.28f
                            val l = (vx - rw / 2f).coerceIn(0.03f, 1f - rw - 0.03f)
                            val t = (vy - rh / 2f).coerceIn(0.08f, 1f - rh - 0.08f)
                            setManualViewRoi(RectF(l, t, l + rw, t + rh))
                        }
                    }
                    dragging = false
                    return true
                }
                MotionEvent.ACTION_CANCEL -> {
                    dragging = false
                    dragRectPx = null
                    invalidate()
                    return true
                }
            }
            return super.onTouchEvent(event)
        }
    }

    private fun isExamBlocked(): Boolean = PhoneService.brainScene == "考试"

    private fun resetVideoDetect() {
        screenMotionRing.fill(false)
        screenMotionPos = 0
        screenMotionCount = 0
        screenMotionStreak = 0
        screenStaticStreak = 0
        autoScreenIsVideo = false
    }

    private fun wireSceneKey(): String = when (effectiveSceneKey()) {
        "classroom" -> "classroom"
        "outing" -> "outing"
        "social" -> "social"
        else -> "auto"
    }

    private fun effectiveSceneKey(): String {
        if (isExamBlocked()) return "exam"
        val manual = scenes[sceneIdx].key
        if (manual != "auto") return manual
        val brain = PhoneService.brainScene
        if (brain == "上课" || brain == "开会") return "classroom"
        if (autoSubMode == "classroom") {
            if (autoScreenIsVideo) return "video"
            if (PhoneService.brainPcSuppress.isNotEmpty()) return "pc_busy"
            return "classroom"
        }
        return "outing"
    }

    private fun effectiveTuning(): SceneTuning = when (effectiveSceneKey()) {
        "classroom" -> scenes[1]
        "outing" -> scenes[2]
        "social" -> scenes[3]
        else -> scenes[0]
    }

    private fun effectiveDisplayLabel(): String {
        if (isExamBlocked()) return "📝 考试停拍"
        val manual = scenes[sceneIdx]
        if (manual.key != "auto") return manual.label
        return when (effectiveSceneKey()) {
            "classroom" -> when (PhoneService.brainScene) {
                "上课" -> "✨ 自动→上课"
                "开会" -> "✨ 自动→开会"
                else -> "✨ 自动→PPT"
            }
            "video" -> "🎬 自动→视频/直播"
            "pc_busy" -> when (PhoneService.brainPcSuppress) {
                "video" -> "🎬 电脑看视频"
                "game" -> "🎮 电脑游戏中"
                else -> "💻 电脑打字中"
            }
            else -> "✨ 自动→识物"
        }
    }

    private fun syncAutoSceneUi(announce: Boolean = false) {
        val eff = effectiveSceneKey()
        sceneBtn.text = effectiveDisplayLabel()
        val prev = lastEffectiveKey
        if (eff == prev) return
        lastEffectiveKey = eff

        if (!userTouchedEv) {
            val targetEv = if (eff == "classroom") -1 else 0
            if (evLevel != targetEv) {
                evIdx = evStepsEv.indexOf(targetEv).coerceAtLeast(0)
                evLevel = evStepsEv[evIdx]
                updateEvButton()
                camHandler?.post { applyCameraControls() }
            }
        }

        if (eff == "exam") {
            viewRoi = null
            sensorRoi = null
            lastMeteredSensorRoi = null
            camHandler?.post { applyCameraControls() }
            roiOverlay.invalidate()
            updateStatusText("📝 检测到当前处于「考试」场合，镜头已自动硬停拍")
            return
        }

        if (scenes[sceneIdx].key == "auto") {
            when (eff) {
                "classroom" -> {
                    refSample = null
                    hasAnalyzedOnce = false
                    lastCaptureAt = 0L
                    if (announce || prev.isNotEmpty()) {
                        val why = when (PhoneService.brainScene) {
                            "上课" -> "大脑同步正在上课"
                            "开会" -> "大脑同步正在开会"
                            else -> "识别到静态屏幕/PPT"
                        }
                        DebugLog.i("眼镜预演：自动挡切入课堂/PPT（$why）")
                        updateStatusText("✨ 自动挡→PPT（$why：已自动套框 + -1 EV + 翻页裁切）")
                    }
                }
                "video" -> {
                    if (roiMode == RoiMode.OFF) {
                        viewRoi = null
                        sensorRoi = null
                        lastMeteredSensorRoi = null
                        camHandler?.post { applyCameraControls() }
                    }
                    if (announce || prev == "classroom") {
                        DebugLog.i("眼镜预演：自动挡识别到持续视频/直播画面，暂停自动连拍")
                        updateStatusText("🎬 检测到视频/直播画面，已暂停连拍（需要看时按音量下键）")
                    }
                }
                "pc_busy" -> {
                    if (roiMode == RoiMode.OFF) {
                        viewRoi = null
                        sensorRoi = null
                        lastMeteredSensorRoi = null
                        camHandler?.post { applyCameraControls() }
                    }
                    if (announce || prev == "classroom") {
                        val reason = when (PhoneService.brainPcSuppress) {
                            "video" -> "电脑正在看视频/直播"
                            "game" -> "电脑正在游戏"
                            else -> "电脑正在打字/办公"
                        }
                        DebugLog.i("眼镜预演：自动挡触发电脑在用防误拍（$reason）")
                        updateStatusText("💻 $reason，自动跳过拍自己电脑屏（放 PPT 或转看实物正常识别）")
                    }
                }
                "outing" -> {
                    if (roiMode == RoiMode.OFF) {
                        viewRoi = null
                        sensorRoi = null
                        lastMeteredSensorRoi = null
                        camHandler?.post { applyCameraControls() }
                    }
                    refSample = null
                    hasAnalyzedOnce = false
                    lastCaptureAt = 0L
                    if (announce || prev == "classroom" || prev == "video" || prev == "pc_busy") {
                        DebugLog.i("眼镜预演：自动挡切回外出识物（未检测到屏幕）")
                        updateStatusText("✨ 自动挡→识物（凝视 1.6s 识别新实物，防发呆误拍）")
                    }
                }
            }
            roiOverlay.invalidate()
            PhoneService.sendAmbientCameraState(true, wireSceneKey())
        }
    }

    private fun cycleScene() {
        sceneIdx = (sceneIdx + 1) % scenes.size
        val s = scenes[sceneIdx]
        resetVideoDetect()
        if (s.key == "auto") {
            autoScreenSeenSince = 0L
            autoScreenLostSince = 0L
            autoSubMode = "outing"
            lastEffectiveKey = ""
            if (roiMode == RoiMode.AUTO) setRoiMode(RoiMode.OFF)
            syncAutoSceneUi(announce = false)
            resetTriggerState()
            if (!isExamBlocked()) PhoneService.sendAmbientCameraState(true, wireSceneKey())
            updateStatusText("已切到 ✨ 自动挡（静态 PPT 自动套框翻页，视频/直播与电脑打字自动防误拍，移开回识物）")
            return
        }
        lastEffectiveKey = effectiveSceneKey()
        sceneBtn.text = effectiveDisplayLabel()
        if (!userTouchedEv) {
            val targetEv = if (s.key == "classroom") -1 else 0
            evIdx = evStepsEv.indexOf(targetEv).coerceAtLeast(0)
            evLevel = evStepsEv[evIdx]
            updateEvButton()
            camHandler?.post { applyCameraControls() }
        }
        if (s.key == "classroom" && roiMode == RoiMode.OFF) {
            setRoiMode(RoiMode.AUTO)
        } else if (s.key != "classroom" && roiMode == RoiMode.AUTO) {
            setRoiMode(RoiMode.OFF)
        }
        resetTriggerState()
        roiOverlay.invalidate()
        PhoneService.sendAmbientCameraState(true, s.key)
        val hint = when {
            !s.autoCapture -> "已切到 ${s.label}（按需模式：音量下键/语音触发）"
            s.key == "classroom" -> "已切到 ${s.label}（-1 EV + 🤖 自动寻PPT跟踪已开启，对准屏幕即自动套框）"
            else -> "已切到 ${s.label}（凝视 ${(s.settleMs / 1000f)}s 自动触发）"
        }
        updateStatusText(hint)
    }

    private fun cycleZoom() {
        zoomIdx = (zoomIdx + 1) % zoomSteps.size
        val want = zoomSteps[zoomIdx]
        zoomRatio = want.coerceIn(minZoomRatio, maxZoomRatio.coerceAtLeast(1f))
        if (want > maxZoomRatio + 0.05f && zoomIdx != 0) {
            zoomIdx = 0
            zoomRatio = 1.0f
        }
        zoomBtn.text = if (zoomRatio <= 1.05f) "🔍 1×" else "🔍 ${"%.1f".format(zoomRatio).removeSuffix(".0")}×"
        resetTriggerState()
        camHandler?.post {
            autoTracker.reset()
            applyCameraControls()
        }
        updateStatusText("已切换变焦 ${zoomBtn.text.toString().removePrefix("🔍 ")}")
    }

    private fun cycleExposure() {
        userTouchedEv = true
        evIdx = (evIdx + 1) % evStepsEv.size
        evLevel = evStepsEv[evIdx]
        updateEvButton()
        camHandler?.post { applyCameraControls() }
        updateStatusText("曝光补偿已设为 ${if (evLevel == 0) "0 EV（自动）" else "$evLevel EV（防过曝）"}")
    }

    private fun updateEvButton() {
        evBtn.text = if (evLevel == 0) "☀️ 曝光 0" else "☀️ $evLevel EV"
    }

    private fun toggleRoiMode() {
        when (roiMode) {
            RoiMode.OFF -> {
                setRoiMode(RoiMode.AUTO)
                updateStatusText("🤖 已开启自动寻 PPT / 屏幕（对准即自动套框，拖动可改手动）")
            }
            RoiMode.AUTO -> {
                setRoiMode(RoiMode.OFF)
                updateStatusText("已关闭锁框，恢复全画面对焦测光")
            }
            RoiMode.MANUAL -> {
                setRoiMode(RoiMode.AUTO)
                updateStatusText("🤖 已切回自动寻 PPT / 屏幕跟踪")
            }
        }
    }

    private fun setRoiMode(mode: RoiMode, keepHint: Boolean = false) {
        roiMode = mode
        if (!keepHint) autoHintSensor = null
        autoKindLabel = ""
        autoHolding = false
        if (mode != RoiMode.MANUAL) {
            viewRoi = null
            sensorRoi = null
            lastMeteredSensorRoi = null
            camHandler?.post {
                autoTracker.reset()
                applyCameraControls()
            }
        }
        roiBtn.text = when (mode) {
            RoiMode.OFF -> "🤖 自动寻PPT"
            RoiMode.AUTO -> "✕ 关自动框"
            RoiMode.MANUAL -> "🤖 切回自动"
        }
        roiOverlay.invalidate()
        resetTriggerState()
    }

    private fun setManualViewRoi(rect: RectF) {
        val l = rect.left.coerceIn(0.02f, 0.90f)
        val t = rect.top.coerceIn(0.02f, 0.90f)
        val r = rect.right.coerceIn(l + 0.08f, 0.98f)
        val b = rect.bottom.coerceIn(t + 0.08f, 0.98f)
        val clamped = RectF(l, t, r, b)
        roiMode = RoiMode.MANUAL
        autoHintSensor = null
        autoHolding = false
        viewRoi = clamped
        sensorRoi = viewRectToSensorRect(clamped)
        roiBtn.text = "🤖 切回自动"
        roiOverlay.invalidate()
        resetTriggerState()
        camHandler?.post { applyCameraControls() }
        val s = scenes[sceneIdx]
        updateStatusText(
            if (s.key == "classroom") "📌 已手动定框（点右上「🤖 切回自动」可恢复自动跟踪）"
            else "📌 已手动锁对焦/测光框"
        )
    }

    private fun toggleCameraFacing() {
        useFrontCamera = !useFrontCamera
        zoomIdx = 0
        zoomRatio = 1.0f
        zoomBtn.text = "🔍 1×"
        setRoiMode(RoiMode.OFF)
        closeCameraSync()
        resetTriggerState()
        if (textureView.isAvailable) openCamera()
    }

    private fun toggleStabilizer() {
        stabilizerOn = !stabilizerOn
        stabBtn.text = if (stabilizerOn) "⚖️ 防抖开" else "⚖️ 防抖关"
        resetGimbalTransform()
        camHandler?.post { applyCameraControls() }
        val hw = when {
            hasOis -> "OIS 光学防抖"
            hasPreviewEis || hasVideoEis -> "EIS 硬件电子防抖"
            else -> "陀螺仪云台"
        }
        updateStatusText(
            if (stabilizerOn) "⚖️ 四重稳定器已开启（$hw + 60Hz 陀螺仪电子云台 + 波谷快门 + 2帧择优）"
            else "⚖️ 稳定器已关闭（原生镜头直出，可对比防抖效果）"
        )
    }

    private fun resetGimbalTransform() {
        gimbalYaw = 0f
        gimbalPitch = 0f
        gimbalRoll = 0f
        if (!::previewStage.isInitialized) return
        val scale = if (stabilizerOn && !darkCurtain && gyroSensor != null) 1.12f else 1.0f
        previewStage.scaleX = scale
        previewStage.scaleY = scale
        previewStage.translationX = 0f
        previewStage.translationY = 0f
        previewStage.rotation = 0f
    }

    private fun applyGimbalTransform() {
        if (!::previewStage.isInitialized) return
        val w = previewStage.width.toFloat()
        val h = previewStage.height.toFloat()
        if (w < 10f || h < 10f) return
        val signX = if (useFrontCamera) 1f else -1f
        val pxPerRadX = w / 1.05f
        val pxPerRadY = h / 1.35f
        previewStage.scaleX = 1.12f
        previewStage.scaleY = 1.12f
        previewStage.translationX = (signX * gimbalYaw * pxPerRadX * 0.72f).coerceIn(-w * 0.048f, w * 0.048f)
        previewStage.translationY = (-gimbalPitch * pxPerRadY * 0.72f).coerceIn(-h * 0.048f, h * 0.048f)
        previewStage.rotation = (signX * Math.toDegrees(gimbalRoll.toDouble()).toFloat() * 0.65f).coerceIn(-3.5f, 3.5f)
    }

    private fun setDarkCurtain(on: Boolean) {
        darkCurtain = on
        curtainView.visibility = if (on) View.VISIBLE else View.GONE
        val lp = window.attributes
        lp.screenBrightness = if (on) 0.02f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        window.attributes = lp
        resetGimbalTransform()
        camHandler?.post { applyCameraControls() }
    }

    private fun triggerMandatorySnap() {
        if (PhoneService.privacy) {
            Toast.makeText(this, "隐私模式开着，摄像头已拦截", Toast.LENGTH_SHORT).show()
            return
        }
        if (isExamBlocked()) {
            Toast.makeText(this, "当前处于考试场合，摄像头已自动硬停拍", Toast.LENGTH_SHORT).show()
            return
        }
        if (repeatingPaused) camHandler?.post { resumeRepeating() }
        pendingTriggerTask?.let { ui.removeCallbacks(it) }
        val eff = effectiveSceneKey()
        val sceneKey = if (eff == "classroom") "classroom" else scenes[sceneIdx].key
        val fireNow: () -> Unit = {
            pendingTriggerTask = null
            if (!PhoneService.privacy && !isExamBlocked()) {
                pendingSnap = PendingSnap("command", sceneKey, "", true)
                updateStatusText(if (stabilizerOn) "⚡ 稳态波谷命中，2帧防抖优选抓拍中…" else "⚡ 高清强制必看抓拍中…")
            }
        }
        if (!stabilizerOn || !hasImuSensor) {
            val task = Runnable { fireNow() }
            pendingTriggerTask = task
            updateStatusText("⚡ 稳住镜头（防抖 0.1s）…")
            ui.postDelayed(task, 120L)
            return
        }
        val deadline = System.currentTimeMillis() + 450L
        val poll = object : Runnable {
            override fun run() {
                val now = System.currentTimeMillis()
                if (instGyroRadS <= 0.14f || now >= deadline) {
                    fireNow()
                } else {
                    ui.postDelayed(this, 25L)
                }
            }
        }
        pendingTriggerTask = poll
        updateStatusText("⚖️ 正在寻找手抖/步态最稳瞬间…")
        ui.postDelayed(poll, 90L)
    }

    private fun hapticTick() {
        try {
            val v = if (Build.VERSION.SDK_INT >= 31) {
                getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Vibrator::class.java)
            }
            v?.vibrate(VibrationEffect.createOneShot(30, 80))
        } catch (_: Exception) { }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            triggerMandatorySnap()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onResume() {
        super.onResume()
        if (PhoneService.privacy) {
            Toast.makeText(this, "隐私模式开着，无法开启眼镜预演", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "未授予相机权限", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        startCameraThread()
        registerSensors()
        shownBrainSceneVer = PhoneService.brainSceneVersion
        lastEffectiveKey = ""
        syncAutoSceneUi(announce = false)
        lastHeartbeatAt = System.currentTimeMillis()
        PhoneService.sendAmbientCameraState(true, wireSceneKey())
        ui.post(pollTask)
        if (textureView.isAvailable) {
            openCamera()
        } else {
            textureView.surfaceTextureListener = surfaceListener
        }
    }

    override fun onPause() {
        super.onPause()
        pendingTriggerTask?.let { ui.removeCallbacks(it) }
        pendingTriggerTask = null
        ui.removeCallbacksAndMessages(null)
        pendingSnap = null
        inflightBurst?.finished = true
        inflightBurst = null
        uploading.set(false)
        setDarkCurtain(false)
        PhoneService.sendAmbientCameraState(false, scenes[sceneIdx].key)
        unregisterSensors()
        closeCameraSync()
        stopCameraThread()
    }

    override fun onDestroy() {
        ui.removeCallbacksAndMessages(null)
        closeCameraSync()
        stopCameraThread()
        super.onDestroy()
    }

    private fun registerSensors() {
        lastGyroNs = 0L
        gyroSensor?.let { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        linearAccSensor?.let { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) }
        accelSensor?.let { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) }
        proximitySensor?.let { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) }
        resetGimbalTransform()
    }

    private fun unregisterSensors() {
        try { sensorManager.unregisterListener(this) } catch (_: Exception) { }
    }

    override fun onSensorChanged(event: SensorEvent) {
        when (event.sensor.type) {
            Sensor.TYPE_GYROSCOPE -> {
                val gx = event.values[0]
                val gy = event.values[1]
                val gz = event.values[2]
                val mag = sqrt(gx * gx + gy * gy + gz * gz)
                instGyroRadS = mag
                val dt = if (lastGyroNs > 0L) ((event.timestamp - lastGyroNs) * 1e-9f).coerceIn(0f, 0.08f) else 0.02f
                lastGyroNs = event.timestamp
                val alpha = (dt / 0.25f).coerceIn(0.05f, 0.40f)
                motionScore = motionScore * (1f - alpha) + mag * alpha
                if (mag >= 0.45f) autoLastPanAt = System.currentTimeMillis()
                if (stabilizerOn && !darkCurtain && dt > 0f) {
                    val decay = exp((-dt / 0.28f).toDouble()).toFloat()
                    gimbalPitch = ((gimbalPitch + gx * dt) * decay).coerceIn(-0.08f, 0.08f)
                    gimbalYaw = ((gimbalYaw + gy * dt) * decay).coerceIn(-0.08f, 0.08f)
                    gimbalRoll = ((gimbalRoll + gz * dt) * decay).coerceIn(-0.065f, 0.065f)
                    applyGimbalTransform()
                }
            }
            Sensor.TYPE_LINEAR_ACCELERATION -> {
                val mag = sqrt(event.values[0] * event.values[0] + event.values[1] * event.values[1] + event.values[2] * event.values[2]) / 3.0f
                motionScore = motionScore * 0.65f + mag * 0.35f
                if (mag >= 0.45f) autoLastPanAt = System.currentTimeMillis()
            }
            Sensor.TYPE_ACCELEROMETER -> {
                val ax = event.values[0]
                val ay = event.values[1]
                if (abs(ax) > 4.5f || abs(ay) > 4.5f) {
                    if (abs(ay) >= abs(ax) + 1.8f) {
                        deviceRotationDeg = if (ay >= 0f) 0 else 180
                    } else if (abs(ax) >= abs(ay) + 1.8f) {
                        deviceRotationDeg = if (ax >= 0f) 90 else 270
                    }
                }
            }
            Sensor.TYPE_PROXIMITY -> {
                val maxRange = event.sensor.maximumRange.coerceAtLeast(1f)
                val covered = event.values[0] < minOf(maxRange, 3f)
                if (covered != proximityCovered) {
                    proximityCovered = covered
                    camHandler?.post {
                        if (covered) pauseRepeatingForPower() else resumeRepeating()
                    }
                    ui.post {
                        val msg = if (covered) "🌙 距离传感器：遮挡/口袋中，镜头已暂停省电" else "👀 已恢复眼镜视角监测"
                        updateStatusText(msg)
                    }
                }
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    private fun uprightRotationDeg(): Int {
        return if (useFrontCamera) {
            (sensorOrientation + deviceRotationDeg) % 360
        } else {
            (sensorOrientation - deviceRotationDeg + 360) % 360
        }
    }

    private fun viewPointToSensor(vx: Float, vy: Float): Pair<Float, Float> {
        val ux = if (useFrontCamera) 1f - vx else vx
        return when (sensorOrientation) {
            90 -> Pair(vy, 1f - ux)
            270 -> Pair(1f - vy, ux)
            180 -> Pair(1f - ux, 1f - vy)
            else -> Pair(ux, vy)
        }
    }

    private fun viewRectToSensorRect(r: RectF): RectF {
        val (x1, y1) = viewPointToSensor(r.left, r.top)
        val (x2, y2) = viewPointToSensor(r.right, r.bottom)
        return RectF(
            min(x1, x2).coerceIn(0f, 1f),
            min(y1, y2).coerceIn(0f, 1f),
            max(x1, x2).coerceIn(0f, 1f),
            max(y1, y2).coerceIn(0f, 1f),
        )
    }

    private fun sensorPointToView(sx: Float, sy: Float): Pair<Float, Float> {
        val (ux, uy) = when (sensorOrientation) {
            90 -> Pair(1f - sy, sx)
            270 -> Pair(sy, 1f - sx)
            180 -> Pair(1f - sx, 1f - sy)
            else -> Pair(sx, sy)
        }
        return Pair(if (useFrontCamera) 1f - ux else ux, uy)
    }

    private fun sensorRectToViewRect(r: RectF): RectF {
        val (x1, y1) = sensorPointToView(r.left, r.top)
        val (x2, y2) = sensorPointToView(r.right, r.bottom)
        return RectF(
            min(x1, x2).coerceIn(0f, 1f),
            min(y1, y2).coerceIn(0f, 1f),
            max(x1, x2).coerceIn(0f, 1f),
            max(y1, y2).coerceIn(0f, 1f),
        )
    }

    private val surfaceListener = object : TextureView.SurfaceTextureListener {
        override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) { openCamera() }
        override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {}
        override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean = true
        override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {}
    }

    private fun startCameraThread() {
        if (camThread != null) return
        camThread = HandlerThread("glasses-cam").also {
            it.start()
            camHandler = Handler(it.looper)
        }
    }

    private fun stopCameraThread() {
        camThread?.quitSafely()
        try { camThread?.join(500) } catch (_: Exception) { }
        camThread = null
        camHandler = null
    }

    private fun pickCameraId(mgr: CameraManager): String? {
        val want = if (useFrontCamera) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK
        for (id in mgr.cameraIdList) {
            val ch = mgr.getCameraCharacteristics(id)
            if (ch.get(CameraCharacteristics.LENS_FACING) == want) return id
        }
        return mgr.cameraIdList.firstOrNull()
    }

    private fun pickMonitorSize(sizes: Array<Size>?): Size {
        if (sizes.isNullOrEmpty()) return Size(960, 720)
        val inRange = sizes.filter {
            val longSide = maxOf(it.width, it.height)
            longSide in 720..1280
        }
        val fourThree = inRange.filter {
            val aspect = maxOf(it.width, it.height).toFloat() / minOf(it.width, it.height).coerceAtLeast(1)
            abs(aspect - 4f / 3f) < 0.08f
        }
        return fourThree.minByOrNull { abs(maxOf(it.width, it.height) - 1024) }
            ?: inRange.minByOrNull { abs(maxOf(it.width, it.height) - 960) }
            ?: sizes.minByOrNull { abs(maxOf(it.width, it.height) - 960) }
            ?: Size(960, 720)
    }

    private fun pickStillSize(sizes: Array<Size>?, match: Size): Size {
        if (sizes.isNullOrEmpty()) return match
        val targetAspect = maxOf(match.width, match.height).toFloat() / minOf(match.width, match.height).coerceAtLeast(1)
        val sameAspect = sizes.filter {
            val aspect = maxOf(it.width, it.height).toFloat() / minOf(it.width, it.height).coerceAtLeast(1)
            abs(aspect - targetAspect) < 0.08f
        }
        val pool = if (sameAspect.isNotEmpty()) sameAspect else sizes.toList()
        val ideal = pool.filter { maxOf(it.width, it.height) in 1920..3264 }
        return ideal.minByOrNull { abs(maxOf(it.width, it.height) - 2560) }
            ?: pool.filter { maxOf(it.width, it.height) <= 4096 }.maxByOrNull { it.width * it.height }
            ?: pool.minByOrNull { abs(maxOf(it.width, it.height) - 2048) }
            ?: match
    }

    private fun pickSmoothFps(ch: CameraCharacteristics): Range<Int>? {
        val ranges = ch.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES) ?: return null
        return ranges.filter { it.upper in 24..30 }.maxByOrNull { it.upper * 100 + it.lower }
            ?: ranges.maxByOrNull { it.upper }
    }

    private fun pickLowPowerFps(ch: CameraCharacteristics): Range<Int>? {
        val ranges = ch.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES) ?: return null
        return ranges.filter { it.upper in 10..15 }.minByOrNull { it.lower + it.upper }
            ?: ranges.minByOrNull { it.upper }
    }

    private fun openCamera() {
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return
        cameraClosing = false
        val mgr = getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val camId = pickCameraId(mgr) ?: run {
            Toast.makeText(this, "未检测到可用摄像头", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        try {
            val ch = mgr.getCameraCharacteristics(camId)
            sensorOrientation = ch.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
            activeArray = ch.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
            maxAfRegions = ch.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF) ?: 0
            maxAeRegions = ch.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AE) ?: 0
            aeCompRange = ch.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
            aeCompStep = ch.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)?.toFloat()?.takeIf { it > 0f } ?: 0.333f
            val oisModes = ch.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)
            hasOis = oisModes?.contains(CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON) == true
            val eisModes = ch.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)
            hasPreviewEis = Build.VERSION.SDK_INT >= 33 &&
                eisModes?.contains(CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_PREVIEW_STABILIZATION) == true
            hasVideoEis = eisModes?.contains(CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON) == true
            DebugLog.i("眼镜预演：硬件防抖能力 OIS=$hasOis, PreviewEIS=$hasPreviewEis, VideoEIS=$hasVideoEis")

            if (Build.VERSION.SDK_INT >= 30) {
                val zr = ch.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)
                if (zr != null && zr.upper > 1.05f) {
                    hasZoomRatioControl = true
                    minZoomRatio = zr.lower.coerceAtLeast(1.0f)
                    maxZoomRatio = zr.upper.coerceAtMost(6.0f)
                } else {
                    hasZoomRatioControl = false
                    minZoomRatio = 1.0f
                    maxZoomRatio = (ch.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 1f).coerceIn(1f, 6f)
                }
            } else {
                hasZoomRatioControl = false
                minZoomRatio = 1.0f
                maxZoomRatio = (ch.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 1f).coerceIn(1f, 6f)
            }
            zoomRatio = zoomRatio.coerceIn(minZoomRatio, maxZoomRatio.coerceAtLeast(1f))

            val map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            previewSize = pickMonitorSize(map?.getOutputSizes(ImageFormat.YUV_420_888))
            stillSize = pickStillSize(map?.getOutputSizes(ImageFormat.JPEG), previewSize)
            smoothFpsRange = pickSmoothFps(ch)
            lowPowerFpsRange = pickLowPowerFps(ch)
            val fpsRange = if (darkCurtain) lowPowerFpsRange else smoothFpsRange

            previewReader?.close()
            previewReader = ImageReader.newInstance(previewSize.width, previewSize.height, ImageFormat.YUV_420_888, 2).apply {
                setOnImageAvailableListener({ reader -> onMonitorFrameAvailable(reader) }, camHandler)
            }
            stillReader?.close()
            stillReader = ImageReader.newInstance(stillSize.width, stillSize.height, ImageFormat.JPEG, 3).apply {
                setOnImageAvailableListener({ reader -> onStillImageAvailable(reader) }, camHandler)
            }

            mgr.openCamera(camId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    if (cameraClosing || isDestroyed || isFinishing) {
                        try { camera.close() } catch (_: Exception) { }
                        return
                    }
                    cameraDevice = camera
                    startPreviewSession(camera, fpsRange)
                }

                override fun onDisconnected(camera: CameraDevice) {
                    camera.close()
                    if (cameraDevice === camera) cameraDevice = null
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    camera.close()
                    if (cameraDevice === camera) cameraDevice = null
                    ui.post { if (!isDestroyed && !isFinishing) updateStatusText("摄像头打开出错（code=$error）") }
                }
            }, camHandler)
        } catch (e: Exception) {
            DebugLog.i("眼镜预演：打开摄像头失败 ${e.message}")
            Toast.makeText(this, "打开摄像头失败：${e.message}", Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    private fun startPreviewSession(camera: CameraDevice, fpsRange: Range<Int>?) {
        if (cameraClosing || isDestroyed || isFinishing) return
        val st = textureView.surfaceTexture ?: return
        val yuvSurface = previewReader?.surface ?: return
        val jpegSurface = stillReader?.surface ?: return
        st.setDefaultBufferSize(previewSize.width, previewSize.height)
        try { previewSurface?.release() } catch (_: Exception) { }
        val ps = Surface(st)
        previewSurface = ps
        try {
            val builder = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(ps)
                addTarget(yuvSurface)
                set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                if (fpsRange != null) set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fpsRange)
            }
            applyControlsToBuilder(builder)
            previewBuilder = builder
            @Suppress("DEPRECATION")
            camera.createCaptureSession(
                listOf(ps, yuvSurface, jpegSurface),
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) {
                        if (cameraClosing || cameraDevice == null) {
                            try { session.close() } catch (_: Exception) { }
                            return
                        }
                        captureSession = session
                        repeatingPaused = false
                        if (!proximityCovered) {
                            try { session.setRepeatingRequest(builder.build(), null, camHandler) } catch (_: Exception) { }
                        } else {
                            repeatingPaused = true
                        }
                        ui.post {
                            val fpsTag = if (fpsRange != null) "${fpsRange.lower}-${fpsRange.upper}fps" else "低帧率"
                            val stabTag = when {
                                !stabilizerOn -> "防抖关"
                                hasOis -> "⚖️OIS+云台"
                                hasPreviewEis || hasVideoEis -> "⚖️EIS+云台"
                                else -> "⚖️陀螺仪云台"
                            }
                            updateStatusText("👓 双流待命（$stabTag · ${previewSize.width}×${previewSize.height} $fpsTag · 高清 ${stillSize.width}×${stillSize.height}）")
                        }
                    }

                    override fun onConfigureFailed(session: CameraCaptureSession) {
                        ui.post { updateStatusText("摄像头会话配置失败") }
                    }
                },
                camHandler,
            )
        } catch (e: Exception) {
            DebugLog.i("眼镜预演：会话建立失败 ${e.message}")
        }
    }

    private fun applyControlsToBuilder(builder: CaptureRequest.Builder, forPreview: Boolean = false) {
        if (forPreview) {
            val fps = if (darkCurtain) lowPowerFpsRange else smoothFpsRange
            if (fps != null) builder.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fps)
        }
        val aa = activeArray
        if (Build.VERSION.SDK_INT >= 30 && hasZoomRatioControl) {
            builder.set(CaptureRequest.CONTROL_ZOOM_RATIO, zoomRatio.coerceIn(minZoomRatio, maxZoomRatio))
        } else if (aa != null) {
            if (zoomRatio > 1.02f) {
                val cw = (aa.width() / zoomRatio).toInt().coerceAtLeast(2)
                val ch = (aa.height() / zoomRatio).toInt().coerceAtLeast(2)
                val cx = aa.centerX()
                val cy = aa.centerY()
                builder.set(CaptureRequest.SCALER_CROP_REGION, Rect(cx - cw / 2, cy - ch / 2, cx + cw / 2, cy + ch / 2))
            } else {
                builder.set(CaptureRequest.SCALER_CROP_REGION, aa)
            }
        }

        val range = aeCompRange
        if (range != null && range.lower < range.upper) {
            val steps = (evLevel / aeCompStep).roundToInt().coerceIn(range.lower, range.upper)
            builder.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, steps)
        }

        if (stabilizerOn) {
            if (hasPreviewEis && Build.VERSION.SDK_INT >= 33) {
                builder.set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_PREVIEW_STABILIZATION)
                if (hasOis) builder.set(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_OFF)
            } else if (hasOis) {
                builder.set(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON)
                builder.set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF)
            } else if (hasVideoEis && forPreview) {
                builder.set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON)
            }
        } else {
            if (hasOis) builder.set(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_OFF)
            builder.set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF)
        }

        val meter = buildMeteringRect()
        val resetMeter = arrayOf(MeteringRectangle(0, 0, 0, 0, 0))
        if (maxAfRegions > 0) {
            val afRect = meter ?: buildCenterAfRect()
            builder.set(CaptureRequest.CONTROL_AF_REGIONS, if (afRect != null) arrayOf(afRect) else resetMeter)
        }
        if (maxAeRegions > 0) {
            builder.set(CaptureRequest.CONTROL_AE_REGIONS, if (meter != null) arrayOf(meter) else resetMeter)
        }
    }

    private fun buildCenterAfRect(): MeteringRectangle? {
        val aa = activeArray ?: return null
        val z = zoomRatio.coerceAtLeast(1f)
        val visW = aa.width() / z
        val visH = aa.height() / z
        val visLeft = aa.left + (aa.width() - visW) / 2f
        val visTop = aa.top + (aa.height() - visH) / 2f
        val l = (visLeft + 0.25f * visW).toInt().coerceIn(aa.left, aa.right - 2)
        val t = (visTop + 0.25f * visH).toInt().coerceIn(aa.top, aa.bottom - 2)
        val r = (visLeft + 0.75f * visW).toInt().coerceIn(l + 2, aa.right)
        val b = (visTop + 0.75f * visH).toInt().coerceIn(t + 2, aa.bottom)
        return MeteringRectangle(l, t, r - l, b - t, 650)
    }

    private fun buildMeteringRect(): MeteringRectangle? {
        val roi = sensorRoi ?: return null
        val aa = activeArray ?: return null
        val z = zoomRatio.coerceAtLeast(1f)
        val visW = aa.width() / z
        val visH = aa.height() / z
        val visLeft = aa.left + (aa.width() - visW) / 2f
        val visTop = aa.top + (aa.height() - visH) / 2f
        val l = (visLeft + roi.left * visW).toInt().coerceIn(aa.left, aa.right - 2)
        val t = (visTop + roi.top * visH).toInt().coerceIn(aa.top, aa.bottom - 2)
        val r = (visLeft + roi.right * visW).toInt().coerceIn(l + 2, aa.right)
        val b = (visTop + roi.bottom * visH).toInt().coerceIn(t + 2, aa.bottom)
        return MeteringRectangle(l, t, r - l, b - t, MeteringRectangle.METERING_WEIGHT_MAX - 100)
    }

    private fun applyCameraControls() {
        val session = captureSession ?: return
        val builder = previewBuilder ?: return
        applyControlsToBuilder(builder, forPreview = true)
        if (!repeatingPaused) {
            try { session.setRepeatingRequest(builder.build(), null, camHandler) } catch (_: Exception) { }
        }
    }

    private fun pauseRepeatingForPower() {
        if (repeatingPaused) return
        try {
            captureSession?.stopRepeating()
            repeatingPaused = true
        } catch (_: Exception) { }
    }

    private fun resumeRepeating() {
        if (!repeatingPaused) return
        val session = captureSession ?: return
        val builder = previewBuilder ?: return
        try {
            applyControlsToBuilder(builder, forPreview = true)
            session.setRepeatingRequest(builder.build(), null, camHandler)
            repeatingPaused = false
        } catch (_: Exception) { }
    }

    private fun closeCameraSync() {
        cameraClosing = true
        val h = camHandler
        if (h == null || h.looper == Looper.myLooper()) {
            closeCamera()
            return
        }
        val latch = java.util.concurrent.CountDownLatch(1)
        val posted = h.post {
            try { closeCamera() } finally { latch.countDown() }
        }
        if (posted) {
            try { latch.await(1500L, java.util.concurrent.TimeUnit.MILLISECONDS) } catch (_: InterruptedException) { }
        } else {
            closeCamera()
        }
    }

    private fun closeCamera() {
        cameraClosing = true
        inflightBurst?.finished = true
        inflightBurst = null
        try { captureSession?.close() } catch (_: Exception) { }
        captureSession = null
        try { cameraDevice?.close() } catch (_: Exception) { }
        cameraDevice = null
        try { previewSurface?.release() } catch (_: Exception) { }
        previewSurface = null
        try { previewReader?.close() } catch (_: Exception) { }
        previewReader = null
        try { stillReader?.close() } catch (_: Exception) { }
        stillReader = null
        previewBuilder = null
        repeatingPaused = false
    }

    private fun resetTriggerState() {
        prevSample = null
        refSample = null
        stableSince = 0L
        hasAnalyzedOnce = false
        sawChangeSinceCapture = false
        sawSensorPanSinceCapture = false
    }

    private fun updateAutoScreenTrack(image: Image, now: Long, force: Boolean) {
        val isAutoGear = scenes[sceneIdx].key == "auto"
        val shouldTrack = roiMode == RoiMode.AUTO || (isAutoGear && roiMode != RoiMode.MANUAL)
        if (!shouldTrack || proximityCovered || isExamBlocked()) return
        if (!force && now - lastTrackAt < 120L) return
        lastTrackAt = now
        val pannedRecently = hasImuSensor && (now - autoLastPanAt <= 2200L)
        val out = autoTracker.update(image, autoHintSensor, now, pannedAway = pannedRecently)
        val rawBox = out.box
        lastDetectedScreenRoi = rawBox?.let { RectF(it) }

        if (isAutoGear) {
            if (out.detected && rawBox != null) {
                autoScreenLostSince = 0L
                if (autoScreenSeenSince == 0L) autoScreenSeenSince = now
                if (autoSubMode != "classroom" && now - autoScreenSeenSince >= 500L) {
                    autoSubMode = "classroom"
                    ui.post { syncAutoSceneUi(announce = true) }
                }
            } else {
                autoScreenSeenSince = 0L
                if (autoScreenLostSince == 0L) autoScreenLostSince = now
                val exitDelay = if (pannedRecently) 500L else 1800L
                if (autoSubMode != "outing" && now - autoScreenLostSince >= exitDelay) {
                    autoSubMode = "outing"
                    resetVideoDetect()
                    ui.post { syncAutoSceneUi(announce = true) }
                }
            }
        }

        val exposeBox = roiMode == RoiMode.AUTO || (isAutoGear && effectiveSceneKey() == "classroom")
        val box = if (exposeBox) rawBox else null
        sensorRoi = box
        viewRoi = box?.let { sensorRectToViewRect(it) }
        autoKindLabel = if (exposeBox) out.kind else ""
        autoHolding = if (exposeBox) out.holding else false

        val prevM = lastMeteredSensorRoi
        val needMeterUpdate = when {
            box == null && prevM != null -> true
            box != null && prevM == null -> true
            box != null && prevM != null && now - lastAutoMeterAt >= 900L -> {
                val shift = maxOf(
                    abs(box.left - prevM.left),
                    abs(box.top - prevM.top),
                    abs(box.right - prevM.right),
                    abs(box.bottom - prevM.bottom),
                )
                shift >= 0.05f
            }
            else -> false
        }
        if (needMeterUpdate) {
            lastMeteredSensorRoi = box?.let { RectF(it) }
            lastAutoMeterAt = now
            applyCameraControls()
        }
        ui.post { roiOverlay.invalidate() }
    }

    private fun onMonitorFrameAvailable(reader: ImageReader) {
        val image = try { reader.acquireLatestImage() } catch (_: Exception) { null } ?: return
        try {
            if (PhoneService.privacy) return
            val now = System.currentTimeMillis()
            val forced = pendingSnap
            if (forced != null) {
                pendingSnap = null
                if (isExamBlocked()) return
                updateAutoScreenTrack(image, now, force = true)
                val snapScene = if (forced.scene == "auto" && effectiveSceneKey() == "classroom") "classroom" else forced.scene
                val roi = sensorRoi
                val sample = sampleYGridAndGrad(image, roi)
                prevSample = sample
                refSample = sample
                noteCaptured(now, !forced.mandatory)
                dispatchHighResOrFallback(image, forced.trigger, snapScene, forced.cueText, forced.mandatory)
                return
            }

            updateAutoScreenTrack(image, now, force = false)

            if (now - lastTickAt < 480L) return
            lastTickAt = now

            val roi = sensorRoi
            val sampleRoi = roi ?: if (scenes[sceneIdx].key == "auto" && autoSubMode == "classroom") lastDetectedScreenRoi else null
            val sample = sampleYGridAndGrad(image, sampleRoi)
            val luma = sample.meanLuma
            val dPrev = prevSample?.let { grayOnlyDelta(it, sample) } ?: 0f
            val dRef = refSample?.let { frameDelta(it, sample) } ?: 1f
            prevSample = sample

            val imu = motionScore
            val justSnapped = uploading.get() || (lastCaptureAt > 0L && now - lastCaptureAt < 2500L)
            if (scenes[sceneIdx].key == "auto" && autoSubMode == "classroom" && sampleRoi != null && PhoneService.brainScene != "上课" && PhoneService.brainScene != "开会") {
                if (!justSnapped && (!hasImuSensor || imu < 0.35f)) {
                    val movingInterior = dPrev >= 0.050f
                    screenMotionRing[screenMotionPos] = movingInterior
                    screenMotionPos = (screenMotionPos + 1) % screenMotionRing.size
                    if (screenMotionCount < screenMotionRing.size) screenMotionCount++
                    if (movingInterior) {
                        screenMotionStreak++
                        screenStaticStreak = 0
                    } else {
                        screenMotionStreak = 0
                        screenStaticStreak++
                    }
                    var activeTicks = 0
                    for (i in 0 until screenMotionCount) if (screenMotionRing[i]) activeTicks++
                    if (!autoScreenIsVideo && ((screenMotionCount >= 8 && activeTicks >= 5) || screenMotionStreak >= 5)) {
                        autoScreenIsVideo = true
                        ui.post { syncAutoSceneUi(announce = true) }
                    } else if (autoScreenIsVideo && (screenStaticStreak >= 5 || (screenMotionCount >= 8 && activeTicks <= 1))) {
                        autoScreenIsVideo = false
                        ui.post { syncAutoSceneUi(announce = true) }
                    }
                }
            } else if (autoScreenIsVideo && autoSubMode != "classroom") {
                resetVideoDetect()
            }

            val effKey = effectiveSceneKey()
            val scene = effectiveTuning()
            val displayLabel = effectiveDisplayLabel()
            val covered = proximityCovered

            val verdictMsg: String
            var fireTrigger: String? = null

            when {
                effKey == "exam" -> {
                    stableSince = 0L
                    verdictMsg = "📝 考试场合：已自动硬停拍"
                }
                effKey == "video" -> {
                    stableSince = 0L
                    verdictMsg = "🎬 动态视频/直播中，暂不连拍（音量下键可必看）"
                }
                effKey == "pc_busy" -> {
                    stableSince = 0L
                    verdictMsg = "💻 电脑在用免重复拍屏（音量下键可必看）"
                }
                !scene.autoCapture -> {
                    stableSince = 0L
                    verdictMsg = "按需模式（音量下键/语音触发）"
                }
                scenes[sceneIdx].key == "auto" && autoScreenSeenSince > 0L && autoSubMode != "classroom" -> {
                    stableSince = 0L
                    verdictMsg = "发现屏幕，确认切入 PPT 挡…"
                }
                uploading.get() -> {
                    stableSince = 0L
                    verdictMsg = "上一帧发送中…"
                }
                covered -> {
                    stableSince = 0L
                    verdictMsg = "口袋/遮挡暂停省电"
                }
                luma < DARK_FLOOR || luma > BRIGHT_CEIL -> {
                    stableSince = 0L
                    verdictMsg = "画面太暗或过曝"
                }
                hasImuSensor && imu >= IMU_MOVING_RAD_S -> {
                    sawSensorPanSinceCapture = true
                    if (dRef >= scene.novelty * 0.8f) sawChangeSinceCapture = true
                    stableSince = 0L
                    verdictMsg = "机身移动中（${"%.2f".format(imu)} rad/s）"
                }
                dPrev >= scene.still -> {
                    if (dRef >= scene.novelty) sawChangeSinceCapture = true
                    stableSince = 0L
                    verdictMsg = "画面变化中（${(dPrev * 100).toInt()}%）"
                }
                else -> {
                    if (stableSince == 0L) stableSince = now
                    while (captureTimes.isNotEmpty() && now - captureTimes.first() >= 60_000L) captureTimes.removeFirst()
                    val effNovelty = if (sawSensorPanSinceCapture && effKey != "classroom") scene.novelty * 0.78f else scene.novelty
                    val effCooldownMs = if (effKey == "outing" && dRef >= 0.24f) minOf(scene.cooldownMs, 4_000L) else scene.cooldownMs
                    val needSettle = if (hasAnalyzedOnce) scene.settleMs else minOf(1200L, scene.settleMs)
                    val settled = now - stableSince
                    when {
                        lastCaptureAt > 0L && now - lastCaptureAt < effCooldownMs -> {
                            val left = ((effCooldownMs - (now - lastCaptureAt)) / 1000L).coerceAtLeast(1L)
                            verdictMsg = "冷却中（${left}s）· 变化 ${(dRef * 100).toInt()}%"
                        }
                        captureTimes.size >= scene.maxPerMin -> {
                            verdictMsg = "1 分钟已满 ${scene.maxPerMin} 帧，短暂休息省电"
                        }
                        hasAnalyzedOnce && dRef < effNovelty -> {
                            verdictMsg = "画面未变（${(dRef * 100).toInt()}%）"
                        }
                        settled < needSettle -> {
                            verdictMsg = "对准稳态中（${"%.1f".format(settled / 1000f)}s）"
                        }
                        else -> {
                            fireTrigger = when {
                                effKey == "classroom" && !sawSensorPanSinceCapture -> "slide_flip"
                                sawSensorPanSinceCapture || sawChangeSinceCapture -> "gaze_dwell"
                                else -> scene.defaultTrigger
                            }
                            verdictMsg = "✨ 触发高清抓拍（变化 ${(dRef * 100).toInt()}%）"
                        }
                    }
                }
            }

            ui.post {
                val imuTag = if (hasImuSensor) "IMU ${"%.2f".format(imu)}" else "纯视觉"
                val poseTag = when (deviceRotationDeg) {
                    90 -> "左横"
                    270 -> "右横"
                    180 -> "倒置"
                    else -> "竖屏"
                }
                val roiTag = if (roi != null) " · 🎯锁框" else ""
                sensorLine.text = "$displayLabel · $poseTag · $imuTag · 亮度 ${luma.toInt()}$roiTag · $verdictMsg"
                if (darkCurtain) {
                    curtainStatus.text = "🌑 省电运行 · $displayLabel · $verdictMsg · 音量下键盲拍"
                }
            }

            if (now - lastDiagLogAt >= 5000L) {
                lastDiagLogAt = now
                DebugLog.i("眼镜预演状态：$displayLabel | dPrev=${(dPrev * 100).toInt()}% dRef=${(dRef * 100).toInt()}% imu=${"%.2f".format(imu)} luma=${luma.toInt()} roi=${roi != null} -> $verdictMsg")
            }

            if (fireTrigger != null) {
                refSample = sample
                noteCaptured(now, true)
                val uploadScene = if (effKey == "classroom") "classroom" else if (scenes[sceneIdx].key == "auto") "auto" else effKey
                DebugLog.i("眼镜预演：自动触发 $fireTrigger（档位=$displayLabel/$uploadScene，dPrev=${(dPrev * 100).toInt()}%，dRef=${(dRef * 100).toInt()}%，roi=${roi != null}，黑屏=$darkCurtain）")
                dispatchHighResOrFallback(image, fireTrigger, uploadScene, "", false)
            }
        } finally {
            image.close()
        }
    }

    private fun noteCaptured(now: Long, countRate: Boolean) {
        lastCaptureAt = now
        hasAnalyzedOnce = true
        sawChangeSinceCapture = false
        sawSensorPanSinceCapture = false
        stableSince = 0L
        if (countRate) {
            while (captureTimes.isNotEmpty() && now - captureTimes.first() >= 60_000L) captureTimes.removeFirst()
            captureTimes.addLast(now)
        }
    }

    private fun sampleYGridAndGrad(image: Image, roi: RectF?): FrameSample {
        val plane = image.planes[0]
        val buf = plane.buffer
        val limit = buf.limit()
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        val w = image.width
        val h = image.height

        val x0 = if (roi != null) (roi.left * w).toInt().coerceIn(0, (w - 16).coerceAtLeast(0)) else 0
        val y0 = if (roi != null) (roi.top * h).toInt().coerceIn(0, (h - 12).coerceAtLeast(0)) else 0
        val x1 = if (roi != null) (roi.right * w).toInt().coerceIn(x0 + 12, w) else w
        val y1 = if (roi != null) (roi.bottom * h).toInt().coerceIn(y0 + 9, h) else h
        val rw = (x1 - x0).coerceAtLeast(GRID_W)
        val rh = (y1 - y0).coerceAtLeast(GRID_H)

        val gray = ByteArray(GRID_W * GRID_H)
        val grad = ByteArray(GRID_W * GRID_H)
        var totalY = 0L
        var idx = 0
        val stepPx = 2
        for (gy in 0 until GRID_H) {
            val cy0 = (y0 + (gy * rh) / GRID_H).coerceIn(0, h - 1)
            val cy1 = (y0 + ((gy + 1) * rh) / GRID_H).coerceIn(cy0 + 1, h)
            val stepY = ((cy1 - cy0) / 8).coerceAtLeast(1)
            for (gx in 0 until GRID_W) {
                val cx0 = (x0 + (gx * rw) / GRID_W).coerceIn(0, w - 1)
                val cx1 = (x0 + ((gx + 1) * rw) / GRID_W).coerceIn(cx0 + 1, w)
                val stepX = ((cx1 - cx0) / 8).coerceAtLeast(1)
                var sy = 0L
                var se = 0L
                var cnt = 0
                var y = cy0
                while (y < cy1) {
                    val yNext = (y + stepPx).coerceAtMost(h - 1)
                    val rowBase = y * rowStride
                    val nextRowBase = yNext * rowStride
                    var x = cx0
                    while (x < cx1) {
                        val xNext = (x + stepPx).coerceAtMost(w - 1)
                        val p0 = rowBase + x * pixelStride
                        val pR = rowBase + xNext * pixelStride
                        val pD = nextRowBase + x * pixelStride
                        val v0 = if (p0 in 0 until limit) (buf.get(p0).toInt() and 0xFF) else 0
                        val vR = if (pR in 0 until limit) (buf.get(pR).toInt() and 0xFF) else v0
                        val vD = if (pD in 0 until limit) (buf.get(pD).toInt() and 0xFF) else v0
                        sy += v0
                        if (abs(vR - v0) + abs(vD - v0) >= EDGE_GRAD_THR) se += 255
                        cnt++
                        x += stepX
                    }
                    y += stepY
                }
                val denom = cnt.coerceAtLeast(1)
                val mY = (sy / denom).toInt().coerceIn(0, 255)
                val mE = (se / denom).toInt().coerceIn(0, 255)
                gray[idx] = mY.toByte()
                grad[idx] = mE.toByte()
                totalY += mY
                idx++
            }
        }
        return FrameSample(gray, grad, totalY.toFloat() / (GRID_W * GRID_H))
    }

    private fun grayOnlyDelta(a: FrameSample, b: FrameSample): Float {
        val n = minOf(a.gray.size, b.gray.size)
        if (n == 0) return 1f
        var sumDiff = 0L
        for (i in 0 until n) {
            sumDiff += abs((a.gray[i].toInt() and 0xFF) - (b.gray[i].toInt() and 0xFF))
        }
        return sumDiff.toFloat() / (n * 255f)
    }

    private fun frameDelta(a: FrameSample, b: FrameSample): Float {
        val n = minOf(a.gray.size, b.gray.size)
        if (n == 0) return 1f
        var sumY = 0L
        var sumE = 0L
        for (i in 0 until n) {
            sumY += abs((a.gray[i].toInt() and 0xFF) - (b.gray[i].toInt() and 0xFF))
            sumE += abs((a.grad[i].toInt() and 0xFF) - (b.grad[i].toInt() and 0xFF))
        }
        val dY = sumY.toFloat() / (n * 255f)
        val dE = (sumE.toFloat() / (n * 255f)) * 0.9f
        return maxOf(dY, dE)
    }

    private fun dispatchHighResOrFallback(
        fallbackYuv: Image,
        trigger: String,
        scene: String,
        cueText: String,
        mandatory: Boolean,
    ) {
        if (!mandatory && !uploading.compareAndSet(false, true)) return
        if (mandatory) uploading.set(true)

        val rotDeg = uprightRotationDeg()
        val cropRoi = if (scene == "classroom") sensorRoi?.let { RectF(it) } else null
        val startedAt = System.currentTimeMillis()

        val cam = cameraDevice
        val session = captureSession
        val stillSurface = stillReader?.surface
        if (cam != null && session != null && stillSurface != null) {
            val prevBurst = inflightBurst
            if (prevBurst != null && !prevBurst.finished) {
                if (!mandatory) {
                    uploading.set(false)
                    return
                }
                prevBurst.finished = true
            }
            val req = PendingSnap(trigger, scene, cueText, mandatory, rotDeg, cropRoi, startedAt)
            val burstCount = if (stabilizerOn && (mandatory || instGyroRadS > 0.16f)) 2 else 1
            val burst = BurstState(req, burstCount)
            inflightBurst = burst
            try {
                val sb = cam.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                    addTarget(stillSurface)
                    set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                    set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                    set(CaptureRequest.JPEG_QUALITY, 90.toByte())
                    set(CaptureRequest.EDGE_MODE, CaptureRequest.EDGE_MODE_HIGH_QUALITY)
                    set(CaptureRequest.NOISE_REDUCTION_MODE, CaptureRequest.NOISE_REDUCTION_MODE_FAST)
                    if (Build.VERSION.SDK_INT >= 26) set(CaptureRequest.CONTROL_ENABLE_ZSL, true)
                    set(CaptureRequest.JPEG_ORIENTATION, 0)
                }
                applyControlsToBuilder(sb)
                val built = sb.build()
                if (burstCount > 1) {
                    session.captureBurst(List(burstCount) { built }, null, camHandler)
                } else {
                    session.capture(built, null, camHandler)
                }
                camHandler?.postDelayed({
                    if (!burst.finished && inflightBurst === burst) {
                        if (burst.bestBytes != null) {
                            finishBurst(burst)
                        } else {
                            burst.finished = true
                            inflightBurst = null
                            uploading.set(false)
                            ui.post { updateStatusText("高清静帧超时，请再按一次重试") }
                        }
                    }
                }, STILL_TIMEOUT_MS)
                return
            } catch (e: Exception) {
                DebugLog.i("眼镜预演：高清抓拍请求失败，回退 YUV ${e.message}")
                burst.finished = true
                inflightBurst = null
            }
        }

        val fallback = try {
            yuvImageToUprightJpeg(fallbackYuv, rotDeg, cropRoi)
        } catch (e: Exception) {
            DebugLog.i("眼镜预演：YUV 转码失败 ${e.message}")
            null
        }
        sendProcessedJpeg(fallback, trigger, scene, cueText, mandatory, rotDeg, cropRoi != null)
    }

    private fun onStillImageAvailable(reader: ImageReader) {
        val image = try { reader.acquireNextImage() } catch (_: Exception) { null } ?: return
        val rawBytes: ByteArray
        try {
            val buf = image.planes[0].buffer
            rawBytes = ByteArray(buf.remaining())
            buf.get(rawBytes)
        } catch (e: Exception) {
            DebugLog.i("眼镜预演：读取静帧失败 ${e.message}")
            return
        } finally {
            image.close()
        }

        val st = inflightBurst
        if (st == null || st.finished || PhoneService.privacy) return
        st.received++
        if (st.targetCount <= 1) {
            st.bestBytes = rawBytes
            finishBurst(st)
            return
        }

        val score = jpegSharpnessScore(rawBytes)
        if (score >= st.bestScore || st.bestBytes == null) {
            st.bestScore = score
            st.bestBytes = rawBytes
        }
        if (st.received >= st.targetCount) {
            DebugLog.i("眼镜预演：⚖️防抖 2 帧择优完成（优选锐度=${"%.1f".format(st.bestScore)}）")
            finishBurst(st)
        } else {
            camHandler?.postDelayed({
                if (!st.finished && inflightBurst === st && st.bestBytes != null) {
                    finishBurst(st)
                }
            }, 700L)
        }
    }

    private fun finishBurst(st: BurstState) {
        if (st.finished) return
        st.finished = true
        if (inflightBurst === st) inflightBurst = null
        val bytes = st.bestBytes
        val req = st.req
        if (bytes == null || PhoneService.privacy) {
            uploading.set(false)
            return
        }
        try {
            val processed = processStillJpeg(bytes, req.uprightDeg, req.cropSensorRoi)
            sendProcessedJpeg(
                processed,
                req.trigger,
                req.scene,
                req.cueText,
                req.mandatory,
                req.uprightDeg,
                req.cropSensorRoi != null,
            )
        } catch (e: Exception) {
            DebugLog.i("眼镜预演：高清帧处理失败 ${e.message}")
            uploading.set(false)
            ui.post { updateStatusText("高清帧处理失败：${e.message}") }
        }
    }

    private fun jpegSharpnessScore(jpeg: ByteArray): Float {
        return try {
            val opts = BitmapFactory.Options().apply { inSampleSize = 8; inPreferredConfig = Bitmap.Config.RGB_565 }
            val bmp = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, opts) ?: return 0f
            try {
                val w = bmp.width
                val h = bmp.height
                if (w < 8 || h < 8) return 0f
                val px = IntArray(w * h)
                bmp.getPixels(px, 0, w, 0, 0, w, h)
                var sum = 0.0
                var cnt = 0
                for (y in 2 until h - 2 step 2) {
                    val ro = y * w
                    for (x in 2 until w - 2 step 2) {
                        val c0 = px[ro + x]
                        val cR = px[ro + x + 1]
                        val cD = px[ro + w + x]
                        val y0 = ((c0 shr 16) and 0xFF) * 3 + ((c0 shr 8) and 0xFF) * 6 + (c0 and 0xFF)
                        val yR = ((cR shr 16) and 0xFF) * 3 + ((cR shr 8) and 0xFF) * 6 + (cR and 0xFF)
                        val yD = ((cD shr 16) and 0xFF) * 3 + ((cD shr 8) and 0xFF) * 6 + (cD and 0xFF)
                        val dx = (yR - y0).toDouble()
                        val dy = (yD - y0).toDouble()
                        sum += dx * dx + dy * dy
                        cnt++
                    }
                }
                if (cnt > 0) (sum / (cnt * 100.0)).toFloat() else 0f
            } finally {
                bmp.recycle()
            }
        } catch (_: Exception) {
            0f
        }
    }

    private data class EncodedFrame(val bytes: ByteArray, val width: Int, val height: Int)

    private fun sendProcessedJpeg(
        encoded: EncodedFrame?,
        trigger: String,
        scene: String,
        cueText: String,
        mandatory: Boolean,
        rotDeg: Int,
        cropped: Boolean,
    ) {
        if (encoded == null || encoded.bytes.isEmpty()) {
            uploading.set(false)
            return
        }
        val sensorSrc = if (hasImuSensor) "phone_imu" else "visual_only"
        val sent = PhoneService.sendAmbientCameraFrame(encoded.bytes, trigger, scene, mandatory, cueText, sensorSrc)
        val kb = (encoded.bytes.size + 1023) / 1024
        val cropTag = if (cropped) " · 🎯裁剪" else ""
        ui.post {
            if (mandatory) hapticTick()
            if (sent) {
                val head = if (mandatory) "⚡ 高清必看已发" else "👓 高清帧已发"
                updateStatusText("$head（${encoded.width}×${encoded.height} · ${kb}KB · ${rotDeg}°摆正$cropTag），等待分析…")
            } else {
                updateStatusText("没连上桌宠，这一帧没发出去（${kb}KB）")
                uploading.set(false)
            }
        }
        if (sent) {
            ui.postDelayed({ uploading.set(false) }, 1500L)
        }
    }

    private fun processStillJpeg(rawBytes: ByteArray, uprightDeg: Int, cropSensorRoi: RectF?): EncodedFrame? {
        val exifDeg = readExifRotation(rawBytes)
        val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size) ?: return null
        val isRawSensorOrientation = exifDeg == 0 && (
            (decoded.width >= decoded.height) == (stillSize.width >= stillSize.height)
        )
        val effectiveRot = if (exifDeg != 0) exifDeg else if (isRawSensorOrientation) uprightDeg else 0
        val effectiveCrop = if (isRawSensorOrientation) cropSensorRoi else null
        return cropRotateAndCompress(decoded, effectiveRot, effectiveCrop)
    }

    private fun readExifRotation(jpeg: ByteArray): Int {
        return try {
            val exif = ExifInterface(ByteArrayInputStream(jpeg))
            when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90
                ExifInterface.ORIENTATION_ROTATE_180 -> 180
                ExifInterface.ORIENTATION_ROTATE_270 -> 270
                else -> 0
            }
        } catch (_: Exception) {
            0
        }
    }

    private fun cropRotateAndCompress(src: Bitmap, rotationDeg: Int, cropSensorRoi: RectF?): EncodedFrame {
        var working = src
        try {
            if (cropSensorRoi != null) {
                val marginX = cropSensorRoi.width() * 0.12f
                val marginY = cropSensorRoi.height() * 0.12f
                val cx = cropSensorRoi.centerX()
                val cy = cropSensorRoi.centerY()
                var halfW = (cropSensorRoi.width() / 2f + marginX).coerceAtMost(0.5f)
                var halfH = (cropSensorRoi.height() / 2f + marginY).coerceAtMost(0.5f)
                val minLongFrac = (CROP_MIN_LONG_SIDE.toFloat() / maxOf(working.width, working.height).coerceAtLeast(1)).coerceAtMost(1f)
                if (maxOf(halfW * 2f, halfH * 2f) < minLongFrac) {
                    val scale = minLongFrac / maxOf(halfW * 2f, halfH * 2f).coerceAtLeast(0.05f)
                    halfW = (halfW * scale).coerceAtMost(0.5f)
                    halfH = (halfH * scale).coerceAtMost(0.5f)
                }
                val l = ((cx - halfW) * working.width).toInt().coerceIn(0, (working.width - 32).coerceAtLeast(0))
                val t = ((cy - halfH) * working.height).toInt().coerceIn(0, (working.height - 32).coerceAtLeast(0))
                val r = ((cx + halfW) * working.width).toInt().coerceIn(l + 32, working.width)
                val b = ((cy + halfH) * working.height).toInt().coerceIn(t + 32, working.height)
                if (r - l < working.width || b - t < working.height) {
                    val cropped = Bitmap.createBitmap(working, l, t, r - l, b - t)
                    if (cropped !== working) {
                        working.recycle()
                        working = cropped
                    }
                }
            }

            val maxLong = if (cropSensorRoi != null) CROP_MAX_LONG_SIDE else FULL_MAX_LONG_SIDE
            val curLong = maxOf(working.width, working.height)
            val downScale = if (curLong > maxLong) maxLong.toFloat() / curLong else 1f
            if (rotationDeg != 0 || useFrontCamera || downScale < 0.999f) {
                val m = Matrix().apply {
                    if (downScale < 0.999f) postScale(downScale, downScale)
                    if (rotationDeg != 0) postRotate(rotationDeg.toFloat())
                    if (useFrontCamera) postScale(-1f, 1f)
                }
                val transformed = Bitmap.createBitmap(working, 0, 0, working.width, working.height, m, true)
                if (transformed !== working) {
                    working.recycle()
                    working = transformed
                }
            }

            var quality = 86
            var outBytes: ByteArray
            while (true) {
                val baos = ByteArrayOutputStream()
                working.compress(Bitmap.CompressFormat.JPEG, quality, baos)
                outBytes = baos.toByteArray()
                if (outBytes.size <= MAX_UPLOAD_BYTES || quality <= 64) break
                quality -= 8
            }
            if (outBytes.size > MAX_UPLOAD_BYTES) {
                val shrink = Bitmap.createScaledBitmap(
                    working,
                    (working.width * 0.78f).toInt().coerceAtLeast(320),
                    (working.height * 0.78f).toInt().coerceAtLeast(240),
                    true,
                )
                if (shrink !== working) {
                    working.recycle()
                    working = shrink
                }
                val baos = ByteArrayOutputStream()
                working.compress(Bitmap.CompressFormat.JPEG, 74, baos)
                outBytes = baos.toByteArray()
            }
            return EncodedFrame(outBytes, working.width, working.height)
        } finally {
            if (!working.isRecycled) working.recycle()
        }
    }

    private fun yuvImageToUprightJpeg(image: Image, rotationDeg: Int, cropSensorRoi: RectF?): EncodedFrame? {
        val w = image.width
        val h = image.height
        val nv21 = ByteArray(w * h * 3 / 2)

        val yPlane = image.planes[0]
        val yBuf = yPlane.buffer
        val yRowStride = yPlane.rowStride
        val yPixelStride = yPlane.pixelStride
        var dst = 0
        for (row in 0 until h) {
            val rowStart = row * yRowStride
            if (yPixelStride == 1) {
                yBuf.position(rowStart)
                yBuf.get(nv21, dst, w)
                dst += w
            } else {
                for (col in 0 until w) {
                    nv21[dst++] = yBuf.get(rowStart + col * yPixelStride)
                }
            }
        }

        val uPlane = image.planes[1]
        val vPlane = image.planes[2]
        val uBuf = uPlane.buffer
        val vBuf = vPlane.buffer
        val uRowStride = uPlane.rowStride
        val vRowStride = vPlane.rowStride
        val uPixelStride = uPlane.pixelStride
        val vPixelStride = vPlane.pixelStride
        val uvH = h / 2
        val uvW = w / 2
        for (row in 0 until uvH) {
            val uRowStart = row * uRowStride
            val vRowStart = row * vRowStride
            for (col in 0 until uvW) {
                val vPos = vRowStart + col * vPixelStride
                val uPos = uRowStart + col * uPixelStride
                nv21[dst++] = if (vPos in 0 until vBuf.limit()) vBuf.get(vPos) else 128.toByte()
                nv21[dst++] = if (uPos in 0 until uBuf.limit()) uBuf.get(uPos) else 128.toByte()
            }
        }

        val rawOut = ByteArrayOutputStream()
        YuvImage(nv21, ImageFormat.NV21, w, h, null).compressToJpeg(Rect(0, 0, w, h), 88, rawOut)
        val bmp = BitmapFactory.decodeByteArray(rawOut.toByteArray(), 0, rawOut.size()) ?: return null
        return cropRotateAndCompress(bmp, rotationDeg, cropSensorRoi)
    }

    private fun updateStatusText(msg: String) {
        statusLine.text = msg
        if (darkCurtain) curtainStatus.text = "🌑 $msg · 音量下键盲拍"
    }

    private fun stepHistory(delta: Int) {
        val total = PhoneService.ambientNoteHistory.size
        if (total <= 1) return
        historyIdx = (historyIdx + delta).coerceIn(0, total - 1)
        renderLatestNote(jumpToLatest = false)
    }

    private fun renderLatestNote(jumpToLatest: Boolean = true) {
        val history = PhoneService.ambientNoteHistory
        if (history.isEmpty()) {
            val summary = PhoneService.ambientNoteSummary
            if (summary.isBlank()) return
            val title = PhoneService.ambientNoteTitle
            val tag = if (PhoneService.ambientNoteMandatory) "⚡ 必看" else "👓 无感"
            val time = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.CHINA).format(java.util.Date(PhoneService.ambientNoteAt))
            resultTitle.text = "$tag · $title（$time）"
            val full = if (PhoneService.ambientNoteText.isNotBlank() && !summary.contains(PhoneService.ambientNoteText.take(14))) {
                "$summary\n文字：${PhoneService.ambientNoteText.take(360)}"
            } else {
                summary
            }
            resultBody.text = full
            curtainResult.text = "【$title】$summary"
            prevNoteBtn.visibility = View.GONE
            nextNoteBtn.visibility = View.GONE
            uploading.set(false)
            return
        }
        if (jumpToLatest) historyIdx = 0
        historyIdx = historyIdx.coerceIn(0, history.size - 1)
        val item = history[historyIdx]
        val tag = if (item.mandatory) "⚡ 必看" else "👓 无感"
        val time = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.CHINA).format(java.util.Date(item.at))
        val idxTag = if (history.size > 1) " [${historyIdx + 1}/${history.size}]" else ""
        resultTitle.text = "$tag · ${item.title}（$time）$idxTag"
        val full = if (item.text.isNotBlank() && !item.summary.contains(item.text.take(14))) {
            "${item.summary}\n文字：${item.text.take(360)}"
        } else {
            item.summary
        }
        resultBody.text = full
        if (historyIdx == 0) {
            curtainResult.text = "【${item.title}】${item.summary}"
            uploading.set(false)
        }
        val showNav = history.size > 1
        prevNoteBtn.visibility = if (showNav) View.VISIBLE else View.GONE
        nextNoteBtn.visibility = if (showNav) View.VISIBLE else View.GONE
        prevNoteBtn.isEnabled = historyIdx > 0
        nextNoteBtn.isEnabled = historyIdx < history.size - 1
    }
}
