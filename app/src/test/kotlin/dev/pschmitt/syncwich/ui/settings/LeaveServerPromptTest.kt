package dev.pschmitt.syncwich.ui.settings

import dev.pschmitt.syncwich.data.repository.UnsentChanges
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LeaveServerPromptTest {

    @Test
    fun `signing out with everything sent does not mention unsent changes`() {
        assertEquals(
            "Mealie didn't accept 2 “I made this” entries. They are only on this phone. " +
                signOutPrompt(UnsentChanges()).text,
            signOutPrompt(UnsentChanges(refusedMadeThis = 2)).text,
        )
        val prompt = signOutPrompt(UnsentChanges())

        assertEquals("Sign out", prompt.leave)
        assertFalse(prompt.text.contains("been sent"))
    }

    @Test
    fun `signing out with unsent changes says what is lost and offers to stay`() {
        val prompt = signOutPrompt(UnsentChanges(shopping = 3, ratings = 1))

        assertTrue(prompt.text.startsWith("3 shopping changes and 1 rating haven't been sent yet."))
        assertEquals("Stay signed in", prompt.stay)
        assertEquals("Sign out and lose them", prompt.leave)
    }

    @Test
    fun `a single change of any kind asks before it is lost`() {
        mapOf(
                UnsentChanges(shopping = 1) to "1 shopping change hasn't been sent yet.",
                UnsentChanges(favorites = 1) to "1 favorite hasn't been sent yet.",
                UnsentChanges(ratings = 1) to "1 rating hasn't been sent yet.",
                UnsentChanges(madeThis = 1) to "1 “I made this” entry hasn't been sent yet.",
            )
            .forEach { (changes, text) ->
                assertEquals(text, unsentChangesText(changes))
                assertEquals("Sign out and lose them", signOutPrompt(changes).leave)
            }
    }

    @Test
    fun `all kinds are listed`() {
        assertEquals(
            "2 shopping changes, 1 favorite, 2 ratings and 3 “I made this” entries " +
                "haven't been sent yet.",
            unsentChangesText(UnsentChanges(2, 1, 2, 3)),
        )
    }

    @Test
    fun `switching servers warns the same way`() {
        val prompt = serverSwitchPrompt(UnsentChanges(favorites = 2))

        assertTrue(prompt.text.startsWith("2 favorites haven't been sent yet."))
        assertEquals("Switch and lose them", prompt.leave)
    }

    @Test
    fun `restoring a backup warns the same way`() {
        val prompt = restorePrompt(UnsentChanges(shopping = 1))

        assertTrue(prompt.text.startsWith("1 shopping change hasn't been sent yet."))
        assertEquals("Don't restore", prompt.stay)
        assertEquals("Restore and lose them", prompt.leave)
    }
}
