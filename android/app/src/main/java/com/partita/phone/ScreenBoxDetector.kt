package com.partita.phone

import android.graphics.PointF
import android.graphics.RectF
import android.media.Image
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

internal class AutoScreenTracker {
    companion object {
        private const val DW = 120
        private const val DH = 90
        private const val DEADZONE = 0.008f
        private const val EMA_ALPHA = 0.36f
        private const val HOLD_STILL_MS = 1800L
        private const val HOLD_PANNED_MS = 300L
        private const val SWITCH_CONFIRM_FRAMES = 5
    }

    data class TrackOutput(
        val box: RectF?,
        val kind: String,
        val holding: Boolean,
        val detected: Boolean,
    )

    private val luma = ByteArray(DW * DH)
    private val chromaU = ByteArray(DW * DH)
    private val mask = ByteArray(DW * DH)
    private val txtEdge = ByteArray(DW * DH)
    private val hist = IntArray(256)
    private val visited = BooleanArray(DW * DH)
    private val bfsQ = IntArray(DW * DH)

    private var smoothed: RectF? = null
    private var smoothedKind: String = ""
    private var smoothedScore: Float = 0f
    private var lastSeenAt: Long = 0L
    private var pendingSwitch: RectF? = null
    private var pendingSwitchCount: Int = 0

    fun reset() {
        smoothed = null
        smoothedKind = ""
        smoothedScore = 0f
        lastSeenAt = 0L
        pendingSwitch = null
        pendingSwitchCount = 0
    }

    fun update(image: Image, hintSensor: PointF?, nowMs: Long, pannedAway: Boolean = false): TrackOutput {
        downsampleYU(image)
        val raw = detectBest(hintSensor, smoothed)
        if (raw == null) {
            pendingSwitch = null
            pendingSwitchCount = 0
            val cur = smoothed
            val holdLimit = if (pannedAway) HOLD_PANNED_MS else HOLD_STILL_MS
            return if (cur != null && nowMs - lastSeenAt <= holdLimit) {
                TrackOutput(RectF(cur), smoothedKind, holding = true, detected = false)
            } else {
                smoothed = null
                smoothedKind = ""
                smoothedScore = 0f
                TrackOutput(null, "", holding = false, detected = false)
            }
        }

        lastSeenAt = nowMs
        val candRect = raw.rect
        val cur = smoothed
        if (cur == null) {
            if (hintSensor != null || (pendingSwitch != null && iou(pendingSwitch!!, candRect) >= 0.42f)) {
                smoothed = RectF(candRect)
                smoothedKind = raw.kind
                smoothedScore = raw.score
                pendingSwitch = null
                pendingSwitchCount = 0
                return TrackOutput(RectF(candRect), raw.kind, holding = false, detected = true)
            } else {
                pendingSwitch = RectF(candRect)
                pendingSwitchCount = 1
                return TrackOutput(null, "", holding = false, detected = false)
            }
        }

        val overlap = iou(cur, candRect)
        val centerDist = hypotF(cur.centerX() - candRect.centerX(), cur.centerY() - candRect.centerY())
        if (overlap >= 0.25f || centerDist < 0.18f) {
            pendingSwitch = null
            pendingSwitchCount = 0
            val maxEdgeMove = maxOf(
                abs(cur.left - candRect.left),
                abs(cur.top - candRect.top),
                abs(cur.right - candRect.right),
                abs(cur.bottom - candRect.bottom),
            )
            if (maxEdgeMove >= DEADZONE) {
                val alpha = if (maxEdgeMove > 0.08f) 0.52f else EMA_ALPHA
                cur.left = cur.left * (1f - alpha) + candRect.left * alpha
                cur.top = cur.top * (1f - alpha) + candRect.top * alpha
                cur.right = cur.right * (1f - alpha) + candRect.right * alpha
                cur.bottom = cur.bottom * (1f - alpha) + candRect.bottom * alpha
            }
            smoothedKind = raw.kind
            smoothedScore = smoothedScore * 0.7f + raw.score * 0.3f
            return TrackOutput(RectF(cur), smoothedKind, holding = false, detected = true)
        }

        val needFrames = if (hintSensor != null) 1 else SWITCH_CONFIRM_FRAMES
        if (pendingSwitch != null && iou(pendingSwitch!!, candRect) >= 0.42f) {
            pendingSwitchCount++
            if (pendingSwitchCount >= needFrames) {
                smoothed = RectF(candRect)
                smoothedKind = raw.kind
                smoothedScore = raw.score
                pendingSwitch = null
                pendingSwitchCount = 0
                return TrackOutput(RectF(candRect), raw.kind, holding = false, detected = true)
            }
        } else {
            pendingSwitch = RectF(candRect)
            pendingSwitchCount = 1
            if (needFrames == 1) {
                smoothed = RectF(candRect)
                smoothedKind = raw.kind
                smoothedScore = raw.score
                pendingSwitch = null
                pendingSwitchCount = 0
                return TrackOutput(RectF(candRect), raw.kind, holding = false, detected = true)
            }
        }
        return TrackOutput(RectF(cur), smoothedKind, holding = false, detected = true)
    }

    private fun downsampleYU(image: Image) {
        val yPlane = image.planes[0]
        val yBuf = yPlane.buffer
        val yLimit = yBuf.limit()
        val yRowStride = yPlane.rowStride
        val yPixelStride = yPlane.pixelStride

        val uPlane = image.planes[1]
        val uBuf = uPlane.buffer
        val uLimit = uBuf.limit()
        val uRowStride = uPlane.rowStride
        val uPixelStride = uPlane.pixelStride

        val w = image.width
        val h = image.height
        val uvW = (w / 2).coerceAtLeast(1)
        val uvH = (h / 2).coerceAtLeast(1)

        var idx = 0
        for (r in 0 until DH) {
            val y = (r * h) / DH
            val yRowBase = y * yRowStride
            val uy = ((y / 2).coerceIn(0, uvH - 1)) * uRowStride
            for (c in 0 until DW) {
                val x = (c * w) / DW
                val yPos = yRowBase + x * yPixelStride
                val uPos = uy + ((x / 2).coerceIn(0, uvW - 1)) * uPixelStride
                luma[idx] = if (yPos in 0 until yLimit) yBuf.get(yPos) else 0
                chromaU[idx] = if (uPos in 0 until uLimit) uBuf.get(uPos) else 128.toByte()
                idx++
            }
        }
    }

    private data class CompBox(var minX: Int, var maxX: Int, var minY: Int, var maxY: Int, var cnt: Int)
    private data class Candidate(val rect: RectF, val score: Float, val kind: String)

    private fun computeOtsuThreshold(total: Int): Int {
        var sum = 0.0
        for (t in 0 until 256) sum += t.toDouble() * hist[t]
        var sumB = 0.0
        var wB = 0
        var maxVar = -1.0
        var bestT = 120
        for (t in 0 until 256) {
            wB += hist[t]
            if (wB == 0) continue
            val wF = total - wB
            if (wF == 0) break
            sumB += t.toDouble() * hist[t]
            val mB = sumB / wB
            val mF = (sum - sumB) / wF
            val diff = mB - mF
            val between = wB.toDouble() * wF.toDouble() * diff * diff
            if (between > maxVar) {
                maxVar = between
                bestT = t
            }
        }
        return bestT
    }

    private fun detectBest(hint: PointF?, prev: RectF?): Candidate? {
        val n = DW * DH
        hist.fill(0)
        txtEdge.fill(0)

        for (i in 0 until n) {
            hist[luma[i].toInt() and 0xFF]++
        }
        val otsu = computeOtsuThreshold(n)
        val brightThr = (otsu * 0.85f).toInt().coerceIn(85, 168)

        for (i in 0 until n) {
            val y = luma[i].toInt() and 0xFF
            val u = chromaU[i].toInt() and 0xFF
            mask[i] = if ((y >= brightThr && u >= 122) || (u >= 133 && y >= 28)) 1 else 0
        }

        for (r in 1 until DH - 1) {
            val rowOff = r * DW
            for (c in 1 until DW - 1) {
                val idx = rowOff + c
                val dx = abs((luma[idx + 1].toInt() and 0xFF) - (luma[idx - 1].toInt() and 0xFF))
                val dy = abs((luma[idx + DW].toInt() and 0xFF) - (luma[idx - DW].toInt() and 0xFF))
                if (dx + dy >= 22) txtEdge[idx] = 1
            }
        }

        visited.fill(false)
        val comps = ArrayList<CompBox>(16)
        for (r in 1 until DH - 1) {
            for (c in 1 until DW - 1) {
                val start = r * DW + c
                if (visited[start] || mask[start].toInt() == 0) continue
                var head = 0
                var tail = 0
                bfsQ[tail++] = start
                visited[start] = true
                var minX = c
                var maxX = c
                var minY = r
                var maxY = r
                var cnt = 0
                while (head < tail) {
                    val cur = bfsQ[head++]
                    cnt++
                    val cr = cur / DW
                    val cc = cur % DW
                    if (cc < minX) minX = cc
                    if (cc > maxX) maxX = cc
                    if (cr < minY) minY = cr
                    if (cr > maxY) maxY = cr

                    fun tryPush(pr: Int, pc: Int) {
                        if (pr !in 1 until DH - 1 || pc !in 1 until DW - 1) return
                        val p = pr * DW + pc
                        if (!visited[p] && mask[p].toInt() != 0) {
                            visited[p] = true
                            bfsQ[tail++] = p
                        }
                    }

                    fun tryBridge(mr: Int, mc: Int, pr: Int, pc: Int) {
                        if (pr !in 1 until DH - 1 || pc !in 1 until DW - 1) return
                        if ((luma[mr * DW + mc].toInt() and 0xFF) < 48) return
                        val p = pr * DW + pc
                        if (!visited[p] && mask[p].toInt() != 0) {
                            visited[p] = true
                            bfsQ[tail++] = p
                        }
                    }

                    tryPush(cr - 1, cc); tryPush(cr + 1, cc); tryPush(cr, cc - 1); tryPush(cr, cc + 1)
                    tryBridge(cr - 1, cc, cr - 2, cc); tryBridge(cr + 1, cc, cr + 2, cc)
                    tryBridge(cr, cc - 1, cr, cc - 2); tryBridge(cr, cc + 1, cr, cc + 2)
                }
                val bw = maxX - minX + 1
                val bh = maxY - minY + 1
                if (cnt >= 36 && bw >= 6 && bh >= 6) {
                    comps.add(CompBox(minX, maxX, minY, maxY, cnt))
                }
            }
        }

        var merged = true
        while (merged && comps.size > 1) {
            merged = false
            outer@ for (i in 0 until comps.size) {
                for (j in i + 1 until comps.size) {
                    val a = comps[i]
                    val b = comps[j]
                    val aw = a.maxX - a.minX + 1
                    val ah = a.maxY - a.minY + 1
                    val bw = b.maxX - b.minX + 1
                    val bh = b.maxY - b.minY + 1
                    val xOv = max(0, min(a.maxX, b.maxX) - max(a.minX, b.minX) + 1)
                    val yOv = max(0, min(a.maxY, b.maxY) - max(a.minY, b.minY) + 1)
                    val xGap = max(0, max(a.minX, b.minX) - min(a.maxX, b.maxX) - 1)
                    val yGap = max(0, max(a.minY, b.minY) - min(a.maxY, b.maxY) - 1)

                    val alignedV = xOv >= (0.65f * min(aw, bw)) && yGap <= 11 &&
                        abs(a.minX - b.minX) <= 7 && abs(a.maxX - b.maxX) <= 7
                    val alignedH = yOv >= (0.65f * min(ah, bh)) && xGap <= 11 &&
                        abs(a.minY - b.minY) <= 7 && abs(a.maxY - b.maxY) <= 7
                    if (!alignedV && !alignedH) continue

                    var seamDark = false
                    if (alignedV && yGap > 3) {
                        val sy1 = min(a.maxY, b.maxY) + 1
                        val sy2 = max(a.minY, b.minY)
                        val sx1 = max(a.minX, b.minX)
                        val sx2 = min(a.maxX, b.maxX)
                        var ss = 0L
                        var sn = 0
                        for (rr in sy1 until sy2) {
                            val ro = rr * DW
                            for (cc in sx1..sx2) {
                                ss += (luma[ro + cc].toInt() and 0xFF)
                                sn++
                            }
                        }
                        if (sn > 0 && ss.toFloat() / sn < 36f) seamDark = true
                    } else if (alignedH && xGap > 3) {
                        val sx1 = min(a.maxX, b.maxX) + 1
                        val sx2 = max(a.minX, b.minX)
                        val sy1 = max(a.minY, b.minY)
                        val sy2 = min(a.maxY, b.maxY)
                        var ss = 0L
                        var sn = 0
                        for (rr in sy1..sy2) {
                            val ro = rr * DW
                            for (cc in sx1 until sx2) {
                                ss += (luma[ro + cc].toInt() and 0xFF)
                                sn++
                            }
                        }
                        if (sn > 0 && ss.toFloat() / sn < 36f) seamDark = true
                    }
                    if (seamDark) continue

                    val uMinX = min(a.minX, b.minX)
                    val uMaxX = max(a.maxX, b.maxX)
                    val uMinY = min(a.minY, b.minY)
                    val uMaxY = max(a.maxY, b.maxY)
                    val uw = uMaxX - uMinX + 1
                    val uh = uMaxY - uMinY + 1
                    if (max(uw.toFloat() / uh, uh.toFloat() / uw) <= 2.4f && (uw * uh).toFloat() / n <= 0.88f) {
                        a.minX = uMinX
                        a.maxX = uMaxX
                        a.minY = uMinY
                        a.maxY = uMaxY
                        a.cnt += b.cnt
                        comps.removeAt(j)
                        merged = true
                        break@outer
                    }
                }
            }
        }

        var best: Candidate? = null

        fun consider(rect: RectF, baseScore: Float, kind: String) {
            var s = baseScore
            if (hint != null) {
                if (rect.contains(hint.x, hint.y)) {
                    s += 3.0f
                } else {
                    val d = hypotF(rect.centerX() - hint.x, rect.centerY() - hint.y)
                    s += 1.6f / (1f + 6f * d) - 1.0f * d
                }
            }
            if (prev != null) {
                val ov = iou(rect, prev)
                if (ov >= 0.25f) s += 2.6f * ov + 0.8f
            }
            if (best == null || s > best!!.score) {
                best = Candidate(rect, s, kind)
            }
        }

        for (comp in comps) {
            expandColoredHeaders(comp)

            val bw = comp.maxX - comp.minX + 1
            val bh = comp.maxY - comp.minY + 1
            val area = bw * bh
            val areaFrac = area.toFloat() / n
            if (areaFrac < 0.055f || areaFrac > 0.88f || bw < 16 || bh < 14) continue
            val aspect = max(bw.toFloat() / bh, bh.toFloat() / bw)
            if (aspect > 2.38f) continue

            var inMask = 0
            var inY = 0L
            var inU = 0L
            for (rr in comp.minY..comp.maxY) {
                val ro = rr * DW
                for (cc in comp.minX..comp.maxX) {
                    val i = ro + cc
                    if (mask[i].toInt() != 0) inMask++
                    inY += (luma[i].toInt() and 0xFF)
                    inU += (chromaU[i].toInt() and 0xFF)
                }
            }
            val fill = inMask.toFloat() / area
            if (fill < 0.56f) continue
            val meanInY = inY.toFloat() / area
            val meanInU = inU.toFloat() / area

            val ix1 = (comp.minX + 3).coerceAtMost(comp.maxX)
            val ix2 = (comp.maxX - 3).coerceAtLeast(ix1)
            val iy1 = (comp.minY + 3).coerceAtMost(comp.maxY)
            val iy2 = (comp.maxY - 3).coerceAtLeast(iy1)
            var inTxt = 0
            val innerArea = ((ix2 - ix1 + 1) * (iy2 - iy1 + 1)).coerceAtLeast(1)
            for (rr in iy1..iy2) {
                val ro = rr * DW
                for (cc in ix1..ix2) {
                    inTxt += txtEdge[ro + cc].toInt()
                }
            }
            val innerTxtDen = inTxt.toFloat() / innerArea

            val ox1 = (comp.minX - 5).coerceAtLeast(0)
            val oy1 = (comp.minY - 5).coerceAtLeast(0)
            val ox2 = (comp.maxX + 6).coerceAtMost(DW)
            val oy2 = (comp.maxY + 6).coerceAtMost(DH)
            var outY = 0L
            var outU = 0L
            var outN = 0
            for (rr in oy1 until oy2) {
                val ro = rr * DW
                for (cc in ox1 until ox2) {
                    if (rr in comp.minY..comp.maxY && cc in comp.minX..comp.maxX) continue
                    val i = ro + cc
                    outY += (luma[i].toInt() and 0xFF)
                    outU += (chromaU[i].toInt() and 0xFF)
                    outN++
                }
            }
            val meanOutY = if (outN > 0) outY.toFloat() / outN else 0f
            val meanOutU = if (outN > 0) outU.toFloat() / outN else 128f
            val dY = (meanInY - meanOutY) / 255f
            val dU = (meanInU - meanOutU) / 40f

            val okBright = dY >= 0.24f && meanInY >= 125f && meanInU >= 122.5f && fill >= 0.66f && innerTxtDen >= 0.035f
            val okCool = dU >= 0.14f && meanInU >= 133f && fill >= 0.56f && innerTxtDen >= 0.025f
            if (!okBright && !okCool) continue

            val edgeTouch = comp.minX <= 2 || comp.maxX >= DW - 3 || comp.minY <= 2 || comp.maxY >= DH - 3
            val cx = (comp.minX + comp.maxX) * 0.5f / DW
            val cy = (comp.minY + comp.maxY) * 0.5f / DH
            val distCenter = hypotF(cx - 0.5f, cy - 0.5f)
            val score = 2.6f +
                fill * 2.5f +
                max(dY * 3.0f, min(1.5f, dU) * 2.2f) +
                min(0.30f, innerTxtDen) * 2.8f +
                min(0.45f, sqrt(areaFrac)) * 1.5f -
                distCenter * 0.7f -
                (if (edgeTouch) 0.5f else 0f)

            val padX = (bw * 0.04f) / DW
            val padY = (bh * 0.04f) / DH
            val rect = RectF(
                (comp.minX.toFloat() / DW - padX).coerceIn(0.01f, 0.95f),
                (comp.minY.toFloat() / DH - padY).coerceIn(0.01f, 0.95f),
                ((comp.maxX + 1).toFloat() / DW + padX).coerceIn(0.05f, 0.99f),
                ((comp.maxY + 1).toFloat() / DH + padY).coerceIn(0.05f, 0.99f),
            )
            consider(rect, score, if (okBright) "PPT屏幕" else "电子屏幕")
        }

        return best
    }

    private fun expandColoredHeaders(c: CompBox) {
        val maxStepX = ((c.maxX - c.minX + 1) * 0.18f).toInt().coerceIn(2, 10)
        val maxStepY = ((c.maxY - c.minY + 1) * 0.18f).toInt().coerceIn(2, 10)

        fun colMeanY(col: Int, y1: Int, y2: Int): Float {
            if (col !in 0 until DW || y2 < y1) return 0f
            var s = 0L
            for (r in y1..y2) s += (luma[r * DW + col].toInt() and 0xFF)
            return s.toFloat() / (y2 - y1 + 1)
        }

        fun rowMeanY(row: Int, x1: Int, x2: Int): Float {
            if (row !in 0 until DH || x2 < x1) return 0f
            var s = 0L
            val ro = row * DW
            for (x in x1..x2) s += (luma[ro + x].toInt() and 0xFF)
            return s.toFloat() / (x2 - x1 + 1)
        }

        var s = 0
        while (s < maxStepX && c.minX > 2) {
            val m = colMeanY(c.minX - 1, c.minY, c.maxY)
            val far = colMeanY((c.minX - 5).coerceAtLeast(0), c.minY, c.maxY)
            if (m >= 62f && (m - far >= 24f || m >= 95f)) { c.minX--; s++ } else break
        }
        s = 0
        while (s < maxStepX && c.maxX < DW - 3) {
            val m = colMeanY(c.maxX + 1, c.minY, c.maxY)
            val far = colMeanY((c.maxX + 5).coerceAtMost(DW - 1), c.minY, c.maxY)
            if (m >= 62f && (m - far >= 24f || m >= 95f)) { c.maxX++; s++ } else break
        }
        s = 0
        while (s < maxStepY && c.minY > 2) {
            val m = rowMeanY(c.minY - 1, c.minX, c.maxX)
            val far = rowMeanY((c.minY - 5).coerceAtLeast(0), c.minX, c.maxX)
            if (m >= 62f && (m - far >= 24f || m >= 95f)) { c.minY--; s++ } else break
        }
        s = 0
        while (s < maxStepY && c.maxY < DH - 3) {
            val m = rowMeanY(c.maxY + 1, c.minX, c.maxX)
            val far = rowMeanY((c.maxY + 5).coerceAtMost(DH - 1), c.minX, c.maxX)
            if (m >= 62f && (m - far >= 24f || m >= 95f)) { c.maxY++; s++ } else break
        }
    }

    private fun iou(a: RectF, b: RectF): Float {
        val il = max(a.left, b.left)
        val it = max(a.top, b.top)
        val ir = min(a.right, b.right)
        val ib = min(a.bottom, b.bottom)
        if (ir <= il || ib <= it) return 0f
        val inter = (ir - il) * (ib - it)
        val union = a.width() * a.height() + b.width() * b.height() - inter
        return if (union <= 1e-6f) 0f else inter / union
    }

    private fun hypotF(dx: Float, dy: Float): Float = sqrt(dx * dx + dy * dy)
}
