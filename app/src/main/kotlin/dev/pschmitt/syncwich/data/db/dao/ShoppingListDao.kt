package dev.pschmitt.syncwich.data.db.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import dev.pschmitt.syncwich.data.db.entity.ShoppingListEntity
import dev.pschmitt.syncwich.data.db.entity.ShoppingListItemEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ShoppingListDao {

    @Query("SELECT * FROM shopping_lists ORDER BY name COLLATE NOCASE ASC")
    fun observeLists(): Flow<List<ShoppingListEntity>>

    @Query("SELECT * FROM shopping_lists WHERE id = :listId")
    fun observeList(listId: String): Flow<ShoppingListEntity?>

    @Query(
        "SELECT * FROM shopping_list_items WHERE shoppingListId = :listId AND deletePending = 0 " +
            "ORDER BY position ASC"
    )
    fun observeItems(listId: String): Flow<List<ShoppingListItemEntity>>

    @Query("SELECT * FROM shopping_list_items WHERE id = :itemId")
    suspend fun getItem(itemId: String): ShoppingListItemEntity?

    @Query("SELECT * FROM shopping_list_items WHERE shoppingListId = :listId")
    suspend fun getItems(listId: String): List<ShoppingListItemEntity>

    /** Checked-state changes of items the server already has. */
    @Query(
        "SELECT * FROM shopping_list_items " +
            "WHERE checkedPending = 1 AND createPending = 0 AND deletePending = 0"
    )
    suspend fun getPendingCheckedItems(): List<ShoppingListItemEntity>

    /** Items waiting to be sent, oldest first; refused ones wait for the user instead. */
    @Query(
        "SELECT * FROM shopping_list_items " +
            "WHERE createPending = 1 AND deletePending = 0 AND syncError IS NULL " +
            "ORDER BY position ASC"
    )
    suspend fun getPendingNewItems(): List<ShoppingListItemEntity>

    @Query("SELECT * FROM shopping_list_items WHERE deletePending = 1")
    suspend fun getPendingRemovedItems(): List<ShoppingListItemEntity>

    /** Every item with a change the server does not have yet, refused ones included. */
    @Query(
        "SELECT COUNT(*) FROM shopping_list_items " +
            "WHERE createPending = 1 OR checkedPending = 1 OR deletePending = 1"
    )
    fun observeUnsentCount(): Flow<Int>

    /** The changes of one list that go out on their own; refused items wait for the user. */
    @Query(
        "SELECT COUNT(*) FROM shopping_list_items WHERE shoppingListId = :listId " +
            "AND syncError IS NULL " +
            "AND (createPending = 1 OR checkedPending = 1 OR deletePending = 1)"
    )
    fun observeWaitingCount(listId: String): Flow<Int>

    @Upsert suspend fun upsertLists(lists: List<ShoppingListEntity>)

    @Upsert suspend fun upsertItems(items: List<ShoppingListItemEntity>)

    /** The local position after every item already on the list. */
    @Query(
        "SELECT COALESCE(MAX(position) + 1, 0) FROM shopping_list_items " +
            "WHERE shoppingListId = :listId"
    )
    suspend fun nextPosition(listId: String): Int

    @Query("UPDATE shopping_list_items SET createAttempted = 1 WHERE id = :itemId")
    suspend fun markCreateAttempted(itemId: String)

    @Query("UPDATE shopping_list_items SET syncError = :message WHERE id = :itemId")
    suspend fun setSyncError(itemId: String, message: String?)

    /** Changes the text of an item that is not on the server yet and queues it again. */
    @Query(
        "UPDATE shopping_list_items SET display = :text, syncError = NULL " +
            "WHERE id = :itemId AND createPending = 1"
    )
    suspend fun updateNewItemText(itemId: String, text: String)

    /** A new item is sent with its current checked state, so only synced ones become pending. */
    @Query(
        "UPDATE shopping_list_items SET checked = :checked, " +
            "checkedPending = CASE createPending WHEN 1 THEN 0 ELSE 1 END WHERE id = :itemId"
    )
    suspend fun setChecked(itemId: String, checked: Boolean)

    /** Marks [sentChecked] as synced unless the user toggled the item again since. */
    @Query(
        "UPDATE shopping_list_items SET checkedPending = 0 " +
            "WHERE id = :itemId AND checked = :sentChecked"
    )
    suspend fun clearCheckedPending(itemId: String, sentChecked: Boolean)

    @Query("UPDATE shopping_list_items SET deletePending = :pending WHERE id = :itemId")
    suspend fun setDeletePending(itemId: String, pending: Boolean)

    /** Lists that still hold an unsent item stay, so that item is never lost with its list. */
    @Query(
        "DELETE FROM shopping_lists WHERE id NOT IN (:keepIds) AND id NOT IN " +
            "(SELECT shoppingListId FROM shopping_list_items WHERE createPending = 1)"
    )
    suspend fun deleteListsNotIn(keepIds: List<String>)

    /** Everything the server knows about; items it has not seen yet stay. */
    @Query("DELETE FROM shopping_list_items WHERE shoppingListId = :listId AND createPending = 0")
    suspend fun deleteSyncedItems(listId: String)

    @Query("DELETE FROM shopping_list_items WHERE id = :itemId")
    suspend fun deleteItem(itemId: String)

    /**
     * Upserts the current list-of-lists and removes only lists no longer returned by the server -
     * deliberately not a delete-all-then-reinsert like `CategoryDao.replaceAll`, because
     * [ShoppingListItemEntity] cascades off a list's id: wiping every list row on every refresh
     * would also wipe every list's cached items (fetched separately by [replaceItems], on-demand,
     * like `RecipeDetailEntity`) even though nothing about them changed.
     */
    @Transaction
    suspend fun replaceAllLists(lists: List<ShoppingListEntity>) {
        deleteListsNotIn(lists.map { it.id })
        upsertLists(lists)
    }

    /**
     * Atomically replaces one list's items with the server's, e.g. after that list's detail is
     * re-fetched. Local changes the server has not seen yet win: waiting new items stay, a pending
     * checked state is kept and a removed item stays hidden.
     */
    @Transaction
    suspend fun replaceItems(listId: String, items: List<ShoppingListItemEntity>) {
        val local = getItems(listId).associateBy { it.id }
        deleteSyncedItems(listId)
        upsertItems(
            items
                // Our own create, landed without an answer: the queue adopts it.
                .filterNot { local[it.id]?.createPending == true }
                .map { item ->
                    val previous = local[item.id] ?: return@map item
                    item.copy(
                        checked = if (previous.checkedPending) previous.checked else item.checked,
                        checkedPending = previous.checkedPending,
                        deletePending = previous.deletePending,
                    )
                }
        )
    }

    /**
     * Takes an item off the list: one the server never heard of is simply dropped, any other one is
     * hidden until the server deleted it.
     */
    @Transaction
    suspend fun removeLocally(itemId: String) {
        val item = getItem(itemId) ?: return
        if (item.createPending && !item.createAttempted) deleteItem(itemId)
        else setDeletePending(itemId, true)
    }

    /**
     * Swaps the waiting item [localId] for the server's [remote] copy of it, which usually has the
     * same id but another one when the server merged it into an existing item. What the user did
     * while the request ran is kept. Returns false when the text was changed meanwhile and still
     * has to be sent.
     */
    @Transaction
    suspend fun adoptCreatedItem(
        localId: String,
        sentText: String,
        remote: ShoppingListItemEntity,
    ): Boolean {
        val current = getItem(localId) ?: return true
        if (current.deletePending) {
            // Removed meanwhile. An item it was merged into is somebody else's and stays.
            if (remote.id != localId) deleteItem(localId)
            return true
        }
        if (current.display != sentText) return false
        deleteItem(localId)
        upsertItems(
            listOf(
                remote.copy(
                    checked = current.checked,
                    checkedPending = current.checked != remote.checked,
                )
            )
        )
        return true
    }
}
