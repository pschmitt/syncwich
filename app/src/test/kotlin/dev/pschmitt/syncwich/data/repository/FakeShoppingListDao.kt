package dev.pschmitt.syncwich.data.repository

import dev.pschmitt.syncwich.data.db.dao.ShoppingListDao
import dev.pschmitt.syncwich.data.db.entity.ShoppingListEntity
import dev.pschmitt.syncwich.data.db.entity.ShoppingListItemEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/** In-memory [ShoppingListDao]; the transactions are the real default methods. */
internal class FakeShoppingListDao(
    lists: List<ShoppingListEntity> = emptyList(),
    items: List<ShoppingListItemEntity> = emptyList(),
) : ShoppingListDao {
    private val listsState = MutableStateFlow(lists)
    private val itemsState = MutableStateFlow(items)

    override fun observeLists(): Flow<List<ShoppingListEntity>> = listsState

    override fun observeList(listId: String): Flow<ShoppingListEntity?> = listsState.map {
        it.find { list -> list.id == listId }
    }

    override fun observeItems(listId: String): Flow<List<ShoppingListItemEntity>> =
        itemsState.map { items ->
            items
                .filter { it.shoppingListId == listId && !it.deletePending }
                .sortedBy { it.position }
        }

    override suspend fun getItem(itemId: String): ShoppingListItemEntity? =
        itemsState.value.find { it.id == itemId }

    override suspend fun getItems(listId: String): List<ShoppingListItemEntity> =
        itemsState.value.filter { it.shoppingListId == listId }

    override suspend fun getPendingCheckedItems(): List<ShoppingListItemEntity> =
        itemsState.value.filter { it.checkedPending && !it.createPending && !it.deletePending }

    override suspend fun getPendingNewItems(): List<ShoppingListItemEntity> =
        itemsState.value
            .filter { it.createPending && !it.deletePending && it.syncError == null }
            .sortedBy { it.position }

    override suspend fun getPendingRemovedItems(): List<ShoppingListItemEntity> =
        itemsState.value.filter { it.deletePending }

    override fun observeUnsentCount(): Flow<Int> = itemsState.map { items ->
        items.count { it.createPending || it.checkedPending || it.deletePending }
    }

    override fun observeWaitingCount(listId: String): Flow<Int> = itemsState.map { items ->
        items.count {
            it.shoppingListId == listId &&
                it.syncError == null &&
                (it.createPending || it.checkedPending || it.deletePending)
        }
    }

    override suspend fun upsertLists(lists: List<ShoppingListEntity>) {
        listsState.value =
            (listsState.value.associateBy { it.id } + lists.associateBy { it.id }).values.toList()
    }

    override suspend fun upsertItems(items: List<ShoppingListItemEntity>) {
        itemsState.value =
            (itemsState.value.associateBy { it.id } + items.associateBy { it.id }).values.toList()
    }

    override suspend fun nextPosition(listId: String): Int =
        (getItems(listId).maxOfOrNull { it.position } ?: -1) + 1

    override suspend fun markCreateAttempted(itemId: String) =
        change(itemId) { it.copy(createAttempted = true) }

    override suspend fun setSyncError(itemId: String, message: String?) =
        change(itemId) { it.copy(syncError = message) }

    override suspend fun updateNewItemText(itemId: String, text: String) =
        change(itemId) {
            if (it.createPending) it.copy(display = text, syncError = null) else it
        }

    override suspend fun setChecked(itemId: String, checked: Boolean) =
        change(itemId) { it.copy(checked = checked, checkedPending = !it.createPending) }

    override suspend fun clearCheckedPending(itemId: String, sentChecked: Boolean) =
        change(itemId) { if (it.checked == sentChecked) it.copy(checkedPending = false) else it }

    override suspend fun setDeletePending(itemId: String, pending: Boolean) =
        change(itemId) { it.copy(deletePending = pending) }

    override suspend fun deleteListsNotIn(keepIds: List<String>) {
        val withUnsent = itemsState.value.filter { it.createPending }.map { it.shoppingListId }
        listsState.value = listsState.value.filter { it.id in keepIds || it.id in withUnsent }
        val left = listsState.value.map { it.id }
        // The foreign key cascades.
        itemsState.value = itemsState.value.filter { it.shoppingListId in left }
    }

    override suspend fun deleteSyncedItems(listId: String) {
        itemsState.value =
            itemsState.value.filterNot { it.shoppingListId == listId && !it.createPending }
    }

    override suspend fun deleteItem(itemId: String) {
        itemsState.value = itemsState.value.filterNot { it.id == itemId }
    }

    private fun change(
        itemId: String,
        block: (ShoppingListItemEntity) -> ShoppingListItemEntity,
    ) {
        itemsState.value = itemsState.value.map { if (it.id == itemId) block(it) else it }
    }
}
