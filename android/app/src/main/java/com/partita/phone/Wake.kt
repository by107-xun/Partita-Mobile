package com.partita.phone

import android.content.Context
import android.util.Log
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

object Wake {
    private const val TAG = "Partita"
    const val TAKES = 3

    private fun dir(ctx: Context) = File(ctx.filesDir, "wake").apply { mkdirs() }
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("wake", Context.MODE_PRIVATE)

    fun enabled(ctx: Context) = prefs(ctx).getBoolean("on", false)
    fun setEnabled(ctx: Context, on: Boolean) = prefs(ctx).edit().putBoolean("on", on).apply()
    fun sensitivity(ctx: Context) = prefs(ctx).getFloat("sens", 1.0f)
    fun setSensitivity(ctx: Context, v: Float) = prefs(ctx).edit().putFloat("sens", v.coerceIn(0.6f, 1.6f)).apply()

    fun takes(ctx: Context): List<ShortArray> = (0 until TAKES).mapNotNull { i ->
        val f = File(dir(ctx), "take$i.pcm")
        if (!f.exists()) null else {
            val b = ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            ShortArray(b.remaining()).also { b.get(it) }
        }
    }
    fun ready(ctx: Context) = takes(ctx).size == TAKES

    fun saveTake(ctx: Context, i: Int, pcm: ShortArray) {
        val b = ByteBuffer.allocate(pcm.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        b.asShortBuffer().put(pcm)
        File(dir(ctx), "take$i.pcm").writeBytes(b.array())
        if (i == TAKES - 1 && OfflineSpeakerVerifier.hasModel(ctx)) {
            OfflineSpeakerVerifier.enrollFromTakes(ctx, takes(ctx))
        }
    }
    fun clear(ctx: Context) { dir(ctx).listFiles()?.forEach { it.delete() }; setEnabled(ctx, false) }

    private const val WIN = 400
    private const val HOP = 160
    private const val NFFT = 512
    private const val NMEL = 26
    private const val NCEP = 13
    private val hamming = FloatArray(WIN) { (0.54 - 0.46 * cos(2 * PI * it / (WIN - 1))).toFloat() }
    private val melBank: Array<FloatArray> by lazy {
        fun mel(f: Double) = 2595 * log10(1 + f / 700)
        fun hz(m: Double) = 700 * (Math.pow(10.0, m / 2595) - 1)
        val lo = mel(60.0); val hi = mel(7600.0)
        val pts = DoubleArray(NMEL + 2) { hz(lo + (hi - lo) * it / (NMEL + 1)) }
        val bins = pts.map { (it * NFFT / MicHub.RATE).toInt() }
        Array(NMEL) { m ->
            FloatArray(NFFT / 2 + 1).also { w ->
                for (k in bins[m] until bins[m + 1]) w[k] = ((k - bins[m]).toFloat() / max(1, bins[m + 1] - bins[m]))
                for (k in bins[m + 1] until bins[m + 2]) w[k] = ((bins[m + 2] - k).toFloat() / max(1, bins[m + 2] - bins[m + 1]))
            }
        }
    }
    private val dct = Array(NCEP) { i -> FloatArray(NMEL) { j -> cos(PI * i * (j + 0.5) / NMEL).toFloat() } }

    fun mfcc(pcm: ShortArray, from: Int = 0, to: Int = pcm.size): Array<FloatArray> {
        val n = max(0, (to - from - WIN) / HOP + 1)
        val out = Array(n) { FloatArray(NCEP - 1) }
        val re = DoubleArray(NFFT); val im = DoubleArray(NFFT)
        for (f in 0 until n) {
            val s = from + f * HOP
            java.util.Arrays.fill(re, 0.0); java.util.Arrays.fill(im, 0.0)
            var prev = if (s > 0) pcm[s - 1].toDouble() else 0.0
            for (i in 0 until WIN) { val v = pcm[s + i].toDouble(); re[i] = (v - 0.97 * prev) * hamming[i]; prev = v }
            fft(re, im)
            val power = FloatArray(NFFT / 2 + 1) { k -> ((re[k] * re[k] + im[k] * im[k]) / NFFT).toFloat() }
            val logMel = FloatArray(NMEL) { m -> var e = 0f; val w = melBank[m]; for (k in w.indices) e += w[k] * power[k]; ln(max(e, 1e-6f).toDouble()).toFloat() }
            for (c in 1 until NCEP) { var v = 0f; for (j in 0 until NMEL) v += dct[c][j] * logMel[j]; out[f][c - 1] = v }
        }
        if (n > 0) for (c in 0 until NCEP - 1) {
            var m = 0f; for (f in 0 until n) m += out[f][c]; m /= n
            var v = 0f; for (f in 0 until n) { out[f][c] -= m; v += out[f][c] * out[f][c] }
            val sd = sqrt(v / n) + 1e-6f
            for (f in 0 until n) out[f][c] /= sd
        }
        val d = NCEP - 1
        return Array(n) { f ->
            FloatArray(d * 2).also { o ->
                for (c in 0 until d) {
                    o[c] = out[f][c]
                    o[d + c] = if (f in 1 until n - 1) (out[f + 1][c] - out[f - 1][c]) / 2 else 0f
                }
            }
        }
    }

    private fun fft(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) { var t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t }
        }
        var len = 2
        while (len <= n) {
            val ang = -2 * PI / len
            val wr = cos(ang); val wi = kotlin.math.sin(ang)
            var i = 0
            while (i < n) {
                var cr = 1.0; var ci = 0.0
                for (k in 0 until len / 2) {
                    val ur = re[i + k]; val ui = im[i + k]
                    val vr = re[i + k + len / 2] * cr - im[i + k + len / 2] * ci
                    val vi = re[i + k + len / 2] * ci + im[i + k + len / 2] * cr
                    re[i + k] = ur + vr; im[i + k] = ui + vi
                    re[i + k + len / 2] = ur - vr; im[i + k + len / 2] = ui - vi
                    val nr = cr * wr - ci * wi; ci = cr * wi + ci * wr; cr = nr
                }
                i += len
            }
            len = len shl 1
        }
    }

    private fun dist(a: FloatArray, b: FloatArray): Float { var s = 0f; for (i in a.indices) { val d = a[i] - b[i]; s += d * d }; return sqrt(s) }

    fun prefixDtw(t: Array<FloatArray>, c: Array<FloatArray>): Float {
        val n = t.size; val m = min(c.size, n * 2)
        if (n < 5 || m < n / 2) return Float.MAX_VALUE
        val inf = Float.MAX_VALUE / 4
        val d = Array(n) { FloatArray(m) { inf } }
        val len = Array(n) { IntArray(m) }
        d[0][0] = dist(t[0], c[0]); len[0][0] = 1
        for (i in 0 until n) for (j in 0 until m) {
            if (i == 0 && j == 0) continue
            if (j > i * 2 + 2 || i > j * 2 + 2) continue
            var best = inf; var bl = 0
            if (i > 0 && j > 0 && d[i - 1][j - 1] < best) { best = d[i - 1][j - 1]; bl = len[i - 1][j - 1] }
            if (i > 0 && d[i - 1][j] < best) { best = d[i - 1][j]; bl = len[i - 1][j] }
            if (j > 0 && d[i][j - 1] < best) { best = d[i][j - 1]; bl = len[i][j - 1] }
            if (best >= inf) continue
            d[i][j] = best + dist(t[i], c[j]); len[i][j] = bl + 1
        }
        var out = Float.MAX_VALUE
        for (j in n / 2 until m) if (d[n - 1][j] < inf) out = min(out, d[n - 1][j] / len[n - 1][j])
        return out
    }

    fun threshold(feats: List<Array<FloatArray>>): Float {
        val pairs = mutableListOf<Float>()
        for (a in feats.indices) for (b in feats.indices) if (a != b) pairs += prefixDtw(feats[a], feats[b])
        pairs.sort()
        return if (pairs.isEmpty()) 0f else pairs[pairs.size / 2] * 1.10f
    }

    class Onsets(private val onUtterance: (pcm: ShortArray, onset: Int, end: Int, final: Boolean) -> Unit) {
        private val ring = ShortArray(MicHub.RATE * 6)
        private var total = 0L
        private val hist = FloatArray(150)
        private var histN = 0
        var floor = 200f; private set
        @Volatile var level = 0f; private set
        private var loudRun = 0
        private var quietRun = 0
        private var onsetAt = -1L
        private var evaluated = false
        var lookMax = MicHub.RATE * 2

        fun reset() { onsetAt = -1; loudRun = 0; quietRun = 0; evaluated = false }

        fun feed(frame: ShortArray) {
            for (v in frame) { ring[(total % ring.size).toInt()] = v; total++ }
            val sub = 320
            var k = 0
            while (k + sub <= frame.size) {
                var e = 0.0
                for (i in k until k + sub) e += frame[i].toDouble() * frame[i]
                val rms = sqrt(e / sub).toFloat()
                level = rms
                hist[histN % hist.size] = rms; histN++
                if (histN % 10 == 0) {
                    val n = min(histN, hist.size)
                    val sorted = hist.copyOf(n).also { it.sort() }
                    floor = max(30f, sorted[n / 5])
                }
                val at = total - frame.size + k
                val loud = rms > max(floor * 2.5f, 150f)
                if (onsetAt < 0) {
                    if (loud) { if (++loudRun >= 3) { onsetAt = max(0L, at - sub * 3 - 1600); quietRun = 0; evaluated = false } }
                    else loudRun = 0
                } else {
                    quietRun = if (loud) 0 else quietRun + 1
                    val long = at + sub - onsetAt
                    if (!evaluated && long >= lookMax) { evaluated = true; emit(onsetAt, at + sub, false) }
                    if (quietRun >= 15) {
                        if (!evaluated) emit(onsetAt, at + sub, true)
                        onsetAt = -1; loudRun = 0
                    } else if (long > MicHub.RATE * 5) {
                        onsetAt = -1; loudRun = 0
                    }
                }
                k += sub
            }
        }

        private fun emit(from: Long, to: Long, final: Boolean) {
            val start = max(from, total - ring.size)
            val n = (to - start).toInt().coerceAtMost(ring.size)
            if (n <= 0) return
            val out = ShortArray(n) { ring[((start + it) % ring.size).toInt()] }
            onUtterance(out, 0, n, final)
        }

        fun sinceOnset(): ShortArray {
            val from = if (onsetAt >= 0) max(onsetAt, total - ring.size) else total
            val n = (total - from).toInt()
            return ShortArray(n) { ring[((from + it) % ring.size).toInt()] }
        }
    }

    class Detector(private val ctx: Context, private val onWake: (ShortArray) -> Unit) {
        val level get() = onsets.level
        val floor get() = onsets.floor
        private val feats = takes(ctx).map { pcm -> mfcc(pcm) }
        private val thr = if (feats.size >= 2) threshold(feats) * sensitivity(ctx) else 0f
        private val onsets = Onsets { pcm, _, _, _ -> check(pcm) }

        init {
            onsets.lookMax = ((feats.maxOfOrNull { it.size } ?: 100) * 2 * 160).coerceIn(MicHub.RATE / 2, MicHub.RATE * 3)
            DebugLog.i("唤醒词：${feats.size} 遍样本（帧数 ${feats.map { it.size }}），门槛 ${"%.2f".format(thr)}，离线声纹核人=${OfflineSpeakerVerifier.isReady(ctx)}")
        }

        fun feed(frame: ShortArray) { if (thr > 0) onsets.feed(frame) }
        fun reset() = onsets.reset()

        private fun check(pcm: ShortArray) {
            val c = mfcc(pcm)
            val score = feats.minOf { prefixDtw(it, c) }
            DebugLog.i("唤醒词：这句开头像不像 ${"%.2f".format(score)}（门槛 ${"%.2f".format(thr)}，音量底噪 ${onsets.floor.toInt()}）")
            if (score > thr) return
            val sv = OfflineSpeakerVerifier.verifyOwner(ctx, pcm)
            if (sv != null && !sv.accepted) {
                DebugLog.i("唤醒词：离线声纹拦截非本人误唤醒（相似度 ${"%.2f".format(sv.similarity)} < ${"%.2f".format(sv.threshold)}）")
                return
            }
            if (sv != null) {
                DebugLog.i("唤醒词：离线声纹核主通过（相似度 ${"%.2f".format(sv.similarity)}）")
            }
            onWake(onsets.sinceOnset())
        }
    }

    class Enroller(private val onTake: (ShortArray) -> Unit) {
        private val onsets = Onsets { pcm, _, n, final ->
            DebugLog.i("录名字：听到一句 ${n * 1000 / MicHub.RATE}ms${if (final) "" else "（没停）"}")
            if (final && n in MicHub.RATE / 4..MicHub.RATE * 5 / 2) onTake(trim(pcm))
        }.apply { lookMax = Int.MAX_VALUE }
        val level get() = onsets.level
        val floor get() = onsets.floor
        fun feed(frame: ShortArray) = onsets.feed(frame)

        private fun trim(pcm: ShortArray): ShortArray {
            val sub = 320
            fun rms(at: Int): Double { var e = 0.0; for (i in at until min(pcm.size, at + sub)) e += pcm[i].toDouble() * pcm[i]; return sqrt(e / sub) }
            var peak = 0.0; var k = 0; while (k < pcm.size) { peak = max(peak, rms(k)); k += sub }
            val gate = peak * 0.1
            var a = 0; while (a < pcm.size && rms(a) < gate) a += sub
            var b = pcm.size - sub; while (b > a && rms(b) < gate) b -= sub
            a = max(0, a - 800); b = min(pcm.size, b + sub + 800)
            return pcm.copyOfRange(a, b)
        }
    }
}
