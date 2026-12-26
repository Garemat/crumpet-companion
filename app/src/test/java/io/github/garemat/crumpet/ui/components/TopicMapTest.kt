package io.github.garemat.crumpet.ui.components

import io.github.garemat.crumpet.data.MemoryMap
import io.github.garemat.crumpet.data.MemoryTopic
import org.junit.Assert.assertEquals
import org.junit.Test

class TopicMapTest {
    @Test fun `all of it fits, in the middle`() {
        assertEquals(View(1f, 0f, 350f), fit(1000f, 2000f, 1000f, 1300f))
        assertEquals(View(.5f, 250f, 0f), fit(1000f, 650f, 1000f, 1300f))
    }

    @Test fun `a group is everything inside it, however deep`() {
        fun at(name: String, parent: String = "") = MemoryTopic(name, 0f, 0f, 1f, parent = parent)
        val map = MemoryMap(topics = listOf(at("WoW", "Video"), at("Chess", "Board"), at("Games", "Games"), at("Tea")),
            groups = listOf(at("Video", "Games"), at("Board", "Games"), at("Games")))
        assertEquals(setOf("WoW", "Chess", "Games"), map.within("Games"))
        assertEquals(setOf("Chess"), map.within("Board"))
        assertEquals(setOf("Tea"), map.within("Tea"))
    }

    @Test fun `it can't be dragged off the screen`() {
        assertEquals(View(2f, 0f, -600f), kept(View(2f, 80f, -9000f), 1000f, 2000f, 1000f, 1300f))
        assertEquals(View(1f, 0f, 350f), kept(View(1f, 500f, -500f), 1000f, 2000f, 1000f, 1300f))  // smaller than the room: centred
    }
}
