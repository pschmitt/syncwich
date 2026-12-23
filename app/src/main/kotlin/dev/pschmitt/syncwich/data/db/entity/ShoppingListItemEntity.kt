package dev.pschmitt.syncwich.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One item of a `/api/households/shopping/lists/{id}` response - `display` is Mealie's own
 * pre-formatted rendering, see [dev.pschmitt.syncwich.data.api.dto.ShoppingListItemDto]. `checked`
 * is toggleable (SW-24/SW-33); `checkedPending` mirrors `RecipeActionEntity.favoritePending` - it
 * marks an offline/failed checked-state sync durable until
 * [dev.pschmitt.syncwich.data.repository.ShoppingListRepository.syncPendingChanges] can retry it,
 * the same optimistic-update-with-retry shape used for recipe favorites/ratings.
 *
 * An item added on this device has [createPending] set until Mealie confirmed it. Its [id] is a
 * client-generated UUID that is sent along, so the server normally keeps it. [createAttempted] is
 * stored before the first request: from then on the item may exist on the server even though no
 * answer arrived. [deletePending] hides a removed item until the server deleted it too, and
 * [syncError] is the reason the server refused a new item.
 */
@Entity(
    tableName = "shopping_list_items",
    foreignKeys =
        [
            ForeignKey(
                entity = ShoppingListEntity::class,
                parentColumns = ["id"],
                childColumns = ["shoppingListId"],
                onDelete = ForeignKey.CASCADE,
            )
        ],
    indices = [Index("shoppingListId")],
)
data class ShoppingListItemEntity(
    @PrimaryKey val id: String,
    val shoppingListId: String,
    val display: String,
    val note: String?,
    val checked: Boolean,
    val position: Int,
    val checkedPending: Boolean = false,
    @ColumnInfo(defaultValue = "0") val createPending: Boolean = false,
    @ColumnInfo(defaultValue = "0") val createAttempted: Boolean = false,
    @ColumnInfo(defaultValue = "0") val deletePending: Boolean = false,
    val syncError: String? = null,
)
