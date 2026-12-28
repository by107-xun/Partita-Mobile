package com.partita.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PcJournalTest {
    @Test
    fun metersBetweenComputesReasonableHaversineDistance() {
        val d0 = PcJournal.metersBetween(31.23, 121.47, 31.23, 121.47)
        assertEquals(0.0, d0, 0.1)
        val d1 = PcJournal.metersBetween(31.23, 121.47, 31.24, 121.47)
        assertTrue("expected ~1112m, got $d1", d1 in 1100.0..1125.0)
    }

    @Test
    fun classifyLightEnvSplitsDarkIndoorOutdoor() {
        assertNull(PcJournal.classifyLightEnv(null))
        assertNull(PcJournal.classifyLightEnv(-1.0))
        assertEquals("dark", PcJournal.classifyLightEnv(0.0))
        assertEquals("dark", PcJournal.classifyLightEnv(4.5))
        assertEquals("indoor", PcJournal.classifyLightEnv(35.0))
        assertEquals("indoor", PcJournal.classifyLightEnv(1499.0))
        assertEquals("outdoor", PcJournal.classifyLightEnv(1500.0))
        assertEquals("outdoor", PcJournal.classifyLightEnv(24000.0))
    }

    @Test
    fun flushStepsGuardsAndThresholdWorkOnJvm() {
        assertEquals(false, PcJournal.shouldFlushSteps(42, 60_000L))
        assertEquals(true, PcJournal.shouldFlushSteps(PcJournal.STEPS_FLUSH_MIN, 1_000L))
        assertEquals(true, PcJournal.shouldFlushSteps(20, PcJournal.STEPS_FLUSH_MS))
        val f = java.io.File.createTempFile("pc_journal_test", ".json")
        try {
            f.delete()
            val j = PcJournal(f)
            assertEquals(false, j.flushSteps(1000L))
            assertEquals(false, j.recordSteps(42, 1000L, 2000L, "phone", 2000L))
            assertEquals(0, j.count())
        } finally {
            f.delete()
        }
    }
}
