package com.partita.watch

import android.Manifest
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.InputDevice
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import com.partita.phone.DebugLog
import com.partita.phone.Pairing
import com.partita.phone.UiIcons
import java.util.Calendar
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class WatchMainActivity : ComponentActivity() {
    companion object {
        private const val COL_BLACK = 0xFF000000.toInt()
        private const val COL_CARD = 0xFF14161D.toInt()
        private const val COL_CARD_ACTIVE = 0xFF282218.toInt()
        private const val COL_BORDER = 0xFF272C38.toInt()
        private const val COL_BRASS = 0xFFD9A86C.toInt()
        private const val COL_IVORY = 0xFFF5F2EB.toInt()
        private const val COL_SUB = 0xFF9C9890.toInt()
        private const val COL_MUTED = 0xFF5D606A.toInt()
        private const val COL_OK = 0xFF5BC493.toInt()
        private const val COL_WARN = 0xFFE0A958.toInt()
        private const val COL_ERR = 0xFFE06C75.toInt()
        private const val PAGE_COUNT = 5
        private val WEEKDAYS_ZH = arrayOf("", "周日", "周一", "周二", "周三", "周四", "周五", "周六")
    }

    private lateinit var pager: WatchHorizontalPager
    private lateinit var pageScrolls: List<ScrollView>
    private lateinit var pageDots: List<View>
    private var currentPage = 0

    private lateinit var dialBackdrop: WatchFaceDialView
    private lateinit var faceBatIcon: ImageView
    private lateinit var faceBatText: TextView
    private lateinit var faceConnDot: View
    private lateinit var faceDateText: TextView
    private lateinit var faceTimeText: TextView
    private lateinit var faceWeatherIcon: ImageView
    private lateinit var faceWeatherTemp: TextView
    private lateinit var faceWeatherCond: TextView
    private lateinit var faceWeatherRange: TextView
    private lateinit var faceComplicationPill: LinearLayout
    private lateinit var faceComplicationText: TextView

    private lateinit var connText: TextView
    private lateinit var sensorSubText: TextView
    private lateinit var askBox: LinearLayout
    private lateinit var askText: TextView
    private lateinit var askYesPill: LinearLayout
    private lateinit var askNoPill: LinearLayout
    private lateinit var talkTile: LinearLayout
    private lateinit var talkTileIcon: ImageView
    private lateinit var talkTileLabel: TextView
    private lateinit var talkTileSub: TextView
    private lateinit var micTile: LinearLayout
    private lateinit var micTileIcon: ImageView
    private lateinit var micTileLabel: TextView
    private lateinit var micTileSub: TextView
    private lateinit var meetingTile: LinearLayout
    private lateinit var meetingTileIcon: ImageView
    private lateinit var meetingTileLabel: TextView
    private lateinit var meetingTileSub: TextView
    private lateinit var liveTile: LinearLayout
    private lateinit var liveTileIcon: ImageView
    private lateinit var liveTileLabel: TextView
    private lateinit var liveTileSub: TextView
    private lateinit var footerPill: LinearLayout
    private lateinit var footerTag: TextView
    private lateinit var footerBody: TextView

    private lateinit var todoHeaderCount: TextView
    private lateinit var todoListBox: LinearLayout
    private lateinit var todoEmptyText: TextView
    private lateinit var watchSmartBox: LinearLayout
    private lateinit var watchReportBox: LinearLayout
    private var watchSmartShownVer = -1
    private var watchReportShownVer = -1
    private var todoRefreshIcon: ImageView? = null
    private var todoRefreshSpin: ObjectAnimator? = null
    private var todosShownVer = -1
    private var todoAnimatingCount = 0
    private var todoSyncAwaiting = false
    private var todoSyncBaseSeq = -1
    private val todoSyncTimeout = Runnable { finishWatchTodoSync(timedOut = true) }

    private lateinit var wearValText: TextView
    private lateinit var hrValText: TextView
    private lateinit var tempValText: TextView
    private lateinit var actValText: TextView
    private lateinit var sensorExtraText: TextView
    private lateinit var measureBtnIcon: ImageView
    private lateinit var measureBtnText: TextView

    private lateinit var muteBtnIcon: ImageView
    private lateinit var muteBtnText: TextView
    private lateinit var permBtnText: TextView
    private lateinit var connDetailText: TextView

    private var shownVer = -1
    private var lastClockKey = ""
    private var lastBatKey = ""
    private val ui = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            updateWatchFaceClockAndBattery()
            if (WatchService.uiVersion != shownVer) {
                shownVer = WatchService.uiVersion
                refresh()
            }
            val activeWork = WatchService.micRecording || WatchService.talkOn || WatchService.liveOn || currentPage != 0
            ui.postDelayed(this, if (activeWork) 1200L else 3000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DebugLog.init(this)
        buildPagedUi()
        val reloaded = handlePairIntent(intent)
        if (!reloaded) WatchService.start(this)
        refresh()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handlePairIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        shownVer = -1
        todosShownVer = -1
        todoAnimatingCount = 0
        lastClockKey = ""
        lastBatKey = ""
        WatchService.onUiDirty = {
            if (!isFinishing && !isDestroyed) {
                shownVer = WatchService.uiVersion
                refresh()
            }
        }
        WatchService.start(this, WatchService.ACTION_KICK)
        try {
            val sticky = registerReceiver(batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            if (sticky != null) batteryReceiver.onReceive(this, sticky)
        } catch (_: Throwable) { }
        ui.post(tick)
    }

    override fun onPause() {
        super.onPause()
        try { unregisterReceiver(batteryReceiver) } catch (_: Throwable) { }
        WatchService.onUiDirty = null
        todoAnimatingCount = 0
        ui.removeCallbacks(tick)
        ui.removeCallbacks(todoSyncTimeout)
        todoRefreshSpin?.cancel()
    }

    private fun handlePairIntent(i: Intent?): Boolean {
        if (i == null) return false
        if ((i.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) return false
        val isDebuggable = (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (isDebuggable) {
            if (i.getBooleanExtra("measure", false)) {
                i.removeExtra("measure")
                ui.postDelayed({ WatchService.start(this, WatchService.ACTION_MEASURE_NOW) }, 400L)
            }
            if (i.getBooleanExtra("probe", false)) {
                i.removeExtra("probe")
                ui.postDelayed({ WatchService.start(this, WatchService.ACTION_PROBE_SENSORS) }, 400L)
            }
            if (i.hasExtra("mic")) {
                val on = i.getBooleanExtra("mic", false)
                i.removeExtra("mic")
                ui.postDelayed({ WatchService.start(this, if (on) WatchService.ACTION_MIC_ON else WatchService.ACTION_MIC_OFF) }, 300L)
            }
        } else {
            i.removeExtra("measure")
            i.removeExtra("probe")
            i.removeExtra("mic")
        }
        val rawB64 = i.getStringExtra("pair_b64")
        val raw = i.getStringExtra("pair") ?: rawB64?.let { encoded ->
            try {
                String(android.util.Base64.decode(encoded.trim(), android.util.Base64.DEFAULT), Charsets.UTF_8)
            } catch (_: Throwable) {
                try {
                    String(android.util.Base64.decode(encoded.trim(), android.util.Base64.URL_SAFE), Charsets.UTF_8)
                } catch (_: Throwable) {
                    null
                }
            }
        } ?: return false
        i.removeExtra("pair")
        i.removeExtra("pair_b64")
        val existing = Pairing.load(this)
        if (!isDebuggable) {
            val title = if (existing != null) "确认更换配对" else "确认配对电脑"
            val msg = if (existing != null) "当前手表已配对电脑，确认覆盖为新的配对目标吗？" else "收到外部配对请求，确认配对此电脑吗？"
            android.app.AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(msg)
                .setPositiveButton("确认配对") { _, _ ->
                    if (Pairing.save(this, raw) != null) {
                        Toast.makeText(this, "手表配对已保存", Toast.LENGTH_SHORT).show()
                        WatchService.start(this, WatchService.ACTION_RELOAD_PAIR)
                    } else {
                        Toast.makeText(this, "配对码格式不对", Toast.LENGTH_SHORT).show()
                    }
                }
                .setNegativeButton("取消", null)
                .show()
            return false
        }
        return if (Pairing.save(this, raw) != null) {
            Toast.makeText(this, "手表配对已保存", Toast.LENGTH_SHORT).show()
            WatchService.start(this, WatchService.ACTION_RELOAD_PAIR)
            true
        } else {
            Toast.makeText(this, "配对码格式不对", Toast.LENGTH_SHORT).show()
            false
        }
    }

    private fun dp(v: Float): Int = (v * resources.displayMetrics.density).toInt()

    private fun buildPagedUi() {
        val d = resources.displayMetrics.density
        val pageW = resources.displayMetrics.widthPixels

        val root = FrameLayout(this).apply {
            setBackgroundColor(COL_BLACK)
        }

        val pageRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(COL_BLACK)
        }

        val p0 = wrapVerticalPage(buildWatchFacePage(d, pageW), d)
        val p1 = wrapVerticalPage(buildHomePage(d), d)
        val p2 = wrapVerticalPage(buildTodoPage(d), d)
        val p3 = wrapVerticalPage(buildHealthPage(d), d)
        val p4 = wrapVerticalPage(buildSettingsPage(d), d)
        pageScrolls = listOf(p0, p1, p2, p3, p4)
        for (sv in pageScrolls) {
            pageRow.addView(sv, LinearLayout.LayoutParams(pageW, MATCH_PARENT))
        }

        pager = WatchHorizontalPager(this, pageW, PAGE_COUNT) { idx ->
            currentPage = idx
            updatePageDots()
            if (idx == 0 || idx == 2) WatchService.requestDashboardSync()
        }.apply {
            addView(pageRow, FrameLayout.LayoutParams(WRAP_CONTENT, MATCH_PARENT))
        }
        root.addView(pager, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        val dotBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(8f), dp(4f), dp(8f), dp(4f))
            background = cardBg(0xCC0D0E12.toInt(), 0, 99f * d)
        }
        val builtDots = ArrayList<View>()
        for (i in 0 until PAGE_COUNT) {
            val dot = View(this).apply {
                setOnClickListener { pager.snapToPage(i) }
            }
            builtDots.add(dot)
            dotBar.addView(dot, LinearLayout.LayoutParams(dp(6f), dp(6f)).apply {
                if (i < PAGE_COUNT - 1) marginEnd = dp(6f)
            })
        }
        pageDots = builtDots
        root.addView(dotBar, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = dp(8f)
        })

        root.isFocusable = true
        root.isFocusableInTouchMode = true
        root.setOnGenericMotionListener { _, ev ->
            if (ev.action == MotionEvent.ACTION_SCROLL && ev.isFromSource(InputDevice.SOURCE_ROTARY_ENCODER)) {
                val delta = -ev.getAxisValue(MotionEvent.AXIS_SCROLL) * 72f * d
                pageScrolls.getOrNull(currentPage)?.scrollBy(0, delta.toInt())
                true
            } else false
        }

        setContentView(root)
        updatePageDots()
        root.requestFocus()
    }

    private fun wrapVerticalPage(content: View, d: Float): ScrollView {
        return ScrollView(this).apply {
            setBackgroundColor(COL_BLACK)
            isVerticalScrollBarEnabled = false
            addView(content, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
    }

    private fun updatePageDots() {
        val d = resources.displayMetrics.density
        for (i in pageDots.indices) {
            val active = i == currentPage
            val lp = pageDots[i].layoutParams as LinearLayout.LayoutParams
            lp.width = if (active) dp(14f) else dp(6f)
            lp.height = dp(6f)
            pageDots[i].layoutParams = lp
            pageDots[i].background = cardBg(if (active) COL_BRASS else COL_MUTED, 0, 99f * d)
        }
    }

    private fun buildWatchFacePage(d: Float, pageW: Int): FrameLayout {
        val pageH = resources.displayMetrics.heightPixels.coerceAtLeast(pageW)
        val frame = FrameLayout(this).apply {
            setBackgroundColor(COL_BLACK)
            minimumHeight = pageH
        }

        dialBackdrop = WatchFaceDialView(this)
        frame.addView(dialBackdrop, FrameLayout.LayoutParams(MATCH_PARENT, pageH))

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(20f), dp(34f), dp(20f), dp(24f))
        }

        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        faceBatIcon = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
        }
        faceBatText = TextView(this).apply {
            textSize = 10.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(COL_IVORY)
            fontFeatureSettings = "tnum"
            setPadding(dp(3f), 0, dp(6f), 0)
        }
        val sep = TextView(this).apply {
            text = "·"
            textSize = 10.5f
            setTextColor(COL_MUTED)
        }
        faceDateText = TextView(this).apply {
            textSize = 10.5f
            letterSpacing = 0.03f
            setTextColor(COL_SUB)
            setPadding(dp(6f), 0, dp(6f), 0)
        }
        faceConnDot = View(this).apply {
            background = cardBg(COL_OK, 0, 99f * d)
        }
        topRow.addView(faceBatIcon, LinearLayout.LayoutParams(dp(12f), dp(12f)))
        topRow.addView(faceBatText)
        topRow.addView(sep)
        topRow.addView(faceDateText)
        topRow.addView(faceConnDot, LinearLayout.LayoutParams(dp(5f), dp(5f)))
        col.addView(topRow, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))

        col.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))

        faceTimeText = TextView(this).apply {
            textSize = 66f
            setTypeface(Typeface.create("sans-serif-light", Typeface.BOLD))
            setTextColor(COL_IVORY)
            letterSpacing = -0.04f
            includeFontPadding = false
            fontFeatureSettings = "tnum"
            gravity = Gravity.CENTER
        }
        col.addView(faceTimeText, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))

        val weatherRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(10f), dp(4f), dp(10f), dp(4f))
            setOnClickListener {
                if (WatchService.requestDashboardSync(force = true)) {
                    Toast.makeText(this@WatchMainActivity, "正在刷新天气与日程", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this@WatchMainActivity, "未连上电脑，显示缓存天气", Toast.LENGTH_SHORT).show()
                }
            }
        }
        faceWeatherIcon = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
        }
        faceWeatherTemp = TextView(this).apply {
            textSize = 15.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(COL_IVORY)
            fontFeatureSettings = "tnum"
            setPadding(dp(5f), 0, dp(5f), 0)
        }
        faceWeatherCond = TextView(this).apply {
            textSize = 12f
            setTextColor(COL_BRASS)
            setPadding(0, 0, dp(6f), 0)
        }
        faceWeatherRange = TextView(this).apply {
            textSize = 11f
            setTextColor(COL_SUB)
            fontFeatureSettings = "tnum"
        }
        weatherRow.addView(faceWeatherIcon, LinearLayout.LayoutParams(dp(16f), dp(16f)))
        weatherRow.addView(faceWeatherTemp)
        weatherRow.addView(faceWeatherCond)
        weatherRow.addView(faceWeatherRange)
        col.addView(weatherRow, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
            topMargin = dp(2f)
        })

        col.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))

        faceComplicationPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(12f), dp(4f), dp(12f), dp(4f))
            setOnClickListener {
                if (WatchService.pendingAskKind.isNotEmpty()) pager.snapToPage(1)
                else if (WatchService.nextTodoTitle.isNotBlank()) pager.snapToPage(2)
                else pager.snapToPage(1)
            }
        }
        faceComplicationText = TextView(this).apply {
            textSize = 10.5f
            setTextColor(COL_SUB)
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        faceComplicationPill.addView(faceComplicationText, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        col.addView(faceComplicationPill, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            leftMargin = dp(18f)
            rightMargin = dp(18f)
            bottomMargin = dp(4f)
        })

        frame.addView(col, FrameLayout.LayoutParams(MATCH_PARENT, pageH))
        return frame
    }

    private fun buildHomePage(d: Float): LinearLayout {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22f), dp(24f), dp(22f), dp(34f))
            setBackgroundColor(COL_BLACK)
        }

        connText = TextView(this).apply {
            textSize = 11f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(COL_OK)
        }
        sensorSubText = TextView(this).apply {
            textSize = 9.5f
            gravity = Gravity.CENTER
            setTextColor(COL_SUB)
            maxLines = 1
            setPadding(0, dp(2f), 0, dp(8f))
        }
        col.addView(connText)
        col.addView(sensorSubText)

        askBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
            background = cardBg(COL_CARD_ACTIVE, COL_BRASS, 14f * d)
        }
        askText = TextView(this).apply {
            textSize = 11f
            setTextColor(COL_IVORY)
            maxLines = 2
        }
        val askRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(6f), 0, 0)
            askYesPill = iconPill(UiIcons.Kind.CHECK, "好", 0xFF234D38.toInt(), COL_OK, COL_OK, d) { WatchService.replyPendingAsk(true) }
            askNoPill = iconPill(UiIcons.Kind.CLOSE, "不用", 0xFF332024.toInt(), COL_ERR, COL_ERR, d) { WatchService.replyPendingAsk(false) }
            addView(askYesPill, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(View(this@WatchMainActivity), LinearLayout.LayoutParams(dp(6f), 1))
            addView(askNoPill, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }
        askBox.addView(askText)
        askBox.addView(askRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        col.addView(askBox, lpMargin(dp(7f)))

        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val t = gridTile(UiIcons.Kind.MIC, "说话", "轻点对话", d) { toggleTalk() }
        talkTile = t.tile; talkTileIcon = t.icon; talkTileLabel = t.label; talkTileSub = t.sub
        val m = gridTile(UiIcons.Kind.HEADPHONES, "随身听", "未开", d) { toggleMic() }
        micTile = m.tile; micTileIcon = m.icon; micTileLabel = m.label; micTileSub = m.sub
        row1.addView(talkTile, LinearLayout.LayoutParams(0, dp(66f), 1f))
        row1.addView(View(this), LinearLayout.LayoutParams(dp(7f), 1))
        row1.addView(micTile, LinearLayout.LayoutParams(0, dp(66f), 1f))
        col.addView(row1, lpMargin(dp(7f)))

        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val mt = gridTile(UiIcons.Kind.PIN, "开会", "纪要待办", d) { toggleMeeting() }
        meetingTile = mt.tile; meetingTileIcon = mt.icon; meetingTileLabel = mt.label; meetingTileSub = mt.sub
        val lv = gridTile(UiIcons.Kind.ZAP, "答题", "课堂速答", d) { toggleLive() }
        liveTile = lv.tile; liveTileIcon = lv.icon; liveTileLabel = lv.label; liveTileSub = lv.sub
        row2.addView(meetingTile, LinearLayout.LayoutParams(0, dp(66f), 1f))
        row2.addView(View(this), LinearLayout.LayoutParams(dp(7f), 1))
        row2.addView(liveTile, LinearLayout.LayoutParams(0, dp(66f), 1f))
        col.addView(row2, lpMargin(dp(8f)))

        footerPill = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10f), dp(7f), dp(10f), dp(7f))
            background = cardBg(COL_CARD, COL_BORDER, 13f * d)
            setOnClickListener { pager.snapToPage(2) }
        }
        footerTag = TextView(this).apply {
            textSize = 9.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(COL_BRASS)
            maxLines = 1
        }
        footerBody = TextView(this).apply {
            textSize = 11f
            setTextColor(COL_IVORY)
            maxLines = 2
            setPadding(0, dp(1.5f), 0, 0)
        }
        footerPill.addView(footerTag)
        footerPill.addView(footerBody)
        col.addView(footerPill)

        return col
    }

    private fun buildTodoPage(d: Float): LinearLayout {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22f), dp(26f), dp(22f), dp(36f))
            setBackgroundColor(COL_BLACK)
        }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4f), 0, dp(4f), dp(10f))
        }
        head.addView(ImageView(this).apply {
            setImageDrawable(UiIcons.drawable(UiIcons.Kind.CHECK_CIRCLE, COL_BRASS, dp(16f), 1.85f, d))
        }, LinearLayout.LayoutParams(dp(16f), dp(16f)).apply { marginEnd = dp(6f) })
        todoHeaderCount = TextView(this).apply {
            text = "待办"
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(COL_IVORY)
        }
        head.addView(todoHeaderCount, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        val refreshIcon = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setImageDrawable(UiIcons.drawable(UiIcons.Kind.REFRESH, COL_BRASS, dp(16f), 2.0f, d))
        }
        todoRefreshIcon = refreshIcon
        val refreshBtn = FrameLayout(this).apply {
            isClickable = true
            isFocusable = true
            background = rippleCardBg(COL_CARD, 0x44D9A86C, COL_BORDER, 99f * d)
            addView(refreshIcon, FrameLayout.LayoutParams(dp(18f), dp(18f), Gravity.CENTER))
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                triggerWatchTodoSync()
            }
        }
        head.addView(refreshBtn, LinearLayout.LayoutParams(dp(38f), dp(38f)))
        col.addView(head)

        todoEmptyText = TextView(this).apply {
            text = "暂无挂着的待办\n点右上角刷新同步电脑"
            textSize = 11.5f
            gravity = Gravity.CENTER
            setTextColor(COL_SUB)
            setPadding(dp(10f), dp(26f), dp(10f), dp(16f))
        }
        col.addView(todoEmptyText)

        todoListBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(todoListBox)

        watchSmartBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8f), 0, 0)
        }
        col.addView(watchSmartBox)

        watchReportBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8f), 0, 0)
        }
        col.addView(watchReportBox)
        return col
    }

    private fun buildHealthPage(d: Float): LinearLayout {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22f), dp(26f), dp(22f), dp(36f))
            setBackgroundColor(COL_BLACK)
        }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(10f))
            addView(ImageView(this@WatchMainActivity).apply {
                setImageDrawable(UiIcons.drawable(UiIcons.Kind.HEART, COL_BRASS, dp(15f), 1.85f, d))
            }, LinearLayout.LayoutParams(dp(15f), dp(15f)).apply { marginEnd = dp(6f) })
            addView(TextView(this@WatchMainActivity).apply {
                text = "身体与佩戴"
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
                setTextColor(COL_IVORY)
            })
        }
        col.addView(head)

        val mRow1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val (wBox, wVal) = metricCard("佩戴状态", "--", d)
        val (hBox, hVal) = metricCard("心率", "--", d)
        wearValText = wVal; hrValText = hVal
        mRow1.addView(wBox, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        mRow1.addView(View(this), LinearLayout.LayoutParams(dp(7f), 1))
        mRow1.addView(hBox, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        col.addView(mRow1, lpMargin(dp(7f)))

        val mRow2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val (tBox, tVal) = metricCard("腕温", "--", d)
        val (aBox, aVal) = metricCard("状态", "--", d)
        tempValText = tVal; actValText = aVal
        mRow2.addView(tBox, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        mRow2.addView(View(this), LinearLayout.LayoutParams(dp(7f), 1))
        mRow2.addView(aBox, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        col.addView(mRow2, lpMargin(dp(8f)))

        sensorExtraText = TextView(this).apply {
            textSize = 10f
            gravity = Gravity.CENTER
            setTextColor(COL_SUB)
            setPadding(0, 0, 0, dp(8f))
        }
        col.addView(sensorExtraText)

        val (mBtn, mIc, mTxt) = iconActionRow(UiIcons.Kind.HEART, "测心率 / 压力 / 腕温", COL_CARD_ACTIVE, COL_BRASS, COL_BRASS, d) {
            if (!hasAllPermissions()) requestNeededPermissions()
            WatchService.start(this, WatchService.ACTION_MEASURE_NOW)
            Toast.makeText(this, "开始测量，请保持手腕静止约 35 秒", Toast.LENGTH_SHORT).show()
        }
        measureBtnIcon = mIc; measureBtnText = mTxt
        col.addView(mBtn)
        return col
    }

    private fun buildSettingsPage(d: Float): LinearLayout {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22f), dp(26f), dp(22f), dp(36f))
            setBackgroundColor(COL_BLACK)
        }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(10f))
            addView(ImageView(this@WatchMainActivity).apply {
                setImageDrawable(UiIcons.drawable(UiIcons.Kind.SETTINGS, COL_BRASS, dp(15f), 1.85f, d))
            }, LinearLayout.LayoutParams(dp(15f), dp(15f)).apply { marginEnd = dp(6f) })
            addView(TextView(this@WatchMainActivity).apply {
                text = "工具与设置"
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
                setTextColor(COL_IVORY)
            })
        }
        col.addView(head)

        val (muteRow, muteIc, muteTxt) = iconActionRow(UiIcons.Kind.VOLUME_OFF, "回复仅出字（不外放）", COL_CARD, COL_BORDER, COL_IVORY, d) {
            WatchService.updateMuteSpeaker(!WatchService.muteSpeaker)
            refresh()
        }
        muteBtnIcon = muteIc; muteBtnText = muteTxt
        col.addView(muteRow, lpMargin(dp(7f)))

        val (camRow, _, _) = iconActionRow(UiIcons.Kind.CAMERA, "遥控手机看一眼", COL_CARD, COL_BORDER, COL_IVORY, d) {
            WatchService.triggerRemoteSnap("auto")
            pager.snapToPage(0)
        }
        col.addView(camRow, lpMargin(dp(7f)))

        val (permRow, _, permTxt) = iconActionRow(UiIcons.Kind.SHIELD, "权限授权", COL_CARD, COL_BORDER, COL_IVORY, d) {
            requestNeededPermissions()
        }
        permBtnText = permTxt
        col.addView(permRow, lpMargin(dp(7f)))

        val (reconnRow, _, _) = iconActionRow(UiIcons.Kind.REFRESH, "重新连接电脑", COL_CARD, COL_BORDER, COL_IVORY, d) {
            WatchService.start(this, WatchService.ACTION_RELOAD_PAIR)
            Toast.makeText(this, "正在重连…", Toast.LENGTH_SHORT).show()
        }
        col.addView(reconnRow, lpMargin(dp(8f)))

        connDetailText = TextView(this).apply {
            textSize = 10f
            gravity = Gravity.CENTER
            setTextColor(COL_SUB)
        }
        col.addView(connDetailText)
        return col
    }

    private data class TileHolder(
        val tile: LinearLayout,
        val icon: ImageView,
        val label: TextView,
        val sub: TextView,
    )

    private fun gridTile(icon: UiIcons.Kind, label: String, subText: String, d: Float, onClick: () -> Unit): TileHolder {
        val ic = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setImageDrawable(UiIcons.drawable(icon, COL_IVORY, dp(18f), 1.85f, d))
        }
        val lbl = TextView(this).apply {
            text = label
            textSize = 11.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(COL_IVORY)
            gravity = Gravity.CENTER
            maxLines = 1
            setPadding(0, dp(3f), 0, 0)
        }
        val sub = TextView(this).apply {
            text = subText
            textSize = 9f
            setTextColor(COL_SUB)
            gravity = Gravity.CENTER
            maxLines = 1
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(5f), dp(6f), dp(5f), dp(6f))
            background = cardBg(COL_CARD, COL_BORDER, 15f * d)
            addView(ic, LinearLayout.LayoutParams(dp(18f), dp(18f)))
            addView(lbl)
            addView(sub)
            setOnClickListener { onClick() }
        }
        return TileHolder(box, ic, lbl, sub)
    }

    private fun metricCard(label: String, value: String, d: Float): Pair<LinearLayout, TextView> {
        val vTxt = TextView(this).apply {
            text = value
            textSize = 13.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(COL_IVORY)
            gravity = Gravity.CENTER
            maxLines = 1
            setPadding(0, dp(3f), 0, 0)
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(8f), dp(9f), dp(8f), dp(9f))
            background = cardBg(COL_CARD, COL_BORDER, 13f * d)
            addView(TextView(this@WatchMainActivity).apply {
                text = label
                textSize = 9.5f
                setTextColor(COL_SUB)
                gravity = Gravity.CENTER
            })
            addView(vTxt)
        }
        return box to vTxt
    }

    private fun iconPill(
        icon: UiIcons.Kind,
        label: String,
        bgColor: Int,
        strokeColor: Int,
        tintColor: Int,
        d: Float,
        onClick: () -> Unit,
    ): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(8f), dp(7f), dp(8f), dp(7f))
            background = cardBg(bgColor, strokeColor, 99f * d)
            setOnClickListener { onClick() }
            addView(ImageView(this@WatchMainActivity).apply {
                setImageDrawable(UiIcons.drawable(icon, tintColor, dp(13f), 2.0f, d))
            }, LinearLayout.LayoutParams(dp(13f), dp(13f)).apply { marginEnd = dp(4f) })
            addView(TextView(this@WatchMainActivity).apply {
                text = label
                textSize = 11f
                setTypeface(null, Typeface.BOLD)
                setTextColor(tintColor)
            })
        }
    }

    private fun iconActionRow(
        icon: UiIcons.Kind,
        label: String,
        bgColor: Int,
        strokeColor: Int,
        tintColor: Int,
        d: Float,
        onClick: () -> Unit,
    ): Triple<LinearLayout, ImageView, TextView> {
        val ic = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setImageDrawable(UiIcons.drawable(icon, tintColor, dp(15f), 1.85f, d))
        }
        val txt = TextView(this).apply {
            text = label
            textSize = 11.5f
            setTextColor(COL_IVORY)
            maxLines = 1
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(11f), dp(10f), dp(11f), dp(10f))
            background = cardBg(bgColor, strokeColor, 99f * d)
            addView(ic, LinearLayout.LayoutParams(dp(15f), dp(15f)).apply { marginEnd = dp(7f) })
            addView(txt)
            setOnClickListener { onClick() }
        }
        return Triple(row, ic, txt)
    }

    private fun cardBg(fill: Int, stroke: Int, radiusPx: Float) = GradientDrawable().apply {
        setColor(fill)
        if (stroke != 0) setStroke(2, stroke)
        cornerRadius = radiusPx
    }

    private fun lpMargin(bottomPx: Int) = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
        bottomMargin = bottomPx
    }

    private fun neededPermissionList(): List<String> = buildList {
        add(Manifest.permission.RECORD_AUDIO)
        add(Manifest.permission.BODY_SENSORS)
        add(Manifest.permission.ACTIVITY_RECOGNITION)
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun hasAllPermissions(): Boolean =
        neededPermissionList().all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    private fun requestNeededPermissions() {
        val missing = neededPermissionList().filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) {
            Toast.makeText(this, "麦克风与身体传感器权限已全部开启", Toast.LENGTH_SHORT).show()
            return
        }
        requestPermissions(missing.toTypedArray(), 101)
    }

    @Deprecated("Deprecated in ComponentActivity")
    @Suppress("DEPRECATION")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 101) WatchService.start(this, WatchService.ACTION_KICK)
    }

    private fun toggleTalk() {
        if (WatchService.talkOn) { WatchService.start(this, WatchService.ACTION_TALK_OFF); return }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { requestNeededPermissions(); return }
        WatchService.start(this, WatchService.ACTION_TALK_ON)
    }

    private fun toggleMeeting() {
        if (WatchService.meetingOn) { WatchService.start(this, WatchService.ACTION_MEETING_OFF); return }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { requestNeededPermissions(); return }
        WatchService.start(this, WatchService.ACTION_MEETING_ON)
    }

    private fun toggleMic() {
        if (WatchService.micOn) { WatchService.start(this, WatchService.ACTION_MIC_OFF); return }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { requestNeededPermissions(); return }
        WatchService.start(this, WatchService.ACTION_MIC_ON)
    }

    private fun toggleLive() {
        if (!WatchService.liveOn && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { requestNeededPermissions(); return }
        WatchService.start(this, if (WatchService.liveOn) WatchService.ACTION_LIVE_OFF else WatchService.ACTION_LIVE_ON)
    }

    private fun styleTile(
        tile: LinearLayout,
        ic: ImageView,
        kind: UiIcons.Kind,
        label: TextView,
        sub: TextView,
        titleText: String,
        subText: String,
        active: Boolean,
        standby: Boolean = false,
    ) {
        val d = resources.displayMetrics.density
        val accentColor = if (standby) COL_WARN else COL_BRASS
        tile.background = cardBg(
            if (active) COL_CARD_ACTIVE else COL_CARD,
            if (active) accentColor else COL_BORDER,
            15f * d,
        )
        ic.setImageDrawable(UiIcons.drawable(kind, if (active) accentColor else COL_IVORY, dp(18f), 1.85f, d))
        label.text = titleText
        label.setTextColor(if (active) accentColor else COL_IVORY)
        sub.text = subText
        sub.setTextColor(if (active) accentColor else COL_SUB)
    }

    private var cachedBatteryPct = -1
    private var cachedCharging = false
    private val batteryReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent == null) return
            val lv = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val sc = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            if (lv >= 0 && sc > 0) cachedBatteryPct = (lv * 100) / sc
            val st = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            cachedCharging = st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL
        }
    }

    private fun readCachedBatterySnapshot(): Pair<Int, Boolean> {
        val pct = if (cachedBatteryPct in 0..100) cachedBatteryPct else WatchService.batteryPct
        val chg = if (cachedBatteryPct in 0..100) cachedCharging else WatchService.charging
        return Pair(pct, chg)
    }

    private fun weatherIconFor(code: String): UiIcons.Kind = when (code) {
        "clear" -> UiIcons.Kind.SUN
        "rain" -> UiIcons.Kind.CLOUD_RAIN
        "snow" -> UiIcons.Kind.CLOUD_SNOW
        "storm" -> UiIcons.Kind.CLOUD_LIGHTNING
        else -> UiIcons.Kind.CLOUD
    }

    private fun updateWatchFaceClockAndBattery() {
        val d = resources.displayMetrics.density
        val cal = Calendar.getInstance()
        val hh = cal.get(Calendar.HOUR_OF_DAY)
        val mm = cal.get(Calendar.MINUTE)
        val ss = cal.get(Calendar.SECOND)
        val mon = cal.get(Calendar.MONTH) + 1
        val day = cal.get(Calendar.DAY_OF_MONTH)
        val wk = WEEKDAYS_ZH.getOrElse(cal.get(Calendar.DAY_OF_WEEK)) { "" }

        val timeStr = String.format(Locale.US, "%02d:%02d", hh, mm)
        val clockKey = "$mon-$day-$hh-$mm"
        if (clockKey != lastClockKey) {
            lastClockKey = clockKey
            val sp = SpannableString(timeStr)
            sp.setSpan(
                ForegroundColorSpan(COL_BRASS),
                2,
                3,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
            faceTimeText.text = sp
            faceDateText.text = "${mon}月${day}日 $wk"
        }

        val (pct, chg) = readCachedBatterySnapshot()
        val batColor = when {
            chg -> COL_OK
            pct in 0..15 -> COL_ERR
            pct in 16..25 -> COL_WARN
            else -> COL_BRASS
        }
        val batKey = "$pct-$chg"
        if (batKey != lastBatKey) {
            lastBatKey = batKey
            faceBatIcon.setImageDrawable(
                UiIcons.drawable(if (chg) UiIcons.Kind.BATTERY_CHARGING else UiIcons.Kind.BATTERY, batColor, dp(12f), 1.8f, d),
            )
            faceBatText.text = if (pct in 0..100) "$pct%" else "--%"
            faceBatText.setTextColor(if (pct in 0..20 && !chg) batColor else COL_IVORY)
        }
        dialBackdrop.updateDial(pct, batColor, ss)
    }

    private fun refresh() {
        val d = resources.displayMetrics.density
        val paired = Pairing.load(this) != null
        updateWatchFaceClockAndBattery()

        faceConnDot.background = cardBg(
            if (!paired) COL_WARN else if (WatchService.connected) COL_OK else COL_MUTED,
            0,
            99f * d,
        )
        val wTemp = WatchService.weatherTempC
        val wKind = weatherIconFor(WatchService.weatherCode)
        val wColor = when (WatchService.weatherCode) {
            "clear" -> COL_BRASS
            "rain", "storm" -> 0xFF7CA7E8.toInt()
            "snow" -> 0xFFCFE6FF.toInt()
            else -> COL_IVORY
        }
        faceWeatherIcon.setImageDrawable(UiIcons.drawable(wKind, wColor, dp(16f), 1.85f, d))
        if (wTemp != null) {
            faceWeatherTemp.text = "${wTemp}°"
            faceWeatherCond.text = WatchService.weatherLabel.ifBlank { "多云" }
            faceWeatherRange.text = if (WatchService.weatherLowC != null && WatchService.weatherHighC != null) {
                "${WatchService.weatherLowC}°/${WatchService.weatherHighC}°"
            } else ""
        } else {
            faceWeatherTemp.text = "--°"
            faceWeatherCond.text = if (WatchService.connected) "轻点刷新" else "待同步"
            faceWeatherRange.text = ""
        }

        val isWalkmanOnlyFace = WatchService.glanceTag.contains("随身听") || WatchService.glanceTag == "已就绪" || WatchService.glanceTag == "待命"
        val hasFreshFaceGlance = !isWalkmanOnlyFace &&
            WatchService.glanceAt > 0 &&
            (System.currentTimeMillis() - WatchService.glanceAt) < 10 * 60_000L
        when {
            WatchService.pendingAskKind.isNotEmpty() && WatchService.pendingAskText.isNotBlank() -> {
                faceComplicationPill.background = cardBg(COL_CARD_ACTIVE, COL_BRASS, 99f * d)
                faceComplicationText.setTextColor(COL_IVORY)
                val prefix = if (WatchService.pendingAskKind == "exec") "待批复" else "待确认"
                faceComplicationText.text = "$prefix · ${WatchService.pendingAskText}"
            }
            hasFreshFaceGlance -> {
                faceComplicationPill.background = cardBg(0xC014161D.toInt(), COL_BRASS, 99f * d)
                faceComplicationText.setTextColor(COL_IVORY)
                faceComplicationText.text = "${WatchService.glanceTag} · ${WatchService.glanceBody.ifBlank { WatchService.glanceTitle }}"
            }
            WatchService.nextTodoTitle.isNotBlank() -> {
                faceComplicationPill.background = null
                faceComplicationText.setTextColor(COL_SUB)
                val due = if (WatchService.nextTodoDue.isNotBlank()) "${WatchService.nextTodoDue.takeLast(5)} " else ""
                faceComplicationText.text = "$due${WatchService.nextTodoTitle}"
            }
            else -> {
                faceComplicationPill.background = null
                faceComplicationText.setTextColor(COL_SUB)
                val hrStr = WatchService.heartRateBpm?.let { "♥ ${it} bpm" } ?: "Partita"
                faceComplicationText.text = "$hrStr · 左滑主控"
            }
        }

        val hr = WatchService.heartRateBpm?.let { "${it}bpm" } ?: ""
        val bat = if (WatchService.batteryPct in 0..100) {
            if (WatchService.charging) "充${WatchService.batteryPct}%" else "${WatchService.batteryPct}%"
        } else ""
        val connLabel = when {
            !paired -> "未配对"
            WatchService.connected -> "已连"
            else -> WatchService.status.take(6)
        }
        connText.text = listOf("● $connLabel", hr, bat).filter { it.isNotEmpty() }.joinToString(" · ")
        connText.setTextColor(if (!paired) COL_WARN else if (WatchService.connected) COL_OK else COL_BRASS)

        val wear = when {
            WatchService.charging -> "充电中"
            WatchService.onWrist == true -> "佩戴中"
            WatchService.onWrist == false -> "已摘表"
            else -> "检测中"
        }
        val micBrief = when {
            !WatchService.micOn -> ""
            WatchService.micRecording -> "旁听中"
            WatchService.charging -> "充电暂停"
            else -> "待佩戴"
        }
        val temp = WatchService.wristTempC?.let { "${"%.1f".format(it)}°C" } ?: ""
        sensorSubText.text = listOf(wear, micBrief, temp).filter { it.isNotEmpty() }.joinToString(" · ")

        if (WatchService.pendingAskKind.isNotEmpty() && WatchService.pendingAskText.isNotBlank()) {
            askBox.visibility = View.VISIBLE
            val isExec = WatchService.pendingAskKind == "exec"
            askText.text = if (isExec) "待批复：${WatchService.pendingAskText}" else WatchService.pendingAskText
            (askYesPill.getChildAt(1) as? TextView)?.text = if (isExec) "放行" else "好"
            (askNoPill.getChildAt(1) as? TextView)?.text = if (isExec) "驳回" else "不用"
        } else {
            askBox.visibility = View.GONE
        }

        styleTile(
            talkTile, talkTileIcon,
            if (WatchService.talkOn) UiIcons.Kind.STOP else UiIcons.Kind.MIC,
            talkTileLabel, talkTileSub,
            if (WatchService.talkOn) "结束说话" else "说话",
            if (WatchService.talkOn) WatchService.talkNote.ifBlank { "聆听中" }.take(8) else "轻点对话",
            WatchService.talkOn,
        )
        val micStandby = WatchService.micOn && !WatchService.micRecording
        val micSubLabel = when {
            !WatchService.micOn -> "未开"
            WatchService.micRecording -> "收音中"
            WatchService.charging -> "充电暂停"
            else -> "戴回自启"
        }
        styleTile(
            micTile, micTileIcon, UiIcons.Kind.HEADPHONES,
            micTileLabel, micTileSub,
            "随身听",
            micSubLabel,
            WatchService.micOn,
            standby = micStandby,
        )
        styleTile(
            meetingTile, meetingTileIcon, UiIcons.Kind.PIN,
            meetingTileLabel, meetingTileSub,
            if (WatchService.meetingOn) "开会中" else "开会",
            if (WatchService.meetingOn) "点此散会" else "纪要待办",
            WatchService.meetingOn,
        )
        styleTile(
            liveTile, liveTileIcon, UiIcons.Kind.ZAP,
            liveTileLabel, liveTileSub,
            if (WatchService.liveOn) "答题中" else "答题",
            if (WatchService.liveOn) "实时监听" else "课堂速答",
            WatchService.liveOn,
        )

        val isWalkmanOnlyTag = WatchService.glanceTag.contains("随身听") || WatchService.glanceTag == "已就绪" || WatchService.glanceTag == "待命"
        val hasImportantGlance = !isWalkmanOnlyTag &&
            WatchService.glanceAt > 0 &&
            (System.currentTimeMillis() - WatchService.glanceAt) < 5 * 60_000L
        if (hasImportantGlance) {
            footerTag.text = "${WatchService.glanceTag} · ${WatchService.glanceTitle}"
            footerBody.text = WatchService.glanceBody.ifBlank { WatchService.glanceTitle }
        } else if (WatchService.nextTodoTitle.isNotBlank()) {
            footerTag.text = "下条待办 · 共 ${WatchService.openTodoCount} 条（左滑全部）"
            val due = if (WatchService.nextTodoDue.isNotBlank()) " · ${WatchService.nextTodoDue}" else ""
            footerBody.text = "${WatchService.nextTodoTitle}$due"
        } else {
            footerTag.text = "待办已清空 · 左滑翻页"
            footerBody.text = "左滑依次查看：待办 · 身体 · 设置"
        }

        if (todoSyncAwaiting && WatchService.todosSyncSeq > todoSyncBaseSeq) {
            finishWatchTodoSync(timedOut = false)
        }
        if (WatchService.todosVersion != todosShownVer && todoAnimatingCount == 0) {
            todosShownVer = WatchService.todosVersion
            renderWatchTodos(d)
        }
        if (WatchService.smartWatchVersion != watchSmartShownVer) {
            watchSmartShownVer = WatchService.smartWatchVersion
            renderWatchSmartWatches(d)
        }
        if (WatchService.dailyReportVersion != watchReportShownVer) {
            watchReportShownVer = WatchService.dailyReportVersion
            renderWatchDailyReport(d)
        }

        wearValText.text = wear
        wearValText.setTextColor(if (WatchService.onWrist == true) COL_OK else if (WatchService.charging) COL_BRASS else COL_SUB)
        hrValText.text = WatchService.heartRateBpm?.let { "$it bpm" } ?: "--"
        tempValText.text = WatchService.wristTempC?.let { "${"%.1f".format(it)}°C" } ?: "--"
        actValText.text = when (WatchService.activityState) {
            "active" -> "活动中"
            "light" -> "轻活动"
            "still" -> if (WatchService.stillMin > 0) "静止${WatchService.stillMin}m" else "静止"
            else -> "--"
        }
        val hrvStr = WatchService.hrvRmssdMs?.let { "HRV ${it.toInt()}ms" } ?: ""
        val luxStr = WatchService.ambientLux?.let { "光 ${it.toInt()}lx" } ?: ""
        sensorExtraText.text = listOf(hrvStr, luxStr, WatchService.micNote).filter { it.isNotBlank() }.joinToString(" · ")
        measureBtnText.text = if (WatchService.sensorMeasuring) "测量中，保持静止…" else "测心率 / 压力 / 腕温"

        muteBtnIcon.setImageDrawable(
            UiIcons.drawable(if (WatchService.muteSpeaker) UiIcons.Kind.VOLUME_OFF else UiIcons.Kind.VOLUME_ON, COL_IVORY, dp(15f), 1.85f, d),
        )
        muteBtnText.text = if (WatchService.muteSpeaker) "回复仅出字（不外放）" else "回复：手表外放"
        permBtnText.text = if (hasAllPermissions()) "权限授权（已全部开启）" else "权限授权（有未开启项）"
        connDetailText.text = WatchService.status
    }

    private fun rippleCardBg(fill: Int, rippleColor: Int, stroke: Int, radiusPx: Float): Drawable {
        val content = cardBg(fill, stroke, radiusPx)
        val mask = GradientDrawable().apply {
            setColor(Color.WHITE)
            cornerRadius = radiusPx
        }
        return RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask)
    }

    private fun triggerWatchTodoSync() {
        if (!WatchService.requestDashboardSync(force = true)) {
            Toast.makeText(this, "尚未连上电脑", Toast.LENGTH_SHORT).show()
            return
        }
        ui.removeCallbacks(todoSyncTimeout)
        todoSyncAwaiting = true
        todoSyncBaseSeq = WatchService.todosSyncSeq
        todoHeaderCount.text = "同步中…"
        todoRefreshSpin?.cancel()
        todoRefreshSpin = todoRefreshIcon?.let { iv ->
            ObjectAnimator.ofFloat(iv, View.ROTATION, 0f, 360f).apply {
                duration = 700L
                repeatCount = ValueAnimator.INFINITE
                interpolator = LinearInterpolator()
                start()
            }
        }
        ui.postDelayed(todoSyncTimeout, 4500L)
    }

    private fun finishWatchTodoSync(timedOut: Boolean) {
        if (!todoSyncAwaiting) return
        todoSyncAwaiting = false
        ui.removeCallbacks(todoSyncTimeout)
        todoRefreshSpin?.cancel()
        todoRefreshSpin = null
        todoRefreshIcon?.rotation = 0f
        val list = WatchService.todos
        todoHeaderCount.text = if (list.isEmpty()) "待办" else "待办（${list.size}）"
        if (timedOut) {
            Toast.makeText(this, "同步超时", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "已同步（${list.size} 条）", Toast.LENGTH_SHORT).show()
        }
    }

    private fun renderWatchSmartWatches(d: Float) {
        watchSmartBox.removeAllViews()
        val items = WatchService.smartWatches
        if (items.isEmpty()) {
            watchSmartBox.visibility = View.GONE
            return
        }
        watchSmartBox.visibility = View.VISIBLE
        watchSmartBox.addView(TextView(this).apply {
            text = "智能盯守（${items.size}）"
            textSize = 10.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(COL_BRASS)
            setPadding(dp(4f), dp(2f), 0, dp(4f))
        })
        for (w in items.take(4)) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(10f), dp(7f), dp(10f), dp(7f))
                background = cardBg(COL_CARD, if (w.latestAlert.isNotBlank()) COL_BRASS else COL_BORDER, 13f * d)
            }
            val topRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            topRow.addView(TextView(this).apply {
                text = w.title
                textSize = 11.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(COL_IVORY)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            if (w.state == "active") {
                val stopBtn = TextView(this).apply {
                    text = "停"
                    textSize = 9.5f
                    setTextColor(COL_ERR)
                    setPadding(dp(7f), dp(2f), dp(7f), dp(2f))
                    background = cardBg(0x28E06C75, COL_ERR, 99f * d)
                    setOnClickListener {
                        it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        if (WatchService.stopSmartWatcher(w.id)) {
                            Toast.makeText(this@WatchMainActivity, "已停止盯守", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                topRow.addView(stopBtn, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(6f) })
            }
            card.addView(topRow)
            val subText = if (w.latestAlert.isNotBlank()) "${w.latestAlert}" else w.detail
            if (subText.isNotBlank()) {
                card.addView(TextView(this).apply {
                    text = subText
                    textSize = 10f
                    setTextColor(if (w.latestAlert.isNotBlank()) COL_BRASS else COL_SUB)
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, dp(2f), 0, 0)
                })
            }
            watchSmartBox.addView(card, lpMargin(dp(5f)))
        }
    }

    private fun renderWatchDailyReport(d: Float) {
        watchReportBox.removeAllViews()
        val rep = WatchService.dailyReport
        if (rep == null) {
            watchReportBox.visibility = View.GONE
            return
        }
        watchReportBox.visibility = View.VISIBLE
        watchReportBox.addView(TextView(this).apply {
            text = if (rep.isLivePreview) "今日日报（实时）" else "最新日报 · ${rep.periodKey.takeLast(5)}"
            textSize = 10.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(COL_BRASS)
            setPadding(dp(4f), dp(2f), 0, dp(4f))
        })
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
            background = cardBg(COL_CARD, COL_BORDER, 13f * d)
        }
        val metricParts = ArrayList<String>()
        metricParts.add(rep.moodLabel)
        if (rep.todosDone > 0) metricParts.add("办完${rep.todosDone}件")
        rep.sleepMin?.let { sm ->
            if (sm >= 60) metricParts.add("睡${"%.1f".format(sm / 60.0)}h")
        }
        if (rep.screenTotalMin >= 30) metricParts.add("屏${"%.1f".format(rep.screenTotalMin / 60.0)}h")
        card.addView(TextView(this).apply {
            text = metricParts.joinToString(" · ")
            textSize = 10.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(COL_BRASS)
        })
        if (rep.summaryText.isNotBlank()) {
            card.addView(TextView(this).apply {
                text = rep.summaryText
                textSize = 10.5f
                setTextColor(COL_IVORY)
                maxLines = 4
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(3f), 0, 0)
            })
        }
        if (rep.personaNote.isNotBlank()) {
            card.addView(TextView(this).apply {
                text = "“${rep.personaNote}”"
                textSize = 9.5f
                setTextColor(COL_SUB)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(3f), 0, 0)
            })
        }
        watchReportBox.addView(card)
    }

    private fun renderWatchTodos(d: Float) {
        val list = WatchService.todos
        if (!todoSyncAwaiting) {
            todoHeaderCount.text = if (list.isEmpty()) "待办" else "待办（${list.size}）"
        }
        todoEmptyText.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
        todoListBox.removeAllViews()
        for (item in list) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(52f)
                isClickable = true
                isFocusable = true
                setPadding(dp(4f), dp(6f), dp(10f), dp(6f))
                background = rippleCardBg(COL_CARD, 0x445BC493, COL_BORDER, 14f * d)
            }
            val checkCircle = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                setImageDrawable(UiIcons.drawable(UiIcons.Kind.CHECK, COL_OK, dp(13f), 2.2f, d))
                background = cardBg(COL_BLACK, COL_OK, 99f * d)
            }
            val checkWrap = FrameLayout(this).apply {
                addView(checkCircle, FrameLayout.LayoutParams(dp(24f), dp(24f), Gravity.CENTER))
            }
            val titleView = TextView(this@WatchMainActivity).apply {
                text = item.what
                textSize = 12f
                setTextColor(COL_IVORY)
                maxLines = 2
            }
            val mid = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(4f), 0, 0, 0)
                addView(titleView)
                val meta = buildString {
                    append(item.dueAt.ifBlank { "随时可做" })
                    if (item.watched) append(" · 在盯")
                    if (item.prepped) append(" · 已筹备")
                }
                addView(TextView(this@WatchMainActivity).apply {
                    text = meta
                    textSize = 9.5f
                    setTextColor(if (item.watched) COL_BRASS else COL_SUB)
                    setPadding(0, dp(2f), 0, 0)
                })
            }
            var handled = false
            row.setOnClickListener { v ->
                if (handled) return@setOnClickListener
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                if (!WatchService.markTodoDone(item.id)) {
                    Toast.makeText(this@WatchMainActivity, "未连上电脑", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                handled = true
                row.isEnabled = false
                todosShownVer = WatchService.todosVersion
                checkCircle.background = cardBg(COL_OK, COL_OK, 99f * d)
                checkCircle.setImageDrawable(UiIcons.drawable(UiIcons.Kind.CHECK, Color.BLACK, dp(13f), 2.4f, d))
                checkCircle.animate().scaleX(1.16f).scaleY(1.16f).setDuration(90L).start()
                titleView.paintFlags = titleView.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
                titleView.setTextColor(COL_SUB)
                todoAnimatingCount++
                row.animate()
                    .alpha(0f)
                    .translationX(dp(18f).toFloat())
                    .setStartDelay(55L)
                    .setDuration(170L)
                    .withEndAction {
                        todoAnimatingCount = (todoAnimatingCount - 1).coerceAtLeast(0)
                        if (todoAnimatingCount == 0) {
                            todosShownVer = WatchService.todosVersion
                            renderWatchTodos(d)
                        }
                    }
                    .start()
            }
            row.addView(checkWrap, LinearLayout.LayoutParams(dp(38f), dp(42f)))
            row.addView(mid, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            todoListBox.addView(row, lpMargin(dp(7f)))
        }
    }

    private class WatchFaceDialView(ctx: Context) : View(ctx) {
        private var batteryPct = -1
        private var batteryColor = COL_BRASS
        private var second = 0
        private var glowShader: RadialGradient? = null
        private var glowRadius = 0f

        private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        private val arcTrackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            color = 0xFF1D202A.toInt()
        }
        private val arcFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        private val secHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = 0x38D9A86C
        }
        private val secDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = COL_BRASS
        }
        private val arcRect = RectF()

        fun updateDial(pct: Int, color: Int, sec: Int) {
            if (batteryPct != pct || batteryColor != color || second != sec) {
                batteryPct = pct
                batteryColor = color
                second = sec
                invalidate()
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            val cx = w / 2f
            val cy = h / 2f
            val r = minOf(w, h) / 2f - 4f
            if (r <= 24f) return

            val gr = r * 0.68f
            if (glowShader == null || glowRadius != gr) {
                glowRadius = gr
                glowShader = RadialGradient(
                    cx, cy, gr,
                    intArrayOf(0x1BD9A86C, 0x08D9A86C, 0x00000000),
                    floatArrayOf(0f, 0.55f, 1f),
                    Shader.TileMode.CLAMP,
                )
                glowPaint.shader = glowShader
            }
            canvas.drawCircle(cx, cy, gr, glowPaint)

            for (i in 0 until 60) {
                if (i <= 4 || i >= 56) continue
                val major = i % 5 == 0
                val cardinal = i == 15 || i == 30 || i == 45
                val deg = i * 6.0 - 90.0
                val rad = Math.toRadians(deg)
                val len = when {
                    cardinal -> 10f
                    major -> 6.5f
                    else -> 3.2f
                }
                tickPaint.color = when {
                    cardinal -> 0x88D9A86C.toInt()
                    major -> 0x48D9A86C
                    else -> 0x229C9890
                }
                tickPaint.strokeWidth = if (cardinal) 2.2f else if (major) 1.5f else 1.0f
                val x1 = cx + (r - len) * cos(rad).toFloat()
                val y1 = cy + (r - len) * sin(rad).toFloat()
                val x2 = cx + r * cos(rad).toFloat()
                val y2 = cy + r * sin(rad).toFloat()
                canvas.drawLine(x1, y1, x2, y2, tickPaint)
            }

            val inset = 9f
            arcRect.set(cx - r + inset, cy - r + inset, cx + r - inset, cy + r - inset)
            arcTrackPaint.strokeWidth = 3.6f
            arcFillPaint.strokeWidth = 3.6f
            arcFillPaint.color = batteryColor
            canvas.drawArc(arcRect, 242f, 56f, false, arcTrackPaint)
            if (batteryPct in 0..100) {
                val sweep = (56f * batteryPct / 100f).coerceIn(2f, 56f)
                canvas.drawArc(arcRect, 242f, sweep, false, arcFillPaint)
            }

            val secRad = Math.toRadians(second * 6.0 - 90.0)
            val orbR = r - 3.5f
            val ox = cx + orbR * cos(secRad).toFloat()
            val oy = cy + orbR * sin(secRad).toFloat()
            canvas.drawCircle(ox, oy, 7.5f, secHaloPaint)
            canvas.drawCircle(ox, oy, 3.2f, secDotPaint)
        }
    }

    private class WatchHorizontalPager(
        ctx: Context,
        private val pageWidth: Int,
        private val pageCount: Int,
        private val onPageChanged: (Int) -> Unit,
    ) : HorizontalScrollView(ctx) {
        private var current = 0
        private var downX = 0f
        private var downY = 0f
        private var vt: VelocityTracker? = null

        init {
            isHorizontalScrollBarEnabled = false
            overScrollMode = OVER_SCROLL_NEVER
        }

        fun snapToPage(target: Int) {
            val clamped = target.coerceIn(0, pageCount - 1)
            smoothScrollTo(clamped * pageWidth, 0)
            if (clamped != current) {
                current = clamped
                onPageChanged(clamped)
            }
        }

        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.x
                    downY = ev.y
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.x - downX
                    val dy = ev.y - downY
                    if (current == 0 && downX < pageWidth * 0.14f && dx > 12f) {
                        return false
                    }
                    if (abs(dy) > abs(dx) * 1.1f) {
                        return false
                    }
                }
            }
            return super.onInterceptTouchEvent(ev)
        }

        override fun onTouchEvent(ev: MotionEvent): Boolean {
            if (vt == null) vt = VelocityTracker.obtain()
            vt?.addMovement(ev)
            when (ev.actionMasked) {
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    vt?.computeCurrentVelocity(1000)
                    val vx = vt?.xVelocity ?: 0f
                    vt?.recycle()
                    vt = null
                    val target = when {
                        vx < -360f -> current + 1
                        vx > 360f -> current - 1
                        else -> ((scrollX + pageWidth / 2) / pageWidth)
                    }
                    snapToPage(target)
                    return true
                }
            }
            return super.onTouchEvent(ev)
        }
    }
}
