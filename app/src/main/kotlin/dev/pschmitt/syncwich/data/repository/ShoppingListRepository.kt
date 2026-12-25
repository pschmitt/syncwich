package dev.pschmitt.syncwich.data.repository

import dev.pschmitt.syncwich.data.api.ShoppingListsApi
import dev.pschmitt.syncwich.data.api.dto.CreateShoppingListItemDto
import dev.pschmitt.syncwich.data.api.dto.ShoppingListDto
import dev.pschmitt.syncwich.data.api.dto.ShoppingListItemDto
import dev.pschmitt.syncwich.data.api.dto.ShoppingListSummaryDto
import dev.pschmitt.syncwich.data.db.dao.ShoppingListDao
import dev.pschmitt.syncwich.data.db.entity.ShoppingListEntity
import dev.pschmitt.syncwich.data.db.entity.ShoppingListItemEntity
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import retrofit2.HttpException
import timber.log.Timber

/**
 * Cache-first, offline-first shopping-list access, see AGENTS.md's architecture section. Every read
 * is a [Flow] from Room; a failed refresh never clears cached data.
 *
 * Every change (adding, editing a waiting item, ticking, removing) is written to Room first and
 * sent by [syncPendingChanges], so it works offline and survives a restart. See
 * [CreateShoppingListItemDto] for why sending a new item twice does not duplicate it, and
 * `ShoppingListsApi`'s kdoc for why the checked-state sync round-trips the item's full raw JSON
 * instead of sending a partial typed body.
 */
@Singleton
class ShoppingListRepository
@Inject
constructor(
    private val shoppingListsApi: ShoppingListsApi,
    private val shoppingListDao: ShoppingListDao,
    private val loadedContent: LoadedContentRepository,
) {

    /**
     * One request sequence at a time: two passes would send the same item twice, and a detail
     * response fetched before an item was sent would remove it from the cache again.
     */
    private val lock = Mutex()

    fun observeLists(): Flow<List<ShoppingListEntity>> = shoppingListDao.observeLists()

    fun observeHasCachedLists(): Flow<Boolean> = observeLists().map { it.isNotEmpty() }

    fun observeList(listId: String): Flow<ShoppingListEntity?> = shoppingListDao.observeList(listId)

    /** False while the cached list-of-lists says nothing about the server. */
    fun observeListsLoaded(): Flow<Boolean> = loadedContent.observeShoppingListsLoaded()

    /** False for a list of which only the name, or items added here, are known. */
    fun observeItemsLoaded(listId: String): Flow<Boolean> =
        loadedContent.observeShoppingListItemsLoaded(listId)

    fun observeItems(listId: String): Flow<List<ShoppingListItemEntity>> =
        shoppingListDao.observeItems(listId)

    /** How many changes of this list wait to be sent, removed items included. */
    fun observeWaitingCount(listId: String): Flow<Int> = shoppingListDao.observeWaitingCount(listId)

    /**
     * Fetches every page of `/api/households/shopping/lists` and replaces the cached list-of-lists.
     * Deliberately does *not* touch any list's cached items - see
     * `ShoppingListDao.replaceAllLists`'s kdoc.
     */
    suspend fun refreshLists(): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                    val allItems = mutableListOf<ShoppingListSummaryDto>()
                    var page = 1
                    while (true) {
                        val response =
                            shoppingListsApi.getShoppingLists(
                                page = page,
                                perPage = ShoppingListsApi.DEFAULT_PAGE_SIZE,
                            )
                        allItems += response.items
                        if (response.items.isEmpty() || page >= response.totalPages) break
                        page++
                    }
                    shoppingListDao.replaceAllLists(allItems.map { it.toEntity() })
                    loadedContent.markShoppingListsLoaded()
                }
                .onFailure { Timber.w(it, "Shopping list refresh failed; keeping cached data") }
        }

    /**
     * Fetches one list's detail (including items) and caches it. Local changes that were not sent
     * yet are kept, see [ShoppingListDao.replaceItems].
     */
    suspend fun refreshListDetail(listId: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            lock
                .withLock {
                    attempt {
                        val detail = shoppingListsApi.getShoppingListDetail(listId)
                        shoppingListDao.upsertLists(listOf(detail.toEntity()))
                        shoppingListDao.replaceItems(listId, detail.listItems.map { it.toEntity() })
                        loadedContent.markShoppingListItemsLoaded(listId)
                    }
                }
                .onFailure {
                    Timber.w(
                        it,
                        "Shopping list detail refresh failed for '$listId'; keeping cached data",
                    )
                }
        }

    /**
     * Refreshes the lists and the items of every one of them, so a list that was never opened on
     * this device is still complete in the shop.
     */
    suspend fun refreshListsWithItems(): Result<Unit> {
        refreshLists().onFailure {
            return Result.failure(it)
        }
        return sendAll(shoppingListDao.observeLists().first()) { list ->
            val result = refreshListDetail(list.id)
            // Deleted on the server, only kept here for an unsent item.
            if (result.exceptionOrNull()?.isNotFound() == true) Result.success(Unit) else result
        }
    }

    /**
     * Adds a freeform item to the cached list, waiting to be sent by [syncPendingChanges]. Needs no
     * connection.
     */
    suspend fun addItem(listId: String, text: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            attempt {
                shoppingListDao.upsertItems(
                    listOf(
                        ShoppingListItemEntity(
                            id = UUID.randomUUID().toString(),
                            shoppingListId = listId,
                            display = text,
                            note = null,
                            checked = false,
                            position = shoppingListDao.nextPosition(listId),
                            createPending = true,
                        )
                    )
                )
            }
        }

    /** Changes an item that is not on the server yet; a refused one is queued again. */
    suspend fun editWaitingItem(itemId: String, text: String) =
        withContext(Dispatchers.IO) { shoppingListDao.updateNewItemText(itemId, text) }

    /** Queues an item the server refused once more. */
    suspend fun retryItem(itemId: String) =
        withContext(Dispatchers.IO) { shoppingListDao.setSyncError(itemId, null) }

    /** Takes an item off the list; the server is told by [syncPendingChanges]. */
    suspend fun removeItem(itemId: String) =
        withContext(Dispatchers.IO) { shoppingListDao.removeLocally(itemId) }

    /** Toggles one item in the cache; the server is told by [syncPendingChanges]. */
    suspend fun setItemChecked(itemId: String, checked: Boolean) =
        withContext(Dispatchers.IO) { shoppingListDao.setChecked(itemId, checked) }

    /**
     * Sends every local change. Each item is sent on its own, so one the server refuses never
     * blocks the others. The result is a failure only when something is worth retrying later.
     *
     * Removals go first: a new item with the text of a removed one would otherwise be merged into
     * it by the server and disappear with it.
     */
    suspend fun syncPendingChanges(): Result<Unit> =
        withContext(Dispatchers.IO) {
            lock.withLock {
                val steps =
                    listOf<suspend () -> Result<Unit>>(
                        { sendAll(shoppingListDao.getPendingRemovedItems()) { sendRemoval(it) } },
                        { sendAll(shoppingListDao.getPendingCheckedItems()) { sendChecked(it) } },
                        { sendAll(shoppingListDao.getPendingNewItems()) { sendNewItem(it) } },
                        // Items ticked while they were being created.
                        { sendAll(shoppingListDao.getPendingCheckedItems()) { sendChecked(it) } },
                    )
                sendAll(steps) { step -> step() }
                    .onFailure { Timber.w(it, "Shopping list changes stay queued") }
            }
        }

    private suspend fun sendRemoval(item: ShoppingListItemEntity): Result<Unit> {
        val failure =
            attempt { shoppingListsApi.deleteShoppingItem(item.id).close() }.exceptionOrNull()
        when {
            failure == null -> shoppingListDao.deleteItem(item.id)
            !failure.isPermanentRejection() -> Unit
            failure.isNotFound() || item.createPending -> shoppingListDao.deleteItem(item.id)
            // The server will not delete it: show it again instead of pretending it is gone.
            else -> shoppingListDao.setDeletePending(item.id, false)
        }
        return retryable(failure)
    }

    private suspend fun sendChecked(item: ShoppingListItemEntity): Result<Unit> {
        val failure =
            attempt { patchItem(item.id, "checked", JsonPrimitive(item.checked)) }.exceptionOrNull()
        when {
            failure == null -> shoppingListDao.clearCheckedPending(item.id, item.checked)
            failure.isNotFound() -> shoppingListDao.deleteItem(item.id)
            // The next refresh brings the server's state back.
            failure.isPermanentRejection() ->
                shoppingListDao.clearCheckedPending(item.id, item.checked)
        }
        return retryable(failure)
    }

    /**
     * Creates [item] on the server and adopts the server's copy. After an earlier attempt the item
     * may already be there although no answer arrived, so the list is checked for its id first.
     */
    private suspend fun sendNewItem(item: ShoppingListItemEntity): Result<Unit> {
        val failure =
            attempt {
                    var mayExist = item.createAttempted
                    shoppingListDao.markCreateAttempted(item.id)
                    repeat(MAX_CREATE_ROUNDS) {
                        val current = shoppingListDao.getItem(item.id) ?: return@attempt
                        if (current.deletePending) return@attempt
                        val existing = if (mayExist) findOnServer(current) else null
                        mayExist = true
                        val remote =
                            when {
                                existing == null -> create(current)
                                existing.note.orEmpty() == current.display -> existing
                                else -> {
                                    // Landed earlier, edited here since.
                                    patchItem(current.id, "note", JsonPrimitive(current.display))
                                    existing.copy(display = current.display, note = current.display)
                                }
                            }
                        val adopted =
                            shoppingListDao.adoptCreatedItem(
                                localId = current.id,
                                sentText = current.display,
                                remote = remote.toEntity(),
                            )
                        if (adopted) return@attempt
                    }
                    error("The item keeps changing while it is sent")
                }
                .exceptionOrNull()
        if (failure?.isPermanentRejection() == true) {
            shoppingListDao.setSyncError(item.id, refusalMessage(failure as HttpException))
        }
        return retryable(failure)
    }

    private suspend fun findOnServer(item: ShoppingListItemEntity): ShoppingListItemDto? =
        shoppingListsApi.getShoppingListDetail(item.shoppingListId).listItems.find {
            it.id == item.id
        }

    private suspend fun create(item: ShoppingListItemEntity): ShoppingListItemDto {
        val response =
            shoppingListsApi.createShoppingItem(
                CreateShoppingListItemDto(
                    id = item.id,
                    shoppingListId = item.shoppingListId,
                    note = item.display,
                    quantity = 0.0,
                    checked = item.checked,
                    position = item.position,
                )
            )
        return response.createdItems.firstOrNull()
            ?: response.updatedItems.firstOrNull()
            ?: error("Mealie did not return the created shopping list item")
    }

    /**
     * Fetches the item's full current JSON representation and changes only [key] - see
     * ShoppingListsApi's kdoc for why a partial typed body is unsafe here.
     */
    private suspend fun patchItem(itemId: String, key: String, value: JsonPrimitive) {
        val raw = shoppingListsApi.getShoppingItemRaw(itemId)
        shoppingListsApi.updateShoppingItemRaw(
            itemId,
            JsonObject(raw.toMutableMap().apply { put(key, value) }),
        )
    }

    private fun Throwable.isNotFound(): Boolean = this is HttpException && code() == 404

    /** A refusal has been dealt with; everything else is worth another attempt later. */
    private fun retryable(failure: Throwable?): Result<Unit> =
        if (failure == null || failure.isPermanentRejection()) Result.success(Unit)
        else Result.failure(failure)

    private fun refusalMessage(failure: HttpException): String =
        when (failure.code()) {
            403 -> "You are not allowed to add items to this list."
            404 -> "This list no longer exists on the server."
            else -> "The server refused this item (error ${failure.code()})."
        }

    private fun ShoppingListSummaryDto.toEntity() =
        ShoppingListEntity(id = id, name = name, updatedAt = updatedAt)

    private fun ShoppingListDto.toEntity() =
        ShoppingListEntity(id = id, name = name, updatedAt = updatedAt)

    private fun ShoppingListItemDto.toEntity() =
        ShoppingListItemEntity(
            id = id,
            shoppingListId = shoppingListId,
            display = display,
            note = note,
            checked = checked,
            position = position,
        )

    private companion object {
        /** Sends again when the text was changed during the request, but not forever. */
        const val MAX_CREATE_ROUNDS = 3
    }
}
