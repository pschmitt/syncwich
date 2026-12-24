package dev.pschmitt.syncwich.data.db.entity

import androidx.room.Entity
import androidx.room.PrimaryKey
import java.time.LocalDate

/**
 * Remembers that something was loaded from the server at least once, so that "there is nothing" can
 * be told apart from "this phone has never seen it". It is written after the content itself, and
 * goes away with it when the database is cleared.
 */
@Entity(tableName = "loaded_content")
data class LoadedContentEntity(@PrimaryKey val scope: String) {
    companion object {
        const val RECIPES = "recipes"
        const val SHOPPING_LISTS = "shopping-lists"

        /**
         * [MIGRATION_15_16][dev.pschmitt.syncwich.data.db.MIGRATION_15_16] and the DAO use both.
         */
        const val SHOPPING_LIST_PREFIX = "shopping-list:"
        const val MEAL_PLAN_PREFIX = "meal-plan:"

        fun shoppingListItems(listId: String) = SHOPPING_LIST_PREFIX + listId

        /** Per day, because a sync covers several weeks and a screen shows one. */
        fun mealPlanDay(date: LocalDate) = MEAL_PLAN_PREFIX + date
    }
}
