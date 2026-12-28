package com.partita.phone

import android.Manifest
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.GradientDrawable
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.animation.LinearInterpolator
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import java.io.ByteArrayOutputStream
import java.io.File

class MainActivity : ComponentActivity() {
    companion object {
        private const val TAB_CHAT = 0
        private const val TAB_TODO = 1
        private const val TAB_DEVICE = 2
        private const val TAB_SETTINGS = 3
    }

    private var activeTab = TAB_CHAT
    private var plusDrawerOpen = false
    private var stickerDrawerOpen = false

    private lateinit var topStatusDot: View
    private lateinit var topStatusText: TextView
    private lateinit var topWalkmanPill: TextView
    private lateinit var tabContainers: List<View>
    private lateinit var navItems: List<LinearLayout>
    private lateinit var navIcons: List<ImageView>
    private lateinit var navLabels: List<TextView>
    private lateinit var navTodoBadge: TextView

    private lateinit var chatBgImage: ImageView
    private lateinit var chatBgScrim: View
    private lateinit var chatPetStageBackdrop: FrameLayout
    private lateinit var chatPetBgAvatar: ImageView
    private lateinit var chatPetStageCaption: TextView
    private lateinit var chatPetWatermark: LinearLayout
    private lateinit var chatScroll: ScrollView
    private lateinit var chatListBox: LinearLayout
    private lateinit var zoneBannerBox: LinearLayout
    private lateinit var cameraReqBox: LinearLayout
    private var answerDialog: android.app.AlertDialog? = null
    private lateinit var liveCardBox: LinearLayout
    private lateinit var liveView: TextView
    private lateinit var liveToggleBtn: Button
    private lateinit var talkStatusPill: TextView
    private lateinit var talkVoiceBtn: ImageView
    private lateinit var chatInput: EditText
    private lateinit var plusDrawer: LinearLayout
    private lateinit var stickerBtn: ImageView
    private lateinit var stickerDrawer: LinearLayout
    private lateinit var stickerGridBox: LinearLayout
    private lateinit var companionBanner: TextView

    private lateinit var todayOverviewTitle: TextView
    private lateinit var todayOverviewSub: TextView
    private lateinit var quickTodoInput: EditText
    private lateinit var asksBox: LinearLayout
    private lateinit var todoListBox: LinearLayout
    private lateinit var todoEmptyView: TextView
    private lateinit var smartWatchCard: LinearLayout
    private lateinit var smartWatchListBox: LinearLayout
    private lateinit var dailyReportCard: LinearLayout
    private lateinit var dailyReportBox: LinearLayout
    private var todoPullBanner: LinearLayout? = null
    private var todoPullIcon: ImageView? = null
    private var todoPullText: TextView? = null
    private var todoPullSpin: ObjectAnimator? = null
    private var todoRefreshIcon: ImageView? = null
    private var todoRefreshLabel: TextView? = null
    private var todoRefreshSpin: ObjectAnimator? = null
    private var todoSyncAwaiting = false
    private var todoSyncBaseSeq = -1
    private var todoSyncToastOnDone = false
    private val todoSyncTimeout = Runnable { finishTodoSyncFeedback(timedOut = true) }
    private val todoSyncResetLabel = Runnable { todoRefreshLabel?.text = "刷新" }
    private var todoAnimatingCount = 0
    private var todoRenderDeferred = false

    private lateinit var smartHomeBox: LinearLayout
    private var smartHomeRefreshIcon: ImageView? = null
    private var smartHomeRefreshLabel: TextView? = null
    private var smartHomeRefreshSpin: ObjectAnimator? = null
    private var smartHomeSyncAwaiting = false
    private var smartHomeSyncBaseSeq = -1
    private val smartHomeSyncTimeout = Runnable { finishSmartHomeSyncFeedback(timedOut = true) }
    private val smartHomeSyncResetLabel = Runnable { smartHomeRefreshLabel?.text = "刷新" }
    private lateinit var micButton: Button
    private lateinit var companionButton: Button
    private lateinit var companionView: TextView
    private lateinit var wakeSwitch: Switch
    private lateinit var enrollButton: Button
    private lateinit var offlineSpeakerBtn: Button
    private lateinit var offlineSpeakerView: TextView
    private lateinit var wakeView: TextView
    private lateinit var callRecordSwitch: Switch
    private lateinit var callRecordDirBtn: Button
    private lateinit var callRecordNoteView: TextView
    private lateinit var shotSwitch: Switch
    private lateinit var photoSwitch: Switch
    private lateinit var whereSwitch: Switch
    private lateinit var notifySwitch: Switch
    private lateinit var parcelScreenSwitch: Switch
    private lateinit var stepsSwitch: Switch
    private lateinit var bluetoothSwitch: Switch
    private lateinit var healthSwitch: Switch
    private lateinit var usageButton: Button

    private lateinit var detailView: TextView
    private lateinit var pairButton: Button

    private var zoneShown = -1
    private var camReqShown = -1
    private var asksShown = -1
    private var talkShown = -1
    private var dailyReportShown = -1
    private var smartWatchShown = -1
    private var wakeShown = -1
    private var companionShown = -1
    private var arAvatarBgShown = -1
    private var todosShown = -1
    private var smartHomeShown = -1
    private var stickerShown = -1

    private var pendingCamFile: File? = null
    private var pendingCamPrompt: String = ""
    private var pendingCalendarEdit: Bundle? = null
    private var updateCalendarSwitch: (() -> Unit)? = null
    private var updateCalendarWriteSwitch: (() -> Unit)? = null
    private var hadUsageAccess = false
    private var cachedCustomBgBitmap: Bitmap? = null
    private var cachedPetBgPath = ""
    private var cachedPetBgMtime = 0L
    private var cachedPetBgBitmap: Bitmap? = null
    private val restartLinkRunnable = Runnable {
        if (!isDestroyed && !isFinishing) PhoneService.start(this)
    }

    private val ui = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            refresh()
            ui.postDelayed(this, 900)
        }
    }

    private val scan = registerForActivityResult(ScanContract()) { r ->
        r.contents?.let { usePairing(it) }
    }

    private val pickChatBg = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@registerForActivityResult
        Thread({
            val ok = PhoneTheme.saveCustomBgFromUri(this, uri)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (ok) {
                    cachedCustomBgBitmap = null
                    toast("聊天背景已更新")
                    rebuildUi()
                } else {
                    toast("读取图片失败，换一张试试")
                }
            }
        }, "chat-bg-save").start()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingCalendarEdit = savedInstanceState?.getBundle("calendar_edit")
        activeTab = savedInstanceState?.getInt("active_tab", TAB_CHAT) ?: TAB_CHAT
        savedInstanceState?.getString("pending_cam_file")?.takeIf { it.isNotEmpty() }?.let { pendingCamFile = File(it) }
        pendingCamPrompt = savedInstanceState?.getString("pending_cam_prompt") ?: ""
        hadUsageAccess = UsageReporter.hasUsageAccess(this)
        rebuildUi()

        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        val fromHistory = (intent?.flags ?: 0) and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        if (!fromHistory) {
            answerFromIntent(intent)
            handlePairExtraFromIntent(intent)
        }
        if (Pairing.load(this) != null) PhoneService.start(this)
        if (!fromHistory) {
            talkFromIntent(intent)
            cameraFromIntent(intent)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBundle("calendar_edit", pendingCalendarEdit)
        outState.putInt("active_tab", activeTab)
        pendingCamFile?.absolutePath?.let { outState.putString("pending_cam_file", it) }
        outState.putString("pending_cam_prompt", pendingCamPrompt)
    }

    private fun dp(v: Float): Int = (v * resources.displayMetrics.density).toInt()

    private fun rebuildUi() {
        answerDialog?.dismiss()
        todoAnimatingCount = 0
        todoRenderDeferred = false
        todoRefreshSpin?.cancel(); todoRefreshSpin = null
        todoPullSpin?.cancel(); todoPullSpin = null
        smartHomeRefreshSpin?.cancel(); smartHomeRefreshSpin = null
        val p = PhoneTheme.palette(this)
        val d = resources.displayMetrics.density
        @Suppress("DEPRECATION")
        window.statusBarColor = p.surface
        @Suppress("DEPRECATION")
        window.navigationBarColor = p.surface
        val insetsCtrl = WindowCompat.getInsetsController(window, window.decorView)
        insetsCtrl.isAppearanceLightStatusBars = !p.isDark
        insetsCtrl.isAppearanceLightNavigationBars = !p.isDark

        zoneShown = -1
        camReqShown = -1
        asksShown = -1
        talkShown = -1
        wakeShown = -1
        companionShown = -1
        arAvatarBgShown = -1
        todosShown = -1
        smartHomeShown = -1
        stickerShown = -1

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(p.canvas)
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16f), dp(12f), dp(14f), dp(10f))
            setBackgroundColor(p.surface)
        }
        topStatusDot = View(this).apply {
            background = PhoneTheme.roundBg(p.err, 0, 5f, d)
        }
        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8f), 0, 0, 0)
            addView(TextView(this@MainActivity).apply {
                text = "Partita"
                textSize = 17f
                setTypeface(null, Typeface.BOLD)
                setTextColor(p.textPrimary)
            })
            topStatusText = TextView(this@MainActivity).apply {
                text = "连接中…"
                textSize = 11.5f
                setTextColor(p.textSecondary)
                maxLines = 1
            }
            addView(topStatusText)
        }
        topBar.addView(topStatusDot, LinearLayout.LayoutParams(dp(9f), dp(9f)))
        topBar.addView(titleCol, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))

        topWalkmanPill = TextView(this).apply {
            text = "随身听"
            textSize = 11.5f
            gravity = Gravity.CENTER_VERTICAL
            compoundDrawablePadding = dp(5f)
            setCompoundDrawablesRelativeWithIntrinsicBounds(
                UiIcons.drawable(UiIcons.Kind.HEADPHONES, p.textSecondary, dp(14f), 1.75f, d),
                null,
                null,
                null,
            )
            setTextColor(p.textSecondary)
            setPadding(dp(10f), dp(6f), dp(10f), dp(6f))
            background = PhoneTheme.roundBg(p.elevated, p.border, 99f, d)
            setOnClickListener { toggleMic() }
        }
        topBar.addView(topWalkmanPill, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
            marginEnd = dp(8f)
        })

        val themeBtn = ImageView(this).apply {
            setImageDrawable(UiIcons.drawable(if (p.isDark) UiIcons.Kind.SUN else UiIcons.Kind.MOON, p.textPrimary, dp(17f), 1.8f, d))
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(8f), dp(7f), dp(8f), dp(7f))
            background = PhoneTheme.roundBg(p.elevated, p.border, 99f, d)
            setOnClickListener {
                PhoneTheme.toggleQuick(this@MainActivity)
                rebuildUi()
            }
        }
        topBar.addView(themeBtn, LinearLayout.LayoutParams(dp(34f), dp(34f)))
        root.addView(topBar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        root.addView(View(this).apply { setBackgroundColor(p.border) }, LinearLayout.LayoutParams(MATCH_PARENT, 1))

        zoneBannerBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(zoneBannerBox, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        val contentHost = FrameLayout(this)
        val chatTab = buildChatTab(p, d)
        val todoTab = buildTodoTab(p, d)
        val deviceTab = buildDeviceTab(p, d)
        val settingsTab = buildSettingsTab(p, d)
        tabContainers = listOf(chatTab, todoTab, deviceTab, settingsTab)
        for (v in tabContainers) contentHost.addView(v, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        root.addView(contentHost, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

        root.addView(View(this).apply { setBackgroundColor(p.border) }, LinearLayout.LayoutParams(MATCH_PARENT, 1))
        val navBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(p.surface)
            setPadding(dp(6f), dp(6f), dp(6f), dp(10f))
        }
        val items = listOf(
            Pair(UiIcons.Kind.CHAT, "聊天"),
            Pair(UiIcons.Kind.CHECK_CIRCLE, "待办"),
            Pair(UiIcons.Kind.HOME, "设备"),
            Pair(UiIcons.Kind.SETTINGS, "设置"),
        )
        val builtItems = ArrayList<LinearLayout>()
        val builtIcons = ArrayList<ImageView>()
        val builtLabels = ArrayList<TextView>()
        for ((idx, pair) in items.withIndex()) {
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(4f), dp(6f), dp(4f), dp(6f))
                setOnClickListener { selectTab(idx) }
            }
            val icView = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                setImageDrawable(UiIcons.drawable(pair.first, p.textMuted, dp(20f), 1.85f, d))
            }
            val iconFrame = FrameLayout(this).apply {
                addView(icView, FrameLayout.LayoutParams(dp(20f), dp(20f), Gravity.CENTER))
                if (idx == TAB_TODO) {
                    navTodoBadge = TextView(this@MainActivity).apply {
                        visibility = View.GONE
                        textSize = 9.5f
                        gravity = Gravity.CENTER
                        includeFontPadding = false
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(p.ctaInk)
                        minWidth = dp(15f)
                        setPadding(dp(4f), dp(1f), dp(4f), dp(1f))
                        background = PhoneTheme.roundBg(p.accent, 0, 99f, d)
                    }
                    addView(navTodoBadge, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.END))
                }
            }
            val lbl = TextView(this).apply {
                text = pair.second
                textSize = 11f
                gravity = Gravity.CENTER
                textAlignment = View.TEXT_ALIGNMENT_CENTER
                setPadding(0, dp(2f), 0, 0)
            }
            cell.addView(iconFrame, LinearLayout.LayoutParams(dp(44f), dp(24f)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
            })
            cell.addView(lbl, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            builtItems.add(cell)
            builtIcons.add(icView)
            builtLabels.add(lbl)
            navBar.addView(cell, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }
        navItems = builtItems
        navIcons = builtIcons
        navLabels = builtLabels
        root.addView(navBar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val sysBars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            topBar.setPadding(dp(16f), sysBars.top + dp(10f), dp(14f), dp(10f))
            val navBottom = if (ime.bottom > 0) dp(4f) else (sysBars.bottom + dp(8f))
            navBar.setPadding(dp(6f), dp(6f), dp(6f), navBottom)
            v.setPadding(sysBars.left, 0, sysBars.right, ime.bottom)
            insets
        }

        setContentView(root)
        ViewCompat.requestApplyInsets(root)
        selectTab(activeTab)
        applyChatBackground(p)
        refresh()
    }

    private fun buildChatTab(p: PhoneTheme.Palette, d: Float): View {
        val outerCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(p.canvas)
        }

        val stageFrame = FrameLayout(this)

        chatBgImage = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            visibility = View.GONE
        }
        stageFrame.addView(chatBgImage, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        chatBgScrim = View(this)
        stageFrame.addView(chatBgScrim, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        chatPetStageBackdrop = FrameLayout(this).apply { visibility = View.GONE }

        chatPetBgAvatar = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_END
            adjustViewBounds = true
        }
        chatPetStageBackdrop.addView(
            chatPetBgAvatar,
            FrameLayout.LayoutParams(dp(296f), dp(440f), Gravity.BOTTOM or Gravity.END).apply {
                marginEnd = -dp(22f)
                bottomMargin = -dp(6f)
            },
        )

        val sideMist = View(this).apply {
            val cStrong = Color.argb(if (p.isDark) 148 else 136, Color.red(p.canvas), Color.green(p.canvas), Color.blue(p.canvas))
            val cSoft = Color.argb(if (p.isDark) 42 else 36, Color.red(p.canvas), Color.green(p.canvas), Color.blue(p.canvas))
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(cStrong, cSoft, Color.TRANSPARENT))
        }
        chatPetStageBackdrop.addView(
            sideMist,
            FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT),
        )

        val bottomFeather = View(this).apply {
            val cFade = Color.argb(if (p.isDark) 224 else 214, Color.red(p.canvas), Color.green(p.canvas), Color.blue(p.canvas))
            val cMid = Color.argb(if (p.isDark) 82 else 74, Color.red(p.canvas), Color.green(p.canvas), Color.blue(p.canvas))
            background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(cFade, cMid, Color.TRANSPARENT))
        }
        chatPetStageBackdrop.addView(
            bottomFeather,
            FrameLayout.LayoutParams(MATCH_PARENT, dp(136f), Gravity.BOTTOM),
        )

        chatPetStageCaption = TextView(this).apply {
            visibility = View.GONE
        }
        chatPetStageBackdrop.addView(chatPetStageCaption, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        stageFrame.addView(chatPetStageBackdrop, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        val wmTint = Color.argb(if (p.isDark) 78 else 66, Color.red(p.accent), Color.green(p.accent), Color.blue(p.accent))
        chatPetWatermark = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(26f), 0, 0)
            addView(ImageView(this@MainActivity).apply {
                setImageDrawable(UiIcons.drawable(UiIcons.Kind.SPARKLES, wmTint, dp(30f), 1.6f, d))
            }, LinearLayout.LayoutParams(dp(30f), dp(30f)))
            addView(TextView(this@MainActivity).apply {
                text = "Partita"
                textSize = 14f
                letterSpacing = 0.28f
                setTypeface(null, Typeface.BOLD)
                setTextColor(wmTint)
                setPadding(0, dp(8f), 0, 0)
            }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
            visibility = View.GONE
        }
        stageFrame.addView(chatPetWatermark, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER))

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.TRANSPARENT)
        }

        cameraReqBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(12f), dp(8f), dp(12f), 0)
        }
        col.addView(cameraReqBox, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        liveCardBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            background = PhoneTheme.roundBg(p.surface, p.accent, 14f, d)
        }
        val liveHead = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(ImageView(this@MainActivity).apply {
                setImageDrawable(UiIcons.drawable(UiIcons.Kind.ZAP, p.accent, dp(14f), 1.85f, d))
            }, LinearLayout.LayoutParams(dp(14f), dp(14f)).apply { marginEnd = dp(5f) })
            addView(TextView(this@MainActivity).apply {
                text = "实时答题"
                textSize = 12f
                setTypeface(null, Typeface.BOLD)
                setTextColor(p.accent)
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            liveToggleBtn = Button(this@MainActivity).apply {
                text = "关闭"
                textSize = 11f
                isAllCaps = false
                setTextColor(p.textPrimary)
                background = PhoneTheme.roundBg(p.elevated, p.border, 99f, d)
                minHeight = dp(28f)
                setPadding(dp(10f), dp(2f), dp(10f), dp(2f))
                setOnClickListener {
                    PhoneService.start(this@MainActivity, if (PhoneService.liveOn) PhoneService.ACTION_LIVE_OFF else PhoneService.ACTION_LIVE_ON)
                }
            }
            addView(liveToggleBtn)
        }
        liveView = TextView(this).apply {
            textSize = 13.5f
            setTextColor(p.textPrimary)
            setPadding(0, dp(6f), 0, 0)
        }
        liveCardBox.addView(liveHead)
        liveCardBox.addView(liveView)

        companionBanner = TextView(this).apply {
            visibility = View.GONE
            textSize = 12f
            setTextColor(p.textPrimary)
            setPadding(dp(12f), dp(8f), dp(12f), dp(8f))
            background = PhoneTheme.roundBg(p.surface, p.border, 12f, d)
        }
        col.addView(companionBanner, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            setMargins(dp(12f), dp(8f), dp(12f), 0)
        })

        chatListBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.TRANSPARENT)
            setPadding(dp(14f), dp(14f), dp(14f), dp(18f))
        }
        chatScroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            setBackgroundColor(Color.TRANSPARENT)
            addView(chatListBox, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        col.addView(chatScroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

        talkStatusPill = TextView(this).apply {
            visibility = View.GONE
            textSize = 12f
            gravity = Gravity.CENTER_VERTICAL
            compoundDrawablePadding = dp(5f)
            setCompoundDrawablesRelativeWithIntrinsicBounds(
                UiIcons.drawable(UiIcons.Kind.MIC, p.accent, dp(13f), 1.85f, d),
                null, null, null,
            )
            setTextColor(p.accent)
            setPadding(dp(12f), dp(5f), dp(12f), dp(5f))
            background = PhoneTheme.roundBg(p.surface, p.accent, 99f, d)
        }
        col.addView(talkStatusPill, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(8f)
        })

        stageFrame.addView(col, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        outerCol.addView(stageFrame, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

        val composerWrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(p.surface)
            setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
        }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        talkVoiceBtn = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setImageDrawable(UiIcons.drawable(UiIcons.Kind.MIC, p.textPrimary, dp(18f), 1.85f, d))
            setPadding(dp(8f), dp(8f), dp(8f), dp(8f))
            background = PhoneTheme.roundBg(p.elevated, p.border, 99f, d)
            setOnClickListener { toggleTalk() }
        }
        chatInput = EditText(this).apply {
            hint = "打字跟桌宠聊…"
            setHintTextColor(p.textMuted)
            setTextColor(p.textPrimary)
            textSize = 14.5f
            maxLines = 4
            setPadding(dp(12f), dp(8f), dp(12f), dp(8f))
            background = PhoneTheme.roundBg(p.elevated, p.border, 18f, d)
        }
        stickerBtn = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setImageDrawable(UiIcons.drawable(UiIcons.Kind.SMILE, if (stickerDrawerOpen) p.accent else p.textSecondary, dp(19f), 1.85f, d))
            setPadding(dp(6f), dp(6f), dp(6f), dp(6f))
            setOnClickListener {
                stickerDrawerOpen = !stickerDrawerOpen
                if (stickerDrawerOpen) {
                    plusDrawerOpen = false
                    plusDrawer.visibility = View.GONE
                    PhoneService.requestStickerPack()
                }
                stickerDrawer.visibility = if (stickerDrawerOpen) View.VISIBLE else View.GONE
                stickerBtn.setImageDrawable(
                    UiIcons.drawable(UiIcons.Kind.SMILE, if (stickerDrawerOpen) p.accent else p.textSecondary, dp(19f), 1.85f, d),
                )
                if (stickerDrawerOpen) renderStickerDrawer()
            }
        }
        val camBtn = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setImageDrawable(UiIcons.drawable(UiIcons.Kind.CAMERA, p.textSecondary, dp(19f), 1.85f, d))
            setPadding(dp(6f), dp(6f), dp(6f), dp(6f))
            setOnClickListener { startCameraLook() }
        }
        val plusBtn = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setImageDrawable(UiIcons.drawable(UiIcons.Kind.PLUS, p.textSecondary, dp(19f), 1.85f, d))
            setPadding(dp(6f), dp(6f), dp(6f), dp(6f))
            setOnClickListener {
                plusDrawerOpen = !plusDrawerOpen
                if (plusDrawerOpen) {
                    stickerDrawerOpen = false
                    stickerDrawer.visibility = View.GONE
                    stickerBtn.setImageDrawable(UiIcons.drawable(UiIcons.Kind.SMILE, p.textSecondary, dp(19f), 1.85f, d))
                }
                plusDrawer.visibility = if (plusDrawerOpen) View.VISIBLE else View.GONE
            }
        }
        val sendBtn = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setImageDrawable(UiIcons.drawable(UiIcons.Kind.SEND, p.ctaInk, dp(16f), 1.9f, d))
            setPadding(dp(10f), dp(9f), dp(10f), dp(9f))
            background = PhoneTheme.roundBg(p.ctaBg, 0, 99f, d)
            setOnClickListener { sendChatText() }
        }
        bar.addView(talkVoiceBtn, LinearLayout.LayoutParams(dp(36f), dp(36f)).apply { marginEnd = dp(6f) })
        bar.addView(chatInput, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(4f) })
        bar.addView(stickerBtn, LinearLayout.LayoutParams(dp(34f), dp(34f)))
        bar.addView(camBtn, LinearLayout.LayoutParams(dp(34f), dp(34f)))
        bar.addView(plusBtn, LinearLayout.LayoutParams(dp(34f), dp(34f)))
        bar.addView(sendBtn, LinearLayout.LayoutParams(dp(36f), dp(36f)).apply { marginStart = dp(4f) })
        composerWrap.addView(bar)

        stickerDrawer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (stickerDrawerOpen) View.VISIBLE else View.GONE
            setPadding(0, dp(10f), 0, dp(2f))
        }
        stickerGridBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val stickerScroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(stickerGridBox, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        stickerDrawer.addView(stickerScroll, LinearLayout.LayoutParams(MATCH_PARENT, dp(216f)))
        composerWrap.addView(stickerDrawer)

        plusDrawer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (plusDrawerOpen) View.VISIBLE else View.GONE
            setPadding(0, dp(10f), 0, dp(4f))
        }
        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row1.addView(plusTile(UiIcons.Kind.SPARKLES, "AR 实景", p, d, accentTint = true) { openArCompanion() }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(8f) })
        row1.addView(plusTile(UiIcons.Kind.FILE_TEXT, "连拍扫描", p, d) { openScanMaterial() }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(8f) })
        row1.addView(plusTile(UiIcons.Kind.EDIT, "快记便签", p, d) {
            startActivity(Intent(this@MainActivity, QuickNoteSheetActivity::class.java).putExtra(QuickNoteSheetActivity.EXTRA_SOURCE, "app"))
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(8f) })
        row1.addView(plusTile(UiIcons.Kind.LIST, "便签库", p, d) {
            startActivity(Intent(this@MainActivity, NotesActivity::class.java))
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        val row2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8f), 0, 0)
        }
        row2.addView(plusTile(UiIcons.Kind.ZAP, "实时答题", p, d) {
            showAnswers()
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(8f) })
        row2.addView(plusTile(UiIcons.Kind.HEADPHONES, "实时陪伴", p, d) { toggleCompanion() }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(8f) })
        row2.addView(plusTile(UiIcons.Kind.EYE, "眼镜预演", p, d) { openGlassesPreview() }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(8f) })
        row2.addView(plusTile(UiIcons.Kind.PALETTE, "外观背景", p, d) { selectTab(TAB_SETTINGS) }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        plusDrawer.addView(row1)
        plusDrawer.addView(row2)
        composerWrap.addView(plusDrawer)

        outerCol.addView(View(this).apply { setBackgroundColor(p.border) }, LinearLayout.LayoutParams(MATCH_PARENT, 1))
        outerCol.addView(composerWrap, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        return outerCol
    }

    private fun buildTodoTab(p: PhoneTheme.Palette, d: Float): View {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14f), dp(14f), dp(14f), dp(24f))
        }

        val pullBanner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            visibility = View.GONE
            setPadding(dp(12f), dp(8f), dp(12f), dp(8f))
            background = PhoneTheme.roundBg(p.accentSoft, 0, 99f, d)
        }
        val pullIcon = ImageView(this).apply {
            setImageDrawable(UiIcons.drawable(UiIcons.Kind.REFRESH, p.accent, dp(14f), 2.0f, d))
            scaleType = ImageView.ScaleType.CENTER_INSIDE
        }
        val pullLabel = TextView(this).apply {
            text = "下拉刷新待办"
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(p.accent)
        }
        pullBanner.addView(pullIcon, LinearLayout.LayoutParams(dp(15f), dp(15f)).apply { marginEnd = dp(6f) })
        pullBanner.addView(pullLabel)
        todoPullBanner = pullBanner
        todoPullIcon = pullIcon
        todoPullText = pullLabel
        col.addView(pullBanner, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(10f)
        })

        val overviewCard = sectionCard("今日概览", p, d, icon = UiIcons.Kind.SUN)
        overviewCard.background = PhoneTheme.rippleRoundBg(p.surface, p.accentSoft, p.border, 16f, d)
        todayOverviewTitle = TextView(this).apply {
            text = "正在同步今日日程与天气…"
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(p.textPrimary)
        }
        todayOverviewSub = TextView(this).apply {
            text = "轻点刷新同步最新状态"
            textSize = 12f
            setTextColor(p.textSecondary)
            setPadding(0, dp(4f), 0, 0)
        }
        overviewCard.addView(todayOverviewTitle)
        overviewCard.addView(todayOverviewSub)
        overviewCard.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            triggerTodoSync(showToastOnDone = true, showPullBanner = false)
        }
        col.addView(overviewCard, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            bottomMargin = dp(12f)
        })

        val addCard = sectionCard("随手记一条", p, d, icon = UiIcons.Kind.EDIT)
        val addRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        quickTodoInput = EditText(this).apply {
            hint = "写一条待办直接同步到电脑…"
            setHintTextColor(p.textMuted)
            setTextColor(p.textPrimary)
            textSize = 14f
            setPadding(dp(12f), dp(8f), dp(12f), dp(8f))
            background = PhoneTheme.roundBg(p.elevated, p.border, 12f, d)
        }
        val addBtn = TextView(this).apply {
            text = "记下"
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(p.ctaInk)
            setPadding(dp(16f), dp(10f), dp(16f), dp(10f))
            background = PhoneTheme.rippleRoundBg(p.ctaBg, p.accentSoft, 0, 99f, d)
            setOnClickListener { v ->
                val txt = quickTodoInput.text?.toString()?.trim().orEmpty()
                if (txt.isEmpty()) return@setOnClickListener
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                if (PhoneService.sendTodoAction("add", what = txt)) {
                    quickTodoInput.setText("")
                    toast("已发送，正在同步…")
                } else {
                    toast("未连上电脑，暂存到快记便签试试")
                }
            }
        }
        addRow.addView(quickTodoInput, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(8f) })
        addRow.addView(addBtn)
        addCard.addView(addRow)

        val noteShortcuts = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10f), 0, 0)
        }
        noteShortcuts.addView(toolChip(UiIcons.Kind.EDIT, "随手快记便签", p, d) {
            startActivity(Intent(this@MainActivity, QuickNoteSheetActivity::class.java).putExtra(QuickNoteSheetActivity.EXTRA_SOURCE, "app"))
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(8f) })
        noteShortcuts.addView(toolChip(UiIcons.Kind.LIST, "离线便签列表", p, d) {
            startActivity(Intent(this@MainActivity, NotesActivity::class.java))
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        addCard.addView(noteShortcuts)
        col.addView(addCard, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(12f) })

        asksBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(asksBox, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(12f) })

        val listCard = sectionCard(
            "挂着的待办",
            p,
            d,
            icon = UiIcons.Kind.CHECK_CIRCLE,
            trailingRefresh = {
                triggerTodoSync(showToastOnDone = true, showPullBanner = false)
            },
            onRefreshHandle = { ic, lbl ->
                todoRefreshIcon = ic
                todoRefreshLabel = lbl
            },
        )
        todoEmptyView = TextView(this).apply {
            text = "当前没有挂着的待办，下拉或点右上角刷新同步…"
            textSize = 13f
            setTextColor(p.textMuted)
            setPadding(0, dp(6f), 0, dp(4f))
        }
        todoListBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        listCard.addView(todoEmptyView)
        listCard.addView(todoListBox)
        col.addView(listCard, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(12f) })

        smartWatchCard = sectionCard(
            "智能盯守",
            p,
            d,
            icon = UiIcons.Kind.TARGET,
            trailingRefresh = {
                if (PhoneService.sendSmartWatchAction("refresh")) {
                    toast("正在同步盯守与日报…")
                } else {
                    toast("尚未连上电脑")
                }
            },
        )
        smartWatchListBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        smartWatchCard.addView(smartWatchListBox)
        smartWatchCard.visibility = View.GONE
        col.addView(smartWatchCard, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(12f) })

        dailyReportCard = sectionCard("每日复盘日报", p, d, icon = UiIcons.Kind.FILE_TEXT)
        dailyReportBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        dailyReportCard.addView(dailyReportBox)
        dailyReportCard.visibility = View.GONE
        col.addView(dailyReportCard)

        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(col, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        val slop = ViewConfiguration.get(this).scaledTouchSlop.toFloat()
        val thresholdPx = dp(56f).toFloat()
        var pullStartY = -1f
        var pulling = false
        var readyTriggered = false
        scroll.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    pullStartY = if (v.scrollY == 0 && !todoSyncAwaiting) ev.rawY else -1f
                    pulling = false
                    readyTriggered = false
                }
                MotionEvent.ACTION_MOVE -> {
                    if (pullStartY < 0f && v.scrollY == 0 && !todoSyncAwaiting) {
                        pullStartY = ev.rawY
                    }
                    if (pullStartY >= 0f && v.scrollY == 0) {
                        val dy = ev.rawY - pullStartY
                        if (dy > slop) {
                            pulling = true
                            val progress = (dy / thresholdPx).coerceIn(0f, 1.35f)
                            pullBanner.visibility = View.VISIBLE
                            pullBanner.alpha = (0.35f + progress * 0.65f).coerceAtMost(1f)
                            pullIcon.rotation = (progress * 180f).coerceAtMost(180f)
                            if (dy >= thresholdPx) {
                                if (!readyTriggered) {
                                    readyTriggered = true
                                    v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                }
                                pullLabel.text = "松手立即同步"
                            } else {
                                readyTriggered = false
                                pullLabel.text = "下拉刷新待办"
                            }
                        } else if (pulling) {
                            pullBanner.visibility = View.GONE
                            pulling = false
                            readyTriggered = false
                        }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (pulling) {
                        if (ev.actionMasked == MotionEvent.ACTION_UP && readyTriggered) {
                            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            triggerTodoSync(showToastOnDone = false, showPullBanner = true)
                        } else {
                            pullBanner.visibility = View.GONE
                            pullIcon.rotation = 0f
                        }
                    }
                    pullStartY = -1f
                    pulling = false
                    readyTriggered = false
                }
            }
            false
        }
        return scroll
    }

    private fun buildDeviceTab(p: PhoneTheme.Palette, d: Float): View {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14f), dp(14f), dp(14f), dp(24f))
        }

        val shCard = sectionCard(
            "智能家居速控",
            p,
            d,
            icon = UiIcons.Kind.HOME,
            trailingRefresh = {
                triggerSmartHomeSync()
            },
            onRefreshHandle = { ic, lbl ->
                smartHomeRefreshIcon = ic
                smartHomeRefreshLabel = lbl
            },
        )
        smartHomeBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        shCard.addView(smartHomeBox)
        col.addView(shCard, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(12f) })

        val audioCard = sectionCard("随身听与语音唤醒", p, d, icon = UiIcons.Kind.HEADPHONES)
        audioCard.addView(TextView(this).apply {
            text = "随身听把线下录音离线传给电脑记待办；实时陪伴会在耳机里轻声耳语吐槽"
            textSize = 11.5f
            setTextColor(p.textMuted)
            setPadding(0, 0, 0, dp(10f))
        })
        micButton = styledButton("开启随身听", p, d) { toggleMic() }
        companionButton = styledButton("开启实时陪伴", p, d) { toggleCompanion() }
        val audioBtnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        audioBtnRow.addView(micButton, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(8f) })
        audioBtnRow.addView(companionButton, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        companionView = TextView(this).apply {
            textSize = 12f
            setTextColor(p.textSecondary)
            setPadding(0, dp(6f), 0, dp(4f))
            visibility = View.GONE
        }
        wakeSwitch = styledSwitch("叫名字就开始说话（唤醒词）", Wake.enabled(this) && Wake.ready(this), p) { setWake(it) }
        enrollButton = styledButton("录名字", p, d) { enroll() }
        offlineSpeakerBtn = styledButton("同步离线声纹 (27MB)", p, d) { syncOfflineSpeaker() }
        val wakeBtnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        wakeBtnRow.addView(enrollButton, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(8f) })
        wakeBtnRow.addView(offlineSpeakerBtn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        offlineSpeakerView = TextView(this).apply {
            textSize = 11.5f
            setTextColor(p.textMuted)
            setPadding(0, dp(6f), 0, 0)
        }
        wakeView = TextView(this).apply {
            textSize = 12f
            setTextColor(p.textSecondary)
            setPadding(0, dp(6f), 0, 0)
            visibility = View.GONE
        }
        audioCard.addView(audioBtnRow, lpBottom(6f))
        audioCard.addView(companionView)
        audioCard.addView(cardDivider(p))
        audioCard.addView(wakeSwitch, lpBottom(8f))
        audioCard.addView(wakeBtnRow)
        audioCard.addView(offlineSpeakerView)
        audioCard.addView(wakeView)
        audioCard.addView(cardDivider(p))
        callRecordSwitch = styledSwitch(
            "通话录音自动回传（电话 / 微信 / QQ 语音）",
            CallRecordWatcher.enabled(this) && CallRecordWatcher.hasAnySourceReady(this),
            p,
        ) { setCallRecords(it) }
        callRecordNoteView = TextView(this).apply {
            textSize = 11.5f
            setTextColor(p.textMuted)
            setPadding(0, dp(4f), 0, dp(8f))
        }
        callRecordDirBtn = styledButton("指定录音目录", p, d) { chooseCallRecordDir() }
        val callRecordGuideBtn = styledButton("系统设置指引", p, d) { showCallRecordSetupGuide() }
        val callRecBtnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        callRecBtnRow.addView(callRecordDirBtn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(8f) })
        callRecBtnRow.addView(callRecordGuideBtn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        refreshCallRecordUi()
        audioCard.addView(callRecordSwitch)
        audioCard.addView(callRecordNoteView)
        audioCard.addView(callRecBtnRow)
        col.addView(audioCard, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(12f) })

        val visCard = sectionCard("视觉、截图与快递识别", p, d, icon = UiIcons.Kind.CAMERA)
        visCard.addView(TextView(this).apply {
            text = "开启截图同步后，截取菜鸟/订单页会自动抽取快递单号与取件码"
            textSize = 11.5f
            setTextColor(p.textMuted)
            setPadding(0, 0, 0, dp(8f))
        })
        shotSwitch = styledSwitch("截图自动递给桌宠", ScreenshotWatcher.enabled(this) && ScreenshotWatcher.hasPermission(this), p) { setShots(it) }
        photoSwitch = styledSwitch("刚拍的照片也递给桌宠", ScreenshotWatcher.photoEnabled(this) && ScreenshotWatcher.hasPermission(this), p) { setPhotos(it) }
        val visRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10f), 0, 0)
        }
        visRow.addView(toolChip(UiIcons.Kind.EYE, "眼镜预演", p, d) { openGlassesPreview() }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(8f) })
        visRow.addView(toolChip(UiIcons.Kind.FILE_TEXT, "连拍扫描", p, d) { openScanMaterial() }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        visCard.addView(shotSwitch)
        visCard.addView(cardDivider(p))
        visCard.addView(photoSwitch)
        visCard.addView(visRow)
        col.addView(visCard, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(12f) })

        val sensorCard = sectionCard("环境与状态感知", p, d, icon = UiIcons.Kind.RADAR)
        whereSwitch = styledSwitch("定位递给桌宠（80m 楼栋级）", LocationReporter.enabled(this) && LocationReporter.hasPermission(this), p) { setWhere(it) }
        notifySwitch = styledSwitch("通知递给桌宠", NotifyListener.enabled(this) && NotifyListener.allowed(this), p) { setNotify(it) }
        parcelScreenSwitch = styledSwitch(
            "看菜鸟等快递页自动同步（去广告）",
            ParcelAccessibilityService.enabled(this) && ParcelAccessibilityService.allowed(this),
            p,
        ) { setParcelScreenSync(it) }
        stepsSwitch = styledSwitch("计步递给桌宠（只报步数）", StepReporter.enabled(this) && StepReporter.hasPermission(this), p) { setSteps(it) }
        bluetoothSwitch = styledSwitch("蓝牙外设递给桌宠（不传 MAC）", BluetoothReporter.enabled(this) && BluetoothReporter.hasPermission(this), p) { setBluetooth(it) }
        healthSwitch = styledSwitch(
            if (HealthReporter.supported()) "健康 / 手环摘要（仅留本机）" else "健康摘要（需 Android 14+）",
            HealthReporter.enabled(this) && HealthReporter.hasAnyPermission(this),
            p,
        ) { setHealth(it) }.apply { isEnabled = HealthReporter.supported() }
        usageButton = styledButton("在用手机权限", p, d) { askUsage() }

        sensorCard.addView(whereSwitch)
        sensorCard.addView(cardDivider(p))
        sensorCard.addView(notifySwitch)
        sensorCard.addView(cardDivider(p))
        sensorCard.addView(parcelScreenSwitch)
        sensorCard.addView(cardDivider(p))
        sensorCard.addView(stepsSwitch)
        sensorCard.addView(cardDivider(p))
        sensorCard.addView(bluetoothSwitch)
        sensorCard.addView(cardDivider(p))
        sensorCard.addView(healthSwitch, lpBottom(10f))
        sensorCard.addView(usageButton)
        col.addView(sensorCard, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(12f) })

        val calCard = sectionCard("手机日历联动", p, d, icon = UiIcons.Kind.CHECK_CIRCLE)
        val calendarSwitch = styledSwitch("读取手机日历", PhoneCalendar.enabled(this) && PhoneCalendar.hasPermission(this), p) { on ->
            PhoneCalendar.setEnabled(this, on)
            if (on && !PhoneCalendar.hasPermission(this)) askCalendar.launch(Manifest.permission.READ_CALENDAR)
        }
        updateCalendarSwitch = { calendarSwitch.isChecked = false }
        val calendarWriteSwitch = styledSwitch("允许写入手机日历（每次需确认）", PhoneCalendar.writeEnabled(this) && PhoneCalendar.hasWritePermission(this), p) { on ->
            PhoneCalendar.setWriteEnabled(this, on)
            if (on && !PhoneCalendar.hasWritePermission(this)) {
                askCalendarWrite.launch(arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR))
            }
        }
        updateCalendarWriteSwitch = { calendarWriteSwitch.isChecked = false }
        calCard.addView(calendarSwitch)
        calCard.addView(cardDivider(p))
        calCard.addView(calendarWriteSwitch, lpBottom(10f))
        calCard.addView(styledButton("调整手机日程", p, d) { chooseCalendarEvent() })
        col.addView(calCard)

        return ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(col, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
    }

    private fun buildSettingsTab(p: PhoneTheme.Palette, d: Float): View {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14f), dp(14f), dp(14f), dp(24f))
        }

        val cardBox = sectionCard("个人资料卡与好友扫码", p, d, icon = UiIcons.Kind.USER)
        cardBox.addView(TextView(this).apply {
            text = "填写称呼、喜好、头像、自拍与声纹，随时一键展示二维码给好友，或竖屏扫对方资料卡录入人物库。"
            textSize = 12f
            setTextColor(p.textSecondary)
            setPadding(0, 0, 0, dp(10f))
        })
        fun iconActionTile(label: String, icon: UiIcons.Kind, primary: Boolean, onClick: () -> Unit): LinearLayout {
            val ink = if (primary) p.ctaInk else p.textPrimary
            return LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                setPadding(dp(10f), dp(11f), dp(10f), dp(11f))
                background = PhoneTheme.rippleRoundBg(
                    if (primary) p.ctaBg else p.elevated,
                    p.accentSoft,
                    if (primary) 0 else p.border,
                    12f,
                    d,
                )
                addView(ImageView(this@MainActivity).apply {
                    setImageDrawable(UiIcons.drawable(icon, ink, dp(15f), strokeDp = 1.85f, density = d))
                }, LinearLayout.LayoutParams(dp(15f), dp(15f)).apply { marginEnd = dp(6f) })
                addView(TextView(this@MainActivity).apply {
                    text = label
                    textSize = 13f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(ink)
                })
                setOnClickListener { onClick() }
            }
        }
        val cardBtnsTop = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        cardBtnsTop.addView(
            iconActionTile("填写资料卡", UiIcons.Kind.EDIT, primary = false) {
                startActivity(Intent(this@MainActivity, ProfileCardActivity::class.java).putExtra("mode", "edit"))
            },
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(8f) },
        )
        cardBtnsTop.addView(
            iconActionTile("展示二维码", UiIcons.Kind.QR_CODE, primary = true) {
                startActivity(Intent(this@MainActivity, ProfileCardActivity::class.java).putExtra("mode", "qr"))
            },
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f),
        )
        cardBox.addView(cardBtnsTop, lpBottom(8f))
        cardBox.addView(
            iconActionTile("扫一扫好友资料卡", UiIcons.Kind.SCAN, primary = false) {
                startActivity(Intent(this@MainActivity, ProfileCardActivity::class.java).putExtra("mode", "scan"))
            },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT),
        )
        col.addView(cardBox, lpBottom(12f))

        val themeCard = sectionCard("主题模式与强调色", p, d, icon = UiIcons.Kind.PALETTE)
        val curMode = PhoneTheme.mode(this)
        val modeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("dark" to "深色", "light" to "浅色", "auto" to "跟随系统").forEachIndexed { idx, (id, label) ->
            val on = curMode == id
            modeRow.addView(TextView(this).apply {
                text = label
                textSize = 13f
                gravity = Gravity.CENTER
                setTypeface(null, if (on) Typeface.BOLD else Typeface.NORMAL)
                setTextColor(if (on) p.ctaInk else p.textSecondary)
                setPadding(dp(8f), dp(9f), dp(8f), dp(9f))
                background = PhoneTheme.roundBg(if (on) p.ctaBg else p.elevated, if (on) 0 else p.border, 12f, d)
                setOnClickListener {
                    PhoneTheme.setMode(this@MainActivity, id)
                    rebuildUi()
                }
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { if (idx < 2) marginEnd = dp(8f) })
        }
        themeCard.addView(modeRow, lpBottom(14f))

        themeCard.addView(TextView(this).apply {
            text = "强调色调"
            textSize = 12f
            setTextColor(p.textSecondary)
            setPadding(0, 0, 0, dp(8f))
        })
        val accentRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val curAccent = PhoneTheme.accentId(this)
        for (preset in PhoneTheme.ACCENTS) {
            val selected = preset.id == curAccent
            val c = if (p.isDark) preset.darkColor else preset.lightColor
            val dotWrap = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setOnClickListener {
                    PhoneTheme.setAccentId(this@MainActivity, preset.id)
                    rebuildUi()
                }
            }
            dotWrap.addView(View(this).apply {
                background = PhoneTheme.roundBg(c, if (selected) p.textPrimary else 0, 99f, d, strokePx = dp(2.5f))
            }, LinearLayout.LayoutParams(dp(28f), dp(28f)))
            dotWrap.addView(TextView(this).apply {
                text = preset.label
                textSize = 10.5f
                setTextColor(if (selected) p.textPrimary else p.textMuted)
                setPadding(0, dp(4f), 0, 0)
            })
            accentRow.addView(dotWrap, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }
        themeCard.addView(accentRow)
        col.addView(themeCard, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(12f) })

        val bgCard = sectionCard("聊天背景（与主题独立）", p, d, icon = UiIcons.Kind.IMAGE)
        val curBg = PhoneTheme.bgMode(this)
        val bgOptions = listOf(
            "avatar" to "桌宠形象",
            "pet" to "柔光样式",
            "image" to "相册图片",
            "solid" to "纯色",
        )
        bgOptions.chunked(2).forEachIndexed { rowIdx, pair ->
            val bgRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            pair.forEachIndexed { idx, (id, label) ->
                val on = curBg == id
                bgRow.addView(TextView(this).apply {
                    text = label
                    textSize = 12.5f
                    gravity = Gravity.CENTER
                    setTypeface(null, if (on) Typeface.BOLD else Typeface.NORMAL)
                    setTextColor(if (on) p.ctaInk else p.textSecondary)
                    setPadding(dp(6f), dp(9f), dp(6f), dp(9f))
                    background = PhoneTheme.roundBg(if (on) p.ctaBg else p.elevated, if (on) 0 else p.border, 12f, d)
                    setOnClickListener {
                        if (id == "image" && !PhoneTheme.hasCustomBg(this@MainActivity)) {
                            pickChatBg.launch("image/*")
                        } else {
                            PhoneTheme.setBgMode(this@MainActivity, id)
                            if (id == "avatar") PhoneService.requestArAvatarSync(this@MainActivity, force = false)
                            rebuildUi()
                        }
                    }
                }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { if (idx == 0) marginEnd = dp(8f) })
            }
            bgCard.addView(bgRow, lpBottom(if (rowIdx == 0) 8f else 10f))
        }

        val bgActionRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        bgActionRow.addView(styledButton("同步桌宠形象", p, d) {
            val ok = PhoneService.requestArAvatarSync(this@MainActivity, force = true)
            toast(if (ok) "正在同步桌宠形象…" else "尚未连上电脑大脑")
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(8f) })
        bgActionRow.addView(styledButton("相册选图", p, d) { pickChatBg.launch("image/*") }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        bgCard.addView(bgActionRow, lpBottom(8f))
        if (PhoneTheme.hasCustomBg(this)) {
            bgCard.addView(styledButton("清除相册背景图片", p, d) {
                PhoneTheme.clearCustomBg(this)
                cachedCustomBgBitmap = null
                rebuildUi()
            }, lpBottom(10f))
        }

        val dimLabel = TextView(this).apply {
            text = "背景暗度：${PhoneTheme.bgDimPct(this@MainActivity)}%"
            textSize = 11.5f
            setTextColor(p.textSecondary)
        }
        val dimSeek = SeekBar(this).apply {
            max = 65
            progress = (PhoneTheme.bgDimPct(this@MainActivity) - 10).coerceIn(0, 65)
            thumbTintList = ColorStateList.valueOf(p.accent)
            progressTintList = ColorStateList.valueOf(p.accent)
            progressBackgroundTintList = ColorStateList.valueOf(p.border)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, prog: Int, fromUser: Boolean) {
                    val v = prog + 10
                    dimLabel.text = "背景暗度：$v%"
                    PhoneTheme.setBgDimPct(this@MainActivity, v)
                    applyChatBackground(p)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        bgCard.addView(dimLabel)
        bgCard.addView(dimSeek)
        col.addView(bgCard, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(12f) })

        val connCard = sectionCard("电脑连接与后台保活", p, d, icon = UiIcons.Kind.LINK)
        detailView = TextView(this).apply {
            textSize = 12.5f
            setTextColor(p.textSecondary)
            setPadding(0, 0, 0, dp(10f))
        }
        pairButton = styledButton("扫电脑二维码配对", p, d, primary = true) { scanPair() }
        connCard.addView(detailView)
        connCard.addView(pairButton, lpBottom(8f))
        val connRow1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        connRow1.addView(styledButton("剪贴板配对", p, d) { pasteClip() }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(8f) })
        connRow1.addView(styledButton("立即重连", p, d) { PhoneService.start(this, PhoneService.ACTION_RECONNECT); toast("正在重连…") }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        connCard.addView(connRow1, lpBottom(8f))
        val connRow2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        connRow2.addView(styledButton("后台保活", p, d) { askBattery() }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(8f) })
        connRow2.addView(styledButton("取消配对", p, d) { unpair() }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        connCard.addView(connRow2)
        col.addView(connCard)

        return ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(col, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
    }

    private fun selectTab(idx: Int) {
        activeTab = idx.coerceIn(0, tabContainers.lastIndex)
        val p = PhoneTheme.palette(this)
        val d = resources.displayMetrics.density
        val kinds = listOf(UiIcons.Kind.CHAT, UiIcons.Kind.CHECK_CIRCLE, UiIcons.Kind.HOME, UiIcons.Kind.SETTINGS)
        for (i in tabContainers.indices) {
            val active = i == activeTab
            tabContainers[i].visibility = if (active) View.VISIBLE else View.GONE
            navItems[i].background = if (active) PhoneTheme.roundBg(p.accentSoft, 0, 12f, d) else null
            navIcons[i].setImageDrawable(UiIcons.drawable(kinds[i], if (active) p.accent else p.textMuted, dp(20f), 1.85f, d))
            navLabels[i].setTextColor(if (active) p.accent else p.textMuted)
            navLabels[i].setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
        }
        if (activeTab == TAB_TODO || activeTab == TAB_DEVICE) {
            PhoneService.requestDashboardSync()
        }
    }

    private fun loadSyncedPetBackdropBitmap(): android.graphics.Bitmap? {
        val candidates = listOf(PhoneService.arAvatarEmotion, "idle", "default", "neutral")
        var target: File? = null
        for (st in candidates) {
            if (st.isBlank()) continue
            val f = PhoneService.arAvatarStateFile(this, st)
            if (f.exists() && f.length() > 32L) { target = f; break }
        }
        if (target == null) {
            val firstCached = PhoneService.cachedArAvatarStates(this).firstOrNull()
            if (firstCached != null) {
                val f = PhoneService.arAvatarStateFile(this, firstCached)
                if (f.exists() && f.length() > 32L) target = f
            }
        }
        if (target == null) return null
        val path = target.absolutePath
        val mtime = target.lastModified()
        val existing = cachedPetBgBitmap
        if (existing != null && !existing.isRecycled && path == cachedPetBgPath && mtime == cachedPetBgMtime) {
            return existing
        }
        return try {
            android.graphics.BitmapFactory.decodeFile(path)?.also {
                cachedPetBgBitmap = it
                cachedPetBgPath = path
                cachedPetBgMtime = mtime
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun buildPetStageAmbient(p: PhoneTheme.Palette): GradientDrawable {
        val tint = Color.argb(
            if (p.isDark) 22 else 18,
            Color.red(p.accent),
            Color.green(p.accent),
            Color.blue(p.accent),
        )
        val midBg = blendColor(p.canvas, tint, if (p.isDark) 0.14f else 0.10f)
        return GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(p.canvas, midBg, p.canvas))
    }

    private fun blendColor(base: Int, overlay: Int, ratio: Float): Int {
        val r = ratio.coerceIn(0f, 1f)
        val ir = 1f - r
        return Color.rgb(
            (Color.red(base) * ir + Color.red(overlay) * r).toInt().coerceIn(0, 255),
            (Color.green(base) * ir + Color.green(overlay) * r).toInt().coerceIn(0, 255),
            (Color.blue(base) * ir + Color.blue(overlay) * r).toInt().coerceIn(0, 255),
        )
    }

    private fun applyChatBackground(p: PhoneTheme.Palette) {
        val bgMode = PhoneTheme.bgMode(this)
        val dimPct = PhoneTheme.bgDimPct(this)
        val dimAlpha = (dimPct * 255 / 100).coerceIn(12, 185)
        when (bgMode) {
            "image" -> {
                val bmp = cachedCustomBgBitmap?.takeIf { !it.isRecycled }
                    ?: PhoneTheme.loadCustomBgBitmap(this)?.also { cachedCustomBgBitmap = it }
                if (bmp != null) {
                    chatBgImage.setImageBitmap(bmp)
                    chatBgImage.visibility = View.VISIBLE
                    chatPetStageBackdrop.visibility = View.GONE
                    chatPetWatermark.visibility = View.GONE
                    chatBgScrim.background = null
                    chatBgScrim.setBackgroundColor(if (p.isDark) Color.argb(dimAlpha, 12, 14, 18) else Color.argb(dimAlpha, 245, 242, 236))
                    return
                }
                chatBgImage.visibility = View.GONE
                chatPetStageBackdrop.visibility = View.GONE
                chatPetWatermark.visibility = View.VISIBLE
                chatBgScrim.background = buildAmbientBackdrop(p)
            }
            "avatar" -> {
                chatBgImage.visibility = View.GONE
                val petBmp = loadSyncedPetBackdropBitmap()
                if (petBmp != null) {
                    chatBgScrim.background = buildPetStageAmbient(p)
                    chatPetBgAvatar.setImageBitmap(petBmp)
                    chatPetBgAvatar.alpha = (0.82f - dimPct * 0.009f).coerceIn(0.20f, 0.72f)
                    chatPetStageBackdrop.visibility = View.VISIBLE
                    chatPetWatermark.visibility = View.GONE
                } else {
                    chatBgScrim.background = buildAmbientBackdrop(p)
                    chatPetStageBackdrop.visibility = View.GONE
                    chatPetWatermark.visibility = View.VISIBLE
                    PhoneService.requestArAvatarSync(this, force = false)
                }
            }
            "pet" -> {
                chatBgImage.visibility = View.GONE
                chatPetStageBackdrop.visibility = View.GONE
                chatPetWatermark.visibility = View.VISIBLE
                chatBgScrim.background = buildAmbientBackdrop(p)
            }
            else -> {
                chatBgImage.visibility = View.GONE
                chatPetStageBackdrop.visibility = View.GONE
                chatPetWatermark.visibility = View.GONE
                chatBgScrim.background = null
                chatBgScrim.setBackgroundColor(p.canvas)
            }
        }
    }

    private fun buildAmbientBackdrop(p: PhoneTheme.Palette): GradientDrawable {
        val glow = Color.argb(
            if (p.isDark) 78 else 56,
            Color.red(p.accent),
            Color.green(p.accent),
            Color.blue(p.accent),
        )
        return GradientDrawable().apply {
            gradientType = GradientDrawable.RADIAL_GRADIENT
            setGradientCenter(0.5f, 0.5f)
            gradientRadius = resources.displayMetrics.widthPixels * 0.72f
            colors = intArrayOf(glow, p.canvas)
        }
    }

    private fun sectionCard(
        title: String,
        p: PhoneTheme.Palette,
        d: Float,
        icon: UiIcons.Kind? = null,
        trailingRefresh: (() -> Unit)? = null,
        onRefreshHandle: ((ImageView, TextView) -> Unit)? = null,
    ): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14f), dp(14f), dp(14f), dp(14f))
            background = PhoneTheme.roundBg(p.surface, p.border, 16f, d)
        }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(10f))
        }
        if (icon != null) {
            head.addView(ImageView(this).apply {
                setImageDrawable(UiIcons.drawable(icon, p.accent, dp(16f), 1.85f, d))
                scaleType = ImageView.ScaleType.CENTER_INSIDE
            }, LinearLayout.LayoutParams(dp(16f), dp(16f)).apply { marginEnd = dp(7f) })
        }
        head.addView(TextView(this).apply {
            text = title
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(p.textPrimary)
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        if (trailingRefresh != null) {
            val refreshIcon = ImageView(this@MainActivity).apply {
                setImageDrawable(UiIcons.drawable(UiIcons.Kind.REFRESH, p.accent, dp(14f), 1.95f, d))
                scaleType = ImageView.ScaleType.CENTER_INSIDE
            }
            val refreshText = TextView(this@MainActivity).apply {
                text = "刷新"
                textSize = 12f
                setTypeface(null, Typeface.BOLD)
                setTextColor(p.accent)
            }
            val refreshPill = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(34f)
                setPadding(dp(11f), dp(6f), dp(11f), dp(6f))
                background = PhoneTheme.rippleRoundBg(p.accentSoft, p.accent, 0, 99f, d)
                setOnClickListener {
                    it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    trailingRefresh()
                }
                addView(refreshIcon, LinearLayout.LayoutParams(dp(14f), dp(14f)).apply { marginEnd = dp(5f) })
                addView(refreshText)
            }
            onRefreshHandle?.invoke(refreshIcon, refreshText)
            head.addView(refreshPill)
        }
        card.addView(head)
        return card
    }

    private fun startSpin(iv: ImageView?): ObjectAnimator? {
        iv ?: return null
        return ObjectAnimator.ofFloat(iv, View.ROTATION, 0f, 360f).apply {
            duration = 700L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            start()
        }
    }

    private fun triggerTodoSync(showToastOnDone: Boolean, showPullBanner: Boolean) {
        if (!PhoneService.requestDashboardSync()) {
            todoPullBanner?.visibility = View.GONE
            toast("尚未连上电脑")
            return
        }
        ui.removeCallbacks(todoSyncTimeout)
        ui.removeCallbacks(todoSyncResetLabel)
        todoSyncAwaiting = true
        todoSyncBaseSeq = PhoneService.todosSyncSeq
        todoSyncToastOnDone = showToastOnDone
        todoRefreshSpin?.cancel()
        todoRefreshSpin = startSpin(todoRefreshIcon)
        todoRefreshLabel?.text = "同步中…"
        if (showPullBanner) {
            todoPullBanner?.visibility = View.VISIBLE
            todoPullBanner?.alpha = 1f
            todoPullText?.text = "正在同步最新待办…"
            todoPullSpin?.cancel()
            todoPullSpin = startSpin(todoPullIcon)
        }
        ui.postDelayed(todoSyncTimeout, 4500L)
    }

    private fun finishTodoSyncFeedback(timedOut: Boolean) {
        if (!todoSyncAwaiting) return
        todoSyncAwaiting = false
        ui.removeCallbacks(todoSyncTimeout)
        todoRefreshSpin?.cancel()
        todoRefreshSpin = null
        todoRefreshIcon?.rotation = 0f
        todoPullSpin?.cancel()
        todoPullSpin = null
        todoPullIcon?.rotation = 0f
        if (timedOut) {
            todoRefreshLabel?.text = "刷新"
            todoPullBanner?.visibility = View.GONE
            toast("同步超时，请检查电脑连接")
            return
        }
        val count = PhoneService.todos.size
        todoRefreshLabel?.text = "已同步"
        if (todoPullBanner?.visibility == View.VISIBLE) {
            todoPullText?.text = "✓ 已同步（${count} 条）"
            ui.postDelayed({ todoPullBanner?.visibility = View.GONE }, 900L)
        }
        if (todoSyncToastOnDone) {
            toast("已同步最新待办（${count} 条）")
        }
        ui.removeCallbacks(todoSyncResetLabel)
        ui.postDelayed(todoSyncResetLabel, 1600L)
    }

    private fun triggerSmartHomeSync() {
        if (!PhoneService.requestDashboardSync()) {
            toast("尚未连上电脑")
            return
        }
        ui.removeCallbacks(smartHomeSyncTimeout)
        ui.removeCallbacks(smartHomeSyncResetLabel)
        smartHomeSyncAwaiting = true
        smartHomeSyncBaseSeq = PhoneService.smartHomeSyncSeq
        smartHomeRefreshSpin?.cancel()
        smartHomeRefreshSpin = startSpin(smartHomeRefreshIcon)
        smartHomeRefreshLabel?.text = "同步中…"
        ui.postDelayed(smartHomeSyncTimeout, 4500L)
    }

    private fun finishSmartHomeSyncFeedback(timedOut: Boolean) {
        if (!smartHomeSyncAwaiting) return
        smartHomeSyncAwaiting = false
        ui.removeCallbacks(smartHomeSyncTimeout)
        smartHomeRefreshSpin?.cancel()
        smartHomeRefreshSpin = null
        smartHomeRefreshIcon?.rotation = 0f
        if (timedOut) {
            smartHomeRefreshLabel?.text = "刷新"
            toast("设备刷新超时")
            return
        }
        smartHomeRefreshLabel?.text = "已同步"
        toast("已刷新家居状态")
        ui.removeCallbacks(smartHomeSyncResetLabel)
        ui.postDelayed(smartHomeSyncResetLabel, 1600L)
    }

    private fun cardDivider(p: PhoneTheme.Palette): View = View(this).apply {
        setBackgroundColor(Color.argb(if (p.isDark) 90 else 110, Color.red(p.border), Color.green(p.border), Color.blue(p.border)))
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, 1).apply {
            topMargin = dp(2f)
            bottomMargin = dp(2f)
        }
    }

    private fun styledButton(label: String, p: PhoneTheme.Palette, d: Float, primary: Boolean = false, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            textSize = 13f
            isAllCaps = false
            stateListAnimator = null
            elevation = 0f
            setTypeface(null, if (primary) Typeface.BOLD else Typeface.NORMAL)
            setTextColor(if (primary) p.ctaInk else p.textPrimary)
            background = PhoneTheme.roundBg(if (primary) p.ctaBg else p.elevated, if (primary) p.accent else p.border, 12f, d)
            minHeight = dp(40f)
            minimumHeight = dp(40f)
            setPadding(dp(12f), dp(8f), dp(12f), dp(8f))
            setOnClickListener { onClick() }
        }
    }

    private fun plusTile(
        icon: UiIcons.Kind,
        label: String,
        p: PhoneTheme.Palette,
        d: Float,
        accentTint: Boolean = false,
        onClick: () -> Unit,
    ): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(4f), dp(8f), dp(4f), dp(8f))
            background = PhoneTheme.roundBg(p.elevated, p.border, 14f, d)
            setOnClickListener { onClick() }
            val badge = FrameLayout(this@MainActivity).apply {
                background = PhoneTheme.roundBg(if (accentTint) p.accentSoft else p.surface, 0, 12f, d)
                addView(ImageView(this@MainActivity).apply {
                    setImageDrawable(UiIcons.drawable(icon, if (accentTint) p.accent else p.textPrimary, dp(18f), 1.85f, d))
                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                }, FrameLayout.LayoutParams(dp(18f), dp(18f), Gravity.CENTER))
            }
            addView(badge, LinearLayout.LayoutParams(dp(38f), dp(38f)).apply { bottomMargin = dp(6f) })
            addView(TextView(this@MainActivity).apply {
                text = label
                textSize = 11.5f
                setTextColor(p.textPrimary)
                maxLines = 1
            })
        }
    }

    private fun toolChip(icon: UiIcons.Kind, label: String, p: PhoneTheme.Palette, d: Float, onClick: () -> Unit): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(8f), dp(10f), dp(8f), dp(10f))
            background = PhoneTheme.roundBg(p.elevated, p.border, 12f, d)
            setOnClickListener { onClick() }
            addView(ImageView(this@MainActivity).apply {
                setImageDrawable(UiIcons.drawable(icon, p.accent, dp(14f), 1.85f, d))
                scaleType = ImageView.ScaleType.CENTER_INSIDE
            }, LinearLayout.LayoutParams(dp(14f), dp(14f)).apply { marginEnd = dp(6f) })
            addView(TextView(this@MainActivity).apply {
                text = label
                textSize = 12f
                setTextColor(p.textPrimary)
                maxLines = 1
            })
        }
    }

    private fun styledSwitch(label: String, checked: Boolean, p: PhoneTheme.Palette, onChanged: (Boolean) -> Unit): Switch {
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        val thumbColors = ColorStateList(states, intArrayOf(p.accent, p.textMuted))
        val trackColors = ColorStateList(states, intArrayOf(p.accentSoft, p.border))
        return Switch(this).apply {
            text = label
            textSize = 13.5f
            setTextColor(p.textPrimary)
            setPadding(0, dp(10f), 0, dp(10f))
            thumbTintList = thumbColors
            trackTintList = trackColors
            isChecked = checked
            setOnCheckedChangeListener { _, on -> onChanged(on) }
        }
    }

    private fun lpBottom(bottomDp: Float) = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
        bottomMargin = dp(bottomDp)
    }

    private fun formatChatText(raw: String, p: PhoneTheme.Palette, onAccent: Boolean): CharSequence {
        val sb = SpannableStringBuilder(raw)
        val regex = Regex("（[^）]{1,28}）|\\([^)]{1,28}\\)|\\*[^*]{1,28}\\*")
        val cueColor = if (onAccent) Color.argb(210, Color.red(p.ctaInk), Color.green(p.ctaInk), Color.blue(p.ctaInk)) else p.textMuted
        for (m in regex.findAll(raw)) {
            sb.setSpan(StyleSpan(Typeface.ITALIC), m.range.first, m.range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.setSpan(ForegroundColorSpan(cueColor), m.range.first, m.range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return sb
    }

    private fun loadStickerInto(iv: ImageView, file: File): Boolean {
        if (!file.exists() || file.length() <= 0) return false
        return try {
            if (Build.VERSION.SDK_INT >= 28) {
                val src = ImageDecoder.createSource(file)
                val dr = ImageDecoder.decodeDrawable(src) { decoder, _, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
                iv.setImageDrawable(dr)
                if (dr is AnimatedImageDrawable) dr.start()
                true
            } else {
                val bmp = BitmapFactory.decodeFile(file.absolutePath) ?: return false
                iv.setImageBitmap(bmp)
                true
            }
        } catch (_: Throwable) {
            try {
                val bmp = BitmapFactory.decodeFile(file.absolutePath) ?: return false
                iv.setImageBitmap(bmp)
                true
            } catch (_: Throwable) {
                false
            }
        }
    }

    private fun renderStickerDrawer() {
        val p = PhoneTheme.palette(this)
        val d = resources.displayMetrics.density
        stickerGridBox.removeAllViews()
        val pack = PhoneService.stickerPack
        if (pack.isEmpty()) {
            stickerGridBox.addView(TextView(this).apply {
                text = "正在同步电脑常用表情库…（如为空，请确认电脑已开启微信读取）"
                textSize = 12f
                gravity = Gravity.CENTER
                setTextColor(p.textMuted)
                setPadding(dp(12f), dp(28f), dp(12f), dp(12f))
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            return
        }
        val cols = 4
        var idx = 0
        var requestedThisPass = 0
        while (idx < pack.size) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            for (c in 0 until cols) {
                val item = pack.getOrNull(idx++)
                if (item == null) {
                    row.addView(View(this), LinearLayout.LayoutParams(0, dp(72f), 1f))
                    continue
                }
                val tile = FrameLayout(this).apply {
                    setPadding(dp(6f), dp(6f), dp(6f), dp(6f))
                    background = PhoneTheme.roundBg(p.elevated, p.border, 12f, d)
                    setOnClickListener {
                        if (PhoneService.sendChatSticker(item.file, item.meaning)) {
                            stickerDrawerOpen = false
                            stickerDrawer.visibility = View.GONE
                            stickerBtn.setImageDrawable(UiIcons.drawable(UiIcons.Kind.SMILE, p.textSecondary, dp(19f), 1.85f, d))
                        } else {
                            toast("还没连上电脑，等连上再发表情")
                        }
                    }
                }
                val cacheFile = PhoneService.stickerCacheFile(this, item.file)
                val iv = ImageView(this).apply {
                    scaleType = ImageView.ScaleType.FIT_CENTER
                }
                if (loadStickerInto(iv, cacheFile)) {
                    tile.addView(iv, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
                } else {
                    if (requestedThisPass < 8) {
                        if (PhoneService.requestStickerAsset(item.file)) requestedThisPass++
                    }
                    tile.addView(TextView(this).apply {
                        text = item.meaning.take(4).ifEmpty { "…" }
                        textSize = 10.5f
                        gravity = Gravity.CENTER
                        setTextColor(p.textMuted)
                    }, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
                }
                row.addView(tile, LinearLayout.LayoutParams(0, dp(72f), 1f).apply {
                    if (c < cols - 1) marginEnd = dp(6f)
                })
            }
            stickerGridBox.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                bottomMargin = dp(6f)
            })
        }
    }

    private fun renderChatMessages() {
        val p = PhoneTheme.palette(this)
        val d = resources.displayMetrics.density
        chatListBox.removeAllViews()
        val items = synchronized(PhoneService.chatItems) { PhoneService.chatItems.toList() }
        if (items.isEmpty()) return
        for (item in items) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = if (item.isUser) Gravity.END else Gravity.START
            }
            val stack = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = if (item.isUser) Gravity.END else Gravity.START
            }
            if (item.text.isNotEmpty()) {
                val bubble = TextView(this).apply {
                    text = formatChatText(item.text, p, item.isUser)
                    textSize = 14.5f
                    setLineSpacing(dp(2.5f).toFloat(), 1f)
                    setTextColor(if (item.isUser) (if (p.isDark) 0xFF141518.toInt() else 0xFFFFFFFF.toInt()) else p.textPrimary)
                    setPadding(dp(13f), dp(9f), dp(13f), dp(9f))
                    background = PhoneTheme.roundBg(
                        if (item.isUser) p.userBubbleBg else p.petBubbleBg,
                        if (item.isUser) 0 else p.border,
                        16f,
                        d,
                    )
                    maxWidth = (resources.displayMetrics.widthPixels * 0.76f).toInt()
                }
                stack.addView(bubble)
            }
            if (item.stickerFile.isNotEmpty()) {
                val f = PhoneService.stickerCacheFile(this, item.stickerFile)
                val iv = ImageView(this).apply {
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setPadding(dp(6f), dp(6f), dp(6f), dp(6f))
                    background = PhoneTheme.roundBg(p.petBubbleBg, p.border, 14f, d)
                }
                if (loadStickerInto(iv, f)) {
                    stack.addView(iv, LinearLayout.LayoutParams(dp(132f), dp(132f)).apply {
                        if (item.text.isNotEmpty()) topMargin = dp(6f)
                    })
                } else {
                    PhoneService.requestStickerAsset(item.stickerFile)
                    stack.addView(TextView(this).apply {
                        text = "[表情${if (item.stickerMeaning.isNotEmpty()) "·${item.stickerMeaning}" else ""}]"
                        textSize = 12.5f
                        setTextColor(p.textSecondary)
                        setPadding(dp(12f), dp(8f), dp(12f), dp(8f))
                        background = PhoneTheme.roundBg(p.petBubbleBg, p.border, 14f, d)
                    }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                        if (item.text.isNotEmpty()) topMargin = dp(6f)
                    })
                }
            }
            row.addView(stack)
            chatListBox.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                bottomMargin = dp(10f)
            })
        }
        chatScroll.post { chatScroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun renderTodayOverview() {
        val next = PhoneService.todos.firstOrNull { it.dueAt.isNotBlank() } ?: PhoneService.todos.firstOrNull()
        val wTemp = PhoneService.weatherTempC
        val wStr = if (wTemp != null) {
            val lo = PhoneService.weatherLowC?.let { kotlin.math.round(it).toInt() }
            val hi = PhoneService.weatherHighC?.let { kotlin.math.round(it).toInt() }
            val range = if (lo != null && hi != null) "（${lo}°/${hi}°）" else ""
            val lbl = PhoneService.weatherLabel.ifBlank { "" }
            val tip = when {
                PhoneService.weatherCode == "rain" || PhoneService.weatherCode == "storm" -> " · 记得带伞"
                wTemp <= 8.0 -> " · 天冷加衣"
                else -> ""
            }
            "${if (lbl.isNotEmpty()) "$lbl " else ""}${kotlin.math.round(wTemp).toInt()}°C$range$tip"
        } else ""

        todayOverviewTitle.text = if (next != null) {
            val dueShort = if (next.dueAt.length >= 16) next.dueAt.substring(5, 16) else next.dueAt
            if (dueShort.isNotBlank()) "下一件 · $dueShort  ${next.what}" else "手头待办 · ${next.what}"
        } else {
            "今日日程清清爽爽，暂无紧迫待办"
        }

        val devCount = PhoneService.smartDevices.count { it.online }
        val parts = ArrayList<String>()
        if (wStr.isNotEmpty()) parts.add(wStr)
        parts.add("进行中 ${PhoneService.todos.size} 件")
        if (devCount > 0) parts.add("在线家居 $devCount 台")
        if (PhoneService.lastTodosSyncAt > 0L) {
            val syncTime = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
                .format(java.util.Date(PhoneService.lastTodosSyncAt))
            parts.add("同步 $syncTime")
        }
        todayOverviewSub.text = parts.joinToString(" · ")
    }

    private fun renderTodos() {
        val p = PhoneTheme.palette(this)
        val d = resources.displayMetrics.density
        todoListBox.removeAllViews()
        val items = PhoneService.todos
        todoEmptyView.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        val okRipple = Color.argb(72, Color.red(p.ok), Color.green(p.ok), Color.blue(p.ok))
        val dropRipple = Color.argb(60, Color.red(p.err), Color.green(p.err), Color.blue(p.err))
        for (t in items) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(56f)
                setPadding(dp(4f), dp(4f), dp(4f), dp(4f))
                background = PhoneTheme.roundBg(p.elevated, p.border, 13f, d)
            }
            val checkCircle = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                setImageDrawable(UiIcons.drawable(UiIcons.Kind.CHECK, p.ok, dp(14f), 2.2f, d))
                background = PhoneTheme.roundBg(p.surface, p.ok, 99f, d)
            }
            val checkHitArea = FrameLayout(this).apply {
                isClickable = true
                isFocusable = true
                background = PhoneTheme.rippleRoundBg(0, okRipple, 0, 99f, d)
                addView(checkCircle, FrameLayout.LayoutParams(dp(26f), dp(26f), Gravity.CENTER))
            }
            val titleView = TextView(this@MainActivity).apply {
                text = t.what
                textSize = 14.5f
                setTextColor(p.textPrimary)
            }
            val mid = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(4f), dp(6f), dp(6f), dp(6f))
                addView(titleView)
                val metaRow = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(3f), 0, 0)
                    addView(TextView(this@MainActivity).apply {
                        text = if (t.dueAt.isNotEmpty()) t.dueAt.take(16).replace("T", " ") else "未定时间"
                        textSize = 11.5f
                        setTextColor(p.textMuted)
                    })
                    if (t.watched) {
                        val watchPill = LinearLayout(this@MainActivity).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            setPadding(dp(6f), dp(1.5f), dp(6f), dp(1.5f))
                            background = PhoneTheme.roundBg(p.accentSoft, 0, 99f, d)
                            addView(ImageView(this@MainActivity).apply {
                                setImageDrawable(UiIcons.drawable(UiIcons.Kind.EYE, p.accent, dp(12f), 1.85f, d))
                            }, LinearLayout.LayoutParams(dp(12f), dp(12f)).apply { marginEnd = dp(3f) })
                            addView(TextView(this@MainActivity).apply {
                                text = "在盯"
                                textSize = 10.5f
                                setTextColor(p.accent)
                            })
                        }
                        addView(watchPill, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(8f) })
                    }
                }
                addView(metaRow)
            }
            val dropIcon = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                setImageDrawable(UiIcons.drawable(UiIcons.Kind.CLOSE, p.textMuted, dp(15f), 2.0f, d))
            }
            val dropHitArea = FrameLayout(this).apply {
                isClickable = true
                isFocusable = true
                background = PhoneTheme.rippleRoundBg(0, dropRipple, 0, 99f, d)
                addView(dropIcon, FrameLayout.LayoutParams(dp(24f), dp(24f), Gravity.CENTER))
            }

            var handled = false
            fun triggerRowAction(op: String, triggerView: View) {
                if (handled) return
                triggerView.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                if (!PhoneService.sendTodoAction(op, id = t.id)) {
                    toast("未连上电脑")
                    return
                }
                handled = true
                checkHitArea.isEnabled = false
                dropHitArea.isEnabled = false
                todosShown = PhoneService.todosVersion
                renderTodayOverview()
                val remain = PhoneService.todos.size
                if (remain > 0) {
                    navTodoBadge.visibility = View.VISIBLE
                    navTodoBadge.text = if (remain > 99) "99+" else remain.toString()
                } else {
                    navTodoBadge.visibility = View.GONE
                }
                if (op == "done") {
                    checkCircle.background = PhoneTheme.roundBg(p.ok, p.ok, 99f, d)
                    checkCircle.setImageDrawable(UiIcons.drawable(UiIcons.Kind.CHECK, Color.WHITE, dp(14f), 2.4f, d))
                    checkCircle.animate().scaleX(1.16f).scaleY(1.16f).setDuration(90L).start()
                    titleView.paintFlags = titleView.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
                    titleView.setTextColor(p.textMuted)
                } else {
                    dropIcon.setImageDrawable(UiIcons.drawable(UiIcons.Kind.CLOSE, p.err, dp(15f), 2.2f, d))
                    titleView.setTextColor(p.textMuted)
                }
                todoAnimatingCount++
                row.animate()
                    .alpha(0f)
                    .translationX(if (op == "done") dp(20f).toFloat() else -dp(16f).toFloat())
                    .setStartDelay(55L)
                    .setDuration(170L)
                    .withEndAction {
                        todoAnimatingCount = (todoAnimatingCount - 1).coerceAtLeast(0)
                        if (todoAnimatingCount == 0) {
                            todoRenderDeferred = false
                            todosShown = PhoneService.todosVersion
                            renderTodos()
                        }
                    }
                    .start()
            }

            checkHitArea.setOnClickListener { triggerRowAction("done", it) }
            dropHitArea.setOnClickListener { triggerRowAction("drop", it) }

            row.addView(checkHitArea, LinearLayout.LayoutParams(dp(50f), dp(50f)))
            row.addView(mid, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            row.addView(dropHitArea, LinearLayout.LayoutParams(dp(44f), dp(48f)))
            todoListBox.addView(row, lpBottom(8f))
        }
    }

    private fun renderSmartWatches() {
        val p = PhoneTheme.palette(this)
        val d = resources.displayMetrics.density
        smartWatchListBox.removeAllViews()
        val items = PhoneService.smartWatches
        if (items.isEmpty()) {
            smartWatchCard.visibility = View.GONE
            return
        }
        smartWatchCard.visibility = View.VISIBLE
        for (w in items) {
            val hasAlert = w.latestAlert.isNotBlank()
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
                background = PhoneTheme.roundBg(p.elevated, if (hasAlert) p.accent else p.border, 13f, d)
            }
            val top = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val kindTag = when (w.kind) {
                "stock" -> "行情"
                "ticket_sale" -> "车票/开售"
                "price_drop" -> "降价"
                else -> "盯守"
            }
            top.addView(TextView(this).apply {
                text = kindTag
                textSize = 10.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(p.accent)
                setPadding(dp(7f), dp(2f), dp(7f), dp(2f))
                background = PhoneTheme.roundBg(p.accentSoft, 0, 99f, d)
            }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dp(8f) })
            top.addView(TextView(this).apply {
                text = w.title
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
                setTextColor(p.textPrimary)
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            if (w.state == "active") {
                top.addView(TextView(this).apply {
                    text = "停盯"
                    textSize = 11.5f
                    setTextColor(p.err)
                    setPadding(dp(10f), dp(4f), dp(10f), dp(4f))
                    background = PhoneTheme.roundBg(p.surface, p.err, 99f, d)
                    setOnClickListener { v ->
                        v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        if (PhoneService.sendSmartWatchAction("stop", w.id)) {
                            toast("已停止盯守「${w.title.take(12)}」")
                        } else {
                            toast("未连上电脑")
                        }
                    }
                }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(8f) })
            }
            row.addView(top)
            if (w.detail.isNotBlank()) {
                row.addView(TextView(this).apply {
                    text = w.detail
                    textSize = 12f
                    setTextColor(p.textSecondary)
                    setPadding(0, dp(4f), 0, 0)
                })
            }
            if (hasAlert) {
                row.addView(TextView(this).apply {
                    text = "${w.latestAlert}"
                    textSize = 12.5f
                    setTextColor(p.accent)
                    setPadding(0, dp(4f), 0, 0)
                })
            }
            smartWatchListBox.addView(row, lpBottom(8f))
        }
    }

    private fun renderDailyReport() {
        val p = PhoneTheme.palette(this)
        val d = resources.displayMetrics.density
        dailyReportBox.removeAllViews()
        val rep = PhoneService.dailyReport
        if (rep == null) {
            dailyReportCard.visibility = View.GONE
            return
        }
        dailyReportCard.visibility = View.VISIBLE
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(TextView(this).apply {
            text = if (rep.isLivePreview) "${rep.title}（实时预览）" else rep.title
            textSize = 13.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(p.textPrimary)
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        header.addView(TextView(this).apply {
            text = rep.moodLabel
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(p.accent)
            setPadding(dp(8f), dp(2f), dp(8f), dp(2f))
            background = PhoneTheme.roundBg(p.accentSoft, 0, 99f, d)
        })
        dailyReportBox.addView(header)

        val stats = ArrayList<String>()
        stats.add("办完 ${rep.todosDone} 件")
        rep.sleepMin?.let { sm -> if (sm >= 60) stats.add("睡眠 ${"%.1f".format(sm / 60.0)}h") }
        if (rep.screenTotalMin >= 15) stats.add("电脑 ${"%.1f".format(rep.screenTotalMin / 60.0)}h")
        rep.phoneScreenMin?.let { pm -> if (pm >= 15) stats.add("手机 ${"%.1f".format(pm / 60.0)}h") }
        dailyReportBox.addView(TextView(this).apply {
            text = stats.joinToString(" · ")
            textSize = 12f
            setTextColor(p.textMuted)
            setPadding(0, dp(4f), 0, dp(6f))
        })
        if (rep.summaryText.isNotBlank()) {
            dailyReportBox.addView(TextView(this).apply {
                text = rep.summaryText
                textSize = 13f
                setTextColor(p.textPrimary)
            })
        }
        if (rep.highlights.isNotEmpty()) {
            val hlBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(10f), dp(7f), dp(10f), dp(7f))
                background = PhoneTheme.roundBg(p.elevated, p.border, 11f, d)
            }
            for (h in rep.highlights.take(3)) {
                hlBox.addView(TextView(this).apply {
                    text = "· $h"
                    textSize = 12f
                    setTextColor(p.textSecondary)
                    setPadding(0, dp(1.5f), 0, dp(1.5f))
                })
            }
            dailyReportBox.addView(hlBox, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8f) })
        }
        if (rep.personaNote.isNotBlank()) {
            dailyReportBox.addView(TextView(this).apply {
                text = "“${rep.personaNote}”"
                textSize = 12.5f
                setTextColor(p.textSecondary)
                setPadding(0, dp(8f), 0, 0)
            })
        }
    }

    private fun renderSmartHome() {
        val p = PhoneTheme.palette(this)
        val d = resources.displayMetrics.density
        smartHomeBox.removeAllViews()
        val devs = PhoneService.smartDevices
        if (devs.isEmpty()) {
            smartHomeBox.addView(TextView(this).apply {
                text = "暂未同步到家居设备，点右上角「刷新」或在电脑控制台接入米家设备。"
                textSize = 12.5f
                setTextColor(p.textMuted)
            })
            return
        }
        for (dev in devs) {
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12f), dp(11f), dp(12f), dp(11f))
                background = PhoneTheme.roundBg(p.elevated, p.border, 13f, d)
            }
            val head = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val info = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(TextView(this@MainActivity).apply {
                    text = dev.alias
                    textSize = 14f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(p.textPrimary)
                })
                val briefSub = if (!dev.online) "离线" else dev.summary.ifBlank { "在线" }
                addView(TextView(this@MainActivity).apply {
                    text = briefSub
                    textSize = 11.5f
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setTextColor(p.textSecondary)
                })
            }
            head.addView(info, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            val hasPowerToggle = dev.domains.any { it == "light" || it == "switch" || it == "fan" || it == "climate" }
            if (hasPowerToggle) {
                val isOn = dev.powerState.isNotEmpty() && dev.powerState != "off" && dev.powerState != "unavailable"
                head.addView(TextView(this).apply {
                    text = if (isOn) "关闭" else "开启"
                    textSize = 12f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(if (isOn) p.ctaInk else p.textPrimary)
                    setPadding(dp(12f), dp(6f), dp(12f), dp(6f))
                    background = PhoneTheme.roundBg(if (isOn) p.ctaBg else p.surface, if (isOn) 0 else p.border, 99f, d)
                    setOnClickListener {
                        if (!PhoneService.sendSmartHomeAct(dev.deviceKey, if (isOn) "turn_off" else "turn_on")) {
                            toast("未连上电脑")
                        }
                    }
                })
            }
            box.addView(head)

            val tiles = if (dev.metrics.isNotEmpty()) {
                dev.metrics.take(4)
            } else {
                dev.ports.take(4).map { port ->
                    PhoneService.PhoneSmartMetric(
                        label = port.label,
                        value = if (port.active) String.format("%.1fW", port.powerW) else "空闲",
                        sub = if (port.active) port.protocol else "",
                        active = port.active,
                    )
                }
            }
            if (tiles.isNotEmpty()) {
                val tileRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, dp(8f), 0, 0)
                }
                for (t in tiles) {
                    val txt = buildString {
                        append(t.label).append("\n").append(t.value)
                        if (t.sub.isNotEmpty()) append("\n").append(t.sub)
                    }
                    tileRow.addView(TextView(this).apply {
                        text = txt
                        textSize = 10.5f
                        gravity = Gravity.CENTER
                        setTextColor(if (t.active) p.accent else p.textMuted)
                        setPadding(dp(5f), dp(6f), dp(5f), dp(6f))
                        background = PhoneTheme.roundBg(if (t.active) p.accentSoft else p.surface, p.border, 9f, d)
                    }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(5f) })
                }
                box.addView(tileRow)
            }

            val qs = dev.quickSlider ?: if (dev.domains.contains("light") && dev.online) {
                PhoneService.PhoneQuickSlider("", "light", "亮度", dev.brightnessPct ?: 30, 1, 100, "%")
            } else null
            if (qs != null && dev.online && qs.max > qs.min) {
                val span = (qs.max - qs.min).coerceAtLeast(1)
                val sliderLabel = TextView(this).apply {
                    text = "${qs.label}：${qs.value}${qs.unit}"
                    textSize = 11.5f
                    setTextColor(p.textSecondary)
                    setPadding(0, dp(8f), 0, 0)
                }
                val seek = SeekBar(this).apply {
                    max = span
                    progress = (qs.value - qs.min).coerceIn(0, span)
                    setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(sb: SeekBar?, prog: Int, fromUser: Boolean) {
                            sliderLabel.text = "${qs.label}：${qs.min + prog}${qs.unit}"
                        }
                        override fun onStartTrackingTouch(sb: SeekBar?) {}
                        override fun onStopTrackingTouch(sb: SeekBar?) {
                            val target = qs.min + (sb?.progress ?: 0)
                            if (qs.domain == "light") {
                                PhoneService.sendSmartHomeAct(dev.deviceKey, "set_brightness", brightnessPct = target)
                            } else if (qs.domain == "number" && qs.entityId.isNotEmpty()) {
                                PhoneService.sendSmartHomeAct(dev.deviceKey, "set_number", entityId = qs.entityId, value = target.toDouble())
                            }
                        }
                    })
                }
                box.addView(sliderLabel)
                box.addView(seek)
            }

            val qsel = dev.quickSelect
            if (qsel != null && dev.online && qsel.options.size in 2..5) {
                val modeRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, dp(8f), 0, 0)
                }
                for (opt in qsel.options) {
                    val on = opt == qsel.current
                    modeRow.addView(TextView(this).apply {
                        text = opt
                        textSize = 10.5f
                        gravity = Gravity.CENTER
                        setTextColor(if (on) p.ctaInk else p.textSecondary)
                        setPadding(dp(6f), dp(5f), dp(6f), dp(5f))
                        background = PhoneTheme.roundBg(if (on) p.ctaBg else p.surface, if (on) 0 else p.border, 99f, d)
                        setOnClickListener {
                            PhoneService.sendSmartHomeAct(dev.deviceKey, "select_option", entityId = qsel.entityId, option = opt)
                        }
                    }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(5f) })
                }
                box.addView(modeRow)
            }
            smartHomeBox.addView(box, lpBottom(8f))
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val fromHistory = (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0
        if (fromHistory) return
        answerFromIntent(intent)
        handlePairExtraFromIntent(intent)
        talkFromIntent(intent)
        cameraFromIntent(intent)
    }

    private fun handlePairExtraFromIntent(i: Intent?) {
        val raw = i?.getStringExtra("pair")?.trim().orEmpty()
        if (raw.isEmpty()) return
        i?.removeExtra("pair")
        val existing = Pairing.load(this)
        val parsedHost = try {
            val j = org.json.JSONObject(raw)
            val lan = j.optJSONArray("lan")?.optString(0).orEmpty()
            val relay = j.optString("relay").orEmpty()
            val id = j.optString("id").take(8)
            listOfNotNull(
                lan.takeIf { it.isNotEmpty() }?.let { "局域网：$it" },
                relay.takeIf { it.isNotEmpty() }?.let { "中继：$it" },
                id.takeIf { it.isNotEmpty() }?.let { "节点：$it…" },
            ).joinToString("\n")
        } catch (_: Exception) { "" }
        val detail = if (parsedHost.isNotEmpty()) "\n\n$parsedHost" else ""
        val warn = if (existing != null) "当前手机已配对电脑，确认覆盖为新的配对目标吗？" else "收到外部配对请求，确认配对此电脑吗？"
        android.app.AlertDialog.Builder(this)
            .setTitle("确认配对电脑")
            .setMessage("$warn$detail")
            .setPositiveButton("确认配对") { _, _ -> usePairing(raw) }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun answerFromIntent(i: Intent?) {
        if (i?.getBooleanExtra("live_panel", false) != true) return
        val nonce = i.getStringExtra(PhoneService.EXTRA_INTERNAL_NONCE)
        i.removeExtra("live_panel")
        i.removeExtra(PhoneService.EXTRA_INTERNAL_NONCE)
        if (nonce != PhoneService.INTENT_NONCE) return
        showAnswers()
    }

    private fun showAnswers() {
        if (isFinishing || isDestroyed || answerDialog?.isShowing == true) return
        (liveCardBox.parent as? android.view.ViewGroup)?.removeView(liveCardBox)
        liveCardBox.visibility = View.VISIBLE
        val scroll = android.widget.ScrollView(this).apply { addView(liveCardBox) }
        answerDialog = android.app.AlertDialog.Builder(this)
            .setView(scroll)
            .setPositiveButton("收起", null)
            .setOnDismissListener { answerDialog = null }
            .show()
    }

    override fun onDestroy() {
        ui.removeCallbacksAndMessages(null)
        todoRefreshSpin?.cancel(); todoRefreshSpin = null
        todoPullSpin?.cancel(); todoPullSpin = null
        smartHomeRefreshSpin?.cancel(); smartHomeRefreshSpin = null
        answerDialog?.dismiss()
        answerDialog = null
        cachedCustomBgBitmap = null
        cachedPetBgBitmap = null
        super.onDestroy()
    }

    private fun cameraFromIntent(i: Intent?) {
        if (i == null || !i.getBooleanExtra("camera_request", false)) return
        val nonce = i.getStringExtra(PhoneService.EXTRA_INTERNAL_NONCE)
        i.removeExtra("camera_request")
        i.removeExtra(PhoneService.EXTRA_INTERNAL_NONCE)
        if (nonce != PhoneService.INTENT_NONCE) return
        val prompt = PhoneService.pendingCamPrompt
        val goal = PhoneService.pendingCamGoal
        PhoneService.clearPendingCameraRequest()
        startCameraLook(prompt, goal)
    }

    private fun talkFromIntent(i: Intent?) {
        if (i == null || !i.hasExtra("talk")) return
        val nonce = i.getStringExtra(PhoneService.EXTRA_INTERNAL_NONCE)
        val want = i.getBooleanExtra("talk", false)
        i.removeExtra("talk")
        i.removeExtra(PhoneService.EXTRA_INTERNAL_NONCE)
        if (nonce != PhoneService.INTENT_NONCE) return
        if (want != PhoneService.talkOn) toggleTalk()
    }

    private fun toggleTalk() {
        if (PhoneService.talkOn) { PhoneService.start(this, PhoneService.ACTION_TALK_OFF); return }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { askTalkMic.launch(Manifest.permission.RECORD_AUDIO); return }
        PhoneService.start(this, PhoneService.ACTION_TALK_ON)
    }

    private fun sendChatText() {
        val text = chatInput.text?.toString()?.trim().orEmpty()
        if (text.isEmpty()) return
        if (PhoneService.sendChatText(text)) {
            chatInput.setText("")
        } else {
            toast("还没连上，等连上再发")
        }
    }

    private val askTalkMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) PhoneService.start(this, PhoneService.ACTION_TALK_ON) else toast("没给麦克风权限，说不了话")
    }

    private fun startCameraLook(overridePrompt: String? = null, goalHint: String = "") {
        if (Pairing.load(this) == null) { toast("还没配对电脑"); return }
        if (PhoneService.privacy) { toast("电脑开着隐私模式，摄像头画面已拦截"); return }
        if (overridePrompt != null) pendingCamPrompt = overridePrompt
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            askCamera.launch(Manifest.permission.CAMERA)
            return
        }
        if (goalHint.isNotEmpty()) toast("桌宠想看一眼：$goalHint")
        launchCameraCapture(overridePrompt)
    }

    private val askCamera = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) launchCameraCapture(pendingCamPrompt.ifEmpty { null }) else toast("没给相机权限，拍不了")
    }

    private val askGlassesCamera = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) startActivity(Intent(this, GlassesPreviewActivity::class.java)) else toast("没给相机权限，打不开眼镜视角预演")
    }

    private val askArCamera = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) startActivity(Intent(this, ArCompanionActivity::class.java)) else toast("未授予相机权限，将使用默认背景打开 AR 模式")
        if (!ok) startActivity(Intent(this, ArCompanionActivity::class.java))
    }

    private val askScanCamera = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) startActivity(Intent(this, ScanMaterialActivity::class.java)) else toast("没给相机权限，打不开多页材料连拍")
    }

    private fun openScanMaterial() {
        if (Pairing.load(this) == null) { toast("还没配对电脑"); return }
        if (PhoneService.privacy) { toast("隐私模式开着，摄像头画面已拦截"); return }
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            askScanCamera.launch(Manifest.permission.CAMERA)
            return
        }
        startActivity(Intent(this, ScanMaterialActivity::class.java))
    }

    private fun openArCompanion() {
        if (Pairing.load(this) == null) { toast("还没配对电脑"); return }
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            askArCamera.launch(Manifest.permission.CAMERA)
            return
        }
        startActivity(Intent(this, ArCompanionActivity::class.java))
    }

    private fun openGlassesPreview() {
        if (Pairing.load(this) == null) { toast("还没配对电脑"); return }
        if (PhoneService.privacy) { toast("电脑开着隐私模式，摄像头画面已拦截"); return }
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            askGlassesCamera.launch(Manifest.permission.CAMERA)
            return
        }
        startActivity(Intent(this, GlassesPreviewActivity::class.java))
    }

    private fun launchCameraCapture(overridePrompt: String? = null) {
        try {
            val dir = File(cacheDir, "camera_look").apply { mkdirs() }
            val file = File(dir, "snap_${System.currentTimeMillis()}.jpg")
            pendingCamFile = file
            pendingCamPrompt = overridePrompt ?: chatInput.text?.toString()?.trim().orEmpty()
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
            takePhoto.launch(uri)
        } catch (e: Exception) {
            toast("打不开相机：${e.message ?: "未知错误"}")
        }
    }

    private val takePhoto = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val file = pendingCamFile
        val prompt = pendingCamPrompt
        pendingCamFile = null
        pendingCamPrompt = ""
        if (!ok || file == null || !file.exists()) {
            file?.delete()
            return@registerForActivityResult
        }
        Thread({
            val jpeg = try { encodeCameraLookJpeg(file) } catch (_: Exception) { null }
            finally { file.delete() }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (jpeg == null || jpeg.isEmpty()) {
                    toast("照片读取失败，请再试一次")
                } else if (PhoneService.sendCameraLook(jpeg, prompt)) {
                    if (prompt.isNotEmpty()) chatInput.setText("")
                    toast("照片已发送，请稍候")
                } else {
                    toast("还没连上桌宠，请稍后再试")
                }
            }
        }, "camera-look").start()
    }

    private fun encodeCameraLookJpeg(file: File): ByteArray? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val rawW = bounds.outWidth
        val rawH = bounds.outHeight
        if (rawW <= 0 || rawH <= 0) return null
        val maxEdge = 960
        var sample = 1
        while (maxOf(rawW / sample, rawH / sample) > maxEdge * 2) sample *= 2
        val rawBmp = BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val rot = try {
            when (ExifInterface(file.absolutePath).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        } catch (_: Exception) { 0f }
        val longSide = maxOf(rawBmp.width, rawBmp.height)
        val scale = if (longSide > maxEdge) maxEdge.toFloat() / longSide else 1f
        val bmp = if (rot != 0f || scale < 1f) {
            val m = Matrix().apply {
                if (scale < 1f) postScale(scale, scale)
                if (rot != 0f) postRotate(rot)
            }
            Bitmap.createBitmap(rawBmp, 0, 0, rawBmp.width, rawBmp.height, m, true).also {
                if (it !== rawBmp) rawBmp.recycle()
            }
        } else rawBmp
        return try {
            val out = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, 80, out)
            if (out.size() > 450 * 1024) {
                out.reset()
                bmp.compress(Bitmap.CompressFormat.JPEG, 60, out)
            }
            out.toByteArray()
        } finally {
            bmp.recycle()
        }
    }

    override fun onResume() {
        super.onResume()
        PhoneService.appForeground = true
        if (Pairing.load(this) != null && !PhoneService.isRunning()) {
            PhoneService.start(this)
        }
        PhoneService.onUiDirty = { if (!isFinishing && !isDestroyed) refresh() }
        ui.post(tick)
        if (PhoneService.micWanted(this) && !PhoneService.micOn && Pairing.load(this) != null) PhoneService.start(this, PhoneService.ACTION_MIC_ON)
        if (PhoneService.companionWanted(this) && !PhoneService.companionOn && Pairing.load(this) != null) PhoneService.start(this, PhoneService.ACTION_COMPANION_ON)
        if (Wake.enabled(this) && Wake.ready(this) && !PhoneService.wakeOn && Pairing.load(this) != null) PhoneService.start(this, PhoneService.ACTION_WAKE_ON)
        if (::parcelScreenSwitch.isInitialized) {
            val wanted = ParcelAccessibilityService.enabled(this) && ParcelAccessibilityService.allowed(this)
            if (parcelScreenSwitch.isChecked != wanted) parcelScreenSwitch.isChecked = wanted
        }
        val nowUsage = UsageReporter.hasUsageAccess(this)
        if (!hadUsageAccess && nowUsage && Pairing.load(this) != null) {
            PhoneService.start(this, PhoneService.ACTION_KICK)
        }
        hadUsageAccess = nowUsage
        PhoneService.requestDashboardSync()
    }

    override fun onPause() {
        super.onPause()
        PhoneService.appForeground = false
        PhoneService.onUiDirty = null
        ui.removeCallbacks(tick)
        ui.removeCallbacks(todoSyncTimeout)
        ui.removeCallbacks(todoSyncResetLabel)
        ui.removeCallbacks(smartHomeSyncTimeout)
        ui.removeCallbacks(smartHomeSyncResetLabel)
        todoRefreshSpin?.cancel()
        todoPullSpin?.cancel()
        smartHomeRefreshSpin?.cancel()
    }

    private var pendingWakeEnroll = false
    private val askWakeMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        val forEnroll = pendingWakeEnroll
        pendingWakeEnroll = false
        if (!ok) {
            wakeSwitch.isChecked = false
            toast("没给麦克风权限，唤醒词没法用")
            return@registerForActivityResult
        }
        if (forEnroll) {
            toast("念 ${Wake.TAKES} 遍名字，每遍中间停一下")
            PhoneService.start(this, PhoneService.ACTION_WAKE_ENROLL)
        } else if (Wake.ready(this)) {
            wakeSwitch.isChecked = true
            PhoneService.start(this, PhoneService.ACTION_WAKE_ON)
        }
    }

    private fun setWake(on: Boolean) {
        if (!on) { PhoneService.start(this, PhoneService.ACTION_WAKE_OFF); return }
        if (!Wake.ready(this)) { wakeSwitch.isChecked = false; toast("先点下面「录名字」"); return }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            wakeSwitch.isChecked = false
            pendingWakeEnroll = false
            askWakeMic.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        PhoneService.start(this, PhoneService.ACTION_WAKE_ON)
    }

    private fun enroll() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            pendingWakeEnroll = true
            askWakeMic.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        toast("念 ${Wake.TAKES} 遍名字，每遍中间停一下")
        PhoneService.start(this, PhoneService.ACTION_WAKE_ENROLL)
    }

    private fun syncOfflineSpeaker() {
        if (Pairing.load(this) == null) {
            toast("请先扫码配对电脑")
            return
        }
        PhoneService.start(this, PhoneService.ACTION_OFFLINE_SPEAKER_SYNC)
        toast("开始从局域网电脑同步 27MB 离线声纹…")
    }

    private fun renderZoneBanner() {
        zoneBannerBox.removeAllViews()
        if (!PhoneService.zonePrivacy || PhoneService.manualPrivacy) return
        val p = PhoneTheme.palette(this)
        val d = resources.displayMetrics.density
        val place = PhoneService.zonePlaceName.ifEmpty { "自动隐私地点" }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12f), dp(8f), dp(12f), dp(8f))
            setBackgroundColor(if (p.isDark) 0xFF2B2214.toInt() else 0xFFFFF4E0.toInt())
        }
        card.addView(ImageView(this).apply {
            setImageDrawable(UiIcons.drawable(UiIcons.Kind.LOCK, if (p.isDark) 0xFFF2D49B.toInt() else 0xFF5A3D0E.toInt(), dp(14f), 1.85f, d))
        }, LinearLayout.LayoutParams(dp(14f), dp(14f)).apply { marginEnd = dp(6f) })
        card.addView(TextView(this).apply {
            text = "自动隐私中（$place）· 随身听/定位已暂停"
            textSize = 12f
            setTextColor(if (p.isDark) 0xFFF2D49B.toInt() else 0xFF5A3D0E.toInt())
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        card.addView(TextView(this).apply {
            text = "本次解除"
            textSize = 11.5f
            setTextColor(p.accent)
            setPadding(dp(10f), dp(4f), dp(10f), dp(4f))
            background = PhoneTheme.roundBg(p.surface, p.accent, 99f, d)
            setOnClickListener {
                PhoneService.start(this@MainActivity, PhoneService.ACTION_ZONE_OVERRIDE)
                toast("已解除本次自动隐私")
            }
        })
        zoneBannerBox.addView(card, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }

    private fun renderCameraRequestBox() {
        cameraReqBox.removeAllViews()
        val id = PhoneService.pendingCamId
        if (id.isEmpty() || PhoneService.privacy) {
            cameraReqBox.visibility = View.GONE
            return
        }
        cameraReqBox.visibility = View.VISIBLE
        val p = PhoneTheme.palette(this)
        val d = resources.displayMetrics.density
        val goal = PhoneService.pendingCamGoal.ifEmpty { "眼前画面" }
        val prompt = PhoneService.pendingCamPrompt
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            background = PhoneTheme.roundBg(p.surface, p.accent, 14f, d)
        }
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(ImageView(this@MainActivity).apply {
                setImageDrawable(UiIcons.drawable(UiIcons.Kind.CAMERA, p.accent, dp(15f), 1.85f, d))
            }, LinearLayout.LayoutParams(dp(15f), dp(15f)).apply { marginEnd = dp(6f) })
            addView(TextView(this@MainActivity).apply {
                text = "桌宠想看一眼：$goal"
                textSize = 13.5f
                setTextColor(p.textPrimary)
            })
        }
        card.addView(titleRow)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8f), 0, 0)
            addView(styledButton("拍一张", p, d) {
                PhoneService.clearPendingCameraRequest()
                startCameraLook(prompt, goal)
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(8f) })
            addView(styledButton("不用", p, d) { PhoneService.clearPendingCameraRequest() }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        }
        card.addView(row)
        cameraReqBox.addView(card)
    }

    private fun refresh() {
        val p = PhoneTheme.palette(this)
        val d = resources.displayMetrics.density

        if (PhoneService.camReqVersion != camReqShown) {
            camReqShown = PhoneService.camReqVersion
            if (PhoneService.pendingCamId.isNotEmpty() && PhoneService.pendingCamAuto && !PhoneService.privacy) {
                val prompt = PhoneService.pendingCamPrompt
                val goal = PhoneService.pendingCamGoal
                PhoneService.clearPendingCameraRequest()
                renderCameraRequestBox()
                startCameraLook(prompt, goal)
            } else {
                renderCameraRequestBox()
            }
        }
        if (PhoneService.asksVersion != asksShown) {
            asksShown = PhoneService.asksVersion
            AsksView.build(this, asksBox, PhoneService.asks) { j ->
                val ok = PhoneService.answer(j)
                if (!ok) toast("没连上电脑，等连上再点")
                ok
            }
        }
        if (todoSyncAwaiting && PhoneService.todosSyncSeq > todoSyncBaseSeq) {
            finishTodoSyncFeedback(timedOut = false)
        }
        if (smartHomeSyncAwaiting && PhoneService.smartHomeSyncSeq > smartHomeSyncBaseSeq) {
            finishSmartHomeSyncFeedback(timedOut = false)
        }
        if (PhoneService.todosVersion != todosShown) {
            if (todoAnimatingCount > 0) {
                todoRenderDeferred = true
            } else {
                todosShown = PhoneService.todosVersion
                renderTodos()
            }
        }
        renderTodayOverview()
        if (PhoneService.smartWatchVersion != smartWatchShown) {
            smartWatchShown = PhoneService.smartWatchVersion
            renderSmartWatches()
        }
        if (PhoneService.dailyReportVersion != dailyReportShown) {
            dailyReportShown = PhoneService.dailyReportVersion
            renderDailyReport()
        }
        if (PhoneService.smartHomeVersion != smartHomeShown) {
            smartHomeShown = PhoneService.smartHomeVersion
            renderSmartHome()
        }

        val paired = Pairing.load(this) != null
        val st = PhoneService.status
        val online = paired && (
            PhoneService.linkOnline ||
                st.contains("已连") ||
                st.contains("连上") ||
                st.contains("直连") ||
                st.contains("中转")
            )
        topStatusDot.background = PhoneTheme.roundBg(if (online) p.ok else if (paired) p.warn else p.err, 0, 5f, d)
        val baseStatus = when {
            !paired -> "未配对"
            PhoneService.privacy -> "隐私中"
            online && st.contains("直连") -> "家里直连"
            online && PhoneService.cloudCore && PhoneService.pcOnline -> "云端 + 电脑"
            online && PhoneService.cloudCore && !PhoneService.pcOnline -> "云端值守"
            online && st.contains("中转") -> "云端中转"
            online -> "已连接"
            else -> "重连中…"
        }
        val weatherSuffix = PhoneService.weatherTempC?.let { tc ->
            val lbl = PhoneService.weatherLabel.ifBlank { "" }
            val deg = "${kotlin.math.round(tc).toInt()}°C"
            if (lbl.isNotEmpty()) " · $lbl $deg" else " · $deg"
        } ?: ""
        topStatusText.text = baseStatus + weatherSuffix
        topStatusText.compoundDrawablePadding = dp(4f)
        topStatusText.setCompoundDrawablesRelativeWithIntrinsicBounds(
            if (paired && PhoneService.privacy) UiIcons.drawable(UiIcons.Kind.LOCK, p.warn, dp(12f), 1.85f, d) else null,
            null, null, null,
        )

        topWalkmanPill.text = if (PhoneService.micOn) "随身听·开" else "随身听"
        topWalkmanPill.setTextColor(if (PhoneService.micOn) p.accent else p.textSecondary)
        topWalkmanPill.setCompoundDrawablesRelativeWithIntrinsicBounds(
            UiIcons.drawable(UiIcons.Kind.HEADPHONES, if (PhoneService.micOn) p.accent else p.textSecondary, dp(14f), 1.75f, d),
            null,
            null,
            null,
        )
        topWalkmanPill.background = PhoneTheme.roundBg(if (PhoneService.micOn) p.accentSoft else p.elevated, if (PhoneService.micOn) p.accent else p.border, 99f, d)

        val badgeCount = PhoneService.todos.size
        if (badgeCount > 0) {
            navTodoBadge.visibility = View.VISIBLE
            navTodoBadge.text = if (badgeCount > 99) "99+" else badgeCount.toString()
        } else {
            navTodoBadge.visibility = View.GONE
        }

        pairButton.text = if (paired) "重新扫码配对" else "扫电脑上的二维码配对"
        usageButton.text = if (UsageReporter.hasUsageAccess(this)) "「在用手机」：已开启" else "开启「在用手机」权限"
        micButton.text = if (PhoneService.micOn) "停止随身听" else "开启随身听"
        micButton.background = PhoneTheme.roundBg(if (PhoneService.micOn) p.accentSoft else p.elevated, if (PhoneService.micOn) p.accent else p.border, 12f, d)
        micButton.setTextColor(if (PhoneService.micOn) p.accent else p.textPrimary)
        micButton.compoundDrawablePadding = dp(5f)
        micButton.setCompoundDrawablesRelativeWithIntrinsicBounds(
            UiIcons.drawable(if (PhoneService.micOn) UiIcons.Kind.STOP else UiIcons.Kind.HEADPHONES, if (PhoneService.micOn) p.accent else p.textSecondary, dp(15f), 1.85f, d),
            null, null, null,
        )
        companionButton.text = if (PhoneService.companionOn) "关闭实时陪伴" else "开启实时陪伴"
        companionButton.background = PhoneTheme.roundBg(if (PhoneService.companionOn) p.accentSoft else p.elevated, if (PhoneService.companionOn) p.accent else p.border, 12f, d)
        companionButton.setTextColor(if (PhoneService.companionOn) p.accent else p.textPrimary)
        companionButton.compoundDrawablePadding = dp(5f)
        companionButton.setCompoundDrawablesRelativeWithIntrinsicBounds(
            UiIcons.drawable(if (PhoneService.companionOn) UiIcons.Kind.STOP else UiIcons.Kind.HEADPHONES, if (PhoneService.companionOn) p.accent else p.textSecondary, dp(15f), 1.85f, d),
            null, null, null,
        )

        if (PhoneService.arAvatarVersion != arAvatarBgShown) {
            arAvatarBgShown = PhoneService.arAvatarVersion
            cachedPetBgBitmap = null
            if (PhoneTheme.bgMode(this) == "avatar") {
                applyChatBackground(p)
            }
        }

        if (PhoneService.companionVersion != companionShown) {
            companionShown = PhoneService.companionVersion
            val banterLine = if (PhoneService.companionBanter.isNotEmpty()) {
                val t = if (PhoneService.companionBanterAt > 0) java.text.SimpleDateFormat("HH:mm").format(java.util.Date(PhoneService.companionBanterAt)) else ""
                val angle = if (PhoneService.companionBanterAngle.isNotEmpty()) "·${PhoneService.companionBanterAngle}" else ""
                "最近吐槽（$t$angle）：${PhoneService.companionBanter}"
            } else ""
            val txt = buildString {
                if (PhoneService.companionNote.isNotEmpty()) appendLine(PhoneService.companionNote)
                if (banterLine.isNotEmpty()) append(banterLine)
            }.trim()
            companionView.text = txt
            companionView.visibility = if (txt.isNotEmpty()) View.VISIBLE else View.GONE
            companionBanner.text = banterLine
            companionBanner.visibility = if (banterLine.isNotEmpty() && PhoneService.companionOn) View.VISIBLE else View.GONE
        }

        talkVoiceBtn.setImageDrawable(
            UiIcons.drawable(
                if (PhoneService.talkOn) UiIcons.Kind.STOP else UiIcons.Kind.MIC,
                if (PhoneService.talkOn) p.accent else p.textPrimary,
                dp(18f),
                1.85f,
                d,
            ),
        )
        talkVoiceBtn.background = PhoneTheme.roundBg(if (PhoneService.talkOn) p.accentSoft else p.elevated, if (PhoneService.talkOn) p.accent else p.border, 99f, d)
        if (PhoneService.talkOn || PhoneService.talkNote.isNotEmpty()) {
            talkStatusPill.visibility = View.VISIBLE
            talkStatusPill.text = PhoneService.talkNote.ifEmpty { "正在听你说话…点击左侧结束" }
        } else {
            talkStatusPill.visibility = View.GONE
        }

        val liveText = when {
            !PhoneService.liveOn -> ""
            PhoneService.liveQ.isNotEmpty() -> "问：${PhoneService.liveQ}\n参考回答：${PhoneService.liveA}"
            else -> listOf(PhoneService.liveNote, PhoneService.liveA).filter { it.isNotEmpty() }.joinToString("\n")
        }
        liveToggleBtn.text = if (PhoneService.liveOn) "关掉" else "开启"
        val history = PhoneService.answerHistory
        val status = if (PhoneService.liveOn) liveText.ifEmpty { "正在听，提问后会在这里显示参考回答。" }
            else PhoneService.liveNote.ifEmpty { "实时答题已关闭。开启后请保持随身听运行。" }
        val panel = listOf(status, history.drop(if (PhoneService.liveOn && PhoneService.liveQ.isNotEmpty()) 1 else 0)
            .joinToString("\n\n")).filter { it.isNotBlank() }.joinToString("\n\n")
        if (liveView.text.toString() != panel) liveView.text = panel

        if (PhoneService.wakeNote.startsWith("请说") || PhoneService.wakeNote.startsWith("好，再说") || PhoneService.wakeNote.startsWith("几遍")) wakeShown = -1
        if (PhoneService.wakeVersion != wakeShown) {
            wakeShown = PhoneService.wakeVersion
            enrollButton.text = if (Wake.ready(this)) "重录名字（念 ${Wake.TAKES} 遍）" else "录名字（念 ${Wake.TAKES} 遍）"
            val spkReady = OfflineSpeakerVerifier.isReady(this)
            offlineSpeakerBtn.isEnabled = !PhoneService.offlineSpeakerSyncing
            offlineSpeakerBtn.text = when {
                PhoneService.offlineSpeakerSyncing -> "同步中…"
                spkReady -> "更新离线声纹"
                else -> "同步离线声纹 (27MB)"
            }
            offlineSpeakerView.text = when {
                PhoneService.offlineSpeakerNote.isNotBlank() -> PhoneService.offlineSpeakerNote
                spkReady -> "离线声纹已就绪（本地验证唤醒词）"
                OfflineSpeakerVerifier.hasModel(this) -> "已下载声纹模型，还需同步本人声纹或重录唤醒词"
                else -> "尚未同步离线声纹（连入同一 Wi-Fi 后点击同步）"
            }
            val wTxt = PhoneService.wakeNote + if (PhoneService.wakeNote.startsWith("请说") || PhoneService.wakeNote.startsWith("好，再说") || PhoneService.wakeNote.startsWith("几遍"))
                "\n音量 ${PhoneService.micLevel}（底噪 ${PhoneService.micFloor}）" else ""
            wakeView.text = wTxt
            wakeView.visibility = if (wTxt.isNotBlank()) View.VISIBLE else View.GONE
            if (wakeSwitch.isChecked != PhoneService.wakeOn) {
                wakeSwitch.setOnCheckedChangeListener(null)
                wakeSwitch.isChecked = PhoneService.wakeOn
                wakeSwitch.setOnCheckedChangeListener { _, on -> setWake(on) }
            }
        }
        if (PhoneService.zoneVersion != zoneShown) {
            zoneShown = PhoneService.zoneVersion
            renderZoneBanner()
        }
        if (PhoneService.talkVersion != talkShown) {
            talkShown = PhoneService.talkVersion
            renderChatMessages()
        }
        if (PhoneService.stickerVersion != stickerShown) {
            stickerShown = PhoneService.stickerVersion
            if (stickerDrawerOpen) renderStickerDrawer()
        }
        detailView.text = when {
            !paired -> "尚未配对电脑"
            PhoneService.privacy -> "隐私模式中（暂停后台同步）"
            PhoneService.cloudCore && !PhoneService.pcOnline -> "云端值守中（电脑离线）"
            else -> topStatusText.text.toString()
        }
    }

    private fun toggleMic() {
        if (PhoneService.micOn) { PhoneService.start(this, PhoneService.ACTION_MIC_OFF); return }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            askMic.launch(Manifest.permission.RECORD_AUDIO); return
        }
        PhoneService.start(this, PhoneService.ACTION_MIC_ON)
    }

    private val askMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) PhoneService.start(this, PhoneService.ACTION_MIC_ON) else toast("没给麦克风权限，随身听开不了")
    }

    private fun toggleCompanion() {
        if (PhoneService.companionOn) { PhoneService.start(this, PhoneService.ACTION_COMPANION_OFF); return }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            askCompanionMic.launch(Manifest.permission.RECORD_AUDIO); return
        }
        PhoneService.start(this, PhoneService.ACTION_COMPANION_ON)
    }

    private val askCompanionMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) PhoneService.start(this, PhoneService.ACTION_COMPANION_ON) else toast("没给麦克风权限，实时陪伴开不了")
    }

    private fun setNotify(on: Boolean) {
        NotifyListener.setEnabled(this, on)
        if (on && !NotifyListener.allowed(this)) {
            toast("在列表里打开「桌宠」的通知使用权")
            try { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) } catch (_: Exception) { toast("无法打开通知权限页，请在系统设置中手动开启") }
        }
    }

    private fun setParcelScreenSync(on: Boolean) {
        ParcelAccessibilityService.setEnabled(this, on)
        if (on && !ParcelAccessibilityService.allowed(this)) {
            toast("在无障碍服务里打开「Partita 快递页同步」")
            try { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) } catch (_: Exception) { toast("无法打开无障碍设置页，请在系统设置中手动开启") }
        }
    }

    private fun setSteps(on: Boolean) {
        StepReporter.setEnabled(this, on)
        if (on && !StepReporter.hasPermission(this)) { askSteps.launch(Manifest.permission.ACTIVITY_RECOGNITION); return }
        PhoneService.start(this, PhoneService.ACTION_KICK)
    }

    private val askSteps = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (!ok) { stepsSwitch.isChecked = false; toast("没给身体活动权限"); return@registerForActivityResult }
        PhoneService.start(this, PhoneService.ACTION_KICK)
    }

    private val editCalendar = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        PhoneService.start(this, PhoneService.ACTION_CALENDAR_REFRESH)
        showCalendarItems(false)
        pendingCalendarEdit = null
    }

    private fun chooseCalendarEvent() = showCalendarItems(true)

    private fun showCalendarItems(edit: Boolean) {
        val snapshot = PhoneCalendar.read(this, "local")
        if (snapshot.optString("status") != "ok") {
            Toast.makeText(this, "请先开启手机日历读取权限", Toast.LENGTH_SHORT).show()
            return
        }
        val items = snapshot.optJSONArray("items") ?: org.json.JSONArray()
        val fmt = java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault())
        val validItems = ArrayList<org.json.JSONObject>()
        val labelList = ArrayList<String>()
        for (i in 0 until items.length()) {
            val e = items.optJSONObject(i) ?: continue
            val start = e.optLong("start", -1L)
            if (start <= 0L) continue
            val date = if (e.optBoolean("allDay")) {
                java.text.SimpleDateFormat("MM-dd", java.util.Locale.getDefault()).apply {
                    timeZone = java.util.TimeZone.getTimeZone("UTC")
                }.format(java.util.Date(start)) + " 全天"
            } else fmt.format(java.util.Date(start))
            validItems.add(e)
            labelList.add("$date  ${e.optString("title")}")
        }
        val labels = labelList.toTypedArray()
        val dialog = android.app.AlertDialog.Builder(this)
            .setTitle(if (edit) "选择需要改期的日程" else "系统日历当前安排")
            .setNegativeButton("关闭", null)
        if (labels.isEmpty()) dialog.setMessage("未来七天没有可显示的日程")
        else if (edit) dialog.setItems(labels) { _, i ->
            val e = validItems.getOrNull(i) ?: return@setItems
            val eventId = e.optString("id").substringBefore(':')
            val eventIdLong = eventId.toLongOrNull() ?: return@setItems
            val start = e.optLong("start")
            val end = e.optLong("end")
            pendingCalendarEdit = Bundle().apply {
                putString("event", eventId)
                putLong("start", start)
                putLong("end", end)
                putBoolean("single", true)
            }
            val event = android.content.ContentUris.withAppendedId(android.provider.CalendarContract.Events.CONTENT_URI, eventIdLong)
            val intent = Intent(Intent.ACTION_EDIT).setData(event)
                .putExtra(android.provider.CalendarContract.EXTRA_EVENT_BEGIN_TIME, start)
                .putExtra(android.provider.CalendarContract.EXTRA_EVENT_END_TIME, end)
            try { editCalendar.launch(intent) } catch (_: Throwable) {
                Toast.makeText(this, "打不开系统日历编辑页", Toast.LENGTH_SHORT).show()
            }
        } else dialog.setItems(labels, null)
        dialog.show()
    }

    private val askCalendar = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (!ok) {
            PhoneCalendar.setEnabled(this, false)
            updateCalendarSwitch?.invoke()
            toast("手机日历权限未开启")
        }
    }

    private val askCalendarWrite = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        val ok = grants[Manifest.permission.READ_CALENDAR] == true && grants[Manifest.permission.WRITE_CALENDAR] == true
        if (!ok) {
            PhoneCalendar.setWriteEnabled(this, false)
            updateCalendarWriteSwitch?.invoke()
            toast("手机日历写入权限未开启")
        }
    }

    private fun setBluetooth(on: Boolean) {
        BluetoothReporter.setEnabled(this, on)
        if (on && Build.VERSION.SDK_INT >= 31 && !BluetoothReporter.hasPermission(this)) {
            askBluetooth.launch(Manifest.permission.BLUETOOTH_CONNECT)
            return
        }
        PhoneService.start(this, PhoneService.ACTION_KICK)
    }

    private val askBluetooth = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (!ok) {
            BluetoothReporter.setEnabled(this, false)
            bluetoothSwitch.isChecked = false
            toast("没给蓝牙设备连接权限")
        } else {
            PhoneService.start(this, PhoneService.ACTION_KICK)
        }
    }

    private fun setHealth(on: Boolean) {
        if (!HealthReporter.supported()) {
            healthSwitch.isChecked = false
            return
        }
        HealthReporter.setEnabled(this, on)
        if (on && !HealthReporter.hasAnyPermission(this)) {
            val perms = if (HealthReporter.requiresBackgroundPermission()) {
                arrayOf(HealthReporter.PERM_READ_SLEEP, HealthReporter.PERM_READ_HR, HealthReporter.PERM_READ_BG)
            } else {
                arrayOf(HealthReporter.PERM_READ_SLEEP, HealthReporter.PERM_READ_HR)
            }
            askHealth.launch(perms)
            return
        }
        if (on && HealthReporter.requiresBackgroundPermission() && !HealthReporter.hasBackgroundPermission(this)) {
            askHealthBg.launch(HealthReporter.PERM_READ_BG)
            return
        }
        PhoneService.start(this, PhoneService.ACTION_KICK)
    }

    private val askHealthBg = registerForActivityResult(ActivityResultContracts.RequestPermission()) { _ ->
        PhoneService.start(this, PhoneService.ACTION_KICK)
    }

    private val askHealth = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { _ ->
        if (HealthReporter.hasAnyPermission(this)) {
            if (HealthReporter.requiresBackgroundPermission() && !HealthReporter.hasBackgroundPermission(this)) {
                askHealthBg.launch(HealthReporter.PERM_READ_BG)
            } else {
                PhoneService.start(this, PhoneService.ACTION_KICK)
            }
        } else {
            try {
                if (Build.VERSION.SDK_INT >= 34) {
                    val i = Intent(android.health.connect.HealthConnectManager.ACTION_MANAGE_HEALTH_PERMISSIONS)
                        .putExtra(Intent.EXTRA_PACKAGE_NAME, packageName)
                    startActivity(i)
                    toast("请在健康连接里勾选「睡眠」与「心率」只读权限")
                    return@registerForActivityResult
                }
            } catch (_: Exception) {}
            HealthReporter.setEnabled(this, false)
            healthSwitch.isChecked = false
            toast("没拿到健康数据只读权限")
        }
    }

    private fun setWhere(on: Boolean) {
        LocationReporter.setEnabled(this, on)
        if (on && !LocationReporter.hasPermission(this)) {
            askWhere.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)); return
        }
        if (on && !LocationReporter.hasBackground(this)) { askBackground(); return }
        PhoneService.start(this, PhoneService.ACTION_KICK)
    }

    private val askWhere = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { _ ->
        if (!LocationReporter.hasPermission(this)) { whereSwitch.isChecked = false; toast("没给定位权限"); return@registerForActivityResult }
        if (!LocationReporter.hasBackground(this)) askBackground() else PhoneService.start(this, PhoneService.ACTION_KICK)
    }

    private fun askBackground() {
        toast("在「位置信息」里选「始终允许」")
        askWhereAlways.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
    }

    private val askWhereAlways = registerForActivityResult(ActivityResultContracts.RequestPermission()) { _ ->
        PhoneService.start(this, PhoneService.ACTION_KICK)
    }

    private fun askUsage() {
        if (UsageReporter.hasUsageAccess(this)) { toast("已经打开了"); return }
        toast("在列表里找到「桌宠」，打开「允许访问使用记录」")
        try { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) } catch (_: Exception) { toast("无法打开使用记录权限页，请在系统设置中手动开启") }
    }

    private var pendingMediaForPhoto = false

    private fun setShots(on: Boolean) {
        ScreenshotWatcher.setEnabled(this, on)
        if (on && !ScreenshotWatcher.hasPermission(this)) {
            pendingMediaForPhoto = false
            askShots.launch(ScreenshotWatcher.permission())
            return
        }
        PhoneService.start(this, PhoneService.ACTION_KICK)
    }

    private fun setPhotos(on: Boolean) {
        ScreenshotWatcher.setPhotoEnabled(this, on)
        if (on && !ScreenshotWatcher.hasPermission(this)) {
            pendingMediaForPhoto = true
            askShots.launch(ScreenshotWatcher.permission())
            return
        }
        PhoneService.start(this, PhoneService.ACTION_KICK)
    }

    private fun refreshCallRecordUi() {
        val dirLabel = CallRecordWatcher.customTreeLabel(this)
        callRecordNoteView.text = if (dirLabel.isNotEmpty()) {
            "监听目录：$dirLabel · 如需接入电话/微信/QQ 语音，请确保已在系统设置中打开「通话录音」和「应用通话录音」（仅回传开启后的新录音）"
        } else {
            "接入手机录音需同步打开系统设置：① 电话 → 通话录音（自动录音） ② 系统设置搜索「应用通话录音」勾选微信、QQ；开启后仅回传新录音，通话中自动暂停随身听"
        }
        callRecordDirBtn.text = if (dirLabel.isNotEmpty()) "目录：$dirLabel" else "指定录音目录"
    }

    private fun showCallRecordSetupGuide() {
        val msg = """
            Android 系统禁止第三方 App 直接录制对方通话声音，需先打开手机自带的通话录音，本 App 再自动接管新录音并离线转写：

            1. 普通电话录音
               打开系统「电话 → 设置 → 通话录音 → 所有通话自动录音」

            2. 微信 / QQ 语音通话录音
               打开「系统设置」搜索「应用通话录音」（或在「应用与权限 → 系统应用设置 → 录音机」里开启），勾选微信、QQ

            3. 若系统隐藏了录音目录
               点本页「指定录音目录」，选中手机里的 Record（或 Recordings）文件夹即可

            说明：仅回传开启开关后的新录音，绝不扫历史旧录音；开启隐私模式时会自动跳过。
        """.trimIndent()
        android.app.AlertDialog.Builder(this)
            .setTitle("如何开启手机通话录音接入")
            .setMessage(msg)
            .setPositiveButton("去打开系统设置") { _, _ ->
                try {
                    startActivity(Intent(Settings.ACTION_SETTINGS))
                } catch (_: Exception) {
                    toast("请手动打开手机「设置」")
                }
            }
            .setNeutralButton("指定录音目录") { _, _ -> chooseCallRecordDir() }
            .setNegativeButton("知道了", null)
            .show()
    }

    private fun maybeShowCallRecordGuideOnce() {
        val prefs = getSharedPreferences("call_rec", MODE_PRIVATE)
        if (prefs.getBoolean("guideShown", false)) return
        prefs.edit().putBoolean("guideShown", true).apply()
        showCallRecordSetupGuide()
    }

    private fun setCallRecords(on: Boolean) {
        CallRecordWatcher.setEnabled(this, on)
        if (on && !CallRecordWatcher.hasAnySourceReady(this)) {
            askCallRecordAudio.launch(CallRecordWatcher.permission())
            return
        }
        refreshCallRecordUi()
        PhoneService.start(this, PhoneService.ACTION_KICK)
        if (on) maybeShowCallRecordGuideOnce()
    }

    private fun chooseCallRecordDir() {
        try {
            pickCallRecordDir.launch(CallRecordWatcher.customTreeUri(this))
        } catch (e: Exception) {
            toast("打不开系统目录选择器：${e.message ?: "未知错误"}")
        }
    }

    private val askCallRecordAudio = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (!ok && CallRecordWatcher.customTreeUri(this) == null) {
            CallRecordWatcher.setEnabled(this, false)
            callRecordSwitch.isChecked = false
            toast("未授予音频读取权限，可授权权限或点「指定录音目录」")
        } else {
            refreshCallRecordUi()
            PhoneService.start(this, PhoneService.ACTION_KICK)
            maybeShowCallRecordGuideOnce()
        }
    }

    private val pickCallRecordDir = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) return@registerForActivityResult
        try {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            CallRecordWatcher.setCustomTreeUri(this, uri)
            CallRecordWatcher.setEnabled(this, true)
            callRecordSwitch.isChecked = true
            refreshCallRecordUi()
            toast("已指定系统录音目录，后续新通话录音将自动回传")
            PhoneService.start(this, PhoneService.ACTION_KICK)
        } catch (e: Exception) {
            toast("授权目录失败：${e.message ?: "未知错误"}")
        }
    }

    private val askShots = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (!ok) {
            if (pendingMediaForPhoto) {
                ScreenshotWatcher.setPhotoEnabled(this, false)
                photoSwitch.isChecked = false
                toast("没给读相册的权限，照片没法自动递")
            } else {
                ScreenshotWatcher.setEnabled(this, false)
                shotSwitch.isChecked = false
                toast("没给读相册的权限，截图没法自动递")
            }
        } else PhoneService.start(this, PhoneService.ACTION_KICK)
    }

    private fun scanPair() {
        scan.launch(
            ScanOptions()
                .setCaptureActivity(PortraitCaptureActivity::class.java)
                .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                .setPrompt("扫电脑控制台「手机」页上的二维码")
                .setBeepEnabled(false)
                .setOrientationLocked(true),
        )
    }

    private fun pasteClip() {
        val clip = getSystemService(ClipboardManager::class.java)?.primaryClip
        val t = if (clip != null && clip.itemCount > 0) clip.getItemAt(0)?.coerceToText(this)?.toString() else null
        if (t.isNullOrBlank()) toast("剪贴板是空的") else usePairing(t)
    }

    private fun usePairing(text: String) {
        if (Pairing.save(this, text) == null) { toast("这不是桌宠的配对码"); return }
        toast("配好了")
        restartLink()
    }

    private fun restartLink() {
        ui.removeCallbacks(restartLinkRunnable)
        PhoneService.stop(this)
        ui.postDelayed(restartLinkRunnable, 300)
    }

    private fun unpair() {
        PhoneService.stop(this)
        Pairing.clear(this)
        toast("已取消配对")
    }

    private fun askBattery() {
        val pm = getSystemService(PowerManager::class.java)
        try {
            if (!pm.isIgnoringBatteryOptimizations(packageName)) {
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
            } else {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                toast("在「耗电」里选「允许后台高耗电」")
            }
        } catch (_: Exception) {
            toast("无法打开电池设置页，请手动在系统设置中关闭耗电限制")
        }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}
