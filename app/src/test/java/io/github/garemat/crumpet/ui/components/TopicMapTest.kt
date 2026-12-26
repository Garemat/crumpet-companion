package io.github.garemat.crumpet.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class TopicMapTest {
    @Test fun `all of it fits, in the middle`() {
        assertEquals(View(1f, 0f, 350f), fit(1000f, 2000f, 1000f, 1300f))
        assertEquals(View(.5f, 250f, 0f), fit(1000f, 650f, 1000f, 1300f))
    }

    @Test fun `a small page doesn't fill the screen`() {
        assertEquals(View(2f, 400f, 900f), fit(1000f, 2000f, 100f, 100f, most = 2f))
    }

    @Test fun `it can't be dragged off the screen`() {
        assertEquals(View(2f, 0f, -600f), kept(View(2f, 80f, -9000f), 1000f, 2000f, 1000f, 1300f))
        assertEquals(View(1f, 0f, 350f), kept(View(1f, 500f, -500f), 1000f, 2000f, 1000f, 1300f))  // smaller than the room: centred
    }
}
