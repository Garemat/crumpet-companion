package io.github.garemat.crumpet.ui

import io.github.garemat.crumpet.ui.screens.Table
import io.github.garemat.crumpet.ui.screens.tableAt
import org.junit.Assert.assertEquals
import org.junit.Test

class TableTest {
    @Test fun `only the life view holds the screen`() {
        assertEquals(Table.Life, tableAt("https://crumpet/app/magic/#life"))
        assertEquals(Table.Yes, tableAt("https://crumpet/app/magic/#setup"))
        assertEquals(Table.Yes, tableAt("https://crumpet/app/magic/"))
    }

    @Test fun `no other page can ask for it`() {
        for (url in listOf(null, "", "https://crumpet/app/", "https://crumpet/app/other/#life", "https://crumpet/app/magical/#life", "https://evil.com/app/magic/#life"))
            assertEquals(Table.No, tableAt(url))
    }
}
