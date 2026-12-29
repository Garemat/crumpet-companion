package io.github.garemat.crumpet.audio

import android.media.AudioDeviceInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SayingTest {
    private val lines = listOf(Saying.Line("The kettle's on.", 0), Saying.Line("It needs five minutes yet.", 48_000))
    private fun at(position: Long) = Saying.soFar(lines, position, 24_000)

    @Test fun `his words keep up with his voice, a whole word at a time`() {
        assertEquals("The", at(0))
        assertEquals("The kettle's", at(12_000))
        assertEquals("The kettle's on.", at(40_000))
    }

    @Test fun `a sentence sent early waits until it is heard`() {
        assertEquals("The kettle's on.", at(47_999))
        assertEquals("It", at(48_000))
    }

    @Test fun `nothing before the first sound`() = assertEquals("", Saying.soFar(emptyList(), 100, 24_000))

    @Test fun `earphones count, the phone's own speaker doesn't`() {
        for (type in listOf(AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_HEARING_AID)) assertTrue(AudioOut.isOther(type))
        for (type in listOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_BUILTIN_EARPIECE, AudioDeviceInfo.TYPE_TELEPHONY))
            assertFalse(AudioOut.isOther(type))
    }
}
