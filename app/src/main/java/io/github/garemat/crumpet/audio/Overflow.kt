package io.github.garemat.crumpet.audio

import kotlin.math.abs
import kotlin.math.min

/** Puts back sound that went off the top of the scale. In a car the rumble alone is more than the phone's microphone path can hold,
 *  and instead of stopping at the top the numbers come round again at the bottom: a loud click, dozens of times a second, all over the
 *  voice. (Seen in every recording from the user's drives, 2026-12-25 and 26; it was first taken for road noise.) Nothing is lost,
 *  so it can be undone: each sample is out by a whole turn, or by half of one when only one of the two microphones that are averaged
 *  went over. This finds the turns that make the smoothest wave, then takes out the rumble, which no longer fits in 16 bits.
 *
 *  "Hey Crumpet" in those drives' own rumble: heard 44% of the time without this, 82% with. Sound that never goes over comes out as it
 *  went in, [LATE] samples (2 ms) later. */
class Overflow {
    companion object {
        const val LATE = 32
        private const val STATES = 5             // -2..2 half turns
        private const val HALF = 32768f
        private const val SMEAR = 6              // a turn is smeared over a few samples by the resampler; they're drawn across
        private const val JUMP = 28000           // nothing real moves this far in two samples
        private const val TURN = 10000f          // what a turn, a smeared sample and each sample spent away cost
        private const val SKIP = 1200f
        private const val AWAY = 100f
        private const val NEVER = 1e12f
        private const val STAYS_S = 10
    }

    private val late = ShortArray(LATE)          // heard, not given out yet: a turn can need the next few samples to see
    private var lastRaw = 0f                     // the last sample given out, as heard, and as it should have been
    private var last = 0f
    private var state = STATES / 2
    private var other = STATES / 2               // where a turn that was under way is heading
    private val rumble = Rumble()
    private var left = 0                         // samples until it's taken to have stopped
    private var wasOn = false

    /** Going off the scale now, or in the last few seconds. */
    val active get() = left > 0

    fun reset() {
        late.fill(0)
        lastRaw = 0f; last = 0f
        state = STATES / 2; other = state
        rumble.reset()
        left = 0; wasOn = false
    }

    /** Puts right the first [n] samples of [sound], in place. */
    fun clean(sound: ShortArray, n: Int = sound.size) {
        if (n <= 0) return
        val x = FloatArray(LATE + n) { if (it < LATE) late[it].toFloat() else sound[it - LATE].toFloat() }
        val y = if (jumps(x)) putBack(x, n) else x.also { last = x[n - 1]; state = STATES / 2; other = state }
        lastRaw = x[n - 1]
        if (left > 0) left -= n
        for (i in 0 until LATE) late[i] = x[n + i].toInt().toShort()
        val on = active
        for (i in 0 until n) {
            val quiet = rumble.next(y[i])
            // Eased from one to the other, or the change would be a click of its own.
            val much = if (on == wasOn) (if (on) 1f else 0f) else (i + 1f) / n * (if (on) 1 else -1) + if (on) 0 else 1
            sound[i] = (if (much == 0f) x[i] else quiet * much + x[i].coerceIn(-HALF, HALF - 1) * (1 - much)).coerceIn(-HALF, HALF - 1).toInt().toShort()
        }
        wasOn = on
    }

    private fun jumps(x: FloatArray): Boolean {
        if (state != STATES / 2 || other != state || abs(x[0] - lastRaw) > JUMP) return true
        for (i in 1 until x.size) if (abs(x[i] - x[i - 1]) > JUMP || i > 1 && abs(x[i] - x[i - 2]) > JUMP) return true
        return false
    }

    /** The cheapest way through (Viterbi). Position 0 is the last sample already given out. */
    private fun putBack(x: FloatArray, n: Int): FloatArray {
        val m = x.size + 1
        val cost = FloatArray(m * STATES) { NEVER }
        val from = ByteArray(m * STATES)
        val gap = ByteArray(m * STATES)
        cost[state] = 0f
        cost[other] = 0f
        fun raw(i: Int) = if (i == 0) lastRaw else x[i - 1]
        fun real(i: Int, s: Int) = if (i == 0) last else x[i - 1] + (s - STATES / 2) * HALF
        for (i in 1 until m) for (s in 0 until STATES) {
            val at = real(i, s)
            var best = cost[(i - 1) * STATES + s] + abs(at - real(i - 1, s))
            var bestFrom = s
            var bestGap = 1
            for (q in 1..min(SMEAR, i)) {
                val before = raw(i - q)
                for (p in maxOf(0, s - 2)..min(STATES - 1, s + 2)) {
                    if (p == s) continue
                    // A whole turn goes from one edge to the other.
                    if (s - p == 2 && (before < 20000 || raw(i) > -20000)) continue
                    if (p - s == 2 && (before > -20000 || raw(i) < 20000)) continue
                    val c = cost[(i - q) * STATES + p] + abs(at - real(i - q, p)) + TURN + SKIP * q
                    if (c < best) { best = c; bestFrom = p; bestGap = q }
                }
            }
            val k = s - STATES / 2
            cost[i * STATES + s] = best + AWAY * abs(k) + unlikely(at, k)
            from[i * STATES + s] = bestFrom.toByte()
            gap[i * STATES + s] = bestGap.toByte()
        }
        val y = FloatArray(m)
        var s = (0 until STATES).minBy { cost[(m - 1) * STATES + it] }
        var i = m - 1
        while (i > 0) {
            y[i] = real(i, s)
            if (i <= n && s != STATES / 2) left = STAYS_S * 16000
            val p = from[i * STATES + s].toInt()
            val q = gap[i * STATES + s].toInt()
            if (q > 1) {
                val start = real(i - q, p)
                for (k in 1 until q) y[i - k] = y[i] + (start - y[i]) * k / q
            }
            if (n in i - q until i || n == i) { state = p.takeIf { n < i } ?: s; other = if (n in i - q + 1 until i) s else state }
            i -= q
            s = p
        }
        last = y[n]
        return y.copyOfRange(1, m)
    }

    /** A turn only makes sense for a sample that ends up off the scale (or, for half a turn, nearly so). */
    private fun unlikely(at: Float, k: Int): Float {
        if (k == 0) return 0f
        val out = if (k > 0) at else -at
        val least = if (abs(k) == 2) 30500f else 17000f
        return if (out < least) 3000 + (least - out) * .3f else 0f
    }
}
