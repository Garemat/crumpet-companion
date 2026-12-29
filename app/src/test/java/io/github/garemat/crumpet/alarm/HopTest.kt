package io.github.garemat.crumpet.alarm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HopTest {
    @Test fun `he squashes, leaps and lands where he started`() {
        assertEquals(0f to 1f, hop(0f))
        assertTrue(hop(.11f).second < .85f)
        assertEquals(56f, hop(.5f).first, .1f)
        assertTrue(hop(.5f).second > 1.05f)
        assertEquals(0f, hop(1f).first, 0f)
        assertEquals(1f, hop(1f).second, .001f)
    }
}
