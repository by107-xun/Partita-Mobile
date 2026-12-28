package com.partita.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScanQuadDetectorTest {

    private fun synthGray(w: Int = 64, h: Int = 48, clipRight: Boolean = false, blankPaper: Boolean = false): ByteArray {
        val buf = ByteArray(w * h)
        val x0 = 10
        val y0 = 8
        val x1 = if (clipRight) w - 1 else w - 11
        val y1 = h - 9
        for (y in 0 until h) {
            for (x in 0 until w) {
                val inPaper = x in x0..x1 && y in y0..y1
                var v = if (inPaper) 235 else 42
                if (inPaper && !blankPaper && y in (y0 + 4)..(y1 - 4) && y % 4 == 0 && x in (x0 + 3)..(x1 - 3) && x % 3 != 0) {
                    v = 30
                }
                buf[y * w + x] = v.toByte()
            }
        }
        return buf
    }

    @Test
    fun detectsCleanPaperAndClippedRightEdge() {
        val clean = ScanQuadDetector.detect(synthGray(), 64, 48)
        assertTrue(clean.found)
        assertTrue(clean.good)
        assertTrue(clean.clippedEdges.isEmpty())
        assertEquals(4, clean.corners.size)

        val clipped = ScanQuadDetector.detect(synthGray(clipRight = true), 64, 48)
        assertTrue(clipped.found)
        assertFalse(clipped.good)
        assertTrue(clipped.clippedEdges.contains("right"))
        assertTrue(clipped.hint.contains("右边缘"))
    }

    @Test
    fun burstMachineAutoCapturesOnHoldThenWaitsForFlipAndExpiresAfter90s() {
        val clean = ScanQuadDetector.detect(synthGray(), 64, 48)
        val m = ScanBurstMachine(windowMs = 90_000L, cooldownMs = 1_500L, settleMs = 600L)
        m.start("scan_test_1", 1_000L)

        assertFalse(m.onFrame(clean, 0f, still = true, nowMs = 1_200L))
        assertFalse(m.onFrame(clean, 0f, still = true, nowMs = 1_600L))
        assertTrue(m.onFrame(clean, 0f, still = true, nowMs = 1_850L))
        assertEquals(1, m.capturedCount)

        assertFalse(m.onFrame(clean, 0.01f, still = true, nowMs = 4_000L))
        assertFalse(m.onFrame(clean, 0.02f, still = true, nowMs = 5_000L))

        assertFalse(m.onFrame(clean, 0.20f, still = false, nowMs = 5_500L))
        assertFalse(m.onFrame(clean, 0.15f, still = true, nowMs = 6_000L))
        assertTrue(m.onFrame(clean, 0.15f, still = true, nowMs = 6_650L))
        assertEquals(2, m.capturedCount)

        assertFalse(m.onFrame(clean, 0.25f, still = true, nowMs = 100_000L))
        assertFalse(m.active)
    }
}
