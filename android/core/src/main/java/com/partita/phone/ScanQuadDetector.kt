package com.partita.phone

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class ScanCorner(val x: Float, val y: Float)

data class ScanQuadResult(
    val found: Boolean,
    val corners: List<ScanCorner>,
    val clippedEdges: List<String>,
    val sharpness: Float,
    val good: Boolean,
    val hint: String,
)

object ScanQuadDetector {
    private val EDGE_CN = mapOf(
        "top" to "上边缘",
        "right" to "右边缘",
        "bottom" to "下边缘",
        "left" to "左边缘",
    )

    fun detect(gray: ByteArray, width: Int, height: Int): ScanQuadResult {
        if (width < 12 || height < 12 || gray.size < width * height) {
            return ScanQuadResult(false, emptyList(), emptyList(), 0f, false, "等待取景画面…")
        }

        var gradSum = 0f
        var gradCount = 0
        val y0 = (height * 0.12f).toInt().coerceAtLeast(1)
        val y1 = (height * 0.88f).toInt().coerceAtMost(height - 2)
        val x0 = (width * 0.12f).toInt().coerceAtLeast(1)
        val x1 = (width * 0.88f).toInt().coerceAtMost(width - 2)
        for (y in y0..y1) {
            val row = y * width
            for (x in x0..x1) {
                val gx = abs((gray[row + x + 1].toInt() and 0xff) - (gray[row + x - 1].toInt() and 0xff))
                val gy = abs((gray[row + width + x].toInt() and 0xff) - (gray[row - width + x].toInt() and 0xff))
                gradSum += (gx + gy) * 0.5f
                gradCount++
            }
        }
        val sharpness = if (gradCount > 0) gradSum / gradCount else 0f

        val border = IntArray(width * 2 + height * 2)
        var bi = 0
        for (x in 0 until width) {
            border[bi++] = gray[x].toInt() and 0xff
            border[bi++] = gray[(height - 1) * width + x].toInt() and 0xff
        }
        for (y in 0 until height) {
            border[bi++] = gray[y * width].toInt() and 0xff
            border[bi++] = gray[y * width + (width - 1)].toInt() and 0xff
        }
        border.sort()
        val borderBase = border[(bi * 0.35f).toInt().coerceIn(0, bi - 1)]

        val center = ArrayList<Int>()
        for (y in (height * 0.25f).toInt() until (height * 0.75f).toInt()) {
            val row = y * width
            for (x in (width * 0.25f).toInt() until (width * 0.75f).toInt()) {
                center.add(gray[row + x].toInt() and 0xff)
            }
        }
        center.sort()
        val paperHigh = if (center.isNotEmpty()) center[(center.size * 0.75f).toInt().coerceIn(0, center.size - 1)] else 0

        if (paperHigh - borderBase < 22 || paperHigh < 105) {
            return ScanQuadResult(
                found = false,
                corners = emptyList(),
                clippedEdges = emptyList(),
                sharpness = sharpness,
                good = false,
                hint = "请将纸质材料置于较暗背景中央",
            )
        }

        val thr = borderBase + ((paperHigh - borderBase) * 0.48f).toInt()
        var minSum = Int.MAX_VALUE
        var maxSum = Int.MIN_VALUE
        var minDiff = Int.MAX_VALUE
        var maxDiff = Int.MIN_VALUE
        var tl: ScanCorner? = null
        var tr: ScanCorner? = null
        var br: ScanCorner? = null
        var bl: ScanCorner? = null
        var paperCount = 0
        var touchTop = 0
        var touchBottom = 0
        var touchLeft = 0
        var touchRight = 0

        val fw = (width - 1).toFloat()
        val fh = (height - 1).toFloat()

        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                val lum = gray[row + x].toInt() and 0xff
                if (lum >= thr) {
                    paperCount++
                    if (y <= 1) touchTop++
                    if (y >= height - 2) touchBottom++
                    if (x <= 1) touchLeft++
                    if (x >= width - 2) touchRight++
                    val s = x + y
                    val d = x - y
                    if (s < minSum) { minSum = s; tl = ScanCorner(x / fw, y / fh) }
                    if (s > maxSum) { maxSum = s; br = ScanCorner(x / fw, y / fh) }
                    if (d > maxDiff) { maxDiff = d; tr = ScanCorner(x / fw, y / fh) }
                    if (d < minDiff) { minDiff = d; bl = ScanCorner(x / fw, y / fh) }
                }
            }
        }

        val ratio = paperCount.toFloat() / (width * height).toFloat()
        if (ratio < 0.14f || tl == null || tr == null || br == null || bl == null) {
            return ScanQuadResult(false, emptyList(), emptyList(), sharpness, false, "纸张面积偏小，请靠近一些")
        }

        val clipped = mutableListOf<String>()
        if (touchTop.toFloat() / width >= 0.16f) clipped.add("top")
        if (touchRight.toFloat() / height >= 0.16f) clipped.add("right")
        if (touchBottom.toFloat() / width >= 0.16f) clipped.add("bottom")
        if (touchLeft.toFloat() / height >= 0.16f) clipped.add("left")

        val corners = listOf(tl, tr, br, bl)
        val isSharp = sharpness >= 6.5f
        val good = clipped.isEmpty() && isSharp
        val hint = when {
            clipped.isNotEmpty() -> "⚠ ${clipped.joinToString("、") { EDGE_CN[it] ?: it }}切角，请抬高手机"
            !isSharp -> "⚠ 画面略糊或文字对比低，请稳住手机"
            else -> "✓ 四边完整清晰，稳住自动拍"
        }
        return ScanQuadResult(
            found = true,
            corners = corners,
            clippedEdges = clipped,
            sharpness = sharpness,
            good = good,
            hint = hint,
        )
    }

    fun frameNovelty(prev: ByteArray?, curr: ByteArray): Float {
        if (prev == null || prev.size != curr.size || curr.isEmpty()) return 1f
        var diff = 0L
        for (i in curr.indices) {
            diff += abs((curr[i].toInt() and 0xff) - (prev[i].toInt() and 0xff))
        }
        return min(1f, max(0f, diff.toFloat() / (curr.size * 255f)))
    }
}

class ScanBurstMachine(
    val windowMs: Long = 90_000L,
    val cooldownMs: Long = 1_500L,
    val settleMs: Long = 600L,
    val flipNoveltyThreshold: Float = 0.08f,
) {
    var active: Boolean = false
        private set
    var batchId: String = ""
        private set
    var capturedCount: Int = 0
        private set

    private var lastActivityAt: Long = 0L
    private var lastShotAt: Long = 0L
    private var sawFlipSinceLastShot: Boolean = true
    private var goodStillSinceAt: Long = 0L

    fun start(batchId: String, nowMs: Long) {
        this.active = true
        this.batchId = batchId
        this.capturedCount = 0
        this.lastActivityAt = nowMs
        this.lastShotAt = 0L
        this.sawFlipSinceLastShot = true
        this.goodStillSinceAt = 0L
    }

    fun stop() {
        active = false
        goodStillSinceAt = 0L
    }

    fun remainingSec(nowMs: Long): Int {
        if (!active) return 0
        val left = windowMs - (nowMs - lastActivityAt)
        return ((left + 999L) / 1000L).toInt().coerceAtLeast(0)
    }

    fun markCaptured(nowMs: Long) {
        capturedCount++
        lastActivityAt = nowMs
        lastShotAt = nowMs
        sawFlipSinceLastShot = false
        goodStillSinceAt = 0L
    }

    fun onFrame(quad: ScanQuadResult, noveltySinceLastShot: Float, still: Boolean, nowMs: Long): Boolean {
        if (!active) return false
        if (nowMs - lastActivityAt >= windowMs) {
            stop()
            return false
        }
        if (!sawFlipSinceLastShot && noveltySinceLastShot >= flipNoveltyThreshold) {
            sawFlipSinceLastShot = true
        }
        if (!sawFlipSinceLastShot || !quad.good || !still) {
            goodStillSinceAt = 0L
            return false
        }
        if (lastShotAt > 0L && nowMs - lastShotAt < cooldownMs) {
            return false
        }
        if (goodStillSinceAt == 0L) {
            goodStillSinceAt = nowMs
            return false
        }
        if (nowMs - goodStillSinceAt >= settleMs) {
            markCaptured(nowMs)
            return true
        }
        return false
    }
}
