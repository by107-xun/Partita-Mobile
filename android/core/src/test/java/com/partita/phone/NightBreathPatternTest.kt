package com.partita.phone

import kotlin.math.PI
import kotlin.math.sin
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NightBreathPatternTest {
    private fun clip(seconds: Int, amplitude: (Int) -> Int): ShortArray =
        ShortArray(16_000 * seconds) { i ->
            (amplitude(i / 1600) * sin(2 * PI * 250 * i / 16_000)).toInt().toShort()
        }

    private fun classify(audio: ShortArray, chunk: Int = 1600): Boolean {
        val detector = NightBreathPattern()
        for (offset in audio.indices step chunk) {
            detector.feed(audio.copyOfRange(offset, minOf(offset + chunk, audio.size)))
        }
        return detector.looksRepetitive()
    }

    private fun pulse(frame: Int) = if (frame % 45 < 15) 2400 else 80

    @Test fun repeatingBurstsAreDetectedAcrossUnevenInputChunks() {
        assertTrue(classify(clip(27, ::pulse), chunk = 531))
    }

    @Test fun anExtraSoundBetweenBurstsKeepsTheClip() {
        for (begin in listOf(24, 116, 251)) {
            assertFalse(classify(clip(27) { if (it in begin..begin + 5) 1800 else pulse(it) }))
        }
    }

    @Test fun aBrightSoundOverlappingALoudBurstKeepsTheClip() {
        val audio = clip(27, ::pulse)
        for (i in 92 * 1600 until 96 * 1600) {
            audio[i] = (2200 * sin(2 * PI * 3100 * i / 16_000)).toInt().toShort()
        }
        assertFalse(classify(audio))
    }

    @Test fun shortFlatAndOversizedClipsAreKept() {
        assertFalse(classify(clip(12, ::pulse)))
        assertFalse(classify(clip(30) { 1500 }))
        assertFalse(classify(clip(49, ::pulse)))
    }
}
