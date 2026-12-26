package io.github.garemat.crumpet.push

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import io.github.garemat.crumpet.data.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Connects again after the phone restarts (once it's been unlocked) or the app is updated. Both stop the service, and
 *  otherwise nothing would arrive until the app was opened: the assistant starts it too, but GrapheneOS drops that on a restart. */
class StartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val app = context.applicationContext
        val done = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val (base, token, _) = Prefs(app).config()
                if (base.isNotBlank() && token.isNotBlank()) PresenceService.start(app)
            } catch (e: Exception) {
                Log.w("StartReceiver", "couldn't connect", e)
            } finally {
                done.finish()
            }
        }
    }
}
