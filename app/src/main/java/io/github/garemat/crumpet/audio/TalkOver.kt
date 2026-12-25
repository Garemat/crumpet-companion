package io.github.garemat.crumpet.audio

/** Is that the user talking over Crumpet, or only his own voice coming back from the speaker?
 *
 *  The app knows what it's playing, so it learns how loud his voice comes back and reacts to anything clearly louder.
 *  Being wrong is free: he talks on while the brain works out who it was (crumpet: core/endpoint.py).
 *  Tuned on the user's own recordings mixed over his voice (2026-12-25): no false starts, and it hears them within
 *  about 0.3 s, unless his echo is as loud as they are. Levels are mean absolute, 0 to 1, one per 80 ms chunk. */
class TalkOver {
    private val ratios = ArrayDeque<Float>()   // mic / what he was playing, when it was only him
    private val recent = ArrayDeque<Int>()
    private var suspects = mutableListOf<Float>()
    var starts = 0; private set
    private var loudestEcho = 0f
    private var settling = SETTLE
    private var floor = FLOOR
    private var loudOnes = mutableListOf<Float>()

    /** [playing] = the loudest he has been over the last half second, as sound takes a moment to get round. */
    fun hears(mic: Float, playing: Float): Boolean {
        if (settling > 0) {
            if (playing > QUIET) settling--
            return false
        }
        val gain = gain()
        val bar = if (gain == null) Float.MAX_VALUE else maxOf(floor, gain * playing * CLEARLY)
        val loud = mic > bar
        if (playing > QUIET) (mic / playing).let { if (loud) suspects.add(it) else learn(it) }
        if (loud) loudOnes.add(mic)
        if (!loud) loudestEcho = maxOf(loudestEcho, mic)
        recent.addLast(if (mic > bar * VERY) 2 else if (loud) 1 else 0)  // "stop" is over in two or three chunks
        if (recent.size > OF) recent.removeFirst()
        if (recent.sum() < NEED) return false
        recent.clear()
        starts++
        return true
    }

    /** It was him after all (the volume went up, say): forget how he used to sound. */
    fun wrong() {
        ratios.clear()
        while (suspects.isNotEmpty() && ratios.size < LEARN) suspects.forEach(::learn)
        begin()
    }

    /** That was nothing, and he never paused for it: go on listening just as before. */
    fun again() {
        recent.clear()
        suspects = mutableListOf()
        loudOnes = mutableListOf()
    }

    /** A new reply, or carrying on with one. What was learnt about the room still holds. */
    fun begin() {
        recent.clear()
        suspects = mutableListOf()
        loudOnes = mutableListOf()
        settling = SETTLE
    }

    /** It was a show, or someone else: from now on in this conversation, only somebody louder than that will do. */
    fun background() {
        floor = maxOf(floor, (loudOnes.maxOrNull() ?: 0f) * CLEARLY).coerceAtMost(LOUD_ROOM)
        begin()
    }

    fun newRoom() { floor = FLOOR }

    fun summary() = "gain=%.3f echo=%.3f starts=%d".format(java.util.Locale.ROOT, gain() ?: -1f, loudestEcho, starts)

    private fun gain(): Float? = if (ratios.size < LEARN) null else ratios.sorted()[(ratios.size * 9) / 10]

    private fun learn(ratio: Float) {
        ratios.addLast(ratio)
        if (ratios.size > REMEMBER) ratios.removeFirst()
    }

    private companion object {
        const val SETTLE = 19      // 1.5 s: the phone's echo cancelling starts afresh each time, so his first words come back
                                   // loud and he used to pause himself (2026-12-25). A tap or his name still works.
        const val FLOOR = 0.012f
        const val LOUD_ROOM = 0.06f   // the user, close by, is louder than this
        const val QUIET = 0.004f
        const val CLEARLY = 1.6f
        const val VERY = 1.8f
        const val NEED = 3
        const val OF = 5
        const val LEARN = 8        // 0.64 s of him talking, once: after that it's remembered
        const val REMEMBER = 60
    }
}
