package dev.pschmitt.syncwich.data.repository

import dev.pschmitt.syncwich.data.db.entity.RecipeActionEntity
import dev.pschmitt.syncwich.data.db.entity.RecipeTimelineEventEntity
import dev.pschmitt.syncwich.data.db.entity.ShoppingListItemEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class UnsentChangesRepositoryTest {

    @Test
    fun `every kind of queued write is counted and sent ones are not`() = runTest {
        val shopping =
            FakeShoppingListDao(
                items =
                    listOf(
                        item("new").copy(createPending = true),
                        item("ticked").copy(checkedPending = true),
                        item("removed").copy(deletePending = true),
                        item("sent"),
                    )
            )
        val actions = RecipeActionRepositoryTest.FakeRecipeActionDao()
        actions.upsertAll(
            listOf(
                RecipeActionEntity("both", "both", favoritePending = true, ratingPending = true),
                RecipeActionEntity("rated", "rated", ratingPending = true),
                RecipeActionEntity("sent", "sent", isFavorite = true, rating = 4),
            )
        )
        val timeline = RecipeTimelineRepositoryTest.FakeRecipeTimelineEventDao()
        timeline.upsertAll(
            listOf(
                RecipeTimelineEventEntity("a", "both", "You made this", pending = true),
                RecipeTimelineEventEntity("b", "both", "Someone made this"),
                RecipeTimelineEventEntity("c", "gone", "You made this", syncError = "Gone"),
            )
        )

        val unsent = UnsentChangesRepository(shopping, actions, timeline).observe().first()

        assertEquals(
            UnsentChanges(
                shopping = 3,
                favorites = 1,
                ratings = 2,
                madeThis = 1,
                refusedMadeThis = 1,
            ),
            unsent,
        )
        assertEquals(7, unsent.total)
    }

    private fun item(id: String) =
        ShoppingListItemEntity(
            id = id,
            shoppingListId = "list",
            display = id,
            note = id,
            checked = false,
            position = 0,
        )
}
