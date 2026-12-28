package com.partita.phone

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

class WatchActigraphy(
    private val minSleepMinutes: Int = 25,
    private val maxMicroArousalMin: Int = 2,
    private val wakeConfirmMinutes: Int = 3,
) {
    companion object {
        private const val G = 9.80665
        private const val MINUTE_MS = 60_000L
        private const val MINI_MS = 2_000L
        private const val MAX_EPOCHS = 14 * 60
        private const val MAX_MINI = 30

        const val STATE_CHARGING = "charging"
        const val STATE_OFF_WRIST = "off_wrist"
        const val STATE_STILL = "still"
        const val STATE_LIGHT = "light"
        const val STATE_ACTIVE = "active"

        const val HINT_STILL = "still"
        const val HINT_LIGHT = "light"
        const val HINT_WALKING = "walking"
        const val HINT_RUNNING = "running"
        const val HINT_CYCLING_LIKE = "cycling_like"
        const val HINT_CLIMBING = "climbing"
        const val HINT_ACTIVE = "active"

        private const val METERS_PER_HPA = 8.43
        private const val MAX_CROSSINGS = 96
        private const val MAX_STEPS = 320
        private const val MAX_PRESS_RECENT = 120
        private const val MAX_PRESS_HOURLY = 40
    }

    data class SleepBout(
        val startMs: Long,
        val endMs: Long,
        val source: String = "watch_actigraphy",
    )

    data class MinuteEpoch(
        val startMs: Long,
        val sampleCount: Int,
        val dynMg: Double,
        val enmoMg: Double,
        val angleDeltaDeg: Double,
        val still: Boolean,
        val sleepCandidate: Boolean,
        val onWrist: Boolean?,
        val charging: Boolean,
        val hrBpm: Int?,
        val walkRhythm: Double = 0.0,
    )

    data class Snapshot(
        val activityState: String,
        val stillMin: Int,
        val ongoingSleepMin: Int = 0,
        val motionMg: Double,
        val recentStillForPpg: Boolean,
        val epochCount: Int,
        val angleDeltaDeg: Double = 0.0,
        val walkRhythm: Double = 0.0,
        val highFreqRatio: Double = 0.0,
        val cadenceSpm: Int = 0,
        val altitudeDeltaM: Double = 0.0,
        val pressureTrend3hHpa: Double? = null,
        val motionHint: String = HINT_STILL,
    )

    private class Accumulator(var startMs: Long = 0L) {
        var n = 0
        var sumMag = 0.0
        var sumMagSq = 0.0
        var sumEnmo = 0.0
        var minAngle = Double.POSITIVE_INFINITY
        var maxAngle = Double.NEGATIVE_INFINITY
        var sumAngle = 0.0
        private var emaMag = 1.0
        private var emaInit = false
        private var hystState = 0
        private var lastCrossMs = 0L
        private var crossCount = 0
        private var inBandCount = 0
        private var inBandSum = 0.0
        private var inBandSq = 0.0

        fun reset(newStartMs: Long) {
            startMs = newStartMs
            n = 0
            sumMag = 0.0
            sumMagSq = 0.0
            sumEnmo = 0.0
            minAngle = Double.POSITIVE_INFINITY
            maxAngle = Double.NEGATIVE_INFINITY
            sumAngle = 0.0
            emaMag = 1.0
            emaInit = false
            hystState = 0
            lastCrossMs = 0L
            crossCount = 0
            inBandCount = 0
            inBandSum = 0.0
            inBandSq = 0.0
        }

        fun add(tMs: Long, ax: Float, ay: Float, az: Float): Boolean {
            val axd = ax.toDouble()
            val ayd = ay.toDouble()
            val azd = az.toDouble()
            val magG = sqrt(axd * axd + ayd * ayd + azd * azd) / G
            val horiz = sqrt(axd * axd + ayd * ayd)
            val angleDeg = atan2(azd, horiz) * 180.0 / PI
            n++
            sumMag += magG
            sumMagSq += magG * magG
            sumEnmo += max(0.0, magG - 1.0) * 1000.0
            sumAngle += angleDeg
            if (angleDeg < minAngle) minAngle = angleDeg
            if (angleDeg > maxAngle) maxAngle = angleDeg

            if (!emaInit) {
                emaMag = magG
                emaInit = true
            } else {
                emaMag += 0.08 * (magG - emaMag)
            }
            val dyn = magG - emaMag
            var rose = false
            if (dyn >= 0.055) {
                if (hystState < 0) {
                    rose = true
                    if (lastCrossMs > 0L) {
                        val dt = tMs - lastCrossMs
                        if (dt in 120L..2_500L) {
                            crossCount++
                            if (dt in 320L..1_350L) {
                                inBandCount++
                                inBandSum += dt
                                inBandSq += dt.toDouble() * dt.toDouble()
                            }
                        }
                    }
                    lastCrossMs = tMs
                }
                hystState = 1
            } else if (dyn <= -0.055) {
                hystState = -1
            }
            return rose
        }

        fun dynMg(): Double {
            if (n < 2) return 0.0
            val mean = sumMag / n
            val variance = max(0.0, sumMagSq / n - mean * mean)
            return sqrt(variance) * 1000.0
        }

        fun enmoMg(): Double = if (n > 0) sumEnmo / n else 0.0

        fun meanAngle(): Double = if (n > 0) sumAngle / n else 0.0

        fun angleSpan(): Double = if (n >= 2) maxAngle - minAngle else 0.0

        fun walkRhythm(): Double {
            if (inBandCount < 3 || dynMg() < 45.0) return 0.0
            val mean = inBandSum / inBandCount
            val sd = sqrt(max(0.0, inBandSq / inBandCount - mean * mean))
            val cv = sd / max(1.0, mean)
            val regularity = (1.0 - cv * 1.4).coerceIn(0.0, 1.0)
            val ratio = inBandCount.toDouble() / max(1, crossCount)
            return (ratio * regularity).coerceIn(0.0, 1.0)
        }
    }

    private data class MiniWindow(
        val startMs: Long,
        val dynMg: Double,
        val angleSpanDeg: Double,
    )

    private data class PressSample(
        val atMs: Long,
        val hpa: Double,
    )

    private val minuteAcc = Accumulator()
    private val miniAcc = Accumulator()
    private val epochs = ArrayDeque<MinuteEpoch>()
    private val minis = ArrayDeque<MiniWindow>()
    private val completedSleeps = ArrayDeque<SleepBout>()
    private val upCrossings = ArrayDeque<Long>()
    private val stepTimes = ArrayDeque<Long>()
    private val pressRecent = ArrayDeque<PressSample>()
    private val pressHourly = ArrayDeque<PressSample>()

    @Volatile private var curOnWrist: Boolean? = null
    @Volatile private var curCharging: Boolean = false
    @Volatile private var curHrBpm: Int? = null
    @Volatile private var curHrAtMs: Long = 0L

    private var prevMinuteAngle: Double? = null
    private var lastSampleMs: Long = 0L
    private var lastSigMotionMs: Long = 0L
    private var lastWristTiltMs: Long = 0L
    private var lastLux: Double? = null
    private var lastLuxMs: Long = 0L
    private var streamEmaMag: Double = 1.0
    private var streamEmaInit: Boolean = false
    private var streamHyst: Int = 0

    private var sleepStartMs: Long = 0L
    private var sleepLastStillEndMs: Long = 0L
    private var sleepStillMins: Int = 0
    private var sleepNonStillMins: Int = 0
    private var sleepConsecWakeMins: Int = 0
    private var sleepSumAngleDelta: Double = 0.0
    private var sleepTotalMins: Int = 0

    @Synchronized
    fun updateContext(onWrist: Boolean?, charging: Boolean, hrBpm: Int? = curHrBpm, hrAtMs: Long = curHrAtMs) {
        val wasTracking = sleepStartMs > 0L
        curOnWrist = onWrist
        curCharging = charging
        curHrBpm = hrBpm
        curHrAtMs = hrAtMs
        if (wasTracking && (charging || onWrist == false)) {
            finalizeSleepIfValid()
        }
    }

    @Synchronized
    fun onStep(tMs: Long) {
        if (tMs <= 0L) return
        if (stepTimes.isNotEmpty() && tMs < stepTimes.last() - 5_000L) return
        stepTimes.addLast(tMs)
        val cutoff = tMs - 90_000L
        while (stepTimes.size > MAX_STEPS || (stepTimes.isNotEmpty() && stepTimes.first() < cutoff)) {
            stepTimes.removeFirst()
        }
    }

    @Synchronized
    fun onStepDelta(delta: Int, sinceMs: Long, atMs: Long) {
        if (delta <= 0 || atMs <= 0L) return
        val existing = stepTimes.count { it in (atMs - 60_000L)..atMs }
        if (existing >= max(4, delta / 2)) return
        val span = (atMs - sinceMs).coerceIn(10_000L, 120_000L)
        val capped = delta.coerceAtMost(240)
        val start = atMs - span
        for (i in 1..capped) {
            onStep(start + (span * i) / capped)
        }
    }

    @Synchronized
    fun onPressure(tMs: Long, hpa: Double) {
        if (tMs <= 0L || !hpa.isFinite() || hpa < 300.0 || hpa > 1200.0) return
        pressRecent.addLast(PressSample(tMs, hpa))
        val cutoff = tMs - 10 * MINUTE_MS
        while (pressRecent.size > MAX_PRESS_RECENT || (pressRecent.isNotEmpty() && pressRecent.first().atMs < cutoff)) {
            pressRecent.removeFirst()
        }
        val lastH = pressHourly.lastOrNull()
        if (lastH == null || tMs - lastH.atMs >= 10 * MINUTE_MS) {
            pressHourly.addLast(PressSample(tMs, hpa))
            val hCutoff = tMs - 6 * 3_600_000L
            while (pressHourly.size > MAX_PRESS_HOURLY || (pressHourly.isNotEmpty() && pressHourly.first().atMs < hCutoff)) {
                pressHourly.removeFirst()
            }
        }
    }

    @Synchronized
    fun onLight(tMs: Long, lux: Double) {
        if (tMs <= 0L || !lux.isFinite() || lux < 0.0) return
        lastLux = lux
        lastLuxMs = tMs
    }

    @Synchronized
    fun onSignificantMotion(tMs: Long) {
        if (tMs > lastSigMotionMs) lastSigMotionMs = tMs
    }

    @Synchronized
    fun onWristTilt(tMs: Long) {
        if (tMs > lastWristTiltMs) lastWristTiltMs = tMs
    }

    @Synchronized
    fun onAccel(tMs: Long, ax: Float, ay: Float, az: Float) {
        if (tMs <= 0L) return
        if (lastSampleMs > 0L && tMs < lastSampleMs - 5_000L) return
        val gapMs = if (lastSampleMs > 0L) tMs - lastSampleMs else 0L
        if (gapMs > 5 * MINUTE_MS) {
            flushMinute()
            val recentQuiet = sleepStartMs > 0L || (epochs.size >= 3 && epochs.takeLast(3).all { it.sleepCandidate })
            val quietDozeGap = gapMs <= 15 * MINUTE_MS
                && curOnWrist == true
                && !curCharging
                && lastSigMotionMs < lastSampleMs
                && lastWristTiltMs < lastSampleMs
                && recentQuiet
            if (quietDozeGap) {
                val bridgeMins = ((gapMs / MINUTE_MS).toInt() - 1).coerceIn(1, 14)
                var curBucket = bucketStart(lastSampleMs, MINUTE_MS) + MINUTE_MS
                for (i in 0 until bridgeMins) {
                    val hrFresh = if (curHrBpm != null && abs(curBucket - curHrAtMs) <= 20 * MINUTE_MS) curHrBpm else null
                    val ep = MinuteEpoch(
                        startMs = curBucket,
                        sampleCount = 1,
                        dynMg = 8.0,
                        enmoMg = 4.0,
                        angleDeltaDeg = 1.5,
                        still = true,
                        sleepCandidate = true,
                        onWrist = true,
                        charging = false,
                        hrBpm = hrFresh,
                        walkRhythm = 0.0,
                    )
                    epochs.addLast(ep)
                    while (epochs.size > MAX_EPOCHS) epochs.removeFirst()
                    updateSleepStateMachine(ep)
                    curBucket += MINUTE_MS
                }
            } else {
                finalizeSleepIfValid()
            }
            prevMinuteAngle = null
            minis.clear()
            upCrossings.clear()
            streamEmaInit = false
            streamHyst = 0
            miniAcc.reset(tMs)
            minuteAcc.reset(bucketStart(tMs, MINUTE_MS))
        }
        lastSampleMs = tMs

        val magG = sqrt(ax.toDouble() * ax + ay.toDouble() * ay + az.toDouble() * az) / G
        if (!streamEmaInit) {
            streamEmaMag = magG
            streamEmaInit = true
        } else {
            streamEmaMag += 0.08 * (magG - streamEmaMag)
        }
        val dyn = magG - streamEmaMag
        if (dyn >= 0.055) {
            if (streamHyst < 0) {
                upCrossings.addLast(tMs)
                val cutoff = tMs - 20_000L
                while (upCrossings.size > MAX_CROSSINGS || (upCrossings.isNotEmpty() && upCrossings.first() < cutoff)) {
                    upCrossings.removeFirst()
                }
            }
            streamHyst = 1
        } else if (dyn <= -0.055) {
            streamHyst = -1
        }

        val miniBucket = bucketStart(tMs, MINI_MS)
        if (miniAcc.startMs == 0L) miniAcc.reset(miniBucket)
        if (miniBucket > miniAcc.startMs) {
            if (miniAcc.n >= 2) {
                minis.addLast(MiniWindow(miniAcc.startMs, miniAcc.dynMg(), miniAcc.angleSpan()))
                while (minis.size > MAX_MINI) minis.removeFirst()
            }
            miniAcc.reset(miniBucket)
        }
        miniAcc.add(tMs, ax, ay, az)

        val minBucket = bucketStart(tMs, MINUTE_MS)
        if (minuteAcc.startMs == 0L) minuteAcc.reset(minBucket)
        if (minBucket > minuteAcc.startMs) {
            flushMinute()
            minuteAcc.reset(minBucket)
        }
        minuteAcc.add(tMs, ax, ay, az)
    }

    @Synchronized
    fun flushCurrent() {
        if (miniAcc.n >= 2) {
            minis.addLast(MiniWindow(miniAcc.startMs, miniAcc.dynMg(), miniAcc.angleSpan()))
            while (minis.size > MAX_MINI) minis.removeFirst()
            miniAcc.reset(miniAcc.startMs + MINI_MS)
        }
        flushMinute()
    }

    @Synchronized
    fun drainCompletedSleeps(): List<SleepBout> {
        if (completedSleeps.isEmpty()) return emptyList()
        val out = ArrayList<SleepBout>(completedSleeps.size)
        while (completedSleeps.isNotEmpty()) out.add(completedSleeps.removeFirst())
        return out
    }

    @Synchronized
    fun recentMotionMg(windowSec: Int = 12, nowMs: Long = lastSampleMs): Double {
        if (minis.isEmpty()) {
            return if (miniAcc.n >= 2) miniAcc.dynMg() else 0.0
        }
        val cutoff = nowMs - windowSec * 1000L
        var sum = 0.0
        var cnt = 0
        for (w in minis) {
            if (w.startMs >= cutoff) {
                sum += w.dynMg
                cnt++
            }
        }
        if (miniAcc.n >= 2 && miniAcc.startMs >= cutoff) {
            sum += miniAcc.dynMg()
            cnt++
        }
        if (cnt == 0) return minis.last().dynMg
        return sum / cnt
    }

    @Synchronized
    fun isStillForPpg(maxDynMg: Double = 35.0, windowSec: Int = 12, nowMs: Long = lastSampleMs): Boolean {
        if (curCharging || curOnWrist == false) return false
        if (minis.isEmpty() && miniAcc.n < 2) return true
        return recentMotionMg(windowSec, nowMs) <= maxDynMg
    }

    @Synchronized
    fun recentAngleSpanDeg(windowSec: Int = 12, nowMs: Long = lastSampleMs): Double {
        if (minis.isEmpty()) return if (miniAcc.n >= 2) miniAcc.angleSpan() else 0.0
        val cutoff = nowMs - windowSec * 1000L
        var peak = 0.0
        var seen = false
        for (w in minis) {
            if (w.startMs >= cutoff) {
                if (w.angleSpanDeg > peak) peak = w.angleSpanDeg
                seen = true
            }
        }
        if (miniAcc.n >= 2 && miniAcc.startMs >= cutoff) {
            val s = miniAcc.angleSpan()
            if (s > peak) peak = s
            seen = true
        }
        return if (seen) peak else minis.last().angleSpanDeg
    }

    @Synchronized
    fun recentRhythmStats(windowSec: Int = 16, nowMs: Long = lastSampleMs): Pair<Double, Double> {
        val cutoff = nowMs - windowSec * 1000L
        var prev = -1L
        var total = 0
        var inBand = 0
        var highFreq = 0
        var sumDt = 0.0
        var sumDtSq = 0.0
        for (t in upCrossings) {
            if (t < cutoff || t > nowMs + 2_000L) continue
            if (prev > 0L) {
                val dt = t - prev
                if (dt in 120L..2_500L) {
                    total++
                    if (dt in 320L..1_350L) {
                        inBand++
                        sumDt += dt
                        sumDtSq += dt.toDouble() * dt.toDouble()
                    } else if (dt < 320L) {
                        highFreq++
                    }
                }
            }
            prev = t
        }
        if (total < 3) return 0.0 to 0.0
        val hf = highFreq.toDouble() / total
        if (inBand < 3) return 0.0 to hf
        val mean = sumDt / inBand
        val sd = sqrt(max(0.0, sumDtSq / inBand - mean * mean))
        val cv = sd / max(1.0, mean)
        val regularity = (1.0 - cv * 1.4).coerceIn(0.0, 1.0)
        val rhythm = ((inBand.toDouble() / total) * regularity).coerceIn(0.0, 1.0)
        return rhythm to hf
    }

    @Synchronized
    fun recentCadenceSpm(windowSec: Int = 60, nowMs: Long = max(lastSampleMs, stepTimes.lastOrNull() ?: 0L)): Int {
        if (nowMs <= 0L || stepTimes.isEmpty()) return 0
        val cutoff = nowMs - windowSec * 1000L
        var count = 0
        var firstT = Long.MAX_VALUE
        var lastT = 0L
        for (t in stepTimes) {
            if (t in cutoff..nowMs + 2_000L) {
                count++
                if (t < firstT) firstT = t
                if (t > lastT) lastT = t
            }
        }
        if (count < 4) return 0
        val spanMs = if (nowMs - lastT <= 12_000L) {
            max(15_000L, min(windowSec * 1000L, nowMs - firstT + 1_000L))
        } else {
            windowSec * 1000L
        }
        return ((count * 60_000.0) / spanMs).roundToInt().coerceIn(0, 260)
    }

    @Synchronized
    fun altitudeDeltaM(windowSec: Int = 60, nowMs: Long = max(lastSampleMs, pressRecent.lastOrNull()?.atMs ?: 0L)): Double {
        if (pressRecent.size < 2 || nowMs <= 0L) return 0.0
        val latest = pressRecent.lastOrNull { it.atMs <= nowMs + 2_000L } ?: return 0.0
        if (nowMs - latest.atMs > 90_000L) return 0.0
        val cutoff = latest.atMs - windowSec * 1000L
        val oldest = pressRecent.firstOrNull { it.atMs >= cutoff && latest.atMs - it.atMs >= 5_000L } ?: return 0.0
        val delta = (oldest.hpa - latest.hpa) * METERS_PER_HPA
        if (abs(delta) < 1.2) return 0.0
        return (delta * 10.0).roundToInt() / 10.0
    }

    @Synchronized
    fun pressureTrend3hHpa(nowMs: Long = max(lastSampleMs, pressHourly.lastOrNull()?.atMs ?: 0L)): Double? {
        if (pressHourly.size < 2 || nowMs <= 0L) return null
        val latest = pressHourly.lastOrNull { it.atMs <= nowMs + 2_000L } ?: return null
        if (nowMs - latest.atMs > 30 * MINUTE_MS) return null
        val ref = pressHourly.firstOrNull {
            val age = latest.atMs - it.atMs
            age in (2 * 3_600_000L)..(4 * 3_600_000L)
        } ?: return null
        return ((latest.hpa - ref.hpa) * 10.0).roundToInt() / 10.0
    }

    @Synchronized
    fun snapshot(nowMs: Long = max(lastSampleMs, max(stepTimes.lastOrNull() ?: 0L, pressRecent.lastOrNull()?.atMs ?: 0L))): Snapshot {
        val motion = recentMotionMg(12, nowMs)
        val latestAngle = recentAngleSpanDeg(12, nowMs)
        val (rhythm, hfRatio) = if (motion >= 38.0) recentRhythmStats(16, nowMs) else (0.0 to 0.0)
        val cadence = recentCadenceSpm(60, nowMs)
        val altDelta = altitudeDeltaM(60, nowMs)
        val pressTrend = pressureTrend3hHpa(nowMs)

        val state = when {
            curCharging -> STATE_CHARGING
            curOnWrist == false -> STATE_OFF_WRIST
            motion >= 120.0 || cadence >= 45 -> STATE_ACTIVE
            motion >= 25.0 || latestAngle >= 12.0 || cadence >= 20 -> STATE_LIGHT
            else -> STATE_STILL
        }
        var stillMin = 0
        if (!curCharging && curOnWrist != false) {
            val sigBrokeStill = lastSigMotionMs > 0L &&
                nowMs - lastSigMotionMs <= 2 * MINUTE_MS &&
                (epochs.isEmpty() || lastSigMotionMs >= epochs.last().startMs)
            if (!sigBrokeStill) {
                for (i in epochs.size - 1 downTo 0) {
                    val e = epochs[i]
                    if (e.still && !e.charging && e.onWrist != false) stillMin++ else break
                }
            }
        }
        val hint = when {
            curCharging || curOnWrist == false -> HINT_STILL
            cadence >= 138 || (cadence >= 118 && motion >= 340.0) -> HINT_RUNNING
            abs(altDelta) >= 2.8 && (cadence >= 25 || motion >= 70.0) -> HINT_CLIMBING
            cadence >= 42 || (motion >= 90.0 && rhythm >= 0.45 && latestAngle >= 16.0) -> HINT_WALKING
            cadence < 22 && motion in 42.0..280.0 && latestAngle < 18.0 && rhythm < 0.45 && (hfRatio >= 0.25 || motion >= 58.0) -> HINT_CYCLING_LIKE
            state == STATE_ACTIVE -> HINT_ACTIVE
            state == STATE_LIGHT -> HINT_LIGHT
            else -> HINT_STILL
        }
        val ongoingSleepMin = if (!curCharging && curOnWrist == true && sleepStartMs > 0L) sleepStillMins else 0
        return Snapshot(
            activityState = state,
            stillMin = stillMin,
            ongoingSleepMin = ongoingSleepMin,
            motionMg = (motion * 10.0).roundToInt() / 10.0,
            recentStillForPpg = isStillForPpg(nowMs = nowMs),
            epochCount = epochs.size,
            angleDeltaDeg = (latestAngle * 10.0).roundToInt() / 10.0,
            walkRhythm = (rhythm * 100.0).roundToInt() / 100.0,
            highFreqRatio = (hfRatio * 100.0).roundToInt() / 100.0,
            cadenceSpm = cadence,
            altitudeDeltaM = altDelta,
            pressureTrend3hHpa = pressTrend,
            motionHint = hint,
        )
    }

    @Synchronized
    fun recentEpochs(limit: Int = 60): List<MinuteEpoch> {
        if (epochs.isEmpty()) return emptyList()
        val from = max(0, epochs.size - limit)
        return epochs.toList().subList(from, epochs.size)
    }

    private fun bucketStart(tMs: Long, unitMs: Long): Long = (tMs / unitMs) * unitMs

    private fun flushMinute() {
        if (minuteAcc.n < 5) return
        val dyn = minuteAcc.dynMg()
        val enmo = minuteAcc.enmoMg()
        val meanAng = minuteAcc.meanAngle()
        val intraSpan = minuteAcc.angleSpan()
        val interDelta = prevMinuteAngle?.let { abs(meanAng - it) } ?: 0.0
        val angleDelta = max(intraSpan, interDelta)
        prevMinuteAngle = meanAng

        val hrFresh = if (curHrBpm != null && abs(minuteAcc.startMs - curHrAtMs) <= 15 * MINUTE_MS) curHrBpm else null
        val still = dyn < 22.0 && angleDelta < 7.0
        val sleepCand = curOnWrist == true && !curCharging &&
            dyn < 16.0 && angleDelta < 4.8 &&
            (hrFresh == null || hrFresh <= 105)

        val ep = MinuteEpoch(
            startMs = minuteAcc.startMs,
            sampleCount = minuteAcc.n,
            dynMg = dyn,
            enmoMg = enmo,
            angleDeltaDeg = angleDelta,
            still = still,
            sleepCandidate = sleepCand,
            onWrist = curOnWrist,
            charging = curCharging,
            hrBpm = hrFresh,
            walkRhythm = minuteAcc.walkRhythm(),
        )
        epochs.addLast(ep)
        while (epochs.size > MAX_EPOCHS) epochs.removeFirst()
        updateSleepStateMachine(ep)
    }

    private fun updateSleepStateMachine(ep: MinuteEpoch) {
        if (ep.charging || ep.onWrist == false) {
            finalizeSleepIfValid()
            return
        }
        if (ep.sleepCandidate) {
            if (sleepStartMs == 0L) {
                sleepStartMs = ep.startMs
                sleepStillMins = 1
                sleepNonStillMins = 0
                sleepConsecWakeMins = 0
                sleepSumAngleDelta = ep.angleDeltaDeg
                sleepTotalMins = 1
            } else {
                sleepStillMins++
                sleepConsecWakeMins = 0
                sleepSumAngleDelta += ep.angleDeltaDeg
                sleepTotalMins++
            }
            sleepLastStillEndMs = ep.startMs + MINUTE_MS
        } else if (sleepStartMs > 0L) {
            sleepConsecWakeMins++
            sleepNonStillMins++
            sleepTotalMins++
            sleepSumAngleDelta += ep.angleDeltaDeg
            val wakeRatio = sleepNonStillMins.toDouble() / max(1, sleepTotalMins)
            if (sleepConsecWakeMins >= wakeConfirmMinutes ||
                (sleepConsecWakeMins > maxMicroArousalMin) ||
                (sleepTotalMins >= 10 && wakeRatio > 0.15)
            ) {
                finalizeSleepIfValid()
            }
        }
    }

    private fun finalizeSleepIfValid() {
        if (sleepStartMs > 0L && sleepLastStillEndMs > sleepStartMs) {
            val durMin = ((sleepLastStillEndMs - sleepStartMs) / MINUTE_MS).toInt()
            val meanAngle = sleepSumAngleDelta / max(1, sleepTotalMins)
            if (durMin >= minSleepMinutes && sleepStillMins >= minSleepMinutes - 2 && meanAngle < 4.5) {
                completedSleeps.addLast(SleepBout(startMs = sleepStartMs, endMs = sleepLastStillEndMs))
                while (completedSleeps.size > 16) completedSleeps.removeFirst()
            }
        }
        sleepStartMs = 0L
        sleepLastStillEndMs = 0L
        sleepStillMins = 0
        sleepNonStillMins = 0
        sleepConsecWakeMins = 0
        sleepSumAngleDelta = 0.0
        sleepTotalMins = 0
    }
}
