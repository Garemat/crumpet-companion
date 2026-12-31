package io.github.garemat.crumpet.ui

import io.github.garemat.crumpet.data.About
import io.github.garemat.crumpet.data.ChatLine
import io.github.garemat.crumpet.data.HistMsg
import io.github.garemat.crumpet.data.InFrame
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ThreadsTest {
    private fun mine(text: String, id: Long, row: Long = 0, thread: Long = 0, about: About? = null) = ChatLine(false, text, id = id, row = row, thread = thread, about = about)

    @Test fun `an answer right below its message needs no quote`() {
        val lines = Threads.answered(listOf(mine("hi", 1)), "Hello.", 1, 7, 0, 5)
        assertNull(Threads.quoted(lines, 1))
        assertEquals(listOf(7L, 7L), lines.map { it.row })
    }

    @Test fun `with several asked at once, each answer says which`() {
        var lines = listOf(mine("tea?", 1), mine("rain?", 2))
        lines = Threads.answered(lines, "Yes please.", 1, 7, 0, 5)
        lines = Threads.answered(lines, "A bit.", 2, 8, 0, 6)
        assertEquals(listOf(null, null, "tea?", "rain?"), lines.indices.map { Threads.quoted(lines, it)?.text })
    }

    @Test fun `late news says what it's about once they've moved on`() {
        val about = About("build it", mine = true, at = 1)
        val start = listOf(mine("build it", 1, row = 3), ChatLine(true, "On it.", row = 3))
        val news = ChatLine(true, "Built.", about = about, row = 5, thread = 3)
        assertNull(Threads.quoted(start + news, 2))
        val later = start + mine("rain?", 9, row = 4) + ChatLine(true, "No.", row = 4) + news
        assertEquals(about, Threads.quoted(later, 4))
        assertEquals(listOf(0, 1, 0, 0, 0), later.indices.map { Threads.replies(later, it) })
        assertEquals(about, Threads.quoted(listOf(news), 0))  // what it answers has scrolled away
    }

    @Test fun `an older brain says none of it`() {
        val f = Json { ignoreUnknownKeys = true }.decodeFromString<InFrame>("""{"type":"reply","text":"Hello."}""")
        val lines = Threads.answered(listOf(mine("hi", 1), mine("you there?", 2)), f.text!!, f.to, f.row, f.thread, 5)
        assertEquals(listOf(null, null, null), lines.indices.map { Threads.quoted(lines, it) })
        assertEquals(listOf(0, 0, 0), lines.indices.map { Threads.replies(lines, it) })
    }

    @Test fun `the whole thread keeps this phone's pictures and what came since`() {
        val here = listOf(ChatLine(false, "this one", imageUri = "/a.img", row = 4, thread = 3), ChatLine(true, "Newest.", row = 9, thread = 3))
        val whole = listOf(HistMsg("user", "which bike? [+1 image(s)]", ts = "x", row = 3, thread = 3), HistMsg("user", "this one [+1 image(s)]", row = 4, thread = 3))
        val lines = Threads.whole(whole, here) { if (it == "x") 5 else 0 }
        assertEquals(listOf("which bike? (picture)", "this one", "Newest."), lines.map { it.text })
        assertEquals("/a.img", lines[1].imageUri)
        assertEquals(5L, lines[0].at)
    }

    @Test fun `a message brought back after a reconnect still gets its answer`() {
        val back = LiveChat.finish(emptyList(), null, "tea?", "", "app", to = 1)
        val lines = Threads.answered(back + mine("rain?", 2), "Yes please.", 1, 7, 0, 5)
        assertEquals("tea?", Threads.quoted(lines, 2)?.text)
    }
}
