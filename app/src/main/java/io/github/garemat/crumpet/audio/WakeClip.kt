package io.github.garemat.crumpet.audio

import android.content.Context
import android.media.AudioManager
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

    fun send(context: Context, score: Float, loud: Boolean) {
        val app = context.applicationContext
        val playing = runCatching { app.getSystemService(AudioManager::class.java).isMusicActive }.getOrDefault(false)
        val pcm = take()
        val how = String.format(Locale.ROOT, "score=%.2f&playing=%d&loud=%d", score, if (playing) 1 else 0, if (loud) 1 else 0)
        scope.launch {
            runCatching {
                val (base, token, _) = Prefs(app).config()
                if (base.isNotBlank()) Net.woke(base, token, pcm, how)
            }  // out of reach: it's only for learning from, so let it go
        }
    }

    private companion object {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
