package com.partita.phone

import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Looks for repeated breathing-like bursts across a stationary-night clip (16 kHz mono).
 * Keeps only energy measurements, in 100 ms frames.
 */
internal class NightBreathPattern {
    private val level = DoubleArray(480)
    private val treble = DoubleArray(level.size)
    private var size = 0
    private var samples = 0
    private var energy = 0.0
    private var edgeEnergy = 0.0
    private var previous = 0
    private var overflow = false

    fun feed(frame: ShortArray) {
        if (overflow) return
        for (sample in frame) {
            if (size == level.size) {
                overflow = true
                return
            }
            val x = sample.toInt()
            val edge = (x - previous).toDouble()
            previous = x
            energy += x.toDouble() * x
            edgeEnergy += edge * edge
            samples++
            if (samples == 1600) {
                level[size] = 10 * log10(1 + energy / samples)
                treble[size] = 10 * log10(1 + edgeEnergy / samples)
                size++
                samples = 0
                energy = 0.0
                edgeEnergy = 0.0
            }
        }
    }

    fun looksRepetitive(): Boolean {
        if (overflow || size < 180) return false
        val sorted = level.copyOf(size).apply { sort() }
        if (sorted[size * 9 / 10] - sorted[size / 10] < 10.0) return false
        var best = 0.0
        var period = 0
        for (lag in 20..min(75, size / 4)) {
            val score = correlation(lag)
            if (score > best) {
                best = score
                period = lag
            }
        }
        if (best < 0.60 || correlation(period / 2) > best - 0.35) return false
        return !hasExtraSound(level, period) && !hasExtraSound(treble, period)
    }

    private fun correlation(lag: Int): Double {
        val n = size - lag
        var sumX = 0.0
        var sumY = 0.0
        var sumXX = 0.0
        var sumYY = 0.0
        var sumXY = 0.0
        for (i in 0 until n) {
            val x = level[i]
            val y = level[i + lag]
            sumX += x
            sumY += y
            sumXX += x * x
            sumYY += y * y
            sumXY += x * y
        }
        val varianceX = max(0.0, sumXX - sumX * sumX / n)
        val varianceY = max(0.0, sumYY - sumY * sumY / n)
        val denom = sqrt(varianceX * varianceY)
        return if (denom > 0) (sumXY - sumX * sumY / n) / denom else 0.0
    }

    private fun hasExtraSound(band: DoubleArray, period: Int): Boolean {
        var run = 0
        val offsets = intArrayOf(-period, period)
        for (i in 0 until size) {
            var reference = Double.NEGATIVE_INFINITY
            for (offset in offsets) {
                val center = i + offset
                if (center !in 0 until size) continue
                for (j in max(0, center - 3)..min(size - 1, center + 3)) {
                    reference = max(reference, band[j])
                }
            }
            val excess = band[i] - reference
            if (excess > 14.0) return true
            run = if (excess > 8.0) run + 1 else 0
            if (run >= 2) return true
        }
        return false
    }
}
