package dev.pschmitt.syncwich.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LeaveServerPromptTest {

    @Test
    fun `signing out with everything sent does not mention shopping lists`() {
        val prompt = signOutPrompt(unsentChanges = 0)

        assertEquals("Sign out", prompt.leave)
        assertFalse(prompt.text.contains("shopping-list"))
    }

    @Test
    fun `signing out with unsent changes says how many and offers to stay`() {
        val prompt = signOutPrompt(unsentChanges = 3)

        assertTrue(prompt.text.startsWith("3 shopping-list changes have not been sent"))
        assertEquals("Stay signed in", prompt.stay)
        assertEquals("Sign out and lose them", prompt.leave)
    }

    @Test
    fun `a single unsent change reads naturally`() {
        assertTrue(
            signOutPrompt(unsentChanges = 1)
                .text
                .startsWith("1 shopping-list change has not been sent")
        )
    }

    @Test
    fun `switching servers warns the same way`() {
        val prompt = serverSwitchPrompt(unsentChanges = 2)

        assertTrue(prompt.text.startsWith("2 shopping-list changes have not been sent"))
        assertEquals("Switch and lose them", prompt.leave)
    }
}
