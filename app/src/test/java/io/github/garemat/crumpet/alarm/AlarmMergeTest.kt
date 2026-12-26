package io.github.garemat.crumpet.alarm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AlarmMergeTest {
    private val now = 1_000_000L
    private fun alarm(key: String, inMs: Long = 60_000, off: Boolean = false, snoozed: Int = 0) = Alarm(key, now + inMs, key, off = off, snoozed = snoozed)

    @Test fun theBrainsListReplacesWhatWasHere() {
        val m = merge(listOf(alarm("old"), alarm("same")), listOf(alarm("same"), alarm("new", 5)), now)
        assertEquals(listOf("new", "same"), m.now.map { it.key })
        assertEquals(listOf("new"), m.fresh.map { it.key })
    }

    @Test fun oneTurnedOffHereStaysOffAndTheBrainIsTold() {
        val m = merge(listOf(alarm("a", off = true)), listOf(alarm("a")), now)
        assertTrue(m.now.single().off)
        assertEquals("a", m.unheard.single().key)
    }

    @Test fun itCanStillBeTurnedBackOnOnceTheBrainHasDroppedIt() {
        assertTrue(merge(listOf(alarm("a", off = true)), emptyList(), now).now.single().off)
    }

    @Test fun aSnoozedOneIsntLostWhenTheListArrives() {
        val m = merge(listOf(alarm("a", snoozed = 1)), emptyList(), now)
        assertEquals(1, m.now.single().snoozed)
    }

    @Test fun whatHasPassedIsntSet() {
        assertTrue(merge(emptyList(), listOf(alarm("late", -1)), now).now.isEmpty())
        assertTrue(merge(listOf(alarm("late", -1, off = true)), emptyList(), now).now.isEmpty())
    }

    @Test fun theScreenShowsTheNextDayAndAHalfOrTheNextOne() {
        val far = alarm("far", 80 * 3_600_000L)
        assertEquals(listOf("soon"), shown(listOf(far, alarm("soon")), now).map { it.key })
        assertEquals(listOf("far"), shown(listOf(far, alarm("later", 90 * 3_600_000L)), now).map { it.key })
        assertFalse(shown(listOf(alarm("gone", -5)), now).isNotEmpty())
    }
}
