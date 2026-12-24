package dev.pschmitt.syncwich.data.repository

import dev.pschmitt.syncwich.data.db.dao.LoadedContentDao
import dev.pschmitt.syncwich.data.db.entity.LoadedContentEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** In-memory [LoadedContentDao]; [lists] stands in for the shopping_lists table it looks at. */
internal class FakeLoadedContentDao(private val lists: FakeShoppingListDao? = null) :
    LoadedContentDao {
    private val scopes = MutableStateFlow(emptySet<String>())

    override suspend fun markLoaded(scopes: List<LoadedContentEntity>) {
        this.scopes.value += scopes.map { it.scope }
    }

    override fun observeLoadedCount(scopes: List<String>): Flow<Int> =
        this.scopes.map { loaded -> scopes.count { it in loaded } }

    override suspend fun forgetRemovedShoppingLists() {
        val left =
            lists?.observeLists()?.first().orEmpty().map {
                LoadedContentEntity.shoppingListItems(it.id)
            }
        scopes.value =
            scopes.value
                .filter {
                    !it.startsWith(LoadedContentEntity.SHOPPING_LIST_PREFIX) || it in left
                }
                .toSet()
    }
}
