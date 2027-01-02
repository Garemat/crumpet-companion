package io.github.garemat.crumpet.ui

import io.github.garemat.crumpet.ui.screens.greeting
import org.junit.Assert.assertEquals
import org.junit.Test

class GreetingTest {
    @Test
    fun goesByTheHour() {
        assertEquals(listOf("Still up?", "Still up?", "Morning.", "Morning.", "Afternoon.", "Evening.", "Evening."), listOf(0, 4, 5, 11, 12, 18, 23).map(::greeting))
    }
}
