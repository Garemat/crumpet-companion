package io.github.garemat.crumpet.assist

import android.content.Context
import android.os.SystemClock
import io.github.garemat.crumpet.audio.HandsFreeLoop
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** The app's one microphone loop, shared by everything that wants Crumpet listening: the
 *  background service, the full-screen face, the one over the lock screen and the assistant overlay. It runs while anyone
 *  holds it, so they can't fight over the mic. Main thread only. */
object Ear {
    enum class Holder { Background, Face, Assistant, Locked, Car }

    private const val MAX_BACKOFF_MS = 60_000L
    private const val HEALTHY_MS = 30_000L       // ran this long = the last failure is history
    private const val REPORT_AFTER = 3           // failures in a row before anyone is told

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val holders = mutableSetOf<Holder>()
    private var loop: HandsFreeLoop? = null
    private var restart: Job? = null
    private var startedAt = 0L
    private var failures = 0
    private var paused = false

    private val _listening = MutableStateFlow(false)
    /** Capturing what the user is saying right now. */
    val listening: StateFlow<Boolean> = _listening.asStateFlow()

    private val _conversing = MutableStateFlow(false)
    /** From the wake word (or the assistant button) until the exchange is over. */
    val conversing: StateFlow<Boolean> = _conversing.asStateFlow()

    private val _problem = MutableStateFlow<String?>(null)
    /** Why listening keeps failing, once it clearly isn't a blip. */
    val problem: StateFlow<String?> = _problem.asStateFlow()

    fun hold(context: Context, who: Holder) {
        if (!holders.add(who)) return
        failures = 0
        _problem.value = null
        val l = loop ?: create(context.applicationContext).also { loop = it }
        if (!paused && restart?.isActive != true) begin(l)
    }

    fun release(who: Holder) {
        if (holders.remove(who) && holders.isEmpty()) {
            restart?.cancel()
            loop?.stop()
        }
    }

    /** Something else needs the microphone (a transcript). Whoever holds the ear gets it back with [resume]. */
    fun pause() {
        if (paused) return
        paused = true
        restart?.cancel()
        loop?.stop()
    }

    fun resume() {
        if (!paused) return
        paused = false
        if (holders.isNotEmpty()) loop?.let(::begin)
    }

    fun isHeldBy(who: Holder) = who in holders

    /** Start a conversation now, without the wake word. */
    fun summon() {
        if (!paused) loop?.summon()  // else it would go off by itself once the microphone was free again
    }

    /** End the conversation in progress and go back to waiting for the wake word. */
    fun dismiss() = loop?.dismiss() ?: Unit

    private fun begin(l: HandsFreeLoop) {
        startedAt = SystemClock.elapsedRealtime()
        l.start()
    }

    private fun create(app: Context) = HandsFreeLoop(app) { wake, again ->
        scope.launch { if (wake && !(again && CrumpetSession.showing)) CrumpetInteractionService.onWakeWord(app) }
    }.also { l ->
        scope.launch { l.listening.collect { _listening.value = it } }
        scope.launch { l.conversing.collect { _conversing.value = it } }
        scope.launch {
            l.error.collect { msg ->
                if (msg == null || paused || holders.isEmpty()) return@collect
                if (SystemClock.elapsedRealtime() - startedAt > HEALTHY_MS) failures = 0
                failures++
                if (failures >= REPORT_AFTER) _problem.value = msg
                restart = launch {
                    // Another app may hold the mic for an hour, so keep trying, but slowly.
                    delay((500L shl (failures - 1).coerceAtMost(7)).coerceAtMost(MAX_BACKOFF_MS))
                    l.stop()
                    if (holders.isNotEmpty() && !paused) begin(l)
                }
            }
        }
    }
}
