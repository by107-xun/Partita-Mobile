package com.partita.phone

object WatchMicPolicy {
    enum class Mode {
        NORMAL,
        NIGHT_QUIET,
        PAUSE,
    }

    const val NIGHT_STILL_MIN = 10
    const val MORNING_SLEEP_STILL_MIN = 30
    const val NAP_STILL_MIN = 25
    const val NIGHT_DARK_LUX = 15f
    const val NAP_DARK_LUX = 10f

    fun evaluate(
        hour: Int,
        screenOn: Boolean,
        charging: Boolean,
        onWrist: Boolean?,
        activityState: String,
        stillMin: Int,
        ambientLux: Float?,
        meetingOn: Boolean,
        liveOn: Boolean,
    ): Mode {
        if (meetingOn || liveOn) return Mode.NORMAL

        if (charging || onWrist == false || activityState == "off_wrist") {
            return Mode.PAUSE
        }

        if (screenOn) return Mode.NORMAL

        val isStill = activityState == "still"
        if (hour !in 9..22) {
            if (isStill || stillMin >= NIGHT_STILL_MIN || (ambientLux != null && ambientLux <= NIGHT_DARK_LUX)) {
                return Mode.NIGHT_QUIET
            }
            return Mode.NORMAL
        }

        if (hour in 9..13 && isStill && stillMin >= MORNING_SLEEP_STILL_MIN) {
            return Mode.NIGHT_QUIET
        }

        if (isStill && stillMin >= NAP_STILL_MIN && ambientLux != null && ambientLux <= NAP_DARK_LUX) {
            return Mode.NIGHT_QUIET
        }

        return Mode.NORMAL
    }
}
