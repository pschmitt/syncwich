package dev.pschmitt.syncwich.ui.recipes

import dev.pschmitt.syncwich.data.db.entity.RecipeTimelineEventEntity
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CookingStepsTest {

    @Test
    fun `the timer takes the first duration of a step`() {
        mapOf(
                "Fry for 10 minutes." to 600,
                "Bake 10-12 min, then rest 5 minutes" to 600,
                "Simmer for 1 hour and 30 minutes" to 5_400,
                "2 Stunden ruhen lassen" to 7_200,
                "30 Sekunden mixen" to 30,
                "Blend for 45 seconds" to 45,
            )
            .forEach { (text, seconds) -> assertEquals(text, seconds, stepDurationSeconds(text)) }
        assertNull(stepDurationSeconds("Cut into 2 mm slices and add 3 handfuls of rice"))
        assertNull(stepDurationSeconds("Heat the oven to 200 degrees"))
        assertNull(stepDurationSeconds("Leave for 99999 hours"))
    }

    @Test
    fun `timer text`() {
        assertEquals("10:00", formatTimer(600))
        assertEquals("0:05", formatTimer(5))
        assertEquals("1:30:00", formatTimer(5_400))
        assertEquals("0:00", formatTimer(-3))
    }

    @Test
    fun `cooking goes on at the first open step`() {
        assertEquals(0, firstOpenStep(4, emptySet()))
        assertEquals(2, firstOpenStep(4, setOf(0, 1, 3)))
        assertEquals(0, firstOpenStep(2, setOf(0, 1)))
    }

    @Test
    fun `only made-this events count as cooked`() {
        fun event(id: String, subject: String, type: String, day: Long) =
            RecipeTimelineEventEntity(
                localId = id,
                recipeId = "r",
                subject = subject,
                eventType = type,
                timestamp = day * 86_400_000L,
            )
        val events =
            listOf(
                event("1", "Recipe Created", "system", 1),
                event("2", "Sam made this", "comment", 10),
                event("3", "You made this", "comment", 20),
                event("4", "Too salty", "comment", 21),
            )
        val dates = listOf(LocalDate.ofEpochDay(20), LocalDate.ofEpochDay(10))
        assertEquals(CookingHistory(dates, true), cookingHistory(events, ZoneOffset.UTC))
        // Without the start of the timeline there may be more.
        assertEquals(CookingHistory(dates, false), cookingHistory(events.drop(1), ZoneOffset.UTC))
        assertEquals(mapOf("r" to dates.first()), lastCooked(events, ZoneOffset.UTC))
    }

    @Test
    fun `summary line`() {
        val today = LocalDate.of(2026, 12, 23)
        val october = LocalDate.of(2026, 10, 4)
        assertEquals(
            "35 minutes. Made twice, last in October.",
            recipeSummaryLine(
                "35 minutes",
                CookingHistory(listOf(october, october.minusDays(9)), true),
                null,
                today,
            ),
        )
        assertEquals(
            "Last made in May 2025.",
            recipeSummaryLine(null, CookingHistory(), "2025-05-02T10:00:00", today),
        )
        assertEquals(
            "Last made in October.",
            recipeSummaryLine(null, CookingHistory(listOf(october), false), null, today),
        )
        assertNull(recipeSummaryLine(" ", CookingHistory(), null, today))
    }
}
