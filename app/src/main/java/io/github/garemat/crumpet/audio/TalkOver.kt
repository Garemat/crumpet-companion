package io.github.garemat.crumpet.audio

/** Is that the user talking over Crumpet, or only his own voice coming back from the speaker?
 *
 *  The app knows what it's playing, so it learns how loud his voice comes back and reacts to anything clearly louder.
 *  Being wrong is cheap: playback only pauses while the brain listens to what was said (crumpet: core/hearing.py).
 *  Tuned on the user's own recordings mixed over his voice (2026-12-25): no false starts, and it hears them within
 *  about 0.3 s, unless his echo is as loud as they are. Levels are mean absolute, 0 to 1, one per 80 ms chunk. */
class TalkOver {
    private val ratios = ArrayDeque<Float>()   // mic / what he was playing, when it was only him
    private val recent = ArrayDeque<Int>()
    private var suspects = mutableListOf<Float>()
    var starts = 0; private set
    private var loudestEcho = 0f

    /** [playing] = the loudest he has been over the last half second, as sound takes a moment to get round. */
    fun hears(mic: Float, playing: Float): Boolean {
        val gain = gain()
        val bar = if (gain == null) Float.MAX_VALUE else maxOf(FLOOR, gain * playing * CLEARLY)
        val loud = mic > bar
        if (playing > QUIET) (mic / playing).let { if (loud) suspects.add(it) else learn(it) }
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

    /** A new reply. What was learnt about the room still holds. */
    fun begin() {
        recent.clear()
        suspects = mutableListOf()
    }

    fun summary() = "gain=%.3f echo=%.3f starts=%d".format(java.util.Locale.ROOT, gain() ?: -1f, loudestEcho, starts)

    private fun gain(): Float? = if (ratios.size < LEARN) null else ratios.sorted()[(ratios.size * 9) / 10]

    private fun learn(ratio: Float) {
        ratios.addLast(ratio)
        if (ratios.size > REMEMBER) ratios.removeFirst()
    }

    private companion object {
        const val FLOOR = 0.012f
        const val QUIET = 0.004f
        const val CLEARLY = 1.6f
        const val VERY = 1.8f
        const val NEED = 3
        const val OF = 5
        const val LEARN = 8        // 0.64 s of him talking, once: after that it's remembered
        const val REMEMBER = 60
    }
}
