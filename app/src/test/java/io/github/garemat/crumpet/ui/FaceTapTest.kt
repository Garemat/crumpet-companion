package io.github.garemat.crumpet.ui

import io.github.garemat.crumpet.audio.VoiceState
import org.junit.Assert.assertEquals
import org.junit.Test

class FaceTapTest {
    @Test fun aTapStartsHimOrStopsHim() {
        assertEquals(Tap.Listen, onTap(conversing = false, voice = VoiceState.Idle))
        assertEquals(Tap.Stop, onTap(conversing = true, voice = VoiceState.Idle))  // listening, or between two turns
        for (busy in listOf(VoiceState.Recording, VoiceState.Thinking, VoiceState.Speaking))
            assertEquals(Tap.Stop, onTap(conversing = false, voice = busy))
    }
}
