package io.github.garemat.crumpet.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TalkOverTest {
    private val his = listOf(.08f, .12f, .05f, .10f, .07f, .11f, .06f, .09f)

    /** [n] chunks of him, coming back at [echo] of his level, with the user at [user] on top. */
    private fun TalkOver.play(n: Int, echo: Float, user: Float = 0f): Int =
        (0 until n).count { hears(maxOf(his[it % 8] * echo, user), his.max()) }

    @Test fun `his own voice never stops him`() {
        for (echo in listOf(.02f, .2f, .8f)) assertEquals(0, TalkOver().play(200, echo))
    }

    @Test fun `loud first words are the echo cancelling waking up`() {
        val t = TalkOver()
        t.play(60, .1f)
        repeat(3) {
            t.begin()
            assertEquals(0, t.play(15, .9f) + t.play(60, .1f))
        }
        assertEquals(1, t.play(3, .1f, user = .06f))
    }

    @Test fun `the user is heard, soon`() {
        val t = TalkOver()
        t.play(40, .1f)
        assertEquals(0, t.play(2, .1f, user = .03f))
        assertEquals(1, t.play(1, .1f, user = .03f))
    }

    @Test fun `a click is not the user`() {
        val t = TalkOver()
        t.play(40, .1f)
        assertEquals(0, t.play(1, .1f, user = .3f) + t.play(20, .1f))
    }

    @Test fun `stop is short`() {
        val t = TalkOver()
        t.play(40, .1f)
        assertEquals(1, t.play(2, .1f, user = .08f))
    }

    @Test fun `a yeah doesn't make him deaf`() {
        val t = TalkOver()
        t.play(40, .1f)
        repeat(3) { assertEquals(1, t.play(2, .1f, user = .08f)); t.begin(); assertEquals(0, t.play(20, .1f)) }
    }

    @Test fun `a show in the background triggers it once, and the user still can`() {
        val t = TalkOver()
        t.play(40, .1f)
        assertEquals(1, t.play(4, .1f, user = .03f))
        t.background()
        assertEquals(0, t.play(200, .1f, user = .035f))
        assertEquals(1, t.play(3, .1f, user = .1f))
    }

    @Test fun `in headphones there is no echo to learn from but it still works`() {
        val t = TalkOver()
        assertEquals(0, t.play(40, 0f))
        assertEquals(1, t.play(3, 0f, user = .03f))
    }

    @Test fun `turned up, he is mistaken once and not again`() {
        val t = TalkOver()
        t.play(60, .1f)
        var wrong = 0
        repeat(100) { if (t.hears(his[it % 8] * .4f, his.max())) { wrong++; t.wrong() } }
        assertTrue("$wrong", wrong in 1..2)
        assertFalse((0 until 50).any { t.hears(his[it % 8] * .4f, his.max()) })
    }

    @Test fun `after a noise he never paused for, the user is heard at once`() {
        val t = TalkOver()
        t.play(40, .1f)
        assertEquals(1, t.play(3, .1f, user = .06f))  // footsteps
        t.again()
        assertEquals(1, t.play(3, .1f, user = .03f))
    }
}
