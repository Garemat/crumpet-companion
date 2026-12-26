package io.github.garemat.crumpet.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.garemat.crumpet.net.Net

/** "Turn off" on the note about an alarm he set. In the app's own process, so the brain hears too. */
class AlarmOffReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val key = intent.getStringExtra(AlarmStore.KEY) ?: return
        AlarmStore.turn(context, key, on = false)
        AlarmNotes.drop(context, key)
        Net.alarm(key, on = false)
    }
}
