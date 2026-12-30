package io.github.garemat.crumpet.push

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpotifyAnswerTest {
    @Test fun `a yes carries a code and what the brain checks it by`() {
        assertEquals("AQ-b_c" to "f00d", SpotifyWake.read("crumpet://spotify?code=AQ-b_c&state=f00d"))
        assertEquals("a+b" to "", SpotifyWake.read("crumpet://spotify/?code=a%2Bb"))
    }

    @Test fun `a no, or nothing, isn't a yes`() {
        assertNull(SpotifyWake.read("crumpet://spotify?error=access_denied&state=f00d"))
        assertNull(SpotifyWake.read("crumpet://spotify?code=&state=f00d"))
        assertNull(SpotifyWake.read("crumpet://spotify"))
    }

    @Test fun `only Spotify's own page is opened`() {
        assertTrue(SpotifyWake.isPage("https://accounts.spotify.com/authorize?client_id=x"))
        assertFalse(SpotifyWake.isPage("https://accounts.spotify.com.example.com/authorize?x"))
        assertFalse(SpotifyWake.isPage(""))
    }
}
