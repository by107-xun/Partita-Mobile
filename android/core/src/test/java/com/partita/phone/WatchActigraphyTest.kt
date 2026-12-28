package com.partita.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class WatchActigraphyTest {

    private fun feedMinute(
        act: WatchActigraphy,
        minuteStartMs: Long,
        ampMs2: Double,
        tiltDegOffset: Double = 0.0,
        hz: Int = 12,
    ) {
        val g = 9.80665
        val rad = tiltDegOffset * PI / 180.0
        val baseAz = g * kotlin.math.cos(rad)
        val baseAx = g * kotlin.math.sin(rad)
        val total = 60 * hz
        for (i in 0 until total) {
            val t = minuteStartMs + i * 1000L / hz
            val dyn = ampMs2 * sin(2.0 * PI * 1.8 * i / hz)
            val ax = (baseAx + dyn * 0.7).toFloat()
            val ay = (dyn * 0.5).toFloat()
            val az = (baseAz + dyn).toFloat()
            act.onAccel(t, ax, ay, az)
        }
    }

    @Test
    fun chargingAndOffWristNeverProduceFalseSleep() {
        val act = WatchActigraphy(minSleepMinutes = 25)
        val base = 1_764_000_000_000L
        act.updateContext(onWrist = true, charging = true)
        for (m in 0 until 40) {
            feedMinute(act, base + m * 60_000L, ampMs2 = 0.02)
        }
        act.flushCurrent()
        assertEquals(WatchActigraphy.STATE_CHARGING, act.snapshot(base + 40 * 60_000L).activityState)
        assertFalse("充电时不应允许自动 PPG", act.isStillForPpg(nowMs = base + 40 * 60_000L))
        assertTrue("充电绝不能产出假睡眠", act.drainCompletedSleeps().isEmpty())

        act.updateContext(onWrist = false, charging = false)
        for (m in 40 until 80) {
            feedMinute(act, base + m * 60_000L, ampMs2 = 0.02)
        }
        act.flushCurrent()
        assertEquals(WatchActigraphy.STATE_OFF_WRIST, act.snapshot(base + 80 * 60_000L).activityState)
        assertTrue("摘表绝不能产出假睡眠", act.drainCompletedSleeps().isEmpty())
    }

    @Test
    fun detectsWornSustainedSleepAndToleratesBriefTurnOver() {
        val act = WatchActigraphy(minSleepMinutes = 25)
        val base = 1_764_000_000_000L
        act.updateContext(onWrist = true, charging = false, hrBpm = 58, hrAtMs = base + 10 * 60_000L)

        for (m in 0 until 15) feedMinute(act, base + m * 60_000L, ampMs2 = 0.04, tiltDegOffset = 5.0)
        feedMinute(act, base + 15 * 60_000L, ampMs2 = 0.65, tiltDegOffset = 18.0)
        for (m in 16 until 32) feedMinute(act, base + m * 60_000L, ampMs2 = 0.04, tiltDegOffset = 18.0)
        for (m in 32 until 36) feedMinute(act, base + m * 60_000L, ampMs2 = 2.4, tiltDegOffset = 45.0)
        act.flushCurrent()

        val sleeps = act.drainCompletedSleeps()
        assertEquals("应检出 1 段完整睡眠/小睡", 1, sleeps.size)
        val durMin = (sleeps[0].endMs - sleeps[0].startMs) / 60_000L
        assertTrue("睡眠时长应约 31-32 分钟，实际=$durMin", durMin in 30..33)
        assertEquals("watch_actigraphy", sleeps[0].source)
        assertTrue(act.drainCompletedSleeps().isEmpty())
    }

    @Test
    fun distinguishesStillLightAndActiveForPpgGate() {
        val act = WatchActigraphy()
        val base = 1_764_000_000_000L
        act.updateContext(onWrist = true, charging = false)

        for (m in 0 until 3) feedMinute(act, base + m * 60_000L, ampMs2 = 0.05)
        val snapStill = act.snapshot(base + 3 * 60_000L)
        assertEquals(WatchActigraphy.STATE_STILL, snapStill.activityState)
        assertTrue("静止时允许 PPG", snapStill.recentStillForPpg)
        assertTrue("静止分钟数应 >= 2", snapStill.stillMin >= 2)

        feedMinute(act, base + 3 * 60_000L, ampMs2 = 2.6, tiltDegOffset = 35.0)
        val snapAct = act.snapshot(base + 4 * 60_000L)
        assertEquals(WatchActigraphy.STATE_ACTIVE, snapAct.activityState)
        assertFalse("走路时应拦截 PPG", snapAct.recentStillForPpg)
    }

    @Test
    fun distinguishesWalkingRunningCyclingClimbingAndSignificantMotion() {
        val act = WatchActigraphy()
        val base = 1_764_100_000_000L
        act.updateContext(onWrist = true, charging = false)

        for (m in 0 until 3) feedMinute(act, base + m * 60_000L, ampMs2 = 0.04)
        assertTrue(act.snapshot(base + 3 * 60_000L).stillMin >= 2)
        act.onSignificantMotion(base + 3 * 60_000L + 10_000L)
        assertEquals("起身大幅移动后久坐计数应清零", 0, act.snapshot(base + 3 * 60_000L + 15_000L).stillMin)

        val tWalk = base + 5 * 60_000L
        for (i in 0 until 60) {
            act.onStep(tWalk + i * 600L)
        }
        feedMinute(act, tWalk, ampMs2 = 2.4, tiltDegOffset = 30.0)
        val snapWalk = act.snapshot(tWalk + 40_000L)
        assertEquals(WatchActigraphy.HINT_WALKING, snapWalk.motionHint)
        assertTrue("步频应在 90~110 spm，实际=${snapWalk.cadenceSpm}", snapWalk.cadenceSpm in 85..115)

        act.onPressure(tWalk + 10_000L, 1015.0)
        act.onPressure(tWalk + 40_000L, 1014.5)
        val snapClimb = act.snapshot(tWalk + 42_000L)
        assertEquals(WatchActigraphy.HINT_CLIMBING, snapClimb.motionHint)
        assertTrue("高度变化应约 +4.2m，实际=${snapClimb.altitudeDeltaM}", snapClimb.altitudeDeltaM >= 3.8)

        val tCycle = base + 12 * 60_000L
        val hz = 12
        val g = 9.80665
        for (i in 0 until 30 * hz) {
            val t = tCycle + i * 1000L / hz
            val vib = 1.2 * sin(2.0 * PI * 4.5 * i / hz)
            act.onAccel(t, 0.2f, 0.1f, (g + vib).toFloat())
        }
        val snapCycle = act.snapshot(tCycle + 30_000L)
        assertEquals("握把微震+零步频应判为 cycling_like，实际=${snapCycle}", WatchActigraphy.HINT_CYCLING_LIKE, snapCycle.motionHint)
        assertEquals(0, snapCycle.cadenceSpm)
        assertTrue("手腕倾角变化应很小，实际=${snapCycle.angleDeltaDeg}", snapCycle.angleDeltaDeg < 10.0)

        val tRun = base + 20 * 60_000L
        for (i in 0 until 80) {
            act.onStep(tRun + i * 375L)
        }
        val snapRun = act.snapshot(tRun + 30_000L)
        assertEquals(WatchActigraphy.HINT_RUNNING, snapRun.motionHint)
        assertTrue("跑步步频应 >= 140，实际=${snapRun.cadenceSpm}", snapRun.cadenceSpm >= 140)
    }
}
