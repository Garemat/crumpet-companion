package io.github.garemat.crumpet.sync

import io.github.garemat.crumpet.sync.WorkCalendar.Entry
import org.junit.Assert.assertEquals
import org.junit.Test

class WorkCalendarTest {
    private fun at(start: Long, end: Long, allDay: Boolean = false, availability: Int = 0, status: Int = 1, answer: Int = 0) =
        Entry(start, end, allDay, availability, status, answer)

    @Test
    fun `only what they'll really be in counts`() {
        val kept = at(100, 200)
        assertEquals(
            listOf(100L..200L, 900L..950L),
            WorkCalendar.busy(listOf(kept, at(300, 400, availability = 1), at(300, 400, status = 2), at(300, 400, answer = 2), at(0, 5000, allDay = true),
                at(700, 700), at(900, 950, availability = 2, status = -1))),
        )
    }

    @Test
    fun `meetings that run together are one stretch`() {
        assertEquals(listOf(100L..400L, 500L..600L), WorkCalendar.busy(listOf(at(200, 400), at(500, 600), at(100, 250), at(150, 180), at(400, 400))))
    }
}
