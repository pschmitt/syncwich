package dev.pschmitt.syncwich.sync

import dev.pschmitt.syncwich.data.repository.httpError
import java.net.UnknownHostException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncFailureMessageTest {

    @Test
    fun `a rejected sign-in is named even when other steps failed first`() {
        val failures = listOf(httpError(500), httpError(401))

        assertEquals(
            "Your sign-in is no longer valid. Sign in again.",
            syncFailureMessage(failures),
        )
        assertFalse(isWorthRetrying(failures))
    }

    @Test
    fun `being offline does not show the technical reason`() {
        val failures = listOf(UnknownHostException("Unable to resolve host \"example.test\""))

        assertEquals("Couldn't reach the server.", syncFailureMessage(failures))
        assertTrue(isWorthRetrying(failures))
    }

    @Test
    fun `server errors keep their code and anything else stays generic`() {
        assertEquals(
            "The server reported an error (503).",
            syncFailureMessage(listOf(httpError(503))),
        )
        assertEquals(
            "Some data couldn't be synced.",
            syncFailureMessage(listOf(IllegalStateException("Expected BEGIN_OBJECT at path $"))),
        )
    }
}
