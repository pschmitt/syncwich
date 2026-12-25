package dev.pschmitt.syncwich.data.repository

import dev.pschmitt.syncwich.data.api.TimelineApi
import dev.pschmitt.syncwich.data.api.UsersApi
import dev.pschmitt.syncwich.data.api.dto.RecipeTimelineEventDto
import dev.pschmitt.syncwich.data.api.dto.RecipeTimelineEventInDto
import dev.pschmitt.syncwich.data.db.dao.RecipeTimelineEventDao
import dev.pschmitt.syncwich.data.db.entity.RecipeTimelineEventEntity
import java.time.Instant
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import retrofit2.HttpException
import timber.log.Timber

/**
 * Offline-first "I made this" cooking-event timeline for a recipe.
 *
 * Confirmed live against a real v3.22.0 Mealie instance: `GET /api/recipes/timeline/events` with a
 * `queryFilter=recipeId="<uuid>"` query returned that recipe's real history, mixing Mealie's own
 * `system`-type "Recipe Created" entries with `comment`-type "<user's full name> made this" entries
 * recorded by Mealie's official clients (empty `eventMessage`, not null). [recordMadeThis] mirrors
 * that exact shape.
 *
 * An event is sent once: the server has no key to recognise a repeated request by, so before an
 * event is sent again, its recipe's history is searched for one with the same timestamp, which the
 * server keeps to the millisecond (checked with Mealie 3.33). [sending] keeps a tap and a
 * background sync from sending the same event at the same time.
 *
 * Mirrors [RecipeActionRepository]'s durable pending-sync pattern: a "I made this" tap is written
 * to Room immediately (so it survives process death or being offline) and only leaves the pending
 * queue once the server has it - at which point the local placeholder row is replaced by the
 * server's own event id so a later [refreshFromServer] can't duplicate it.
 */
@Singleton
class RecipeTimelineRepository
@Inject
constructor(
    private val timelineApi: TimelineApi,
    private val usersApi: UsersApi,
    private val recipeTimelineEventDao: RecipeTimelineEventDao,
    private val push: TimelinePush,
) {
    private val sending = Mutex()

    fun observe(recipeId: String): Flow<List<RecipeTimelineEventEntity>> =
        recipeTimelineEventDao.observeForRecipe(recipeId)

    fun observeRecent(): Flow<List<RecipeTimelineEventEntity>> =
        recipeTimelineEventDao.observeRecent()

    /**
     * Records a durable "I made this" event. When it cannot be sent now, [push] sends it as soon as
     * there is a connection. Goes on when the screen that asked is closed: a cancelled request
     * could arrive after all.
     *
     * The local row is written with a generic [PENDING_SUBJECT] placeholder rather than the user's
     * real display name - resolving that name is itself a network call (`GET /api/users/self`), and
     * the whole point of this being offline-safe is that the local save must never depend on
     * connectivity. The real "<name> made this" subject is only resolved inside [syncEvent], once a
     * network call is already required anyway; the local placeholder is replaced by the server's
     * own event (with its real subject) as soon as that sync succeeds.
     */
    suspend fun recordMadeThis(recipeId: String): Result<Unit> =
        withContext(NonCancellable + Dispatchers.IO) {
            val event =
                RecipeTimelineEventEntity(
                    localId = UUID.randomUUID().toString(),
                    recipeId = recipeId,
                    subject = PENDING_SUBJECT,
                    eventType = "comment",
                    eventMessage = "",
                    timestamp = System.currentTimeMillis(),
                    pending = true,
                    updatedAt = System.currentTimeMillis(),
                )
            recipeTimelineEventDao.upsert(event)
            sending
                .withLock {
                    // A sync that was already running may have taken it along.
                    if (recipeTimelineEventDao.get(event.localId)?.pending == true) create(event)
                    else Result.success(Unit)
                }
                .also { pushIfPending(event.localId) }
        }

    /**
     * Cache-first read for the timeline screen: replaces previously-synced rows for this recipe
     * with the server's current history while leaving any not-yet-synced pending rows untouched
     * (they have their own client-generated [RecipeTimelineEventEntity.localId] and so can never
     * collide with a server-assigned one).
     */
    suspend fun refreshFromServer(recipeId: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                    val response = timelineApi.getEvents(queryFilter = recipeIdFilter(recipeId))
                    recipeTimelineEventDao.upsertAll(response.items.map { it.toEntity() })
                }
                .onFailure { Timber.w(it, "Timeline refresh failed; keeping cached events") }
        }

    /**
     * The latest events of all recipes in one request. Current Mealie versions no longer report
     * `lastMade` with a recipe, so this is how the app knows what was cooked lately.
     */
    suspend fun refreshRecent(): Result<Unit> =
        withContext(Dispatchers.IO) {
            attempt {
                val response = timelineApi.getEvents(queryFilter = "eventType=\"comment\"")
                recipeTimelineEventDao.upsertAll(response.items.map { it.toEntity() })
            }
        }

    /**
     * Retries durable offline "I made this" taps that haven't reached the server yet, each on its
     * own. An event the server refuses (its recipe was deleted) stays in the local history with the
     * reason but leaves the queue, so it cannot block the others or fail every later sync.
     */
    suspend fun syncPendingEvents(): Result<Unit> =
        withContext(Dispatchers.IO) {
            sending.withLock {
                sendAll(recipeTimelineEventDao.getPending()) { event ->
                    // An earlier attempt may have arrived without its reply. While that is not
                    // known, the event is not sent.
                    attempt { findOnServer(event) }
                        .fold(
                            onSuccess = { existing ->
                                if (existing == null) create(event)
                                else attempt { recipeTimelineEventDao.accept(event, existing) }
                            },
                            onFailure = { Result.failure(it) },
                        )
                }
            }
        }

    /** Puts an event the server refused back in the queue and sends it. */
    suspend fun retryRefused(localId: String): Result<Unit> =
        withContext(NonCancellable) {
            val event = recipeTimelineEventDao.get(localId)
            if (event?.syncError == null) return@withContext Result.success(Unit)
            recipeTimelineEventDao.upsert(event.copy(pending = true, syncError = null))
            syncPendingEvents().also { pushIfPending(localId) }
        }

    /** Removes the entries Mealie refused; they only exist on this phone. */
    suspend fun discardRefused() = recipeTimelineEventDao.deleteRefused()

    private suspend fun pushIfPending(localId: String) {
        if (recipeTimelineEventDao.get(localId)?.pending == true) push.schedule()
    }

    private suspend fun findOnServer(event: RecipeTimelineEventEntity): RecipeTimelineEventDto? {
        var page = 1
        while (true) {
            val response = timelineApi.getEvents(recipeIdFilter(event.recipeId), page = page)
            response.items
                .firstOrNull {
                    it.id == event.localId ||
                        (it.eventType == event.eventType && it.epochMillis() == event.timestamp)
                }
                ?.let {
                    return it
                }
            if (page >= response.totalPages) return null
            page++
        }
    }

    private suspend fun create(event: RecipeTimelineEventEntity): Result<Unit> {
        val subject =
            if (event.subject != PENDING_SUBJECT) event.subject
            else
                attempt { "${displayName()} made this" }
                    .getOrElse {
                        return Result.failure(it)
                    }
        val request =
            RecipeTimelineEventInDto(
                recipeId = event.recipeId,
                subject = subject,
                eventType = event.eventType,
                eventMessage = event.eventMessage,
                timestamp = Instant.ofEpochMilli(event.timestamp).toString(),
            )
        val result = attempt { timelineApi.createEvent(request) }
        val failure = result.exceptionOrNull()
        return when {
            failure == null -> attempt { recipeTimelineEventDao.accept(event, result.getOrThrow()) }
            failure.isPermanentRejection() -> {
                Timber.w(failure, "Timeline event refused; it stays on this phone only")
                attempt {
                    recipeTimelineEventDao.upsert(
                        event.copy(pending = false, syncError = refusalReason(failure))
                    )
                }
            }
            else -> {
                Timber.w(failure, "Timeline event create failed; keeping it pending")
                Result.failure(failure)
            }
        }
    }

    /** Takes over the server's id, so a later refresh updates this row instead of adding one. */
    private suspend fun RecipeTimelineEventDao.accept(
        event: RecipeTimelineEventEntity,
        onServer: RecipeTimelineEventDto,
    ) = replace(event.localId, onServer.toEntity())

    private fun refusalReason(failure: Throwable): String {
        val code = (failure as? HttpException)?.code()
        return if (code == 404) "This recipe is no longer in Mealie."
        else "Mealie didn't accept this entry (error $code)."
    }

    private suspend fun displayName(): String {
        val self = usersApi.getSelf()
        return self.fullName?.takeIf { it.isNotBlank() }
            ?: self.username?.takeIf { it.isNotBlank() }
            ?: "You"
    }

    private fun recipeIdFilter(recipeId: String): String {
        val escaped = recipeId.replace("\"", "\\\"")
        return "recipeId=\"$escaped\""
    }

    private fun RecipeTimelineEventDto.epochMillis(): Long? =
        runCatching { Instant.parse(timestamp).toEpochMilli() }.getOrNull()

    private fun RecipeTimelineEventDto.toEntity() =
        RecipeTimelineEventEntity(
            localId = id,
            recipeId = recipeId,
            subject = subject,
            eventType = eventType,
            eventMessage = eventMessage,
            timestamp = epochMillis() ?: 0L,
            pending = false,
            updatedAt = System.currentTimeMillis(),
        )

    private companion object {
        /**
         * Offline-safe placeholder subject for a not-yet-synced "I made this" row - see
         * [recordMadeThis]'s kdoc for why the real display name isn't resolved until sync time.
         */
        const val PENDING_SUBJECT = "You made this"
    }
}
