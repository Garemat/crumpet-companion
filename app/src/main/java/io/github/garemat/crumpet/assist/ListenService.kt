package io.github.garemat.crumpet.assist

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import io.github.garemat.crumpet.MainActivity
import io.github.garemat.crumpet.R
import io.github.garemat.crumpet.data.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** "Hey crumpet" around the clock: holds the [Ear] open with the app closed and the screen off.
 *  Audio is checked on the phone and only sent after the wake word. The notification (with Pause)
 *  and Android's green mic dot are the visible cost; battery is the invisible one. */
class ListenService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            ServiceCompat.startForeground(
                this, ID, notification(),
                if (Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0,
            )
        } catch (e: Exception) {
            // Android refuses a background mic start unless we're the assistant. Not worth a crash.
            Log.w("ListenService", "not allowed to listen now", e)
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_PAUSE) {
            setEnabled(applicationContext, false)
            return START_NOT_STICKY
        }
        Ear.hold(this, Ear.Holder.Background)
        // Not sticky: a system restart arrives without mic rights. The assistant service, which
        // Android does restart, brings this back (CrumpetInteractionService.onReady).
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        Ear.release(Ear.Holder.Background)
        super.onDestroy()
    }

    private fun notification() = NotificationCompat.Builder(this, CHANNEL)
        .setContentTitle("Listening for \"hey crumpet\"")
        .setSmallIcon(R.drawable.ic_launcher_foreground)
        .setOngoing(true)
        .setPriority(NotificationCompat.PRIORITY_MIN)
        .setContentIntent(PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
        .addAction(0, "Pause", PendingIntent.getService(
            this, 1, Intent(this, ListenService::class.java).setAction(ACTION_PAUSE),
            PendingIntent.FLAG_IMMUTABLE))
        .build()

    companion object {
        private const val ID = 4
        private const val CHANNEL = "crumpet_listening"
        private const val ACTION_PAUSE = "io.github.garemat.crumpet.PAUSE_LISTENING"
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

        fun start(context: Context) {
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, "Always listening", NotificationManager.IMPORTANCE_MIN))
            runCatching {
                ContextCompat.startForegroundService(context, Intent(context, ListenService::class.java))
            }.onFailure { Log.w("ListenService", "couldn't start", it) }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, ListenService::class.java))
        }

        /** The one switch behind the settings toggle, the notification and the quick tile. */
        fun setEnabled(context: Context, on: Boolean) {
            val app = context.applicationContext
            scope.launch {
                Prefs(app).setAlwaysListen(on)
                if (on) start(app) else stop(app)
            }
        }
    }
}

/** Quick Settings tile: pause or resume always-listening without opening the app. */
class ListenTile : TileService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private fun show(on: Boolean) {
        qsTile?.apply {
            state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            updateTile()
        }
    }

    override fun onStartListening() {
        scope.launch { show(Prefs(applicationContext).alwaysListen.first()) }
    }

    override fun onClick() {
        scope.launch {
            val on = !Prefs(applicationContext).alwaysListen.first()
            if (on && !CrumpetInteractionService.hasMic(applicationContext)) return@launch
            ListenService.setEnabled(applicationContext, on)
            show(on)
        }
    }
}
