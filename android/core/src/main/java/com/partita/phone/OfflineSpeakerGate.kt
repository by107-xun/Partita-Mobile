package com.partita.phone

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

object OfflineSpeakerGate {
    const val SAMPLE_RATE = 16_000
    const val NUM_MELS = 80
    const val EMBEDDING_DIM = 192
    const val DEFAULT_OWNER_THRESHOLD = 0.30f

    private const val WIN = 400
    private const val HOP = 160
    private const val NFFT = 512

    private val hamming = FloatArray(WIN) { (0.54 - 0.46 * cos(2.0 * PI * it / (WIN - 1))).toFloat() }

    private val melBank: Array<FloatArray> by lazy {
        fun hzToMel(f: Double) = 2595.0 * log10(1.0 + f / 700.0)
        fun melToHz(m: Double) = 700.0 * (Math.pow(10.0, m / 2595.0) - 1.0)
        val lo = hzToMel(20.0)
        val hi = hzToMel(7600.0)
        val pts = DoubleArray(NUM_MELS + 2) { i -> melToHz(lo + (hi - lo) * i / (NUM_MELS + 1)) }
        val bins = IntArray(NUM_MELS + 2) { i ->
            ((pts[i] * NFFT) / SAMPLE_RATE).toInt().coerceIn(0, NFFT / 2)
        }
        Array(NUM_MELS) { m ->
            FloatArray(NFFT / 2 + 1).also { w ->
                val left = bins[m]
                val center = max(left + 1, bins[m + 1])
                val right = max(center + 1, bins[m + 2]).coerceAtMost(NFFT / 2)
                for (k in left until min(center, w.size)) {
                    w[k] = (k - left).toFloat() / max(1, center - left)
                }
                for (k in center until min(right + 1, w.size)) {
                    w[k] = (right - k).toFloat() / max(1, right - center)
                }
            }
        }
    }

    data class FbankResult(val frames: Int, val data: FloatArray)

    fun extractFbank80(pcm: ShortArray): FbankResult {
        if (pcm.size < WIN) return FbankResult(0, FloatArray(0))
        val frames = (pcm.size - WIN) / HOP + 1
        val out = FloatArray(frames * NUM_MELS)
        val re = DoubleArray(NFFT)
        val im = DoubleArray(NFFT)
        val power = FloatArray(NFFT / 2 + 1)

        for (f in 0 until frames) {
            val s = f * HOP
            java.util.Arrays.fill(re, 0.0)
            java.util.Arrays.fill(im, 0.0)
            var prev = if (s > 0) pcm[s - 1] / 32768.0 else 0.0
            for (i in 0 until WIN) {
                val cur = pcm[s + i] / 32768.0
                re[i] = (cur - 0.97 * prev) * hamming[i]
                prev = cur
            }
            fft(re, im)
            for (k in 0..NFFT / 2) {
                power[k] = (re[k] * re[k] + im[k] * im[k]).toFloat()
            }
            val rowOff = f * NUM_MELS
            for (m in 0 until NUM_MELS) {
                var e = 0f
                val w = melBank[m]
                for (k in w.indices) e += w[k] * power[k]
                out[rowOff + m] = ln(max(e, 1e-10f).toDouble()).toFloat()
            }
        }

        for (m in 0 until NUM_MELS) {
            var sum = 0.0
            for (f in 0 until frames) sum += out[f * NUM_MELS + m]
            val mean = (sum / frames).toFloat()
            for (f in 0 until frames) out[f * NUM_MELS + m] -= mean
        }
        return FbankResult(frames, out)
    }

    fun l2Normalize(vec: FloatArray): FloatArray {
        var sq = 0.0
        for (v in vec) sq += v.toDouble() * v.toDouble()
        val norm = sqrt(sq).toFloat()
        if (norm <= 1e-8f) return FloatArray(vec.size)
        return FloatArray(vec.size) { i -> vec[i] / norm }
    }

    fun cosine(a: FloatArray, b: FloatArray): Float {
        if (a.isEmpty() || a.size != b.size) return -1f
        var dot = 0.0
        var na = 0.0
        var nb = 0.0
        for (i in a.indices) {
            val av = a[i].toDouble()
            val bv = b[i].toDouble()
            dot += av * bv
            na += av * av
            nb += bv * bv
        }
        val denom = sqrt(na) * sqrt(nb)
        return if (denom <= 1e-12) -1f else (dot / denom).toFloat()
    }

    fun averageUnitEmbedding(vectors: List<FloatArray>): FloatArray? {
        val valid = vectors.filter { it.isNotEmpty() }
        if (valid.isEmpty()) return null
        val dim = valid[0].size
        val acc = FloatArray(dim)
        for (v in valid) {
            if (v.size != dim) continue
            val u = l2Normalize(v)
            for (i in 0 until dim) acc[i] += u[i]
        }
        return l2Normalize(acc)
    }

    data class VerifyOutcome(val accepted: Boolean, val similarity: Float, val threshold: Float)

    fun verifyOwnerSimilarity(
        candidate: FloatArray,
        ownerEmbedding: FloatArray,
        threshold: Float = DEFAULT_OWNER_THRESHOLD,
    ): VerifyOutcome {
        val sim = cosine(candidate, ownerEmbedding)
        return VerifyOutcome(accepted = sim >= threshold, similarity = sim, threshold = threshold)
    }

    private fun fft(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                var t = re[i]; re[i] = re[j]; re[j] = t
                t = im[i]; im[i] = im[j]; im[j] = t
            }
        }
        var len = 2
        while (len <= n) {
            val ang = -2.0 * PI / len
            val wr = cos(ang)
            val wi = sin(ang)
            var i = 0
            while (i < n) {
                var cr = 1.0
                var ci = 0.0
                for (k in 0 until len / 2) {
                    val ur = re[i + k]
                    val ui = im[i + k]
                    val vr = re[i + k + len / 2] * cr - im[i + k + len / 2] * ci
                    val vi = re[i + k + len / 2] * ci + im[i + k + len / 2] * cr
                    re[i + k] = ur + vr
                    im[i + k] = ui + vi
                    re[i + k + len / 2] = ur - vr
                    im[i + k + len / 2] = ui - vi
                    val nr = cr * wr - ci * wi
                    ci = cr * wi + ci * wr
                    cr = nr
                }
                i += len
            }
            len = len shl 1
        }
    }
}
