package dev.pschmitt.syncwich.data.crash

import io.sentry.SentryEvent
import io.sentry.protocol.Message
import io.sentry.protocol.Request
import io.sentry.protocol.User
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SentryEventScrubberTest {
    @Test
    fun scrubRemovesUserContentAndRequestMetadata() {
        val event = SentryEvent(IllegalStateException("private recipe and token"))
        event.message = Message().apply { message = "private server URL" }
        event.user = User().apply { id = "private-user-id" }
        event.request = Request().apply { url = "https://example.invalid/private" }
        event.setExtra("recipe", "private recipe")
        event.setTag("private", "value")

        SentryEventScrubber.scrub(event)

        assertNull(event.message)
        assertNull(event.user)
        assertNull(event.request)
        assertNull(event.breadcrumbs)
        assertNull(event.exceptions?.firstOrNull()?.value)
        assertEquals(emptyMap<String, Any>(), event.extras)
        assertEquals(emptyMap<String, String>(), event.tags)
        assertTrue(event.contexts.isEmpty())
    }
}
