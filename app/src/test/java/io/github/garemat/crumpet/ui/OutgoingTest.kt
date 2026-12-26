package io.github.garemat.crumpet.ui

import io.github.garemat.crumpet.data.ChatLine
import io.github.garemat.crumpet.data.InFrame
import io.github.garemat.crumpet.data.QueuedMsg
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class OutgoingTest {
    private val history = listOf(ChatLine(false, "morning"), ChatLine(true, "Morning."))
    private val waiting = ChatLine(false, "feed the cat", id = 5, pending = true)
    private fun seen(lines: List<ChatLine>) = lines.map { it.text to it.pending }

    @Test fun `sent as the connection died, it stays and is delivered on the next one`() {
        val back = Outgoing.afterHistory(history, history + waiting, listOf(QueuedMsg(5, "feed the cat", 5)))
        assertEquals("feed the cat" to true, seen(back).last())
        assertEquals("feed the cat" to false, seen(Outgoing.received(back, 5, "feed the cat", false)).last())
    }

    @Test fun `he had it all along, so it shows once`() {
        val had = history + ChatLine(false, "feed the cat") + ChatLine(true, "Will do.")
        val back = Outgoing.afterHistory(had, history + waiting, listOf(QueuedMsg(5, "feed the cat", 5)))
        assertEquals(had, Outgoing.received(back, 5, "feed the cat", true))
    }

    @Test fun `it isn't lost when history is slower than the receipt`() {
        assertEquals(3, Outgoing.afterHistory(history, history + waiting, emptyList()).size)
        assertEquals("feed the cat" to false, seen(Outgoing.received(history, 5, "feed the cat", false)).last())
    }

    @Test fun `just opened, what's waiting shows, in order`() {
        val back = Outgoing.afterHistory(history, listOf(ChatLine(false, "two", id = 6, pending = true)), listOf(QueuedMsg(5, "one", 5), QueuedMsg(6, "two", 6)))
        assertEquals(listOf("one" to true, "two" to true), seen(back).drop(2))
    }

    @Test fun `the brain's frame reads`() {
        val f = Json.decodeFromString<InFrame>("""{"type":"received","id":1766700000123,"again":true}""")
        assertEquals(1766700000123, f.sentId)
        assertEquals(true, f.again)
    }
}
