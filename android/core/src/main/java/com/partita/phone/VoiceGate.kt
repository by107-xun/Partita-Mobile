package com.partita.phone

import kotlin.math.sqrt

class VoiceGate(
    private val minBpRms: Double = MIN_BP_RMS,
    private val minPitchCorr: Float = MIN_PITCH_CORR,
    private val minVoicedFrames: Int = MIN_VOICED_FRAMES,
    private val sustainBpRms: Double = 0.0,
    private val sustainFrames: Int = 0,
) {
    companion object {
        const val CLIP_MIN_BP_RMS = 300.0
        const val CLIP_MIN_VOICED_FRAMES = 3
        const val CLIP_SUSTAIN_BP_RMS = 100.0
        const val CLIP_SUSTAIN_FRAMES = 30

        const val NIGHT_MIN_BP_RMS = 800.0
        const val NIGHT_MIN_VOICED_FRAMES = 5
        fun forNightClips() = VoiceGate(minBpRms = NIGHT_MIN_BP_RMS, minVoicedFrames = NIGHT_MIN_VOICED_FRAMES)

        fun forClips() = VoiceGate(
            minBpRms = CLIP_MIN_BP_RMS,
            minVoicedFrames = CLIP_MIN_VOICED_FRAMES,
            sustainBpRms = CLIP_SUSTAIN_BP_RMS,
            sustainFrames = CLIP_SUSTAIN_FRAMES,
        )

        const val MIN_BP_RMS = 50.0
        const val MIN_PITCH_CORR = 0.72f
        const val MIN_VOICED_FRAMES = 2

        private const val HP_B0 = 0.9459768560027901
        private const val HP_B1 = -1.8919537120055803
        private const val HP_B2 = 0.9459768560027901
        private const val HP_A1 = -1.8890330793945247
        private const val HP_A2 = 0.8948743446166357

        private const val LP34_B0 = 0.22711796393486464
        private const val LP34_B1 = 0.4542359278697293
        private const val LP34_B2 = 0.22711796393486464
        private const val LP34_A1 = -0.2766646145182034
        private const val LP34_A2 = 0.18513647025766208

        private const val LP12_B0 = 0.04125353724172029
        private const val LP12_B1 = 0.08250707448344058
        private const val LP12_B2 = 0.04125353724172029
        private const val LP12_A1 = -1.3489677452527944
        private const val LP12_A2 = 0.5139818942196757

        private const val SUB_LEN = 130
        private const val LAG_MIN = 10
        private const val LAG_MAX = 48
    }

    var hasSpeech: Boolean = false
        private set
    var voicedFrames: Int = 0
        private set
    var sustainedFrames: Int = 0
        private set
    var maxBpRms: Int = 0
        private set
    var maxCorr: Float = 0f
        private set

    private var hx1 = 0.0
    private var hx2 = 0.0
    private var hy1 = 0.0
    private var hy2 = 0.0

    private var lx1 = 0.0
    private var lx2 = 0.0
    private var ly1 = 0.0
    private var ly2 = 0.0

    private var px1 = 0.0
    private var px2 = 0.0
    private var py1 = 0.0
    private var py2 = 0.0

    private var buf4k = FloatArray(MicHub.FRAME / 4)

    fun reset() {
        hasSpeech = false
        voicedFrames = 0
        sustainedFrames = 0
        maxBpRms = 0
        maxCorr = 0f
        hx1 = 0.0; hx2 = 0.0; hy1 = 0.0; hy2 = 0.0
        lx1 = 0.0; lx2 = 0.0; ly1 = 0.0; ly2 = 0.0
        px1 = 0.0; px2 = 0.0; py1 = 0.0; py2 = 0.0
    }

    fun feed(frame: ShortArray): Boolean {
        if (hasSpeech || frame.isEmpty()) return hasSpeech
        val bp = evalFrame(frame)
        if (bp >= minBpRms) voicedFrames++
        if (sustainFrames > 0 && bp >= sustainBpRms) sustainedFrames++
        if (voicedFrames >= minVoicedFrames || (sustainFrames > 0 && sustainedFrames >= sustainFrames)) hasSpeech = true
        return hasSpeech
    }

    fun feedFrame(frame: ShortArray): Boolean {
        if (frame.isEmpty()) return false
        return evalFrame(frame) >= minBpRms
    }

    private fun evalFrame(frame: ShortArray): Double {
        val need4k = (frame.size + 3) ushr 2
        if (buf4k.size < need4k) buf4k = FloatArray(need4k)

        var bpSq = 0.0
        var n4 = 0
        for (i in frame.indices) {
            val x = frame[i].toDouble()
            val yh = HP_B0 * x + HP_B1 * hx1 + HP_B2 * hx2 - HP_A1 * hy1 - HP_A2 * hy2
            hx2 = hx1; hx1 = x; hy2 = hy1; hy1 = yh

            val yb = LP34_B0 * yh + LP34_B1 * lx1 + LP34_B2 * lx2 - LP34_A1 * ly1 - LP34_A2 * ly2
            lx2 = lx1; lx1 = yh; ly2 = ly1; ly1 = yb
            bpSq += yb * yb

            val yp = LP12_B0 * yh + LP12_B1 * px1 + LP12_B2 * px2 - LP12_A1 * py1 - LP12_A2 * py2
            px2 = px1; px1 = yh; py2 = py1; py1 = yp
            if ((i and 3) == 0) buf4k[n4++] = yp.toFloat()
        }

        val bpRms = sqrt(bpSq / frame.size)
        val bpInt = bpRms.toInt()
        if (bpInt > maxBpRms) maxBpRms = bpInt
        val floor = if (sustainFrames > 0) minOf(minBpRms, sustainBpRms) else minBpRms
        if (bpRms < floor || n4 < SUB_LEN) return -1.0

        var frameBest = 0f
        var off = 0
        while (off + SUB_LEN <= n4) {
            val c = pitchCorr4k(buf4k, off, SUB_LEN)
            if (c > frameBest) frameBest = c
            if (frameBest >= minPitchCorr) break
            off += SUB_LEN
        }
        if (frameBest > maxCorr) maxCorr = frameBest
        return if (frameBest >= minPitchCorr) bpRms else -1.0
    }

    private fun pitchCorr4k(buf: FloatArray, start: Int, len: Int): Float {
        var best = 0f
        for (lag in LAG_MIN..LAG_MAX) {
            var dot = 0.0
            var eA = 0.0
            var eB = 0.0
            val m = len - lag
            var i = 0
            while (i < m) {
                val a = buf[start + i].toDouble()
                val b = buf[start + i + lag].toDouble()
                dot += a * b
                eA += a * a
                eB += b * b
                i++
            }
            val d = sqrt(eA * eB)
            if (d > 1e-3) {
                val r = (dot / d).toFloat()
                if (r > best) best = r
            }
        }
        return best
    }
}
