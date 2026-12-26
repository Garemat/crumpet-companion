package io.github.garemat.crumpet.push

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppNameTest {
    private val apps = listOf("Hevy", "Google Maps", "WhatsApp", "Discord", "Maps Go", "Spotify")

    @Test fun theExactNameThenTheNearest() {
        assertEquals("Hevy", closest("hevy", apps))
        assertEquals("WhatsApp", closest("whats app", apps))
        assertEquals("Maps Go", closest("maps", apps))
        assertEquals("Google Maps", closest("google", apps))
        assertEquals("Spotify", closest("the Spotify app", apps))
    }

    @Test fun nothingLikeItIsNothing() {
        assertNull(closest("calculator", apps))
        assertNull(closest("  ", apps))
    }
}
