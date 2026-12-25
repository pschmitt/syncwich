package dev.pschmitt.syncwich.data.api.dto

import kotlinx.serialization.Serializable

/**
 * `RecipeTimelineEventOut` - confirmed against a live v3.22.0 Mealie instance's `GET
 * /api/recipes/timeline/events?queryFilter=recipeId="<uuid>"`. Real events observed on that
 * instance include Mealie's own `system`-type "Recipe Created" entries as well as `comment`-type
 * "<user's full name> made this" entries recorded by Mealie's official clients - the shape
 * [dev.pschmitt.syncwich.data.repository.RecipeTimelineRepository.recordMadeThis] mirrors. Only the
 * fields this read-only client needs are modeled; the live response also includes
 * `groupId`/`householdId`/`updatedAt`, which `ignoreUnknownKeys` safely drops.
 */
@Serializable
data class RecipeTimelineEventDto(
    val id: String,
    val recipeId: String,
    val userId: String? = null,
    val subject: String,
    val eventType: String,
    val eventMessage: String? = null,
    val timestamp: String,
)

/**
 * Request body for `POST /api/recipes/timeline/events` (`RecipeTimelineEventIn` in the public
 * v3.22.0 schema), accepted like this by Mealie 3.33.
 *
 * [eventType] has no default on purpose: the server requires it, and the app's `Json` leaves out
 * default values, so Mealie refused every event with a 422 while it had one.
 */
@Serializable
data class RecipeTimelineEventInDto(
    val recipeId: String,
    val subject: String,
    val eventType: String,
    val eventMessage: String? = null,
    val timestamp: String,
)
