package dev.pschmitt.syncwich.data.repository

import dev.pschmitt.syncwich.data.db.dao.LoadedContentDao
import dev.pschmitt.syncwich.data.db.entity.LoadedContentEntity
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** What this phone has loaded from the server at least once, see [LoadedContentEntity]. */
@Singleton
class LoadedContentRepository @Inject constructor(private val dao: LoadedContentDao) {

    fun observeRecipesLoaded(): Flow<Boolean> = observe(listOf(LoadedContentEntity.RECIPES))

    fun observeShoppingListsLoaded(): Flow<Boolean> =
        observe(listOf(LoadedContentEntity.SHOPPING_LISTS))

    fun observeShoppingListItemsLoaded(listId: String): Flow<Boolean> =
        observe(listOf(LoadedContentEntity.shoppingListItems(listId)))

    /** True only when every day from [start] to [end] was loaded. */
    fun observeMealPlanLoaded(start: LocalDate, end: LocalDate): Flow<Boolean> =
        observe(mealPlanDays(start, end))

    suspend fun markRecipesLoaded() = mark(listOf(LoadedContentEntity.RECIPES))

    suspend fun markShoppingListsLoaded() {
        dao.forgetRemovedShoppingLists()
        mark(listOf(LoadedContentEntity.SHOPPING_LISTS))
    }

    suspend fun markShoppingListItemsLoaded(listId: String) =
        mark(listOf(LoadedContentEntity.shoppingListItems(listId)))

    suspend fun markMealPlanLoaded(start: LocalDate, end: LocalDate) =
        mark(mealPlanDays(start, end))

    private fun observe(scopes: List<String>): Flow<Boolean> =
        dao.observeLoadedCount(scopes).map { it == scopes.size }.distinctUntilChanged()

    private suspend fun mark(scopes: List<String>) =
        dao.markLoaded(scopes.map(::LoadedContentEntity))

    private fun mealPlanDays(start: LocalDate, end: LocalDate): List<String> =
        generateSequence(start) { it.plusDays(1) }
            .takeWhile { it <= end }
            .map(LoadedContentEntity::mealPlanDay)
            .toList()
}
