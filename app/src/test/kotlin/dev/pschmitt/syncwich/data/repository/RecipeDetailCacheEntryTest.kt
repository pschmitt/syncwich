package dev.pschmitt.syncwich.data.repository

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RecipeDetailCacheEntryTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `an opened recipe is remembered with its version`() {
        val body = """{"id":"r1","slug":"soup","name":"Soup","dateUpdated":"2026-01-02T03:04:05"}"""

        val entry = json.recipeDetailCacheEntry("r1", "soup", body, fetchedAt = 7)

        assertEquals("2026-01-02T03:04:05", entry.sourceUpdatedAt)
        assertEquals(body, entry.detailJson)
    }

    @Test
    fun `the id comes from the server when only the slug is known`() {
        val body = """{"id":"r1","slug":"soup","name":"Soup"}"""

        val entry = json.recipeDetailCacheEntry("", "soup", body, fetchedAt = 7)

        assertEquals("r1", entry.id)
        assertNull(entry.sourceUpdatedAt)
    }

    @Test
    fun `a detail this version cannot read is still cached`() {
        val entry = json.recipeDetailCacheEntry("r1", "soup", "{}", fetchedAt = 7)

        assertEquals("r1", entry.id)
        assertNull(entry.sourceUpdatedAt)
    }
}
