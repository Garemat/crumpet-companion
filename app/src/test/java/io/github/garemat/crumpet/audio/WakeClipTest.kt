package io.github.garemat.crumpet.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class WakeClipTest {
    @Test fun `only the last few seconds are held, in order, and once`() {
        val clip = WakeClip(chunks = 2)
        for (i in 1..3) clip.add(shortArrayOf(i.toShort(), (-i).toShort()))
        assertArrayEquals(byteArrayOf(2, 0, -2, -1, 3, 0, -3, -1), clip.take())
        assertEquals(0, clip.take().size)
    }

    @Test fun `the mic's own buffer being reused doesn't change it`() {
        val clip = WakeClip()
        val chunk = shortArrayOf(300)
        clip.add(chunk)
        chunk[0] = 0
        assertArrayEquals(byteArrayOf(44, 1), clip.take())
    }
}
