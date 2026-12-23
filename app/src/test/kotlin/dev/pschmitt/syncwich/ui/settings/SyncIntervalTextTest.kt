package dev.pschmitt.syncwich.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class SyncIntervalTextTest {
    @Test
    fun `one hour reads naturally`() {
        assertEquals("every hour", syncIntervalText(1))
        assertEquals("every 6 hours", syncIntervalText(6))
    }
}
