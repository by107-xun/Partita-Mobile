package com.partita.phone

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

object WatchHrv {
    private const val TARGET_FS = 50.0
    private const val TRIM_HEAD_SEC = 3.0
    private const val MIN_DURATION_SEC = 18.0
    private const val MIN_RAW_FS = 15.0
    private const val MIN_IBI_MS = 350.0
    private const val MAX_IBI_MS = 1500.0
    private const val REFRACTORY_MS = 330.0
    private const val MIN_VALID_PAIRS = 12
    private const val MIN_QUALITY = 0.45

    data class Result(
        val rmssdMs: Double,
        val sdnnMs: Double,
        val hrBpm: Int,
        val validBeats: Int,
        val validPairs: Int,
        val quality: Double,
        val sampleRateHz: Double,
        val inverted: Boolean,
    )

    data class EvalOutcome(
        val result: Result?,
        val reason: String,
    )

    fun compute(
        timestampsNs: LongArray,
        values: DoubleArray,
        refHrBpm: Int? = null,
    ): EvalOutcome {
        val n = min(timestampsNs.size, values.size)
        if (n < 200) return EvalOutcome(null, "样本数不足($n)")

        val cleanT = DoubleArray(n)
        val cleanV = DoubleArray(n)
        var m = 0
        var anchorIdx = 0
        while (anchorIdx + 1 < n && (timestampsNs[anchorIdx] <= 0L || (timestampsNs[anchorIdx + 1] - timestampsNs[anchorIdx]) * 1e-9 > 2.0)) {
            anchorIdx++
        }
        val t0 = timestampsNs[anchorIdx]
        var lastSec = -1.0
        for (i in anchorIdx until n) {
            val v = values[i]
            if (!v.isFinite()) continue
            val sec = (timestampsNs[i] - t0) * 1e-9
            if (sec < 0.0 || sec > 180.0) continue
            if (m == 0 || sec > lastSec + 1e-6) {
                cleanT[m] = sec
                cleanV[m] = v
                lastSec = sec
                m++
            }
        }
        if (m < 200) return EvalOutcome(null, "有效时间样本不足($m)")
        val totalSec = cleanT[m - 1] - cleanT[0]
        if (totalSec < MIN_DURATION_SEC || totalSec > 180.0) {
            return EvalOutcome(null, "时长异常(${"%.1f".format(totalSec)}s)")
        }

        val dts = DoubleArray(m - 1) { cleanT[it + 1] - cleanT[it] }
        val medDt = median(dts)
        if (medDt <= 0.0) return EvalOutcome(null, "采样间隔异常")
        val rawFs = 1.0 / medDt
        if (rawFs < MIN_RAW_FS) {
            return EvalOutcome(null, "采样率过低(${"%.1f".format(rawFs)}Hz)")
        }

        val startSec = cleanT[0] + if (totalSec >= 24.0) TRIM_HEAD_SEC else 1.5
        val endSec = cleanT[m - 1]
        val usableSec = endSec - startSec
        if (usableSec < 14.0 || usableSec > 180.0) return EvalOutcome(null, "稳定段时长异常")

        val outLen = floor(usableSec * TARGET_FS).toInt()
        if (outLen < 700 || outLen > 10_000) return EvalOutcome(null, "重采样点数异常($outLen)")
        val uniform = DoubleArray(outLen)
        var idx = 0
        for (k in 0 until outLen) {
            val t = startSec + k / TARGET_FS
            while (idx + 1 < m - 1 && cleanT[idx + 1] < t) idx++
            val t1 = cleanT[idx]
            val t2 = cleanT[idx + 1]
            val frac = if (t2 > t1) ((t - t1) / (t2 - t1)).coerceIn(0.0, 1.0) else 0.0
            uniform[k] = cleanV[idx] + frac * (cleanV[idx + 1] - cleanV[idx])
        }

        val rawStd = stdDev(uniform)
        if (rawStd <= 1e-9) return EvalOutcome(null, "波形无波动")

        val hpWin = (TARGET_FS * 0.70).roundToInt().coerceAtLeast(5)
        val lpWin = (TARGET_FS * 0.12).roundToInt().coerceAtLeast(3)
        val baseline = zeroPhaseMovingAvg(uniform, hpWin)
        val detrended = DoubleArray(outLen) { uniform[it] - baseline[it] }
        val filtered = zeroPhaseMovingAvg(detrended, lpWin)

        val sigStd = stdDev(filtered)
        if (sigStd <= 1e-9) return EvalOutcome(null, "滤波后信号过弱")
        val norm = DoubleArray(outLen) { filtered[it] / sigStd }
        val negNorm = DoubleArray(outLen) { -norm[it] }

        val posCand = evaluatePolarity(norm, rawFs, inverted = false, refHrBpm = refHrBpm)
        val negCand = evaluatePolarity(negNorm, rawFs, inverted = true, refHrBpm = refHrBpm)

        val best = when {
            posCand.outcome.result != null && negCand.outcome.result != null ->
                if (posCand.polarityScore >= negCand.polarityScore) posCand.outcome else negCand.outcome
            posCand.outcome.result != null -> posCand.outcome
            negCand.outcome.result != null -> negCand.outcome
            else -> if (posCand.outcome.reason.length <= negCand.outcome.reason.length) posCand.outcome else negCand.outcome
        }
        return best
    }

    private data class PolarityEval(
        val outcome: EvalOutcome,
        val polarityScore: Double,
    )

    private fun evaluatePolarity(
        sig: DoubleArray,
        rawFs: Double,
        inverted: Boolean,
        refHrBpm: Int?,
    ): PolarityEval {
        val n = sig.size
        val minDist = (REFRACTORY_MS * TARGET_FS / 1000.0).roundToInt().coerceAtLeast(10)
        val threshWin = (TARGET_FS * 1.5).roundToInt()
        val halfW = threshWin / 2

        val peakTimesMs = ArrayList<Double>(80)
        val peakHeights = ArrayList<Double>(80)
        val peakSharpness = ArrayList<Double>(80)
        var lastPeakIdx = -minDist

        for (i in 2 until n - 2) {
            val v = sig[i]
            if (v <= sig[i - 1] || v < sig[i + 1]) continue
            if (v < sig[i - 2] || v < sig[i + 2]) continue

            val lo = max(0, i - halfW)
            val hi = min(n, i + halfW)
            var sum = 0.0
            var sumSq = 0.0
            val cnt = hi - lo
            for (j in lo until hi) {
                val x = sig[j]
                sum += x
                sumSq += x * x
            }
            val mean = sum / cnt
            val sd = sqrt(max(0.0, sumSq / cnt - mean * mean))
            if (sd < 0.25) continue
            val thr = mean + max(0.35, 0.45 * sd)
            if (v < thr) continue

            val sharp = (2.0 * v - sig[i - 2] - sig[i + 2]).coerceAtLeast(0.0)
            if (i - lastPeakIdx < minDist) {
                if (peakHeights.isNotEmpty() && v > peakHeights.last()) {
                    val refined = quadraticPeak(sig, i)
                    peakTimesMs[peakTimesMs.size - 1] = refined * 1000.0 / TARGET_FS
                    peakHeights[peakHeights.size - 1] = v
                    peakSharpness[peakSharpness.size - 1] = sharp
                    lastPeakIdx = i
                }
                continue
            }

            val refined = quadraticPeak(sig, i)
            peakTimesMs.add(refined * 1000.0 / TARGET_FS)
            peakHeights.add(v)
            peakSharpness.add(sharp)
            lastPeakIdx = i
        }

        if (peakTimesMs.size < 14) {
            return PolarityEval(EvalOutcome(null, "检出脉搏峰不足(${peakTimesMs.size})"), 0.0)
        }

        val rawIbis = DoubleArray(peakTimesMs.size - 1) { peakTimesMs[it + 1] - peakTimesMs[it] }
        val physIbis = rawIbis.filter { it in MIN_IBI_MS..MAX_IBI_MS }
        if (physIbis.size < 13) {
            return PolarityEval(EvalOutcome(null, "生理范围间期不足(${physIbis.size})"), 0.0)
        }

        val medIbi = median(physIbis.toDoubleArray())
        val ibiLo = max(MIN_IBI_MS, medIbi * 0.78)
        val ibiHi = min(MAX_IBI_MS, medIbi * 1.22)

        val validMask = BooleanArray(rawIbis.size)
        val cleanIbis = ArrayList<Double>(rawIbis.size)
        for (k in rawIbis.indices) {
            val ibi = rawIbis[k]
            if (ibi in ibiLo..ibiHi) {
                validMask[k] = true
                cleanIbis.add(ibi)
            }
        }
        if (cleanIbis.size < 13) {
            return PolarityEval(EvalOutcome(null, "有效间期过少(${cleanIbis.size}/${rawIbis.size})"), 0.0)
        }

        val sqDiffs = ArrayList<Double>(cleanIbis.size)
        for (k in 0 until rawIbis.size - 1) {
            if (validMask[k] && validMask[k + 1]) {
                val d = rawIbis[k + 1] - rawIbis[k]
                if (abs(d) <= 260.0) {
                    sqDiffs.add(d * d)
                }
            }
        }
        if (sqDiffs.size < MIN_VALID_PAIRS) {
            return PolarityEval(EvalOutcome(null, "连续有效间期对不足(${sqDiffs.size})"), 0.0)
        }

        val rmssd = sqrt(sqDiffs.sum() / sqDiffs.size)
        val meanIbi = cleanIbis.sum() / cleanIbis.size
        var varSum = 0.0
        for (x in cleanIbis) {
            val d = x - meanIbi
            varSum += d * d
        }
        val sdnn = sqrt(varSum / cleanIbis.size)
        val hrBpm = (60_000.0 / meanIbi).roundToInt()

        if (hrBpm !in 38..175) return PolarityEval(EvalOutcome(null, "心率越界($hrBpm)"), 0.0)
        if (rmssd < 4.0 || rmssd > 200.0) {
            return PolarityEval(EvalOutcome(null, "RMSSD 超出可信范围(${"%.1f".format(rmssd)}ms)"), 0.0)
        }

        val hrAgreeScore = if (refHrBpm != null && refHrBpm in 38..180) {
            val diff = abs(hrBpm - refHrBpm)
            if (diff > 16) return PolarityEval(EvalOutcome(null, "与系统心率偏差过大(ppg=$hrBpm,sys=$refHrBpm)"), 0.0)
            (1.0 - diff / 24.0).coerceIn(0.4, 1.0)
        } else {
            0.9
        }

        val validRatio = cleanIbis.size.toDouble() / rawIbis.size
        val cv = sdnn / meanIbi
        val jitterRatio = rmssd / meanIbi
        val regularityScore = (1.0 - max(0.0, cv - 0.12) * 3.0 - max(0.0, jitterRatio - 0.10) * 2.5).coerceIn(0.15, 1.0)
        val pairCoverage = (sqDiffs.size.toDouble() / max(15.0, rawIbis.size * 0.85)).coerceIn(0.0, 1.0)
        val meanPeakH = peakHeights.sum() / peakHeights.size
        val meanSharp = peakSharpness.sum() / peakSharpness.size
        val prominenceScore = ((meanPeakH - 0.7) / 1.4).coerceIn(0.0, 1.0)
        val sharpnessScore = (meanSharp / 1.2).coerceIn(0.0, 1.0)

        val quality = (
            validRatio * 0.35 +
                regularityScore * 0.20 +
                pairCoverage * 0.15 +
                hrAgreeScore * 0.15 +
                prominenceScore * 0.15
            ).coerceIn(0.0, 1.0)

        if (quality < MIN_QUALITY) {
            return PolarityEval(
                EvalOutcome(null, "波形质量不足(q=${"%.2f".format(quality)},valid=${cleanIbis.size}/${rawIbis.size})"),
                0.0,
            )
        }

        val polarityScore = quality * 0.55 + prominenceScore * 0.20 + sharpnessScore * 0.15 + (1.0 - jitterRatio.coerceIn(0.0, 0.4)) * 0.10

        return PolarityEval(
            EvalOutcome(
                Result(
                    rmssdMs = (rmssd * 10.0).roundToInt() / 10.0,
                    sdnnMs = (sdnn * 10.0).roundToInt() / 10.0,
                    hrBpm = hrBpm,
                    validBeats = cleanIbis.size + 1,
                    validPairs = sqDiffs.size,
                    quality = (quality * 100.0).roundToInt() / 100.0,
                    sampleRateHz = (rawFs * 10.0).roundToInt() / 10.0,
                    inverted = inverted,
                ),
                "ok",
            ),
            polarityScore,
        )
    }

    private fun quadraticPeak(sig: DoubleArray, i: Int): Double {
        if (i <= 0 || i >= sig.size - 1) return i.toDouble()
        val y0 = sig[i - 1]
        val y1 = sig[i]
        val y2 = sig[i + 1]
        val denom = y0 - 2.0 * y1 + y2
        if (abs(denom) < 1e-12) return i.toDouble()
        val delta = 0.5 * (y0 - y2) / denom
        return i + delta.coerceIn(-0.5, 0.5)
    }

    private fun zeroPhaseMovingAvg(x: DoubleArray, win: Int): DoubleArray {
        val pass1 = boxAvg(x, win)
        val rev = DoubleArray(x.size) { pass1[x.size - 1 - it] }
        val pass2 = boxAvg(rev, win)
        return DoubleArray(x.size) { pass2[x.size - 1 - it] }
    }

    private fun boxAvg(x: DoubleArray, win: Int): DoubleArray {
        val n = x.size
        val w = win.coerceIn(1, n)
        val half = w / 2
        val prefix = DoubleArray(n + 1)
        for (i in 0 until n) prefix[i + 1] = prefix[i] + x[i]
        val out = DoubleArray(n)
        for (i in 0 until n) {
            val lo = max(0, i - half)
            val hi = min(n, lo + w)
            val realLo = max(0, hi - w)
            out[i] = (prefix[hi] - prefix[realLo]) / (hi - realLo)
        }
        return out
    }

    private fun stdDev(x: DoubleArray): Double {
        if (x.size < 2) return 0.0
        var sum = 0.0
        for (v in x) sum += v
        val mean = sum / x.size
        var sq = 0.0
        for (v in x) {
            val d = v - mean
            sq += d * d
        }
        return sqrt(sq / x.size)
    }

    private fun median(arr: DoubleArray): Double {
        if (arr.isEmpty()) return 0.0
        val copy = arr.copyOf()
        copy.sort()
        val mid = copy.size / 2
        return if (copy.size % 2 == 1) copy[mid] else 0.5 * (copy[mid - 1] + copy[mid])
    }
}
