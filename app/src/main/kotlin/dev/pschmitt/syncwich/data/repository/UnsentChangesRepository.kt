package dev.pschmitt.syncwich.data.repository

import dev.pschmitt.syncwich.data.db.dao.RecipeActionDao
import dev.pschmitt.syncwich.data.db.dao.RecipeTimelineEventDao
import dev.pschmitt.syncwich.data.db.dao.ShoppingListDao
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/** How many changes of each kind only exist on this device, because Mealie does not have them. */
data class UnsentChanges(
    val shopping: Int = 0,
    val favorites: Int = 0,
    val ratings: Int = 0,
    val madeThis: Int = 0,
    /** Refused for good, so they are not waiting and not part of [total]. */
    val refusedMadeThis: Int = 0,
) {
    val total: Int
        get() = shopping + favorites + ratings + madeThis
}

/**
 * Counts every queue of writes that waits in the database. Clearing the database loses them, so a
 * new kind of queued write belongs in here too.
 */
@Singleton
class UnsentChangesRepository
@Inject
constructor(
    private val shoppingListDao: ShoppingListDao,
    private val recipeActionDao: RecipeActionDao,
    private val recipeTimelineEventDao: RecipeTimelineEventDao,
) {
    fun observe(): Flow<UnsentChanges> =
        combine(
            shoppingListDao.observeUnsentCount(),
            recipeActionDao.observeUnsentFavoriteCount(),
            recipeActionDao.observeUnsentRatingCount(),
            recipeTimelineEventDao.observeUnsentCount(),
            recipeTimelineEventDao.observeRefusedCount(),
            ::UnsentChanges,
        )
}
