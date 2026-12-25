package dev.pschmitt.syncwich.ui.home

import dev.pschmitt.syncwich.data.api.dto.RecipeIngredientDto
import dev.pschmitt.syncwich.data.db.entity.MealPlanEntryEntity
import dev.pschmitt.syncwich.data.db.entity.RecipeSummaryEntity
import dev.pschmitt.syncwich.data.db.entity.ShoppingListItemEntity
import dev.pschmitt.syncwich.sync.SyncStatus
import dev.pschmitt.syncwich.sync.SyncStatusState
import dev.pschmitt.syncwich.sync.UNREACHABLE_MESSAGE
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TonightTest {

    /** A Wednesday. */
    private val today = LocalDate.of(2026, 12, 23)

    private fun entry(
        id: Long,
        date: LocalDate,
        type: String,
        recipe: String?,
        title: String = "",
    ) =
        MealPlanEntryEntity(
            id = id,
            date = date.toString(),
            entryType = type,
            title = title,
            text = "",
            recipeId = recipe,
            recipeName = recipe,
            recipeSlug = recipe,
            recipeImage = null,
            groupId = "g",
            userId = "u",
        )

    private fun recipe(id: String, totalTime: String? = null, lastMade: String? = null) =
        RecipeSummaryEntity(
            id = id,
            slug = id,
            name = id,
            description = "",
            image = null,
            rating = null,
            prepTime = null,
            totalTime = totalTime,
            dateAdded = null,
            dateUpdated = null,
            lastMade = lastMade,
        )

    private fun item(id: String, text: String, list: String = "l", checked: Boolean = false) =
        ShoppingListItemEntity(
            id = id,
            shoppingListId = list,
            display = text,
            note = null,
            checked = checked,
            position = 0,
        )

    @Test
    fun `tonight is today's dinner, other meals of today stay visible`() {
        val plan =
            tonightPlan(
                today,
                listOf(
                    entry(1, today, "lunch", null, "Leftovers"),
                    entry(2, today, "dinner", "curry"),
                    entry(3, today.plusDays(1), "dinner", "roast"),
                ),
                listOf(recipe("curry", totalTime = "35 minutes")),
            )

        assertEquals("curry", plan.dinner?.name)
        assertEquals("35 minutes", plan.dinner?.totalTime)
        // Wednesday (lunch) to Sunday.
        assertEquals((0L..4L).map(today::plusDays), plan.days.map { it.date })
        assertEquals(listOf("Leftovers"), plan.days[0].meals.map { it.name })
        assertEquals(listOf("roast"), plan.days[1].meals.map { it.name })
        assertEquals(emptyList<PlannedMeal>(), plan.days[2].meals)
    }

    @Test
    fun `a planned lunch is not claimed to be dinner`() {
        val plan = tonightPlan(today, listOf(entry(1, today, "lunch", "soup")), emptyList())
        assertNull(plan.dinner)
        assertEquals("soup", plan.days.first().meals.single().name)
    }

    @Test
    fun `the weekend looks into the next week`() {
        val sunday = LocalDate.of(2026, 12, 27)
        assertEquals(sunday, lastPlannedDay(today))
        assertEquals(sunday.plusDays(3), lastPlannedDay(sunday))
    }

    @Test
    fun `missing things are open items tonight's recipe needs`() {
        val ingredients =
            listOf("400 g firm tofu", "1 cucumber", "salt").map { RecipeIngredientDto(note = it) }
        val items =
            listOf(
                item("1", "2 cucumbers"),
                item("2", "Tofu"),
                item("3", "Salt", checked = true),
                item("4", "Coffee", list = "other"),
                item("5", "1 cucumber"),
                item("6", "sea salt"),
            )
        val hint = shoppingHint(ingredients, items)
        assertEquals("2 things missing for tonight", hint?.text)
        assertEquals("l", hint?.listId)
        assertEquals("5 things left to buy", shoppingHint(emptyList(), items)?.text)
        assertNull(shoppingHint(ingredients, items.map { it.copy(checked = true) }))
    }

    @Test
    fun `sync only speaks up when something waits, was refused or is old`() {
        val now = 20 * 86_400_000L
        fun notice(ageHours: Long, unsent: Int = 0, refused: Int = 0) =
            syncNotice(
                SyncStatus(SyncStatusState.ERROR, lastSyncAt = now - ageHours * 3_600_000L),
                refused,
                unsent,
                now,
                ZoneOffset.UTC,
            )
        assertNull(notice(ageHours = 5))
        assertEquals("2 waiting", notice(ageHours = 50, unsent = 2)?.text)
        assertEquals("1 to fix", notice(ageHours = 5, unsent = 2, refused = 1)?.text)
        assertEquals("From yesterday", notice(ageHours = 24)?.text)
        assertEquals("From Sunday", notice(ageHours = 72)?.text)
    }

    @Test
    fun `being offline is only an error when asked or when there is nothing to show`() {
        val offline = SyncStatus(errorMessage = UNREACHABLE_MESSAGE, lastSyncAt = 1L)
        assertNull(homeErrorMessage(offline, userAsked = false))
        assertEquals(UNREACHABLE_MESSAGE, homeErrorMessage(offline, userAsked = true))
        assertEquals(
            UNREACHABLE_MESSAGE,
            homeErrorMessage(offline.copy(lastSyncAt = null), userAsked = false),
        )
        val signedOut = offline.copy(errorMessage = "Sign in again.")
        assertEquals("Sign in again.", homeErrorMessage(signedOut, userAsked = false))
    }

    @Test
    fun `cooked lately tells time and day`() {
        fun text(made: String?) = cookedLatelyText(recipe("r", "25 minutes", made), today)
        assertEquals("25 min, made on Sunday", text("2026-12-20"))
        assertEquals("25 min, made last week", text("2026-12-12"))
        assertEquals("25 min, made in November", text("2026-11-12T18:00:00"))
        assertEquals("25 min, made in May 2025", text("2025-05-12"))
        assertEquals("25 min", text(null))
        assertNull(cookedLatelyText(recipe("r"), today))
    }

    @Test
    fun `plan messages name the recipe and the day`() {
        fun put(date: LocalDate) = PlanChange.Put(date, null, "dinner", "r", "", "", "Roast")
        assertEquals("Roast is planned for tonight", planChangeText(put(today), today))
        assertEquals("Roast is planned for Friday", planChangeText(put(today.plusDays(2)), today))
        assertEquals("Taken off the plan", planChangeText(PlanChange.Remove(1), today))
    }
}
