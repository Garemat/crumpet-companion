package io.github.garemat.crumpet.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import io.github.garemat.crumpet.assist.Ear
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/** Turns music down for as long as he's being talked to, not only while he talks: he hears better, and they can hear that he's listening. */
object Duck {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    fun watch(context: Context) {
        val am = context.applicationContext.getSystemService(AudioManager::class.java)
        val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .build()
        var down = false
        scope.launch {
            combine(Ear.conversing, VoiceSession.state) { talking, state -> talking || state != VoiceState.Idle }.distinctUntilChanged().collect { want ->
                if (want) down = runCatching { am.requestAudioFocus(focus) }.isSuccess
                else if (down) { down = false; am.abandonAudioFocusRequest(focus) }
            }
        }
    }
}
