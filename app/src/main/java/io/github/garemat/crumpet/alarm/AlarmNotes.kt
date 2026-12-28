package io.github.garemat.crumpet.alarm

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import android.text.format.DateFormat
import androidx.core.app.NotificationCompat
import io.github.garemat.crumpet.MainActivity
import io.github.garemat.crumpet.R
import java.util.Date

/** The notifications that go with an alarm. */
object AlarmNotes {
    const val RINGING_ID = 4201
    private const val RINGING = "alarm_ringing"  // silent: RingService makes the noise
    private const val LOUD = "alarm_loud"        // for when it couldn't start
    private const val QUIET = "alarm_quiet"

    fun time(context: Context, at: Long): String = DateFormat.getTimeFormat(context).format(Date(at))

    fun ringing(context: Context, alarm: Alarm): Notification = note(context, RINGING, alarm)
        .setOngoing(true)
        .setFullScreenIntent(screen(context, alarm), true)
        .setContentIntent(screen(context, alarm))
        .addAction(0, "Stop", service(context, RingService.STOP))
        // Android lets it be swiped away though it's ongoing, and then the noise went on with nothing left to stop it.
        .setDeleteIntent(service(context, if (alarm.timer) RingService.STOP else RingService.SNOOZE))
        .apply { if (!alarm.timer) addAction(0, "Snooze", service(context, RingService.SNOOZE)) }
        .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        .build()

    fun loud(context: Context, alarm: Alarm) = post(context, alarm.key.hashCode(),
        note(context, LOUD, alarm).setFullScreenIntent(open(context), true).setAutoCancel(true).build().apply { flags = flags or Notification.FLAG_INSISTENT })

    fun missed(context: Context, alarm: Alarm) = post(context, alarm.key.hashCode(),
        note(context, QUIET, alarm).setContentTitle("Missed: ${alarm.label}").setContentText("It was due at ${time(context, alarm.at)}.")
            .setCategory(NotificationCompat.CATEGORY_REMINDER).setContentIntent(open(context)).setAutoCancel(true).build())

    /** One he worked out late at night: seen, not heard. */
    fun heSet(context: Context, alarm: Alarm) = post(context, alarm.key.hashCode(),
        note(context, QUIET, alarm).setContentTitle("Alarm set for ${time(context, alarm.at)}")
            .setContentText(alarm.why.replaceFirstChar { it.uppercase() })
            .setCategory(NotificationCompat.CATEGORY_STATUS).setContentIntent(open(context)).setAutoCancel(true)
            .addAction(0, "Turn off", PendingIntent.getBroadcast(
                context, 0,
                Intent(context, AlarmOffReceiver::class.java).setData(Uri.fromParts("crumpet", alarm.key, null)).putExtra(AlarmStore.KEY, alarm.key),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .build())

    fun drop(context: Context, key: String) = context.getSystemService(NotificationManager::class.java).cancel(key.hashCode())

    private fun note(context: Context, channel: String, alarm: Alarm): NotificationCompat.Builder {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(when (channel) {
            RINGING -> NotificationChannel(RINGING, "Alarms ringing", NotificationManager.IMPORTANCE_HIGH).apply { setSound(null, null) }
            LOUD -> NotificationChannel(LOUD, "Alarms, if ringing fails", NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
            }
            else -> NotificationChannel(QUIET, "Alarms he set, or that were missed", NotificationManager.IMPORTANCE_LOW)
        })
        return NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(alarm.label.ifBlank { "Alarm" })
            .setContentText(time(context, System.currentTimeMillis()))
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(if (channel == QUIET) NotificationCompat.PRIORITY_LOW else NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
    }

    private fun post(context: Context, id: Int, note: Notification) =
        context.getSystemService(NotificationManager::class.java).notify(id, note)

    private fun screen(context: Context, alarm: Alarm) = PendingIntent.getActivity(
        context, 0, RingActivity.intent(context, alarm), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun open(context: Context) =
        PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)

    private fun service(context: Context, action: String) = PendingIntent.getService(
        context, 0, Intent(context, RingService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE)
}
