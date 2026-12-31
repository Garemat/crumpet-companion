package io.github.garemat.crumpet.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import kotlinx.coroutines.delay

/** Plays a sentence-streamed reply (raw PCM16 mono) AS THE CHUNKS ARRIVE — the streamed
 *  counterpart of TtsPlayer, same transient-may-duck focus so music dips, car BT works.
 *  Underruns between sentences are silence, not errors: AudioTrack just waits for the
 *  next write. One stream at a time; begin() cuts off whatever was playing. */
object PcmStreamPlayer {
    @Volatile private var track: AudioTrack? = null
    private var release: (() -> Unit)? = null
    private var framesWritten = 0L
    @Volatile private var paused = false
    private val levels = java.util.concurrent.ConcurrentLinkedDeque<Pair<Long, Float>>()  // (first frame, how loud), 80 ms each
    private val moves = java.util.concurrent.ConcurrentLinkedDeque<Pair<Long, Float>>()   // the same, 25 ms each and 0 to 1: what his face moves by
    private var top = 0f
    private val heard = android.media.AudioTimestamp()

    private val attrs = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANT)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    fun begin(context: Context, sampleRate: Int) {
        stop()
        val app = context.applicationContext
        val am = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(attrs)
            .build()
        release = { am.abandonAudioFocusRequest(focus) }
        framesWritten = 0
        paused = false
        levels.clear()
        moves.clear()
        top = .02f
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT,
        )
        runCatching {
            am.requestAudioFocus(focus)
            track = AudioTrack(
                attrs,
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
                // A second of headroom: sentence chunks land in bursts and the write()
                // below blocks when full, which self-paces the network read.
                maxOf(minBuf, sampleRate * 2),
                AudioTrack.MODE_STREAM,
                AudioManager.AUDIO_SESSION_ID_GENERATE,
            ).also { it.play() }
        }.onFailure { stop() }
    }

    /** Blocking write (call on an IO dispatcher) — backpressure is the point. */
    fun write(buf: ByteArray, len: Int) {
        val t = track ?: return
        measure(buf, len, t.sampleRate)
        var off = 0
        while (off < len) {
            // A paused track takes less than it's given, or nothing: hold on to the rest.
            while (paused && track === t) Thread.sleep(20)
            if (track !== t) return
            val n = runCatching { t.write(buf, off, len - off) }.getOrDefault(-1)
            if (n < 0 || (n == 0 && !paused)) return  // released/errored under us — the guard in drain() closes out
            off += n
        }
        framesWritten += len / 2
    }

    private fun measure(buf: ByteArray, len: Int, rate: Int) {
        val step = rate * 80 / 1000
        var from = 0
        while (from < len / 2) {
            val to = minOf(from + step, len / 2)
            var sum = 0L
            for (i in from until to) {
                val s = (buf[2 * i].toInt() and 0xFF) or (buf[2 * i + 1].toInt() shl 8)
                sum += if (s >= 0) s else -s
            }
            levels.addLast(framesWritten + from to sum / (to - from) / 32768f)
            from = to
        }
        val short = rate * 25 / 1000
        for (a in 0 until len / 2 step short) {
            val b = minOf(a + short, len / 2)
            var sum = 0.0
            for (i in a until b) {
                val s = ((buf[2 * i].toInt() and 0xFF) or (buf[2 * i + 1].toInt() shl 8)) / 32768.0
                sum += s * s
            }
            val loud = kotlin.math.sqrt(sum / (b - a)).toFloat()
            top = maxOf(loud, top * .998f, .02f)  // his loud words fill the scale; near-silence doesn't
            moves.addLast(framesWritten + a to Math.pow((loud / top).toDouble(), .8).toFloat())
        }
    }

    /** How loud he is at this moment, 0 to 1, for his face to move by. Null when it isn't this that's playing him. */
    fun loudness(): Float? {
        val t = track ?: return null
        if (paused) return 0f
        val now = heardOf(t)
        // Two of his faces may be asking, so leave the last second for the other.
        while ((moves.peekFirst()?.first ?: Long.MAX_VALUE) < now - t.sampleRate) moves.pollFirst()
        val at = moves.asSequence().takeWhile { it.first <= now }.lastOrNull() ?: return 0f
        return if (now - at.first < t.sampleRate / 10) at.second else 0f
    }

    /** The sample being heard at this moment, and how many there are in a second. Null when it isn't this that's playing him. */
    fun position(): Pair<Long, Int>? = track?.let { heardOf(it) to it.sampleRate }

    @Synchronized
    private fun heardOf(t: AudioTrack): Long {
        // What's coming out of the speaker, not what's been handed over: a car or headphones can be well behind.
        return if (!paused && runCatching { t.getTimestamp(heard) }.getOrDefault(false))
            heard.framePosition + (System.nanoTime() - heard.nanoTime) * t.sampleRate / 1_000_000_000L
        else runCatching { t.playbackHeadPosition.toLong() and 0xFFFFFFFFL }.getOrDefault(0L)
    }

    /** The loudest he's been in the last half second or so, 0 to 1: what the microphone may be hearing back. */
    fun level(): Float {
        val t = track ?: return 0f
        val now = runCatching { t.playbackHeadPosition.toLong() and 0xFFFFFFFFL }.getOrDefault(0L)
        val from = now - t.sampleRate * 6L / 10
        while ((levels.peekFirst()?.first ?: Long.MAX_VALUE) < from) levels.pollFirst()
        return levels.asSequence().takeWhile { it.first < now + t.sampleRate / 10 }.maxOfOrNull { it.second } ?: 0f
    }

    /** Hush for a moment; [resume] carries on from the same word. */
    fun pause() {
        paused = true
        runCatching { track?.pause() }
    }

    fun resume() {
        runCatching { track?.play() }
        paused = false
    }

    /** Wait until everything written has actually PLAYED, then release. Bounded by the
     *  audio's own length + a beat, so a wedged track can't hold the turn open. */
    suspend fun drain() {
        val t = track ?: return
        val total = framesWritten
        val rate = t.sampleRate.coerceAtLeast(1)
        // A track makes no sound until its buffer has been filled once, so a word or two would never be heard, and he'd sit there
        // "talking" until the guard below: fill it up with silence. It isn't waited for.
        val short = t.bufferSizeInFrames - total
        if (total > 0 && short > 0 && !paused) runCatching { t.write(ByteArray(short.toInt() * 2), 0, short.toInt() * 2, AudioTrack.WRITE_NON_BLOCKING) }
        val guardMs = total * 1000L / rate + 2_000
        var waited = 0L
        while (track === t && waited < guardMs &&
            runCatching { t.playbackHeadPosition.toLong() and 0xFFFFFFFFL }.getOrDefault(total) < total
        ) {
            delay(50)
            if (!paused) waited += 50
        }
        if (track === t) stop()  // else someone has already moved on to another reply
    }

    /** Stop playback (if any) and release the track/focus; safe to call anytime. */
    fun stop() {
        track?.let { t ->
            runCatching { t.pause() }
            runCatching { t.flush() }
            runCatching { t.release() }
        }
        track = null
        paused = false
        release?.invoke()
        release = null
    }
}
