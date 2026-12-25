package dev.pschmitt.syncwich.data.repository

import dev.pschmitt.syncwich.data.api.TimelineApi
import dev.pschmitt.syncwich.data.api.UsersApi
import dev.pschmitt.syncwich.data.api.dto.PagedResponseDto
import dev.pschmitt.syncwich.data.api.dto.RecipeTimelineEventDto
import dev.pschmitt.syncwich.data.api.dto.RecipeTimelineEventInDto
import dev.pschmitt.syncwich.data.api.dto.UserDto
import dev.pschmitt.syncwich.data.api.dto.UserRatingSummariesDto
import dev.pschmitt.syncwich.data.api.dto.UserRatingUpdateDto
import dev.pschmitt.syncwich.data.db.dao.RecipeTimelineEventDao
import dev.pschmitt.syncwich.data.db.entity.RecipeTimelineEventEntity
import dev.pschmitt.syncwich.di.NetworkModule
import java.io.IOException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecipeTimelineRepositoryTest {

    private var pushes = 0
    private val push = TimelinePush { pushes++ }

    @Test
    fun `an entry that cannot be sent now is pushed later, a sent or refused one is not`() =
        runTest {
            suspend fun pushesAfter(failure: Throwable?): Pair<Int, Boolean> {
                pushes = 0
                val dao = FakeRecipeTimelineEventDao()
                val api = FakeTimelineApi(onCreate = { failure?.let { throw it } })
                RecipeTimelineRepository(api, FakeUsersApi(), dao, push).recordMadeThis("toast")
                return pushes to dao.getForRecipe("toast").single().pending
            }

            assertEquals(1 to true, pushesAfter(IOException("offline")))
            assertEquals(1 to true, pushesAfter(httpError(500)))
            assertEquals(0 to false, pushesAfter(httpError(404)))
            assertEquals(0 to false, pushesAfter(null))
        }

    @Test
    fun `trying a refused entry again without a connection also pushes it later`() = runTest {
        val dao = FakeRecipeTimelineEventDao()
        dao.upsert(pendingEvent("toast").copy(pending = false, syncError = "Refused"))
        val offline = FakeTimelineApi(failure = IOException("offline"))

        RecipeTimelineRepository(offline, FakeUsersApi(), dao, push).retryRefused("local-toast")

        assertEquals(1, pushes)
        assertEquals(1, dao.getPending().size)
    }

    @Test
    fun `closing the screen neither stops the request nor loses the push`() = runTest {
        val dao = FakeRecipeTimelineEventDao()
        val server = FakeServer(loseReplies = 1, delayMillis = 50)
        val repository = RecipeTimelineRepository(server, FakeUsersApi(), dao, push)

        val tap = launch { repository.recordMadeThis("toast") }
        while (dao.getPending().isEmpty()) yield()
        tap.cancelAndJoin()

        assertEquals(1, server.events.size)
        assertEquals(1, pushes)
    }

    @Test
    fun `discarding removes refused entries and nothing else`() = runTest {
        val dao = FakeRecipeTimelineEventDao()
        dao.upsert(pendingEvent("gone").copy(pending = false, syncError = "Refused"))
        dao.upsert(pendingEvent("toast"))

        RecipeTimelineRepository(FakeTimelineApi(), FakeUsersApi(), dao, push).discardRefused()

        assertTrue(dao.getForRecipe("gone").isEmpty())
        assertEquals(1, dao.getPending().size)
    }

    @Test
    fun `the request names its event type, which Mealie requires`() {
        val body =
            NetworkModule.provideJson()
                .encodeToJsonElement(
                    RecipeTimelineEventInDto.serializer(),
                    RecipeTimelineEventInDto(
                        recipeId = "recipe-1",
                        subject = "Ada made this",
                        eventType = "comment",
                        timestamp = "2026-12-25T18:00:00Z",
                    ),
                )
                .jsonObject

        assertEquals("comment", body["eventType"]?.jsonPrimitive?.content)
    }

    @Test
    fun `recent events of all recipes are cached`() = runTest {
        val dao = FakeRecipeTimelineEventDao()
        val event =
            RecipeTimelineEventDto(
                id = "server-9",
                recipeId = "recipe-9",
                subject = "Ada made this",
                eventType = "comment",
                timestamp = "2026-12-20T18:00:00Z",
            )
        val repository =
            RecipeTimelineRepository(
                FakeTimelineApi(events = listOf(event)),
                FakeUsersApi(),
                dao,
                push,
            )

        assertTrue(repository.refreshRecent().isSuccess)
        assertEquals(listOf("server-9"), dao.getForRecipe("recipe-9").map { it.localId })
        assertTrue(
            RecipeTimelineRepository(
                    FakeTimelineApi(failure = IOException("offline")),
                    FakeUsersApi(),
                    dao,
                    push,
                )
                .refreshRecent()
                .isFailure
        )
    }

    @Test
    fun `made-this event is durable and pending when the network is unavailable`() = runTest {
        val dao = FakeRecipeTimelineEventDao()
        val repository =
            RecipeTimelineRepository(
                FakeTimelineApi(failure = IOException("offline")),
                FakeUsersApi(),
                dao,
                push,
            )

        assertTrue(repository.recordMadeThis("recipe-1").isFailure)

        val events = dao.getForRecipe("recipe-1")
        assertEquals(1, events.size)
        assertTrue(events.single().pending)
        // The offline-safe placeholder subject never requires a network call to resolve.
        assertEquals("You made this", events.single().subject)
    }

    @Test
    fun `made-this event resolves the real display name and clears pending once synced`() =
        runTest {
            val dao = FakeRecipeTimelineEventDao()
            val usersApi = FakeUsersApi(fullName = "Ada Lovelace")
            val timelineApi = FakeTimelineApi()
            val repository = RecipeTimelineRepository(timelineApi, usersApi, dao, push)

            assertTrue(repository.recordMadeThis("recipe-1").isSuccess)

            val events = dao.getForRecipe("recipe-1")
            assertEquals(1, events.size)
            val event = events.single()
            assertFalse(event.pending)
            assertEquals("Ada Lovelace made this", event.subject)
            assertEquals("server-1", event.localId)
            assertEquals(1, timelineApi.createEventCalls)
        }

    @Test
    fun `pending events are retried and cleared by syncPendingEvents`() = runTest {
        val dao =
            FakeRecipeTimelineEventDao(
                seed =
                    RecipeTimelineEventEntity(
                        localId = "local-1",
                        recipeId = "recipe-1",
                        subject = "You made this",
                        pending = true,
                    )
            )
        val repository = RecipeTimelineRepository(FakeTimelineApi(), FakeUsersApi(), dao, push)

        assertTrue(repository.syncPendingEvents().isSuccess)

        assertTrue(dao.getPending().isEmpty())
        assertEquals(1, dao.getForRecipe("recipe-1").size)
        assertFalse(dao.getForRecipe("recipe-1").single().pending)
    }

    @Test
    fun `a refused event stays in the history without blocking the ones behind it`() = runTest {
        val dao = FakeRecipeTimelineEventDao()
        dao.upsertAll(listOf(pendingEvent("deleted"), pendingEvent("toast")))
        val api = FakeTimelineApi(onCreate = { if (it.recipeId == "deleted") throw httpError(404) })
        val repository = RecipeTimelineRepository(api, FakeUsersApi(), dao, push)

        assertTrue(repository.syncPendingEvents().isSuccess)

        assertTrue(dao.getPending().isEmpty())
        val refused = dao.getForRecipe("deleted").single()
        assertEquals("This recipe is no longer in Mealie.", refused.syncError)
        assertEquals("local-deleted", refused.localId)
        assertEquals("server-1", dao.getForRecipe("toast").single().localId)
    }

    @Test
    fun `a server error keeps its event queued but still sends the others`() = runTest {
        val dao = FakeRecipeTimelineEventDao()
        dao.upsertAll(listOf(pendingEvent("broken"), pendingEvent("toast")))
        val api = FakeTimelineApi(onCreate = { if (it.recipeId == "broken") throw httpError(500) })
        val repository = RecipeTimelineRepository(api, FakeUsersApi(), dao, push)

        assertTrue(repository.syncPendingEvents().isFailure)

        assertEquals(listOf("broken"), dao.getPending().map { it.recipeId })
    }

    @Test
    fun `an event Mealie refuses right away is shown as refused, not as sent`() = runTest {
        val dao = FakeRecipeTimelineEventDao()
        val api = FakeTimelineApi(onCreate = { throw httpError(422) })

        RecipeTimelineRepository(api, FakeUsersApi(), dao, push).recordMadeThis("toast")

        val event = dao.getForRecipe("toast").single()
        assertFalse(event.pending)
        assertEquals("Mealie didn't accept this entry (error 422).", event.syncError)
    }

    @Test
    fun `an event whose reply was lost is not sent a second time`() = runTest {
        val dao = FakeRecipeTimelineEventDao()
        val server = FakeServer(loseReplies = 1)
        val repository = RecipeTimelineRepository(server, FakeUsersApi("Ada"), dao, push)

        assertTrue(repository.recordMadeThis("toast").isFailure)
        assertEquals(1, dao.getPending().size)
        assertTrue(repository.syncPendingEvents().isSuccess)
        assertTrue(repository.syncPendingEvents().isSuccess)

        assertEquals(1, server.events.size)
        assertEquals(server.events.map { it.id }, dao.getForRecipe("toast").map { it.localId })
        assertTrue(dao.getPending().isEmpty())
    }

    @Test
    fun `an event is found behind a long history`() = runTest {
        val dao = FakeRecipeTimelineEventDao()
        dao.upsert(pendingEvent("toast").copy(timestamp = 1_700_000_000_123))
        val server = FakeServer(pageSize = 2)
        listOf(5L, 6L, 7L, 1_700_000_000_123, 8L).forEach { server.add("toast", it) }

        RecipeTimelineRepository(server, FakeUsersApi(), dao, push).syncPendingEvents()

        assertEquals(5, server.events.size)
        assertEquals("server-4", dao.getForRecipe("toast").single().localId)
    }

    @Test
    fun `nothing is sent while the history cannot be read`() = runTest {
        val dao = FakeRecipeTimelineEventDao(seed = pendingEvent("toast"))
        val server = FakeServer(readFailure = httpError(404))

        val result = RecipeTimelineRepository(server, FakeUsersApi(), dao, push).syncPendingEvents()

        assertTrue(result.isFailure)
        assertTrue(server.events.isEmpty())
        assertEquals(1, dao.getPending().size)
    }

    @Test
    fun `a sync during the first attempt does not send the event as well`() = runTest {
        val dao = FakeRecipeTimelineEventDao()
        val server = FakeServer(delayMillis = 50)
        val repository = RecipeTimelineRepository(server, FakeUsersApi(), dao, push)

        val tap = async { repository.recordMadeThis("toast") }
        val sync = async { repository.syncPendingEvents() }
        tap.await()
        sync.await()

        assertEquals(1, server.events.size)
        assertTrue(dao.getPending().isEmpty())
    }

    @Test
    fun `old entries go out with their own time, once, and a deleted recipe stops nothing`() =
        runTest {
            val dao = FakeRecipeTimelineEventDao()
            dao.upsertAll(
                listOf(
                    pendingEvent("deleted").copy(timestamp = 1_690_000_000_001),
                    pendingEvent("toast").copy(timestamp = 1_700_000_000_123),
                )
            )
            val server = FakeServer(deletedRecipe = "deleted")
            val repository = RecipeTimelineRepository(server, FakeUsersApi(), dao, push)

            repeat(3) { assertTrue(repository.syncPendingEvents().isSuccess) }

            assertEquals(listOf("2023-11-14T22:13:20.123Z"), server.events.map { it.timestamp })
            assertEquals(1, server.refusals)
            assertEquals(1_690_000_000_001, dao.getForRecipe("deleted").single().timestamp)
        }

    @Test
    fun `a refused entry can be tried again`() = runTest {
        val dao = FakeRecipeTimelineEventDao()
        dao.upsert(pendingEvent("toast").copy(pending = false, syncError = "Refused"))
        val server = FakeServer()

        RecipeTimelineRepository(server, FakeUsersApi(), dao, push).retryRefused("local-toast")

        assertEquals(1, server.events.size)
        assertEquals(null, dao.getForRecipe("toast").single().syncError)
    }

    private fun pendingEvent(recipeId: String) =
        RecipeTimelineEventEntity(
            localId = "local-$recipeId",
            recipeId = recipeId,
            subject = "You made this",
            pending = true,
        )

    internal class FakeRecipeTimelineEventDao(seed: RecipeTimelineEventEntity? = null) :
        RecipeTimelineEventDao {
        private val state = MutableStateFlow(seed?.let { mapOf(it.localId to it) } ?: emptyMap())

        override fun observeRecent(): Flow<List<RecipeTimelineEventEntity>> = state.map { events ->
            events.values.filter { it.eventType != "system" }
        }

        override fun observeForRecipe(recipeId: String): Flow<List<RecipeTimelineEventEntity>> =
            state.map { events ->
                events.values.filter { it.recipeId == recipeId }
            }

        override suspend fun getForRecipe(recipeId: String): List<RecipeTimelineEventEntity> =
            state.value.values.filter { it.recipeId == recipeId }

        override suspend fun getPending(): List<RecipeTimelineEventEntity> =
            state.value.values.filter { it.pending }

        override suspend fun get(localId: String) = state.value[localId]

        override fun observeRefusedCount(): Flow<Int> = state.map { events ->
            events.values.count { it.syncError != null }
        }

        override fun observeUnsentCount(): Flow<Int> = state.map { events ->
            events.values.count { it.pending }
        }

        override suspend fun upsert(event: RecipeTimelineEventEntity) {
            state.value = state.value + (event.localId to event)
        }

        override suspend fun upsertAll(events: List<RecipeTimelineEventEntity>) {
            events.forEach { upsert(it) }
        }

        override suspend fun deleteRefused() {
            state.value = state.value.filterValues { it.syncError == null || it.pending }
        }

        override suspend fun delete(localId: String) {
            state.value = state.value - localId
        }
    }

    /** Keeps what it was sent, like Mealie: no duplicate check, and 404 for a deleted recipe. */
    private class FakeServer(
        private var loseReplies: Int = 0,
        private val pageSize: Int = 50,
        private val deletedRecipe: String? = null,
        private val readFailure: Throwable? = null,
        private val delayMillis: Long = 0,
    ) : TimelineApi {
        val events = mutableListOf<RecipeTimelineEventDto>()
        var refusals = 0

        fun add(recipeId: String, timestamp: Long) =
            RecipeTimelineEventDto(
                    id = "server-${events.size + 1}",
                    recipeId = recipeId,
                    subject = "Ada made this",
                    eventType = "comment",
                    timestamp = java.time.Instant.ofEpochMilli(timestamp).toString(),
                )
                .also(events::add)

        override suspend fun getEvents(
            queryFilter: String,
            orderDirection: String,
            page: Int,
            perPage: Int,
        ): PagedResponseDto<RecipeTimelineEventDto> {
            readFailure?.let { throw it }
            val found = events.filter { "\"${it.recipeId}\"" in queryFilter }
            val pages = found.chunked(pageSize)
            return PagedResponseDto(
                page = page,
                perPage = pageSize,
                total = found.size,
                totalPages = pages.size,
                items = pages.getOrElse(page - 1) { emptyList() },
            )
        }

        override suspend fun createEvent(
            request: RecipeTimelineEventInDto
        ): RecipeTimelineEventDto {
            if (request.recipeId == deletedRecipe) {
                refusals++
                throw httpError(404)
            }
            kotlinx.coroutines.delay(delayMillis)
            val event =
                add(
                    request.recipeId,
                    java.time.Instant.parse(request.timestamp).toEpochMilli(),
                )
            if (loseReplies-- > 0) throw IOException("connection reset")
            return event
        }
    }

    private class FakeTimelineApi(
        private val events: List<RecipeTimelineEventDto> = emptyList(),
        private val failure: Throwable? = null,
        private val onCreate: (RecipeTimelineEventInDto) -> Unit = {},
    ) : TimelineApi {
        var createEventCalls = 0

        override suspend fun getEvents(
            queryFilter: String,
            orderDirection: String,
            page: Int,
            perPage: Int,
        ): PagedResponseDto<RecipeTimelineEventDto> {
            failure?.let { throw it }
            return PagedResponseDto(
                page = 1,
                perPage = perPage,
                total = events.size,
                totalPages = 1,
                items = events,
            )
        }

        override suspend fun createEvent(
            request: RecipeTimelineEventInDto
        ): RecipeTimelineEventDto {
            failure?.let { throw it }
            onCreate(request)
            createEventCalls++
            return RecipeTimelineEventDto(
                id = "server-1",
                recipeId = request.recipeId,
                subject = request.subject,
                eventType = request.eventType,
                eventMessage = request.eventMessage,
                timestamp = request.timestamp,
            )
        }
    }

    private class FakeUsersApi(private val fullName: String? = null) : UsersApi {
        override suspend fun getSelf(): UserDto = UserDto(id = "user-1", fullName = fullName)

        override suspend fun getSelfFavorites(): UserRatingSummariesDto =
            UserRatingSummariesDto(emptyList())

        override suspend fun getSelfRatings(): UserRatingSummariesDto =
            UserRatingSummariesDto(emptyList())

        override suspend fun addFavorite(userId: String, recipeSlug: String): ResponseBody =
            "".toResponseBody()

        override suspend fun removeFavorite(userId: String, recipeSlug: String): ResponseBody =
            "".toResponseBody()

        override suspend fun updateRating(
            userId: String,
            recipeSlug: String,
            request: UserRatingUpdateDto,
        ): ResponseBody = "".toResponseBody()
    }
}
