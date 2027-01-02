package io.github.garemat.crumpet.audio

import android.content.Context
import android.media.AudioManager
import android.os.SystemClock
import io.github.garemat.crumpet.data.Prefs
import io.github.garemat.crumpet.net.Net
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.Locale

/** The last few seconds of sound while waiting for the wake word, held in memory and written over as it goes. Only when the
 *  wake word goes off is it sent, to the user's own PC, which keeps it for a while to find out what wakes him by mistake. */
class WakeClip(private val chunks: Int = 38) {  // 3 s
    private val recent = ArrayDeque<ShortArray>()

    fun add(chunk: ShortArray) {
        recent.addLast(chunk.copyOf())
        if (recent.size > chunks) recent.removeFirst()
    }

    fun clear() = recent.clear()

    /** What's held, as 16-bit PCM. */
    fun take(): ByteArray {
        val out = ByteArray(recent.sumOf { it.size } * 2)
        var i = 0
        for (chunk in recent) for (x in chunk) {
            out[i++] = x.toByte()
            out[i++] = (x.toInt() shr 8).toByte()
        }
        recent.clear()
        return out
    }

    /** When the wake word wasn't [SURE], the brain is asked whether his name is in it: see [Doubt]. Null if there's none to settle. */
    fun send(context: Context, score: Float, loud: Boolean): Doubt? {
        val doubt = if (score < SURE) Doubt() else null
        val app = context.applicationContext
        val playing = runCatching { app.getSystemService(AudioManager::class.java).isMusicActive }.getOrDefault(false)
        val pcm = take()
        val how = String.format(Locale.ROOT, "score=%.2f&playing=%d&loud=%d%s", score, if (playing) 1 else 0, if (loud) 1 else 0, if (doubt != null) "&ask=1" else "")
        scope.launch {
            runCatching {
                val (base, token, _) = Prefs(app).config()
                val said = if (base.isNotBlank()) Net.woke(base, token, pcm, how).called else null
                doubt?.answer = said ?: true
            }.onFailure { doubt?.answer = true }  // out of reach: nobody to ask
        }
        return doubt
    }

    companion object {
        /** Of a week's false alarms, six in seven scored less; of his real calls, one in four. */
        const val SURE = 0.85f
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}

/** He's listening, but the wake word was in two minds, so there's no sound and nothing on the screen until the brain says it was his name. Too long
 *  without an answer and it counts as a yes: a beep for nothing is better than ignoring the user. */
class Doubt(private val now: () -> Long = SystemClock::elapsedRealtime) {
    private val since = now()
    @Volatile var answer: Boolean? = null

    /** Null while it isn't known. */
    fun settled(): Boolean? = answer ?: if (now() - since > WAIT_MS) true else null

    private companion object {
        const val WAIT_MS = 2500L  // a "no" takes the brain up to 1.6 s, a "yes" a tenth of that
    }
}
