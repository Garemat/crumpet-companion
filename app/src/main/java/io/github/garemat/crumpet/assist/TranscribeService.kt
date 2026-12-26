package io.github.garemat.crumpet.assist

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import io.github.garemat.crumpet.MainActivity
import io.github.garemat.crumpet.R
import io.github.garemat.crumpet.audio.Overflow
import io.github.garemat.crumpet.data.Prefs
import io.github.garemat.crumpet.net.Net
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/** Records what's being said around the phone, because the user asked for a transcript, until they say or press stop.
 *  Each few seconds goes to the brain as it's recorded; out of range it waits on the phone and goes when it can. The
 *  wake word is off meanwhile: this has the microphone, and nobody wants him joining in. */
class TranscribeService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    @Volatile private var recording = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            recording = false
            if (_now.value == null) stopSelf()
            return START_NOT_STICKY
        }
        val id = intent?.getStringExtra(EXTRA_ID)
        if (id == null || _now.value != null) return START_NOT_STICKY
        try {
            ServiceCompat.startForeground(
                this, ID, notification("Transcribing"),
                if (Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0,
            )
        } catch (e: Exception) {
            Log.w(TAG, "not allowed to record now", e)
            _problem.value = "Android wouldn't let me use the microphone. Open the app and start it from there."
            stopSelf()
            return START_NOT_STICKY
        }
        _problem.value = null
        _now.value = Now(id, System.currentTimeMillis(), true)
        Ear.pause()
        recording = true
        scope.launch {
            val file = file(this@TranscribeService, id)
            val recorder = launch(Dispatchers.IO) { record(file) }
            val sent = send(this@TranscribeService, id, file, stillGrowing = { recorder.isActive }) { recording = false }
            recording = false
            recorder.join()
            if (sent) file.delete()
            stopSelf()
        }
        return START_NOT_STICKY
    }

    @SuppressLint("MissingPermission")
    private fun record(file: File) {
        val size = maxOf(AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), RATE)
        var mic: AudioRecord? = null
        try {
            // MIC rather than VOICE_RECOGNITION: that one is tuned for one person close by.
            mic = AudioRecord(MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size)
            mic.startRecording()
            FileOutputStream(file, true).use { out ->
                val sound = ShortArray(1600)
                val overflow = Overflow()
                while (recording) {
                    val n = mic.read(sound, 0, sound.size)
                    if (n < 0) error("microphone read error ($n)")
                    overflow.clean(sound, n)
                    out.write(ByteArray(n * 2) { (sound[it / 2].toInt() shr (8 * (it % 2))).toByte() })
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "recording stopped", e)
            _problem.value = "The microphone stopped working, so that transcript ends early."
        } finally {
            recording = false
            runCatching { mic?.stop() }
            mic?.release()
            scope.launch {
                Ear.resume()  // the rest is only sending
                _now.value = _now.value?.copy(recording = false)
                getSystemService(NotificationManager::class.java).notify(ID, notification("Sending the last of the recording"))
            }
        }
    }

    override fun onDestroy() {
        recording = false
        scope.cancel()
        Ear.resume()
        _now.value = null
        super.onDestroy()
    }

    private fun notification(title: String) = NotificationCompat.Builder(this, CHANNEL)
        .setContentTitle(title)
        .setSmallIcon(R.drawable.ic_notification)
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setUsesChronometer(recording || _now.value == null)
        .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        .setContentIntent(PendingIntent.getActivity(
            this, 5, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
        .apply {
            if (recording || _now.value == null) addAction(0, "Stop", PendingIntent.getService(
                this@TranscribeService, 6, Intent(this@TranscribeService, TranscribeService::class.java).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE))
        }
        .build()

    data class Now(val id: String, val since: Long, val recording: Boolean)

    companion object {
        private const val TAG = "Transcribe"
        private const val ID = 7
        private const val CHANNEL = "crumpet_transcribing"
        private const val EXTRA_ID = "id"
        private const val ACTION_STOP = "io.github.garemat.crumpet.STOP_TRANSCRIBING"
        private const val RATE = 16000
        private const val PIECE = RATE * 2 * 5       // five seconds
        private const val BIGGEST = RATE * 2 * 60    // catching up after being out of range
        private const val GIVE_UP_MS = 10 * 60_000L  // after stopping; what's left goes next time the page is opened

        private val _now = MutableStateFlow<Now?>(null)
        val now: StateFlow<Now?> = _now.asStateFlow()
        private val _problem = MutableStateFlow<String?>(null)
        val problem: StateFlow<String?> = _problem.asStateFlow()

        fun start(context: Context, id: String) {
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, "Transcribing", NotificationManager.IMPORTANCE_LOW))
            runCatching {
                ContextCompat.startForegroundService(context, Intent(context, TranscribeService::class.java).putExtra(EXTRA_ID, id))
            }.onFailure {
                Log.w(TAG, "couldn't start", it)
                _problem.value = "Android wouldn't let me start recording. Open the app and start it from there."
            }
        }

        fun stop(context: Context) {
            if (_now.value == null) return
            context.startService(Intent(context, TranscribeService::class.java).setAction(ACTION_STOP))
        }

        private fun folder(context: Context) = File(context.filesDir, "transcripts").apply { mkdirs() }
        private fun file(context: Context, id: String) = File(folder(context), "$id.pcm")

        /** Recordings that never got all the way there. */
        suspend fun sendLeftovers(context: Context) {
            folder(context).listFiles()?.filter { it.extension == "pcm" && it.nameWithoutExtension != _now.value?.id }?.forEach {
                if (send(context, it.nameWithoutExtension, it, { false }, tries = 1) {}) it.delete()
            }
        }

        /** Sends [file] as it grows, then says it's over. True once the brain has it all, or doesn't want it any more. */
        private suspend fun send(
            context: Context, id: String, file: File, stillGrowing: () -> Boolean, tries: Int = Int.MAX_VALUE, onStop: () -> Unit,
        ): Boolean = withContext(Dispatchers.IO) {
            var at = 0L
            var failed = 0
            var overSince = 0L
            while (true) {
                val growing = stillGrowing()
                val left = (if (file.exists()) file.length() else 0L) / 2 * 2 - at
                if (growing && left < PIECE) { delay(200); continue }
                if (!growing && overSince == 0L) overSince = System.currentTimeMillis()
                try {
                    val (base, token, _) = Prefs(context).config()
                    if (left <= 0) { Net.transcriptAct(base, token, id, "end"); return@withContext true }
                    val piece = ByteArray(minOf(left, BIGGEST.toLong()).toInt())
                    java.io.RandomAccessFile(file, "r").use { it.seek(at); it.readFully(piece) }
                    val got = Net.transcriptSound(base, token, id, at / 2, piece) ?: run { onStop(); return@withContext true }
                    at = got.size * 2
                    failed = 0
                    if (got.stop) onStop()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (++failed >= tries || (overSince > 0 && System.currentTimeMillis() - overSince > GIVE_UP_MS)) return@withContext false
                    delay(3_000)
                }
            }
            @Suppress("UNREACHABLE_CODE") false
        }
    }
}
