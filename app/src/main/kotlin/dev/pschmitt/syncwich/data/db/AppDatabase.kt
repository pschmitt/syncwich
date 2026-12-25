package dev.pschmitt.syncwich.data.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import dev.pschmitt.syncwich.data.db.dao.CategoryDao
import dev.pschmitt.syncwich.data.db.dao.CookbookDao
import dev.pschmitt.syncwich.data.db.dao.FoodDao
import dev.pschmitt.syncwich.data.db.dao.LabelDao
import dev.pschmitt.syncwich.data.db.dao.LoadedContentDao
import dev.pschmitt.syncwich.data.db.dao.MealPlanDao
import dev.pschmitt.syncwich.data.db.dao.RecipeActionDao
import dev.pschmitt.syncwich.data.db.dao.RecipeAutomationDao
import dev.pschmitt.syncwich.data.db.dao.RecipeDao
import dev.pschmitt.syncwich.data.db.dao.RecipeStepProgressDao
import dev.pschmitt.syncwich.data.db.dao.RecipeTimelineEventDao
import dev.pschmitt.syncwich.data.db.dao.ShoppingListDao
import dev.pschmitt.syncwich.data.db.dao.TagDao
import dev.pschmitt.syncwich.data.db.dao.ToolDao
import dev.pschmitt.syncwich.data.db.dao.UnitDao
import dev.pschmitt.syncwich.data.db.entity.CategoryEntity
import dev.pschmitt.syncwich.data.db.entity.CookbookEntity
import dev.pschmitt.syncwich.data.db.entity.FoodEntity
import dev.pschmitt.syncwich.data.db.entity.LabelEntity
import dev.pschmitt.syncwich.data.db.entity.LoadedContentEntity
import dev.pschmitt.syncwich.data.db.entity.MealPlanEntryEntity
import dev.pschmitt.syncwich.data.db.entity.RecipeActionEntity
import dev.pschmitt.syncwich.data.db.entity.RecipeAutomationEntity
import dev.pschmitt.syncwich.data.db.entity.RecipeCategoryCrossRef
import dev.pschmitt.syncwich.data.db.entity.RecipeCookbookCrossRef
import dev.pschmitt.syncwich.data.db.entity.RecipeDetailEntity
import dev.pschmitt.syncwich.data.db.entity.RecipeFoodCrossRef
import dev.pschmitt.syncwich.data.db.entity.RecipeStepProgressEntity
import dev.pschmitt.syncwich.data.db.entity.RecipeSummaryEntity
import dev.pschmitt.syncwich.data.db.entity.RecipeTagCrossRef
import dev.pschmitt.syncwich.data.db.entity.RecipeTimelineEventEntity
import dev.pschmitt.syncwich.data.db.entity.RecipeToolCrossRef
import dev.pschmitt.syncwich.data.db.entity.ShoppingListEntity
import dev.pschmitt.syncwich.data.db.entity.ShoppingListItemEntity
import dev.pschmitt.syncwich.data.db.entity.TagEntity
import dev.pschmitt.syncwich.data.db.entity.ToolEntity
import dev.pschmitt.syncwich.data.db.entity.UnitEntity

/**
 * The offline recipe cache - see AGENTS.md's architecture section. Every read path in the app reads
 * from here first; the network is only ever a best-effort background refresh.
 *
 * Almost everything here is a rebuildable server-side cache, but the pending rows (favorites,
 * ratings, "I made this" events, shopping-list changes) exist only on this device until they are
 * sent. So a schema bump needs a [Migration][androidx.room.migration.Migration] from now on, see
 * [MIGRATIONS]; [DatabaseModule] keeps `fallbackToDestructiveMigration()` for versions before 14
 * only as a last resort.
 */
@Database(
    entities =
        [
            RecipeSummaryEntity::class,
            RecipeDetailEntity::class,
            RecipeActionEntity::class,
            RecipeTimelineEventEntity::class,
            RecipeStepProgressEntity::class,
            CategoryEntity::class,
            TagEntity::class,
            CookbookEntity::class,
            RecipeCategoryCrossRef::class,
            RecipeTagCrossRef::class,
            ShoppingListEntity::class,
            ShoppingListItemEntity::class,
            MealPlanEntryEntity::class,
            RecipeCookbookCrossRef::class,
            FoodEntity::class,
            ToolEntity::class,
            UnitEntity::class,
            LabelEntity::class,
            RecipeAutomationEntity::class,
            RecipeToolCrossRef::class,
            RecipeFoodCrossRef::class,
            LoadedContentEntity::class,
        ],
    // v17: SW-158 keeps the reason when the server refuses an "I made this" event.
    // v16: SW-153 remembers what was loaded at least once, so empty and never loaded differ.
    // v15: SW-149 adds the queue columns for shopping items added or removed offline.
    // v14: SW-142 adds a recipe<->food cross-ref (populated by a bulk fetch of every recipe's full
    // detail, since food references only exist in `/api/recipes/{slug}`, not the list endpoint -
    // see RecipeRepository.refreshRecipeFoodCrossRefs) and RecipeSummaryEntity/RecipeDetailEntity
    // gain a dateUpdated/sourceUpdatedAt pair so that bulk fetch can skip recipes whose cached
    // detail is already current instead of re-fetching every recipe on every sync.
    // v13: SW-139 adds cached dictionaries for Mealie's unit (`/api/units`), label (`/api/groups/
    // labels`), and household recipe-action (`/api/households/recipe-actions`) catalogs; SW-142
    // adds a recipe<->tool cross-ref so recipes can be filtered by tool offline, the same way
    // they're already filtered by category/tag.
    // v12: SW-139 adds a cached dictionary of Mealie's recipe-tool organizer (`/api/organizers/
    // tools`) and mutation support for the already-cached category/tag dictionaries.
    // v11: SW-137 adds a cached dictionary of Mealie's structured ingredient-food catalog
    // (`/api/foods`), independent of any recipe's own (freeform-note) ingredient lines.
    // v10: SW-72 adds durable local completion state for recipe steps.
    // v9: Recover installs that were created with a conflicting v8 schema identity. The cache is
    // intentionally rebuildable, so the existing destructive-migration policy recreates it and
    // lets the next sync repopulate the database instead of crashing during Room initialization.
    // v8: SW-30 adds a durable local cache of confirmed cooking-event timeline entries ("I made
    // this"), mirroring RecipeActionEntity's pending-sync pattern. Reconciled on merge with v7
    // below, which independently bumped from the same base in a parallel worktree.
    // v7: SW-24/SW-33 add meal-plan-entry groupId/userId (needed to build the mealplan PUT route's
    // required UpdatePlanEntry body) and a durable shopping-list-item checkedPending flag (the
    // same optimistic-update-with-retry shape as recipe favorites/ratings).
    // v6: SW-33 keeps cookbook mutation fields in the offline cache so an edit does not clear
    // server-owned visibility or recipe-filter state.
    // v5: SW-24/SW-30 add durable per-user favorite/rating action state.
    // v4: SW-5 (shopping lists), SW-4 (meal plan), and SW-6 (cookbooks) each independently bumped
    // this pre-1.0, in their own worktrees, to different version numbers with different entities;
    // reconciled to v4 on merge. No migration path exists yet - see DatabaseModule's
    // fallbackToDestructiveMigration().
    version = AppDatabase.SCHEMA_VERSION,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun recipeDao(): RecipeDao

    abstract fun recipeActionDao(): RecipeActionDao

    abstract fun recipeTimelineEventDao(): RecipeTimelineEventDao

    abstract fun recipeStepProgressDao(): RecipeStepProgressDao

    abstract fun categoryDao(): CategoryDao

    abstract fun tagDao(): TagDao

    abstract fun shoppingListDao(): ShoppingListDao

    abstract fun mealPlanDao(): MealPlanDao

    abstract fun cookbookDao(): CookbookDao

    abstract fun foodDao(): FoodDao

    abstract fun toolDao(): ToolDao

    abstract fun unitDao(): UnitDao

    abstract fun labelDao(): LabelDao

    abstract fun recipeAutomationDao(): RecipeAutomationDao

    abstract fun loadedContentDao(): LoadedContentDao

    companion object {
        const val SCHEMA_VERSION = 17
    }
}

/** Adds the shopping-item queue columns without dropping changes that still wait to be sent. */
val MIGRATION_14_15 =
    object : Migration(14, 15) {
        override fun migrate(db: SupportSQLiteDatabase) {
            MIGRATION_14_15_STATEMENTS.forEach(db::execSQL)
        }
    }

internal val MIGRATION_14_15_STATEMENTS =
    listOf(
        "ALTER TABLE shopping_list_items ADD COLUMN createPending INTEGER NOT NULL DEFAULT 0",
        "ALTER TABLE shopping_list_items ADD COLUMN createAttempted INTEGER NOT NULL DEFAULT 0",
        "ALTER TABLE shopping_list_items ADD COLUMN deletePending INTEGER NOT NULL DEFAULT 0",
        "ALTER TABLE shopping_list_items ADD COLUMN syncError TEXT",
    )

/** Adds [LoadedContentEntity] and fills it for everything that is already on the phone. */
val MIGRATION_15_16 =
    object : Migration(15, 16) {
        override fun migrate(db: SupportSQLiteDatabase) {
            MIGRATION_15_16_STATEMENTS.forEach(db::execSQL)
        }
    }

/**
 * An empty list or week stays unknown until the next load. A cached meal-plan entry stands for its
 * whole week, Monday to Sunday, because that is the least that is ever loaded.
 */
internal val MIGRATION_15_16_STATEMENTS =
    listOf(
        "CREATE TABLE IF NOT EXISTS `loaded_content` (`scope` TEXT NOT NULL, PRIMARY KEY(`scope`))",
        "INSERT INTO loaded_content SELECT 'recipes' WHERE EXISTS (SELECT 1 FROM recipe_summaries)",
        "INSERT INTO loaded_content SELECT 'shopping-lists' " +
            "WHERE EXISTS (SELECT 1 FROM shopping_lists)",
        "INSERT INTO loaded_content SELECT DISTINCT 'shopping-list:' || shoppingListId " +
            "FROM shopping_list_items WHERE createPending = 0",
        "INSERT INTO loaded_content " +
            "SELECT DISTINCT 'meal-plan:' || date(date, 'weekday 0', offsets.days) " +
            "FROM meal_plan_entries, (SELECT '-6 days' AS days UNION SELECT '-5 days' " +
            "UNION SELECT '-4 days' UNION SELECT '-3 days' UNION SELECT '-2 days' " +
            "UNION SELECT '-1 days' UNION SELECT '-0 days') AS offsets " +
            "WHERE date(date) IS NOT NULL",
    )

/** Adds the reason why the server refused an "I made this" event. */
val MIGRATION_16_17 =
    object : Migration(16, 17) {
        override fun migrate(db: SupportSQLiteDatabase) {
            MIGRATION_16_17_STATEMENTS.forEach(db::execSQL)
        }
    }

/**
 * Up to 1.1.0 every "I made this" was refused because the request was incomplete, and then marked
 * as sent. Those entries still carry the placeholder subject, which the server's own never do, and
 * go back in the queue once. RecipeTimelineRepository looks for each of them on the server first.
 */
internal val MIGRATION_16_17_STATEMENTS =
    listOf(
        "ALTER TABLE recipe_timeline_events ADD COLUMN syncError TEXT",
        "UPDATE recipe_timeline_events SET pending = 1 " +
            "WHERE pending = 0 AND subject = 'You made this' AND eventType = 'comment'",
    )

val MIGRATIONS = arrayOf(MIGRATION_14_15, MIGRATION_15_16, MIGRATION_16_17)

/**
 * The statements that bring a database of [version] up to date, or null when there is no way. For
 * the cache in a backup, which is not opened through Room.
 */
internal fun upgradeStatements(version: Int): List<String>? =
    when (version) {
        14 -> MIGRATION_14_15_STATEMENTS + MIGRATION_15_16_STATEMENTS + MIGRATION_16_17_STATEMENTS
        15 -> MIGRATION_15_16_STATEMENTS + MIGRATION_16_17_STATEMENTS
        16 -> MIGRATION_16_17_STATEMENTS
        AppDatabase.SCHEMA_VERSION -> emptyList()
        else -> null
    }
