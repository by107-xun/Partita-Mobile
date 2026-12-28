package com.partita.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

class WatchHrvTest {

    private fun synthPpg(
        durationSec: Double = 34.0,
        fs: Double = 50.0,
        baseBpm: Double = 70.0,
        rsaAmpMs: Double = 45.0,
        inverted: Boolean = false,
        dcOffset: Double = 120_000.0,
        driftAmp: Double = 400.0,
        noiseAmp: Double = 12.0,
    ): Pair<LongArray, DoubleArray> {
        val n = (durationSec * fs).toInt()
        val ts = LongArray(n) { (it * 1e9 / fs).toLong() }
        val vals = DoubleArray(n)

        val beatTimes = ArrayList<Double>()
        var tBeat = 0.4
        val baseIbiSec = 60.0 / baseBpm
        while (tBeat < durationSec + 1.0) {
            beatTimes.add(tBeat)
            val modSec = (rsaAmpMs / 1000.0) * sin(2.0 * PI * 0.22 * tBeat)
            tBeat += baseIbiSec + modSec
        }

        var seed = 42L
        fun nextNoise(): Double {
            seed = (seed * 6364136223846793005L + 1442695040888963407L)
            val u = ((seed ushr 33).toDouble() / (1L shl 31).toDouble()) * 2.0 - 1.0
            return u * noiseAmp
        }

        val sign = if (inverted) -1.0 else 1.0
        for (i in 0 until n) {
            val t = i / fs
            var pulse = 0.0
            for (bt in beatTimes) {
                val dt = t - bt
                if (dt > -0.25 && dt < 0.55) {
                    pulse += 500.0 * exp(-(dt * dt) / (2.0 * 0.048 * 0.048))
                    val d2 = dt - 0.18
                    pulse += 160.0 * exp(-(d2 * d2) / (2.0 * 0.065 * 0.065))
                }
            }
            val drift = driftAmp * sin(2.0 * PI * 0.08 * t) + 180.0 * cos(2.0 * PI * 0.03 * t)
            vals[i] = dcOffset + drift + sign * pulse + nextNoise()
        }
        return ts to vals
    }

    @Test
    fun cleanNormalPpgExtractsAccurateHrAndRmssd() {
        val (ts, vals) = synthPpg(baseBpm = 68.0, rsaAmpMs = 45.0, inverted = false)
        val out = WatchHrv.compute(ts, vals, refHrBpm = 68)
        assertNotNull("应成功解析正常绿光 PPG: ${out.reason}", out.result)
        val r = out.result!!
        assertTrue("心率应接近 68 bpm，实际=${r.hrBpm}", r.hrBpm in 65..71)
        assertTrue("RMSSD 应在合理区间 20..85ms，实际=${r.rmssdMs}", r.rmssdMs in 20.0..85.0)
        assertTrue("质量分应 >= 0.75，实际=${r.quality}", r.quality >= 0.75)
        assertFalse("正极性信号不应标记反相", r.inverted)
    }

    @Test
    fun invertedReflectiveGreenPpgAutoDetectsPolarity() {
        val (ts, vals) = synthPpg(baseBpm = 76.0, rsaAmpMs = 35.0, inverted = true)
        val out = WatchHrv.compute(ts, vals, refHrBpm = 76)
        assertNotNull("应自动适配反相绿光 PPG: ${out.reason}", out.result)
        val r = out.result!!
        assertTrue("心率应接近 76 bpm，实际=${r.hrBpm}", r.hrBpm in 73..79)
        assertTrue("RMSSD 应合理，实际=${r.rmssdMs}", r.rmssdMs in 15.0..75.0)
        assertTrue("质量分应 >= 0.70，实际=${r.quality}", r.quality >= 0.70)
        assertTrue("反相绿光应识别为 inverted=true", r.inverted)
    }

    @Test
    fun highStressLowVariabilityVsRelaxedHighVariability() {
        val (tsLow, vLow) = synthPpg(baseBpm = 88.0, rsaAmpMs = 12.0)
        val (tsHigh, vHigh) = synthPpg(baseBpm = 62.0, rsaAmpMs = 60.0)
        val rLow = WatchHrv.compute(tsLow, vLow, refHrBpm = 88).result
        val rHigh = WatchHrv.compute(tsHigh, vHigh, refHrBpm = 62).result
        assertNotNull(rLow)
        assertNotNull(rHigh)
        assertTrue(
            "放松态 RMSSD(${rHigh!!.rmssdMs}) 应显著高于紧张态(${rLow!!.rmssdMs})",
            rHigh.rmssdMs > rLow.rmssdMs * 2.0,
        )
    }

    @Test
    fun rejectsMotionNoiseAndFlatlineAndShortClips() {
        val n = 30 * 50
        val ts = LongArray(n) { it * 20_000_000L }
        var seed = 99L
        val noise = DoubleArray(n) {
            seed = seed * 6364136223846793005L + 1L
            ((seed ushr 33).toDouble() / (1L shl 31).toDouble()) * 5000.0
        }
        val noiseOut = WatchHrv.compute(ts, noise, refHrBpm = 72)
        assertNull("纯噪声应被拒，但得到了 ${noiseOut.result}", noiseOut.result)

        val flat = DoubleArray(n) { 10000.0 }
        val flatOut = WatchHrv.compute(ts, flat)
        assertNull("死信号应被拒", flatOut.result)

        val (shortTs, shortV) = synthPpg(durationSec = 10.0)
        val shortOut = WatchHrv.compute(shortTs, shortV)
        assertNull("短于 18s 的采样应被拒", shortOut.result)
    }

    @Test
    fun rejectsSevereHrMismatchAgainstSystemSensor() {
        val (ts, vals) = synthPpg(baseBpm = 70.0, rsaAmpMs = 30.0)
        val out = WatchHrv.compute(ts, vals, refHrBpm = 115)
        assertNull("与系统心率偏差 > 16 bpm 应拒绝防伪峰", out.result)
    }
}
