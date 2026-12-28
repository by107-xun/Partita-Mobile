package com.partita.phone

import android.Manifest
import android.app.AlertDialog
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.SurfaceTexture
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.ExifInterface
import android.media.ImageReader
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Base64
import android.util.Size
import android.view.Gravity
import android.view.KeyEvent
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt

class ScanMaterialActivity : ComponentActivity(), SensorEventListener {
    private data class PageThumb(
        val pageIndex: Int,
        var localThumb: Bitmap?,
        var enhancedThumb: Bitmap?,
        var status: String = "pending",
        var issue: String = "精修中…",
    )

    private lateinit var textureView: TextureView
    private lateinit var overlayView: QuadOverlayView
    private lateinit var titleView: TextView
    private lateinit var hintView: TextView
    private lateinit var autoBtn: Button
    private lateinit var shutterBtn: Button
    private lateinit var doneBtn: Button
    private lateinit var thumbStrip: LinearLayout

    private var batchId = ""
    private var questId = ""
    private var askId = 0
    private var nextPageIndex = 1
    private var retakePageIndex: Int? = null
    private val pages = mutableListOf<PageThumb>()

    private val burstLock = Any()
    private val burst = ScanBurstMachine(windowMs = 90_000L, cooldownMs = 1_500L, settleMs = 600L)
    private var lastShotGray: ByteArray? = null
    @Volatile private var latestQuad: ScanQuadResult? = null
    @Volatile private var instGyroRadS = 0f
    @Volatile private var cameraClosing = false
    private val stillBusy = AtomicBoolean(false)

    private var cameraThread: HandlerThread? = null
    private var cameraHandler: Handler? = null
    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var previewSurface: Surface? = null
    private var previewBuilder: CaptureRequest.Builder? = null
    private var yuvReader: ImageReader? = null
    private var stillReader: ImageReader? = null
    private var sensorOrientation = 90
    private var lastAnalyzeMs = 0L
    private var activeDialog: AlertDialog? = null

    private var sensorManager: SensorManager? = null
    private val ui = Handler(Looper.getMainLooper())
    private var lastScanVersion = -1

    private val uiPoll = object : Runnable {
        override fun run() {
            syncFeedbackFromService()
            updateBurstLabel()
            ui.postDelayed(this, 400)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "请先在主界面授予摄像头权限", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        if (PhoneService.scanPromptActive && PhoneService.scanPromptBatchId.isNotEmpty()) {
            batchId = PhoneService.scanPromptBatchId
            questId = PhoneService.scanPromptQuestId
            askId = PhoneService.scanPromptAskId
        } else {
            batchId = "scan_${System.currentTimeMillis().toString(36)}"
        }

        val density = resources.displayMetrics.density
        val pad = (12 * density).toInt()

        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }

        textureView = TextureView(this).apply {
            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(surface: SurfaceTexture, w: Int, h: Int) = openCamera()
                override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, w: Int, h: Int) {}
                override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean { closeCamera(); return true }
                override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {}
            }
        }
        root.addView(textureView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        overlayView = QuadOverlayView(this)
        root.addView(overlayView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (pad * 2.2f).toInt(), pad, pad)
            setBackgroundColor(0x99000000.toInt())
        }
        titleView = TextView(this).apply {
            val t = PhoneService.scanPromptTitle.ifBlank { "多页材料连拍扫描" }
            text = t
            textSize = 16f
            setTextColor(Color.WHITE)
        }
        hintView = TextView(this).apply {
            text = "将纸张放在深色桌面中央；绿框稳定即可自动拍（音量下键也可手动拍）"
            textSize = 13f
            setTextColor(0xFFD8F3DC.toInt())
        }
        topBar.addView(titleView)
        topBar.addView(hintView)
        root.addView(topBar, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.TOP))

        val bottomPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, pad)
            setBackgroundColor(0xCC111318.toInt())
        }

        thumbStrip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val stripScroll = HorizontalScrollView(this).apply {
            addView(thumbStrip, FrameLayout.LayoutParams(WRAP_CONTENT, (96 * density).toInt()))
        }
        bottomPanel.addView(stripScroll, LinearLayout.LayoutParams(MATCH_PARENT, (96 * density).toInt()))

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, pad / 2, 0, 0)
        }
        autoBtn = Button(this).apply {
            text = "自动连拍"
            textSize = 13f
            setOnClickListener { toggleAutoBurst() }
        }
        shutterBtn = Button(this).apply {
            text = "拍一页"
            textSize = 14f
            setOnClickListener { triggerStillCapture() }
        }
        doneBtn = Button(this).apply {
            text = "合并 PDF"
            textSize = 13f
            setOnClickListener { finalizeBatch() }
        }
        btnRow.addView(autoBtn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        btnRow.addView(shutterBtn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        btnRow.addView(doneBtn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        bottomPanel.addView(btnRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        root.addView(bottomPanel, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))
        setContentView(root)

        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        if (PhoneService.scanPromptActive) {
            synchronized(burstLock) { burst.start(batchId, System.currentTimeMillis()) }
        }
        renderThumbs()
    }

    override fun onResume() {
        super.onResume()
        sensorManager?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)?.let {
            sensorManager?.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
        }
        ui.post(uiPoll)
        if (textureView.isAvailable && cameraDevice == null) openCamera()
    }

    override fun onPause() {
        super.onPause()
        ui.removeCallbacks(uiPoll)
        sensorManager?.unregisterListener(this)
        closeCamera()
    }

    override fun onDestroy() {
        ui.removeCallbacksAndMessages(null)
        try { activeDialog?.dismiss() } catch (_: Exception) {}
        activeDialog = null
        closeCamera()
        for (p in pages) {
            p.localThumb?.let { if (!it.isRecycled) it.recycle() }
            p.enhancedThumb?.let { if (!it.isRecycled) it.recycle() }
        }
        pages.clear()
        super.onDestroy()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            triggerStillCapture()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type == Sensor.TYPE_GYROSCOPE) {
            val x = event.values[0]
            val y = event.values[1]
            val z = event.values[2]
            instGyroRadS = sqrt(x * x + y * y + z * z)
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    private fun toggleAutoBurst() {
        synchronized(burstLock) {
            if (burst.active) {
                burst.stop()
            } else {
                burst.start(batchId, System.currentTimeMillis())
            }
        }
        updateBurstLabel()
    }

    private fun updateBurstLabel() {
        val now = System.currentTimeMillis()
        val label = synchronized(burstLock) {
            if (burst.active) {
                val rem = burst.remainingSec(now)
                if (rem <= 0) {
                    burst.stop()
                    "自动连拍"
                } else {
                    "连拍中 ${rem}s"
                }
            } else {
                "自动连拍"
            }
        }
        autoBtn.text = label
        val ret = retakePageIndex
        shutterBtn.text = if (ret != null) "重拍第 ${ret} 页" else "拍第 ${nextPageIndex} 页"
        doneBtn.text = if (pages.isEmpty()) "完成合并" else "合并 (${pages.size} 页)"
    }

    private fun openCamera() {
        closeCamera()
        cameraClosing = false
        val cm = getSystemService(CameraManager::class.java) ?: return
        val camId = cm.cameraIdList.firstOrNull { id ->
            cm.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
        } ?: cm.cameraIdList.firstOrNull() ?: return

        val chars = cm.getCameraCharacteristics(camId)
        sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return

        val previewSize = map.getOutputSizes(SurfaceTexture::class.java)
            ?.filter { it.width <= 1920 && it.height <= 1080 }
            ?.maxByOrNull { it.width * it.height } ?: Size(1280, 720)
        val yuvSize = map.getOutputSizes(ImageFormat.YUV_420_888)
            ?.filter { it.width <= 640 && it.height <= 480 }
            ?.maxByOrNull { it.width * it.height } ?: Size(640, 480)
        val jpegSize = map.getOutputSizes(ImageFormat.JPEG)
            ?.filter { maxOf(it.width, it.height) <= 2560 }
            ?.maxByOrNull { it.width * it.height } ?: Size(1920, 1440)

        cameraThread = HandlerThread("scan-cam").apply { start() }
        cameraHandler = Handler(cameraThread!!.looper)

        yuvReader = ImageReader.newInstance(yuvSize.width, yuvSize.height, ImageFormat.YUV_420_888, 2).apply {
            setOnImageAvailableListener({ reader ->
                val img = reader.acquireLatestImage() ?: return@setOnImageAvailableListener
                try {
                    val now = System.currentTimeMillis()
                    if (now - lastAnalyzeMs >= 160L) {
                        lastAnalyzeMs = now
                        analyzeYuvFrame(img, now)
                    }
                } finally {
                    img.close()
                }
            }, cameraHandler)
        }

        stillReader = ImageReader.newInstance(jpegSize.width, jpegSize.height, ImageFormat.JPEG, 2).apply {
            setOnImageAvailableListener({ reader ->
                val img = reader.acquireLatestImage() ?: return@setOnImageAvailableListener
                val bytes = try {
                    val buf = img.planes[0].buffer
                    ByteArray(buf.remaining()).also { buf.get(it) }
                } finally {
                    img.close()
                }
                handleCapturedJpeg(bytes)
            }, cameraHandler)
        }

        try {
            cm.openCamera(camId, object : CameraDevice.StateCallback() {
                override fun onOpened(device: CameraDevice) {
                    if (cameraClosing || isDestroyed || isFinishing) {
                        try { device.close() } catch (_: Exception) {}
                        return
                    }
                    cameraDevice = device
                    startPreviewSession(device, previewSize)
                }
                override fun onDisconnected(device: CameraDevice) { device.close(); if (cameraDevice === device) cameraDevice = null }
                override fun onError(device: CameraDevice, error: Int) { device.close(); if (cameraDevice === device) cameraDevice = null }
            }, cameraHandler)
        } catch (_: SecurityException) {
            finish()
        }
    }

    @Suppress("DEPRECATION")
    private fun startPreviewSession(device: CameraDevice, previewSize: Size) {
        if (cameraClosing || isDestroyed || isFinishing) return
        val st = textureView.surfaceTexture ?: return
        st.setDefaultBufferSize(previewSize.width, previewSize.height)
        try { previewSurface?.release() } catch (_: Exception) {}
        val ps = Surface(st)
        previewSurface = ps
        val yuvSurface = yuvReader?.surface ?: return
        val stillSurface = stillReader?.surface ?: return

        val builder = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
            addTarget(ps)
            addTarget(yuvSurface)
            set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
            set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
        }
        previewBuilder = builder

        device.createCaptureSession(
            listOf(ps, yuvSurface, stillSurface),
            object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(session: CameraCaptureSession) {
                    if (cameraClosing || cameraDevice == null) {
                        try { session.close() } catch (_: Exception) {}
                        return
                    }
                    captureSession = session
                    try { session.setRepeatingRequest(builder.build(), null, cameraHandler) } catch (_: Exception) {}
                }
                override fun onConfigureFailed(session: CameraCaptureSession) {}
            },
            cameraHandler,
        )
    }

    private fun closeCamera() {
        cameraClosing = true
        val h = cameraHandler
        val t = cameraThread
        val doClose = {
            try { captureSession?.close() } catch (_: Exception) {}
            captureSession = null
            try { cameraDevice?.close() } catch (_: Exception) {}
            cameraDevice = null
            try { previewSurface?.release() } catch (_: Exception) {}
            previewSurface = null
            try { yuvReader?.close() } catch (_: Exception) {}
            yuvReader = null
            try { stillReader?.close() } catch (_: Exception) {}
            stillReader = null
        }
        if (h != null && t != null && t.isAlive && Thread.currentThread() !== t) {
            val latch = CountDownLatch(1)
            h.post {
                try { doClose() } finally { latch.countDown() }
            }
            try { latch.await(800L, TimeUnit.MILLISECONDS) } catch (_: InterruptedException) {}
        } else {
            doClose()
        }
        t?.quitSafely()
        cameraThread = null
        cameraHandler = null
    }

    private fun analyzeYuvFrame(img: android.media.Image, nowMs: Long) {
        val yPlane = img.planes[0]
        val yBuf = yPlane.buffer
        val rowStride = yPlane.rowStride
        val srcW = img.width
        val srcH = img.height
        val dstW = 48
        val dstH = 64
        val gray = ByteArray(dstW * dstH)

        for (dy in 0 until dstH) {
            for (dx in 0 until dstW) {
                val sx: Int
                val sy: Int
                if (sensorOrientation == 90) {
                    sx = ((dy.toFloat() / dstH) * (srcW - 1)).toInt().coerceIn(0, srcW - 1)
                    sy = (((dstW - 1 - dx).toFloat() / dstW) * (srcH - 1)).toInt().coerceIn(0, srcH - 1)
                } else {
                    sx = ((dx.toFloat() / dstW) * (srcW - 1)).toInt().coerceIn(0, srcW - 1)
                    sy = ((dy.toFloat() / dstH) * (srcH - 1)).toInt().coerceIn(0, srcH - 1)
                }
                val pos = sy * rowStride + sx
                gray[dy * dstW + dx] = if (pos in 0 until yBuf.limit()) yBuf.get(pos) else 0
            }
        }

        val quad = ScanQuadDetector.detect(gray, dstW, dstH)
        latestQuad = quad
        val novelty = ScanQuadDetector.frameNovelty(lastShotGray, gray)
        val still = instGyroRadS < 0.45f

        val shouldShoot = !stillBusy.get() && synchronized(burstLock) { burst.onFrame(quad, novelty, still, nowMs) }
        if (shouldShoot) {
            lastShotGray = gray
            triggerStillCapture()
        }

        ui.post {
            overlayView.updateQuad(quad)
            hintView.text = quad.hint
            hintView.setTextColor(if (quad.good) 0xFFA8F0B8.toInt() else 0xFFFFB4A2.toInt())
        }
    }

    private fun triggerStillCapture() {
        val dev = cameraDevice ?: return
        val sess = captureSession ?: return
        val reader = stillReader ?: return
        if (!stillBusy.compareAndSet(false, true)) return
        try {
            val req = dev.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                addTarget(reader.surface)
                set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                set(CaptureRequest.JPEG_ORIENTATION, sensorOrientation)
            }
            sess.capture(req.build(), null, cameraHandler)
            vibrateTick()
        } catch (_: Exception) {
            stillBusy.set(false)
        }
    }

    private fun handleCapturedJpeg(rawBytes: ByteArray) {
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, bounds)
            val rawLong = maxOf(bounds.outWidth, bounds.outHeight)
            var sample = 1
            while (rawLong / sample > 3600) sample *= 2
            val rawDecoded = BitmapFactory.decodeByteArray(
                rawBytes,
                0,
                rawBytes.size,
                BitmapFactory.Options().apply { inSampleSize = sample },
            ) ?: return
            val exifOrient = try {
                ExifInterface(ByteArrayInputStream(rawBytes)).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL,
                )
            } catch (_: Throwable) { ExifInterface.ORIENTATION_NORMAL }
            val rotDeg = when (exifOrient) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
            val decoded = if (rotDeg != 0f) {
                val m = Matrix().apply { postRotate(rotDeg) }
                Bitmap.createBitmap(rawDecoded, 0, 0, rawDecoded.width, rawDecoded.height, m, true).also {
                    if (it !== rawDecoded) rawDecoded.recycle()
                }
            } else rawDecoded
            val maxSide = 1800
            val longEdge = maxOf(decoded.width, decoded.height)
            val scaled = if (longEdge > maxSide) {
                val ratio = maxSide.toFloat() / longEdge
                Bitmap.createScaledBitmap(decoded, (decoded.width * ratio).toInt().coerceAtLeast(1), (decoded.height * ratio).toInt().coerceAtLeast(1), true)
            } else decoded
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 85, out)
            if (out.size() > 750 * 1024) {
                out.reset()
                scaled.compress(Bitmap.CompressFormat.JPEG, 72, out)
            }
            val uploadBytes = out.toByteArray()
            val thumb = Bitmap.createScaledBitmap(scaled, 140, (140f * scaled.height / scaled.width).toInt().coerceAtLeast(100), true)
            if (scaled !== decoded) scaled.recycle()
            decoded.recycle()

            val targetIdx = retakePageIndex ?: nextPageIndex
            val corners = latestQuad?.takeIf { it.found && it.corners.size == 4 }?.corners ?: emptyList()
            val ok = PhoneService.sendScanPage(batchId, targetIdx, uploadBytes, corners, questId, askId)

            ui.post {
                if (isDestroyed || isFinishing) {
                    if (!thumb.isRecycled) thumb.recycle()
                    return@post
                }
                if (retakePageIndex != null) {
                    val existing = pages.firstOrNull { it.pageIndex == targetIdx }
                    if (existing != null) {
                        existing.localThumb?.let { if (!it.isRecycled) it.recycle() }
                        existing.enhancedThumb?.let { if (!it.isRecycled) it.recycle() }
                        existing.localThumb = thumb
                        existing.enhancedThumb = null
                        existing.status = if (ok) "pending" else "retake"
                        existing.issue = if (ok) "精修中…" else "未连上电脑"
                    }
                    retakePageIndex = null
                } else {
                    pages.add(PageThumb(targetIdx, thumb, null, if (ok) "pending" else "retake", if (ok) "精修中…" else "未连上电脑"))
                    nextPageIndex++
                }
                synchronized(burstLock) { burst.markCaptured(System.currentTimeMillis()) }
                renderThumbs()
                updateBurstLabel()
                if (!ok) Toast.makeText(this, "还没连上电脑，暂时无法后台精修", Toast.LENGTH_SHORT).show()
            }
        } catch (_: Throwable) {
        } finally {
            stillBusy.set(false)
        }
    }

    private fun syncFeedbackFromService() {
        if (PhoneService.scanVersion == lastScanVersion) return
        lastScanVersion = PhoneService.scanVersion
        var changed = false
        for (p in pages) {
            val fb = PhoneService.scanFeedbacks["$batchId:${p.pageIndex}"] ?: continue
            if (p.status != fb.status || p.issue != fb.issue || (p.enhancedThumb == null && fb.previewB64.isNotEmpty())) {
                p.status = fb.status
                p.issue = fb.issue
                if (fb.previewB64.isNotEmpty()) {
                    try {
                        val raw = Base64.decode(fb.previewB64, Base64.DEFAULT)
                        p.enhancedThumb = BitmapFactory.decodeByteArray(raw, 0, raw.size)
                    } catch (_: Exception) {}
                }
                changed = true
            }
        }
        if (changed) renderThumbs()
    }

    private fun renderThumbs() {
        thumbStrip.removeAllViews()
        val d = resources.displayMetrics.density
        if (pages.isEmpty()) {
            thumbStrip.addView(TextView(this).apply {
                text = "暂无已拍页面（对准纸张稳住自动拍，或点「拍一页」/ 按音量下键）"
                textSize = 12f
                setTextColor(0xFF9EA3B0.toInt())
                setPadding((8 * d).toInt(), 0, (8 * d).toInt(), 0)
            })
            return
        }
        for (p in pages) {
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding((5 * d).toInt(), (2 * d).toInt(), (5 * d).toInt(), (2 * d).toInt())
                setOnClickListener { showPageMenu(p) }
            }
            val img = ImageView(this).apply {
                setImageBitmap(p.enhancedThumb ?: p.localThumb)
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundColor(when (p.status) {
                    "ok" -> 0xFF2B6CB0.toInt()
                    "retake" -> 0xFFC53030.toInt()
                    else -> 0xFF4A5568.toInt()
                })
                setPadding(3, 3, 3, 3)
            }
            val badge = TextView(this).apply {
                text = when (p.status) {
                    "ok" -> "第${p.pageIndex}页 清晰"
                    "warn" -> "第${p.pageIndex}页 留意"
                    "retake" -> "第${p.pageIndex}页 重拍"
                    else -> "第${p.pageIndex}页 处理中"
                }
                textSize = 11f
                setTextColor(when (p.status) {
                    "ok" -> 0xFF9AE6B4.toInt()
                    "retake" -> 0xFFFEB2B2.toInt()
                    else -> Color.WHITE
                })
            }
            item.addView(img, LinearLayout.LayoutParams((62 * d).toInt(), (74 * d).toInt()))
            item.addView(badge)
            thumbStrip.addView(item)
        }
    }

    private fun showPageMenu(p: PageThumb) {
        try { activeDialog?.dismiss() } catch (_: Exception) {}
        activeDialog = AlertDialog.Builder(this)
            .setTitle("第 ${p.pageIndex} 页（${p.issue}）")
            .setItems(arrayOf("重拍这一页", "删除这一页")) { _, which ->
                if (which == 0) {
                    PhoneService.scanFeedbacks.remove("$batchId:${p.pageIndex}")
                    retakePageIndex = p.pageIndex
                    updateBurstLabel()
                    Toast.makeText(this, "已切到重拍第 ${p.pageIndex} 页，对准后按快门即可覆盖", Toast.LENGTH_SHORT).show()
                } else {
                    PhoneService.scanFeedbacks.remove("$batchId:${p.pageIndex}")
                    PhoneService.sendScanBatchAction(batchId, "delete_page", pageIndex = p.pageIndex)
                    pages.removeAll { it.pageIndex == p.pageIndex }
                    renderThumbs()
                    updateBurstLabel()
                }
            }
            .show()
    }

    private fun finalizeBatch() {
        if (pages.isEmpty()) {
            Toast.makeText(this, "还没拍任何页面", Toast.LENGTH_SHORT).show()
            return
        }
        synchronized(burstLock) { burst.stop() }
        val ok = PhoneService.sendScanBatchAction(batchId, "finalize", mergePdf = true, questId = questId, askId = askId)
        Toast.makeText(
            this,
            if (ok) "已通知电脑合并 ${pages.size} 页 PDF 并送入任务核验" else "未连上电脑，请稍后重试",
            Toast.LENGTH_LONG,
        ).show()
        if (ok) {
            PhoneService.scanFeedbacks.keys.removeAll { it.startsWith("$batchId:") }
            finish()
        }
    }

    private fun vibrateTick() {
        try {
            if (Build.VERSION.SDK_INT >= 31) {
                getSystemService(VibratorManager::class.java)?.defaultVibrator?.vibrate(VibrationEffect.createOneShot(25, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                (getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator)?.vibrate(25)
            }
        } catch (_: Exception) {}
    }

    private class QuadOverlayView(ctx: Context) : View(ctx) {
        private var quad: ScanQuadResult? = null
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 6f
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }

        fun updateQuad(q: ScanQuadResult) {
            quad = q
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val q = quad ?: return
            if (!q.found || q.corners.size != 4) return
            val w = width.toFloat()
            val h = height.toFloat()
            val path = Path().apply {
                moveTo(q.corners[0].x * w, q.corners[0].y * h)
                lineTo(q.corners[1].x * w, q.corners[1].y * h)
                lineTo(q.corners[2].x * w, q.corners[2].y * h)
                lineTo(q.corners[3].x * w, q.corners[3].y * h)
                close()
            }
            if (q.good) {
                strokePaint.color = 0xFF48BB78.toInt()
                fillPaint.color = 0x2648BB78
            } else {
                strokePaint.color = 0xFFF56565.toInt()
                fillPaint.color = 0x26F56565
            }
            canvas.drawPath(path, fillPaint)
            canvas.drawPath(path, strokePaint)
        }
    }
}
