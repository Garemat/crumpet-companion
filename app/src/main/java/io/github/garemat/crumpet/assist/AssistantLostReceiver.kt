package io.github.garemat.crumpet.assist

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.role.RoleManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import io.github.garemat.crumpet.R

/** A phone with no default speech recogniser (normal on GrapheneOS) drops a third-party assistant
 *  on every restart, while its settings still show it as chosen (GrapheneOS issue 9145). Crumpet
 *  goes deaf with nothing to see, so say so. */
class AssistantLostReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED || !isLost(context)) return
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Assistant problems", NotificationManager.IMPORTANCE_DEFAULT))
        nm.notify(ID, Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("Crumpet isn't listening")
            .setContentText(HOW)
            .setStyle(Notification.BigTextStyle().bigText(HOW))
            .setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(
                context, 0, Intent(Settings.ACTION_VOICE_INPUT_SETTINGS), PendingIntent.FLAG_IMMUTABLE))
            .build())
    }

    companion object {
        private const val CHANNEL = "assistant_lost"
        private const val ID = 4107
        const val HOW = "The restart cleared your phone's assistant, though it still shows Crumpet. " +
            "Choose None, then Crumpet again."

        /** Android shows Crumpet as the assistant but isn't running him. */
        fun isLost(context: Context): Boolean =
            Build.VERSION.SDK_INT >= 29 &&
                context.getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_ASSISTANT) &&
                !CrumpetInteractionService.isAssistant(context)
    }
}
