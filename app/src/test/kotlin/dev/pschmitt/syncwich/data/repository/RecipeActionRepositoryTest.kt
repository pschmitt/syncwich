package dev.pschmitt.syncwich.data.repository

import dev.pschmitt.syncwich.data.api.UsersApi
import dev.pschmitt.syncwich.data.api.dto.UserDto
import dev.pschmitt.syncwich.data.api.dto.UserRatingSummariesDto
import dev.pschmitt.syncwich.data.api.dto.UserRatingUpdateDto
import dev.pschmitt.syncwich.data.db.dao.RecipeActionDao
import dev.pschmitt.syncwich.data.db.entity.RecipeActionEntity
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecipeActionRepositoryTest {

    @Test
    fun `favorite is visible and pending when network sync fails`() = runTest {
        val dao = FakeRecipeActionDao()
        val usersApi = FakeUsersApi(failure = IOException("offline"))
        val repository = RecipeActionRepository(usersApi, dao)

        assertTrue(repository.setFavorite("recipe-1", "toast", true).isFailure)

        val action = dao.get("recipe-1")!!
        assertEquals("recipe-1", action.recipeId)
        assertEquals("toast", action.recipeSlug)
        assertTrue(action.isFavorite)
        assertTrue(action.favoritePending)
    }

    @Test
    fun `pending favorite is synchronized and cleared later`() = runTest {
        val dao =
            FakeRecipeActionDao(
                seed =
                    RecipeActionEntity(
                        recipeId = "recipe-1",
                        recipeSlug = "toast",
                        isFavorite = true,
                        favoritePending = true,
                    )
            )
        val usersApi = FakeUsersApi()
        val repository = RecipeActionRepository(usersApi, dao)

        assertTrue(repository.syncPendingActions().isSuccess)

        assertFalse(dao.get("recipe-1")!!.favoritePending)
        assertEquals(1, usersApi.addFavoriteCalls)
    }

    @Test
    fun `rating is visible and pending when network sync fails`() = runTest {
        val dao = FakeRecipeActionDao()
        val repository =
            RecipeActionRepository(
                FakeUsersApi(failure = IOException("offline")),
                dao,
            )

        assertTrue(repository.setRating("recipe-1", "toast", 4).isFailure)

        val action = dao.get("recipe-1")!!
        assertEquals(4, action.rating)
        assertTrue(action.ratingPending)
    }

    @Test
    fun `a refused favorite does not block the ones behind it or fail later syncs`() = runTest {
        val dao = FakeRecipeActionDao()
        dao.upsertAll(listOf(pendingFavorite("deleted"), pendingFavorite("toast")))
        val usersApi =
            FakeUsersApi(onAddFavorite = { slug -> if (slug == "deleted") throw httpError(404) })
        val repository = RecipeActionRepository(usersApi, dao)

        assertTrue(repository.syncPendingActions().isSuccess)

        assertFalse(dao.get("toast")!!.favoritePending)
        assertTrue(dao.getPending().isEmpty())
    }

    @Test
    fun `a server error keeps its choice queued but still sends the others`() = runTest {
        val dao = FakeRecipeActionDao()
        dao.upsertAll(listOf(pendingFavorite("broken"), pendingFavorite("toast")))
        val usersApi =
            FakeUsersApi(onAddFavorite = { slug -> if (slug == "broken") throw httpError(500) })
        val repository = RecipeActionRepository(usersApi, dao)

        assertTrue(repository.syncPendingActions().isFailure)

        assertEquals(listOf("broken"), dao.getPending().map { it.recipeId })
    }

    @Test
    fun `a choice changed while the previous one is sent stays pending`() = runTest {
        val dao = FakeRecipeActionDao(seed = pendingFavorite("toast"))
        val usersApi =
            FakeUsersApi(
                onAddFavorite = { dao.upsert(dao.get("toast")!!.copy(isFavorite = false)) }
            )
        val repository = RecipeActionRepository(usersApi, dao)

        assertTrue(repository.syncPendingActions().isSuccess)

        assertFalse(dao.get("toast")!!.isFavorite)
        assertTrue(dao.get("toast")!!.favoritePending)
    }

    private fun pendingFavorite(id: String) =
        RecipeActionEntity(
            recipeId = id,
            recipeSlug = id,
            isFavorite = true,
            favoritePending = true,
        )

    @Test(expected = IllegalArgumentException::class)
    fun `rating outside the five star range is rejected before network`() = runTest {
        RecipeActionRepository(FakeUsersApi(), FakeRecipeActionDao())
            .setRating("recipe-1", "toast", 6)
    }

    internal class FakeRecipeActionDao(seed: RecipeActionEntity? = null) : RecipeActionDao {
        private val state = MutableStateFlow(seed?.let { mapOf(it.recipeId to it) } ?: emptyMap())

        override fun observe(recipeId: String): Flow<RecipeActionEntity?> = state.map {
            it[recipeId]
        }

        override fun observeFavoriteIds(): Flow<List<String>> = state.map { actions ->
            actions.values.filter { it.isFavorite }.map { it.recipeId }.sorted()
        }

        override suspend fun get(recipeId: String): RecipeActionEntity? = state.value[recipeId]

        override suspend fun getAll(): List<RecipeActionEntity> = state.value.values.toList()

        override suspend fun getPending(): List<RecipeActionEntity> =
            state.value.values.filter { it.favoritePending || it.ratingPending }

        override fun observeUnsentFavoriteCount(): Flow<Int> = state.map { actions ->
            actions.values.count { it.favoritePending }
        }

        override fun observeUnsentRatingCount(): Flow<Int> = state.map { actions ->
            actions.values.count { it.ratingPending }
        }

        override suspend fun upsert(action: RecipeActionEntity) {
            state.value = state.value + (action.recipeId to action)
        }

        override suspend fun upsertAll(actions: List<RecipeActionEntity>) {
            actions.forEach { upsert(it) }
        }

        override suspend fun clearFavoritePending(recipeId: String, sentFavorite: Boolean) {
            val action = get(recipeId) ?: return
            if (action.isFavorite == sentFavorite) upsert(action.copy(favoritePending = false))
        }

        override suspend fun clearRatingPending(recipeId: String, sentRating: Int?) {
            val action = get(recipeId) ?: return
            if (action.rating == sentRating) upsert(action.copy(ratingPending = false))
        }

        override suspend fun delete(recipeId: String) {
            state.value = state.value - recipeId
        }
    }

    private class FakeUsersApi(
        private val failure: Throwable? = null,
        private val onAddFavorite: suspend (String) -> Unit = {},
    ) : UsersApi {
        var addFavoriteCalls = 0

        override suspend fun getSelf(): UserDto {
            failure?.let { throw it }
            return UserDto(id = "user-1")
        }

        override suspend fun getSelfFavorites(): UserRatingSummariesDto =
            failure?.let { throw it } ?: UserRatingSummariesDto(emptyList())

        override suspend fun getSelfRatings(): UserRatingSummariesDto =
            failure?.let { throw it } ?: UserRatingSummariesDto(emptyList())

        override suspend fun addFavorite(userId: String, recipeSlug: String): ResponseBody {
            failure?.let { throw it }
            onAddFavorite(recipeSlug)
            addFavoriteCalls++
            return "".toResponseBody()
        }

        override suspend fun removeFavorite(userId: String, recipeSlug: String): ResponseBody {
            failure?.let { throw it }
            return "".toResponseBody()
        }

        override suspend fun updateRating(
            userId: String,
            recipeSlug: String,
            request: UserRatingUpdateDto,
        ): ResponseBody {
            failure?.let { throw it }
            return "".toResponseBody()
        }
    }
}
