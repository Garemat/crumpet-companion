package io.github.garemat.crumpet.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import io.github.garemat.crumpet.net.Net

/** One started or stopped making a noise. From the process that rings to the app's own, which is the one that talks to the brain: his other faces hop along. */
class RingNews : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Net.ringing(intent.getBooleanExtra(ON, false), intent.getLongExtra(AT, 0), intent.getStringExtra(LABEL).orEmpty())
    }

    companion object {
        private const val ON = "on"
        private const val AT = "at"
        private const val LABEL = "label"

        fun tell(context: Context, alarm: Alarm?) {
            runCatching {
                context.sendBroadcast(Intent(context, RingNews::class.java).putExtra(ON, alarm != null)
                    .putExtra(AT, System.currentTimeMillis()).putExtra(LABEL, alarm?.label.orEmpty()).addFlags(Intent.FLAG_RECEIVER_FOREGROUND))
            }.onFailure { Log.w("RingNews", "couldn't pass it on", it) }
        }
    }
}
