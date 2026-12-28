package com.partita.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

class VoiceGateTest {
    private val sr = MicHub.RATE
    private val frameLen = MicHub.FRAME

    private fun feedFrames(gate: VoiceGate, count: Int, gen: (sampleIdx: Int) -> Double) {
        var idx = 0
        repeat(count) {
            val frame = ShortArray(frameLen) {
                val v = gen(idx++).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                v.toShort()
            }
            gate.feed(frame)
        }
    }

    @Test
    fun rejectsSilenceAndLowFloorRoomNoise() {
        val gate = VoiceGate()
        val rng = Random(42)
        feedFrames(gate, 20) { rng.nextDouble(-18.0, 18.0) }
        assertFalse(gate.hasSpeech)
        assertEquals(0, gate.voicedFrames)
    }

    @Test
    fun rejectsLoudSleeveRubAndWhiteFrictionNoise() {
        val gate = VoiceGate()
        val rng = Random(123)
        feedFrames(gate, 30) { rng.nextDouble(-12000.0, 12000.0) }
        assertFalse("Broadband cloth rubbing should be rejected, maxCorr=${gate.maxCorr}", gate.hasSpeech)
    }

    @Test
    fun rejectsSub150HzWristBumpsAnd50HzMainsHum() {
        val gate = VoiceGate()
        feedFrames(gate, 25) { i ->
            val t = i.toDouble() / sr
            6000.0 * sin(2.0 * PI * 50.0 * t) + 8000.0 * sin(2.0 * PI * 65.0 * t)
        }
        assertFalse("50/65 Hz low-frequency rumble should be rejected, maxCorr=${gate.maxCorr}", gate.hasSpeech)
    }

    @Test
    fun rejectsSingleFrameDeskKnockTransient() {
        val gate = VoiceGate()
        feedFrames(gate, 5) { 0.0 }
        val knockFrame = ShortArray(frameLen) { i ->
            val env = if (i < 500) Math.exp(-i / 90.0) else 0.0
            val t = i.toDouble() / sr
            (15000.0 * env * sin(2.0 * PI * 180.0 * t)).roundToInt().toShort()
        }
        gate.feed(knockFrame)
        feedFrames(gate, 10) { 0.0 }
        assertFalse("Single desk knock transient should be rejected (voiced=${gate.voicedFrames})", gate.hasSpeech)
    }

    @Test
    fun acceptsSoftFarFieldMaleSpeechHarmonics() {
        val gate = VoiceGate()
        feedFrames(gate, 5) { 0.0 }
        feedFrames(gate, 4) { i ->
            val t = i.toDouble() / sr
            120.0 * sin(2.0 * PI * 135.0 * t) +
                160.0 * sin(2.0 * PI * 270.0 * t) +
                110.0 * sin(2.0 * PI * 540.0 * t) +
                70.0 * sin(2.0 * PI * 810.0 * t)
        }
        assertTrue("Quiet far-field male speech must be accepted (maxBp=${gate.maxBpRms}, maxCorr=${gate.maxCorr})", gate.hasSpeech)
    }

    @Test
    fun acceptsSoftFarFieldFemaleSpeechHarmonics() {
        val gate = VoiceGate()
        feedFrames(gate, 4) { i ->
            val t = i.toDouble() / sr
            150.0 * sin(2.0 * PI * 250.0 * t) +
                130.0 * sin(2.0 * PI * 500.0 * t) +
                90.0 * sin(2.0 * PI * 750.0 * t)
        }
        assertTrue("Quiet far-field female speech must be accepted (maxBp=${gate.maxBpRms}, maxCorr=${gate.maxCorr})", gate.hasSpeech)
    }

    private fun vowel(scale: Double): (Int) -> Double = { i ->
        val t = i.toDouble() / sr
        scale * (120.0 * sin(2.0 * PI * 135.0 * t) + 160.0 * sin(2.0 * PI * 270.0 * t) +
            110.0 * sin(2.0 * PI * 540.0 * t) + 70.0 * sin(2.0 * PI * 810.0 * t))
    }

    @Test
    fun clipGateDropsFaintShortPitchedBlipsThatOldGateKept() {
        val old = VoiceGate()
        val clip = VoiceGate.forClips()
        feedFrames(old, 5) { 0.0 }; feedFrames(old, 6, vowel(1.0)); feedFrames(old, 10) { 0.0 }
        feedFrames(clip, 5) { 0.0 }; feedFrames(clip, 6, vowel(1.0)); feedFrames(clip, 10) { 0.0 }
        assertTrue("old gate keeps it (maxBp=${old.maxBpRms})", old.hasSpeech)
        assertFalse("clip gate drops faint 0.6s blip (maxBp=${clip.maxBpRms}, sustained=${clip.sustainedFrames})", clip.hasSpeech)
    }

    @Test
    fun clipGateKeepsNormalSpeechAndSustainedFarFieldLecture() {
        val near = VoiceGate.forClips()
        feedFrames(near, 5) { 0.0 }; feedFrames(near, 4, vowel(4.0))
        assertTrue("normal-level speech, 0.4s (maxBp=${near.maxBpRms})", near.hasSpeech)

        val twoFrames = VoiceGate.forClips()
        feedFrames(twoFrames, 5) { 0.0 }; feedFrames(twoFrames, 2, vowel(4.0)); feedFrames(twoFrames, 10) { 0.0 }
        assertFalse("a single 0.2s loud blip is not enough any more", twoFrames.hasSpeech)

        val far = VoiceGate.forClips()
        feedFrames(far, 5) { 0.0 }; feedFrames(far, 35, vowel(1.0))
        assertTrue("sustained faint lecture (maxBp=${far.maxBpRms}, sustained=${far.sustainedFrames})", far.hasSpeech)
    }

    @Test
    fun nightGateDropsSustainedFaintPeriodicSoundButKeepsRealTalk() {
        val day = VoiceGate.forClips()
        val night = VoiceGate.forNightClips()
        feedFrames(day, 5) { 0.0 }; feedFrames(day, 40, vowel(1.0))
        feedFrames(night, 5) { 0.0 }; feedFrames(night, 40, vowel(1.0))
        assertTrue("day clip gate keeps sustained faint sound", day.hasSpeech)
        assertFalse("night gate drops it (maxBp=${night.maxBpRms})", night.hasSpeech)

        val dayMid = VoiceGate.forClips(); feedFrames(dayMid, 5) { 0.0 }; feedFrames(dayMid, 3, vowel(4.0))
        val nightMid = VoiceGate.forNightClips(); feedFrames(nightMid, 5) { 0.0 }; feedFrames(nightMid, 3, vowel(4.0))
        assertTrue(dayMid.hasSpeech)
        assertFalse("night needs louder / longer speech (maxBp=${nightMid.maxBpRms})", nightMid.hasSpeech)
        val loud = VoiceGate.forNightClips(); feedFrames(loud, 5) { 0.0 }; feedFrames(loud, 8, vowel(8.0))
        assertTrue("clear talking at night still goes through (maxBp=${loud.maxBpRms})", loud.hasSpeech)
    }

    @Test
    fun defaultGateUnchangedForCompanionStream() {
        val gate = VoiceGate()
        feedFrames(gate, 3) { 0.0 }
        var any = false
        var idx = 0
        val gen = vowel(1.0)
        repeat(3) {
            val frame = ShortArray(frameLen) { gen(idx++).roundToInt().toShort() }
            if (gate.feedFrame(frame)) any = true
        }
        assertTrue(any)
        assertEquals(0, gate.sustainedFrames)
    }

    @Test
    fun resetClearsStateBetweenClips() {
        val gate = VoiceGate()
        feedFrames(gate, 4) { i ->
            val t = i.toDouble() / sr
            250.0 * sin(2.0 * PI * 180.0 * t) + 200.0 * sin(2.0 * PI * 360.0 * t)
        }
        assertTrue(gate.hasSpeech)

        gate.reset()
        assertFalse(gate.hasSpeech)
        assertEquals(0, gate.voicedFrames)
        assertEquals(0, gate.maxBpRms)
        feedFrames(gate, 10) { 0.0 }
        assertFalse(gate.hasSpeech)
    }
}
