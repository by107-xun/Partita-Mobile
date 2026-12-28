package com.partita.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class OfflineSpeakerGateTest {
    @Test
    fun extractFbank80ProducesZeroMeanFiniteFeatures() {
        val pcm = ShortArray(16_000) { i ->
            (sin(2.0 * PI * 440.0 * i / 16_000.0) * 12_000.0).toInt().toShort()
        }
        val res = OfflineSpeakerGate.extractFbank80(pcm)
        assertEquals(98, res.frames)
        assertEquals(98 * 80, res.data.size)
        for (v in res.data) {
            assertTrue("Fbank feature must be finite", v.isFinite())
        }
        for (m in 0 until 80) {
            var sum = 0.0
            for (f in 0 until res.frames) sum += res.data[f * 80 + m]
            assertTrue("CMN mean for bin $m should be ~0", abs(sum / res.frames) < 1e-4)
        }
    }

    @Test
    fun verifyOwnerSimilarityAcceptsMatchingAndRejectsBystander() {
        val ownerA = FloatArray(192) { if (it < 64) 1f else 0f }
        val ownerB = FloatArray(192) { if (it < 60) 1f else 0.1f }
        val stranger = FloatArray(192) { if (it >= 120) 1f else 0f }

        val centroid = OfflineSpeakerGate.averageUnitEmbedding(listOf(ownerA, ownerB))
        assertNotNull(centroid)
        val ok = OfflineSpeakerGate.verifyOwnerSimilarity(ownerA, centroid!!, 0.30f)
        assertTrue(ok.accepted)
        assertTrue(ok.similarity > 0.90f)

        val rej = OfflineSpeakerGate.verifyOwnerSimilarity(stranger, centroid, 0.30f)
        assertFalse(rej.accepted)
        assertTrue(rej.similarity < 0.15f)
    }
}
