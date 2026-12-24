package dev.pschmitt.syncwich.ui.common

import dev.pschmitt.syncwich.ui.mealplan.mealPlanEmptyText
import dev.pschmitt.syncwich.ui.recipes.recipesEmptyText
import dev.pschmitt.syncwich.ui.shoppinglists.shoppingItemsBanner
import dev.pschmitt.syncwich.ui.shoppinglists.shoppingItemsEmptyText
import dev.pschmitt.syncwich.ui.shoppinglists.shoppingListsEmptyText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EmptyTextTest {

    private val screens =
        listOf<(Boolean?, Boolean) -> EmptyText>(
            ::shoppingItemsEmptyText,
            ::shoppingListsEmptyText,
            ::mealPlanEmptyText,
            { loaded, isRefreshing -> recipesEmptyText(loaded, isRefreshing, hasFilter = false) },
        )

    @Test
    fun `never loaded says it is not on this phone and needs a connection`() {
        screens.forEach { text ->
            val shown = text(false, false)
            assertTrue(shown.title, shown.title.contains("on this phone yet"))
            assertTrue(shown.subtitle, shown.subtitle.startsWith("Connect to Mealie"))
            assertFalse(shown.isLoading)
        }
    }

    @Test
    fun `only content that was loaded is called empty, also while it is refreshed`() {
        val expected =
            listOf(
                "No items yet",
                "No shopping lists yet",
                "Nothing planned this week",
                "No recipes yet",
            )

        assertEquals(expected, screens.map { it(true, false).title })
        assertEquals(expected, screens.map { it(true, true).title })
    }

    @Test
    fun `the first load and an unanswered cache show as loading`() {
        screens.forEach { text ->
            assertTrue(text(false, true).isLoading)
            assertTrue(text(null, false).isLoading)
        }
    }

    @Test
    fun `a search finds nothing only when there are recipes to search`() {
        assertEquals("No recipes match", recipesEmptyText(true, false, hasFilter = true).title)
        assertEquals(
            "Recipes aren't on this phone yet",
            recipesEmptyText(false, false, hasFilter = true).title,
        )
    }

    @Test
    fun `an item added offline does not hide that the rest of the list is missing`() {
        val missing = "The rest of this list isn't on this phone yet. Connect to Mealie to load it."

        assertEquals(missing, shoppingItemsBanner(loaded = false, errorMessage = "saved data"))
        assertEquals(missing, shoppingItemsBanner(loaded = false, errorMessage = null))
        assertEquals("saved data", shoppingItemsBanner(loaded = true, errorMessage = "saved data"))
        assertNull(shoppingItemsBanner(loaded = true, errorMessage = null))
    }

    @Test
    fun `without content the empty screen explains it, not a banner about saved data`() {
        assertNull(
            refreshBannerMessage(
                loaded = false,
                hasContent = false,
                errorMessage = "saved data",
                notLoaded = "missing",
            )
        )
    }
}
