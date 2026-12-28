package com.partita.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoPrivacyZoneTest {

    private val office = AutoPrivacyPlaceModel(
        id = "ap_office",
        name = "办公园区",
        enabled = true,
        lat = 31.2000,
        lon = 121.4000,
        radiusM = 200,
        wifiHashes = listOf("hash_office_wifi"),
        exitNoteReminder = true,
    )

    @Test
    fun wifiFastEnterAndIndoorSignalLossNeverExits() {
        val engine = AutoPrivacyEngine()
        engine.setPlaces(listOf(office), 1_000L)

        val entered = engine.evaluate(null, null, null, "hash_office_wifi", 2_000L, 1, 9 * 60)
        assertNotNull(entered)
        assertTrue(entered!!.active)
        assertEquals("enter", entered.reason)
        assertEquals("ap_office", entered.placeId)
        assertTrue(engine.zoneActive)

        assertNull(engine.evaluate(null, null, null, null, 600_000L, 1, 9 * 60 + 10))
        assertNull(engine.evaluate(31.2200, 121.4200, 250f, null, 1_200_000L, 1, 9 * 60 + 20))
        assertTrue(engine.zoneActive)
    }

    @Test
    fun gpsFastEnterAndSlowExitHysteresis() {
        val engine = AutoPrivacyEngine()
        engine.setPlaces(listOf(office), 0L)

        assertNull(engine.evaluate(31.2005, 121.4000, 30f, null, 10_000L, 2, 10 * 60))
        assertFalse(engine.zoneActive)

        val entered = engine.evaluate(31.2004, 121.4001, 25f, null, 40_000L, 2, 10 * 60)
        assertNotNull(entered)
        assertTrue(entered!!.active)
        assertTrue(engine.zoneActive)

        assertNull(engine.evaluate(31.2023, 121.4000, 20f, null, 400_000L, 2, 10 * 60 + 6))
        assertTrue(engine.zoneActive)

        assertNull(engine.evaluate(31.2060, 121.4000, 20f, null, 500_000L, 2, 10 * 60 + 8))
        assertNull(engine.evaluate(31.2062, 121.4000, 20f, null, 700_000L, 2, 10 * 60 + 11))
        assertTrue(engine.zoneActive)

        val exited = engine.evaluate(31.2065, 121.4000, 20f, null, 810_000L, 2, 10 * 60 + 13)
        assertNotNull(exited)
        assertFalse(exited!!.active)
        assertEquals("exit", exited.reason)
        assertFalse(engine.zoneActive)
    }

    @Test
    fun manualOverrideNeverBouncesBackUntilTrueExitAndReenter() {
        val engine = AutoPrivacyEngine()
        engine.setPlaces(listOf(office), 0L)
        engine.evaluate(null, null, null, "hash_office_wifi", 1_000L, 3, 14 * 60)
        assertTrue(engine.zoneActive)

        val ov = engine.manualOverride(nowMs = 2_000L)
        assertNotNull(ov)
        assertFalse(ov!!.active)
        assertEquals("temp_override", ov.reason)
        assertFalse(engine.zoneActive)
        assertEquals("ap_office", engine.suppressedPlaceId)

        assertNull(engine.evaluate(31.2000, 121.4000, 15f, "hash_office_wifi", 60_000L, 3, 14 * 60 + 1))
        assertNull(engine.evaluate(31.2000, 121.4000, 15f, null, 120_000L, 3, 14 * 60 + 2))
        assertFalse(engine.zoneActive)

        assertNull(engine.evaluate(31.2080, 121.4000, 20f, null, 200_000L, 3, 14 * 60 + 3))
        assertNull(engine.evaluate(31.2085, 121.4000, 20f, null, 520_000L, 3, 14 * 60 + 9))
        assertEquals("", engine.suppressedPlaceId)

        val reentered = engine.evaluate(null, null, null, "hash_office_wifi", 600_000L, 4, 9 * 60)
        assertNotNull(reentered)
        assertTrue(reentered!!.active)
        assertTrue(engine.zoneActive)
    }

    @Test
    fun scheduleRestrictsActivationToConfiguredWindow() {
        val scheduled = office.copy(
            schedule = AutoPrivacySchedule(days = listOf(1, 2, 3, 4, 5), startMin = 8 * 60 + 30, endMin = 18 * 60 + 30),
        )
        val engine = AutoPrivacyEngine()
        engine.setPlaces(listOf(scheduled), 0L)

        assertNull(engine.evaluate(null, null, null, "hash_office_wifi", 1_000L, 6, 10 * 60))
        assertFalse(engine.zoneActive)

        val entered = engine.evaluate(null, null, null, "hash_office_wifi", 2_000L, 1, 9 * 60)
        assertNotNull(entered)
        assertTrue(engine.zoneActive)

        val exited = engine.evaluate(null, null, null, "hash_office_wifi", 3_000L, 1, 19 * 60)
        assertNotNull(exited)
        assertFalse(exited!!.active)
        assertEquals("exit", exited.reason)
        assertFalse(engine.zoneActive)
    }

    @Test
    fun crossMidnightScheduleMatchesPreviousWeekdayAfterMidnight() {
        val nightShift = AutoPrivacySchedule(days = listOf(1, 2, 3, 4, 5), startMin = 22 * 60, endMin = 6 * 60)
        assertTrue(nightShift.matches(dayOfWeekIso = 5, minuteOfDay = 22 * 60 + 30))
        assertTrue(nightShift.matches(dayOfWeekIso = 6, minuteOfDay = 1 * 60 + 30))
        assertFalse(nightShift.matches(dayOfWeekIso = 1, minuteOfDay = 1 * 60 + 30))
        assertFalse(nightShift.matches(dayOfWeekIso = 6, minuteOfDay = 23 * 60))
    }
}
