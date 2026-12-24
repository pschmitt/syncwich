package dev.pschmitt.syncwich.data.db.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import dev.pschmitt.syncwich.data.db.entity.LoadedContentEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface LoadedContentDao {

    @Upsert suspend fun markLoaded(scopes: List<LoadedContentEntity>)

    /** How many of [scopes] were loaded at least once. */
    @Query("SELECT COUNT(*) FROM loaded_content WHERE scope IN (:scopes)")
    fun observeLoadedCount(scopes: List<String>): Flow<Int>

    /** The items went away with their list, so a list that comes back is unknown again. */
    @Query(
        "DELETE FROM loaded_content WHERE scope LIKE 'shopping-list:%' AND " +
            "scope NOT IN (SELECT 'shopping-list:' || id FROM shopping_lists)"
    )
    suspend fun forgetRemovedShoppingLists()
}
