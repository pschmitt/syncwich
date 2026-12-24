package dev.pschmitt.syncwich.di

import android.content.Context
import androidx.room.Room
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.pschmitt.syncwich.data.db.AppDatabase
import dev.pschmitt.syncwich.data.db.MIGRATIONS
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
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun provideAppDatabase(@ApplicationContext context: Context): AppDatabase =
        Room.databaseBuilder(context, AppDatabase::class.java, "syncwich.db")
            // Unsent changes live here too, so schema bumps are migrated. Wiping and resyncing
            // remains the last resort for databases without a migration path (before v14).
            .addMigrations(*MIGRATIONS)
            .fallbackToDestructiveMigration(dropAllTables = true)
            .build()

    @Provides fun provideRecipeDao(database: AppDatabase): RecipeDao = database.recipeDao()

    @Provides
    fun provideRecipeActionDao(database: AppDatabase): RecipeActionDao = database.recipeActionDao()

    @Provides
    fun provideRecipeTimelineEventDao(database: AppDatabase): RecipeTimelineEventDao =
        database.recipeTimelineEventDao()

    @Provides
    fun provideRecipeStepProgressDao(database: AppDatabase): RecipeStepProgressDao =
        database.recipeStepProgressDao()

    @Provides fun provideCategoryDao(database: AppDatabase): CategoryDao = database.categoryDao()

    @Provides fun provideTagDao(database: AppDatabase): TagDao = database.tagDao()

    @Provides
    fun provideShoppingListDao(database: AppDatabase): ShoppingListDao = database.shoppingListDao()

    @Provides fun provideMealPlanDao(database: AppDatabase): MealPlanDao = database.mealPlanDao()

    @Provides fun provideCookbookDao(database: AppDatabase): CookbookDao = database.cookbookDao()

    @Provides fun provideFoodDao(database: AppDatabase): FoodDao = database.foodDao()

    @Provides fun provideToolDao(database: AppDatabase): ToolDao = database.toolDao()

    @Provides fun provideUnitDao(database: AppDatabase): UnitDao = database.unitDao()

    @Provides fun provideLabelDao(database: AppDatabase): LabelDao = database.labelDao()

    @Provides
    fun provideRecipeAutomationDao(database: AppDatabase): RecipeAutomationDao =
        database.recipeAutomationDao()

    @Provides
    fun provideLoadedContentDao(database: AppDatabase): LoadedContentDao =
        database.loadedContentDao()
}
