package io.github.garemat.crumpet.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.garemat.crumpet.assist.Ear
import io.github.garemat.crumpet.audio.VoiceState
import io.github.garemat.crumpet.ui.AppViewModel

/** What he's doing, for the small picture of him. This phone's own talk comes first. */
fun moodOf(connected: Boolean, listening: Boolean, voice: VoiceState, busy: Boolean) = when {
    listening || voice == VoiceState.Recording -> Mood.Listening
    voice == VoiceState.Speaking -> Mood.Speaking
    voice == VoiceState.Thinking || busy -> Mood.Thinking
    connected -> Mood.Resting
    else -> Mood.Offline
}

@Composable
fun crumpetMood(vm: AppViewModel): Mood {
    val connected by vm.connected.collectAsStateWithLifecycle()
    val listening by Ear.listening.collectAsStateWithLifecycle()
    val voice by vm.voiceState.collectAsStateWithLifecycle()
    val thinking by vm.thinking.collectAsStateWithLifecycle()
    val activity by vm.activity.collectAsStateWithLifecycle()
    return moodOf(connected, listening, voice, thinking || activity != null)
}
