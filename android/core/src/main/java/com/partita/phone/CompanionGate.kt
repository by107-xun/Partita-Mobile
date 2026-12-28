package com.partita.phone

class CompanionGate(
    private val preRollFrames: Int = PRE_ROLL_FRAMES,
    private val startVoicedFrames: Int = START_VOICED_FRAMES,
    private val endSilenceFrames: Int = END_SILENCE_FRAMES,
    private val maxBurstFrames: Int = MAX_BURST_FRAMES,
) {
    companion object {
        const val PRE_ROLL_FRAMES = 6
        const val START_VOICED_FRAMES = 2
        const val START_WINDOW_FRAMES = 4
        const val END_SILENCE_FRAMES = 14
        const val MAX_BURST_FRAMES = 115
    }

    data class BurstChunk(val pcm: ShortArray?, val eos: Boolean)

    private val gate = VoiceGate()
    private val preRoll = ArrayDeque<ShortArray>()
    private val recentVoiced = ArrayDeque<Boolean>()
    var active: Boolean = false
        private set
    private var quietFrames = 0
    private var burstFrames = 0

    @Synchronized
    fun reset() {
        gate.reset()
        preRoll.clear()
        recentVoiced.clear()
        active = false
        quietFrames = 0
        burstFrames = 0
    }

    @Synchronized
    fun onFrame(frame: ShortArray): List<BurstChunk> {
        if (frame.isEmpty()) return emptyList()
        val copy = frame.copyOf()
        val voiced = gate.feedFrame(copy)

        if (!active) {
            preRoll.addLast(copy)
            while (preRoll.size > preRollFrames) preRoll.removeFirst()
            recentVoiced.addLast(voiced)
            while (recentVoiced.size > START_WINDOW_FRAMES) recentVoiced.removeFirst()
            if (recentVoiced.count { it } < startVoicedFrames) return emptyList()

            active = true
            quietFrames = 0
            burstFrames = preRoll.size
            val out = preRoll.map { BurstChunk(it, false) }
            preRoll.clear()
            recentVoiced.clear()
            return out
        }

        burstFrames++
        if (voiced) quietFrames = 0 else quietFrames++
        val closing = quietFrames >= endSilenceFrames || burstFrames >= maxBurstFrames
        if (closing) {
            active = false
            quietFrames = 0
            burstFrames = 0
            return listOf(BurstChunk(copy, true))
        }
        return listOf(BurstChunk(copy, false))
    }

    @Synchronized
    fun flush(): BurstChunk? {
        if (!active) return null
        active = false
        quietFrames = 0
        burstFrames = 0
        preRoll.clear()
        recentVoiced.clear()
        return BurstChunk(null, true)
    }
}
