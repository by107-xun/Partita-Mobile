package com.partita.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class CompanionGateTest {
    private fun silentFrame() = ShortArray(MicHub.FRAME) { 0 }

    private fun voicedFrame(freqHz: Double = 180.0, amp: Double = 4500.0): ShortArray =
        ShortArray(MicHub.FRAME) { i ->
            val t = i.toDouble() / MicHub.RATE
            val v = amp * (sin(2 * PI * freqHz * t) + 0.4 * sin(2 * PI * freqHz * 2 * t))
            v.toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }

    @Test
    fun silenceEmitsZeroBytes() {
        val gate = CompanionGate()
        repeat(30) {
            assertTrue("静音期应零发送", gate.onFrame(silentFrame()).isEmpty())
        }
        assertFalse(gate.active)
    }

    @Test
    fun speechOpensWithPreRollAndClosesWithEosAfterPause() {
        val gate = CompanionGate()
        repeat(4) { assertTrue(gate.onFrame(silentFrame()).isEmpty()) }
        assertTrue(gate.onFrame(voicedFrame()).isEmpty())
        val startChunks = gate.onFrame(voicedFrame())
        assertEquals(6, startChunks.size)
        assertTrue(startChunks.none { it.eos })
        assertTrue(gate.active)

        repeat(3) {
            val c = gate.onFrame(voicedFrame())
            assertEquals(1, c.size)
            assertFalse(c[0].eos)
        }

        var gotEos = false
        repeat(CompanionGate.END_SILENCE_FRAMES + 2) {
            val c = gate.onFrame(silentFrame())
            if (c.any { it.eos }) gotEos = true
        }
        assertTrue("句尾停顿应发出 eos=true", gotEos)
        assertFalse("收尾后应回待机", gate.active)
        assertTrue("回待机后静音继续零发送", gate.onFrame(silentFrame()).isEmpty())
    }
}
