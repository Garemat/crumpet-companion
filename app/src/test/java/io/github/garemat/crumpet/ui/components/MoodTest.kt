package io.github.garemat.crumpet.ui.components

import io.github.garemat.crumpet.audio.VoiceState
import org.junit.Assert.assertEquals
import org.junit.Test

class MoodTest {
    private fun mood(connected: Boolean = true, listening: Boolean = false, voice: VoiceState = VoiceState.Idle, busy: Boolean = false) =
        moodOf(connected, listening, voice, busy)

    @Test fun restingUnlessSomethingHappens() {
        assertEquals(Mood.Resting, mood())
        assertEquals(Mood.Offline, mood(connected = false))
        assertEquals(Mood.Thinking, mood(busy = true))
    }

    @Test fun thisPhonesOwnTalkComesFirst() {
        assertEquals(Mood.Speaking, mood(voice = VoiceState.Speaking, busy = true))
        assertEquals(Mood.Listening, mood(listening = true, voice = VoiceState.Speaking))
        assertEquals(Mood.Listening, mood(voice = VoiceState.Recording))
        assertEquals(Mood.Thinking, mood(voice = VoiceState.Thinking))
    }
}
