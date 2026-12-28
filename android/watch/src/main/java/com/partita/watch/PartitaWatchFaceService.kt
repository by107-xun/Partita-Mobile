package com.partita.watch

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.service.wallpaper.WallpaperService
import android.view.MotionEvent
import android.view.SurfaceHolder
import java.util.Calendar
import java.util.Locale
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

class PartitaWatchFaceService : WallpaperService() {

    override fun onCreateEngine(): Engine = PartitaFaceEngine()

    private inner class PartitaFaceEngine : Engine() {
        private val ui = Handler(Looper.getMainLooper())
        private var visible = false
        private var ambient = false
        private var downX = 0f
        private var downY = 0f
        private var downAt = 0L

        private val colBlack = 0xFF000000.toInt()
        private val colIvory = 0xFFF4EFE6.toInt()
        private val colSub = 0xFF9A98A0.toInt()
        private val colBrass = 0xFFD9A86C.toInt()
        private val colBrassDim = 0x77D9A86C.toInt()
        private val colOk = 0xFF54C488.toInt()
        private val colWarn = 0xFFE6A44C.toInt()
        private val colErr = 0xFFE06666.toInt()
        private val weekdaysZh = arrayOf("", "周日", "周一", "周二", "周三", "周四", "周五", "周六")

        private val tickMinor = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x28FFFFFF
            strokeWidth = 1.4f
            strokeCap = Paint.Cap.ROUND
        }
        private val tickMajor = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x55D9A86C
            strokeWidth = 2.4f
            strokeCap = Paint.Cap.ROUND
        }
        private val arcTrack = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = 0x22FFFFFF
            strokeCap = Paint.Cap.ROUND
            strokeWidth = 4.0f
        }
        private val arcFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = colBrass
            strokeCap = Paint.Cap.ROUND
            strokeWidth = 4.0f
        }
        private val secHalo = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = 0x44D9A86C
        }
        private val secDot = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = colBrass
        }
        private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val arcRect = RectF()
        private var lastGlowW = 0
        private var lastTickW = 0
        private var lastTickH = 0
        private val minorTickLines = FloatArray(60 * 4)
        private var minorTickLineFloats = 0
        private val majorTickLines = FloatArray(12 * 4)
        private var majorTickLineFloats = 0
        private val cal = Calendar.getInstance()
        private var cachedBatPct = -1
        private var cachedBatChg = false
        private var lastBatReadMs = 0L

        private val topPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = colSub
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            fontFeatureSettings = "tnum"
        }
        private val timePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = colIvory
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create("sans-serif-light", Typeface.BOLD)
            fontFeatureSettings = "tnum"
            letterSpacing = -0.04f
        }
        private val colonPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = colBrass
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create("sans-serif-light", Typeface.BOLD)
        }
        private val weatherPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = colIvory
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            fontFeatureSettings = "tnum"
        }
        private val compPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = colSub
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        }
        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }

        private val powerReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_SCREEN_OFF -> {
                        ambient = true
                        drawFrame()
                        scheduleNext()
                    }
                    Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> {
                        ambient = false
                        WatchService.requestDashboardSync()
                        drawFrame()
                        scheduleNext()
                    }
                    Intent.ACTION_TIME_TICK -> {
                        drawFrame()
                    }
                }
            }
        }
        private var receiverRegistered = false

        private val ticker = Runnable {
            drawFrame()
            scheduleNext()
        }

        override fun onCreate(surfaceHolder: SurfaceHolder) {
            super.onCreate(surfaceHolder)
            setTouchEventsEnabled(true)
            val pm = getSystemService(PowerManager::class.java)
            ambient = pm != null && !pm.isInteractive
            val f = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_USER_PRESENT)
                addAction(Intent.ACTION_TIME_TICK)
            }
            try {
                if (Build.VERSION.SDK_INT >= 33) {
                    registerReceiver(powerReceiver, f, Context.RECEIVER_NOT_EXPORTED)
                } else {
                    @Suppress("DEPRECATION")
                    registerReceiver(powerReceiver, f)
                }
                receiverRegistered = true
            } catch (_: Throwable) { }
            try { WatchService.start(this@PartitaWatchFaceService, WatchService.ACTION_KICK) } catch (_: Throwable) { }
        }

        override fun onDestroy() {
            ui.removeCallbacks(ticker)
            if (receiverRegistered) {
                try { unregisterReceiver(powerReceiver) } catch (_: Throwable) { }
                receiverRegistered = false
            }
            super.onDestroy()
        }

        override fun onVisibilityChanged(v: Boolean) {
            super.onVisibilityChanged(v)
            visible = v
            if (visible) {
                val pm = getSystemService(PowerManager::class.java)
                ambient = pm != null && !pm.isInteractive
                if (!ambient) WatchService.requestDashboardSync()
                drawFrame()
                scheduleNext()
            } else {
                ui.removeCallbacks(ticker)
            }
        }

        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            super.onSurfaceChanged(holder, format, width, height)
            drawFrame()
        }

        override fun onTouchEvent(event: MotionEvent) {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.x
                    downY = event.y
                    downAt = System.currentTimeMillis()
                }
                MotionEvent.ACTION_UP -> {
                    val dx = event.x - downX
                    val dy = event.y - downY
                    if (!ambient && (dx * dx + dy * dy) < 900f && System.currentTimeMillis() - downAt < 380L) {
                        try {
                            val launch = Intent(this@PartitaWatchFaceService, WatchMainActivity::class.java).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                            }
                            startActivity(launch)
                        } catch (_: Throwable) { }
                    }
                }
            }
        }

        private fun scheduleNext() {
            ui.removeCallbacks(ticker)
            if (!visible || ambient) return
            val now = System.currentTimeMillis()
            val delay = (1_000L - (now % 1_000L)).coerceAtLeast(250L)
            ui.postDelayed(ticker, delay)
        }

        private fun readBattery(): Pair<Int, Boolean> {
            val now = System.currentTimeMillis()
            if (now - lastBatReadMs >= 30_000L || cachedBatPct !in 0..100) {
                lastBatReadMs = now
                var pct = WatchService.batteryPct
                val chg = WatchService.charging
                try {
                    val bm = getSystemService(BatteryManager::class.java)
                    val cap = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
                    if (cap in 0..100) pct = cap
                } catch (_: Throwable) { }
                cachedBatPct = pct
                cachedBatChg = chg
            } else {
                cachedBatChg = WatchService.charging
            }
            return cachedBatPct to cachedBatChg
        }

        private fun drawFrame() {
            val holder = surfaceHolder ?: return
            var canvas: Canvas? = null
            try {
                canvas = holder.lockCanvas() ?: return
                render(canvas)
            } catch (_: Throwable) {
            } finally {
                if (canvas != null) {
                    try { holder.unlockCanvasAndPost(canvas) } catch (_: Throwable) { }
                }
            }
        }

        private fun render(canvas: Canvas) {
            val w = canvas.width
            val h = canvas.height
            if (w <= 0 || h <= 0) return
            val d = resources.displayMetrics.density
            val cx = w / 2f
            val cy = h / 2f
            val r = min(cx, cy)

            canvas.drawColor(colBlack)

            cal.timeInMillis = System.currentTimeMillis()
            val hh = cal.get(Calendar.HOUR_OF_DAY)
            val mm = cal.get(Calendar.MINUTE)
            val ss = cal.get(Calendar.SECOND)
            val mon = cal.get(Calendar.MONTH) + 1
            val day = cal.get(Calendar.DAY_OF_MONTH)
            val wk = weekdaysZh.getOrElse(cal.get(Calendar.DAY_OF_WEEK)) { "" }

            if (ambient) {
                val driftX = ((mm % 5) - 2) * 1.6f * d
                val driftY = (((mm / 5) % 3) - 1) * 1.6f * d
                timePaint.textSize = 60f * d
                timePaint.color = 0xAAEAE4D8.toInt()
                val fm = timePaint.fontMetrics
                val baseY = cy - (fm.ascent + fm.descent) / 2f + driftY
                canvas.drawText(String.format(Locale.US, "%02d:%02d", hh, mm), cx + driftX, baseY, timePaint)

                topPaint.textSize = 11f * d
                topPaint.color = 0x779A98A0.toInt()
                canvas.drawText("${mon}月${day}日 $wk", cx + driftX, baseY + 26f * d, topPaint)
                return
            }

            if (lastGlowW != w) {
                lastGlowW = w
                glowPaint.shader = RadialGradient(
                    cx, cy, r * 0.72f,
                    intArrayOf(0x16D9A86C, 0x07D9A86C, 0x00000000),
                    floatArrayOf(0f, 0.55f, 1f),
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawCircle(cx, cy, r * 0.72f, glowPaint)

            if (lastTickW != w || lastTickH != h) {
                lastTickW = w
                lastTickH = h
                var mi = 0
                var ma = 0
                val outerR = r - 3f * d
                for (i in 0 until 60) {
                    if (i <= 4 || i >= 56) continue
                    val deg = i * 6.0 - 90.0
                    val rad = Math.toRadians(deg)
                    val major = i % 5 == 0
                    val innerR = outerR - (if (major) 7.5f else 3.8f) * d
                    val c = cos(rad).toFloat()
                    val s = sin(rad).toFloat()
                    val sx = cx + innerR * c
                    val sy = cy + innerR * s
                    val ex = cx + outerR * c
                    val ey = cy + outerR * s
                    if (major) {
                        majorTickLines[ma++] = sx; majorTickLines[ma++] = sy
                        majorTickLines[ma++] = ex; majorTickLines[ma++] = ey
                    } else {
                        minorTickLines[mi++] = sx; minorTickLines[mi++] = sy
                        minorTickLines[mi++] = ex; minorTickLines[mi++] = ey
                    }
                }
                minorTickLineFloats = mi
                majorTickLineFloats = ma
            }
            if (minorTickLineFloats > 0) canvas.drawLines(minorTickLines, 0, minorTickLineFloats, tickMinor)
            if (majorTickLineFloats > 0) canvas.drawLines(majorTickLines, 0, majorTickLineFloats, tickMajor)

            val (pct, chg) = readBattery()
            val batColor = when {
                chg -> colOk
                pct in 0..15 -> colErr
                pct in 16..25 -> colWarn
                else -> colBrass
            }
            val inset = 5f * d
            arcRect.set(cx - r + inset, cy - r + inset, cx + r - inset, cy + r - inset)
            arcFill.color = batColor
            canvas.drawArc(arcRect, 242f, 56f, false, arcTrack)
            if (pct in 0..100) {
                val sweep = (56f * pct / 100f).coerceIn(2f, 56f)
                canvas.drawArc(arcRect, 242f, sweep, false, arcFill)
            }

            val secRad = Math.toRadians(ss * 6.0 - 90.0)
            val orbR = r - 2.5f * d
            val ox = cx + orbR * cos(secRad).toFloat()
            val oy = cy + orbR * sin(secRad).toFloat()
            canvas.drawCircle(ox, oy, 4.2f * d, secHalo)
            canvas.drawCircle(ox, oy, 1.9f * d, secDot)

            topPaint.textSize = 10.5f * d
            topPaint.color = colSub
            val batLabel = if (pct in 0..100) "${if (chg) "⚡" else ""}$pct%" else "--%"
            val topLine = "$batLabel · ${mon}月${day}日 $wk"
            val topY = 44f * d
            canvas.drawText(topLine, cx - 4f * d, topY, topPaint)
            val tw = topPaint.measureText(topLine)
            val online = WatchService.connected
            dotPaint.color = if (online) colOk else colWarn
            canvas.drawCircle(cx - 4f * d + tw / 2f + 7f * d, topY - 3.5f * d, 2.6f * d, dotPaint)

            timePaint.textSize = 64f * d
            timePaint.color = colIvory
            colonPaint.textSize = 64f * d
            colonPaint.color = if (ss % 2 == 0) colBrass else colBrassDim
            val fm = timePaint.fontMetrics
            val timeY = cy - (fm.ascent + fm.descent) / 2f - 4f * d
            val hhStr = String.format(Locale.US, "%02d", hh)
            val mmStr = String.format(Locale.US, "%02d", mm)
            val hhW = timePaint.measureText(hhStr)
            val colW = colonPaint.measureText(":")
            val mmW = timePaint.measureText(mmStr)
            val totalW = hhW + colW + mmW
            val startX = cx - totalW / 2f
            timePaint.textAlign = Paint.Align.LEFT
            colonPaint.textAlign = Paint.Align.LEFT
            canvas.drawText(hhStr, startX, timeY, timePaint)
            canvas.drawText(":", startX + hhW, timeY - 3f * d, colonPaint)
            canvas.drawText(mmStr, startX + hhW + colW, timeY, timePaint)
            timePaint.textAlign = Paint.Align.CENTER

            weatherPaint.textSize = 13f * d
            val wTemp = WatchService.weatherTempC
            val weatherText = if (wTemp != null) {
                val lo = WatchService.weatherLowC
                val hi = WatchService.weatherHighC
                val range = if (lo != null && hi != null) "  $lo°/$hi°" else ""
                val lbl = WatchService.weatherLabel.ifBlank { "" }
                "${if (lbl.isNotEmpty()) "$lbl " else ""}${wTemp}°C$range"
            } else {
                "天气待同步"
            }
            weatherPaint.color = if (wTemp != null) colIvory else colSub
            canvas.drawText(weatherText, cx, timeY + 26f * d, weatherPaint)

            compPaint.textSize = 10.5f * d
            val hrNow = WatchService.heartRateBpm
            val bottomLine = when {
                WatchService.pendingAskKind.isNotEmpty() -> {
                    compPaint.color = colBrass
                    "待确认 · ${WatchService.pendingAskText.take(14)}"
                }
                WatchService.nextTodoTitle.isNotBlank() -> {
                    compPaint.color = colSub
                    val due = WatchService.nextTodoDue.takeLast(5)
                    "${if (due.contains(":")) "$due · " else ""}${WatchService.nextTodoTitle.take(14)}"
                }
                hrNow != null && hrNow > 0 -> {
                    compPaint.color = colSub
                    "心率 $hrNow bpm"
                }
                else -> {
                    compPaint.color = colSub
                    "轻点进入 Partita"
                }
            }
            canvas.drawText(bottomLine, cx, h - 28f * d, compPaint)
        }
    }
}
