package com.partita.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivateAudioPolicyTest {

    @Test
    fun scoWithPhoneModelAndWatchIsNeverPrivate() {
        assertFalse(
            PrivateAudioPolicy.isPrivateMediaOutput(
                PrivateAudioPolicy.TYPE_BLUETOOTH_SCO,
                "V9999A",
                "V9999A",
            ),
        )
        assertFalse(
            PrivateAudioPolicy.isPrivateMediaOutput(
                PrivateAudioPolicy.TYPE_BLUETOOTH_SCO,
                "Sample Watch 3",
                "V9999A",
            ),
        )
        assertFalse(
            PrivateAudioPolicy.isPrivateMediaOutput(
                PrivateAudioPolicy.TYPE_BLUETOOTH_A2DP,
                "V9999A",
                "V9999A",
            ),
        )
        assertNull(PrivateAudioPolicy.classifyWirelessMediaOutput("V9999A", "V9999A"))
        assertEquals("wearable", PrivateAudioPolicy.classifyWirelessMediaOutput("Sample Watch X", "V9999A"))
    }

    @Test
    fun bluetoothSpeakerAndCarAudioAreRejected() {
        assertFalse(
            PrivateAudioPolicy.isPrivateMediaOutput(
                PrivateAudioPolicy.TYPE_BLUETOOTH_A2DP,
                "JBL Speaker",
                "SM-S9999",
            ),
        )
        assertFalse(
            PrivateAudioPolicy.isPrivateMediaOutput(
                PrivateAudioPolicy.TYPE_BLUETOOTH_A2DP,
                "车载蓝牙",
                "SM-S9999",
            ),
        )
        assertFalse(
            PrivateAudioPolicy.isPrivateMediaOutput(
                PrivateAudioPolicy.TYPE_BLE_SPEAKER,
                "客厅音箱",
                "SM-S9999",
            ),
        )
    }

    @Test
    fun realA2dpAndWiredHeadsetsAreAllowed() {
        assertTrue(
            PrivateAudioPolicy.isPrivateMediaOutput(
                PrivateAudioPolicy.TYPE_BLUETOOTH_A2DP,
                "Sample Buds Pro",
                "V9999A",
            ),
        )
        assertTrue(
            PrivateAudioPolicy.isPrivateMediaOutput(
                PrivateAudioPolicy.TYPE_BLE_HEADSET,
                "Sample Air 2",
                "V9999A",
            ),
        )
        assertTrue(
            PrivateAudioPolicy.isPrivateMediaOutput(
                PrivateAudioPolicy.TYPE_WIRED_HEADSET,
                "V9999A",
                "V9999A",
            ),
        )
        assertTrue(
            PrivateAudioPolicy.isPrivateMediaOutput(
                PrivateAudioPolicy.TYPE_USB_HEADSET,
                "V9999A",
                "V9999A",
            ),
        )
    }

    @Test
    fun routedOutputsMustBeExclusivelyPrivate() {
        assertFalse(
            PrivateAudioPolicy.isRoutedExclusivelyToPrivateHeadset(
                emptyList(),
                "V9999A",
            ),
        )
        assertFalse(
            PrivateAudioPolicy.isRoutedExclusivelyToPrivateHeadset(
                listOf(
                    PrivateAudioPolicy.OutputInfo(PrivateAudioPolicy.TYPE_BUILTIN_SPEAKER, "V9999A"),
                ),
                "V9999A",
            ),
        )
        assertFalse(
            PrivateAudioPolicy.isRoutedExclusivelyToPrivateHeadset(
                listOf(
                    PrivateAudioPolicy.OutputInfo(PrivateAudioPolicy.TYPE_BLUETOOTH_A2DP, "Sample Buds Pro"),
                    PrivateAudioPolicy.OutputInfo(PrivateAudioPolicy.TYPE_BUILTIN_SPEAKER, "V9999A"),
                ),
                "V9999A",
            ),
        )
        assertTrue(
            PrivateAudioPolicy.isRoutedExclusivelyToPrivateHeadset(
                listOf(
                    PrivateAudioPolicy.OutputInfo(PrivateAudioPolicy.TYPE_BLUETOOTH_A2DP, "Sample Buds Pro"),
                ),
                "V9999A",
            ),
        )
    }
}
