package dev.pschmitt.syncwich.data.repository

import dev.pschmitt.syncwich.data.api.ShoppingListsApi
import dev.pschmitt.syncwich.data.api.dto.CreateShoppingListItemDto
import dev.pschmitt.syncwich.data.api.dto.PagedResponseDto
import dev.pschmitt.syncwich.data.api.dto.ShoppingListDto
import dev.pschmitt.syncwich.data.api.dto.ShoppingListItemDto
import dev.pschmitt.syncwich.data.api.dto.ShoppingListItemsCollectionDto
import dev.pschmitt.syncwich.data.api.dto.ShoppingListSummaryDto
import dev.pschmitt.syncwich.data.db.entity.ShoppingListEntity
import dev.pschmitt.syncwich.data.db.entity.ShoppingListItemEntity
import java.io.IOException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Shopping-list changes made without a connection, against [FakeMealie]'s real create rules. */
class ShoppingListQueueTest {

    private val server = FakeMealie()
    private val dao =
        FakeShoppingListDao(lists = listOf(ShoppingListEntity(LIST, "Groceries", null)))
    private val loadedContent = LoadedContentRepository(FakeLoadedContentDao(dao))
    private val repository = ShoppingListRepository(server, dao, loadedContent)

    private suspend fun shown() = dao.observeItems(LIST).first()

    @Test
    fun `an item added to a list that was never loaded does not make it loaded`() = runTest {
        server.offline = true
        repository.refreshListDetail(LIST)

        assertTrue(repository.addItem(LIST, "Milk").isSuccess)

        assertEquals(listOf("Milk"), shown().map { it.display })
        assertFalse(repository.observeItemsLoaded(LIST).first())

        // Sending it says nothing about the other items either.
        server.offline = false
        repository.syncPendingChanges()
        assertFalse(repository.observeItemsLoaded(LIST).first())

        repository.refreshListDetail(LIST)
        assertTrue(repository.observeItemsLoaded(LIST).first())
        assertEquals(listOf("Milk"), shown().map { it.display })
    }

    @Test
    fun `an item added offline is shown as waiting and sent later`() = runTest {
        server.offline = true
        repository.addItem(LIST, "Milk")
        assertTrue(repository.syncPendingChanges().isFailure)
        assertTrue(shown().single().createPending)

        // A new process only has what is in the database.
        server.offline = false
        assertTrue(
            ShoppingListRepository(server, dao, loadedContent).syncPendingChanges().isSuccess
        )

        assertEquals(listOf("Milk"), server.items.map { it.note })
        assertEquals("Milk", shown().single().display)
        assertFalse(shown().single().createPending)
    }

    @Test
    fun `a lost answer does not duplicate the item`() = runTest {
        repository.addItem(LIST, "Milk")
        server.loseNextAnswer = true
        assertTrue(repository.syncPendingChanges().isFailure)
        assertEquals(1, server.items.size)

        assertTrue(repository.syncPendingChanges().isSuccess)

        assertEquals(1, server.items.size)
        assertEquals(0.0, server.quantities.getValue(server.items.single().id), 0.0)
        assertFalse(shown().single().createPending)
    }

    @Test
    fun `a lost answer is recognized even after the item was ticked elsewhere`() = runTest {
        repository.addItem(LIST, "Milk")
        server.loseNextAnswer = true
        repository.syncPendingChanges()
        server.items[0] = server.items[0].copy(checked = true)

        assertTrue(repository.syncPendingChanges().isSuccess)

        assertEquals(1, server.items.size)
    }

    @Test
    fun `an item the server merges into an existing one takes over its id`() = runTest {
        server.items += ShoppingListItemDto("theirs", LIST, "Milk", "Milk")
        repository.addItem(LIST, "Milk")
        server.loseNextAnswer = true
        repository.syncPendingChanges()

        assertTrue(repository.syncPendingChanges().isSuccess)

        assertEquals(listOf("theirs"), server.items.map { it.id })
        assertEquals(listOf("theirs"), shown().map { it.id })
    }

    @Test
    fun `different items are not merged with each other`() = runTest {
        repository.addItem(LIST, "Milk")
        repository.addItem(LIST, "Bread")

        repository.syncPendingChanges()

        assertEquals(listOf("Milk", "Bread"), server.items.map { it.note })
        assertEquals(listOf("Milk", "Bread"), shown().map { it.display })
    }

    @Test
    fun `ticking and editing a waiting item sends its latest state`() = runTest {
        repository.addItem(LIST, "Milk")
        val id = shown().single().id
        repository.editWaitingItem(id, "Oat milk")
        repository.setItemChecked(id, true)

        repository.syncPendingChanges()

        assertEquals("Oat milk", server.items.single().note)
        assertTrue(server.items.single().checked)
    }

    @Test
    fun `changes count as unsent until the server has them`() = runTest {
        server.items += ShoppingListItemDto("bread", LIST, "Bread", "Bread")
        repository.refreshListDetail(LIST)
        assertEquals(0, dao.observeUnsentCount().first())

        repository.addItem(LIST, "Milk")
        repository.setItemChecked("bread", true)
        assertEquals(2, dao.observeUnsentCount().first())
        repository.removeItem("bread")
        assertEquals(2, dao.observeUnsentCount().first())

        assertTrue(repository.syncPendingChanges().isSuccess)
        assertEquals(0, dao.observeUnsentCount().first())
    }

    @Test
    fun `removing an item that was never sent makes no request`() = runTest {
        repository.addItem(LIST, "Milk")
        repository.removeItem(shown().single().id)

        repository.syncPendingChanges()

        assertTrue(shown().isEmpty())
        assertEquals(0, server.requests)
    }

    @Test
    fun `removing an item whose answer was lost removes it from the server too`() = runTest {
        repository.addItem(LIST, "Milk")
        server.loseNextAnswer = true
        repository.syncPendingChanges()
        repository.removeItem(shown().single().id)
        assertTrue(shown().isEmpty())

        assertTrue(repository.syncPendingChanges().isSuccess)

        assertTrue(server.items.isEmpty())
        assertTrue(dao.getItems(LIST).isEmpty())
    }

    @Test
    fun `an edit after a lost answer reaches the item on the server`() = runTest {
        repository.addItem(LIST, "Milk")
        server.loseNextAnswer = true
        repository.syncPendingChanges()
        repository.editWaitingItem(shown().single().id, "Oat milk")

        assertTrue(repository.syncPendingChanges().isSuccess)

        assertEquals(listOf("Oat milk"), server.items.map { it.note })
        assertEquals(listOf("Oat milk"), shown().map { it.display })
    }

    @Test
    fun `changes made while the item is being created follow it`() = runTest {
        repository.addItem(LIST, "Milk")
        val id = shown().single().id
        server.duringCreate = {
            repository.editWaitingItem(id, "Oat milk")
            repository.setItemChecked(id, true)
        }

        assertTrue(repository.syncPendingChanges().isSuccess)

        val item = server.items.single()
        assertEquals("Oat milk", item.note)
        assertTrue(item.checked)
        assertFalse(shown().single().checkedPending)
    }

    @Test
    fun `a tick made during a merging create goes to the item it was merged into`() = runTest {
        server.items += ShoppingListItemDto("theirs", LIST, "Milk", "Milk")
        repository.addItem(LIST, "Milk")
        val id = shown().single().id
        server.duringCreate = { repository.setItemChecked(id, true) }

        assertTrue(repository.syncPendingChanges().isSuccess)

        assertEquals(listOf(true), server.items.map { it.checked })
    }

    @Test
    fun `an item removed while it is being created does not come back`() = runTest {
        repository.addItem(LIST, "Milk")
        val id = shown().single().id
        server.duringCreate = { repository.removeItem(id) }
        repository.syncPendingChanges()
        assertTrue(shown().isEmpty())

        repository.syncPendingChanges()

        assertTrue(server.items.isEmpty())
    }

    @Test
    fun `a refresh keeps waiting items and hides removed ones`() = runTest {
        server.items += ShoppingListItemDto("theirs", LIST, "Eggs", "Eggs")
        repository.refreshListDetail(LIST)
        repository.addItem(LIST, "Milk")
        repository.removeItem("theirs")

        repository.refreshListsWithItems()

        assertEquals(listOf("Milk"), shown().map { it.display })
    }

    @Test
    fun `a refresh does not double an item whose answer was lost`() = runTest {
        repository.addItem(LIST, "Milk")
        server.loseNextAnswer = true
        repository.syncPendingChanges()

        repository.refreshListDetail(LIST)

        assertTrue(shown().single().createPending)
    }

    @Test
    fun `a list deleted on the server keeps its unsent item until it is discarded`() = runTest {
        repository.addItem(LIST, "Milk")
        server.listExists = false
        assertTrue(repository.refreshListsWithItems().isSuccess)
        // Creating in a missing list is a server error; the next pass finds out why.
        assertTrue(repository.syncPendingChanges().isFailure)
        assertTrue(repository.syncPendingChanges().isSuccess)
        assertNotNull(shown().single().syncError)

        repository.removeItem(shown().single().id)
        repository.syncPendingChanges()
        repository.refreshListsWithItems()

        assertTrue(dao.observeLists().first().isEmpty())
    }

    @Test
    fun `a refused item stays with its reason and does not block the others`() = runTest {
        repository.addItem(LIST, "Milk")
        repository.addItem(LIST, "Bread")
        server.refuse = "Milk"

        assertTrue(repository.syncPendingChanges().isSuccess)

        assertEquals(listOf("Bread"), server.items.map { it.note })
        val refused = shown().first { it.display == "Milk" }
        assertNotNull(refused.syncError)

        server.refuse = null
        repository.retryItem(refused.id)
        assertNull(shown().first { it.display == "Milk" }.syncError)
        assertTrue(repository.syncPendingChanges().isSuccess)
        assertEquals(setOf("Milk", "Bread"), server.items.map { it.note }.toSet())
    }

    @Test
    fun `removing a synced item offline is sent later`() = runTest {
        server.items += ShoppingListItemDto("theirs", LIST, "Eggs", "Eggs")
        repository.refreshListDetail(LIST)
        server.offline = true
        repository.removeItem("theirs")
        assertTrue(repository.syncPendingChanges().isFailure)
        assertTrue(shown().isEmpty())

        server.offline = false
        assertTrue(repository.syncPendingChanges().isSuccess)

        assertTrue(server.items.isEmpty())
    }

    @Test
    fun `an item added again after removing it survives`() = runTest {
        server.items += ShoppingListItemDto("theirs", LIST, "Eggs", "Eggs")
        repository.refreshListDetail(LIST)
        repository.removeItem("theirs")
        repository.addItem(LIST, "Eggs")

        assertTrue(repository.syncPendingChanges().isSuccess)

        assertNotEquals("theirs", server.items.single().id)
        assertEquals(listOf("Eggs"), shown().map { it.display })
    }

    @Test
    fun `a tick on an item that is gone does not fail later syncs`() = runTest {
        dao.upsertItems(listOf(ShoppingListItemEntity("gone", LIST, "Milk", null, false, 0)))
        repository.setItemChecked("gone", true)

        assertTrue(repository.syncPendingChanges().isSuccess)

        assertTrue(shown().isEmpty())
    }

    private companion object {
        const val LIST = "list-1"
    }

    /** The parts of Mealie's shopping service that decide between duplicate and no duplicate. */
    private class FakeMealie : ShoppingListsApi {
        val items = mutableListOf<ShoppingListItemDto>()
        val quantities = mutableMapOf<String, Double>().withDefault { 0.0 }
        var offline = false
        var loseNextAnswer = false
        var listExists = true
        var refuse: String? = null
        var duringCreate: (suspend () -> Unit)? = null
        var requests = 0

        private fun request() {
            requests++
            if (offline) throw IOException("offline")
        }

        override suspend fun getShoppingLists(
            page: Int,
            perPage: Int,
        ): PagedResponseDto<ShoppingListSummaryDto> {
            request()
            val lists =
                if (listExists) listOf(ShoppingListSummaryDto(LIST, "Groceries")) else emptyList()
            return PagedResponseDto(1, perPage, lists.size, 1, lists)
        }

        override suspend fun getShoppingListDetail(id: String): ShoppingListDto {
            request()
            if (!listExists) throw httpError(404)
            return ShoppingListDto(id, "Groceries", listItems = items.toList())
        }

        override suspend fun createShoppingItem(
            request: CreateShoppingListItemDto
        ): ShoppingListItemsCollectionDto {
            request()
            if (!listExists) throw httpError(500)
            if (request.note == refuse) throw httpError(422)
            duringCreate?.let {
                duringCreate = null
                it()
            }
            val target = items.find { !it.checked && !request.checked && it.note == request.note }
            val answer =
                if (target != null) {
                    quantities[target.id] = quantities.getValue(target.id) + request.quantity
                    ShoppingListItemsCollectionDto(updatedItems = listOf(target))
                } else {
                    // The primary key is taken.
                    if (items.any { it.id == request.id }) throw httpError(500)
                    val created =
                        ShoppingListItemDto(
                            id = request.id,
                            shoppingListId = request.shoppingListId,
                            display = request.note,
                            note = request.note,
                            checked = request.checked,
                            position = request.position,
                        )
                    items += created
                    ShoppingListItemsCollectionDto(createdItems = listOf(created))
                }
            if (loseNextAnswer) {
                loseNextAnswer = false
                throw IOException("connection reset")
            }
            return answer
        }

        override suspend fun getShoppingItemRaw(id: String): JsonObject {
            request()
            val item = items.find { it.id == id } ?: throw httpError(404)
            return buildJsonObject {
                put("note", JsonPrimitive(item.note))
                put("checked", JsonPrimitive(item.checked))
            }
        }

        override suspend fun updateShoppingItemRaw(id: String, body: JsonObject): JsonObject {
            request()
            val index = items.indexOfFirst { it.id == id }
            val note = body.getValue("note").jsonPrimitive.content
            items[index] =
                items[index].copy(
                    note = note,
                    display = note,
                    checked = body.getValue("checked").jsonPrimitive.boolean,
                )
            return body
        }

        override suspend fun deleteShoppingItem(id: String): ResponseBody {
            request()
            items.removeAll { it.id == id }
            return "".toResponseBody()
        }
    }
}
