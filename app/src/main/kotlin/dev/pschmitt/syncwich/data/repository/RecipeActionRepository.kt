package dev.pschmitt.syncwich.data.repository

import dev.pschmitt.syncwich.data.api.UsersApi
import dev.pschmitt.syncwich.data.api.dto.UserRatingUpdateDto
import dev.pschmitt.syncwich.data.db.dao.RecipeActionDao
import dev.pschmitt.syncwich.data.db.entity.RecipeActionEntity
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import timber.log.Timber

/**
 * Offline-first favorite and rating state for recipe detail actions.
 *
 * Room is updated before any network call. A failed or unavailable Mealie request therefore leaves
 * the user's choice visible offline and marks it pending for [syncPendingActions]. The repository
 * intentionally has no UI side effects and never attempts a write during a read/refresh path.
 */
@Singleton
class RecipeActionRepository
@Inject
constructor(
    private val usersApi: UsersApi,
    private val recipeActionDao: RecipeActionDao,
) {

    fun observe(recipeId: String): Flow<RecipeActionEntity?> = recipeActionDao.observe(recipeId)

    suspend fun setFavorite(
        recipeId: String,
        recipeSlug: String,
        isFavorite: Boolean,
    ): Result<Unit> =
        withContext(Dispatchers.IO) {
            val action =
                saveLocal(
                    recipeId = recipeId,
                    recipeSlug = recipeSlug,
                    update = { it.copy(isFavorite = isFavorite, favoritePending = true) },
                )
            syncFavorite(action)
        }

    /** A null rating clears the server rating; non-null values are restricted to the UI's 1..5. */
    suspend fun setRating(recipeId: String, recipeSlug: String, rating: Int?): Result<Unit> =
        withContext(Dispatchers.IO) {
            require(rating == null || rating in 1..5) { "Recipe rating must be between 1 and 5" }
            val action =
                saveLocal(
                    recipeId = recipeId,
                    recipeSlug = recipeSlug,
                    update = { it.copy(rating = rating, ratingPending = true) },
                )
            syncRating(action)
        }

    /**
     * Imports the two read-only self collections without overwriting a local pending choice. This
     * is safe to call from a normal refresh because it does not issue any write request.
     */
    suspend fun refreshFromServer(): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                    val favorites = usersApi.getSelfFavorites().ratings
                    val ratings = usersApi.getSelfRatings().ratings
                    val remoteByRecipe =
                        (ratings + favorites.map { it.copy(isFavorite = true) }).associateBy {
                            it.recipeId
                        }
                    val favoriteIds = favorites.mapTo(mutableSetOf()) { it.recipeId }
                    val existing = recipeActionDao.getAll().associateBy { it.recipeId }
                    val allRecipeIds = existing.keys + remoteByRecipe.keys
                    recipeActionDao.upsertAll(
                        allRecipeIds.map { recipeId ->
                            val local = existing[recipeId]
                            val remote = remoteByRecipe[recipeId]
                            RecipeActionEntity(
                                recipeId = recipeId,
                                recipeSlug = local?.recipeSlug.orEmpty(),
                                isFavorite =
                                    if (local?.favoritePending == true) local.isFavorite
                                    else recipeId in favoriteIds,
                                rating =
                                    if (local?.ratingPending == true) local.rating
                                    else remote?.rating?.toInt(),
                                favoritePending = local?.favoritePending ?: false,
                                ratingPending = local?.ratingPending ?: false,
                                updatedAt = local?.updatedAt ?: System.currentTimeMillis(),
                            )
                        }
                    )
                }
                .onFailure { Timber.w(it, "Recipe action refresh failed; keeping cached actions") }
        }

    /**
     * Retries durable offline choices. Each one is sent on its own: a choice the server refuses
     * (say, for a recipe deleted meanwhile) is dropped from the queue instead of blocking the rest
     * and failing every later sync.
     */
    suspend fun syncPendingActions(): Result<Unit> =
        withContext(Dispatchers.IO) {
            attempt {
                    val pending = recipeActionDao.getPending()
                    if (pending.isEmpty()) return@attempt
                    val userId = requireUserId()
                    sendAll(pending) { action -> syncPendingAction(action, userId) }.getOrThrow()
                }
                .onFailure {
                    Timber.w(it, "Pending recipe action sync failed; keeping pending choices")
                }
        }

    private suspend fun saveLocal(
        recipeId: String,
        recipeSlug: String,
        update: (RecipeActionEntity) -> RecipeActionEntity,
    ): RecipeActionEntity {
        val current =
            recipeActionDao.get(recipeId)
                ?: RecipeActionEntity(recipeId = recipeId, recipeSlug = recipeSlug)
        return update(current.copy(recipeSlug = recipeSlug, updatedAt = System.currentTimeMillis()))
            .also { recipeActionDao.upsert(it) }
    }

    private suspend fun syncFavorite(action: RecipeActionEntity): Result<Unit> = attempt {
        sendFavorite(action, requireUserId()).getOrThrow()
    }

    private suspend fun syncRating(action: RecipeActionEntity): Result<Unit> = attempt {
        sendRating(action, requireUserId()).getOrThrow()
    }

    private suspend fun syncPendingAction(
        action: RecipeActionEntity,
        userId: String,
    ): Result<Unit> {
        val results =
            listOfNotNull(
                if (action.favoritePending) sendFavorite(action, userId) else null,
                if (action.ratingPending) sendRating(action, userId) else null,
            )
        // A refusal is already resolved here; only something worth retrying counts as a failure.
        return results.firstOrNull { it.exceptionOrNull()?.isPermanentRejection() == false }
            ?: Result.success(Unit)
    }

    /**
     * Only the choice that was sent leaves the queue: when the user changed their mind during the
     * request, the newer choice stays pending.
     */
    private suspend fun sendFavorite(action: RecipeActionEntity, userId: String): Result<Unit> =
        attempt {
                val response =
                    if (action.isFavorite) usersApi.addFavorite(userId, action.recipeSlug)
                    else usersApi.removeFavorite(userId, action.recipeSlug)
                response.close()
            }
            .settle("Favorite", action.recipeSlug) {
                recipeActionDao.clearFavoritePending(action.recipeId, action.isFavorite)
            }

    private suspend fun sendRating(action: RecipeActionEntity, userId: String): Result<Unit> =
        attempt {
                usersApi
                    .updateRating(
                        userId,
                        action.recipeSlug,
                        UserRatingUpdateDto.forRating(action.rating),
                    )
                    .close()
            }
            .settle("Rating", action.recipeSlug) {
                recipeActionDao.clearRatingPending(action.recipeId, action.rating)
            }

    /** Takes a sent or refused choice out of the queue; anything else stays pending. */
    private suspend fun Result<Unit>.settle(
        kind: String,
        recipeSlug: String,
        clearPending: suspend () -> Unit,
    ): Result<Unit> {
        val failure = exceptionOrNull()
        if (failure == null || failure.isPermanentRejection()) clearPending()
        if (failure != null) Timber.w(failure, "$kind sync failed for '$recipeSlug'")
        return this
    }

    private suspend fun requireUserId(): String =
        usersApi.getSelf().id?.takeIf { it.isNotBlank() }
            ?: error("Mealie did not return the authenticated user's id")
}
