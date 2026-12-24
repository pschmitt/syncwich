package dev.pschmitt.syncwich.data.db.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import dev.pschmitt.syncwich.data.db.entity.RecipeActionEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface RecipeActionDao {
    @Query("SELECT * FROM recipe_actions WHERE recipeId = :recipeId")
    fun observe(recipeId: String): Flow<RecipeActionEntity?>

    @Query("SELECT recipeId FROM recipe_actions WHERE isFavorite = 1 ORDER BY recipeId ASC")
    fun observeFavoriteIds(): Flow<List<String>>

    @Query("SELECT * FROM recipe_actions WHERE recipeId = :recipeId")
    suspend fun get(recipeId: String): RecipeActionEntity?

    @Query("SELECT * FROM recipe_actions ORDER BY recipeId ASC")
    suspend fun getAll(): List<RecipeActionEntity>

    @Query(
        "SELECT * FROM recipe_actions WHERE favoritePending = 1 OR ratingPending = 1 " +
            "ORDER BY recipeId ASC"
    )
    suspend fun getPending(): List<RecipeActionEntity>

    @Query("SELECT COUNT(*) FROM recipe_actions WHERE favoritePending = 1")
    fun observeUnsentFavoriteCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM recipe_actions WHERE ratingPending = 1")
    fun observeUnsentRatingCount(): Flow<Int>

    @Upsert suspend fun upsert(action: RecipeActionEntity)

    @Upsert suspend fun upsertAll(actions: List<RecipeActionEntity>)

    /** Marks [sentFavorite] as synced unless the user changed the choice since it was sent. */
    @Query(
        "UPDATE recipe_actions SET favoritePending = 0 " +
            "WHERE recipeId = :recipeId AND isFavorite = :sentFavorite"
    )
    suspend fun clearFavoritePending(recipeId: String, sentFavorite: Boolean)

    /** Marks [sentRating] as synced unless the user changed the rating since it was sent. */
    @Query(
        "UPDATE recipe_actions SET ratingPending = 0 " +
            "WHERE recipeId = :recipeId AND rating IS :sentRating"
    )
    suspend fun clearRatingPending(recipeId: String, sentRating: Int?)

    @Query("DELETE FROM recipe_actions WHERE recipeId = :recipeId")
    suspend fun delete(recipeId: String)
}
