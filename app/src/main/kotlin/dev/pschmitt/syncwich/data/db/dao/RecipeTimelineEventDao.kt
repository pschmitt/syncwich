package dev.pschmitt.syncwich.data.db.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import dev.pschmitt.syncwich.data.db.entity.RecipeTimelineEventEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface RecipeTimelineEventDao {
    @Query(
        "SELECT * FROM recipe_timeline_events WHERE recipeId = :recipeId ORDER BY timestamp DESC"
    )
    fun observeForRecipe(recipeId: String): Flow<List<RecipeTimelineEventEntity>>

    @Query(
        "SELECT * FROM recipe_timeline_events WHERE recipeId = :recipeId ORDER BY timestamp DESC"
    )
    suspend fun getForRecipe(recipeId: String): List<RecipeTimelineEventEntity>

    /** What was cooked last over all recipes; "system" events are not about cooking. */
    @Query(
        "SELECT * FROM recipe_timeline_events WHERE eventType != 'system' " +
            "ORDER BY timestamp DESC LIMIT 200"
    )
    fun observeRecent(): Flow<List<RecipeTimelineEventEntity>>

    @Query("SELECT * FROM recipe_timeline_events WHERE pending = 1 ORDER BY updatedAt ASC")
    suspend fun getPending(): List<RecipeTimelineEventEntity>

    @Query("SELECT * FROM recipe_timeline_events WHERE localId = :localId")
    suspend fun get(localId: String): RecipeTimelineEventEntity?

    @Query("SELECT COUNT(*) FROM recipe_timeline_events WHERE pending = 1")
    fun observeUnsentCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM recipe_timeline_events WHERE syncError IS NOT NULL")
    fun observeRefusedCount(): Flow<Int>

    @Upsert suspend fun upsert(event: RecipeTimelineEventEntity)

    @Upsert suspend fun upsertAll(events: List<RecipeTimelineEventEntity>)

    @Query("DELETE FROM recipe_timeline_events WHERE localId = :localId")
    suspend fun delete(localId: String)

    @Query("DELETE FROM recipe_timeline_events WHERE syncError IS NOT NULL AND pending = 0")
    suspend fun deleteRefused()

    /** Swaps a queued event for the server's version of it, never leaving neither or both. */
    @Transaction
    suspend fun replace(localId: String, event: RecipeTimelineEventEntity) {
        delete(localId)
        upsert(event)
    }
}
