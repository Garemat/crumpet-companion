package io.github.garemat.crumpet.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import io.github.garemat.crumpet.ui.components.keptIn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PictureAndLiveTest {
    @Test fun aPictureCantBeDraggedOffTheScreen() {
        val screen = IntSize(1000, 2000)
        assertEquals(0f, keptIn(Offset(300f, -300f), 1f, screen).getDistance(), 0f)
        assertEquals(Offset(500f, -1000f), keptIn(Offset(900f, -9000f), 2f, screen))
        assertEquals(Offset(20f, 30f), keptIn(Offset(20f, 30f), 2f, screen))
    }

    @Test fun onlyTheBrainsOwnLiveViewOpens() {
        assertTrue(LiveActivity.isLive("/live/abcdefghijklmnop_-12"))
        for (no in listOf("", "/live/", "/live/short", "@evil.example/live/abcdefghijklmnopq", "https://evil.example/live/abcdefghijklmnopq",
            "/live/abcdefghijklmnopq/../../admin", "/live/abcdefghijklmnopq?x=1", ".evil.example/live/abcdefghijklmnopq"))
            assertFalse(no, LiveActivity.isLive(no))
    }
}
