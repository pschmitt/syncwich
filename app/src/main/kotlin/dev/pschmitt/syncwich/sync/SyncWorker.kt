package dev.pschmitt.syncwich.sync

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dev.pschmitt.syncwich.data.onboarding.OidcAuthClient
import dev.pschmitt.syncwich.data.repository.CategoryRepository
import dev.pschmitt.syncwich.data.repository.CookbookRepository
import dev.pschmitt.syncwich.data.repository.FoodRepository
import dev.pschmitt.syncwich.data.repository.LabelRepository
import dev.pschmitt.syncwich.data.repository.MealPlanRepository
import dev.pschmitt.syncwich.data.repository.RecipeActionRepository
import dev.pschmitt.syncwich.data.repository.RecipeAutomationRepository
import dev.pschmitt.syncwich.data.repository.RecipeRepository
import dev.pschmitt.syncwich.data.repository.RecipeTimelineRepository
import dev.pschmitt.syncwich.data.repository.ShoppingListRepository
import dev.pschmitt.syncwich.data.repository.TagRepository
import dev.pschmitt.syncwich.data.repository.ToolRepository
import dev.pschmitt.syncwich.data.repository.UnitRepository
import dev.pschmitt.syncwich.data.settings.MealieAuthMethod
import dev.pschmitt.syncwich.data.settings.SettingsRepository
import java.time.DayOfWeek
import java.time.LocalDate
import kotlinx.coroutines.flow.first
import timber.log.Timber

/**
 * Refreshes the offline recipe cache in the background: recipe list, category/tag/food/tool/unit/
 * label/recipe-action dictionaries, cookbooks (plus each cookbook's matching recipes), the shopping
 * lists with their items, favorites and ratings, and a rolling meal-plan window. Photos follow in
 * [PhotoSyncWorker], which waits for Wi-Fi. Never wipes or blocks what's already cached on
 * failure - each repository's own `refresh*` function already logs and swallows its own errors (see
 * [RecipeRepository.refreshRecipes]'s kdoc), so a bad run here only means "still showing what's
 * last cached", never a blank screen.
 *
 * Deliberately does *not* bulk-fetch every recipe's full detail - that's comparatively expensive
 * (one request per recipe) and detail is instead refreshed lazily by
 * [RecipeRepository.refreshRecipeDetail] whenever a recipe is actually opened.
 */
@HiltWorker
class SyncWorker
@AssistedInject
constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val recipeRepository: RecipeRepository,
    private val recipeActionRepository: RecipeActionRepository,
    private val recipeTimelineRepository: RecipeTimelineRepository,
    private val categoryRepository: CategoryRepository,
    private val tagRepository: TagRepository,
    private val foodRepository: FoodRepository,
    private val toolRepository: ToolRepository,
    private val unitRepository: UnitRepository,
    private val labelRepository: LabelRepository,
    private val recipeAutomationRepository: RecipeAutomationRepository,
    private val shoppingListRepository: ShoppingListRepository,
    private val cookbookRepository: CookbookRepository,
    private val mealPlanRepository: MealPlanRepository,
    private val oidcAuthClient: OidcAuthClient,
    private val settingsRepository: SettingsRepository,
    private val syncScheduler: SyncScheduler,
    private val networkMeter: NetworkMeter,
    private val syncNotifier: SyncNotifier,
    private val syncStatusRepository: SyncStatusRepository,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        if (!settingsRepository.isConfigured) return Result.success()
        val userRequested = inputData.getBoolean(SyncScheduler.KEY_USER_REQUESTED, false)
        if (!mayUseCurrentNetwork(userRequested)) return Result.retry()
        syncNotifier.notifySyncStarted()

        // Covers the current week plus the next two, matching how far a user is likely to page
        // forward in MealPlanScreen before going offline - a background job can't know which week
        // they'll actually look at, unlike the on-open refresh in MealPlanViewModel.
        val mealPlanStart = LocalDate.now().with(DayOfWeek.MONDAY)
        val mealPlanEnd = mealPlanStart.plusWeeks(3).minusDays(1)

        val failures =
            listOf(
                    syncStep("Refreshing OIDC session…") { refreshOidcSession() },
                    syncStep("Refreshing recipes…") {
                        recipeRepository.refreshRecipes(forceRefresh = false)
                    },
                    // Bulk-fetches each recipe's full detail (skipping ones already current) so
                    // recipes can be filtered by food offline - see its kdoc for the cost tradeoff.
                    syncStep("Refreshing recipe ingredients…") {
                        recipeRepository.refreshRecipeFoodCrossRefs()
                    },
                    // No request is made when there are no pending offline actions; pending
                    // favorite/rating flags are retried only after Room has made them visible.
                    syncStep("Syncing recipe actions…") {
                        recipeActionRepository.syncPendingActions()
                    },
                    // After sending, so a choice made on this phone is not taken back; brings in
                    // favorites and ratings changed on the web or another phone.
                    syncStep("Refreshing favorites and ratings…") {
                        recipeActionRepository.refreshFromServer()
                    },
                    // Retries any “I made this” taps recorded while offline, then brings in what
                    // was
                    // cooked according to the web or another phone.
                    syncStep("Syncing cooking events…") {
                        recipeTimelineRepository.syncPendingEvents().mapCatching {
                            recipeTimelineRepository.refreshRecent().getOrThrow()
                        }
                    },
                    syncStep("Refreshing categories…") { categoryRepository.refreshCategories() },
                    syncStep("Refreshing tags…") { tagRepository.refreshTags() },
                    syncStep("Refreshing foods…") { foodRepository.refreshFoods() },
                    syncStep("Refreshing tools…") { toolRepository.refreshTools() },
                    syncStep("Refreshing units…") { unitRepository.refreshUnits() },
                    syncStep("Refreshing labels…") { labelRepository.refreshLabels() },
                    syncStep("Refreshing recipe actions…") {
                        recipeAutomationRepository.refreshAutomations()
                    },
                    // Before the refresh, so the lists come back with these changes in them. No
                    // request is made when nothing is waiting.
                    syncStep("Sending shopping-list changes…") {
                        shoppingListRepository.syncPendingChanges()
                    },
                    syncStep("Refreshing shopping lists…") {
                        shoppingListRepository.refreshListsWithItems()
                    },
                    syncStep("Refreshing cookbooks…") {
                        cookbookRepository.refreshCookbooks(forceRefresh = false)
                    },
                    syncStep("Refreshing meal plan…") {
                        mealPlanRepository.refreshMealPlan(mealPlanStart, mealPlanEnd)
                    },
                )
                .mapNotNull { it.exceptionOrNull() }

        if (settingsRepository.syncPreferences.first().keepPhotos) syncScheduler.schedulePhotos()

        return if (failures.isEmpty()) {
            settingsRepository.recordSyncSuccess()
            syncStatusRepository.clearProgress()
            syncNotifier.notifySyncSucceeded()
            Result.success()
        } else {
            val message = syncFailureMessage(failures)
            settingsRepository.recordSyncFailure(message)
            Timber.w(failures.first(), "Sync completed with ${failures.size} failure(s): $message")
            // A refresh the user asked for may use mobile data once; repeating it is up to the
            // automatic syncs, which follow the setting.
            val mayRepeat = mayUseCurrentNetwork(userRequested = false)
            if (mayRepeat && runAttemptCount < MAX_RETRY_ATTEMPTS && isWorthRetrying(failures)) {
                syncNotifier.notifySyncRetry(runAttemptCount + 1)
                Result.retry()
            } else {
                syncStatusRepository.clearProgress()
                syncNotifier.notifySyncFailed(message)
                Result.failure()
            }
        }
    }

    private suspend fun mayUseCurrentNetwork(userRequested: Boolean): Boolean =
        SyncNetworkPolicy.mayUseNetwork(
            useMobileData = settingsRepository.syncPreferences.first().useMobileData,
            isUnmetered = networkMeter.isUnmetered(),
            userRequested = userRequested,
        )

    private suspend fun refreshOidcSession(): kotlin.Result<Unit> {
        val credentials = settingsRepository.credentials.value
        if (
            credentials.authMethod != MealieAuthMethod.Oidc ||
                !oidcAuthClient.isExpiringSoon(credentials.apiToken)
        ) {
            return kotlin.Result.success(Unit)
        }
        val refreshed = oidcAuthClient.refresh(credentials)
        refreshed.onSuccess { settingsRepository.saveOidc(credentials.serverUrl, it) }
        return if (refreshed.isSuccess) kotlin.Result.success(Unit)
        else kotlin.Result.failure(refreshed.exceptionOrNull()!!)
    }

    private suspend fun syncStep(
        message: String,
        operation: suspend () -> kotlin.Result<Unit>,
    ): kotlin.Result<Unit> {
        syncStatusRepository.publishProgress(message)
        return operation()
    }

    private companion object {
        const val MAX_RETRY_ATTEMPTS = 3
    }
}
