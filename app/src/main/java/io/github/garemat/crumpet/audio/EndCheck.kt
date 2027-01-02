package io.github.garemat.crumpet.audio

import android.content.Context
import io.github.garemat.crumpet.data.Prefs
import io.github.garemat.crumpet.net.Net
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.util.UUID

/** Asks the brain, while recording, whether the user has finished (crumpet: core/endpoint.py). It judges how they
 *  sound and only their voice, so a show in the background can't keep the mic open. If it can't be asked,
 *  [working] is false and the caller's own silence timer decides. */
class EndCheck(context: Context, how: String) {
    private val app = context.applicationContext
    private val heard = Channel<ByteArray>(Channel.UNLIMITED)
    private val id = UUID.randomUUID().toString()
    @Volatile private var lastAnswer = 0L

    /** "" while it's undecided, else "done", or "nobody": there's talk, but none of it the user's, or "stop": he's been told to,
     *  or "elsewhere": another of him, on the desk, say, heard his name better and is answering. */
    @Volatile var verdict = ""; private set

    /** He was talked over and it's the user ("&live=1"): he should hush, and this carries on until they've finished. */
    @Volatile var isThem = false; private set

    val working get() = android.os.SystemClock.elapsedRealtime() - lastAnswer < 1000

    private val job = scope.launch {
        try {
            val (base, token, _) = Prefs(app).config()
            var sent = 0
            for (first in heard) {
                val piece = ByteArrayOutputStream().apply { write(first) }
                while (piece.size() < PIECE) piece.write(heard.receive())
                while (true) piece.write(heard.tryReceive().getOrNull() ?: break)
                val answer = Net.ear(base, token, id, sent / 2, piece.toByteArray(), how)
                val said = answer.verdict
                if (answer.words.isNotEmpty()) VoiceSession.hearing(answer.words)
                sent += piece.size()
                if (said.isEmpty()) break  // not a brain that knows about this
                lastAnswer = android.os.SystemClock.elapsedRealtime()
                if (said == "them") isThem = true
                else if (said != "more") { verdict = said; break }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // offline, or an older brain: the timer decides
        }
    }

    fun add(pcm: ByteArray) { heard.trySend(pcm) }

    fun close() = job.cancel()

    private companion object {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        const val PIECE = 7680  // 240 ms
    }
}
