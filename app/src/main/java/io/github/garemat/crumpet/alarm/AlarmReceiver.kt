package io.github.garemat.crumpet.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat

/** Android says it's time, or that it has forgotten the alarms (restart, update, clock changed). Runs in the ":alarm" process. */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == RING) {
            intent.getStringExtra(AlarmStore.KEY)?.let { ring(context, it) }
            return
        }
        val now = System.currentTimeMillis()
        val missed = AlarmStore.again(context)
        val (late, gone) = missed.partition { now - it.at < STILL_WORTH_IT_MS && !it.timer }
        gone.forEach { AlarmNotes.missed(context, it) }
        late.maxByOrNull { it.at }?.let { start(context, it) }  // it was restarting just then
    }

    private fun ring(context: Context, key: String) {
        AlarmStore.take(context, key)?.let { start(context, it) }
    }

    private fun start(context: Context, alarm: Alarm) {
        try {
            ContextCompat.startForegroundService(context, RingService.intent(context, alarm))
        } catch (e: RuntimeException) {
            Log.e("AlarmReceiver", "couldn't start ringing", e)
            AlarmNotes.loud(context, alarm)
        }
    }

    companion object {
        const val RING = "crumpet.RING"
        private const val STILL_WORTH_IT_MS = 30 * 60_000L
    }
}
