package dev.pschmitt.syncwich.data.repository

import dev.pschmitt.syncwich.data.db.entity.ShoppingListEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LoadedContentRepositoryTest {

    private val lists =
        FakeShoppingListDao(lists = listOf(ShoppingListEntity("list-1", "Groceries", null)))
    private val repository = LoadedContentRepository(FakeLoadedContentDao(lists))

    @Test
    fun `nothing counts as loaded at first`() = runTest {
        assertFalse(repository.observeRecipesLoaded().first())
        assertFalse(repository.observeShoppingListsLoaded().first())
        assertFalse(repository.observeShoppingListItemsLoaded("list-1").first())
    }

    @Test
    fun `knowing the names of the lists says nothing about their items`() = runTest {
        repository.markShoppingListsLoaded()

        assertTrue(repository.observeShoppingListsLoaded().first())
        assertFalse(repository.observeShoppingListItemsLoaded("list-1").first())
    }

    @Test
    fun `a list that went away is unknown again, the others stay loaded`() = runTest {
        repository.markShoppingListItemsLoaded("list-1")
        repository.markShoppingListItemsLoaded("gone")

        repository.markShoppingListsLoaded()

        assertTrue(repository.observeShoppingListItemsLoaded("list-1").first())
        assertFalse(repository.observeShoppingListItemsLoaded("gone").first())
    }
}
