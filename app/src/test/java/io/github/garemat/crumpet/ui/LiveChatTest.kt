package io.github.garemat.crumpet.ui

import io.github.garemat.crumpet.data.ChatLine
import org.junit.Assert.assertEquals
import org.junit.Test

class LiveChatTest {
    private val before = listOf(ChatLine(true, "Morning."))

    private fun texts(lines: List<ChatLine>) = lines.map { it.text }

    @Test fun `his answer grows in place`() {
        var lines = LiveChat.add(before, "a", "what's the weather", null, "app-voice")
        lines = LiveChat.add(lines, "a", null, "Twelve degrees.", "app-voice")
        lines = LiveChat.add(lines, "a", null, "Twelve degrees. Bit of drizzle.", "app-voice")
        assertEquals(listOf("Morning.", "what's the weather", "Twelve degrees. Bit of drizzle."), texts(lines))
    }

    @Test fun `asked again with a screenshot it shows once`() {
        val lines = LiveChat.add(LiveChat.add(before, "a", "what's this", null, null), "b", "what's this", null, null)
        assertEquals(listOf("Morning.", "what's this"), texts(lines))
    }

    @Test fun `talked over, both turns stay`() {
        var lines = LiveChat.add(LiveChat.add(before, "a", "one", null, null), "a", null, "First", null)
        lines = LiveChat.add(LiveChat.add(lines, "b", "two", null, null), "b", null, "Second", null)
        assertEquals(listOf("Morning.", "one", "First", "two", "Second"), texts(lines))
        lines = LiveChat.finish(lines, "a", "one", "First, in full.", null)
        assertEquals(listOf("Morning.", "one", "First, in full.", "two", "Second"), texts(lines))
    }

    @Test fun `their words show as they say them, until the turn has them`() {
        assertEquals(before, LiveChat.withHearing(before, ""))
        assertEquals(listOf("Morning.", "what's the"), texts(LiveChat.withHearing(before, "what's the")))
        val sent = LiveChat.add(before, "a", "what's the weather", null, null)
        assertEquals(sent, LiveChat.withHearing(sent, "what's the weather"))
        val answering = LiveChat.add(sent, "a", null, "Twelve degrees.", null)  // and now they talk over him
        assertEquals("no, tomorrow", LiveChat.withHearing(answering, "no, tomorrow").last().text)
    }

    @Test fun `somewhere small, the end of it is kept`() {
        assertEquals("short", LiveChat.tail("short"))
        assertEquals("…three four", LiveChat.tail("one two three four", 13))
    }
}
