package dev.pschmitt.syncwich.data.api.dto

import kotlinx.serialization.Serializable

/**
 * Body for `POST /api/households/shopping/items` - Mealie v3.22.0's `ShoppingListItemCreate`.
 *
 * The same shape Mealie's own web app sends for a typed line, checked against the server source of
 * that version:
 * - The text belongs in [note]. `display` is computed by the server and never stored, so an item
 *   sent with only `display` loses its text.
 * - [id] may be chosen by the client. The server keeps it, which makes a resend recognizable.
 * - The server merges a new unchecked item into an existing one with the same note and adds up the
 *   quantities. With [quantity] 0 such a merge, and so a repeated request, changes nothing.
 *
 * No field has a default: the app's `Json` leaves out default values, and the server's own default
 * quantity is 1.
 */
@Serializable
data class CreateShoppingListItemDto(
    val id: String,
    val shoppingListId: String,
    val note: String,
    val quantity: Double,
    val checked: Boolean,
    val position: Int,
)

/**
 * Response envelope for both `POST /api/households/shopping/items` and the single/bulk-item PUT
 * routes - Mealie's `ShoppingListItemsCollectionOut`. A create that the server merged into an
 * existing item answers with that item in [updatedItems] and leaves [createdItems] empty.
 */
@Serializable
data class ShoppingListItemsCollectionDto(
    val createdItems: List<ShoppingListItemDto> = emptyList(),
    val updatedItems: List<ShoppingListItemDto> = emptyList(),
)
