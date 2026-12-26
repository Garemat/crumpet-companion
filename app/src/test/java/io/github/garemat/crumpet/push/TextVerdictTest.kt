package io.github.garemat.crumpet.push

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TextVerdictTest {
    @Test
    fun `only a whole one counts as sent, and only none of it as not sent`() {
        assertEquals(true, Texts.verdict(listOf(true, true)))
        assertEquals(false, Texts.verdict(listOf(false)))
        assertNull(Texts.verdict(listOf(true, false)))
        assertNull(Texts.verdict(null))
    }
}
