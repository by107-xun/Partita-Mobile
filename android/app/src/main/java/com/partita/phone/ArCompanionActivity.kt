package com.partita.phone

import android.Manifest
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.ContentValues
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.ImageFormat
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SurfaceTexture
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraExtensionCharacteristics
import android.hardware.camera2.CameraExtensionSession
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.ExtensionSessionConfiguration
import android.hardware.camera2.params.MeteringRectangle
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.ExifInterface
import android.media.ImageReader
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.provider.MediaStore
import android.util.Size
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.Random
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

class ArCompanionActivity : ComponentActivity(), SensorEventListener {

    private enum class FramingMode(val label: String, val icon: UiIcons.Kind) {
        REAR_PORTRAIT("半身旅拍", UiIcons.Kind.USER),
        REAR_DESK_SIT("桌面对坐", UiIcons.Kind.COFFEE),
        REAR_CHECKIN("全身落地", UiIcons.Kind.PIN),
        SELFIE_SIDE("并肩合影", UiIcons.Kind.SMILE),
        CHEEK_CUDDLE("贴脸贴贴", UiIcons.Kind.HEART),
        PEEK("边框探头", UiIcons.Kind.EYE),
        SHOULDER_CHIBI("团子落肩", UiIcons.Kind.SPARKLES),
    }

    private enum class AmbientPropMode(val label: String) {
        AUTO("自动"),
        RAIN("雨伞"),
        STARLIGHT("星灯"),
        CAFE("茶饮"),
        OFF("关闭"),
    }

    private enum class ColorStyle(val label: String, val desc: String) {
        OEM_NATIVE("原厂直出", "直接采用手机原厂相机调校与多帧 HDR，不做额外二次滤镜破坏画质"),
        FUJI_AIRY("富士清透", "富士清透色彩：干净青灰暗部、奶油暖高光、人物肤色与发丝通透"),
        ZEISS_NATURAL("蔡司自然", "蔡司自然质感：中性校准白平衡、立体微反差、真实不过度艳丽"),
        LEICA_FILM("徕卡德味", "徕卡德味胶片：深邃暗部层次、冷阴影暖高光分离、故事感氛围"),
        JP_PASTEL("日系空气", "日系空气写真：通透轻盈柔光影调，青蓝暗部与细腻肤色"),
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var camThread: HandlerThread? = null
    private var camHandler: Handler? = null
    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var extensionSession: CameraExtensionSession? = null
    @Volatile private var cameraClosing = false
    @Volatile private var activeExtensionMode: Int = -1
    @Volatile private var activeExtensionLabel: String = ""
    private var availableExtRequestKeys: Set<CaptureRequest.Key<*>> = emptySet()
    private var previewSurface: Surface? = null
    private var previewFaceMode: Int = CaptureRequest.STATISTICS_FACE_DETECT_MODE_OFF
    private var previewCaptureCallback: CameraCaptureSession.CaptureCallback? = null
    private var stillImageReader: ImageReader? = null
    private var stillCaptureW = 4096
    private var stillCaptureH = 1844
    private val pendingBurstFrames = CopyOnWriteArrayList<ByteArray>()
    private val pendingStillLatch = AtomicReference<CountDownLatch?>(null)
    private var rawImageReader: ImageReader? = null
    private var rawCaptureW = 4096
    private var rawCaptureH = 3072
    private val pendingRawFrames = CopyOnWriteArrayList<RawHdrPlusEngine.RawFrame>()
    private val pendingRawLatch = AtomicReference<CountDownLatch?>(null)
    private val pendingRawMeta = AtomicReference<TotalCaptureResult?>(null)
    private val pendingRawMetaLatch = AtomicReference<CountDownLatch?>(null)
    @Volatile private var lastAfState: Int = CaptureResult.CONTROL_AF_STATE_INACTIVE
    private val pendingAfLockLatch = AtomicReference<CountDownLatch?>(null)
    private var sensorManager: SensorManager? = null

    private lateinit var rootStage: FrameLayout
    private lateinit var textureView: TextureView
    private lateinit var frozenBgView: ImageView
    private lateinit var focusRingView: View
    private lateinit var horizonGuide: View
    private lateinit var avatarAnchor: LinearLayout
    private lateinit var avatarImage: ImageView
    private lateinit var groundShadow: View
    private lateinit var deskEdgeOverlay: View
    private lateinit var ambientPropOverlay: AmbientPropOverlayView
    private lateinit var bubbleView: TextView
    private lateinit var countdownView: TextView
    private lateinit var statusPill: TextView
    private lateinit var modeChipRow: LinearLayout
    private lateinit var poseChipRow: LinearLayout
    private lateinit var chatInput: EditText
    private lateinit var occlusionBtn: TextView
    private lateinit var liveSceneToggleBtn: TextView
    private lateinit var shutterMainBtn: TextView
    private lateinit var exitFrozenBtn: TextView
    private lateinit var topWrap: LinearLayout
    private lateinit var bottomPanel: LinearLayout
    private lateinit var orientBtn: TextView
    private lateinit var toolsDrawer: LinearLayout
    private lateinit var toolsToggleBtn: TextView
    private var toolsDrawerOpen = false
    private lateinit var flipBtn: TextView
    private lateinit var mirrorBtn: TextView
    private lateinit var voiceTalkBtn: ImageView
    private lateinit var photoReviewBtn: TextView
    private var lastSavedReviewJpeg: ByteArray? = null
    private var lastTalkUiOn: Boolean? = null
    private var lastCompanionUiOn: Boolean? = null
    private var pendingVoicePermAction: String? = null
    private var themeAccentColor: Int = Color.parseColor("#D9A86C")

    private val recordAudioPermLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val act = pendingVoicePermAction
        pendingVoicePermAction = null
        if (!granted) {
            toast("需要麦克风权限才能在 AR 中语音对话")
            return@registerForActivityResult
        }
        when (act) {
            "talk" -> toggleArVoiceTalk()
            "companion" -> toggleArAlwaysListen()
        }
    }

    private var pendingNativePhotoUri: Uri? = null
    private var frozenPhotoBitmap: Bitmap? = null

    private val nativeCameraLauncher = registerForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        val uri = pendingNativePhotoUri
        pendingNativePhotoUri = null
        if (success && uri != null) {
            loadFrozenPhotoFromUri(uri, deleteTempAfter = true)
        } else if (uri != null) {
            try { contentResolver.delete(uri, null, null) } catch (_: Throwable) {}
        }
    }

    private val pickGalleryPhotoLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            loadFrozenPhotoFromUri(uri, deleteTempAfter = false)
        }
    }

    private var useFrontCamera = false
    private var activeFraming = FramingMode.REAR_PORTRAIT
    private var activeColorStyle = ColorStyle.OEM_NATIVE
    private var activePose = "cheek"
    private var mirrorAvatar = false
    private var occlusionOn = true
    private var portraitBokehOn = false
    private var autoSwayOn = true
    private var attachLiveSceneOn = true
    private var userDragged = false
    private var cameraChars: CameraCharacteristics? = null
    private var sensorActiveArray: Rect? = null
    private var sensorOrientation = 90
    private var previewBufferW = 1280
    private var previewBufferH = 720
    private var previewCropScaleX = 1f
    private var previewCropScaleY = 1f
    private var currentPitchDeg = 0f

    private var anchorOffsetX = 0f
    private var anchorOffsetY = 0f
    private var parallaxX = 0f
    private var parallaxY = 0f
    private var worldLockOn = false
    private var hasGameRotSensor = false
    private var worldAnchorLocked = false
    private var anchorYawRad = 0f
    private var anchorPitchRad = 0f
    private var worldShiftX = 0f
    private var worldShiftY = 0f
    private var tilt25DY = 0f
    private var tilt25DX = 0f
    private var rollStabilizeDeg = 0f
    private var shakeWobbleDeg = 0f
    private var shakeWobbleAnim: ValueAnimator? = null
    private var lastShakeReactAt = 0L
    private var lastCloseFaceReactAt = 0L
    private val rotMatrix = FloatArray(9)
    private val remappedRotMatrix = FloatArray(9)
    private val orientAngles = FloatArray(3)
    private var activePropMode = AmbientPropMode.AUTO
    private var manualScale = 1.0f
    private var autoPerspectiveScale = 1.0f
    private var poseTiltDeg = 0f
    private var idleSwayDeg = 0f
    private var idleBreathScale = 1.0f
    private var shutterFrozen = false
    private var manualPoseLockUntil = 0L
    private var lastGyroNs = 0L
    private var tempExprActive = false

    @Volatile private var hasFace = false
    @Volatile private var smoothFaceCx = 0.5f
    @Volatile private var smoothFaceCy = 0.45f
    @Volatile private var smoothFaceW = 0.28f
    @Volatile private var smoothFaceBottom = 0.62f

    private var lastAvatarVer = -1
    private var lastReactionVer = -1
    private var lastTalkVer = -1
    private var lastReactionAt = 0L
    private var breatheAnim: ObjectAnimator? = null
    private var swayAnim: ValueAnimator? = null
    private val poseBitmapCache = HashMap<String, Bitmap>()
    private val colorLut3DCache = HashMap<ColorStyle, ByteArray>()
    private var currentAvatarBitmap: Bitmap? = null
    private var shutterBusy = false
    private var countdownActive = false
    private val countdownRunnables = mutableListOf<Runnable>()
    @Volatile private var overlayPaused = false
    private var talkPulseTicks = 0
    private var talkMouthOpen = false

    private val blinkRestoreRunnable = Runnable {
        if (!shutterBusy && !shutterFrozen && talkPulseTicks <= 0 && !tempExprActive) {
            loadAvatarBitmap(activePose)
        }
    }

    private val tempExprRestoreRunnable = Runnable {
        tempExprActive = false
        if (!shutterBusy && !shutterFrozen && talkPulseTicks <= 0) {
            loadAvatarBitmap(activePose, smoothFade = true)
        }
    }

    private val blinkRunnable = object : Runnable {
        override fun run() {
            val nextDelay = 3200L + (Math.random() * 2600.0).toLong()
            if (autoSwayOn && !shutterBusy && !shutterFrozen && talkPulseTicks <= 0 && !tempExprActive && activePose == "idle") {
                val blinkBmp = decodeStateBitmap("blink")
                if (blinkBmp != null) {
                    avatarImage.setImageBitmap(blinkBmp)
                    mainHandler.removeCallbacks(blinkRestoreRunnable)
                    mainHandler.postDelayed(blinkRestoreRunnable, 115L)
                }
            }
            mainHandler.postDelayed(this, nextDelay)
        }
    }

    private val talkPulseRunnable = object : Runnable {
        override fun run() {
            if (shutterBusy || shutterFrozen || talkPulseTicks <= 0) {
                talkPulseTicks = 0
                talkMouthOpen = false
                if (!shutterBusy) loadAvatarBitmap(activePose)
                return
            }
            talkPulseTicks--
            talkMouthOpen = !talkMouthOpen
            if (activePose == "idle") {
                val bmp = if (talkMouthOpen) decodeStateBitmap("talk") else decodeStateBitmap("idle")
                if (bmp != null) avatarImage.setImageBitmap(bmp)
            }
            mainHandler.postDelayed(this, 145L)
        }
    }

    private val hideReviewPillRunnable = Runnable {
        if (::photoReviewBtn.isInitialized) photoReviewBtn.visibility = View.GONE
        lastSavedReviewJpeg = null
    }

    private val hideBubbleRunnable = Runnable {
        if (::bubbleView.isInitialized && bubbleView.visibility == View.VISIBLE) {
            bubbleView.animate().cancel()
            bubbleView.animate().alpha(0f).setDuration(220L).withEndAction {
                bubbleView.visibility = View.GONE
                bubbleView.alpha = 1f
            }.start()
        }
    }

    private fun hideBubbleImmediate() {
        mainHandler.removeCallbacks(hideBubbleRunnable)
        if (::bubbleView.isInitialized) {
            bubbleView.animate().cancel()
            bubbleView.visibility = View.GONE
            bubbleView.alpha = 1f
        }
    }

    private fun showBubble(msg: String, durationMs: Long = 4500L) {
        val text = msg.trim()
        if (text.isEmpty() || !::bubbleView.isInitialized) return
        mainHandler.removeCallbacks(hideBubbleRunnable)
        bubbleView.animate().cancel()
        bubbleView.text = text
        bubbleView.alpha = 1f
        bubbleView.visibility = View.VISIBLE
        if (durationMs > 0L) {
            mainHandler.postDelayed(hideBubbleRunnable, durationMs)
        }
    }

    private val autoPoseRunnable = object : Runnable {
        override fun run() {
            val delayMs = 7800L + (Math.random() * 3200.0).toLong()
            if (autoSwayOn && !shutterBusy && !shutterFrozen && System.currentTimeMillis() > manualPoseLockUntil) {
                val presetPool = when (activeFraming) {
                    FramingMode.REAR_PORTRAIT, FramingMode.CHEEK_CUDDLE -> listOf("cheek", "happy")
                    FramingMode.REAR_DESK_SIT -> listOf("idle")
                    FramingMode.SELFIE_SIDE -> listOf("happy", "cheek", "idle")
                    FramingMode.PEEK -> listOf("peek", "happy")
                    FramingMode.REAR_CHECKIN -> listOf("happy", "idle", "cheek")
                    FramingMode.SHOULDER_CHIBI -> listOf("happy", "idle")
                }.filter { p -> PhoneService.arAvatarStateFile(this@ArCompanionActivity, p).exists() }
                val pool = if (presetPool.size >= 2) presetPool else {
                    PhoneService.cachedArAvatarStates(this@ArCompanionActivity)
                        .filter { it != "blink" && it != "talk" }
                }
                if (pool.size >= 2) {
                    val next = pool.filter { it != activePose }.randomOrNull()
                    if (next != null) {
                        activePose = next
                        loadAvatarBitmap(next, smoothFade = true)
                        rebuildPoseChips()
                    }
                }
            }
            mainHandler.postDelayed(this, delayMs)
        }
    }

    private val pollRunnable = object : Runnable {
        override fun run() {
            refreshStateFromService()
            mainHandler.postDelayed(this, 150L)
        }
    }

    private val resetAfRunnable = Runnable { resumeContinuousAf() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        savedInstanceState?.getString("pending_native_photo_uri")?.takeIf { it.isNotEmpty() }?.let {
            pendingNativePhotoUri = Uri.parse(it)
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        themeAccentColor = PhoneTheme.palette(this).accent
        PhoneService.loadCachedArAvatarMeta(this)

        rootStage = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#0B0D14"))
            clipChildren = false
            clipToPadding = false
        }

        textureView = TextureView(this).apply {
            layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)
            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                    openCamera(surface)
                }
                override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
                    configurePreviewTransform(width, height)
                }
                override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                    closeCameraSync()
                    return true
                }
                override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {}
            }
        }
        rootStage.addView(textureView)

        frozenBgView = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(Color.parseColor("#0B0D14"))
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)
        }
        rootStage.addView(frozenBgView)

        horizonGuide = View(this).apply {
            setBackgroundColor(Color.argb(48, 245, 223, 192))
            visibility = View.VISIBLE
        }
        rootStage.addView(horizonGuide, FrameLayout.LayoutParams(MATCH_PARENT, dp(1), Gravity.CENTER_VERTICAL))

        focusRingView = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.TRANSPARENT)
                setStroke(dp(2), Color.parseColor("#F5DFC0"))
            }
            visibility = View.GONE
            alpha = 0f
        }
        rootStage.addView(focusRingView, FrameLayout.LayoutParams(dp(64), dp(64), Gravity.TOP or Gravity.START))

        avatarAnchor = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            clipChildren = false
            clipToPadding = false
            layoutParams = FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER)
        }

        avatarImage = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = LinearLayout.LayoutParams(dp(320), dp(420))
        }
        avatarAnchor.addView(avatarImage)

        groundShadow = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                gradientType = GradientDrawable.RADIAL_GRADIENT
                colors = intArrayOf(Color.argb(170, 0, 0, 0), Color.argb(72, 0, 0, 0), Color.TRANSPARENT)
                gradientRadius = dp(86).toFloat()
            }
        }
        avatarAnchor.addView(groundShadow, LinearLayout.LayoutParams(dp(172), dp(24)).apply { topMargin = -dp(14) })
        rootStage.addView(avatarAnchor)

        deskEdgeOverlay = View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    Color.TRANSPARENT,
                    Color.argb(110, 14, 15, 20),
                    Color.argb(215, 11, 13, 18),
                ),
            )
            visibility = View.GONE
            isClickable = false
            isFocusable = false
        }
        rootStage.addView(deskEdgeOverlay, FrameLayout.LayoutParams(MATCH_PARENT, dp(168), Gravity.BOTTOM))

        ambientPropOverlay = AmbientPropOverlayView(this).apply {
            isClickable = false
            isFocusable = false
        }
        rootStage.addView(ambientPropOverlay, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        bubbleView = TextView(this).apply {
            text = ""
            setTextColor(Color.parseColor("#F5F2EA"))
            textSize = 12.5f
            maxWidth = dp(290)
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = roundRect(Color.argb(215, 18, 20, 28), accentAlpha(135), dp(16))
            visibility = View.GONE
            setOnClickListener { hideBubbleImmediate() }
        }
        rootStage.addView(
            bubbleView,
            FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
                topMargin = dp(126)
            },
        )

        countdownView = TextView(this).apply {
            textSize = 72f
            setTextColor(Color.parseColor("#FFF4DE"))
            setShadowLayer(18f, 0f, 4f, Color.BLACK)
            gravity = Gravity.CENTER
            visibility = View.GONE
        }
        rootStage.addView(countdownView, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER))

        topWrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(36), dp(12), dp(6))
        }
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        topBar.addView(pillButton("返回", icon = UiIcons.Kind.ARROW_LEFT) { finish() }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dp(6) })

        statusPill = TextView(this).apply {
            text = "AR 就绪"
            setTextColor(Color.parseColor("#F5F2EA"))
            textSize = 11.5f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = roundRect(Color.argb(185, 16, 18, 26), Color.argb(65, 255, 255, 255), dp(99))
        }
        topBar.addView(statusPill, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })

        flipBtn = pillButton("翻转", icon = UiIcons.Kind.REFRESH, gold = true) { toggleCameraFacing() }
        topBar.addView(flipBtn, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dp(6) })

        toolsToggleBtn = pillButton("工具", icon = UiIcons.Kind.SETTINGS) {
            toolsDrawerOpen = !toolsDrawerOpen
            toolsDrawer.visibility = if (toolsDrawerOpen) View.VISIBLE else View.GONE
            toolsToggleBtn.text = if (toolsDrawerOpen) "收起" else "工具"
            applyPillStyle(
                toolsToggleBtn,
                if (toolsDrawerOpen) UiIcons.Kind.CLOSE else UiIcons.Kind.SETTINGS,
                gold = toolsDrawerOpen,
            )
            applyOrientationUiLayout()
        }
        topBar.addView(toolsToggleBtn, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        topWrap.addView(topBar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(6) })

        toolsDrawer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = roundRect(Color.argb(218, 15, 17, 24), accentAlpha(95), dp(16))
        }
        val modeScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        modeChipRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        modeScroll.addView(modeChipRow)
        toolsDrawer.addView(modeScroll, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(7) })

        val secScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val secRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        orientBtn = pillButton("横拍", icon = UiIcons.Kind.SCREEN_ROTATE) { toggleScreenOrientation() }
        secRow.addView(orientBtn, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dp(6) })
        mirrorBtn = pillButton("镜像", icon = UiIcons.Kind.FLIP_H) {
            mirrorAvatar = !mirrorAvatar
            applyPillStyle(mirrorBtn, UiIcons.Kind.FLIP_H, gold = mirrorAvatar)
            applyAnchorTransform()
            toast(if (mirrorAvatar) "角色已水平镜像" else "已恢复原朝向")
        }
        secRow.addView(mirrorBtn, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dp(6) })
        secRow.addView(pillButton("3秒合影", icon = UiIcons.Kind.TIMER) {
            toolsDrawerOpen = false
            toolsDrawer.visibility = View.GONE
            toolsToggleBtn.text = "工具"
            applyPillStyle(toolsToggleBtn, UiIcons.Kind.SETTINGS, gold = false)
            startCountdownPhoto()
        }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dp(6) })
        liveSceneToggleBtn = pillButton("聊带底图：开", icon = UiIcons.Kind.EYE, gold = true) {
            attachLiveSceneOn = !attachLiveSceneOn
            updateLiveSceneToggleUi()
            toast(if (attachLiveSceneOn) "发消息时将自动附带当前实景底图让她直接看见" else "已切回纯文字聊天（不附带实景底图）")
        }
        secRow.addView(liveSceneToggleBtn, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dp(6) })
        secRow.addView(pillButton("同步姿势", icon = UiIcons.Kind.REFRESH) {
            val ok = PhoneService.requestArAvatarSync(this, force = true)
            toast(if (ok) "正在同步桌宠姿势…" else "尚未连上电脑大脑")
        }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        secScroll.addView(secRow)
        toolsDrawer.addView(secScroll, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        topWrap.addView(toolsDrawer, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        rootStage.addView(topWrap, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.TOP))

        bottomPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(6), dp(12), dp(16))
        }

        val poseScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        poseChipRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        poseScroll.addView(poseChipRow)
        bottomPanel.addView(poseScroll, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(8) })

        photoReviewBtn = pillButton("让她看看刚拍的这张", icon = UiIcons.Kind.CHAT, gold = true) {
            sendLastCompositeForReview()
        }.apply { visibility = View.GONE }
        bottomPanel.addView(
            photoReviewBtn,
            LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(8)
            },
        )

        val shutterRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        shutterRow.addView(
            pillButton("选图", icon = UiIcons.Kind.IMAGE) { pickGalleryPhotoLauncher.launch("image/*") },
            LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dp(10) },
        )
        shutterMainBtn = TextView(this).apply {
            text = "拍照留念"
            textSize = 13.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#18120B"))
            gravity = Gravity.CENTER
            compoundDrawablePadding = dp(6)
            setCompoundDrawablesRelativeWithIntrinsicBounds(
                UiIcons.drawable(UiIcons.Kind.CAMERA, Color.parseColor("#18120B"), dp(15), 1.9f, resources.displayMetrics.density),
                null,
                null,
                null,
            )
            setPadding(dp(20), dp(10), dp(22), dp(10))
            background = roundRect(themeAccentColor, Color.argb(210, 255, 240, 212), dp(99))
            setOnClickListener { takeCompositePhoto(sendToBrain = false) }
        }
        shutterRow.addView(shutterMainBtn, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dp(10) })
        shutterRow.addView(
            pillButton("原厂", icon = UiIcons.Kind.APERTURE) { launchNativeCameraForAr() },
            LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT),
        )
        exitFrozenBtn = pillButton("回实景", icon = UiIcons.Kind.ARROW_LEFT) { exitFrozenPhotoMode() }.apply { visibility = View.GONE }
        shutterRow.addView(exitFrozenBtn, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(8) })
        bottomPanel.addView(shutterRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(10) })

        val chatRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(4), dp(6), dp(4))
            background = roundRect(Color.argb(225, 16, 18, 26), Color.argb(85, 255, 255, 255), dp(99))
        }
        voiceTalkBtn = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(8), dp(8), dp(8), dp(8))
            setImageDrawable(UiIcons.drawable(UiIcons.Kind.MIC, Color.parseColor("#F5F2EA"), dp(17), 1.85f, resources.displayMetrics.density))
            background = roundRect(Color.argb(185, 28, 31, 40), accentAlpha(110), dp(99))
            setOnClickListener { toggleArVoiceTalk() }
        }
        chatRow.addView(voiceTalkBtn, LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(6) })
        chatInput = EditText(this).apply {
            hint = "直接和她说（自动带当前实景底图）…"
            setHintTextColor(Color.parseColor("#9B968D"))
            setTextColor(Color.parseColor("#F5F2EA"))
            textSize = 13.5f
            background = null
            setSingleLine(true)
            imeOptions = EditorInfo.IME_ACTION_SEND
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEND) { sendChat(); true } else false
            }
        }
        chatRow.addView(chatInput, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        val sendBtn = Button(this).apply {
            text = "发送"
            textSize = 13f
            setTextColor(Color.parseColor("#1A130B"))
            background = roundRect(themeAccentColor, Color.TRANSPARENT, dp(99))
            setPadding(dp(15), dp(6), dp(15), dp(6))
            minHeight = 0; minimumHeight = 0
            setOnClickListener { sendChat() }
        }
        chatRow.addView(sendBtn, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        bottomPanel.addView(chatRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        rootStage.addView(bottomPanel, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))

        setContentView(rootStage)
        applyOrientationUiLayout()
        rebuildModeChips()
        rebuildPoseChips()
        setupGestures(rootStage)
        startBreathing()
        loadAvatarBitmap(activePose)
        applyFramingPreset(FramingMode.REAR_PORTRAIT, resetUserDrag = true)
        rootStage.post {
            applyOrientationUiLayout()
            applyFramingPreset(activeFraming, resetUserDrag = true)
        }
        PhoneService.requestArAvatarSync(this, force = false)
    }

    private fun isLandscapeUi(): Boolean {
        val w = rootStage.width
        val h = rootStage.height
        return if (w > 0 && h > 0) w > h else resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    }

    @Suppress("DEPRECATION")
    private fun currentDisplayRotation(): Int {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) display?.rotation ?: Surface.ROTATION_0
            else windowManager.defaultDisplay.rotation
        } catch (_: Throwable) {
            Surface.ROTATION_0
        }
    }

    private fun toggleScreenOrientation() {
        val goLandscape = !isLandscapeUi()
        requestedOrientation = if (goLandscape) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        }
        toast(if (goLandscape) "已切换横向宽屏拍照（横持手机即可自由出片）" else "已切回竖向拍照")
    }

    private fun applyOrientationUiLayout() {
        val land = isLandscapeUi()
        orientBtn.text = if (land) "竖拍" else "横拍"
        applyPillStyle(orientBtn, UiIcons.Kind.SCREEN_ROTATE, gold = land)
        topWrap.setPadding(dp(12), dp(if (land) 10 else 36), dp(12), dp(4))
        bottomPanel.setPadding(dp(12), dp(4), dp(12), dp(if (land) 8 else 16))
        (bubbleView.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
            val topExtra = if (toolsDrawerOpen) dp(92) else 0
            lp.topMargin = dp(if (land) 62 else 90) + topExtra
            bubbleView.layoutParams = lp
        }
        bubbleView.maxWidth = dp(if (land) 420 else 290)
        val stageH = rootStage.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
        val targetH = if (land) (stageH * 0.78f).toInt().coerceIn(dp(180), dp(360)) else dp(420)
        val targetW = if (land) (targetH * 0.76f).toInt() else dp(320)
        (avatarImage.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
            if (lp.width != targetW || lp.height != targetH) {
                lp.width = targetW
                lp.height = targetH
                avatarImage.layoutParams = lp
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        rootStage.post {
            applyOrientationUiLayout()
            configurePreviewTransform(textureView.width, textureView.height)
            applyFramingPreset(activeFraming, resetUserDrag = !userDragged)
        }
    }

    private fun isRearMode(m: FramingMode): Boolean =
        m == FramingMode.REAR_PORTRAIT || m == FramingMode.REAR_DESK_SIT || m == FramingMode.REAR_CHECKIN

    private fun rebuildModeChips() {
        modeChipRow.removeAllViews()
        for (m in FramingMode.values()) {
            val active = activeFraming == m
            val chip = pillButton(m.label, icon = m.icon, gold = active) {
                val wantRear = isRearMode(m)
                if (!wantRear && !useFrontCamera) {
                    useFrontCamera = true
                    reopenCamera()
                } else if (wantRear && useFrontCamera) {
                    useFrontCamera = false
                    reopenCamera()
                }
                applyFramingPreset(m, resetUserDrag = true)
            }
            modeChipRow.addView(chip, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dp(6) })
        }
        occlusionBtn = if (activeFraming == FramingMode.REAR_PORTRAIT || activeFraming == FramingMode.REAR_DESK_SIT) {
            pillButton(
                if (portraitBokehOn) "景深虚化：开" else "景深虚化：关",
                icon = UiIcons.Kind.APERTURE,
                gold = portraitBokehOn,
            ) {
                portraitBokehOn = !portraitBokehOn
                rebuildModeChips()
                toast(if (portraitBokehOn) "出片时将自动叠加柔和人像景深虚化" else "已关闭背景虚化，保留全清晰背景")
            }
        } else {
            pillButton(
                if (occlusionOn) "真人遮挡：开" else "真人遮挡：关",
                icon = UiIcons.Kind.USER,
                gold = occlusionOn,
            ) {
                occlusionOn = !occlusionOn
                rebuildModeChips()
                toast(if (occlusionOn) "前置合影拍照将自动抠出你的头肩压在前景" else "已关闭真人前景遮挡")
            }
        }
        modeChipRow.addView(occlusionBtn, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dp(6) })
        modeChipRow.addView(pillButton("氛围·${activePropMode.label}", icon = UiIcons.Kind.UMBRELLA, gold = activePropMode != AmbientPropMode.OFF) {
            val all = AmbientPropMode.values()
            activePropMode = all[(activePropMode.ordinal + 1) % all.size]
            ambientPropOverlay.invalidate()
            rebuildModeChips()
            toast("场景氛围挂件：${activePropMode.label}")
        }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dp(6) })
        modeChipRow.addView(pillButton(activeColorStyle.label, icon = UiIcons.Kind.PALETTE, gold = activeColorStyle == ColorStyle.OEM_NATIVE) {
            val all = ColorStyle.values()
            activeColorStyle = all[(activeColorStyle.ordinal + 1) % all.size]
            rebuildModeChips()
            toast(activeColorStyle.desc)
        }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        flipBtn.text = if (useFrontCamera) "后置" else "自拍"
        applyPillStyle(flipBtn, UiIcons.Kind.REFRESH, gold = true)
    }

    private fun rebuildPoseChips() {
        poseChipRow.removeAllViews()
        val isDesk = activeFraming == FramingMode.REAR_DESK_SIT
        poseChipRow.addView(pillButton("桌面对坐", icon = UiIcons.Kind.COFFEE, gold = isDesk) {
            if (isDesk) {
                applyFramingPreset(FramingMode.REAR_PORTRAIT, resetUserDrag = true)
            } else {
                if (useFrontCamera) {
                    useFrontCamera = false
                    reopenCamera()
                }
                applyFramingPreset(FramingMode.REAR_DESK_SIT, resetUserDrag = true)
            }
        }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dp(6) })

        if (!useFrontCamera) {
            poseChipRow.addView(pillButton(if (worldLockOn) "空间钉住：开" else "空间钉住", icon = UiIcons.Kind.PIN, gold = worldLockOn) {
                worldLockOn = !worldLockOn
                resetWorldAnchor()
                rebuildPoseChips()
                toast(if (worldLockOn) "已固定当前位置，转动镜头角色留在原地" else "已切换为跟随镜头")
            }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dp(6) })
        }

        val poseLabels = mapOf(
            "idle" to "常态",
            "default" to "常态",
            "neutral" to "常态",
            "happy" to "开心",
            "cheek" to "贴脸",
            "peek" to "探头",
            "shy" to "害羞",
            "think" to "思考",
            "sleep" to "犯困",
            "wave" to "招手",
        )
        val availableStates = (PhoneService.arAvatarStates + PhoneService.cachedArAvatarStates(this))
            .map { it.lowercase(Locale.US).trim() }
            .filter { it.isNotEmpty() && it != "blink" && it != "talk" }
            .distinct()
        val poseKeys = if (availableStates.isNotEmpty()) availableStates.take(6) else listOf("idle", "happy", "cheek", "peek")
        val poses = poseKeys.map { k -> k to (poseLabels[k] ?: k) }
        for ((key, label) in poses) {
            val chip = pillButton(label, icon = UiIcons.Kind.SMILE, gold = activePose == key) {
                activePose = key
                tempExprActive = false
                manualPoseLockUntil = System.currentTimeMillis() + 25_000L
                loadAvatarBitmap(key, smoothFade = true)
                bounceAvatar()
                rebuildPoseChips()
            }
            poseChipRow.addView(chip, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dp(6) })
        }
        poseChipRow.addView(pillButton(if (autoSwayOn) "悠摆：开" else "悠摆：关", icon = UiIcons.Kind.SPARKLES, gold = autoSwayOn) {
            autoSwayOn = !autoSwayOn
            if (!autoSwayOn) {
                idleSwayDeg = 0f
                idleBreathScale = 1.0f
                applyAnchorTransform()
            }
            rebuildPoseChips()
            toast(if (autoSwayOn) "已开启自然悠摆与自动眨眼（拍照时自动定格）" else "已暂停悠摆，固定当前姿态")
        }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dp(6) })
        poseChipRow.addView(pillButton(if (PhoneService.companionOn) "一直听：开" else "一直听", icon = UiIcons.Kind.HEADPHONES, gold = PhoneService.companionOn) {
            toggleArAlwaysListen()
        }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dp(6) })
        poseChipRow.addView(pillButton(if (worldLockOn) "定在对面" else "重置位置", icon = UiIcons.Kind.TARGET) {
            resetWorldAnchor()
            applyFramingPreset(activeFraming, resetUserDrag = true)
            toast(if (worldLockOn) "已把她重新锚定在镜头正前方～" else "已重置构图位置")
        }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
    }

    private fun ensureMicPerm(action: String): Boolean {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) return true
        pendingVoicePermAction = action
        recordAudioPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
        return false
    }

    private fun toggleArVoiceTalk() {
        if (PhoneService.privacy) {
            toast("隐私模式已开启，语音输入已暂停")
            return
        }
        if (PhoneService.talkOn) {
            PhoneService.start(this, PhoneService.ACTION_TALK_OFF)
            toast("已结束语音对话")
            return
        }
        if (!ensureMicPerm("talk")) return
        PhoneService.start(this, PhoneService.ACTION_TALK_ON)
        showBubble("我在听呢，直接说就好～", 3200L)
        bounceAvatar()
    }

    private fun toggleArAlwaysListen() {
        if (PhoneService.privacy) {
            toast("隐私模式已开启，一直听已暂停")
            return
        }
        if (PhoneService.companionOn) {
            PhoneService.start(this, PhoneService.ACTION_COMPANION_OFF)
            toast("已关闭一直听")
            return
        }
        if (!ensureMicPerm("companion")) return
        PhoneService.start(this, PhoneService.ACTION_COMPANION_ON)
        showBubble("已开启一直听，边逛边随时和我说话～", 3200L)
        bounceAvatar()
    }

    private fun startTalkLipSync(replyLen: Int) {
        if (shutterBusy || shutterFrozen) return
        if (decodeStateBitmap("talk") == null) return
        talkPulseTicks = (replyLen / 2).coerceIn(6, 22)
        talkMouthOpen = false
        mainHandler.removeCallbacks(blinkRestoreRunnable)
        mainHandler.removeCallbacks(talkPulseRunnable)
        mainHandler.post(talkPulseRunnable)
    }

    private fun sendLastCompositeForReview() {
        val bytes = lastSavedReviewJpeg ?: return
        mainHandler.removeCallbacks(hideReviewPillRunnable)
        photoReviewBtn.visibility = View.GONE
        lastSavedReviewJpeg = null
        if (PhoneService.privacy) {
            toast("隐私模式已开启，暂不发给大脑")
            return
        }
        showBubble("我仔细看看刚拍好的这张合照…", 4000L)
        bounceAvatar()
        if (!PhoneService.sendChatTextWithImage("刚拍了这张合照，觉得怎么样？", bytes, "AR合影成片")) {
            toast("当前未连上电脑大脑")
        }
    }

    private fun toggleCameraFacing() {
        useFrontCamera = !useFrontCamera
        val isChibi = PhoneService.arAvatarBodyForm == "chibi"
        val nextMode = if (useFrontCamera) {
            if (isChibi) FramingMode.SHOULDER_CHIBI else FramingMode.SELFIE_SIDE
        } else {
            FramingMode.REAR_PORTRAIT
        }
        reopenCamera()
        applyFramingPreset(nextMode, resetUserDrag = true)
    }

    private fun renderedBaseHeightPx(): Float {
        val boxW = avatarImage.width.takeIf { it > 0 }?.toFloat() ?: dp(320).toFloat()
        val boxH = avatarImage.height.takeIf { it > 0 }?.toFloat() ?: dp(420).toFloat()
        val bmp = currentAvatarBitmap ?: return boxH * 0.85f
        val fit = minOf(boxW / bmp.width.coerceAtLeast(1), boxH / bmp.height.coerceAtLeast(1))
        return (bmp.height * fit).coerceAtLeast(dp(120).toFloat())
    }

    private fun currentPivotYFraction(): Float {
        val isChibi = PhoneService.arAvatarBodyForm == "chibi" || activeFraming == FramingMode.SHOULDER_CHIBI
        if (isChibi) return 0.5f
        return when (activeFraming) {
            FramingMode.REAR_CHECKIN -> 0.88f
            FramingMode.REAR_PORTRAIT, FramingMode.REAR_DESK_SIT, FramingMode.SELFIE_SIDE, FramingMode.CHEEK_CUDDLE, FramingMode.PEEK -> 0.145f
            FramingMode.SHOULDER_CHIBI -> 0.5f
        }
    }

    private fun scaleForTargetHeadPx(targetHeadPx: Float): Float {
        val baseH = renderedBaseHeightPx()
        val isChibi = PhoneService.arAvatarBodyForm == "chibi" || activeFraming == FramingMode.SHOULDER_CHIBI
        val headFrac = if (isChibi) 0.52f else 0.135f
        val headBasePx = (baseH * headFrac).coerceAtLeast(18f)
        return (targetHeadPx / headBasePx).coerceIn(0.45f, 4.8f)
    }

    private fun setHeadScreenPosition(headScreenX: Float, headScreenY: Float) {
        val stageW = (rootStage.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels).toFloat()
        val stageH = (rootStage.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels).toFloat()
        val boxH = (avatarImage.height.takeIf { it > 0 } ?: dp(420)).toFloat()
        val pivotFrac = currentPivotYFraction()
        val defaultPivotY = stageH * 0.5f - boxH * (0.5f - pivotFrac)
        anchorOffsetX = headScreenX - stageW * 0.5f
        anchorOffsetY = headScreenY - defaultPivotY
    }

    private fun applyFramingPreset(mode: FramingMode, resetUserDrag: Boolean) {
        activeFraming = mode
        if (resetUserDrag) {
            userDragged = false
            parallaxX = 0f
            parallaxY = 0f
        }
        val w = (rootStage.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels).toFloat()
        val h = (rootStage.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels).toFloat()
        val land = w > h
        val shortSide = minOf(w, h)
        val baseH = renderedBaseHeightPx()

        hideBubbleImmediate()
        when (mode) {
            FramingMode.REAR_PORTRAIT -> {
                groundShadow.visibility = View.GONE
                horizonGuide.visibility = View.GONE
                deskEdgeOverlay.visibility = View.GONE
                worldLockOn = false
                resetWorldAnchor()
                poseTiltDeg = -3f
                manualScale = ((h * (if (land) 1.28f else 1.06f)) / baseH).coerceIn(1.20f, 4.2f)
                autoPerspectiveScale = 1.0f
                setHeadScreenPosition(w * (if (land) 0.68f else 0.62f), h * (if (land) 0.43f else 0.49f))
                activePose = "cheek"
            }
            FramingMode.REAR_DESK_SIT -> {
                groundShadow.visibility = View.GONE
                horizonGuide.visibility = View.GONE
                deskEdgeOverlay.visibility = View.VISIBLE
                worldLockOn = true
                resetWorldAnchor()
                poseTiltDeg = 0f
                manualScale = ((h * (if (land) 1.18f else 0.94f)) / baseH).coerceIn(1.05f, 3.6f)
                autoPerspectiveScale = 1.0f
                setHeadScreenPosition(w * 0.50f, h * (if (land) 0.34f else 0.37f))
                activePose = "idle"
            }
            FramingMode.REAR_CHECKIN -> {
                groundShadow.visibility = View.VISIBLE
                horizonGuide.visibility = View.VISIBLE
                deskEdgeOverlay.visibility = View.GONE
                worldLockOn = true
                resetWorldAnchor()
                poseTiltDeg = 0f
                manualScale = ((h * (if (land) 0.64f else 0.48f)) / baseH).coerceIn(0.75f, 2.2f)
                autoPerspectiveScale = 1.0f
                anchorOffsetX = w * (if (land) 0.14f else 0.04f)
                anchorOffsetY = h * (if (land) 0.06f else 0.09f)
                activePose = "happy"
            }
            FramingMode.SELFIE_SIDE -> {
                groundShadow.visibility = View.GONE
                horizonGuide.visibility = View.GONE
                deskEdgeOverlay.visibility = View.GONE
                worldLockOn = false
                resetWorldAnchor()
                poseTiltDeg = -4f
                manualScale = scaleForTargetHeadPx(shortSide * (if (land) 0.30f else 0.26f))
                autoPerspectiveScale = 1.0f
                setHeadScreenPosition(w * (if (land) 0.67f else 0.72f), h * (if (land) 0.40f else 0.44f))
                activePose = "happy"
            }
            FramingMode.CHEEK_CUDDLE -> {
                groundShadow.visibility = View.GONE
                horizonGuide.visibility = View.GONE
                deskEdgeOverlay.visibility = View.GONE
                worldLockOn = false
                resetWorldAnchor()
                poseTiltDeg = -10f
                manualScale = scaleForTargetHeadPx(shortSide * (if (land) 0.34f else 0.29f))
                autoPerspectiveScale = 1.0f
                setHeadScreenPosition(w * (if (land) 0.64f else 0.68f), h * (if (land) 0.39f else 0.43f))
                activePose = "cheek"
            }
            FramingMode.PEEK -> {
                groundShadow.visibility = View.GONE
                horizonGuide.visibility = View.GONE
                deskEdgeOverlay.visibility = View.GONE
                worldLockOn = false
                resetWorldAnchor()
                poseTiltDeg = -14f
                manualScale = scaleForTargetHeadPx(shortSide * (if (land) 0.28f else 0.25f))
                autoPerspectiveScale = 1.0f
                setHeadScreenPosition(w * (if (land) 0.84f else 0.80f), h * (if (land) 0.50f else 0.56f))
                activePose = "peek"
            }
            FramingMode.SHOULDER_CHIBI -> {
                groundShadow.visibility = View.GONE
                horizonGuide.visibility = View.GONE
                deskEdgeOverlay.visibility = View.GONE
                worldLockOn = false
                resetWorldAnchor()
                poseTiltDeg = -6f
                manualScale = 0.65f
                autoPerspectiveScale = 1.0f
                anchorOffsetX = w * 0.24f
                anchorOffsetY = h * 0.14f
                activePose = "happy"
            }
        }
        loadAvatarBitmap(activePose)
        rebuildModeChips()
        rebuildPoseChips()
        applyAnchorTransform()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        pendingNativePhotoUri?.toString()?.let { outState.putString("pending_native_photo_uri", it) }
    }

    override fun onResume() {
        super.onResume()
        overlayPaused = false
        breatheAnim?.resume()
        swayAnim?.resume()
        ambientPropOverlay.invalidate()
        startCamThread()
        if (textureView.isAvailable) openCamera(textureView.surfaceTexture!!)
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val gameRot = sensorManager?.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
            ?: sensorManager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        hasGameRotSensor = gameRot != null
        gameRot?.let {
            sensorManager?.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
        }
        sensorManager?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)?.let {
            sensorManager?.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
        }
        sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let {
            sensorManager?.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
        }
        mainHandler.post(pollRunnable)
        mainHandler.removeCallbacks(autoPoseRunnable)
        mainHandler.postDelayed(autoPoseRunnable, 7500L)
        mainHandler.removeCallbacks(blinkRunnable)
        mainHandler.postDelayed(blinkRunnable, 3400L)
    }

    override fun onPause() {
        super.onPause()
        overlayPaused = true
        breatheAnim?.pause()
        swayAnim?.pause()
        countdownActive = false
        countdownRunnables.forEach { mainHandler.removeCallbacks(it) }
        countdownRunnables.clear()
        if (::countdownView.isInitialized) countdownView.visibility = View.GONE
        mainHandler.removeCallbacks(pollRunnable)
        mainHandler.removeCallbacks(autoPoseRunnable)
        mainHandler.removeCallbacks(blinkRunnable)
        mainHandler.removeCallbacks(blinkRestoreRunnable)
        mainHandler.removeCallbacks(tempExprRestoreRunnable)
        mainHandler.removeCallbacks(talkPulseRunnable)
        mainHandler.removeCallbacks(hideReviewPillRunnable)
        mainHandler.removeCallbacks(hideBubbleRunnable)
        mainHandler.removeCallbacks(resetAfRunnable)
        shakeWobbleAnim?.cancel()
        sensorManager?.unregisterListener(this)
        closeCameraSync()
        stopCamThread()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        countdownRunnables.clear()
        breatheAnim?.cancel()
        swayAnim?.cancel()
        shakeWobbleAnim?.cancel()
        closeCameraSync()
        stopCamThread()
        poseBitmapCache.clear()
        currentAvatarBitmap = null
        frozenPhotoBitmap = null
        super.onDestroy()
    }

    private fun launchNativeCameraForAr() {
        try {
            val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "Partita_NativeTmp_$ts.jpg")
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Partita")
                }
            }
            val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            if (uri == null) {
                toast("无法创建原厂相机暂存文件")
                return
            }
            pendingNativePhotoUri = uri
            nativeCameraLauncher.launch(uri)
        } catch (_: Throwable) {
            toast("未能拉起系统原厂相机")
        }
    }

    private fun loadFrozenPhotoFromUri(uri: Uri, deleteTempAfter: Boolean) {
        toast("正在载入原厂高清原图…")
        Thread({
            val bmp = try {
                val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                if (deleteTempAfter) {
                    try { contentResolver.delete(uri, null, null) } catch (_: Throwable) {}
                }
                if (bytes == null || bytes.isEmpty()) null else {
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                    val longRaw = maxOf(bounds.outWidth, bounds.outHeight)
                    var sample = 1
                    while (longRaw / sample > 4600) sample *= 2
                    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                    val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                    if (decoded == null) null else {
                        val exifOrient = try {
                            ExifInterface(ByteArrayInputStream(bytes)).getAttributeInt(
                                ExifInterface.TAG_ORIENTATION,
                                ExifInterface.ORIENTATION_NORMAL,
                            )
                        } catch (_: Throwable) {
                            ExifInterface.ORIENTATION_NORMAL
                        }
                        val rot = when (exifOrient) {
                            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                            else -> 0f
                        }
                        if (rot != 0f) {
                            val m = Matrix().apply { postRotate(rot) }
                            Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, m, true).also {
                                if (it !== decoded) decoded.recycle()
                            }
                        } else decoded
                    }
                }
            } catch (_: Throwable) {
                null
            }
            mainHandler.post {
                if (isDestroyed || isFinishing) {
                    bmp?.let { if (!it.isRecycled) it.recycle() }
                    return@post
                }
                if (bmp == null) {
                    toast("读取原图失败")
                    return@post
                }
                val old = frozenPhotoBitmap
                frozenPhotoBitmap = bmp
                frozenBgView.setImageBitmap(bmp)
                frozenBgView.visibility = View.VISIBLE
                old?.let { if (!it.isRecycled) it.recycle() }
                shutterMainBtn.text = "保存原厂合图"
                shutterMainBtn.setCompoundDrawablesRelativeWithIntrinsicBounds(
                    UiIcons.drawable(UiIcons.Kind.CHECK_CIRCLE, Color.parseColor("#18120B"), dp(15), 1.9f, resources.displayMetrics.density),
                    null, null, null,
                )
                exitFrozenBtn.visibility = View.VISIBLE
                toast("已载入原厂原图（${bmp.width}×${bmp.height}），调好后点「保存原厂合图」")
            }
        }, "ar-load-native-photo").start()
    }

    private fun exitFrozenPhotoMode() {
        val old = frozenPhotoBitmap
        frozenPhotoBitmap = null
        frozenBgView.setImageDrawable(null)
        frozenBgView.visibility = View.GONE
        old?.let { if (!it.isRecycled) it.recycle() }
        shutterMainBtn.text = "拍照留念"
        shutterMainBtn.setCompoundDrawablesRelativeWithIntrinsicBounds(
            UiIcons.drawable(UiIcons.Kind.CAMERA, Color.parseColor("#18120B"), dp(15), 1.9f, resources.displayMetrics.density),
            null, null, null,
        )
        exitFrozenBtn.visibility = View.GONE
        resetWorldAnchor()
        toast("已回到实时 AR 取景")
    }

    private fun setupGestures(stage: View) {
        val scaleDetector = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                userDragged = true
                manualPoseLockUntil = System.currentTimeMillis() + 25_000L
                manualScale = (manualScale * detector.scaleFactor).coerceIn(0.38f, 5.2f)
                applyAnchorTransform()
                return true
            }
        })
        var activePointerId = MotionEvent.INVALID_POINTER_ID
        var downX = 0f
        var downY = 0f
        var startOffX = 0f
        var startOffY = 0f
        var moved = false
        var lastTapAt = 0L
        var lastTapX = 0f
        var lastTapY = 0f

        stage.setOnTouchListener { _, ev ->
            scaleDetector.onTouchEvent(ev)
            if (scaleDetector.isInProgress) {
                activePointerId = MotionEvent.INVALID_POINTER_ID
                moved = true
                return@setOnTouchListener true
            }
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (worldLockOn && !useFrontCamera && frozenPhotoBitmap == null) {
                        anchorOffsetX += worldShiftX
                        anchorOffsetY += worldShiftY
                        resetWorldAnchor()
                    }
                    activePointerId = ev.getPointerId(0)
                    downX = ev.rawX; downY = ev.rawY
                    startOffX = anchorOffsetX; startOffY = anchorOffsetY
                    moved = false
                }
                MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP -> {
                    activePointerId = MotionEvent.INVALID_POINTER_ID
                    moved = true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (activePointerId == MotionEvent.INVALID_POINTER_ID || ev.pointerCount > 1) return@setOnTouchListener true
                    val pIdx = ev.findPointerIndex(activePointerId)
                    if (pIdx < 0) return@setOnTouchListener true
                    val dx = ev.rawX - downX
                    val dy = ev.rawY - downY
                    if (abs(dx) > dp(6) || abs(dy) > dp(6)) {
                        moved = true
                        userDragged = true
                        manualPoseLockUntil = System.currentTimeMillis() + 25_000L
                    }
                    if (moved) {
                        anchorOffsetX = startOffX + dx
                        anchorOffsetY = startOffY + dy
                        updateRearPerspectiveScale()
                        applyAnchorTransform()
                    }
                }
                MotionEvent.ACTION_UP -> {
                    val wasValidSingle = activePointerId != MotionEvent.INVALID_POINTER_ID
                    activePointerId = MotionEvent.INVALID_POINTER_ID
                    if (wasValidSingle && !moved) {
                        val now = System.currentTimeMillis()
                        val isDoubleTap = (now - lastTapAt) <= 320L &&
                            abs(ev.x - lastTapX) <= dp(42) && abs(ev.y - lastTapY) <= dp(42)
                        lastTapAt = now
                        lastTapX = ev.x
                        lastTapY = ev.y
                        if (isDoubleTap) {
                            lastTapAt = 0L
                            bounceAvatar()
                            triggerTempExpression(if (activePose == "happy") "cheek" else "happy", 2200L)
                            if (!PhoneService.sendArPoke()) showBubble("嗯哼，被你双击戳到啦～", 3000L)
                        } else {
                            triggerTapFocus(ev.x, ev.y)
                        }
                    }
                }
            }
            true
        }
    }

    private fun triggerTapFocus(tapX: Float, tapY: Float) {
        showFocusRing(tapX, tapY)
        val cam = cameraDevice ?: return
        val extSession = extensionSession
        val stdSession = captureSession
        if (extSession == null && stdSession == null) return
        val surface = previewSurface ?: return
        val chars = cameraChars ?: return
        val arr = sensorActiveArray ?: return
        val handler = camHandler ?: return

        val viewW = textureView.width.coerceAtLeast(1).toFloat()
        val viewH = textureView.height.coerceAtLeast(1).toFloat()
        var vx = (0.5f + ((tapX / viewW) - 0.5f) / previewCropScaleX.coerceAtLeast(0.5f)).coerceIn(0.05f, 0.95f)
        var vy = (0.5f + ((tapY / viewH) - 0.5f) / previewCropScaleY.coerceAtLeast(0.5f)).coerceIn(0.05f, 0.95f)
        if (useFrontCamera) vx = 1f - vx

        val rot = currentDisplayRotation()
        val sxNorm: Float
        val syNorm: Float
        when (rot) {
            Surface.ROTATION_90 -> { sxNorm = vx; syNorm = vy }
            Surface.ROTATION_270 -> { sxNorm = 1f - vx; syNorm = 1f - vy }
            Surface.ROTATION_180 -> { sxNorm = 1f - vy; syNorm = vx }
            else -> {
                if (useFrontCamera) { sxNorm = 1f - vy; syNorm = vx }
                else { sxNorm = vy; syNorm = 1f - vx }
            }
        }
        val cx = (arr.left + sxNorm * arr.width()).toInt().coerceIn(arr.left, arr.right)
        val cy = (arr.top + syNorm * arr.height()).toInt().coerceIn(arr.top, arr.bottom)
        val halfW = (arr.width() * 0.08f).toInt().coerceAtLeast(60)
        val halfH = (arr.height() * 0.08f).toInt().coerceAtLeast(60)
        val rect = Rect(
            (cx - halfW).coerceAtLeast(arr.left),
            (cy - halfH).coerceAtLeast(arr.top),
            (cx + halfW).coerceAtMost(arr.right),
            (cy + halfH).coerceAtMost(arr.bottom),
        )
        val region = MeteringRectangle(rect, MeteringRectangle.METERING_WEIGHT_MAX)
        val maxAf = chars.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF) ?: 0
        val maxAe = chars.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AE) ?: 0

        handler.post {
            try {
                if (extSession != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val exec = Executor { r -> handler.post(r) }
                    val canAfReg = availableExtRequestKeys.contains(CaptureRequest.CONTROL_AF_REGIONS)
                    val canAeReg = availableExtRequestKeys.contains(CaptureRequest.CONTROL_AE_REGIONS)
                    val canAfMode = availableExtRequestKeys.contains(CaptureRequest.CONTROL_AF_MODE)
                    val canAfTrig = availableExtRequestKeys.contains(CaptureRequest.CONTROL_AF_TRIGGER)
                    val triggerReq = cam.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                        addTarget(surface)
                        if (maxAf > 0 && canAfReg) set(CaptureRequest.CONTROL_AF_REGIONS, arrayOf(region))
                        if (maxAe > 0 && canAeReg) set(CaptureRequest.CONTROL_AE_REGIONS, arrayOf(region))
                        if (canAfMode) set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_AUTO)
                        if (canAfTrig) set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_START)
                    }
                    extSession.capture(triggerReq.build(), exec, object : CameraExtensionSession.ExtensionCaptureCallback() {})
                    val holdReq = cam.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                        addTarget(surface)
                        if (maxAf > 0 && canAfReg) set(CaptureRequest.CONTROL_AF_REGIONS, arrayOf(region))
                        if (maxAe > 0 && canAeReg) set(CaptureRequest.CONTROL_AE_REGIONS, arrayOf(region))
                        if (canAfMode) set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_AUTO)
                        if (canAfTrig) set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_IDLE)
                    }
                    extSession.setRepeatingRequest(holdReq.build(), exec, object : CameraExtensionSession.ExtensionCaptureCallback() {})
                    mainHandler.removeCallbacks(resetAfRunnable)
                    mainHandler.postDelayed(resetAfRunnable, 4800L)
                } else if (stdSession != null) {
                    val triggerReq = cam.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                        addTarget(surface)
                        applyIspPhotographyTuning(this, chars, previewFaceMode)
                        if (maxAf > 0) set(CaptureRequest.CONTROL_AF_REGIONS, arrayOf(region))
                        if (maxAe > 0) set(CaptureRequest.CONTROL_AE_REGIONS, arrayOf(region))
                        set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_AUTO)
                        set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_START)
                    }
                    stdSession.capture(triggerReq.build(), previewCaptureCallback, handler)

                    val holdReq = cam.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                        addTarget(surface)
                        applyIspPhotographyTuning(this, chars, previewFaceMode)
                        if (maxAf > 0) set(CaptureRequest.CONTROL_AF_REGIONS, arrayOf(region))
                        if (maxAe > 0) set(CaptureRequest.CONTROL_AE_REGIONS, arrayOf(region))
                        set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_AUTO)
                        set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_IDLE)
                    }
                    stdSession.setRepeatingRequest(holdReq.build(), previewCaptureCallback, handler)
                    mainHandler.removeCallbacks(resetAfRunnable)
                    mainHandler.postDelayed(resetAfRunnable, 4800L)
                }
            } catch (_: Throwable) {}
        }
    }

    private fun resumeContinuousAf() {
        val cam = cameraDevice ?: return
        val extSession = extensionSession
        val stdSession = captureSession
        val surface = previewSurface ?: return
        val chars = cameraChars ?: return
        val handler = camHandler ?: return
        handler.post {
            try {
                if (extSession != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val exec = Executor { r -> handler.post(r) }
                    val rep = cam.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                        addTarget(surface)
                        if (availableExtRequestKeys.contains(CaptureRequest.CONTROL_AF_MODE)) {
                            set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                        }
                    }
                    extSession.setRepeatingRequest(rep.build(), exec, object : CameraExtensionSession.ExtensionCaptureCallback() {})
                } else if (stdSession != null) {
                    val req = cam.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                        addTarget(surface)
                        applyIspPhotographyTuning(this, chars, previewFaceMode)
                        set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_CANCEL)
                    }
                    stdSession.capture(req.build(), previewCaptureCallback, handler)
                    val rep = cam.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                        addTarget(surface)
                        applyIspPhotographyTuning(this, chars, previewFaceMode)
                    }
                    stdSession.setRepeatingRequest(rep.build(), previewCaptureCallback, handler)
                }
            } catch (_: Throwable) {}
        }
    }

    private fun showFocusRing(x: Float, y: Float) {
        val size = dp(64)
        focusRingView.animate().cancel()
        focusRingView.translationX = x - size * 0.5f
        focusRingView.translationY = y - size * 0.5f
        focusRingView.visibility = View.VISIBLE
        focusRingView.alpha = 0.95f
        focusRingView.scaleX = 1.32f
        focusRingView.scaleY = 1.32f
        focusRingView.animate()
            .scaleX(0.92f).scaleY(0.92f).setDuration(180L)
            .withEndAction {
                focusRingView.animate().alpha(0f).setStartDelay(650L).setDuration(260L)
                    .withEndAction { focusRingView.visibility = View.GONE }
                    .start()
            }
            .start()
    }

    private fun updateRearPerspectiveScale() {
        if (activeFraming != FramingMode.REAR_CHECKIN) return
        val h = rootStage.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
        val normY = ((h * 0.5f + anchorOffsetY) / h.toFloat()).coerceIn(0.22f, 0.90f)
        val pitchFactor = (1f + (-currentPitchDeg / 140f)).coerceIn(0.85f, 1.15f)
        autoPerspectiveScale = ((0.55f + (normY - 0.22f) * 1.15f) * pitchFactor).coerceIn(0.58f, 1.38f)
    }

    private fun applyFaceTrackingPose() {
        if (!useFrontCamera || !hasFace || userDragged) return
        val w = rootStage.width.takeIf { it > 0 }?.toFloat() ?: return
        val h = rootStage.height.takeIf { it > 0 }?.toFloat() ?: return
        val shortSide = minOf(w, h)

        val facePxX = smoothFaceCx * w
        val facePxY = smoothFaceCy * h
        val facePxW = smoothFaceW * w
        val placeOnRight = smoothFaceCx < 0.56f
        val dir = if (placeOnRight) 1f else -1f
        val safeMinX = w * 0.22f
        val safeMaxX = w * 0.78f
        val safeMinY = h * 0.22f
        val safeMaxY = h * 0.62f

        when (activeFraming) {
            FramingMode.CHEEK_CUDDLE -> {
                val targetHead = (facePxW * 0.96f).coerceIn(shortSide * 0.19f, shortSide * 0.34f)
                manualScale = scaleForTargetHeadPx(targetHead)
                autoPerspectiveScale = 1.0f
                val hx = (facePxX + dir * minOf(facePxW * 0.62f, w * 0.26f)).coerceIn(safeMinX, safeMaxX)
                val hy = (facePxY + targetHead * 0.08f).coerceIn(safeMinY, safeMaxY)
                setHeadScreenPosition(hx, hy)
                poseTiltDeg = if (placeOnRight) -9f else 9f
            }
            FramingMode.SELFIE_SIDE -> {
                val targetHead = (facePxW * 0.90f).coerceIn(shortSide * 0.18f, shortSide * 0.31f)
                manualScale = scaleForTargetHeadPx(targetHead)
                autoPerspectiveScale = 1.0f
                val hx = (facePxX + dir * minOf(facePxW * 0.86f, w * 0.30f)).coerceIn(safeMinX, safeMaxX)
                val hy = (facePxY + targetHead * 0.12f).coerceIn(safeMinY, safeMaxY)
                setHeadScreenPosition(hx, hy)
                poseTiltDeg = if (placeOnRight) -4f else 4f
            }
            FramingMode.SHOULDER_CHIBI -> {
                manualScale = ((facePxW * 0.68f) / renderedBaseHeightPx().coerceAtLeast(100f)).coerceIn(0.38f, 1.25f)
                autoPerspectiveScale = 1.0f
                val targetX = (facePxX + dir * minOf(facePxW * 0.78f, w * 0.28f)).coerceIn(w * 0.16f, w * 0.84f)
                val targetY = (smoothFaceBottom * h + facePxW * 0.08f).coerceIn(h * 0.32f, h * 0.74f)
                anchorOffsetX = targetX - w * 0.5f
                anchorOffsetY = targetY - h * 0.5f
                poseTiltDeg = if (placeOnRight) -6f else 6f
            }
            else -> return
        }
        val nowMs = System.currentTimeMillis()
        if (!shutterBusy && !shutterFrozen && smoothFaceW > 0.44f && nowMs - lastCloseFaceReactAt > 10_000L) {
            lastCloseFaceReactAt = nowMs
            triggerTempExpression("cheek", 2200L)
            bounceAvatar()
            showBubble("凑这么近看我呀～", 2800L)
        }
        applyAnchorTransform()
    }

    private fun isWorldLockActive(): Boolean =
        worldLockOn && !useFrontCamera && frozenPhotoBitmap == null

    private fun resetWorldAnchor() {
        worldAnchorLocked = false
        worldShiftX = 0f
        worldShiftY = 0f
        tilt25DY = 0f
        tilt25DX = 0f
        rollStabilizeDeg = 0f
    }

    private fun triggerTempExpression(targetPose: String, durationMs: Long) {
        if (shutterBusy || shutterFrozen) return
        val bmp = decodeStateBitmap(targetPose)
            ?: decodeStateBitmap("happy")
            ?: decodeStateBitmap("cheek")
            ?: return
        tempExprActive = true
        mainHandler.removeCallbacks(blinkRestoreRunnable)
        mainHandler.removeCallbacks(tempExprRestoreRunnable)
        avatarImage.animate().cancel()
        avatarImage.alpha = 0.88f
        avatarImage.setImageBitmap(bmp)
        avatarImage.animate().alpha(1f).setDuration(140L).start()
        mainHandler.postDelayed(tempExprRestoreRunnable, durationMs)
    }

    private fun triggerShakeReaction() {
        if (shutterBusy || shutterFrozen) return
        val lines = listOf(
            "慢点转，晃晕啦～",
            "诶诶别晃这么快，差点站不稳啦～",
            "哇镜头转太快了，等我扶稳一下～",
        )
        showBubble(lines[(Math.random() * lines.size).toInt().coerceIn(0, lines.lastIndex)], 2600L)
        triggerTempExpression(if (decodeStateBitmap("peek") != null) "peek" else "cheek", 2200L)
        shakeWobbleAnim?.cancel()
        shakeWobbleAnim = ValueAnimator.ofFloat(0f, 11f, -9f, 5f, -2.5f, 0f).apply {
            duration = 680L
            addUpdateListener { a ->
                shakeWobbleDeg = a.animatedValue as Float
                applyAnchorTransform()
            }
            start()
        }
    }

    private fun applyAnchorTransform() {
        val baseScale = (manualScale * autoPerspectiveScale).coerceIn(0.35f, 5.2f)
        val liveScale = if (autoSwayOn && !shutterFrozen) baseScale * idleBreathScale else baseScale
        val worldActive = isWorldLockActive()
        val liveRot = (if (autoSwayOn && !shutterFrozen) poseTiltDeg + idleSwayDeg else poseTiltDeg) +
            (if (!shutterFrozen) shakeWobbleDeg else 0f) +
            (if (worldActive && !shutterFrozen) rollStabilizeDeg else 0f)
        val boxW = (avatarImage.width.takeIf { it > 0 } ?: dp(320)).toFloat()
        val boxH = (avatarImage.height.takeIf { it > 0 } ?: dp(420)).toFloat()
        avatarImage.cameraDistance = 12000f * resources.displayMetrics.density
        avatarImage.pivotX = boxW * 0.5f
        avatarImage.pivotY = boxH * currentPivotYFraction()
        avatarAnchor.translationX = anchorOffsetX + (if (worldActive) worldShiftX else parallaxX)
        avatarAnchor.translationY = anchorOffsetY + (if (worldActive) worldShiftY else parallaxY)
        avatarImage.scaleX = if (mirrorAvatar) -liveScale else liveScale
        avatarImage.scaleY = liveScale
        avatarImage.rotation = liveRot
        avatarImage.rotationY = if (shutterFrozen) 0f else tilt25DY
        avatarImage.rotationX = if (shutterFrozen) 0f else tilt25DX
        groundShadow.scaleX = baseScale.coerceIn(0.5f, 2.2f)
        groundShadow.scaleY = (baseScale * 0.9f).coerceIn(0.4f, 1.8f)
        groundShadow.translationX = if (shutterFrozen) 0f else (-tilt25DY * dp(1) * 0.45f)
    }

    private fun startBreathing() {
        breatheAnim = ObjectAnimator.ofFloat(avatarImage, View.TRANSLATION_Y, 0f, -dp(5).toFloat()).apply {
            duration = 2100L
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            start()
        }
        swayAnim = ValueAnimator.ofFloat(0f, (2.0 * PI).toFloat()).apply {
            duration = 5600L
            repeatCount = ValueAnimator.INFINITE
            interpolator = android.view.animation.LinearInterpolator()
            addUpdateListener { anim ->
                if (!autoSwayOn || shutterFrozen) return@addUpdateListener
                val phase = anim.animatedValue as Float
                idleSwayDeg = (sin(phase.toDouble()) * 2.1).toFloat()
                idleBreathScale = (1.0 + sin(phase.toDouble() * 1.5) * 0.012).toFloat()
                applyAnchorTransform()
            }
            start()
        }
    }

    private fun bounceAvatar() {
        val sx = avatarImage.scaleX
        val sy = avatarImage.scaleY
        avatarImage.animate()
            .scaleX(sx * 1.07f).scaleY(sy * 0.93f).setDuration(110L)
            .withEndAction {
                avatarImage.animate().scaleX(sx).scaleY(sy).setDuration(170L).start()
            }
            .start()
    }

    private fun startCountdownPhoto() {
        if (shutterBusy || countdownActive) return
        countdownActive = true
        countdownRunnables.forEach { mainHandler.removeCallbacks(it) }
        countdownRunnables.clear()
        val steps = listOf(3, 2, 1)
        countdownView.visibility = View.VISIBLE
        steps.forEachIndexed { idx, num ->
            val r = Runnable {
                if (!countdownActive || isDestroyed || isFinishing) return@Runnable
                countdownView.text = num.toString()
                if (num == 1) {
                    shutterFrozen = true
                    applyAnchorTransform()
                    val targetPose = if (activeFraming == FramingMode.CHEEK_CUDDLE) "cheek" else "happy"
                    activePose = targetPose
                    loadAvatarBitmap(targetPose, smoothFade = true)
                    bounceAvatar()
                    rebuildPoseChips()
                }
            }
            countdownRunnables.add(r)
            mainHandler.postDelayed(r, idx * 900L)
        }
        val finishR = Runnable {
            countdownActive = false
            countdownRunnables.clear()
            countdownView.visibility = View.GONE
            if (!isDestroyed && !isFinishing) {
                takeCompositePhoto(sendToBrain = false)
            }
        }
        countdownRunnables.add(finishR)
        mainHandler.postDelayed(finishR, 2750L)
    }

    private fun takeCompositePhoto(sendToBrain: Boolean) {
        if (shutterBusy) return
        val frozenSnap = frozenPhotoBitmap?.takeIf { !it.isRecycled }?.let {
            try { it.copy(Bitmap.Config.ARGB_8888, false) } catch (_: Throwable) { null }
        }
        val previewFallback = if (frozenSnap == null) captureCorrectedPreviewBitmap(2048) else null
        val mainPoseBmp = poseBitmapCache[activePose]?.takeIf { !it.isRecycled } ?: currentAvatarBitmap
        val avatar = mainPoseBmp?.takeIf { !it.isRecycled }?.let {
            try { it.copy(Bitmap.Config.ARGB_8888, false) } catch (_: Throwable) { null }
        }
        if ((frozenSnap == null && previewFallback == null) || avatar == null) {
            frozenSnap?.recycle()
            previewFallback?.recycle()
            avatar?.recycle()
            shutterFrozen = false
            toast("实景画面或角色立绘尚未就绪")
            return
        }
        shutterBusy = true
        shutterFrozen = true
        applyAnchorTransform()
        toast(
            when {
                frozenSnap != null -> "正在合成照片…"
                rawImageReader != null -> "正在多帧合成拍照…"
                extensionSession != null -> "正在使用原厂相机拍照…"
                else -> "正在拍照并合成…"
            },
        )

        val stageW = rootStage.width.coerceAtLeast(1).toFloat()
        val stageH = rootStage.height.coerceAtLeast(1).toFloat()
        val viewW = textureView.width.coerceAtLeast(1)
        val viewH = textureView.height.coerceAtLeast(1)
        val displayRotSnap = currentDisplayRotation()
        val totalScale = (manualScale * autoPerspectiveScale).coerceIn(0.35f, 5.2f)
        val boxW = avatarImage.width.coerceAtLeast(1).toFloat()
        val boxH = avatarImage.height.coerceAtLeast(1).toFloat()
        val pivotX = avatarImage.pivotX
        val pivotY = avatarImage.pivotY
        val drawW = boxW * totalScale
        val drawH = boxH * totalScale
        val pivotScreenX = avatarAnchor.left + avatarImage.left + avatarAnchor.translationX + pivotX
        val pivotScreenY = avatarAnchor.top + avatarImage.top + avatarAnchor.translationY + pivotY
        val centerX = pivotScreenX + (boxW * 0.5f - pivotX) * totalScale
        val centerY = pivotScreenY + (boxH * 0.5f - pivotY) * totalScale

        val wantOcclusion = useFrontCamera && occlusionOn && hasFace
        val wantPortraitBokeh = activeFraming == FramingMode.REAR_PORTRAIT && portraitBokehOn
        val colorStyleSnap = activeColorStyle
        val faceCxSnap = smoothFaceCx
        val faceCySnap = smoothFaceCy
        val faceWSnap = smoothFaceW
        val faceBotSnap = smoothFaceBottom
        val mirrorSnapshot = mirrorAvatar
        val tiltSnapshot = poseTiltDeg
        val drawGroundShadow = activeFraming == FramingMode.REAR_CHECKIN

        Thread({
            var ownedBg: Bitmap? = previewFallback
            try {
                val bg: Bitmap
                val imgLeft: Float
                val imgTop: Float
                val imgDrawW: Float
                val imgDrawH: Float
                if (frozenSnap != null) {
                    bg = frozenSnap
                    val fit = minOf(stageW / bg.width.coerceAtLeast(1), stageH / bg.height.coerceAtLeast(1))
                    imgDrawW = bg.width * fit
                    imgDrawH = bg.height * fit
                    imgLeft = (stageW - imgDrawW) * 0.5f
                    imgTop = (stageH - imgDrawH) * 0.5f
                } else {
                    val hiResBg = captureHighResStillBitmap(viewW, viewH, displayRotSnap, 4096)
                    if (hiResBg != null) {
                        ownedBg?.recycle()
                        ownedBg = hiResBg
                    }
                    bg = ownedBg ?: throw IllegalStateException("no bg")
                    imgLeft = 0f
                    imgTop = 0f
                    imgDrawW = stageW
                    imgDrawH = stageH
                }
                val sxRatio = bg.width / imgDrawW.coerceAtLeast(1f)
                val syRatio = bg.height / imgDrawH.coerceAtLeast(1f)
                val dstW = drawW * sxRatio
                val dstH = drawH * syRatio
                val dstCx = (centerX - imgLeft) * sxRatio
                val dstCy = (centerY - imgTop) * syRatio

                val out = if (wantPortraitBokeh) applyPortraitBackgroundBokeh(bg) else bg.copy(Bitmap.Config.ARGB_8888, true)
                val isOemClean = frozenSnap != null || rawImageReader != null || extensionSession != null || colorStyleSnap == ColorStyle.OEM_NATIVE
                if (!isOemClean) {
                    applyBackgroundLtmAndClarity(out, colorStyleSnap)
                    applyChromaNoiseReduction(out)
                    if (!wantPortraitBokeh) applyFineDetailSharpening(out)
                }

                val env = sampleLocalEnvironmentLighting(out, dstCx, dstCy, dstW, dstH)
                val canvas = Canvas(out)

                val fitScale = minOf(dstW / avatar.width, dstH / avatar.height)
                if (drawGroundShadow) {
                    drawDirectionalCastShadow(canvas, avatar, dstCx, dstCy, avatar.width * fitScale, avatar.height * fitScale, mirrorSnapshot, env)
                }

                val crispAvatar = if (fitScale > 1.05f) {
                    buildCrispScaledAvatar(avatar, (avatar.width * fitScale).toInt(), (avatar.height * fitScale).toInt())
                } else null
                val drawBmp = crispAvatar ?: avatar
                val litAvatar = drawBmp.copy(Bitmap.Config.ARGB_8888, true)
                applyDirectionalLightWrap(litAvatar, env, mirrorSnapshot)
                val drawScale = minOf(dstW / litAvatar.width, dstH / litAvatar.height)
                val mat = Matrix().apply {
                    postTranslate(-litAvatar.width * 0.5f, -litAvatar.height * 0.5f)
                    postScale(if (mirrorSnapshot) -drawScale else drawScale, drawScale)
                    postRotate(tiltSnapshot)
                    postTranslate(dstCx, dstCy)
                }
                val charPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                    colorFilter = ColorMatrixColorFilter(buildHarmonizationMatrix(env))
                }
                canvas.drawBitmap(litAvatar, mat, charPaint)
                litAvatar.recycle()
                crispAvatar?.recycle()

                val rimBmp = buildAmbientRimLightBitmap(avatar, env)
                if (rimBmp != null) {
                    val rimMat = Matrix().apply {
                        postTranslate(-avatar.width * 0.5f, -avatar.height * 0.5f)
                        postScale(if (mirrorSnapshot) -fitScale else fitScale, fitScale)
                        postRotate(tiltSnapshot)
                        postTranslate(dstCx, dstCy)
                    }
                    val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                        alpha = if (env.luma < 0.50f) 78 else 130
                    }
                    canvas.drawBitmap(rimBmp, rimMat, rimPaint)
                    rimBmp.recycle()
                }

                if (wantOcclusion && frozenSnap == null) {
                    val avatarHeadCxNorm = (dstCx / out.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    val avatarHeadCyNorm = ((dstCy - dstH * (0.5f - currentPivotYFraction())) / out.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                    val fgPersonMask = buildFaceGuidedForegroundMask(
                        bg, faceCxSnap, faceCySnap, faceWSnap, faceBotSnap,
                        softCheek = activeFraming == FramingMode.CHEEK_CUDDLE,
                        avatarHeadCxNorm = avatarHeadCxNorm,
                        avatarHeadCyNorm = avatarHeadCyNorm,
                    )
                    if (fgPersonMask != null) {
                        val personFg = Bitmap.createBitmap(out.width, out.height, Bitmap.Config.ARGB_8888)
                        val pCanvas = Canvas(personFg)
                        pCanvas.drawBitmap(bg, 0f, 0f, null)
                        val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
                        }
                        pCanvas.drawBitmap(fgPersonMask, null, Rect(0, 0, out.width, out.height), maskPaint)
                        canvas.drawBitmap(personFg, 0f, 0f, null)
                        personFg.recycle()
                        fgPersonMask.recycle()
                    }
                }

                if (colorStyleSnap != ColorStyle.OEM_NATIVE) {
                    applyComputationalPhotoFinish(out, env, colorStyleSnap)
                }

                val savedName = saveBitmapToGallery(out)
                var reviewJpeg: ByteArray? = null
                if (sendToBrain && !PhoneService.privacy) {
                    val baos = ByteArrayOutputStream()
                    out.compress(Bitmap.CompressFormat.JPEG, 82, baos)
                    PhoneService.sendCameraLook(baos.toByteArray(), "我刚和你拍了一张实景 AR 合影，看看拍得怎么样？")
                } else if (savedName != null && !PhoneService.privacy) {
                    reviewJpeg = try {
                        val rScale = minOf(720f / out.width.coerceAtLeast(1), 720f / out.height.coerceAtLeast(1), 1f)
                        val smallOut = if (rScale < 1f) {
                            Bitmap.createScaledBitmap(out, (out.width * rScale).toInt().coerceAtLeast(1), (out.height * rScale).toInt().coerceAtLeast(1), true)
                        } else out
                        val baos = ByteArrayOutputStream()
                        smallOut.compress(Bitmap.CompressFormat.JPEG, 72, baos)
                        if (smallOut !== out) smallOut.recycle()
                        baos.toByteArray()
                    } catch (_: Throwable) { null }
                }
                out.recycle()
                ownedBg?.recycle()
                frozenSnap?.recycle()
                avatar.recycle()

                mainHandler.post {
                    shutterBusy = false
                    mainHandler.postDelayed({ shutterFrozen = false }, 250L)
                    if (isDestroyed || isFinishing) return@post
                    if (savedName != null) {
                        bounceAvatar()
                        toast("已保存到相册：$savedName")
                        if (reviewJpeg != null) {
                            lastSavedReviewJpeg = reviewJpeg
                            val petName = PhoneService.arAvatarLabel.ifBlank { "她" }.take(8)
                            photoReviewBtn.text = "让${petName}看看刚拍的这张"
                            applyPillStyle(photoReviewBtn, UiIcons.Kind.CHAT, gold = true)
                            photoReviewBtn.visibility = View.VISIBLE
                            mainHandler.removeCallbacks(hideReviewPillRunnable)
                            mainHandler.postDelayed(hideReviewPillRunnable, 8500L)
                        }
                    } else {
                        toast("保存相册失败，请检查存储状态")
                    }
                }
            } catch (_: Throwable) {
                ownedBg?.recycle()
                frozenSnap?.recycle()
                avatar.recycle()
                mainHandler.post {
                    shutterBusy = false
                    shutterFrozen = false
                    if (!isDestroyed && !isFinishing) toast("合影合成失败")
                }
            }
        }, "ar-photo-compose").start()
    }

    private fun buildFaceGuidedForegroundMask(
        bg: Bitmap,
        faceCxNorm: Float,
        faceCyNorm: Float,
        faceWNorm: Float,
        faceBotNorm: Float,
        softCheek: Boolean,
        avatarHeadCxNorm: Float,
        avatarHeadCyNorm: Float,
    ): Bitmap? {
        return try {
            val mw = 160
            val mh = (160f * bg.height / bg.width.coerceAtLeast(1)).toInt().coerceIn(120, 320)
            val small = Bitmap.createScaledBitmap(bg, mw, mh, true)
            val mask = Bitmap.createBitmap(mw, mh, Bitmap.Config.ARGB_8888)
            val cx = faceCxNorm * mw
            val cy = faceCyNorm * mh
            val rx = (faceWNorm * mw * (if (softCheek) 0.44f else 0.48f)).coerceIn(10f, mw * 0.28f)
            val ry = (rx * 1.22f).coerceIn(14f, mh * 0.24f)
            val neckY = (faceBotNorm * mh).coerceIn(cy + ry * 0.45f, mh.toFloat())
            val avX = avatarHeadCxNorm * mw
            val avY = avatarHeadCyNorm * mh
            val avProtectR = (rx * 0.92f).coerceAtLeast(16f)

            val cTL = small.getPixel(4, 4)
            val cTR = small.getPixel(mw - 5, 4)
            val bgR = (Color.red(cTL) + Color.red(cTR)) / 2
            val bgG = (Color.green(cTL) + Color.green(cTR)) / 2
            val bgB = (Color.blue(cTL) + Color.blue(cTR)) / 2

            val pixels = IntArray(mw * mh)
            for (y in 0 until mh) {
                for (x in 0 until mw) {
                    var alpha = 0f
                    val dx = (x - cx) / rx
                    val dy = (y - (cy - ry * 0.06f)) / (ry * 1.06f)
                    val dHead = dx * dx + dy * dy
                    if (dHead < 1.0f) {
                        alpha = ((1.0f - dHead) / 0.26f).coerceIn(0f, 1f)
                    }
                    if (y >= neckY - ry * 0.15f) {
                        val tY = ((y - (neckY - ry * 0.15f)) / (mh - neckY + ry * 0.15f).coerceAtLeast(1f)).coerceIn(0f, 1f)
                        val shoulderHalfW = minOf(rx * (1.05f + tY * 0.42f), mw * 0.34f)
                        val sdx = abs(x - cx) / shoulderHalfW.coerceAtLeast(12f)
                        if (sdx < 1.0f) {
                            val px = small.getPixel(x, y)
                            val diff = abs(Color.red(px) - bgR) + abs(Color.green(px) - bgG) + abs(Color.blue(px) - bgB)
                            if (diff > 54) {
                                val edge = ((1.0f - sdx) / 0.25f).coerceIn(0f, 1f)
                                val topSoft = ((y - (neckY - ry * 0.15f)) / (ry * 0.35f)).coerceIn(0f, 1f)
                                alpha = maxOf(alpha, edge * topSoft * 0.92f)
                            }
                        }
                    }
                    if (alpha > 0f) {
                        val adx = x - avX
                        val ady = (y - avY) * 0.85f
                        val dAv = kotlin.math.hypot(adx.toDouble(), ady.toDouble()).toFloat()
                        val dUser = kotlin.math.hypot((x - cx).toDouble(), (y - cy).toDouble()).toFloat()
                        if (dAv < avProtectR && dAv < dUser * 0.92f) {
                            alpha *= ((dAv / avProtectR) * 0.35f).coerceIn(0f, 0.35f)
                        }
                    }
                    pixels[y * mw + x] = Color.argb((alpha * 255f).toInt().coerceIn(0, 255), 255, 255, 255)
                }
            }
            mask.setPixels(pixels, 0, mw, 0, 0, mw, mh)
            small.recycle()
            mask
        } catch (_: Throwable) {
            null
        }
    }

    private data class EnvLight(
        val rGain: Float,
        val gGain: Float,
        val bGain: Float,
        val luma: Float,
        val sunBiasX: Float,
        val rimColor: Int,
    )

    private fun sampleLocalEnvironmentLighting(
        bmp: Bitmap,
        dstCx: Float,
        dstCy: Float,
        dstW: Float,
        dstH: Float,
    ): EnvLight {
        var sr = 0L; var sg = 0L; var sb = 0L; var cnt = 0L
        var lr = 0L; var lg = 0L; var lb = 0L; var lcnt = 0L
        var topR = 0L; var topG = 0L; var topB = 0L; var topCnt = 0L
        var leftLum = 0.0; var rightLum = 0.0; var halfCnt = 0L
        val stepX = (bmp.width / 24).coerceAtLeast(1)
        val stepY = (bmp.height / 24).coerceAtLeast(1)
        val midX = bmp.width / 2
        val topLimit = bmp.height / 3
        val localLeft = (dstCx - dstW * 0.85f).toInt().coerceIn(0, bmp.width)
        val localRight = (dstCx + dstW * 0.85f).toInt().coerceIn(0, bmp.width)
        val localTop = (dstCy - dstH * 0.65f).toInt().coerceIn(0, bmp.height)
        val localBottom = (dstCy + dstH * 0.65f).toInt().coerceIn(0, bmp.height)
        var y = 0
        while (y < bmp.height) {
            var x = 0
            while (x < bmp.width) {
                val c = bmp.getPixel(x, y)
                val r = Color.red(c); val g = Color.green(c); val b = Color.blue(c)
                sr += r; sg += g; sb += b; cnt++
                if (x in localLeft..localRight && y in localTop..localBottom) {
                    lr += r; lg += g; lb += b; lcnt++
                }
                if (y < topLimit) {
                    topR += r; topG += g; topB += b; topCnt++
                    val lum = 0.299 * r + 0.587 * g + 0.114 * b
                    if (x < midX) leftLum += lum else rightLum += lum
                    halfCnt++
                }
                x += stepX
            }
            y += stepY
        }
        val gn = cnt.coerceAtLeast(1).toFloat()
        val gr = sr / gn / 255f; val gg = sg / gn / 255f; val gb = sb / gn / 255f
        val ar: Float; val ag: Float; val ab: Float
        if (lcnt >= 8L) {
            val ln = lcnt.toFloat()
            ar = (lr / ln / 255f) * 0.45f + gr * 0.55f
            ag = (lg / ln / 255f) * 0.45f + gg * 0.55f
            ab = (lb / ln / 255f) * 0.45f + gb * 0.55f
        } else {
            ar = gr; ag = gg; ab = gb
        }
        val luma = (0.299f * ar + 0.587f * ag + 0.114f * ab).coerceIn(0.18f, 0.95f)
        val avg = ((ar + ag + ab) / 3f).coerceAtLeast(0.08f)
        val lumScale = (0.68f + luma * 0.32f).coerceIn(0.70f, 1.00f)
        val rGain = (1f + ((ar / avg) - 1f) * 0.22f).coerceIn(0.90f, 1.085f) * lumScale
        val gGain = (1f + ((ag / avg) - 1f) * 0.20f).coerceIn(0.92f, 1.045f) * lumScale
        val bGain = (1f + ((ab / avg) - 1f) * 0.22f).coerceIn(0.88f, 1.065f) * lumScale

        val sunBiasX = if (halfCnt > 0) {
            (((rightLum - leftLum) / (halfCnt * 255.0)) * 3.5).toFloat().coerceIn(-1f, 1f)
        } else 0.35f
        val tn = topCnt.coerceAtLeast(1).toFloat()
        val rr = ((topR / tn) * 0.82f + 246f * 0.18f).toInt().coerceIn(175, 252)
        val rg = ((topG / tn) * 0.82f + 246f * 0.18f).toInt().coerceIn(175, 252)
        val rb = ((topB / tn) * 0.82f + 248f * 0.18f).toInt().coerceIn(175, 254)
        return EnvLight(rGain, gGain, bGain, luma, sunBiasX, Color.rgb(rr, rg, rb))
    }

    private fun applyPortraitBackgroundBokeh(bg: Bitmap): Bitmap {
        val out = bg.copy(Bitmap.Config.ARGB_8888, true)
        return try {
            val w = bg.width.coerceAtLeast(1)
            val h = bg.height.coerceAtLeast(1)
            val d1 = Bitmap.createScaledBitmap(bg, (w / 3).coerceAtLeast(1), (h / 3).coerceAtLeast(1), true)
            val d2 = Bitmap.createScaledBitmap(d1, (w / 4).coerceAtLeast(1), (h / 4).coerceAtLeast(1), true)
            val blurred = Bitmap.createScaledBitmap(d2, w, h, true)
            d1.recycle()
            d2.recycle()
            val masked = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val mc = Canvas(masked)
            mc.drawBitmap(blurred, 0f, 0f, null)
            val gradPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f, 0f, 0f, h.toFloat(),
                    intArrayOf(Color.argb(235, 255, 255, 255), Color.argb(175, 255, 255, 255), Color.TRANSPARENT),
                    floatArrayOf(0f, 0.58f, 0.90f),
                    Shader.TileMode.CLAMP,
                )
                xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
            }
            mc.drawRect(0f, 0f, w.toFloat(), h.toFloat(), gradPaint)
            blurred.recycle()
            Canvas(out).drawBitmap(masked, 0f, 0f, null)
            masked.recycle()
            out
        } catch (_: Throwable) {
            out
        }
    }

    private fun drawDirectionalCastShadow(
        canvas: Canvas,
        avatar: Bitmap,
        dstCx: Float,
        dstCy: Float,
        drawW: Float,
        drawH: Float,
        mirror: Boolean,
        env: EnvLight,
    ) {
        val footY = dstCy + drawH * 0.46f
        try {
            val sw = 180
            val sh = (180f * avatar.height / avatar.width.coerceAtLeast(1)).toInt().coerceIn(90, 260)
            val small = Bitmap.createScaledBitmap(avatar, sw, sh, true)
            val px = IntArray(sw * sh)
            small.getPixels(px, 0, sw, 0, 0, sw, sh)
            small.recycle()
            val shadowAlphaScale = if (env.luma < 0.35f) 0.28f else 0.42f
            for (i in px.indices) {
                val a = (Color.alpha(px[i]) * shadowAlphaScale).toInt().coerceIn(0, 140)
                px[i] = Color.argb(a, 24, 18, 12)
            }
            val sil = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888)
            sil.setPixels(px, 0, sw, 0, 0, sw, sh)
            val softA = Bitmap.createScaledBitmap(sil, (sw / 3).coerceAtLeast(16), (sh / 3).coerceAtLeast(16), true)
            val softSil = Bitmap.createScaledBitmap(softA, sw, sh, true)
            sil.recycle()
            softA.recycle()

            val skewX = (-env.sunBiasX * 0.95f).let { if (abs(it) < 0.28f) -0.45f else it }
            val scaleX = (drawW / sw) * (if (mirror) -1f else 1f)
            val scaleY = (drawH * 0.21f) / sh
            val shMat = Matrix().apply {
                postTranslate(-sw * 0.5f, -sh.toFloat())
                postScale(scaleX, scaleY)
                postSkew(skewX, 0f)
                postTranslate(dstCx, footY + drawH * 0.015f)
            }
            canvas.drawBitmap(softSil, shMat, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
            softSil.recycle()
        } catch (_: Throwable) {}

        val aoPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                dstCx, footY, drawW * 0.24f,
                intArrayOf(Color.argb(165, 18, 13, 8), Color.argb(65, 18, 13, 8), Color.TRANSPARENT),
                floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP,
            )
        }
        canvas.save()
        canvas.scale(1f, 0.16f, dstCx, footY)
        canvas.drawCircle(dstCx, footY, drawW * 0.24f, aoPaint)
        canvas.restore()
    }

    private fun buildAmbientRimLightBitmap(avatar: Bitmap, env: EnvLight): Bitmap? {
        return try {
            val rw = 420
            val rh = (420f * avatar.height / avatar.width.coerceAtLeast(1)).toInt().coerceIn(220, 560)
            val small = Bitmap.createScaledBitmap(avatar, rw, rh, true)
            val src = IntArray(rw * rh)
            small.getPixels(src, 0, rw, 0, 0, rw, rh)
            small.recycle()
            val out = IntArray(rw * rh)
            val rr = Color.red(env.rimColor)
            val rg = Color.green(env.rimColor)
            val rb = Color.blue(env.rimColor)
            for (y in 1 until rh - 1) {
                val upperWeight = (1.0f - (y.toFloat() / (rh * 0.78f))).coerceIn(0.18f, 1.0f)
                val row = y * rw
                for (x in 1 until rw - 1) {
                    val a = Color.alpha(src[row + x])
                    if (a < 40) continue
                    val minNeighbor = minOf(
                        Color.alpha(src[row + x - 1]),
                        Color.alpha(src[row + x + 1]),
                        Color.alpha(src[row - rw + x]),
                        Color.alpha(src[row + rw + x]),
                    )
                    val edge = (a - minNeighbor).coerceAtLeast(0)
                    if (edge > 24) {
                        val rimAlpha = (edge * upperWeight * 0.85f).toInt().coerceIn(0, 210)
                        out[row + x] = Color.argb(rimAlpha, rr, rg, rb)
                    }
                }
            }
            val rimSmall = Bitmap.createBitmap(rw, rh, Bitmap.Config.ARGB_8888)
            rimSmall.setPixels(out, 0, rw, 0, 0, rw, rh)
            val rimFull = Bitmap.createScaledBitmap(rimSmall, avatar.width, avatar.height, true)
            rimSmall.recycle()
            rimFull
        } catch (_: Throwable) {
            null
        }
    }

    private fun applyDirectionalLightWrap(bmp: Bitmap, env: EnvLight, mirror: Boolean) {
        try {
            val w = bmp.width.toFloat()
            val h = bmp.height.toFloat()
            val lightFromRight = if (mirror) env.sunBiasX < 0f else env.sunBiasX >= 0f
            val xLight = if (lightFromRight) w else 0f
            val xDark = if (lightFromRight) 0f else w
            val c = Canvas(bmp)
            val shadePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    xLight, 0f, xDark, h * 0.35f,
                    intArrayOf(
                        Color.argb(14, Color.red(env.rimColor), Color.green(env.rimColor), Color.blue(env.rimColor)),
                        Color.TRANSPARENT,
                        Color.argb(28, 16, 14, 18),
                    ),
                    floatArrayOf(0f, 0.48f, 1f),
                    Shader.TileMode.CLAMP,
                )
                xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP)
            }
            c.drawRect(0f, 0f, w, h, shadePaint)
        } catch (_: Throwable) {}
    }

    private fun buildHarmonizationMatrix(env: EnvLight): ColorMatrix {
        val contrast = 1.08f
        val offset = -7.5f
        return ColorMatrix(
            floatArrayOf(
                env.rGain * contrast, 0f, 0f, 0f, offset,
                0f, env.gGain * contrast, 0f, 0f, offset,
                0f, 0f, env.bGain * contrast, 0f, offset,
                0f, 0f, 0f, 1f, 0f,
            ),
        )
    }

    private fun applyBackgroundLtmAndClarity(bg: Bitmap, style: ColorStyle) {
        val clarityAmt = when (style) {
            ColorStyle.FUJI_AIRY -> 0.15f
            ColorStyle.ZEISS_NATURAL -> 0.19f
            ColorStyle.LEICA_FILM -> 0.20f
            ColorStyle.JP_PASTEL -> 0.10f
            ColorStyle.OEM_NATIVE -> 0f
        }
        val ltmExp = when (style) {
            ColorStyle.LEICA_FILM -> 0.11f
            ColorStyle.OEM_NATIVE -> 0f
            else -> 0.14f
        }
        try {
            val w = bg.width
            val h = bg.height
            if (w < 48 || h < 48) return
            val sw = (w / 16).coerceAtLeast(16)
            val sh = (h / 16).coerceAtLeast(16)
            val tiny = Bitmap.createScaledBitmap(bg, sw, sh, true)
            val lowFreq = Bitmap.createScaledBitmap(tiny, w, h, true)
            tiny.recycle()

            val ltmLut = FloatArray(256)
            for (i in 0..255) {
                val lowU = i / 255f
                ltmLut[i] = (0.50 / (lowU + 0.12)).pow(ltmExp.toDouble()).toFloat().coerceIn(0.88f, 1.14f)
            }

            val srcRow = IntArray(w)
            val blurRow = IntArray(w)
            for (y in 0 until h) {
                bg.getPixels(srcRow, 0, w, 0, y, w, 1)
                lowFreq.getPixels(blurRow, 0, w, 0, y, w, 1)
                for (x in 0 until w) {
                    val c = srcRow[x]
                    val b = blurRow[x]
                    val r = (c ushr 16) and 0xFF
                    val g = (c ushr 8) and 0xFF
                    val bl = c and 0xFF
                    val br = (b ushr 16) and 0xFF
                    val bgv = (b ushr 8) and 0xFF
                    val bb = b and 0xFF
                    val lum = ((r * 77 + g * 150 + bl * 29) shr 8).coerceIn(0, 255)
                    val lowLum = ((br * 77 + bgv * 150 + bb * 29) shr 8).coerceIn(0, 255)
                    val ltm = ltmLut[lowLum]
                    val u = lum * (1f / 255f)
                    val k = clarityAmt * (4f * u * (1f - u))
                    val nr = (r * ltm + (r - br) * k).toInt().coerceIn(0, 255)
                    val ng = (g * ltm + (g - bgv) * k).toInt().coerceIn(0, 255)
                    val nb = (bl * ltm + (bl - bb) * k).toInt().coerceIn(0, 255)
                    srcRow[x] = (c and -0x1000000) or (nr shl 16) or (ng shl 8) or nb
                }
                bg.setPixels(srcRow, 0, w, 0, y, w, 1)
            }
            lowFreq.recycle()
        } catch (_: Throwable) {}
    }

    private fun applyChromaNoiseReduction(bmp: Bitmap) {
        try {
            val w = bmp.width
            val h = bmp.height
            if (w < 64 || h < 64) return
            val sw = (w / 4).coerceAtLeast(16)
            val sh = (h / 4).coerceAtLeast(16)
            val small = Bitmap.createScaledBitmap(bmp, sw, sh, true)
            val ref = Bitmap.createScaledBitmap(small, w, h, true)
            small.recycle()

            val srcRow = IntArray(w)
            val refRow = IntArray(w)
            for (y in 0 until h) {
                bmp.getPixels(srcRow, 0, w, 0, y, w, 1)
                ref.getPixels(refRow, 0, w, 0, y, w, 1)
                for (x in 0 until w) {
                    val c = srcRow[x]
                    val b = refRow[x]
                    val r = (c ushr 16) and 0xFF
                    val g = (c ushr 8) and 0xFF
                    val bl = c and 0xFF
                    val br = (b ushr 16) and 0xFF
                    val bgv = (b ushr 8) and 0xFF
                    val bb = b and 0xFF

                    val yOrig = (r * 77 + g * 150 + bl * 29) shr 8
                    val yRef = (br * 77 + bgv * 150 + bb * 29) shr 8
                    val edgeDiff = abs(yOrig - yRef)
                    if (edgeDiff >= 12) continue
                    val wBlend = 0.26f * (1f - edgeDiff / 12f)
                    val dr = (r - yOrig) + ((br - yRef) - (r - yOrig)) * wBlend
                    val dg = (g - yOrig) + ((bgv - yRef) - (g - yOrig)) * wBlend
                    val db = (bl - yOrig) + ((bb - yRef) - (bl - yOrig)) * wBlend
                    val nr = (yOrig + dr + 0.5f).toInt().coerceIn(0, 255)
                    val ng = (yOrig + dg + 0.5f).toInt().coerceIn(0, 255)
                    val nb = (yOrig + db + 0.5f).toInt().coerceIn(0, 255)
                    srcRow[x] = (c and -0x1000000) or (nr shl 16) or (ng shl 8) or nb
                }
                bmp.setPixels(srcRow, 0, w, 0, y, w, 1)
            }
            ref.recycle()
        } catch (_: Throwable) {}
    }

    private fun buildCrispScaledAvatar(src: Bitmap, targetW: Int, targetH: Int): Bitmap? {
        return try {
            val maxSide = 2400f
            val scaleCap = minOf(1f, maxSide / maxOf(targetW, targetH).coerceAtLeast(1))
            val w = (targetW * scaleCap).toInt().coerceIn(src.width, 2400)
            val h = (targetH * scaleCap).toInt().coerceIn(src.height, 2400)
            val scaled = Bitmap.createScaledBitmap(src, w, h, true)
            val out = scaled.copy(Bitmap.Config.ARGB_8888, true)
            if (scaled !== src) scaled.recycle()

            var prev = IntArray(w)
            var cur = IntArray(w)
            var next = IntArray(w)
            val outRow = IntArray(w)
            out.getPixels(prev, 0, w, 0, 0, w, 1)
            out.getPixels(cur, 0, w, 0, 1, w, 1)
            val strength = 0.56f
            for (y in 1 until h - 1) {
                out.getPixels(next, 0, w, 0, y + 1, w, 1)
                outRow[0] = cur[0]
                outRow[w - 1] = cur[w - 1]
                for (x in 1 until w - 1) {
                    val c = cur[x]
                    val a = (c ushr 24) and 0xFF
                    if (a < 60) {
                        outRow[x] = c
                        continue
                    }
                    val r = (c ushr 16) and 0xFF
                    val g = (c ushr 8) and 0xFF
                    val b = c and 0xFF
                    val lC = (r * 77 + g * 150 + b * 29) shr 8
                    val pU = prev[x]; val pD = next[x]; val pL = cur[x - 1]; val pR = cur[x + 1]
                    val lAvg = (
                        (((pU ushr 16) and 0xFF) * 77 + ((pU ushr 8) and 0xFF) * 150 + (pU and 0xFF) * 29) +
                        (((pD ushr 16) and 0xFF) * 77 + ((pD ushr 8) and 0xFF) * 150 + (pD and 0xFF) * 29) +
                        (((pL ushr 16) and 0xFF) * 77 + ((pL ushr 8) and 0xFF) * 150 + (pL and 0xFF) * 29) +
                        (((pR ushr 16) and 0xFF) * 77 + ((pR ushr 8) and 0xFF) * 150 + (pR and 0xFF) * 29)
                    ) shr 10
                    val diff = lC - lAvg
                    if (abs(diff) <= 2) {
                        outRow[x] = c
                    } else {
                        val delta = (diff * strength).toInt().coerceIn(-30, 30)
                        val nr = (r + delta).coerceIn(0, 255)
                        val ng = (g + delta).coerceIn(0, 255)
                        val nb = (b + delta).coerceIn(0, 255)
                        outRow[x] = (a shl 24) or (nr shl 16) or (ng shl 8) or nb
                    }
                }
                out.setPixels(outRow, 0, w, 0, y, w, 1)
                val tmp = prev; prev = cur; cur = next; next = tmp
            }
            out
        } catch (_: Throwable) {
            null
        }
    }

    private fun applyFineDetailSharpening(bmp: Bitmap) {
        try {
            val w = bmp.width
            val h = bmp.height
            if (w < 64 || h < 64) return
            var prev = IntArray(w)
            var cur = IntArray(w)
            var next = IntArray(w)
            val outRow = IntArray(w)
            bmp.getPixels(prev, 0, w, 0, 0, w, 1)
            bmp.getPixels(cur, 0, w, 0, 1, w, 1)
            val strength = 0.24f
            for (y in 1 until h - 1) {
                bmp.getPixels(next, 0, w, 0, y + 1, w, 1)
                outRow[0] = cur[0]
                outRow[w - 1] = cur[w - 1]
                for (x in 1 until w - 1) {
                    val c = cur[x]
                    val r = (c ushr 16) and 0xFF
                    val g = (c ushr 8) and 0xFF
                    val b = c and 0xFF
                    val lC = (r * 77 + g * 150 + b * 29) shr 8

                    val pU = prev[x]; val pD = next[x]; val pL = cur[x - 1]; val pR = cur[x + 1]
                    val lAvg = (
                        (((pU ushr 16) and 0xFF) * 77 + ((pU ushr 8) and 0xFF) * 150 + (pU and 0xFF) * 29) +
                        (((pD ushr 16) and 0xFF) * 77 + ((pD ushr 8) and 0xFF) * 150 + (pD and 0xFF) * 29) +
                        (((pL ushr 16) and 0xFF) * 77 + ((pL ushr 8) and 0xFF) * 150 + (pL and 0xFF) * 29) +
                        (((pR ushr 16) and 0xFF) * 77 + ((pR ushr 8) and 0xFF) * 150 + (pR and 0xFF) * 29)
                    ) shr 10

                    val diff = lC - lAvg
                    if (abs(diff) <= 2) {
                        outRow[x] = c
                    } else {
                        val delta = (diff * strength).toInt().coerceIn(-18, 18)
                        val nr = (r + delta).coerceIn(0, 255)
                        val ng = (g + delta).coerceIn(0, 255)
                        val nb = (b + delta).coerceIn(0, 255)
                        outRow[x] = (c and -0x1000000) or (nr shl 16) or (ng shl 8) or nb
                    }
                }
                bmp.setPixels(outRow, 0, w, 0, y, w, 1)
                val tmp = prev
                prev = cur
                cur = next
                next = tmp
            }
        } catch (_: Throwable) {}
    }

    private fun getOrBuild3DLut17(style: ColorStyle): ByteArray {
        colorLut3DCache[style]?.let { return it }
        val n = 17
        val data = ByteArray(n * n * n * 3)
        val agxAmt = when (style) {
            ColorStyle.FUJI_AIRY -> 0.34f
            ColorStyle.ZEISS_NATURAL -> 0.28f
            ColorStyle.LEICA_FILM -> 0.36f
            ColorStyle.JP_PASTEL -> 0.42f
            ColorStyle.OEM_NATIVE -> 0f
        }
        var idx = 0
        for (ri in 0 until n) {
            val rIn = ri / 16f
            for (gi in 0 until n) {
                val gIn = gi / 16f
                for (bi in 0 until n) {
                    val bIn = bi / 16f
                    val luma = 0.299f * rIn + 0.587f * gIn + 0.114f * bIn

                    val hiDesat = (((luma - 0.72f) / 0.28f).coerceIn(0f, 1f).toDouble().pow(1.6)).toFloat() * agxAmt
                    var r = rIn * (1f - hiDesat) + luma * hiDesat
                    var g = gIn * (1f - hiDesat) + luma * hiDesat
                    var b = bIn * (1f - hiDesat) + luma * hiDesat

                    val greenW = ((gIn - maxOf(rIn, bIn)) * 2.2f).coerceIn(0f, 1f)
                    val blueW = ((bIn - maxOf(rIn, gIn)) * 2.2f).coerceIn(0f, 1f)
                    val redW = ((rIn - maxOf(gIn, bIn)) * 2.0f).coerceIn(0f, 1f)
                    val skinW = (((rIn - bIn) * 1.8f).coerceIn(0f, 1f)) * (((gIn - bIn) * 2.4f).coerceIn(0f, 1f)) * (1f - redW * 0.7f)
                    val shW = (1f - luma * 2.2f).coerceIn(0f, 1f).toDouble().pow(1.5).toFloat()
                    val hiW = ((luma - 0.56f) / 0.44f).coerceIn(0f, 1f).toDouble().pow(1.5).toFloat()

                    when (style) {
                        ColorStyle.FUJI_AIRY -> {
                            r += -0.032f * greenW - 0.015f * blueW - 0.014f * shW + 0.006f * hiW - 0.010f * skinW
                            g += -0.008f * greenW + 0.014f * blueW + 0.004f * shW + 0.004f * hiW + 0.003f * skinW
                            b += 0.026f * greenW - 0.010f * blueW + 0.018f * shW + 0.003f * hiW + 0.008f * skinW
                        }
                        ColorStyle.ZEISS_NATURAL -> {
                            r += -0.012f * greenW - 0.005f * shW + 0.003f * hiW - 0.008f * skinW
                            g += 0.004f * greenW + 0.002f * hiW
                            b += 0.008f * greenW + 0.006f * shW + 0.006f * skinW
                        }
                        ColorStyle.LEICA_FILM -> {
                            r += -0.038f * greenW - 0.022f * shW + 0.016f * hiW - 0.005f * redW - 0.006f * skinW
                            g += -0.014f * greenW - 0.004f * shW + 0.007f * hiW
                            b += 0.016f * greenW + 0.024f * shW - 0.012f * hiW + 0.004f * skinW
                        }
                        ColorStyle.JP_PASTEL -> {
                            r += -0.024f * greenW - 0.018f * shW + 0.008f * hiW - 0.012f * skinW
                            g += 0.006f * greenW + 0.008f * shW + 0.005f * hiW + 0.002f * skinW
                            b += 0.030f * greenW + 0.028f * shW + 0.007f * hiW + 0.014f * skinW
                        }
                        ColorStyle.OEM_NATIVE -> {}
                    }

                    data[idx++] = (r.coerceIn(0f, 1f) * 255f + 0.5f).toInt().toByte()
                    data[idx++] = (g.coerceIn(0f, 1f) * 255f + 0.5f).toInt().toByte()
                    data[idx++] = (b.coerceIn(0f, 1f) * 255f + 0.5f).toInt().toByte()
                }
            }
        }
        colorLut3DCache[style] = data
        return data
    }

    private fun applySubtleHalation(bmp: Bitmap, style: ColorStyle) {
        val strength = when (style) {
            ColorStyle.FUJI_AIRY -> 0.055f
            ColorStyle.ZEISS_NATURAL -> 0.028f
            ColorStyle.LEICA_FILM -> 0.080f
            ColorStyle.JP_PASTEL -> 0.072f
            ColorStyle.OEM_NATIVE -> 0f
        }
        if (strength <= 0.005f) return
        try {
            val w = bmp.width
            val h = bmp.height
            val sw = (w / 20).coerceAtLeast(16)
            val sh = (h / 20).coerceAtLeast(16)
            val small = Bitmap.createScaledBitmap(bmp, sw, sh, true)
            val sPx = IntArray(sw * sh)
            small.getPixels(sPx, 0, sw, 0, 0, sw, sh)
            var hasBright = false
            for (i in sPx.indices) {
                val c = sPx[i]
                val lum = (((c ushr 16) and 0xFF) * 77 + ((c ushr 8) and 0xFF) * 150 + (c and 0xFF) * 29) shr 8
                val hi = ((lum - 224) * 8).coerceIn(0, 255)
                if (hi > 0) hasBright = true
                sPx[i] = (0xFF shl 24) or (hi shl 16) or (hi shl 8) or hi
            }
            if (!hasBright) {
                small.recycle()
                return
            }
            small.setPixels(sPx, 0, sw, 0, 0, sw, sh)
            val glow = Bitmap.createScaledBitmap(small, w, h, true)
            small.recycle()

            val row = IntArray(w)
            val gRow = IntArray(w)
            val rK = strength * 1.00f
            val gK = strength * 0.62f
            val bK = strength * 0.38f
            for (y in 0 until h) {
                bmp.getPixels(row, 0, w, 0, y, w, 1)
                glow.getPixels(gRow, 0, w, 0, y, w, 1)
                for (x in 0 until w) {
                    val hv = gRow[x] and 0xFF
                    if (hv <= 2) continue
                    val c = row[x]
                    val nr = (((c ushr 16) and 0xFF) + (hv * rK).toInt()).coerceAtMost(255)
                    val ng = (((c ushr 8) and 0xFF) + (hv * gK).toInt()).coerceAtMost(255)
                    val nb = ((c and 0xFF) + (hv * bK).toInt()).coerceAtMost(255)
                    row[x] = (c and -0x1000000) or (nr shl 16) or (ng shl 8) or nb
                }
                bmp.setPixels(row, 0, w, 0, y, w, 1)
            }
            glow.recycle()
        } catch (_: Throwable) {}
    }

    private fun applyComputationalPhotoFinish(bmp: Bitmap, env: EnvLight, style: ColorStyle) {
        try {
            val w = bmp.width
            val h = bmp.height
            if (w > 16 && h > 16) {
                val pw = 128
                val ph = (128f * h / w).toInt().coerceIn(64, 240)
                val probe = Bitmap.createScaledBitmap(bmp, pw, ph, true)
                val pBuf = IntArray(pw * ph)
                probe.getPixels(pBuf, 0, pw, 0, 0, pw, ph)
                probe.recycle()
                val hist = IntArray(256)
                for (px in pBuf) {
                    val y = (((px ushr 16) and 0xFF) * 77 + ((px ushr 8) and 0xFF) * 150 + (px and 0xFF) * 29) shr 8
                    hist[y.coerceIn(0, 255)]++
                }
                val total = pBuf.size
                val t02 = (total * 0.02f).toInt()
                val t50 = (total * 0.50f).toInt()
                val t98 = (total * 0.98f).toInt()
                var acc = 0
                var p02 = 10
                var p50 = 138
                var p98 = 245
                var f02 = false
                var f50 = false
                for (i in 0..255) {
                    acc += hist[i]
                    if (!f02 && acc >= t02) { p02 = i; f02 = true }
                    if (!f50 && acc >= t50) { p50 = i; f50 = true }
                    if (acc >= t98) { p98 = i; break }
                }

                val targetMid: Float
                val sAmt: Float
                val vibStrength: Float
                val vigAlpha: Int
                when (style) {
                    ColorStyle.FUJI_AIRY -> { targetMid = 0.60f; sAmt = 0.20f; vibStrength = 0.24f; vigAlpha = 20 }
                    ColorStyle.ZEISS_NATURAL -> { targetMid = 0.58f; sAmt = 0.24f; vibStrength = 0.22f; vigAlpha = 18 }
                    ColorStyle.LEICA_FILM -> { targetMid = 0.54f; sAmt = 0.32f; vibStrength = 0.28f; vigAlpha = 38 }
                    ColorStyle.JP_PASTEL -> { targetMid = 0.63f; sAmt = 0.14f; vibStrength = 0.18f; vigAlpha = 14 }
                    ColorStyle.OEM_NATIVE -> { targetMid = 0.58f; sAmt = 0.0f; vibStrength = 0.0f; vigAlpha = 0 }
                }

                val blackCut = (((p02 / 255f) - 0.055f) * 0.35f).coerceIn(0f, 0.045f)
                val whitePt = (1f - (1f - (p98 / 255f)) * 0.68f).coerceIn(0.84f, 0.99f)
                val span = (whitePt - blackCut).coerceAtLeast(0.68f)
                val p50Norm = (p50 / 255f).coerceIn(0.22f, 0.80f)
                val gamma = (ln(targetMid.toDouble()) / ln(p50Norm.toDouble())).toFloat()
                    .coerceIn(0.76f, if (style == ColorStyle.LEICA_FILM) 1.15f else 1.10f)

                val lumaRatioLut = FloatArray(256)
                for (i in 0..255) {
                    val u = i / 255f
                    val norm = ((u - blackCut) / span).coerceIn(0f, 1f)
                    val gam = (norm + 1e-5f).toDouble().pow(gamma.toDouble()).toFloat().coerceIn(0f, 1f)
                    val sc = gam * gam * (3f - 2f * gam)
                    val lOut = (gam * (1f - sAmt) + sc * sAmt).coerceIn(0f, 1f)
                    lumaRatioLut[i] = if (i > 1) (lOut / u).coerceIn(0.55f, 1.58f) else 1f
                }

                val lut = getOrBuild3DLut17(style)
                val strideR = 17 * 17 * 3
                val strideG = 17 * 3
                val scale16 = 16f / 255f

                val row = IntArray(w)
                for (y in 0 until h) {
                    bmp.getPixels(row, 0, w, 0, y, w, 1)
                    for (x in 0 until w) {
                        val c = row[x]
                        val a = c and -0x1000000
                        val r0 = (c ushr 16) and 0xFF
                        val g0 = (c ushr 8) and 0xFF
                        val b0 = c and 0xFF

                        val lum0 = ((r0 * 77 + g0 * 150 + b0 * 29) shr 8).coerceIn(0, 255)
                        val ratio = lumaRatioLut[lum0]
                        var rf = (r0 * ratio).coerceIn(0f, 255f)
                        var gf = (g0 * ratio).coerceIn(0f, 255f)
                        var bf = (b0 * ratio).coerceIn(0f, 255f)

                        val mx = maxOf(rf, maxOf(gf, bf))
                        val mn = minOf(rf, minOf(gf, bf))
                        val sat = if (mx > 1f) (mx - mn) / mx else 0f
                        val warmGuard = ((rf - bf) * (1f / 255f)).coerceIn(0f, 1f)
                        val boost = 1f + vibStrength * (1f - sat) * (1f - 0.50f * warmGuard)
                        val lCur = 0.299f * rf + 0.587f * gf + 0.114f * bf
                        rf = (lCur + (rf - lCur) * boost).coerceIn(0f, 255f)
                        gf = (lCur + (gf - lCur) * boost).coerceIn(0f, 255f)
                        bf = (lCur + (bf - lCur) * boost).coerceIn(0f, 255f)

                        val rs = rf * scale16
                        val gs = gf * scale16
                        val bs = bf * scale16
                        val ri = rs.toInt().coerceIn(0, 15)
                        val gi = gs.toInt().coerceIn(0, 15)
                        val bi = bs.toInt().coerceIn(0, 15)
                        val fr = rs - ri
                        val fg = gs - gi
                        val fb = bs - bi
                        val i000 = ri * strideR + gi * strideG + bi * 3
                        val i100 = i000 + strideR
                        val i010 = i000 + strideG
                        val i110 = i100 + strideG
                        val i001 = i000 + 3
                        val i101 = i100 + 3
                        val i011 = i010 + 3
                        val i111 = i110 + 3

                        val nr = trilinearLut(lut, i000, i100, i010, i110, i001, i101, i011, i111, 0, fr, fg, fb)
                        val ng = trilinearLut(lut, i000, i100, i010, i110, i001, i101, i011, i111, 1, fr, fg, fb)
                        val nb = trilinearLut(lut, i000, i100, i010, i110, i001, i101, i011, i111, 2, fr, fg, fb)
                        row[x] = a or (nr shl 16) or (ng shl 8) or nb
                    }
                    bmp.setPixels(row, 0, w, 0, y, w, 1)
                }

                applySubtleHalation(bmp, style)

                val c = Canvas(bmp)
                val maxR = maxOf(w, h) * 0.72f
                val vigPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = RadialGradient(
                        w * 0.5f, h * 0.48f, maxR.coerceAtLeast(1f),
                        intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, Color.argb(vigAlpha, 10, 10, 14)),
                        floatArrayOf(0f, 0.64f, 1f),
                        Shader.TileMode.CLAMP,
                    )
                }
                c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), vigPaint)

                if (env.luma < 0.36f) {
                    val rnd = Random(System.currentTimeMillis())
                    val grainPaint = Paint().apply { strokeWidth = 1.4f }
                    for (i in 0 until 420) {
                        val v = if (rnd.nextBoolean()) 230 else 18
                        grainPaint.color = Color.argb(9, v, v, v)
                        c.drawPoint(rnd.nextFloat() * w, rnd.nextFloat() * h, grainPaint)
                    }
                }
            }
        } catch (_: Throwable) {}
    }

    private fun trilinearLut(
        lut: ByteArray,
        i000: Int, i100: Int, i010: Int, i110: Int,
        i001: Int, i101: Int, i011: Int, i111: Int,
        ch: Int, fr: Float, fg: Float, fb: Float,
    ): Int {
        val c00 = (lut[i000 + ch].toInt() and 0xFF) * (1f - fr) + (lut[i100 + ch].toInt() and 0xFF) * fr
        val c10 = (lut[i010 + ch].toInt() and 0xFF) * (1f - fr) + (lut[i110 + ch].toInt() and 0xFF) * fr
        val c01 = (lut[i001 + ch].toInt() and 0xFF) * (1f - fr) + (lut[i101 + ch].toInt() and 0xFF) * fr
        val c11 = (lut[i011 + ch].toInt() and 0xFF) * (1f - fr) + (lut[i111 + ch].toInt() and 0xFF) * fr
        val c0 = c00 * (1f - fg) + c10 * fg
        val c1 = c01 * (1f - fg) + c11 * fg
        return (c0 * (1f - fb) + c1 * fb + 0.5f).toInt().coerceIn(0, 255)
    }

    private fun saveBitmapToGallery(bmp: Bitmap): String? {
        return try {
            val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val name = "Partita_AR_$ts.jpg"
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Partita")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
            }
            val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
            contentResolver.openOutputStream(uri)?.use { out ->
                bmp.compress(Bitmap.CompressFormat.JPEG, 96, out)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                contentResolver.update(uri, values, null, null)
            }
            name
        } catch (_: Throwable) {
            null
        }
    }

    private fun updateLiveSceneToggleUi() {
        liveSceneToggleBtn.text = if (attachLiveSceneOn) "聊带底图：开" else "聊带底图：关"
        applyPillStyle(liveSceneToggleBtn, UiIcons.Kind.EYE, gold = attachLiveSceneOn)
        chatInput.hint = if (attachLiveSceneOn) "直接和她说（自动带当前实景底图）…" else "对着实景里的她说句话…"
    }

    private fun sendChat() {
        val text = chatInput.text?.toString()?.trim().orEmpty()
        if (text.isEmpty()) return
        val shouldAttach = attachLiveSceneOn && !PhoneService.privacy
        val rawBg: Bitmap? = if (shouldAttach) {
            try { captureCorrectedPreviewBitmap(720) } catch (_: Throwable) { null }
        } else null

        chatInput.setText("")
        showBubble(if (rawBg != null) "收到，正看着你眼前这幕思考中…" else "思考中…", 6000L)
        bounceAvatar()

        if (rawBg == null) {
            if (!PhoneService.sendChatText(text)) {
                toast("当前未连上电脑大脑（请确认中继或局域网在线）")
            }
            return
        }

        Thread {
            val jpeg: ByteArray? = try {
                val maxSide = 720
                val ratio = minOf(maxSide.toFloat() / rawBg.width, maxSide.toFloat() / rawBg.height, 1f)
                val scaled = if (ratio < 1f) {
                    Bitmap.createScaledBitmap(
                        rawBg,
                        (rawBg.width * ratio).toInt().coerceAtLeast(1),
                        (rawBg.height * ratio).toInt().coerceAtLeast(1),
                        true,
                    )
                } else rawBg
                val out = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.JPEG, 72, out)
                if (scaled !== rawBg) scaled.recycle()
                rawBg.recycle()
                out.toByteArray()
            } catch (_: Throwable) {
                try { rawBg.recycle() } catch (_: Throwable) {}
                null
            }
            val ok = PhoneService.sendChatTextWithImage(text, jpeg, "AR实景底图")
            if (!ok) {
                mainHandler.post { toast("当前未连上电脑大脑（请确认中继或局域网在线）") }
            }
        }.start()
    }

    private fun captureAndLook() {
        if (PhoneService.privacy) { toast("隐私模式已开启，实景回传已拦截"); return }
        val bmp = textureView.bitmap ?: run { toast("实景画面尚未就绪"); return }
        try {
            val maxSide = 960
            val ratio = minOf(maxSide.toFloat() / bmp.width, maxSide.toFloat() / bmp.height, 1f)
            val scaled = if (ratio < 1f) {
                Bitmap.createScaledBitmap(bmp, (bmp.width * ratio).toInt().coerceAtLeast(1), (bmp.height * ratio).toInt().coerceAtLeast(1), true)
            } else bmp
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 80, out)
            if (scaled !== bmp) scaled.recycle()
            bmp.recycle()
            if (PhoneService.sendCameraLook(out.toByteArray(), "我在 AR 里指给你看眼前这个，你觉得怎么样？")) {
                showBubble("收到！我正仔细看你眼前这一幕…", 6000L)
                bounceAvatar()
            } else toast("发送失败：当前未连上大脑")
        } catch (_: Throwable) { toast("拍照失败") }
    }

    private fun refreshStateFromService() {
        val formTag = if (PhoneService.arAvatarBodyForm == "chibi") "团子" else "人形"
        val faceTag = if (useFrontCamera && hasFace) " · 已锁人脸" else ""
        val lockTag = if (isWorldLockActive()) " · 空间钉住" else ""
        val extTag = if (activeExtensionLabel.isNotEmpty()) " · $activeExtensionLabel" else ""
        val voiceTag = when {
            PhoneService.talkOn -> " · 语音对话中"
            PhoneService.companionOn -> " · 一直听"
            else -> ""
        }
        statusPill.text = "● ${PhoneService.arAvatarLabel.ifBlank { "Partita" }}（$formTag$faceTag$lockTag$extTag$voiceTag）"

        if (lastTalkUiOn != PhoneService.talkOn) {
            lastTalkUiOn = PhoneService.talkOn
            val d = resources.displayMetrics.density
            voiceTalkBtn.setImageDrawable(
                UiIcons.drawable(
                    if (PhoneService.talkOn) UiIcons.Kind.STOP else UiIcons.Kind.MIC,
                    if (PhoneService.talkOn) Color.parseColor("#18120B") else Color.parseColor("#F5F2EA"),
                    dp(17),
                    1.85f,
                    d,
                ),
            )
            voiceTalkBtn.background = roundRect(
                if (PhoneService.talkOn) themeAccentColor else Color.argb(185, 28, 31, 40),
                if (PhoneService.talkOn) Color.argb(220, 255, 240, 212) else accentAlpha(110),
                dp(99),
            )
        }
        if (lastCompanionUiOn != PhoneService.companionOn) {
            lastCompanionUiOn = PhoneService.companionOn
            rebuildPoseChips()
        }

        if (PhoneService.arAvatarVersion != lastAvatarVer) {
            lastAvatarVer = PhoneService.arAvatarVersion
            poseBitmapCache.clear()
            loadAvatarBitmap(activePose)
            rebuildPoseChips()
        }
        if (PhoneService.arReactionVersion != lastReactionVer) {
            lastReactionVer = PhoneService.arReactionVersion
            if (PhoneService.arAvatarReactionAt > lastReactionAt && PhoneService.arAvatarReactionText.isNotEmpty()) {
                lastReactionAt = PhoneService.arAvatarReactionAt
                showBubble(PhoneService.arAvatarReactionText, 5500L)
                bounceAvatar()
                startTalkLipSync(PhoneService.arAvatarReactionText.length)
            }
        }
        if (PhoneService.talkVersion != lastTalkVer) {
            lastTalkVer = PhoneService.talkVersion
            val latestBot = synchronized(PhoneService.chatItems) {
                PhoneService.chatItems.lastOrNull { !it.isUser && it.text.isNotBlank() }?.text
            }
            if (!latestBot.isNullOrBlank()) {
                showBubble(latestBot, 6500L)
                bounceAvatar()
                startTalkLipSync(latestBot.length)
            }
        }
    }

    private fun decodeAvatarFileSafe(f: java.io.File): Bitmap? {
        if (!f.exists() || f.length() <= 32L) return null
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(f.absolutePath, bounds)
            val longSide = maxOf(bounds.outWidth, bounds.outHeight)
            if (longSide > 0) {
                var sample = 1
                while (longSide / sample > 2048) sample *= 2
                BitmapFactory.decodeFile(f.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
            } else {
                BitmapFactory.decodeFile(f.absolutePath)
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun decodeStateBitmap(state: String): Bitmap? {
        val key = state.lowercase(Locale.US).trim().ifEmpty { "idle" }
        val cached = poseBitmapCache[key]?.takeIf { !it.isRecycled }
        if (cached != null) return cached
        val f = PhoneService.arAvatarStateFile(this, key)
        return decodeAvatarFileSafe(f)?.also { poseBitmapCache[key] = it }
    }

    private fun loadAvatarBitmap(pose: String, smoothFade: Boolean = false) {
        val requested = pose.lowercase(Locale.US).trim().ifEmpty { "idle" }
        val candidates = buildList {
            add(requested)
            add("idle")
            add("default")
            add("neutral")
            PhoneService.cachedArAvatarStates(this@ArCompanionActivity)
                .filter { it != "blink" && it != "talk" }
                .forEach { add(it) }
        }.distinct()

        var bmp: Bitmap? = null
        for (st in candidates) {
            val got = decodeStateBitmap(st)
            if (got != null) {
                bmp = got
                break
            }
        }
        if (bmp != null) {
            val changed = bmp !== currentAvatarBitmap
            currentAvatarBitmap = bmp
            if (smoothFade && changed) {
                avatarImage.animate().cancel()
                avatarImage.alpha = 0.84f
                avatarImage.setImageBitmap(bmp)
                avatarImage.animate().alpha(1f).setDuration(180L).start()
            } else {
                avatarImage.setImageBitmap(bmp)
            }
            return
        }
        avatarImage.setImageResource(android.R.drawable.sym_def_app_icon)
    }

    private fun wrapRad(rad: Float): Float {
        var a = rad
        while (a > PI.toFloat()) a -= (2.0 * PI).toFloat()
        while (a < -PI.toFloat()) a += (2.0 * PI).toFloat()
        return a
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type == Sensor.TYPE_ACCELEROMETER) {
            val ax = event.values[0]; val ay = event.values[1]; val az = event.values[2]
            currentPitchDeg = Math.toDegrees(atan2(az.toDouble(), sqrt((ax * ax + ay * ay).toDouble()))).toFloat()
            if (activeFraming == FramingMode.REAR_CHECKIN) {
                updateRearPerspectiveScale()
                applyAnchorTransform()
            }
            return
        }
        if (event.sensor.type == Sensor.TYPE_GAME_ROTATION_VECTOR || event.sensor.type == Sensor.TYPE_ROTATION_VECTOR) {
            if (shutterFrozen || frozenPhotoBitmap != null) return
            SensorManager.getRotationMatrixFromVector(rotMatrix, event.values)
            val rot = currentDisplayRotation()
            val (axisX, axisY) = when (rot) {
                Surface.ROTATION_90 -> SensorManager.AXIS_Y to SensorManager.AXIS_MINUS_X
                Surface.ROTATION_270 -> SensorManager.AXIS_MINUS_Y to SensorManager.AXIS_X
                Surface.ROTATION_180 -> SensorManager.AXIS_MINUS_X to SensorManager.AXIS_MINUS_Y
                else -> SensorManager.AXIS_X to SensorManager.AXIS_Y
            }
            SensorManager.remapCoordinateSystem(rotMatrix, axisX, axisY, remappedRotMatrix)
            val camMatrix = FloatArray(9)
            SensorManager.remapCoordinateSystem(remappedRotMatrix, SensorManager.AXIS_X, SensorManager.AXIS_Z, camMatrix)
            SensorManager.getOrientation(camMatrix, orientAngles)
            val yaw = orientAngles[0]
            val pitch = orientAngles[1]
            val roll = orientAngles[2]

            if (isWorldLockActive()) {
                if (!worldAnchorLocked) {
                    anchorYawRad = yaw
                    anchorPitchRad = pitch
                    worldAnchorLocked = true
                }
                val dYaw = wrapRad(yaw - anchorYawRad)
                val dPitch = wrapRad(pitch - anchorPitchRad)
                val w = (rootStage.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels).toFloat()
                val h = (rootStage.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels).toFloat()
                val land = w > h
                val hFovRad = Math.toRadians(if (land) 68.0 else 54.0).toFloat()
                val vFovRad = Math.toRadians(if (land) 44.0 else 72.0).toFloat()
                val targetX = (-dYaw / hFovRad * w).coerceIn(-w * 1.15f, w * 1.15f)
                val targetY = (dPitch / vFovRad * h).coerceIn(-h * 0.72f, h * 0.72f)
                worldShiftX = worldShiftX * 0.72f + targetX * 0.28f
                worldShiftY = worldShiftY * 0.72f + targetY * 0.28f
                val dYawDeg = Math.toDegrees(dYaw.toDouble()).toFloat()
                val dPitchDeg = Math.toDegrees(dPitch.toDouble()).toFloat()
                tilt25DY = (tilt25DY * 0.76f + (-dYawDeg * 0.45f).coerceIn(-16f, 16f) * 0.24f)
                tilt25DX = (tilt25DX * 0.76f + (dPitchDeg * 0.28f).coerceIn(-10f, 10f) * 0.24f)
                val rollDeg = Math.toDegrees(roll.toDouble()).toFloat()
                rollStabilizeDeg = (rollStabilizeDeg * 0.80f + (-rollDeg * 0.35f).coerceIn(-12f, 12f) * 0.20f)
                applyAnchorTransform()
            } else {
                val rollDeg = Math.toDegrees(roll.toDouble()).toFloat()
                val pitchDeg = Math.toDegrees(pitch.toDouble()).toFloat()
                tilt25DY = (tilt25DY * 0.82f + (rollDeg * 0.32f).coerceIn(-12f, 12f) * 0.18f)
                tilt25DX = (tilt25DX * 0.82f + (pitchDeg * 0.20f).coerceIn(-7f, 7f) * 0.18f)
                rollStabilizeDeg = 0f
                applyAnchorTransform()
            }
            return
        }
        if (event.sensor.type != Sensor.TYPE_GYROSCOPE) return
        val gx = event.values[0]
        val gy = event.values[1]
        val gz = event.values[2]
        val omega = sqrt((gx * gx + gy * gy + gz * gz).toDouble()).toFloat()
        val nowMs = System.currentTimeMillis()
        if (!shutterBusy && !shutterFrozen && frozenPhotoBitmap == null && omega > 4.2f && nowMs - lastShakeReactAt > 8_000L) {
            lastShakeReactAt = nowMs
            mainHandler.post { triggerShakeReaction() }
        }
        if (lastGyroNs != 0L) {
            val dt = ((event.timestamp - lastGyroNs) / 1_000_000_000f).coerceIn(0f, 0.1f)
            if (!isWorldLockActive()) {
                val swayAmp = if (activeFraming == FramingMode.SHOULDER_CHIBI) 260 else 190
                parallaxX = (parallaxX * 0.965f - gy * dt * dp(swayAmp)).coerceIn(-dp(72).toFloat(), dp(72).toFloat())
                parallaxY = (parallaxY * 0.965f + gx * dt * dp(swayAmp - 20)).coerceIn(-dp(48).toFloat(), dp(48).toFloat())
                if (!hasGameRotSensor) {
                    tilt25DY = (tilt25DY * 0.92f + (-gy * 4.5f).coerceIn(-12f, 12f) * 0.08f)
                    tilt25DX = (tilt25DX * 0.92f + (gx * 3.5f).coerceIn(-7f, 7f) * 0.08f)
                }
                applyAnchorTransform()
            } else if (!hasGameRotSensor) {
                val w = (rootStage.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels).toFloat()
                val h = (rootStage.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels).toFloat()
                worldShiftX = (worldShiftX + gy * dt * w * 0.95f).coerceIn(-w * 1.1f, w * 1.1f)
                worldShiftY = (worldShiftY + gx * dt * h * 0.85f).coerceIn(-h * 0.7f, h * 0.7f)
                applyAnchorTransform()
            }
        }
        lastGyroNs = event.timestamp
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    private fun startCamThread() {
        if (camThread != null) return
        camThread = HandlerThread("ArCamThread").apply { start() }
        camHandler = Handler(camThread!!.looper)
    }

    private fun stopCamThread() {
        camThread?.quitSafely()
        camThread = null
        camHandler = null
    }

    private fun reopenCamera() {
        closeCameraSync()
        hasFace = false
        if (textureView.isAvailable) openCamera(textureView.surfaceTexture!!)
    }

    private fun configurePreviewTransform(viewW: Int, viewH: Int) {
        if (viewW <= 0 || viewH <= 0) return
        val rotation = currentDisplayRotation()
        val matrix = Matrix()
        val centerX = viewW * 0.5f
        val centerY = viewH * 0.5f

        if (rotation == Surface.ROTATION_90 || rotation == Surface.ROTATION_270) {
            val viewRect = RectF(0f, 0f, viewW.toFloat(), viewH.toFloat())
            val bufferRect = RectF(0f, 0f, previewBufferH.toFloat(), previewBufferW.toFloat())
            bufferRect.offset(centerX - bufferRect.centerX(), centerY - bufferRect.centerY())
            matrix.setRectToRect(viewRect, bufferRect, Matrix.ScaleToFit.FILL)
            val scale = maxOf(
                viewH.toFloat() / previewBufferH.coerceAtLeast(1),
                viewW.toFloat() / previewBufferW.coerceAtLeast(1),
            )
            matrix.postScale(scale, scale, centerX, centerY)
            matrix.postRotate((90 * (rotation - 2)).toFloat(), centerX, centerY)
            val viewRatio = viewW.toFloat() / viewH.toFloat()
            val bufRatio = previewBufferW.toFloat() / previewBufferH.coerceAtLeast(1).toFloat()
            previewCropScaleX = if (bufRatio > viewRatio) bufRatio / viewRatio else 1f
            previewCropScaleY = if (bufRatio > viewRatio) 1f else viewRatio / bufRatio
        } else {
            val isRotated = (sensorOrientation % 180) == 90
            val bufW = (if (isRotated) previewBufferH else previewBufferW).coerceAtLeast(1).toFloat()
            val bufH = (if (isRotated) previewBufferW else previewBufferH).coerceAtLeast(1).toFloat()
            val viewRatio = viewW.toFloat() / viewH.toFloat()
            val bufRatio = bufW / bufH
            val scaleX = if (bufRatio > viewRatio) bufRatio / viewRatio else 1f
            val scaleY = if (bufRatio > viewRatio) 1f else viewRatio / bufRatio
            previewCropScaleX = scaleX
            previewCropScaleY = scaleY
            matrix.setScale(scaleX, scaleY, centerX, centerY)
            if (rotation == Surface.ROTATION_180) {
                matrix.postRotate(180f, centerX, centerY)
            }
        }
        textureView.setTransform(matrix)
    }

    private fun captureCorrectedPreviewBitmap(maxLongSide: Int = 1920): Bitmap? {
        val viewW = textureView.width.coerceAtLeast(1)
        val viewH = textureView.height.coerceAtLeast(1)
        val rotation = currentDisplayRotation()
        if (rotation == Surface.ROTATION_90 || rotation == Surface.ROTATION_270) {
            val snap = textureView.bitmap ?: return null
            val longSide = maxOf(snap.width, snap.height)
            return if (longSide <= maxLongSide) snap else {
                val r = maxLongSide.toFloat() / longSide.toFloat()
                Bitmap.createScaledBitmap(
                    snap,
                    (snap.width * r).toInt().coerceAtLeast(1),
                    (snap.height * r).toInt().coerceAtLeast(1),
                    true,
                ).also { if (it !== snap) snap.recycle() }
            }
        }
        val isRotated = (sensorOrientation % 180) == 90
        val nativeW = (if (isRotated) previewBufferH else previewBufferW).coerceAtLeast(1)
        val nativeH = (if (isRotated) previewBufferW else previewBufferH).coerceAtLeast(1)
        val raw = textureView.getBitmap(nativeW, nativeH) ?: return null
        return try {
            val viewRatio = viewW.toFloat() / viewH.toFloat()
            val rawRatio = raw.width.toFloat() / raw.height.toFloat()
            val cropW: Int
            val cropH: Int
            if (rawRatio > viewRatio) {
                cropH = raw.height
                cropW = (raw.height * viewRatio).toInt().coerceIn(1, raw.width)
            } else {
                cropW = raw.width
                cropH = (raw.width / viewRatio).toInt().coerceIn(1, raw.height)
            }
            val left = ((raw.width - cropW) / 2).coerceAtLeast(0)
            val top = ((raw.height - cropH) / 2).coerceAtLeast(0)
            val cropped = Bitmap.createBitmap(raw, left, top, cropW, cropH)
            if (cropped !== raw) raw.recycle()
            val longSide = maxOf(cropped.width, cropped.height)
            if (longSide <= maxLongSide) {
                cropped
            } else {
                val ratio = maxLongSide.toFloat() / longSide.toFloat()
                Bitmap.createScaledBitmap(
                    cropped,
                    (cropped.width * ratio).toInt().coerceAtLeast(1),
                    (cropped.height * ratio).toInt().coerceAtLeast(1),
                    true,
                ).also { if (it !== cropped) cropped.recycle() }
            }
        } catch (_: Throwable) {
            raw
        }
    }

    private fun openCamera(surfaceTexture: SurfaceTexture) {
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return
        if (cameraDevice != null) return
        cameraClosing = false
        try {
            val mgr = getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val targetFacing = if (useFrontCamera) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK
            val camId = mgr.cameraIdList.firstOrNull { id ->
                mgr.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) == targetFacing
            } ?: mgr.cameraIdList.firstOrNull() ?: return
            val chars = mgr.getCameraCharacteristics(camId)
            cameraChars = chars
            sensorActiveArray = chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
            sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: if (useFrontCamera) 270 else 90
            val streamMap = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            val viewW = textureView.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
            val viewH = textureView.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
            val targetLandscapeRatio = maxOf(viewW, viewH).toFloat() / minOf(viewW, viewH).coerceAtLeast(1).toFloat()

            rawImageReader?.close()
            rawImageReader = null
            val preferRawSensorPipeline = false
            val preferCameraExtensions = false
            var hasRawPipeline = false
            if (preferRawSensorPipeline && !useFrontCamera) {
                try {
                    val caps = chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: intArrayOf()
                    if (caps.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW)) {
                        val rawSizes = streamMap?.getOutputSizes(ImageFormat.RAW_SENSOR)
                        val activeW = sensorActiveArray?.width() ?: 4096
                        val activeH = sensorActiveArray?.height() ?: 3072
                        val chosenRaw = rawSizes
                            ?.filter { maxOf(it.width, it.height) in 2400..4600 }
                            ?.minByOrNull { abs(it.width - activeW) + abs(it.height - activeH) }
                            ?: rawSizes?.minByOrNull { abs(it.width - activeW) + abs(it.height - activeH) }
                        if (chosenRaw != null && chosenRaw.width >= 1600 && chosenRaw.height >= 1200) {
                            rawCaptureW = chosenRaw.width
                            rawCaptureH = chosenRaw.height
                            rawImageReader = ImageReader.newInstance(rawCaptureW, rawCaptureH, ImageFormat.RAW_SENSOR, 6).apply {
                                setOnImageAvailableListener({ reader ->
                                    while (true) {
                                        val img = try { reader.acquireNextImage() } catch (_: Throwable) { null } ?: break
                                        try {
                                            if (pendingRawLatch.get() != null) {
                                                val w = img.width
                                                val h = img.height
                                                val plane = img.planes[0]
                                                val buf = plane.buffer.order(ByteOrder.LITTLE_ENDIAN)
                                                val rowStride = plane.rowStride
                                                val shorts = ShortArray(w * h)
                                                if (rowStride == w * 2) {
                                                    buf.asShortBuffer().get(shorts)
                                                } else {
                                                    val rowBytes = ByteArray(w * 2)
                                                    for (y in 0 until h) {
                                                        buf.position(y * rowStride)
                                                        buf.get(rowBytes, 0, w * 2)
                                                        ByteBuffer.wrap(rowBytes).order(ByteOrder.LITTLE_ENDIAN)
                                                            .asShortBuffer().get(shorts, y * w, w)
                                                    }
                                                }
                                                pendingRawFrames.add(RawHdrPlusEngine.RawFrame(w, h, shorts))
                                                pendingRawLatch.get()?.countDown()
                                            }
                                        } catch (_: Throwable) {
                                        } finally {
                                            try { img.close() } catch (_: Throwable) {}
                                        }
                                    }
                                }, camHandler)
                            }
                            hasRawPipeline = true
                        }
                    }
                } catch (_: Throwable) {
                    rawImageReader?.close()
                    rawImageReader = null
                    hasRawPipeline = false
                }
            }

            var chosenExtMode = -1
            var extPrevSizes: List<Size> = emptyList()
            var extJpegSizes: List<Size> = emptyList()
            availableExtRequestKeys = emptySet()
            if (preferCameraExtensions && !useFrontCamera && !hasRawPipeline && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                try {
                    val extChars = mgr.getCameraExtensionCharacteristics(camId)
                    val supported = extChars.supportedExtensions
                    val pick = when {
                        supported.contains(CameraExtensionCharacteristics.EXTENSION_AUTOMATIC) -> CameraExtensionCharacteristics.EXTENSION_AUTOMATIC
                        supported.contains(CameraExtensionCharacteristics.EXTENSION_HDR) -> CameraExtensionCharacteristics.EXTENSION_HDR
                        else -> -1
                    }
                    if (pick != -1) {
                        val pSizes = extChars.getExtensionSupportedSizes(pick, SurfaceTexture::class.java)
                        val jSizes = extChars.getExtensionSupportedSizes(pick, ImageFormat.JPEG)
                        if (pSizes.isNotEmpty() && jSizes.isNotEmpty()) {
                            chosenExtMode = pick
                            extPrevSizes = pSizes
                            extJpegSizes = jSizes
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                availableExtRequestKeys = extChars.getAvailableCaptureRequestKeys(pick)
                            }
                        }
                    }
                } catch (_: Throwable) {}
            }

            val candidates = if (chosenExtMode != -1) extPrevSizes.toTypedArray()
            else (streamMap?.getOutputSizes(SurfaceTexture::class.java) ?: arrayOf(Size(1280, 720)))
            val chosen = candidates
                .filter { it.width in 1280..2400 && it.height in 720..1440 }
                .sortedWith(
                    compareBy<Size> {
                        val diff = abs(it.width.toFloat() / it.height.coerceAtLeast(1) - targetLandscapeRatio)
                        (diff * 12f).toInt()
                    }.thenByDescending { it.width.toLong() * it.height.toLong() },
                )
                .firstOrNull()
                ?: candidates.filter { it.width <= 2400 && it.height <= 1440 }.maxByOrNull { it.width.toLong() * it.height.toLong() }
                ?: candidates.firstOrNull()
                ?: Size(1280, 720)
            previewBufferW = chosen.width
            previewBufferH = chosen.height
            mainHandler.post { configurePreviewTransform(textureView.width, textureView.height) }

            val jpegSizes = if (chosenExtMode != -1) extJpegSizes.toTypedArray()
            else (streamMap?.getOutputSizes(ImageFormat.JPEG) ?: arrayOf(chosen))
            val prevRatio = previewBufferW.toFloat() / previewBufferH.coerceAtLeast(1).toFloat()
            val stillChosen = jpegSizes
                .filter { maxOf(it.width, it.height) in 2400..4200 }
                .sortedWith(
                    compareBy<Size> {
                        val diff = abs(it.width.toFloat() / it.height.coerceAtLeast(1) - prevRatio)
                        (diff * 10f).toInt()
                    }.thenByDescending { it.width.toLong() * it.height.toLong() },
                )
                .firstOrNull()
                ?: jpegSizes.filter { maxOf(it.width, it.height) <= 4200 }.maxByOrNull { it.width.toLong() * it.height.toLong() }
                ?: jpegSizes.maxByOrNull { it.width.toLong() * it.height.toLong() }
                ?: chosen
            stillCaptureW = stillChosen.width
            stillCaptureH = stillChosen.height
            stillImageReader?.close()
            stillImageReader = ImageReader.newInstance(stillCaptureW, stillCaptureH, ImageFormat.JPEG, 4).apply {
                setOnImageAvailableListener({ reader ->
                    while (true) {
                        val img = try { reader.acquireNextImage() } catch (_: Throwable) { null } ?: break
                        try {
                            val buf = img.planes[0].buffer
                            val bytes = ByteArray(buf.remaining())
                            buf.get(bytes)
                            if (pendingStillLatch.get() != null) {
                                pendingBurstFrames.add(bytes)
                                pendingStillLatch.get()?.countDown()
                            }
                        } catch (_: Throwable) {
                        } finally {
                            try { img.close() } catch (_: Throwable) {}
                        }
                    }
                }, camHandler)
            }

            val faceModes = chars.get(CameraCharacteristics.STATISTICS_INFO_AVAILABLE_FACE_DETECT_MODES) ?: intArrayOf()
            val bestFaceMode = when {
                faceModes.contains(CaptureRequest.STATISTICS_FACE_DETECT_MODE_FULL) -> CaptureRequest.STATISTICS_FACE_DETECT_MODE_FULL
                faceModes.contains(CaptureRequest.STATISTICS_FACE_DETECT_MODE_SIMPLE) -> CaptureRequest.STATISTICS_FACE_DETECT_MODE_SIMPLE
                else -> CaptureRequest.STATISTICS_FACE_DETECT_MODE_OFF
            }
            val extModeToTry = chosenExtMode
            mgr.openCamera(camId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    if (cameraClosing || isDestroyed || isFinishing) {
                        try { camera.close() } catch (_: Throwable) {}
                        return
                    }
                    cameraDevice = camera
                    if (extModeToTry != -1 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        startExtensionPreview(camera, surfaceTexture, extModeToTry, bestFaceMode, chars)
                    } else {
                        startPreview(camera, surfaceTexture, bestFaceMode, chars)
                    }
                }
                override fun onDisconnected(camera: CameraDevice) { camera.close(); if (cameraDevice === camera) cameraDevice = null }
                override fun onError(camera: CameraDevice, error: Int) { camera.close(); if (cameraDevice === camera) cameraDevice = null }
            }, camHandler)
        } catch (_: Throwable) {}
    }

    private fun startExtensionPreview(
        camera: CameraDevice,
        st: SurfaceTexture,
        extMode: Int,
        fallbackFaceMode: Int,
        chars: CameraCharacteristics,
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            startPreview(camera, st, fallbackFaceMode, chars)
            return
        }
        try {
            if (cameraClosing || isDestroyed || isFinishing) return
            st.setDefaultBufferSize(previewBufferW, previewBufferH)
            try { previewSurface?.release() } catch (_: Throwable) {}
            val surface = Surface(st)
            previewSurface = surface
            previewFaceMode = fallbackFaceMode
            val readerSurf = stillImageReader?.surface
            val outputs = buildList {
                add(OutputConfiguration(surface))
                if (readerSurf != null) add(OutputConfiguration(readerSurf))
            }
            val handler = camHandler ?: return
            val exec = Executor { r -> handler.post(r) }
            val extLabel = when (extMode) {
                CameraExtensionCharacteristics.EXTENSION_AUTOMATIC -> "原厂自动"
                CameraExtensionCharacteristics.EXTENSION_HDR -> "原厂 HDR"
                else -> "原厂画质"
            }
            val cfg = ExtensionSessionConfiguration(
                extMode,
                outputs,
                exec,
                object : CameraExtensionSession.StateCallback() {
                    override fun onConfigured(session: CameraExtensionSession) {
                        if (cameraClosing || cameraDevice == null) {
                            try { session.close() } catch (_: Throwable) {}
                            return
                        }
                        extensionSession = session
                        activeExtensionMode = extMode
                        activeExtensionLabel = extLabel
                        try {
                            val req = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                                addTarget(surface)
                                if (availableExtRequestKeys.contains(CaptureRequest.CONTROL_AF_MODE)) {
                                    set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                                }
                            }
                            session.setRepeatingRequest(
                                req.build(),
                                exec,
                                object : CameraExtensionSession.ExtensionCaptureCallback() {},
                            )
                            mainHandler.post {
                                toast("已切换至手机原厂画质（$extLabel）")
                                refreshStateFromService()
                            }
                        } catch (_: Throwable) {
                            extensionSession = null
                            activeExtensionMode = -1
                            activeExtensionLabel = ""
                            startPreview(camera, st, fallbackFaceMode, chars)
                        }
                    }
                    override fun onConfigureFailed(session: CameraExtensionSession) {
                        extensionSession = null
                        activeExtensionMode = -1
                        activeExtensionLabel = ""
                        startPreview(camera, st, fallbackFaceMode, chars)
                    }
                    override fun onClosed(session: CameraExtensionSession) {
                        if (extensionSession === session) {
                            extensionSession = null
                            activeExtensionMode = -1
                            activeExtensionLabel = ""
                        }
                    }
                },
            )
            camera.createExtensionSession(cfg)
        } catch (_: Throwable) {
            extensionSession = null
            activeExtensionMode = -1
            activeExtensionLabel = ""
            startPreview(camera, st, fallbackFaceMode, chars)
        }
    }

    private fun applyIspPhotographyTuning(req: CaptureRequest.Builder, chars: CameraCharacteristics, faceMode: Int) {
        try {
            val sceneModes = chars.get(CameraCharacteristics.CONTROL_AVAILABLE_SCENE_MODES) ?: intArrayOf()
            if (useFrontCamera && sceneModes.contains(CaptureRequest.CONTROL_SCENE_MODE_FACE_PRIORITY)) {
                req.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_USE_SCENE_MODE)
                req.set(CaptureRequest.CONTROL_SCENE_MODE, CaptureRequest.CONTROL_SCENE_MODE_FACE_PRIORITY)
            } else {
                req.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
            }
        } catch (_: Throwable) {}

        try {
            val afModes = chars.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES) ?: intArrayOf()
            if (afModes.contains(CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)) {
                req.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
            }
        } catch (_: Throwable) {}

        try {
            val aeModes = chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES) ?: intArrayOf()
            if (aeModes.contains(CaptureRequest.CONTROL_AE_MODE_ON)) {
                req.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
            }
            val awbModes = chars.get(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES) ?: intArrayOf()
            if (awbModes.contains(CaptureRequest.CONTROL_AWB_MODE_AUTO)) {
                req.set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO)
            }
            val abModes = chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_ANTIBANDING_MODES) ?: intArrayOf()
            if (abModes.contains(CaptureRequest.CONTROL_AE_ANTIBANDING_MODE_AUTO)) {
                req.set(CaptureRequest.CONTROL_AE_ANTIBANDING_MODE, CaptureRequest.CONTROL_AE_ANTIBANDING_MODE_AUTO)
            }
        } catch (_: Throwable) {}

        try {
            val oisModes = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION) ?: intArrayOf()
            if (oisModes.contains(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON)) {
                req.set(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON)
            } else {
                val eisModes = chars.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES) ?: intArrayOf()
                if (eisModes.contains(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON)) {
                    req.set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON)
                }
            }
        } catch (_: Throwable) {}

        try {
            val nrModes = chars.get(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES) ?: intArrayOf()
            if (nrModes.contains(CaptureRequest.NOISE_REDUCTION_MODE_FAST)) {
                req.set(CaptureRequest.NOISE_REDUCTION_MODE, CaptureRequest.NOISE_REDUCTION_MODE_FAST)
            }
            val edgeModes = chars.get(CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES) ?: intArrayOf()
            if (edgeModes.contains(CaptureRequest.EDGE_MODE_FAST)) {
                req.set(CaptureRequest.EDGE_MODE, CaptureRequest.EDGE_MODE_FAST)
            }
            val caModes = chars.get(CameraCharacteristics.COLOR_CORRECTION_AVAILABLE_ABERRATION_MODES) ?: intArrayOf()
            if (caModes.contains(CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE_FAST)) {
                req.set(CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE, CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE_FAST)
            }
        } catch (_: Throwable) {}

        if (useFrontCamera && faceMode != CaptureRequest.STATISTICS_FACE_DETECT_MODE_OFF) {
            try { req.set(CaptureRequest.STATISTICS_FACE_DETECT_MODE, faceMode) } catch (_: Throwable) {}
        }
    }

    @Suppress("DEPRECATION")
    private fun startPreview(camera: CameraDevice, st: SurfaceTexture, faceMode: Int, chars: CameraCharacteristics) {
        try {
            if (cameraClosing || isDestroyed || isFinishing) return
            st.setDefaultBufferSize(previewBufferW, previewBufferH)
            try { previewSurface?.release() } catch (_: Throwable) {}
            val surface = Surface(st)
            previewSurface = surface
            previewFaceMode = faceMode
            val req = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(surface)
                applyIspPhotographyTuning(this, chars, faceMode)
            }
            val cb = object : CameraCaptureSession.CaptureCallback() {
                override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
                    val afState = result.get(CaptureResult.CONTROL_AF_STATE)
                    if (afState != null) {
                        lastAfState = afState
                        if (afState == CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED ||
                            afState == CaptureResult.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED ||
                            afState == CaptureResult.CONTROL_AF_STATE_PASSIVE_FOCUSED
                        ) {
                            pendingAfLockLatch.getAndSet(null)?.countDown()
                        }
                    }
                    if (!useFrontCamera) return
                    val faces = result.get(CaptureResult.STATISTICS_FACES)
                    val arr = sensorActiveArray ?: return
                    val f = faces?.maxByOrNull { it.bounds.width() * it.bounds.height() }
                    if (f == null || arr.width() <= 0 || arr.height() <= 0) {
                        hasFace = false
                        return
                    }
                    val b = f.bounds
                    val rot = currentDisplayRotation()
                    val rawNx: Float
                    val rawNy: Float
                    val rawNw: Float
                    val rawBot: Float
                    when (rot) {
                        Surface.ROTATION_90 -> {
                            rawNx = 1f - (b.centerX().toFloat() / arr.width())
                            rawNy = if (sensorOrientation == 270) (b.centerY().toFloat() / arr.height()) else (1f - b.centerY().toFloat() / arr.height())
                            rawNw = b.width().toFloat() / arr.width()
                            rawBot = if (sensorOrientation == 270) (b.bottom.toFloat() / arr.height()) else (1f - b.top.toFloat() / arr.height())
                        }
                        Surface.ROTATION_270 -> {
                            rawNx = b.centerX().toFloat() / arr.width()
                            rawNy = if (sensorOrientation == 270) (1f - b.centerY().toFloat() / arr.height()) else (b.centerY().toFloat() / arr.height())
                            rawNw = b.width().toFloat() / arr.width()
                            rawBot = if (sensorOrientation == 270) (1f - b.top.toFloat() / arr.height()) else (b.bottom.toFloat() / arr.height())
                        }
                        else -> {
                            if (sensorOrientation == 270) {
                                rawNx = 1f - (b.centerY().toFloat() / arr.height())
                                rawNy = 1f - (b.centerX().toFloat() / arr.width())
                                rawNw = b.height().toFloat() / arr.height()
                                rawBot = 1f - (b.left.toFloat() / arr.width())
                            } else {
                                rawNx = b.centerY().toFloat() / arr.height()
                                rawNy = b.centerX().toFloat() / arr.width()
                                rawNw = b.height().toFloat() / arr.height()
                                rawBot = b.right.toFloat() / arr.width()
                            }
                        }
                    }
                    val nx = (0.5f + (rawNx - 0.5f) * previewCropScaleX).coerceIn(0.08f, 0.92f)
                    val ny = (0.5f + (rawNy - 0.5f) * previewCropScaleY).coerceIn(0.10f, 0.88f)
                    val nw = (rawNw * previewCropScaleX).coerceIn(0.14f, 0.78f)
                    val nBottom = (0.5f + (rawBot - 0.5f) * previewCropScaleY).coerceIn(0.25f, 0.95f)
                    val alpha = 0.22f
                    smoothFaceCx = smoothFaceCx * (1f - alpha) + nx * alpha
                    smoothFaceCy = smoothFaceCy * (1f - alpha) + ny * alpha
                    smoothFaceW = smoothFaceW * (1f - alpha) + nw * alpha
                    smoothFaceBottom = smoothFaceBottom * (1f - alpha) + nBottom * alpha
                    hasFace = true
                    mainHandler.post { applyFaceTrackingPose() }
                }
            }
            previewCaptureCallback = cb
            val rawSurf = rawImageReader?.surface
            val stillSurf = stillImageReader?.surface
            val sessionSurfaces = buildList {
                add(surface)
                if (stillSurf != null) add(stillSurf)
                if (rawSurf != null) add(rawSurf)
            }
            val stateCb = object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(session: CameraCaptureSession) {
                    if (cameraClosing || cameraDevice == null) {
                        try { session.close() } catch (_: Throwable) {}
                        return
                    }
                    captureSession = session
                    activeExtensionLabel = if (rawSurf != null) "多帧增强" else "HDR 增强"
                    mainHandler.post { refreshStateFromService() }
                    try { session.setRepeatingRequest(req.build(), cb, camHandler) } catch (_: Throwable) {}
                }
                override fun onConfigureFailed(session: CameraCaptureSession) {
                    if (rawSurf != null) {
                        rawImageReader?.close()
                        rawImageReader = null
                        activeExtensionLabel = ""
                        val fallbackSurfaces = buildList {
                            add(surface)
                            if (stillSurf != null) add(stillSurf)
                        }
                        try {
                            camera.createCaptureSession(fallbackSurfaces, object : CameraCaptureSession.StateCallback() {
                                override fun onConfigured(s2: CameraCaptureSession) {
                                    captureSession = s2
                                    try { s2.setRepeatingRequest(req.build(), cb, camHandler) } catch (_: Throwable) {}
                                }
                                override fun onConfigureFailed(s2: CameraCaptureSession) {}
                            }, camHandler)
                        } catch (_: Throwable) {}
                    }
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && camHandler != null) {
                try {
                    val outCfgs = buildList {
                        add(OutputConfiguration(surface).apply {
                            streamUseCase = CameraMetadata.SCALER_AVAILABLE_STREAM_USE_CASES_PREVIEW.toLong()
                        })
                        if (stillSurf != null) {
                            add(OutputConfiguration(stillSurf).apply {
                                streamUseCase = CameraMetadata.SCALER_AVAILABLE_STREAM_USE_CASES_STILL_CAPTURE.toLong()
                            })
                        }
                        if (rawSurf != null) {
                            add(OutputConfiguration(rawSurf).apply {
                                streamUseCase = CameraMetadata.SCALER_AVAILABLE_STREAM_USE_CASES_STILL_CAPTURE.toLong()
                            })
                        }
                    }
                    val exec = Executor { r -> camHandler?.post(r) }
                    val sessCfg = SessionConfiguration(SessionConfiguration.SESSION_REGULAR, outCfgs, exec, stateCb)
                    camera.createCaptureSession(sessCfg)
                } catch (_: Throwable) {
                    camera.createCaptureSession(sessionSurfaces, stateCb, camHandler)
                }
            } else {
                camera.createCaptureSession(sessionSurfaces, stateCb, camHandler)
            }
        } catch (_: Throwable) {}
    }

    private fun captureHighResStillBitmap(viewW: Int, viewH: Int, displayRotation: Int, maxLongSide: Int = 4096): Bitmap? {
        val cam = cameraDevice ?: return null
        val extSession = extensionSession
        val session = captureSession
        if (extSession == null && session == null) return null
        val reader = stillImageReader ?: return null
        val chars = cameraChars ?: return null
        val handler = camHandler ?: return null
        val displayDeg = when (displayRotation) {
            Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 270
            else -> 0
        }
        val jpegOrient = if (useFrontCamera) {
            (sensorOrientation + displayDeg) % 360
        } else {
            (sensorOrientation - displayDeg + 360) % 360
        }

        if (extSession != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return try {
                val latch = CountDownLatch(1)
                pendingBurstFrames.clear()
                pendingStillLatch.set(latch)
                val exec = Executor { r -> handler.post(r) }
                val extReq = cam.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                    addTarget(reader.surface)
                    try { set(CaptureRequest.JPEG_ORIENTATION, jpegOrient) } catch (_: Throwable) {}
                    try {
                        if (availableExtRequestKeys.isEmpty() || availableExtRequestKeys.contains(CaptureRequest.JPEG_QUALITY)) {
                            set(CaptureRequest.JPEG_QUALITY, 96.toByte())
                        }
                    } catch (_: Throwable) {}
                }
                extSession.capture(
                    extReq.build(),
                    exec,
                    object : CameraExtensionSession.ExtensionCaptureCallback() {
                        override fun onCaptureFailed(session: CameraExtensionSession, request: CaptureRequest) {
                            pendingStillLatch.getAndSet(null)?.countDown()
                        }
                    },
                )
                latch.await(4500L, TimeUnit.MILLISECONDS)
                pendingStillLatch.set(null)
                val bytes = pendingBurstFrames.firstOrNull()
                pendingBurstFrames.clear()
                if (bytes != null) decodeAndCropStillBytes(bytes, viewW, viewH, jpegOrient, maxLongSide) else null
            } catch (_: Throwable) {
                pendingStillLatch.set(null)
                pendingBurstFrames.clear()
                null
            }
        }

        if (session == null) return null
        var triggeredPreAf = false

        val rawReader = rawImageReader
        if (rawReader != null && !useFrontCamera) {
            try {
                val pSurf = previewSurface
                if (pSurf != null &&
                    lastAfState != CaptureResult.CONTROL_AF_STATE_PASSIVE_FOCUSED &&
                    lastAfState != CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED
                ) {
                    val afLatch = CountDownLatch(1)
                    pendingAfLockLatch.set(afLatch)
                    try {
                        val lockReq = cam.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                            addTarget(pSurf)
                            applyIspPhotographyTuning(this, chars, previewFaceMode)
                            set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_START)
                        }
                        session.capture(lockReq.build(), previewCaptureCallback, handler)
                        triggeredPreAf = true
                        afLatch.await(450L, TimeUnit.MILLISECONDS)
                    } catch (_: Throwable) {
                    } finally {
                        pendingAfLockLatch.set(null)
                    }
                }

                val burstN = 3
                val rLatch = CountDownLatch(burstN)
                val mLatch = CountDownLatch(1)
                pendingRawFrames.clear()
                pendingRawMeta.set(null)
                pendingRawLatch.set(rLatch)
                pendingRawMetaLatch.set(mLatch)
                val rawReq = cam.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                    addTarget(rawReader.surface)
                    applyIspPhotographyTuning(this, chars, CaptureRequest.STATISTICS_FACE_DETECT_MODE_OFF)
                    try {
                        set(CaptureRequest.STATISTICS_LENS_SHADING_MAP_MODE, CaptureRequest.STATISTICS_LENS_SHADING_MAP_MODE_ON)
                    } catch (_: Throwable) {}
                }.build()
                val rawCb = object : CameraCaptureSession.CaptureCallback() {
                    override fun onCaptureCompleted(s: CameraCaptureSession, req: CaptureRequest, res: TotalCaptureResult) {
                        if (pendingRawMeta.compareAndSet(null, res)) {
                            pendingRawMetaLatch.getAndSet(null)?.countDown()
                        }
                    }
                }
                session.captureBurst(listOf(rawReq, rawReq, rawReq), rawCb, handler)
                rLatch.await(1800L, TimeUnit.MILLISECONDS)
                mLatch.await(300L, TimeUnit.MILLISECONDS)
                pendingRawLatch.set(null)
                pendingRawMetaLatch.set(null)
                if (triggeredPreAf) {
                    resumeContinuousAf()
                    triggeredPreAf = false
                }
                val rawFrames = pendingRawFrames.toList()
                pendingRawFrames.clear()
                val meta = pendingRawMeta.getAndSet(null)
                if (rawFrames.isNotEmpty()) {
                    val developed = RawHdrPlusEngine.developMultiFrameRaw(
                        frames = rawFrames,
                        chars = chars,
                        result = meta,
                        viewW = viewW,
                        viewH = viewH,
                        sensorOrientation = sensorOrientation,
                        displayDeg = displayDeg,
                        useFrontCamera = useFrontCamera,
                        maxLongSide = maxLongSide,
                    )
                    if (developed != null) return developed
                }
            } catch (_: Throwable) {
                pendingRawLatch.set(null)
                pendingRawMetaLatch.set(null)
                pendingRawFrames.clear()
                if (triggeredPreAf) {
                    resumeContinuousAf()
                    triggeredPreAf = false
                }
            }
        }
        return try {
            val pSurf = previewSurface
            if (!useFrontCamera && pSurf != null &&
                lastAfState != CaptureResult.CONTROL_AF_STATE_PASSIVE_FOCUSED &&
                lastAfState != CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED
            ) {
                val afLatch = CountDownLatch(1)
                pendingAfLockLatch.set(afLatch)
                try {
                    val lockReq = cam.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                        addTarget(pSurf)
                        applyIspPhotographyTuning(this, chars, previewFaceMode)
                        set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_START)
                    }
                    session.capture(lockReq.build(), previewCaptureCallback, handler)
                    triggeredPreAf = true
                    afLatch.await(450L, TimeUnit.MILLISECONDS)
                } catch (_: Throwable) {
                } finally {
                    pendingAfLockLatch.set(null)
                }
            }

            val burstCount = 3
            val latch = CountDownLatch(burstCount)
            pendingBurstFrames.clear()
            pendingStillLatch.set(latch)
            val stillReq = cam.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                addTarget(reader.surface)
                applyIspPhotographyTuning(this, chars, CaptureRequest.STATISTICS_FACE_DETECT_MODE_OFF)
                try {
                    val nrModes = chars.get(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES) ?: intArrayOf()
                    if (nrModes.contains(CaptureRequest.NOISE_REDUCTION_MODE_FAST)) {
                        set(CaptureRequest.NOISE_REDUCTION_MODE, CaptureRequest.NOISE_REDUCTION_MODE_FAST)
                    }
                    val edgeModes = chars.get(CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES) ?: intArrayOf()
                    if (edgeModes.contains(CaptureRequest.EDGE_MODE_FAST)) {
                        set(CaptureRequest.EDGE_MODE, CaptureRequest.EDGE_MODE_FAST)
                    }
                    val caModes = chars.get(CameraCharacteristics.COLOR_CORRECTION_AVAILABLE_ABERRATION_MODES) ?: intArrayOf()
                    if (caModes.contains(CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE_HIGH_QUALITY)) {
                        set(CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE, CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE_HIGH_QUALITY)
                    }
                } catch (_: Throwable) {}
                set(CaptureRequest.JPEG_QUALITY, 96.toByte())
                set(CaptureRequest.JPEG_ORIENTATION, jpegOrient)
            }
            val builtReq = stillReq.build()
            session.captureBurst(listOf(builtReq, builtReq, builtReq), null, handler)
            latch.await(2200L, TimeUnit.MILLISECONDS)
            val frames = pendingBurstFrames.toList()
            if (frames.isEmpty()) return null

            val baseImm = decodeAndCropStillBytes(frames[0], viewW, viewH, jpegOrient, maxLongSide) ?: return null
            if (frames.size == 1) return baseImm
            val baseMut = if (baseImm.isMutable) baseImm else baseImm.copy(Bitmap.Config.ARGB_8888, true).also { baseImm.recycle() }

            var mergedCount = 1
            for (k in 1 until frames.size) {
                val extra = decodeAndCropStillBytes(frames[k], viewW, viewH, jpegOrient, maxLongSide) ?: continue
                if (extra.width == baseMut.width && extra.height == baseMut.height) {
                    val (dx, dy) = estimateTranslationShift(baseMut, extra)
                    mergeTemporalBilateral(baseMut, extra, dx, dy, mergedCount)
                    mergedCount++
                }
                extra.recycle()
            }
            baseMut
        } catch (_: Throwable) {
            null
        } finally {
            pendingStillLatch.set(null)
            pendingBurstFrames.clear()
            if (triggeredPreAf) resumeContinuousAf()
        }
    }

    private fun decodeAndCropStillBytes(
        bytes: ByteArray,
        viewW: Int,
        viewH: Int,
        jpegOrient: Int,
        maxLongSide: Int,
    ): Bitmap? {
        return try {
            val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
            val exifOrient = try {
                ExifInterface(ByteArrayInputStream(bytes)).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL,
                )
            } catch (_: Throwable) {
                ExifInterface.ORIENTATION_NORMAL
            }
            val wantLandscape = viewW > viewH
            val exifRot = when (exifOrient) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> {
                    val decodedLandscape = decoded.width > decoded.height
                    if (wantLandscape != decodedLandscape) jpegOrient.toFloat() else 0f
                }
            }
            val oriented = if (exifRot != 0f || useFrontCamera) {
                val m = Matrix()
                if (exifRot != 0f) m.postRotate(exifRot)
                if (useFrontCamera) m.postScale(-1f, 1f)
                Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, m, true).also {
                    if (it !== decoded) decoded.recycle()
                }
            } else decoded

            val viewRatio = viewW.toFloat() / viewH.coerceAtLeast(1).toFloat()
            val rawRatio = oriented.width.toFloat() / oriented.height.coerceAtLeast(1).toFloat()
            val cropW: Int
            val cropH: Int
            if (rawRatio > viewRatio) {
                cropH = oriented.height
                cropW = (oriented.height * viewRatio).toInt().coerceIn(1, oriented.width)
            } else {
                cropW = oriented.width
                cropH = (oriented.width / viewRatio).toInt().coerceIn(1, oriented.height)
            }
            val left = ((oriented.width - cropW) / 2).coerceAtLeast(0)
            val top = ((oriented.height - cropH) / 2).coerceAtLeast(0)
            val cropped = Bitmap.createBitmap(oriented, left, top, cropW, cropH)
            if (cropped !== oriented) oriented.recycle()
            val longSide = maxOf(cropped.width, cropped.height)
            if (longSide <= maxLongSide) {
                cropped
            } else {
                val ratio = maxLongSide.toFloat() / longSide.toFloat()
                Bitmap.createScaledBitmap(
                    cropped,
                    (cropped.width * ratio).toInt().coerceAtLeast(1),
                    (cropped.height * ratio).toInt().coerceAtLeast(1),
                    true,
                ).also { if (it !== cropped) cropped.recycle() }
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun estimateTranslationShift(base: Bitmap, cur: Bitmap): Pair<Int, Int> {
        return try {
            val w = base.width
            val h = base.height
            fun toLumaArray(bmp: Bitmap, tw: Int, th: Int): IntArray {
                val s = Bitmap.createScaledBitmap(bmp, tw, th, true)
                val px = IntArray(tw * th)
                s.getPixels(px, 0, tw, 0, 0, tw, th)
                s.recycle()
                for (i in px.indices) {
                    val c = px[i]
                    px[i] = (((c ushr 16) and 0xFF) * 77 + ((c ushr 8) and 0xFF) * 150 + (c and 0xFF) * 29) shr 8
                }
                return px
            }
            fun searchBest(a: IntArray, b: IntArray, tw: Int, th: Int, cx: Int, cy: Int, rad: Int): Pair<Int, Int> {
                val marginX = (tw / 6).coerceAtLeast(rad + 2)
                val marginY = (th / 6).coerceAtLeast(rad + 2)
                var bestDx = cx
                var bestDy = cy
                var bestErr = Long.MAX_VALUE
                for (dy in (cy - rad)..(cy + rad)) {
                    for (dx in (cx - rad)..(cx + rad)) {
                        var err = 0L
                        var y = marginY
                        while (y < th - marginY) {
                            val rowA = y * tw
                            val by = y + dy
                            if (by in 0 until th) {
                                val rowB = by * tw
                                var x = marginX
                                while (x < tw - marginX) {
                                    val bx = x + dx
                                    if (bx in 0 until tw) {
                                        err += abs(a[rowA + x] - b[rowB + bx])
                                    }
                                    x += 2
                                }
                            }
                            y += 2
                        }
                        if (err < bestErr) {
                            bestErr = err
                            bestDx = dx
                            bestDy = dy
                        }
                    }
                }
                return bestDx to bestDy
            }

            val cw = (w / 16).coerceAtLeast(48)
            val ch = (h / 16).coerceAtLeast(48)
            val a1 = toLumaArray(base, cw, ch)
            val b1 = toLumaArray(cur, cw, ch)
            val (cdx, cdy) = searchBest(a1, b1, cw, ch, 0, 0, 6)

            val fw = (w / 4).coerceAtLeast(120)
            val fh = (h / 4).coerceAtLeast(120)
            val a2 = toLumaArray(base, fw, fh)
            val b2 = toLumaArray(cur, fw, fh)
            val (fdx, fdy) = searchBest(a2, b2, fw, fh, cdx * 4, cdy * 4, 4)
            val approxDx = fdx * 4
            val approxDy = fdy * 4

            val patch = 240.coerceAtMost(minOf(w, h) / 2)
            val sx = (w - patch) / 2
            val sy = (h - patch) / 2
            val pad = 4
            val basePatch = IntArray(patch * patch)
            base.getPixels(basePatch, 0, patch, sx, sy, patch, patch)
            for (i in basePatch.indices) {
                val c = basePatch[i]
                basePatch[i] = (((c ushr 16) and 0xFF) * 77 + ((c ushr 8) and 0xFF) * 150 + (c and 0xFF) * 29) shr 8
            }
            val curX0 = (sx + approxDx - pad).coerceIn(0, (w - (patch + pad * 2)).coerceAtLeast(0))
            val curY0 = (sy + approxDy - pad).coerceIn(0, (h - (patch + pad * 2)).coerceAtLeast(0))
            val cw3 = (patch + pad * 2).coerceAtMost(w - curX0)
            val ch3 = (patch + pad * 2).coerceAtMost(h - curY0)
            val curPatch = IntArray(cw3 * ch3)
            cur.getPixels(curPatch, 0, cw3, curX0, curY0, cw3, ch3)
            for (i in curPatch.indices) {
                val c = curPatch[i]
                curPatch[i] = (((c ushr 16) and 0xFF) * 77 + ((c ushr 8) and 0xFF) * 150 + (c and 0xFF) * 29) shr 8
            }
            var bestDx = approxDx
            var bestDy = approxDy
            var bestErr = Long.MAX_VALUE
            for (dy in -3..3) {
                val oy = sy + approxDy + dy - curY0
                if (oy < 0 || oy + patch > ch3) continue
                for (dx in -3..3) {
                    val ox = sx + approxDx + dx - curX0
                    if (ox < 0 || ox + patch > cw3) continue
                    var err = 0L
                    var py = 0
                    while (py < patch) {
                        val rA = py * patch
                        val rB = (oy + py) * cw3 + ox
                        var px = 0
                        while (px < patch) {
                            err += abs(basePatch[rA + px] - curPatch[rB + px])
                            px += 2
                        }
                        py += 2
                    }
                    if (err < bestErr) {
                        bestErr = err
                        bestDx = approxDx + dx
                        bestDy = approxDy + dy
                    }
                }
            }
            bestDx to bestDy
        } catch (_: Throwable) {
            0 to 0
        }
    }

    private fun mergeTemporalBilateral(base: Bitmap, extra: Bitmap, shiftX: Int, shiftY: Int, prevCount: Int) {
        try {
            val w = base.width
            val h = base.height
            val baseRow = IntArray(w)
            val extraRow = IntArray(w)
            val invNext = 1f / (prevCount + 1f)
            val thresh = 30f
            for (y in 0 until h) {
                val ey = y + shiftY
                if (ey !in 0 until h) continue
                base.getPixels(baseRow, 0, w, 0, y, w, 1)
                extra.getPixels(extraRow, 0, w, 0, ey, w, 1)
                for (x in 0 until w) {
                    val ex = x + shiftX
                    if (ex !in 0 until w) continue
                    val c0 = baseRow[x]
                    val c1 = extraRow[ex]
                    val r0 = (c0 ushr 16) and 0xFF; val g0 = (c0 ushr 8) and 0xFF; val b0 = c0 and 0xFF
                    val r1 = (c1 ushr 16) and 0xFF; val g1 = (c1 ushr 8) and 0xFF; val b1 = c1 and 0xFF
                    val diff = abs(r1 - r0) + abs(g1 - g0) + abs(b1 - b0)
                    if (diff >= 30) continue
                    val wMerge = (1f - diff / thresh) * invNext
                    val nr = (r0 + (r1 - r0) * wMerge + 0.5f).toInt().coerceIn(0, 255)
                    val ng = (g0 + (g1 - g0) * wMerge + 0.5f).toInt().coerceIn(0, 255)
                    val nb = (b0 + (b1 - b0) * wMerge + 0.5f).toInt().coerceIn(0, 255)
                    baseRow[x] = (c0 and -0x1000000) or (nr shl 16) or (ng shl 8) or nb
                }
                base.setPixels(baseRow, 0, w, 0, y, w, 1)
            }
        } catch (_: Throwable) {}
    }

    private fun closeCameraSync() {
        cameraClosing = true
        val h = camHandler
        val t = camThread
        if (h != null && t != null && t.isAlive && Thread.currentThread() !== t) {
            val latch = CountDownLatch(1)
            val posted = h.post {
                try { closeCamera() } finally { latch.countDown() }
            }
            if (posted) {
                try { latch.await(1200L, TimeUnit.MILLISECONDS) } catch (_: InterruptedException) {}
            } else {
                closeCamera()
            }
        } else {
            closeCamera()
        }
    }

    private fun closeCamera() {
        cameraClosing = true
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) extensionSession?.close()
        } catch (_: Throwable) {}
        extensionSession = null
        activeExtensionMode = -1
        activeExtensionLabel = ""
        availableExtRequestKeys = emptySet()
        try { captureSession?.close() } catch (_: Throwable) {}
        captureSession = null
        try { previewSurface?.release() } catch (_: Throwable) {}
        previewSurface = null
        previewCaptureCallback = null
        lastAfState = CaptureResult.CONTROL_AF_STATE_INACTIVE
        try { cameraDevice?.close() } catch (_: Throwable) {}
        cameraDevice = null
        try { stillImageReader?.close() } catch (_: Throwable) {}
        stillImageReader = null
        try { rawImageReader?.close() } catch (_: Throwable) {}
        rawImageReader = null
        pendingRawFrames.clear()
        pendingRawMeta.set(null)
    }

    private fun accentAlpha(alpha: Int): Int =
        Color.argb(alpha, Color.red(themeAccentColor), Color.green(themeAccentColor), Color.blue(themeAccentColor))

    private fun applyPillStyle(tv: TextView, icon: UiIcons.Kind? = null, gold: Boolean = false) {
        val ink = if (gold) Color.parseColor("#FFF2DC") else Color.parseColor("#EAE6DE")
        val iconInk = if (gold) themeAccentColor else Color.parseColor("#D4CFC7")
        tv.setTextColor(ink)
        tv.gravity = Gravity.CENTER_VERTICAL
        tv.background = roundRect(
            if (gold) Color.argb(218, 44, 34, 22) else Color.argb(190, 18, 20, 28),
            if (gold) accentAlpha(190) else Color.argb(72, 255, 255, 255),
            dp(99),
        )
        if (icon != null) {
            tv.compoundDrawablePadding = dp(5)
            tv.setCompoundDrawablesRelativeWithIntrinsicBounds(
                UiIcons.drawable(icon, iconInk, dp(13), 1.85f, resources.displayMetrics.density),
                null,
                null,
                null,
            )
        } else {
            tv.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, null, null)
        }
    }

    private fun pillButton(
        label: String,
        icon: UiIcons.Kind? = null,
        gold: Boolean = false,
        onClick: () -> Unit,
    ): TextView =
        TextView(this).apply {
            text = label
            textSize = 11.5f
            setPadding(dp(11), dp(6), dp(11), dp(6))
            applyPillStyle(this, icon = icon, gold = gold)
            setOnClickListener { onClick() }
        }

    private inner class AmbientPropOverlayView(ctx: Context) : View(ctx) {
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }

        private fun resolvedProp(): AmbientPropMode {
            if (activePropMode != AmbientPropMode.AUTO) return activePropMode
            val wCode = PhoneService.weatherCode.lowercase(Locale.US)
            val wLabel = PhoneService.weatherLabel
            if (wCode.contains("rain") || wCode.contains("drizzle") || wCode.contains("shower") || wLabel.contains("雨")) {
                return AmbientPropMode.RAIN
            }
            val hr = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
            return when {
                hr >= 19 || hr < 6 -> AmbientPropMode.STARLIGHT
                hr in 11..18 && activeFraming == FramingMode.REAR_DESK_SIT -> AmbientPropMode.CAFE
                else -> AmbientPropMode.OFF
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (overlayPaused || shutterFrozen || frozenPhotoBitmap != null) return
            val mode = resolvedProp()
            if (mode == AmbientPropMode.OFF) return
            val w = width.toFloat().coerceAtLeast(1f)
            val h = height.toFloat().coerceAtLeast(1f)
            val d = resources.displayMetrics.density
            val t = (System.currentTimeMillis() % 6000L) / 6000f
            val phase = (t * 2.0 * PI).toFloat()

            when (mode) {
                AmbientPropMode.RAIN -> {
                    val cx = w * 0.24f
                    val cy = h * 0.24f
                    val r = 64f * d
                    fillPaint.color = Color.argb(34, 210, 232, 255)
                    canvas.drawArc(RectF(cx - r, cy - r * 0.55f, cx + r, cy + r * 0.55f), 185f, 170f, true, fillPaint)
                    strokePaint.color = Color.argb(120, 224, 240, 255)
                    strokePaint.strokeWidth = 1.6f * d
                    canvas.drawArc(RectF(cx - r, cy - r * 0.55f, cx + r, cy + r * 0.55f), 185f, 170f, false, strokePaint)
                    strokePaint.color = Color.argb(72, 220, 238, 255)
                    strokePaint.strokeWidth = 1.1f * d
                    for (i in 0 until 12) {
                        val rx = ((i * 97 + (t * 240).toInt()) % 100) / 100f * w
                        val ry = (((i * 61) / 100f + t * 2.2f) % 1f) * h * 0.78f
                        canvas.drawLine(rx, ry, rx - 5f * d, ry + 16f * d, strokePaint)
                    }
                    postInvalidateDelayed(48L)
                }
                AmbientPropMode.STARLIGHT -> {
                    val lx = w * 0.84f
                    val ly = h * 0.29f + sin(phase.toDouble()).toFloat() * 5f * d
                    val glowR = 44f * d
                    fillPaint.shader = RadialGradient(
                        lx, ly, glowR,
                        intArrayOf(Color.argb(110, 255, 222, 158), Color.argb(36, 255, 206, 128), Color.TRANSPARENT),
                        floatArrayOf(0f, 0.5f, 1f),
                        Shader.TileMode.CLAMP,
                    )
                    canvas.drawCircle(lx, ly, glowR, fillPaint)
                    fillPaint.shader = null
                    strokePaint.color = Color.argb(185, 255, 232, 182)
                    strokePaint.strokeWidth = 1.4f * d
                    canvas.drawRoundRect(RectF(lx - 9f * d, ly - 12f * d, lx + 9f * d, ly + 12f * d), 6f * d, 6f * d, strokePaint)
                    canvas.drawLine(lx, ly - 24f * d, lx, ly - 12f * d, strokePaint)
                    val stars = listOf(0.14f to 0.22f, 0.76f to 0.20f, 0.88f to 0.42f, 0.20f to 0.40f)
                    stars.forEachIndexed { idx, (sx, sy) ->
                        val tw = (0.45f + 0.55f * abs(sin((phase + idx * 1.3f).toDouble()).toFloat()))
                        strokePaint.color = Color.argb((140 * tw).toInt(), 255, 238, 198)
                        val px = w * sx
                        val py = h * sy
                        val sr = (4.5f + idx % 2 * 1.5f) * d
                        canvas.drawLine(px - sr, py, px + sr, py, strokePaint)
                        canvas.drawLine(px, py - sr, px, py + sr, strokePaint)
                    }
                    postInvalidateDelayed(56L)
                }
                AmbientPropMode.CAFE -> {
                    val cx = w * 0.82f
                    val cy = h * 0.72f
                    strokePaint.color = Color.argb(150, 245, 226, 198)
                    strokePaint.strokeWidth = 1.6f * d
                    canvas.drawRoundRect(RectF(cx - 14f * d, cy - 10f * d, cx + 14f * d, cy + 14f * d), 4f * d, 4f * d, strokePaint)
                    canvas.drawArc(RectF(cx + 10f * d, cy - 6f * d, cx + 22f * d, cy + 8f * d), -80f, 160f, false, strokePaint)
                    strokePaint.color = Color.argb(105, 255, 244, 226)
                    strokePaint.strokeWidth = 1.2f * d
                    for (i in -1..1) {
                        val sx = cx + i * 6.5f * d
                        val drift = sin((phase + i * 1.1f).toDouble()).toFloat() * 2.5f * d
                        canvas.drawLine(sx, cy - 14f * d, sx + drift, cy - 26f * d, strokePaint)
                    }
                    postInvalidateDelayed(64L)
                }
                else -> {}
            }
        }
    }

    private fun roundRect(fill: Int, stroke: Int, radiusPx: Int): GradientDrawable =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = radiusPx.toFloat()
            if (stroke != Color.TRANSPARENT) setStroke(dp(1), stroke)
        }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}
