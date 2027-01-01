package io.github.garemat.crumpet.ui

import io.github.garemat.crumpet.data.About
import io.github.garemat.crumpet.data.ChatLine
import io.github.garemat.crumpet.data.InFrame
import io.github.garemat.crumpet.data.QueuedMsg
import io.github.garemat.crumpet.ui.components.find
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplyTest {
    @Test fun `it says which message, and only the start of a long one`() {
        val about = ChatLine(true, "a".repeat(299) + "\uD83D\uDCA7 and more", at = 7).asAbout()
        assertEquals(About("a".repeat(299), mine = false, at = 7, cut = true), about)  // no half an emoji
        assertEquals(About("hi", mine = true, at = 5), ChatLine(false, "hi", id = 5).asAbout())
    }

    @Test fun `not to one he hasn't had, or is still saying`() {
        assertFalse(ChatLine(false, "hi", pending = true).canReply)
        assertFalse(ChatLine(true, "well", live = "t1").canReply)
        assertFalse(ChatLine(true, "").canReply)
        assertTrue(ChatLine(false, "", imageUri = "/x.img").canReply)
    }

    @Test fun `the right one of two the same is found again`() {
        val lines = listOf(ChatLine(true, "Yes.", at = 100), ChatLine(false, "Yes.", at = 110), ChatLine(true, "Yes.", at = 900))
        assertEquals(0, lines.find(About("Yes.", at = 120)))
        assertEquals(2, lines.find(About("Yes.", at = 800)))
        assertEquals(-1, lines.find(About("No.", at = 800)))
    }

    @Test fun `it survives waiting for a connection`() {
        val about = About("Yes.", at = 100)
        val queued = Json.decodeFromString<QueuedMsg>(Json.encodeToString(QueuedMsg(5, "since when?", 5, about)))
        val back = Outgoing.afterHistory(emptyList(), emptyList(), listOf(queued))
        assertEquals(about, back.single().about)
        assertEquals(QueuedMsg(5, "old", 5), Json.decodeFromString<QueuedMsg>("""{"id":5,"text":"old","ts":5}"""))  // from before this version
    }

    @Test fun `a reply to a card waits with the card's name on it, and is never mistaken for a message`() {
        val about = About("Release Garden?", card = "release-7", action = "change")
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val queued = json.encodeToString(QueuedMsg(5, "bigger buttons", 5, about))
        assertTrue(""""do":"change"""" in queued)
        assertEquals(about, json.decodeFromString<QueuedMsg>(queued).about)
        assertEquals(-1, listOf(ChatLine(true, "Release Garden?", at = 1)).find(about))
        assertEquals(about, json.decodeFromString<InFrame>("""{"type":"reply","text":"When?","still":{"text":"Release Garden?","card":"release-7","do":"change"}}""").still)
    }

    @Test fun `a spoken one shows it once the turn is over`() {
        val f = Json { ignoreUnknownKeys = true }.decodeFromString<InFrame>(
            """{"type":"exchange","user":"since when?","reply":"Noon.","about":{"text":"Yes.","mine":false,"at":0,"file":"","picture":false,"cut":false}}""")
        val lines = LiveChat.finish(emptyList(), null, f.user, f.reply, f.source, f.about, 9)
        assertEquals(listOf(About("Yes."), null), lines.map { it.about })
    }
}
