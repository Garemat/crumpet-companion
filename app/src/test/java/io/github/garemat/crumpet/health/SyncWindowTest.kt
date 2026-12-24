package io.github.garemat.crumpet.health

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** The catch-up window: never smaller than 30 days, grows with brain downtime, capped. */
class SyncWindowTest {
    private val day = 24 * 60 * 60 * 1000L
    private val now = 1_800_000_000_000L

    @Test
    fun `a recent sync keeps the 30-day floor`() {
        assertEquals(30, SyncWindow.days(now - 3 * 60 * 60 * 1000L, now))
        assertEquals(30, SyncWindow.days(now - 20 * day, now))
    }

    @Test
    fun `brain downtime widens the window to cover it`() {
        // the real gap: last success 26 Jul, back in late Oct (~92 days)
        assertEquals(94, SyncWindow.days(now - 92 * day, now))
        assertEquals(43, SyncWindow.days(now - 40 * day - 1, now))  // a partial day rounds up
    }

    @Test
    fun `never synced reads everything, a nonsense watermark the floor, and it is capped`() {
        assertEquals(365, SyncWindow.days(0L, now))
        assertEquals(30, SyncWindow.days(now + day, now))  // clock went backwards
        assertEquals(365, SyncWindow.days(now - 900 * day, now))
    }

    @Test
    fun `the oldest day sent is a whole one, with the night before it`() {
        val london = ZoneId.of("Europe/London")
        for (at in listOf("2026-12-24T16:20:00Z", "2026-12-24T00:00:00Z", "2026-12-24T23:59:59Z")) {
            val first = SyncWindow.firstDay(30, Instant.parse(at), london)
            assertEquals(LocalDate.of(2026, 11, 24), first)
            assertEquals(Instant.parse("2026-11-23T00:00:00Z"), SyncWindow.readFrom(first, london))
        }
        // Across the clocks changing: still local midnight.
        val summer = SyncWindow.firstDay(30, Instant.parse("2026-11-10T12:00:00Z"), london)
        assertEquals(Instant.parse("2026-10-09T23:00:00Z"), SyncWindow.readFrom(summer, london))
    }
}
