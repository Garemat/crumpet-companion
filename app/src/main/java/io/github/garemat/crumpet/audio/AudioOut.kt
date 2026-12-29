package io.github.garemat.crumpet.audio

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

/** Whether he's heard through something other than the phone itself. */
object AudioOut {
    private val PHONE = setOf(
        AudioDeviceInfo.TYPE_BUILTIN_EARPIECE, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE,
        AudioDeviceInfo.TYPE_TELEPHONY, AudioDeviceInfo.TYPE_REMOTE_SUBMIX, AudioDeviceInfo.TYPE_FM, AudioDeviceInfo.TYPE_BUS,
    )

    /** Anything not known to be the phone counts: a new sort of earphone shouldn't put private words on a screen. */
    fun isOther(type: Int) = type !in PHONE && type != AudioDeviceInfo.TYPE_UNKNOWN

    /** Earphones, a headset, a hearing aid, a car or a speaker is connected. Changes as they come and go. */
    fun other(context: Context): Flow<Boolean> = callbackFlow {
        val manager = context.getSystemService(AudioManager::class.java)
        fun look() { trySend(manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { isOther(it.type) }) }
        val changed = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>?) = look()
            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>?) = look()
        }
        look()
        manager.registerAudioDeviceCallback(changed, Handler(Looper.getMainLooper()))
        awaitClose { manager.unregisterAudioDeviceCallback(changed) }
    }.distinctUntilChanged()
}
