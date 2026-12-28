package com.partita.phone

import org.junit.Assert.assertEquals
import org.junit.Test

class WatchMicPolicyTest {

    @Test
    fun chargingOrOffWristPausesUnlessManualMeetingOrLive() {
        assertEquals(
            WatchMicPolicy.Mode.PAUSE,
            WatchMicPolicy.evaluate(
                hour = 14, screenOn = false, charging = true, onWrist = false,
                activityState = "charging", stillMin = 0, ambientLux = 120f,
                meetingOn = false, liveOn = false,
            ),
        )
        assertEquals(
            WatchMicPolicy.Mode.PAUSE,
            WatchMicPolicy.evaluate(
                hour = 15, screenOn = false, charging = false, onWrist = false,
                activityState = "off_wrist", stillMin = 5, ambientLux = 200f,
                meetingOn = false, liveOn = false,
            ),
        )
        assertEquals(
            WatchMicPolicy.Mode.NORMAL,
            WatchMicPolicy.evaluate(
                hour = 15, screenOn = false, charging = false, onWrist = false,
                activityState = "off_wrist", stillMin = 20, ambientLux = 200f,
                meetingOn = true, liveOn = false,
            ),
        )
    }

    @Test
    fun nightSleepAndLateMorningSleepEngageNightQuiet() {
        assertEquals(
            WatchMicPolicy.Mode.NIGHT_QUIET,
            WatchMicPolicy.evaluate(
                hour = 3, screenOn = false, charging = false, onWrist = true,
                activityState = "still", stillMin = 40, ambientLux = 0f,
                meetingOn = false, liveOn = false,
            ),
        )
        assertEquals(
            WatchMicPolicy.Mode.NIGHT_QUIET,
            WatchMicPolicy.evaluate(
                hour = 10, screenOn = false, charging = false, onWrist = true,
                activityState = "still", stillMin = 45, ambientLux = 25f,
                meetingOn = false, liveOn = false,
            ),
        )
        assertEquals(
            WatchMicPolicy.Mode.NORMAL,
            WatchMicPolicy.evaluate(
                hour = 10, screenOn = false, charging = false, onWrist = true,
                activityState = "light", stillMin = 0, ambientLux = 80f,
                meetingOn = false, liveOn = false,
            ),
        )
        assertEquals(
            WatchMicPolicy.Mode.NORMAL,
            WatchMicPolicy.evaluate(
                hour = 3, screenOn = true, charging = false, onWrist = true,
                activityState = "still", stillMin = 60, ambientLux = 0f,
                meetingOn = false, liveOn = false,
            ),
        )
    }

    @Test
    fun awakeLateNightAndNormalDaytimeStayNormal() {
        assertEquals(
            WatchMicPolicy.Mode.NORMAL,
            WatchMicPolicy.evaluate(
                hour = 23, screenOn = false, charging = false, onWrist = true,
                activityState = "light", stillMin = 2, ambientLux = 80f,
                meetingOn = false, liveOn = false,
            ),
        )
        assertEquals(
            WatchMicPolicy.Mode.NORMAL,
            WatchMicPolicy.evaluate(
                hour = 15, screenOn = false, charging = false, onWrist = true,
                activityState = "still", stillMin = 45, ambientLux = 120f,
                meetingOn = false, liveOn = false,
            ),
        )
        assertEquals(
            WatchMicPolicy.Mode.NIGHT_QUIET,
            WatchMicPolicy.evaluate(
                hour = 14, screenOn = false, charging = false, onWrist = true,
                activityState = "still", stillMin = 30, ambientLux = 3f,
                meetingOn = false, liveOn = false,
            ),
        )
    }
}
