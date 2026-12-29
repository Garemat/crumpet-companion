package io.github.garemat.crumpet.push

import io.github.garemat.crumpet.notify.NotificationReader
import android.util.Log
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import io.github.garemat.crumpet.MainActivity
import io.github.garemat.crumpet.R
import io.github.garemat.crumpet.audio.VoiceSession
import io.github.garemat.crumpet.data.FileInbox
import io.github.garemat.crumpet.data.Prefs
import io.github.garemat.crumpet.geo.PresenceWorker
import io.github.garemat.crumpet.net.Net
import io.github.garemat.crumpet.sync.CalendarSyncWorker
import io.github.garemat.crumpet.sync.SyncWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Holds the gateway connection open over the VPN so Crumpet's proactive messages arrive as
 *  notifications — no Firebase. The persistent "connected" notification is the visible cost. */
class PresenceService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // The single connection + notification loop. start() can be called many times (pairing
    // changes, START_STICKY redelivery); without this guard each call stacked another WS
    // connection AND another frame collector → duplicate push notifications.
    private var connectionJob: kotlinx.coroutines.Job? = null

    // Collapse the reconnect backoff the moment Android says connectivity (e.g. the VPN) is back,
    // instead of waiting out a multi-minute backoff window.
    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { Net.retryNow() }
    }
    private var callbackRegistered = false
    private val screen by lazy { ScreenWatch(applicationContext).also { it.start() } }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureChannels(this)
        screen  // watching from now on, connected or not
        ServiceCompat.startForeground(
            this, ONGOING_ID, ongoingNotification(),
            if (android.os.Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0,
        )
        if (!callbackRegistered) {
            runCatching {
                getSystemService(ConnectivityManager::class.java)
                    .registerDefaultNetworkCallback(networkCallback)
                callbackRegistered = true
            }
        }
        connectionJob?.cancel()  // tear down any prior loop/collector → exactly one connection
        connectionJob = scope.launch {
            val prefs = Prefs(applicationContext)
            val (base, token, _) = prefs.config()
            launch { Net.maintain(base, token, prefs) }
            launch {
                // On each reconnect, kick a health sync (throttled inside syncOnce) rather than
                // waiting up to 3h for the periodic worker — data lands right after downtime.
                // Calendar rides the same signal: queued adds/deletes drain the moment the
                // brain is reachable again, and the cache window refreshes.
                var wasConnected = false
                Net.connected.collect { now ->
                    if (now && !wasConnected) {
                        SyncWorker.syncOnce(applicationContext)
                        CalendarSyncWorker.kick(applicationContext)
                        // Presence events queued while the tunnel was down drain now too.
                        PresenceWorker.kick(applicationContext)
                        screen.tell()
                    }
                    wasConnected = now
                }
            }
            Net.frames.collect { frame ->
                when {
                    frame.type == "push" && !frame.text.isNullOrBlank() -> {
                        frame.pushId?.let { Net.ack(it) }             // confirm receipt
                        postPush(frame.pushId ?: frame.text.hashCode(), frame.text, frame.screen.orEmpty())
                    }
                    frame.type == "dismiss" -> frame.pushId?.let {    // read elsewhere → cancel here
                        NotificationManagerCompat.from(this@PresenceService).cancel(it)
                    }
                    // A file offer with no UI alive: fetch-and-store now (fetching marks it
                    // delivered, so the brain stops re-offering). The ViewModel weaves stored
                    // files into the chat on next open; no notification — the accompanying
                    // push/reply text is the announcement.
                    frame.type == "file" -> frame.fileId?.let { id ->
                        scope.launch {
                            FileInbox.obtain(
                                applicationContext, Prefs(applicationContext),
                                id, frame.name ?: "file", frame.caption ?: "",
                                frame.mime ?: "application/octet-stream",
                            )
                        }
                    }
                    // A device action ("let's head to work" → navigate). Runs here because this
                    // collector is the one that's alive whenever the WS is — and the ack must be
                    // honest, so any failure (unknown verb, no handler, backgrounded) nacks.
                    // Launched so a slow verb (wake_spotify's service bind) can't stall the
                    // collector and delay pushes/files behind it.
                    frame.type == "action" -> frame.actionId?.let { id ->
                        scope.launch {
                            // "What have I missed?" is answered with data, not an ack.
                            if (frame.verb == "notifications") {
                                runCatching {
                                    Net.postNotifications(base, token, id, NotificationReader.read(applicationContext))
                                }.onFailure { Log.w("PresenceService", "notifications not sent", it) }
                                return@launch
                            }
                            // What has come in since a moment (query, epoch millis), kept or still waiting.
                            if (frame.verb == "messages") {
                                runCatching {
                                    val since = frame.query?.toLongOrNull() ?: 0L
                                    Net.postMessages(base, token, id, NotificationReader.messages(applicationContext, since))
                                }.onFailure { Log.w("PresenceService", "messages not sent", it) }
                                return@launch
                            }
                            // Whose number goes with a name, for a text they've asked for.
                            if (frame.verb == "contacts") {
                                runCatching {
                                    Net.postContacts(base, token, id, Texts.contacts(applicationContext, frame.query.orEmpty()))
                                }.onFailure { Log.w("PresenceService", "contacts not sent", it) }
                                return@launch
                            }
                            // No answer when it can't tell if it went: "it didn't" would have it sent again.
                            if (frame.verb == "text" || frame.verb == "reply") {
                                val what = frame.query.orEmpty()
                                val went = if (frame.verb == "text") Texts.send(applicationContext, what) else NotificationReader.reply(applicationContext, what)
                                went?.let { Net.ackAction(id, it) }
                                return@launch
                            }
                            // Which chats have a reply box to use.
                            if (frame.verb == "chats") {
                                runCatching {
                                    Net.postChats(base, token, id, NotificationReader.chats(applicationContext))
                                }.onFailure { Log.w("PresenceService", "chats not sent", it) }
                                return@launch
                            }
                            val ok = runCatching { ActionRunner.run(applicationContext, frame) }
                                .getOrDefault(Ran.No)
                            Net.ackAction(id, ok == Ran.Yes, onceUnlocked = ok == Ran.OnceUnlocked)
                        }
                    }
                }
            }
        }
        return START_STICKY
    }

    /** The user swiped the app out of recents. This process (the WS foreground service)
     *  survives that, and so would a reply mid-playback — a long answer kept talking to
     *  an empty room (field report 2026-07-15). Swiping the app away is as clear a
     *  "stop talking" as exists; the reply text is in the chat thread either way. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        VoiceSession.interrupt()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        if (callbackRegistered) {
            runCatching {
                getSystemService(ConnectivityManager::class.java)
                    .unregisterNetworkCallback(networkCallback)
            }
            callbackRegistered = false
        }
        screen.stop()
        scope.cancel()
        super.onDestroy()
    }

    private fun ongoingNotification(): Notification =
        NotificationCompat.Builder(this, ONGOING_CHANNEL)
            .setContentTitle("Crumpet")
            .setContentText("Connected — listening for your nudges")
            .setSmallIcon(R.drawable.ic_notification)
            .setOngoing(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_DEFERRED)
            .setContentIntent(openApp())
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .build()

    private fun postPush(notifId: Int, text: String, screen: String) {
        if (NotificationManagerCompat.from(this).areNotificationsEnabled()) {
            val n = NotificationCompat.Builder(this, PUSH_CHANNEL)
                .setContentTitle("Crumpet")
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setSmallIcon(R.drawable.ic_notification)
                .setAutoCancel(true)
                .setContentIntent(openApp(screen))
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                // Nudges can be presence-derived ("saw you leave the gym") — content stays
                // off the lock screen (crumpet docs/backlog/presence.md threat model).
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .build()
            NotificationManagerCompat.from(this).notify(notifId, n)
        }
    }

    /** [screen]: a MainActivity route to land on. It's in the request code too, as Android ignores extras when it matches intents. */
    private fun openApp(screen: String = ""): PendingIntent = PendingIntent.getActivity(
        this, screen.hashCode(),
        Intent(this, MainActivity::class.java).apply {
            if (screen.isNotEmpty()) putExtra(MainActivity.EXTRA_ROUTE, screen).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        },
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    companion object {
        private const val ONGOING_ID = 1
        const val ONGOING_CHANNEL = "crumpet_presence"
        const val PUSH_CHANNEL = "crumpet_push"

        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, PresenceService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, PresenceService::class.java))
        }

        fun ensureChannels(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(ONGOING_CHANNEL, "Connection",
                    NotificationManager.IMPORTANCE_MIN),
            )
            nm.createNotificationChannel(
                NotificationChannel(PUSH_CHANNEL, "Crumpet messages",
                    NotificationManager.IMPORTANCE_DEFAULT),
            )
        }
    }
}
