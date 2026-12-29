package io.github.garemat.crumpet.alarm

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import androidx.core.app.ServiceCompat
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.sin

/** Makes the noise, until it's stopped. In the ":alarm" process, away from the rest of the app. */
class RingService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private var alarm: Alarm? = null
    private var player: MediaPlayer? = null
    private var tone: AudioTrack? = null
    private var wake: PowerManager.WakeLock? = null
    private var volumeBefore: Int? = null
    private var loudness = 0f

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            STOP -> finish()
            SNOOZE -> snooze()
            else -> {
                val next = intent?.let(::read)
                if (next == null) finish() else ring(next)
            }
        }
        return START_REDELIVER_INTENT  // killed while ringing: ring again
    }

    private fun ring(next: Alarm) {
        current = next  // before the notification, which brings up the screen that looks at it
        ServiceCompat.startForeground(this, AlarmNotes.RINGING_ID, AlarmNotes.ringing(this, next),
            if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED else 0)
        alarm = next
        AlarmStore.nowRinging(this, next)
        RingNews.tell(this, next)
        // The notification only fills the screen of a locked phone, and is never seen with notifications off. Android allows this
        // for the phone's assistant, and drops it otherwise.
        runCatching { startActivity(RingActivity.intent(this, next)) }
        main.removeCallbacksAndMessages(null)
        if (wake == null) {
            wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "crumpet:alarm")
                .apply { acquire(LONGEST_MS + 60_000L) }
        }
        if (player == null && tone == null) noise()
        // Nobody has touched it: an alarm comes back a few times, a timer has made its point.
        main.postDelayed({ if (next.timer || next.snoozed >= MOST_SNOOZES) { AlarmNotes.missed(this, next); finish() } else snooze() },
            if (next.timer) LONGEST_MS / 2 else LONGEST_MS)
    }

    private fun noise() {
        val audio = getSystemService(AudioManager::class.java)
        // An alarm turned right down is no alarm.
        val most = audio.getStreamMaxVolume(AudioManager.STREAM_ALARM)
        val least = ceil(most * QUIETEST).toInt()
        val was = audio.getStreamVolume(AudioManager.STREAM_ALARM)
        if (was < least) runCatching { audio.setStreamVolume(AudioManager.STREAM_ALARM, least, 0); volumeBefore = was }
        val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
        try {
            player = MediaPlayer().apply {
                setAudioAttributes(attributes)
                setDataSource(this@RingService, RingtoneManager.getActualDefaultRingtoneUri(this@RingService, RingtoneManager.TYPE_ALARM)
                    ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM))
                isLooping = true
                setOnErrorListener { _, _, _ -> beep(attributes); true }
                prepare()
                start()
            }
        } catch (e: Exception) {  // none chosen, or it can't be read before the first unlock
            Log.w(TAG, "the alarm sound won't play, so beeping", e)
            beep(attributes)
        }
        loudness = .15f
        louder()
        runCatching {
            @Suppress("DEPRECATION")
            getSystemService(Vibrator::class.java).vibrate(VibrationEffect.createWaveform(longArrayOf(1500, 600, 700), 1), attributes)
        }
    }

    private fun louder() {
        player?.let { runCatching { it.setVolume(loudness, loudness) } }
        tone?.setVolume(loudness)
        if (loudness < 1f) main.postDelayed({ loudness = min(1f, loudness + .06f); louder() }, 1_500)
    }

    /** Two pips a second, made here so that nothing has to be loaded. */
    private fun beep(attributes: AudioAttributes) {
        player?.release()
        player = null
        if (tone != null) return
        val rate = 22_050
        val second = ShortArray(rate) { i ->
            val on = i % (rate / 4) < rate / 8 && i < rate / 2
            if (on) (sin(2 * PI * 880 * i / rate) * 24_000).toInt().toShort() else 0
        }
        tone = AudioTrack.Builder().setAudioAttributes(attributes)
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(second.size * 2).build().apply {
                write(second, 0, second.size)
                setLoopPoints(0, second.size, -1)
                setVolume(loudness)
                play()
            }
    }

    private fun snooze() {
        alarm?.let { AlarmStore.snooze(this, it, SNOOZE_MINUTES) }
        finish()
    }

    private fun finish() {
        main.removeCallbacksAndMessages(null)
        player?.release()
        player = null
        tone?.release()
        tone = null
        @Suppress("DEPRECATION")
        getSystemService(Vibrator::class.java).cancel()
        volumeBefore?.let { runCatching { getSystemService(AudioManager::class.java).setStreamVolume(AudioManager.STREAM_ALARM, it, 0) } }
        volumeBefore = null
        wake?.takeIf { it.isHeld }?.release()
        wake = null
        if (alarm != null) RingNews.tell(this, null)
        alarm = null
        current = null
        AlarmStore.nowRinging(this, null)
        onQuiet?.invoke()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        if (alarm != null) finish()
        super.onDestroy()
    }

    companion object {
        const val STOP = "crumpet.STOP"
        const val SNOOZE = "crumpet.SNOOZE"
        const val SNOOZE_MINUTES = 9
        private const val MOST_SNOOZES = 5
        const val LONGEST_MS = 10 * 60_000L
        private const val QUIETEST = .5f
        private const val TAG = "RingService"

        /** For the screen, which is in the same process. */
        @Volatile var current: Alarm? = null
        var onQuiet: (() -> Unit)? = null

        fun intent(context: Context, alarm: Alarm): Intent = write(Intent(context, RingService::class.java), alarm)

        fun write(intent: Intent, a: Alarm): Intent = intent.putExtra(AlarmStore.KEY, a.key).putExtra("at", a.at).putExtra("label", a.label)
            .putExtra("why", a.why).putExtra("timer", a.timer).putExtra("snoozed", a.snoozed)

        fun read(intent: Intent): Alarm? = intent.getStringExtra(AlarmStore.KEY)?.let {
            Alarm(it, intent.getLongExtra("at", 0), intent.getStringExtra("label").orEmpty(), intent.getStringExtra("why").orEmpty(),
                intent.getBooleanExtra("timer", false), snoozed = intent.getIntExtra("snoozed", 0))
        }
    }
}
