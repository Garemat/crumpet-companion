package io.github.garemat.crumpet.car

import io.github.garemat.crumpet.audio.VoiceState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarTest {
    @After fun out() = Car.now(connected = false, locked = true)

    @Test fun `a car alone doesn't open a locked phone`() {
        Car.now(connected = true, locked = true)
        assertTrue(Car.connected)
        assertFalse(Car.trusted)
    }

    @Test fun `once unlocked it stays open for the drive, and no longer`() {
        Car.now(connected = true, locked = false)
        Car.now(connected = true, locked = true)
        assertTrue(Car.trusted)
        Car.now(connected = false, locked = false)
        assertFalse(Car.trusted)
        Car.now(connected = true, locked = true)  // the next drive
        assertFalse(Car.trusted)
    }

    @Test fun `what he looks like`() {
        assertEquals(Look.Listening, lookOf(hearing = true, VoiceState.Speaking))
        assertEquals(Look.Listening, lookOf(hearing = false, VoiceState.Recording))
        assertEquals(Look.Speaking, lookOf(hearing = false, VoiceState.Speaking))
        assertEquals(Look.Resting, lookOf(hearing = false, VoiceState.Idle))
    }
}
