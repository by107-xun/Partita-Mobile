package com.partita.phone

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.util.Log
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow

object RawHdrPlusEngine {

    class RawFrame(
        val width: Int,
        val height: Int,
        val pixels: ShortArray,
    )

    private val srgbLut: IntArray = IntArray(4096) { i ->
        val x = i / 4095.0
        val srgb = if (x <= 0.0031308) 12.92 * x else 1.055 * x.pow(1.0 / 2.4) - 0.055
        (srgb * 255.0 + 0.5).toInt().coerceIn(0, 255)
    }

    fun developMultiFrameRaw(
        frames: List<RawFrame>,
        chars: CameraCharacteristics,
        result: TotalCaptureResult?,
        viewW: Int,
        viewH: Int,
        sensorOrientation: Int,
        displayDeg: Int,
        useFrontCamera: Boolean,
        maxLongSide: Int = 4096,
    ): Bitmap? {
        if (frames.isEmpty()) return null
        val base = frames[0]
        val rawW = base.width
        val rawH = base.height
        if (rawW < 64 || rawH < 64) return null

        val cfa = chars.get(CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT)
            ?: CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGGB
        val whiteLevel = (chars.get(CameraCharacteristics.SENSOR_INFO_WHITE_LEVEL) ?: 1023).coerceAtLeast(255).toFloat()

        val bl = FloatArray(4) { 64f }
        val dynBl = result?.get(CaptureResult.SENSOR_DYNAMIC_BLACK_LEVEL)
        if (dynBl != null && dynBl.size >= 4) {
            for (i in 0..3) bl[i] = dynBl[i]
        } else {
            val pat = chars.get(CameraCharacteristics.SENSOR_BLACK_LEVEL_PATTERN)
            if (pat != null) {
                for (i in 0..3) bl[i] = pat.getOffsetForIndex(i % 2, i / 2).toFloat()
            }
        }
        val avgBl = (bl[0] + bl[1] + bl[2] + bl[3]) * 0.25f

        val rotDeg = if (useFrontCamera) {
            (sensorOrientation + displayDeg) % 360
        } else {
            (sensorOrientation - displayDeg + 360) % 360
        }
        val swapsAxes = (rotDeg % 180) == 90
        val screenRatio = viewW.toFloat() / viewH.coerceAtLeast(1).toFloat()
        val sensorViewRatio = if (swapsAxes) 1f / screenRatio else screenRatio
        val rawRatio = rawW.toFloat() / rawH.toFloat()
        val cropWUnaligned: Int
        val cropHUnaligned: Int
        if (rawRatio > sensorViewRatio) {
            cropHUnaligned = rawH
            cropWUnaligned = (rawH * sensorViewRatio).toInt().coerceIn(64, rawW)
        } else {
            cropWUnaligned = rawW
            cropHUnaligned = (rawW / sensorViewRatio).toInt().coerceIn(64, rawH)
        }
        val roiW = (cropWUnaligned and 0xFFFFFFFE.toInt()).coerceIn(64, rawW)
        val roiH = (cropHUnaligned and 0xFFFFFFFE.toInt()).coerceIn(64, rawH)
        val roiX0 = (((rawW - roiW) / 2) and 0xFFFFFFFE.toInt()).coerceIn(0, rawW - roiW)
        val roiY0 = (((rawH - roiH) / 2) and 0xFFFFFFFE.toInt()).coerceIn(0, rawH - roiH)

        val mergedRoi: FloatArray = if (frames.size >= 2) {
            mergeBayerFramesLinearRoi(frames, avgBl, roiX0, roiY0, roiW, roiH)
        } else {
            FloatArray(roiW * roiH).also { arr ->
                val bPx = base.pixels
                for (y in 0 until roiH) {
                    val srcOff = (roiY0 + y) * rawW + roiX0
                    val dstOff = y * roiW
                    for (x in 0 until roiW) arr[dstOff + x] = (bPx[srcOff + x].toInt() and 0xFFFF).toFloat()
                }
            }
        }

        val neutralPt = result?.get(CaptureResult.SENSOR_NEUTRAL_COLOR_POINT)
        val gainsVec = result?.get(CaptureResult.COLOR_CORRECTION_GAINS)
        val gainR: Float
        val gainGe: Float
        val gainGo: Float
        val gainB: Float
        if (neutralPt != null && neutralPt.size >= 3) {
            val rn = neutralPt[0].toFloat().coerceIn(0.15f, 2.0f)
            val gn = neutralPt[1].toFloat().coerceIn(0.15f, 2.0f)
            val bn = neutralPt[2].toFloat().coerceIn(0.15f, 2.0f)
            gainR = (gn / rn).coerceIn(0.6f, 4.5f)
            gainGe = 1.0f
            gainGo = 1.0f
            gainB = (gn / bn).coerceIn(0.6f, 4.5f)
        } else if (gainsVec != null) {
            val gRef = ((gainsVec.greenEven + gainsVec.greenOdd) * 0.5f).coerceAtLeast(0.1f)
            gainR = (gainsVec.red / gRef).coerceIn(0.6f, 4.5f)
            gainGe = (gainsVec.greenEven / gRef).coerceIn(0.8f, 1.3f)
            gainGo = (gainsVec.greenOdd / gRef).coerceIn(0.8f, 1.3f)
            gainB = (gainsVec.blue / gRef).coerceIn(0.6f, 4.5f)
        } else {
            gainR = 1.85f; gainGe = 1.0f; gainGo = 1.0f; gainB = 1.55f
        }

        val fm1 = chars.get(CameraCharacteristics.SENSOR_FORWARD_MATRIX1)
        val ccm = result?.get(CaptureResult.COLOR_CORRECTION_TRANSFORM)
        var m00: Float; var m01: Float; var m02: Float
        var m10: Float; var m11: Float; var m12: Float
        var m20: Float; var m21: Float; var m22: Float
        val fmYRowSum = if (fm1 != null) {
            fm1.getElement(0, 1).toFloat() + fm1.getElement(1, 1).toFloat() + fm1.getElement(2, 1).toFloat()
        } else 0f
        if (fm1 != null && fmYRowSum in 0.70f..1.30f) {
            val f00 = fm1.getElement(0, 0).toFloat(); val f01 = fm1.getElement(1, 0).toFloat(); val f02 = fm1.getElement(2, 0).toFloat()
            val f10 = fm1.getElement(0, 1).toFloat(); val f11 = fm1.getElement(1, 1).toFloat(); val f12 = fm1.getElement(2, 1).toFloat()
            val f20 = fm1.getElement(0, 2).toFloat(); val f21 = fm1.getElement(1, 2).toFloat(); val f22 = fm1.getElement(2, 2).toFloat()
            m00 = 3.1338561f * f00 - 1.6168667f * f10 - 0.4906146f * f20
            m01 = 3.1338561f * f01 - 1.6168667f * f11 - 0.4906146f * f21
            m02 = 3.1338561f * f02 - 1.6168667f * f12 - 0.4906146f * f22
            m10 = -0.9787684f * f00 + 1.9161415f * f10 + 0.0334540f * f20
            m11 = -0.9787684f * f01 + 1.9161415f * f11 + 0.0334540f * f21
            m12 = -0.9787684f * f02 + 1.9161415f * f12 + 0.0334540f * f22
            m20 = 0.0719453f * f00 - 0.2289914f * f10 + 1.4052427f * f20
            m21 = 0.0719453f * f01 - 0.2289914f * f11 + 1.4052427f * f21
            m22 = 0.0719453f * f02 - 0.2289914f * f12 + 1.4052427f * f22
        } else {
            val ccmDiagAvg = if (ccm != null) {
                (ccm.getElement(0, 0).toFloat() + ccm.getElement(1, 1).toFloat() + ccm.getElement(2, 2).toFloat()) / 3f
            } else 0f
            if (ccm != null && ccmDiagAvg >= 1.08f) {
                m00 = ccm.getElement(0, 0).toFloat(); m01 = ccm.getElement(1, 0).toFloat(); m02 = ccm.getElement(2, 0).toFloat()
                m10 = ccm.getElement(0, 1).toFloat(); m11 = ccm.getElement(1, 1).toFloat(); m12 = ccm.getElement(2, 1).toFloat()
                m20 = ccm.getElement(0, 2).toFloat(); m21 = ccm.getElement(1, 2).toFloat(); m22 = ccm.getElement(2, 2).toFloat()
            } else {
                m00 = 1.45f; m01 = -0.35f; m02 = -0.10f
                m10 = -0.22f; m11 = 1.38f; m12 = -0.16f
                m20 = -0.08f; m21 = -0.52f; m22 = 1.60f
            }
        }
        val s0 = (m00 + m01 + m02).takeIf { abs(it) > 0.2f } ?: 1f
        val s1 = (m10 + m11 + m12).takeIf { abs(it) > 0.2f } ?: 1f
        val s2 = (m20 + m21 + m22).takeIf { abs(it) > 0.2f } ?: 1f
        m00 /= s0; m01 /= s0; m02 /= s0
        m10 /= s1; m11 /= s1; m12 /= s1
        m20 /= s2; m21 /= s2; m22 /= s2
        Log.i("RawHdrPlus", "WB gains=($gainR, $gainGe, $gainB) neutral=${neutralPt != null} fm1=${fmYRowSum in 0.70f..1.30f}")

        val lscMap = result?.get(CaptureResult.STATISTICS_LENS_SHADING_CORRECTION_MAP)
        val lscCols = lscMap?.columnCount ?: 0
        val lscRows = lscMap?.rowCount ?: 0
        val lscData: FloatArray? = if (lscMap != null && lscCols >= 2 && lscRows >= 2) {
            FloatArray(lscCols * lscRows * 4).also { lscMap.copyGainFactors(it, 0) }
        } else null

        val cfaMap = when (cfa) {
            CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGGB -> intArrayOf(0, 1, 2, 3)
            CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_GRBG -> intArrayOf(1, 0, 3, 2)
            CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_GBRG -> intArrayOf(2, 3, 0, 1)
            CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_BGGR -> intArrayOf(3, 2, 1, 0)
            else -> intArrayOf(0, 1, 2, 3)
        }
        val chGains = floatArrayOf(gainR, gainGe, gainGo, gainB)
        val grid = FloatArray(roiW * roiH)
        val satThresh = whiteLevel - 8f
        val invRawW = 1f / (rawW - 1).coerceAtLeast(1)
        val invRawH = 1f / (rawH - 1).coerceAtLeast(1)

        val lumaSamples = FloatArray(((roiH / 12) + 2) * ((roiW / 12) + 2))
        var sampleCnt = 0

        for (y in 0 until roiH) {
            val sy = roiY0 + y
            val dstRowOff = y * roiW
            val pyBit = (y and 1) shl 1

            val vLsc = if (lscData != null) (sy * invRawH * (lscRows - 1)).coerceIn(0f, (lscRows - 1.0001f)) else 0f
            val ly0 = vLsc.toInt()
            val ly1 = (ly0 + 1).coerceAtMost((lscRows - 1).coerceAtLeast(0))
            val fy = vLsc - ly0
            val row0Off = ly0 * lscCols * 4
            val row1Off = ly1 * lscCols * 4
            val doSampleRow = (y % 12) == 0

            for (x in 0 until roiW) {
                val rawVal = mergedRoi[dstRowOff + x]
                val patIdx = pyBit or (x and 1)
                val ch = cfaMap[patIdx]
                val denom = (whiteLevel - bl[patIdx]).coerceAtLeast(1f)
                var v = ((rawVal - bl[patIdx]) / denom).coerceAtLeast(0f)

                if (lscData != null) {
                    val uLsc = ((roiX0 + x) * invRawW * (lscCols - 1)).coerceIn(0f, (lscCols - 1.0001f))
                    val lx0 = uLsc.toInt()
                    val lx1 = (lx0 + 1).coerceAtMost(lscCols - 1)
                    val fx = uLsc - lx0
                    val o00 = row0Off + lx0 * 4 + ch
                    val o10 = row0Off + lx1 * 4 + ch
                    val o01 = row1Off + lx0 * 4 + ch
                    val o11 = row1Off + lx1 * 4 + ch
                    val topG = lscData[o00] * (1f - fx) + lscData[o10] * fx
                    val botG = lscData[o01] * (1f - fx) + lscData[o11] * fx
                    v *= (topG * (1f - fy) + botG * fy)
                }

                v = if (rawVal >= satThresh) {
                    maxOf(1.0f, v * minOf(chGains[ch], 1.18f))
                } else {
                    v * chGains[ch]
                }
                grid[dstRowOff + x] = v
                if (doSampleRow && (x % 12) == 0 && (ch == 1 || ch == 2) && sampleCnt < lumaSamples.size) {
                    lumaSamples[sampleCnt++] = v
                }
            }
        }

        var blackFloor = 0f
        var exposureScale = 1.95f
        var hdrKneeK = 1.05f
        var p97Linear = 0.85f
        if (sampleCnt >= 32) {
            lumaSamples.sort(0, sampleCnt)
            val p02 = lumaSamples[(sampleCnt * 0.02f).toInt()].coerceIn(0f, 0.06f)
            val p50 = lumaSamples[(sampleCnt * 0.50f).toInt()].coerceIn(0.02f, 0.65f)
            val p97 = lumaSamples[(sampleCnt * 0.97f).toInt()].coerceIn(0.10f, 1.50f)
            p97Linear = p97
            blackFloor = (p02 * 0.25f).coerceIn(0f, 0.006f)
            val p50Clean = (p50 - blackFloor).coerceAtLeast(0.015f)
            val p97Clean = (p97 - blackFloor).coerceAtLeast(0.10f)
            val drRatio = (p97Clean / p50Clean).coerceIn(1.5f, 14.0f)
            hdrKneeK = ((drRatio - 2.0f) * 0.15f + 0.72f).coerceIn(0.68f, 1.45f)
            val expByHi = (1.32f / p97Clean).coerceIn(0.95f, 4.80f)
            val desiredMidRaw = (0.36f / ((1f + hdrKneeK) - 0.36f * hdrKneeK).coerceAtLeast(0.38f))
            val expByMid = (desiredMidRaw / p50Clean).coerceIn(0.95f, 4.80f)
            exposureScale = (expByMid * 0.64f + expByHi * 0.36f).coerceIn(0.95f, 4.60f)
        }

        var wpFixR = 1.0f
        var wpFixB = 1.0f
        run {
            var sumR = 0.0; var sumG = 0.0; var sumB = 0.0; var wpCnt = 0; var totalQuads = 0
            val gLo = (p97Linear * 0.34f).coerceAtLeast(0.08f)
            val gHi = (p97Linear * 1.18f).coerceAtMost(1.38f)
            var qy = 0
            while (qy < roiH - 1) {
                val r0Off = qy * roiW
                val r1Off = (qy + 1) * roiW
                var qx = 0
                while (qx < roiW - 1) {
                    totalQuads++
                    var qR = 0f; var qG = 0f; var qB = 0f
                    val v00 = grid[r0Off + qx]; val v01 = grid[r0Off + qx + 1]
                    val v10 = grid[r1Off + qx]; val v11 = grid[r1Off + qx + 1]
                    when (cfaMap[0]) {
                        0 -> { qR = v00; qG = (v01 + v10) * 0.5f; qB = v11 }
                        1 -> { qR = v01; qG = (v00 + v11) * 0.5f; qB = v10 }
                        2 -> { qR = v10; qG = (v00 + v11) * 0.5f; qB = v01 }
                        else -> { qB = v00; qG = (v01 + v10) * 0.5f; qR = v11 }
                    }
                    if (qG in gLo..gHi && qR < 1.38f && qB < 1.38f && qB >= qG * 0.88f) {
                        val mxQ = maxOf(qR, maxOf(qG, qB))
                        val mnQ = minOf(qR, minOf(qG, qB))
                        if (mxQ > 0.02f && (mxQ - mnQ) / mxQ < 0.36f) {
                            sumR += qR; sumG += qG; sumB += qB; wpCnt++
                        }
                    }
                    qx += 12
                }
                qy += 12
            }
            if (wpCnt >= (totalQuads * 0.015f).toInt().coerceAtLeast(24)) {
                val aR = (sumR / wpCnt).toFloat().coerceAtLeast(1e-4f)
                val aG = (sumG / wpCnt).toFloat().coerceAtLeast(1e-4f)
                val aB = (sumB / wpCnt).toFloat().coerceAtLeast(1e-4f)
                if (aB > aR * 1.05f) {
                    wpFixR = (1f + ((aG / aR) - 1f) * 0.80f).coerceIn(1.00f, 1.24f)
                    wpFixB = (1f + ((aG / aB) - 1f) * 0.80f).coerceIn(0.82f, 1.00f)
                }
                Log.i("RawHdrPlus", "WhitePatch cnt=$wpCnt/$totalQuads avg=($aR,$aG,$aB) fix=($wpFixR,$wpFixB)")
            } else {
                Log.i("RawHdrPlus", "WhitePatch skipped cnt=$wpCnt/$totalQuads")
            }
        }

        val greenPlane = FloatArray(roiW * roiH)
        for (y in 0 until roiH) {
            val rowOff = y * roiW
            val pyBit = (y and 1) shl 1
            for (x in 0 until roiW) {
                val ch = cfaMap[pyBit or (x and 1)]
                if (ch == 1 || ch == 2) {
                    greenPlane[rowOff + x] = grid[rowOff + x]
                } else if (x in 2 until (roiW - 2) && y in 2 until (roiH - 2)) {
                    val c = grid[rowOff + x]
                    val gL = grid[rowOff + x - 1]
                    val gR = grid[rowOff + x + 1]
                    val gU = grid[rowOff - roiW + x]
                    val gD = grid[rowOff + roiW + x]
                    val dh = abs(gL - gR) + abs(2f * c - grid[rowOff + x - 2] - grid[rowOff + x + 2]) * 0.5f
                    val dv = abs(gU - gD) + abs(2f * c - grid[rowOff - roiW * 2 + x] - grid[rowOff + roiW * 2 + x]) * 0.5f
                    val gh = (gL + gR) * 0.5f + (2f * c - grid[rowOff + x - 2] - grid[rowOff + x + 2]) * 0.125f
                    val gv = (gU + gD) * 0.5f + (2f * c - grid[rowOff - roiW * 2 + x] - grid[rowOff + roiW * 2 + x]) * 0.125f
                    val gEst = when {
                        dh < dv * 0.78f -> gh
                        dv < dh * 0.78f -> gv
                        else -> (gh + gv) * 0.5f
                    }
                    greenPlane[rowOff + x] = gEst.coerceAtLeast(0f)
                } else {
                    val gL = grid[rowOff + (x - 1).coerceAtLeast(0)]
                    val gR = grid[rowOff + (x + 1).coerceAtMost(roiW - 1)]
                    val gU = grid[(y - 1).coerceAtLeast(0) * roiW + x]
                    val gD = grid[(y + 1).coerceAtMost(roiH - 1) * roiW + x]
                    greenPlane[rowOff + x] = (gL + gR + gU + gD) * 0.25f
                }
            }
        }

        val outBmp = Bitmap.createBitmap(roiW, roiH, Bitmap.Config.ARGB_8888)
        val outRow = IntArray(roiW)
        val row0IsRG = (cfaMap[0] == 0 || cfaMap[1] == 0)
        val rColEven = (cfaMap[0] == 0 || cfaMap[2] == 0)

        for (y in 0 until roiH) {
            val rowOff = y * roiW
            val pyBit = (y and 1) shl 1
            val ym1 = (y - 1).coerceAtLeast(0) * roiW
            val yp1 = (y + 1).coerceAtMost(roiH - 1) * roiW
            val rowHasR = ((y and 1) == 0) == row0IsRG

            for (x in 0 until roiW) {
                val xm1 = (x - 1).coerceAtLeast(0)
                val xp1 = (x + 1).coerceAtMost(roiW - 1)
                val ch = cfaMap[pyBit or (x and 1)]
                val g = greenPlane[rowOff + x]
                val r: Float
                val b: Float
                when (ch) {
                    0 -> {
                        r = grid[rowOff + x]
                        val db = (
                            (grid[ym1 + xm1] - greenPlane[ym1 + xm1]) +
                            (grid[ym1 + xp1] - greenPlane[ym1 + xp1]) +
                            (grid[yp1 + xm1] - greenPlane[yp1 + xm1]) +
                            (grid[yp1 + xp1] - greenPlane[yp1 + xp1])
                        ) * 0.25f
                        b = (g + db).coerceAtLeast(0f)
                    }
                    3 -> {
                        b = grid[rowOff + x]
                        val dr = (
                            (grid[ym1 + xm1] - greenPlane[ym1 + xm1]) +
                            (grid[ym1 + xp1] - greenPlane[ym1 + xp1]) +
                            (grid[yp1 + xm1] - greenPlane[yp1 + xm1]) +
                            (grid[yp1 + xp1] - greenPlane[yp1 + xp1])
                        ) * 0.25f
                        r = (g + dr).coerceAtLeast(0f)
                    }
                    else -> {
                        val horizDiff = ((grid[rowOff + xm1] - greenPlane[rowOff + xm1]) + (grid[rowOff + xp1] - greenPlane[rowOff + xp1])) * 0.5f
                        val vertDiff = ((grid[ym1 + x] - greenPlane[ym1 + x]) + (grid[yp1 + x] - greenPlane[yp1 + x])) * 0.5f
                        if (rowHasR) {
                            r = (g + horizDiff).coerceAtLeast(0f)
                            b = (g + vertDiff).coerceAtLeast(0f)
                        } else {
                            r = (g + vertDiff).coerceAtLeast(0f)
                            b = (g + horizDiff).coerceAtLeast(0f)
                        }
                    }
                }

                val rc = r * wpFixR
                val bc = b * wpFixB
                var lr = ((m00 * rc + m01 * g + m02 * bc) - blackFloor) * exposureScale * 1.005f
                var lg = ((m10 * rc + m11 * g + m12 * bc) - blackFloor) * exposureScale
                var lb = ((m20 * rc + m21 * g + m22 * bc) - blackFloor) * exposureScale * 0.995f
                if (lr < 0f) lr = 0f; if (lg < 0f) lg = 0f; if (lb < 0f) lb = 0f

                val linY = 0.2126f * lr + 0.7152f * lg + 0.0722f * lb
                if (linY > 1e-5f) {
                    val compY = ((1f + hdrKneeK) * linY / (1f + hdrKneeK * linY)).coerceIn(0f, 1f)
                    val s = compY / linY
                    lr = (lr * s).coerceIn(0f, 1f)
                    lg = (lg * s).coerceIn(0f, 1f)
                    lb = (lb * s).coerceIn(0f, 1f)
                    val desat = ((compY - 0.86f) * 1.8f).coerceIn(0f, 0.28f)
                    if (desat > 0f) {
                        lr = lr * (1f - desat) + compY * desat
                        lg = lg * (1f - desat) + compY * desat
                        lb = lb * (1f - desat) + compY * desat
                    }
                }

                val sr = srgbLut[(lr * 4095f).toInt().coerceIn(0, 4095)]
                val sg = srgbLut[(lg * 4095f).toInt().coerceIn(0, 4095)]
                val sb = srgbLut[(lb * 4095f).toInt().coerceIn(0, 4095)]
                outRow[x] = (0xFF shl 24) or (sr shl 16) or (sg shl 8) or sb
            }
            outBmp.setPixels(outRow, 0, roiW, 0, y, roiW, 1)
        }

        applyFusedChromaCleanAndAnchor(outBmp)

        applyRawMicroSharpen(outBmp)

        val oriented = if (rotDeg != 0 || useFrontCamera) {
            val m = Matrix()
            if (rotDeg != 0) m.postRotate(rotDeg.toFloat())
            if (useFrontCamera) m.postScale(-1f, 1f)
            Bitmap.createBitmap(outBmp, 0, 0, outBmp.width, outBmp.height, m, true).also {
                if (it !== outBmp) outBmp.recycle()
            }
        } else outBmp

        val longSide = maxOf(oriented.width, oriented.height)
        return if (longSide <= maxLongSide) {
            oriented
        } else {
            val ratio = maxLongSide.toFloat() / longSide.toFloat()
            Bitmap.createScaledBitmap(
                oriented,
                (oriented.width * ratio).toInt().coerceAtLeast(1),
                (oriented.height * ratio).toInt().coerceAtLeast(1),
                true,
            ).also { if (it !== oriented) oriented.recycle() }
        }
    }

    private fun mergeBayerFramesLinearRoi(
        frames: List<RawFrame>,
        blackLevel: Float,
        roiX0: Int,
        roiY0: Int,
        roiW: Int,
        roiH: Int,
    ): FloatArray {
        val base = frames[0]
        val w = base.width
        val h = base.height
        val qw = w / 2
        val qh = h / 2
        val n = roiW * roiH
        val basePx = base.pixels
        val sum = FloatArray(n)
        val wgt = FloatArray(n) { 1f }
        for (y in 0 until roiH) {
            val sOff = (roiY0 + y) * w + roiX0
            val dOff = y * roiW
            for (x in 0 until roiW) sum[dOff + x] = (basePx[sOff + x].toInt() and 0xFFFF).toFloat()
        }

        val tw = (qw / 16).coerceAtLeast(48)
        val th = (qh / 16).coerceAtLeast(48)
        val refThumb = makeBayerThumb(base, tw, th)

        for (k in 1 until frames.size) {
            val cur = frames[k]
            if (cur.width != w || cur.height != h) continue
            val curThumb = makeBayerThumb(cur, tw, th)
            val (cdx, cdy) = searchShift(refThumb, curThumb, tw, th, 0, 0, 6)
            val stepX = (qw / tw).coerceAtLeast(1)
            val stepY = (qh / th).coerceAtLeast(1)
            val (dqx, dqy) = refineBayerQuadShift(base, cur, cdx * stepX, cdy * stepY)
            val shiftX = dqx * 2
            val shiftY = dqy * 2

            val curPx = cur.pixels
            for (y in 0 until roiH) {
                val sy = roiY0 + y
                val ey = sy + shiftY
                if (ey !in 0 until h) continue
                val row0 = sy * w + roiX0
                val row1 = ey * w + roiX0
                val dOff = y * roiW
                for (x in 0 until roiW) {
                    val ex = roiX0 + x + shiftX
                    if (ex !in 0 until w) continue
                    val v0 = (basePx[row0 + x].toInt() and 0xFFFF).toFloat()
                    val v1 = (curPx[row1 + x + shiftX].toInt() and 0xFFFF).toFloat()
                    val sig = (v0 - blackLevel).coerceAtLeast(0f)
                    val thresh = 22f + sig * 0.11f
                    val d = abs(v1 - v0)
                    if (d < thresh) {
                        val wt = 1f - (d / thresh) * 0.5f
                        sum[dOff + x] += v1 * wt
                        wgt[dOff + x] += wt
                    }
                }
            }
        }
        for (i in 0 until n) sum[i] /= wgt[i]
        return sum
    }

    private fun makeBayerThumb(frame: RawFrame, tw: Int, th: Int): IntArray {
        val out = IntArray(tw * th)
        val w = frame.width
        val h = frame.height
        val px = frame.pixels
        for (ty in 0 until th) {
            val sy = ((ty.toFloat() / th) * h).toInt().coerceIn(0, h - 2) and 0xFFFFFFFE.toInt()
            val r0 = sy * w
            val r1 = (sy + 1) * w
            val outRow = ty * tw
            for (tx in 0 until tw) {
                val sx = ((tx.toFloat() / tw) * w).toInt().coerceIn(0, w - 2) and 0xFFFFFFFE.toInt()
                val avg = (
                    (px[r0 + sx].toInt() and 0xFFFF) +
                    (px[r0 + sx + 1].toInt() and 0xFFFF) +
                    (px[r1 + sx].toInt() and 0xFFFF) +
                    (px[r1 + sx + 1].toInt() and 0xFFFF)
                ) shr 2
                out[outRow + tx] = avg
            }
        }
        return out
    }

    private fun searchShift(a: IntArray, b: IntArray, tw: Int, th: Int, cx: Int, cy: Int, rad: Int): Pair<Int, Int> {
        val mx = (tw / 6).coerceAtLeast(rad + 2)
        val my = (th / 6).coerceAtLeast(rad + 2)
        var bestDx = cx
        var bestDy = cy
        var bestErr = Long.MAX_VALUE
        for (dy in (cy - rad)..(cy + rad)) {
            for (dx in (cx - rad)..(cx + rad)) {
                var err = 0L
                var compared = 0
                var y = my
                while (y < th - my) {
                    val by = y + dy
                    if (by in 0 until th) {
                        val ra = y * tw; val rb = by * tw
                        var x = mx
                        while (x < tw - mx) {
                            val bx = x + dx
                            if (bx in 0 until tw) {
                                err += abs(a[ra + x] - b[rb + bx])
                                compared++
                            }
                            x += 2
                        }
                    }
                    y += 2
                }
                if (compared > 0 && err < bestErr) { bestErr = err; bestDx = dx; bestDy = dy }
            }
        }
        return bestDx to bestDy
    }

    private fun refineBayerQuadShift(base: RawFrame, cur: RawFrame, approxQx: Int, approxQy: Int): Pair<Int, Int> {
        val w = base.width
        val h = base.height
        val qw = w / 2
        val qh = h / 2
        val patchQ = 100.coerceAtMost(minOf(qw, qh) / 3)
        val qx0 = (qw - patchQ) / 2
        val qy0 = (qh - patchQ) / 2
        val bPx = base.pixels
        val cPx = cur.pixels
        var bestDx = approxQx
        var bestDy = approxQy
        var bestErr = Long.MAX_VALUE
        for (dqy in (approxQy - 3)..(approxQy + 3)) {
            for (dqx in (approxQx - 3)..(approxQx + 3)) {
                var err = 0L
                var compared = 0
                var qy = 0
                while (qy < patchQ) {
                    val y0 = (qy0 + qy) * 2
                    val y1 = (qy0 + qy + dqy) * 2
                    if (y1 in 0 until (h - 1)) {
                        val r0 = y0 * w
                        val r1 = y1 * w
                        var qx = 0
                        while (qx < patchQ) {
                            val x0 = (qx0 + qx) * 2
                            val x1 = (qx0 + qx + dqx) * 2
                            if (x1 in 0 until (w - 1)) {
                                err += abs((bPx[r0 + x0].toInt() and 0xFFFF) - (cPx[r1 + x1].toInt() and 0xFFFF))
                                err += abs((bPx[r0 + x0 + 1].toInt() and 0xFFFF) - (cPx[r1 + x1 + 1].toInt() and 0xFFFF))
                                compared++
                            }
                            qx += 2
                        }
                    }
                    qy += 2
                }
                if (compared > 0 && err < bestErr) { bestErr = err; bestDx = dqx; bestDy = dqy }
            }
        }
        return bestDx to bestDy
    }

    private fun applyFusedChromaCleanAndAnchor(bmp: Bitmap) {
        try {
            val w = bmp.width
            val h = bmp.height
            if (w < 64 || h < 64) return

            val pw = (w / 12).coerceIn(96, 180)
            val ph = (pw.toFloat() * h / w).toInt().coerceIn(64, 340)
            val probe = Bitmap.createScaledBitmap(bmp, pw, ph, true)
            val pBuf = IntArray(pw * ph)
            probe.getPixels(pBuf, 0, pw, 0, 0, pw, ph)
            val hist = IntArray(256)
            for (px in pBuf) {
                val pr = (px ushr 16) and 0xFF
                val pg = (px ushr 8) and 0xFF
                val pb = px and 0xFF
                val y = (pr * 77 + pg * 150 + pb * 29) shr 8
                hist[y.coerceIn(0, 255)]++
            }
            val total = pBuf.size
            val t05 = (total * 0.05f).toInt()
            val t50 = (total * 0.50f).toInt()
            val t95 = (total * 0.95f).toInt()
            var acc = 0
            var p05 = 38; var p50 = 160; var p95 = 230
            var f05 = false; var f50 = false
            for (i in 0..255) {
                acc += hist[i]
                if (!f05 && acc >= t05) { p05 = i; f05 = true }
                if (!f50 && acc >= t50) { p50 = i; f50 = true }
                if (acc >= t95) { p95 = i; break }
            }

            val p05f = p05 / 255f
            val p95f = p95 / 255f
            val rawSpan = (p95f - p05f).coerceAtLeast(0.35f)
            val lo = ((p05f - 0.22f) * 0.55f).coerceIn(0f, 0.14f)
            val hi = (p95f + 0.075f * rawSpan).coerceIn(0.76f, 1.0f)
            val span = (hi - lo).coerceAtLeast(0.55f)
            val midN = (((p50 / 255f) - lo) / span).coerceIn(0.24f, 0.80f)
            val gam = (ln(0.65) / ln(midN.toDouble())).toFloat().coerceIn(0.72f, 1.06f)

            val ratioLut = FloatArray(256)
            for (i in 0..255) {
                val u = i / 255f
                val norm = ((u - lo) / span).coerceIn(0f, 1f)
                val lg = (norm + 1e-5f).toDouble().pow(gam.toDouble()).toFloat().coerceIn(0f, 1f)
                val shadowLift = 0.085f * 4f * lg * (1f - lg) * (1f - lg)
                val sc = lg * lg * (3f - 2f * lg)
                val lOut = ((lg * 0.92f + sc * 0.08f) + shadowLift).coerceIn(0f, 1f)
                ratioLut[i] = if (i > 1) (lOut / u).coerceIn(0.45f, 2.35f) else 1.0f
            }
            Log.i("RawHdrPlus", "Tone p05=$p05 p50=$p50 p95=$p95 lo=${"%.3f".format(lo)} hi=${"%.3f".format(hi)} gam=${"%.2f".format(gam)}")

            val ref = Bitmap.createScaledBitmap(probe, w, h, true)
            probe.recycle()

            val srcRow = IntArray(w)
            val refRow = IntArray(w)
            for (y in 0 until h) {
                bmp.getPixels(srcRow, 0, w, 0, y, w, 1)
                ref.getPixels(refRow, 0, w, 0, y, w, 1)
                for (x in 0 until w) {
                    val c = srcRow[x]; val b = refRow[x]
                    var r0 = (c ushr 16) and 0xFF
                    var g0 = (c ushr 8) and 0xFF
                    var b0 = c and 0xFF
                    val yOrig = (r0 * 77 + g0 * 150 + b0 * 29) shr 8

                    val br = (b ushr 16) and 0xFF; val bg = (b ushr 8) and 0xFF; val bb = b and 0xFF
                    val yRef = (br * 77 + bg * 150 + bb * 29) shr 8

                    val edge = abs(yOrig - yRef)
                    if (edge < 24) {
                        val wBlend = 0.54f * (1f - edge / 24f)
                        r0 = (yOrig + (r0 - yOrig) + ((br - yRef) - (r0 - yOrig)) * wBlend + 0.5f).toInt().coerceIn(0, 255)
                        g0 = (yOrig + (g0 - yOrig) + ((bg - yRef) - (g0 - yOrig)) * wBlend + 0.5f).toInt().coerceIn(0, 255)
                        b0 = (yOrig + (b0 - yOrig) + ((bb - yRef) - (b0 - yOrig)) * wBlend + 0.5f).toInt().coerceIn(0, 255)
                    }

                    val u0 = yOrig * (1f / 255f)
                    val clarK = 0.14f * (4f * u0 * (1f - u0))
                    val yAfterClar = (yOrig + (yOrig - yRef) * clarK).coerceIn(0f, 255f)
                    val clarScale = if (yOrig > 2) (yAfterClar / yOrig.toFloat()).coerceIn(0.78f, 1.25f) else 1f
                    var rf = (r0 * clarScale).coerceIn(0f, 255f)
                    var gf = (g0 * clarScale).coerceIn(0f, 255f)
                    var bf = (b0 * clarScale).coerceIn(0f, 255f)

                    val lumIdx = ((rf * 0.299f + gf * 0.587f + bf * 0.114f).toInt()).coerceIn(0, 255)
                    val ratio = ratioLut[lumIdx]
                    rf = (rf * ratio).coerceIn(0f, 255f)
                    gf = (gf * ratio).coerceIn(0f, 255f)
                    bf = (bf * ratio).coerceIn(0f, 255f)

                    val mx = maxOf(rf, maxOf(gf, bf))
                    val mn = minOf(rf, minOf(gf, bf))
                    val sat = if (mx > 1f) (mx - mn) / mx else 0f
                    val neutralGuard = ((sat - 0.09f) / 0.16f).coerceIn(0f, 1f)
                    val highSatGuard = (1f - sat * 0.55f).coerceIn(0.35f, 1f)
                    val blueCoolFactor = if (bf > rf && bf >= gf) 0.52f else 1.0f
                    val boost = 1f + 0.34f * neutralGuard * highSatGuard * blueCoolFactor
                    val lc = 0.299f * rf + 0.587f * gf + 0.114f * bf
                    val nr = (lc + (rf - lc) * boost).toInt().coerceIn(0, 255)
                    val ng = (lc + (gf - lc) * boost).toInt().coerceIn(0, 255)
                    val nb = (lc + (bf - lc) * boost).toInt().coerceIn(0, 255)
                    srcRow[x] = (c and -0x1000000) or (nr shl 16) or (ng shl 8) or nb
                }
                bmp.setPixels(srcRow, 0, w, 0, y, w, 1)
            }
            ref.recycle()
        } catch (_: Throwable) {}
    }

    private fun applyRawMicroSharpen(bmp: Bitmap) {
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
            val strength = 0.26f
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
                    if (abs(diff) <= 3) {
                        outRow[x] = c
                    } else {
                        val delta = (diff * strength).toInt().coerceIn(-16, 16)
                        val nr = (r + delta).coerceIn(0, 255)
                        val ng = (g + delta).coerceIn(0, 255)
                        val nb = (b + delta).coerceIn(0, 255)
                        outRow[x] = (c and -0x1000000) or (nr shl 16) or (ng shl 8) or nb
                    }
                }
                bmp.setPixels(outRow, 0, w, 0, y, w, 1)
                val tmp = prev; prev = cur; cur = next; next = tmp
            }
        } catch (_: Throwable) {}
    }
}
