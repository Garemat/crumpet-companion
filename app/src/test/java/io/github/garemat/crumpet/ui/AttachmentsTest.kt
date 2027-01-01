package io.github.garemat.crumpet.ui

import io.github.garemat.crumpet.data.ChatLine
import io.github.garemat.crumpet.data.HistMsg
import io.github.garemat.crumpet.data.SentImage
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AttachmentsTest {
    @Test fun `picking again adds to what's there, without doubles or going over`() {
        assertEquals(listOf(1, 2, 3), Attachments.add(listOf(1, 2), listOf(2, 3)))
        assertEquals((1..10).toList(), Attachments.add((1..8).toList(), (7..20).toList()))
    }

    @Test fun `files are named under the words`() {
        assertEquals("look\n📎 a.pdf\n📎 b.txt", Attachments.shown("look", listOf("a.pdf", "b.txt")))
        assertEquals("📎 a.pdf", Attachments.shown("", listOf("a.pdf")))
        assertEquals("look", Attachments.shown("look", emptyList()))
    }

    @Test fun `too much is noticed`() {
        val to = File.createTempFile("copy", null)
        assertTrue(Attachments.copy(ByteArray(200_000).inputStream(), to, 200_000) && to.length() == 200_000L)
        assertFalse(Attachments.copy(ByteArray(200_001).inputStream(), to, 200_000))
        to.delete()
    }

    @Test fun `pictures find their message again after a reload`() {
        val sent = mutableListOf(
            SentImage("look [+1 image(s)]", "/old", 1), SentImage("", "/a", 2, listOf("/b"), row = 7, shown = "look\n📎 a.pdf"), SentImage("[+2 image(s)]", "/c", 3, listOf("/d")))
        assertEquals(listOf("/a", "/b"), Attachments.kept(sent, HistMsg("user", "look\n\n[attached a.pdf]: words [+2 image(s)]", row = 7))!!.paths)
        assertNull(Attachments.kept(sent, HistMsg("user", "look", row = 8)))
        assertNull(Attachments.kept(sent, HistMsg("crumpet", "[+2 image(s)]", row = 9)))
        assertEquals("/old", Attachments.kept(sent, HistMsg("user", "look [+1 image(s)]", row = 3))!!.path)  // its answer never came
        assertEquals(listOf("/c", "/d"), Attachments.kept(sent, HistMsg("user", Attachments.marker("", 2), row = 4))!!.paths)
        assertTrue(sent.isEmpty())
    }

    @Test fun `what an older version kept still opens`() {
        assertEquals(listOf("/x"), Json.decodeFromString<SentImage>("""{"marker":"a","path":"/x","ts":1}""").paths)
        assertEquals(listOf("/x"), Json.decodeFromString<ChatLine>("""{"fromCrumpet":false,"text":"a","imageUri":"/x"}""").pictures)
    }
}
