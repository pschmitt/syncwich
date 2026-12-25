package dev.pschmitt.syncwich.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.pschmitt.syncwich.data.db.entity.RecipeSummaryEntity
import dev.pschmitt.syncwich.data.db.entity.ShoppingListItemEntity
import dev.pschmitt.syncwich.data.repository.MealPlanRepository
import dev.pschmitt.syncwich.data.repository.RecipeHistoryRepository
import dev.pschmitt.syncwich.data.repository.RecipeRepository
import dev.pschmitt.syncwich.data.repository.RecipeTimelineRepository
import dev.pschmitt.syncwich.data.repository.ShoppingListRepository
import dev.pschmitt.syncwich.data.repository.UnsentChangesRepository
import dev.pschmitt.syncwich.data.settings.SettingsRepository
import dev.pschmitt.syncwich.sync.NetworkMonitor
import dev.pschmitt.syncwich.sync.NetworkState
import dev.pschmitt.syncwich.sync.SyncScheduler
import dev.pschmitt.syncwich.sync.SyncStatus
import dev.pschmitt.syncwich.sync.SyncStatusRepository
import dev.pschmitt.syncwich.sync.SyncStatusState
import dev.pschmitt.syncwich.ui.common.RefreshState
import dev.pschmitt.syncwich.ui.recipes.decodeRecipeDetail
import dev.pschmitt.syncwich.ui.recipes.lastCooked
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json

data class HomeUiState(
    val recentlyViewedRecipes: List<RecipeSummaryEntity> = emptyList(),
    val recentlyAddedRecipes: List<RecipeSummaryEntity> = emptyList(),
    val recentlyCookedRecipes: List<RecipeSummaryEntity> = emptyList(),
    val favoriteRecipes: List<RecipeSummaryEntity> = emptyList(),
    val serverUrl: String = "",
    val refreshState: RefreshState = RefreshState(),
    val syncStatus: SyncStatus = SyncStatus(),
    /** Why a refresh the user asked for has not started, or null when none is waiting. */
    val waitingMessage: String? = null,
    val plan: TonightPlan = TonightPlan(),
    val shopping: ShoppingHint? = null,
    val syncNotice: SyncNotice? = null,
    /** Every cached recipe by name, to pick a meal from. */
    val allRecipes: List<RecipeSummaryEntity> = emptyList(),
    /** False until the cache answered, so an empty plan is not claimed too early. */
    val isLoaded: Boolean = false,
)

/** The outcome of a change to the plan, with the one thing the user can do about it. */
data class PlanMessage(val text: String, val action: PlanAction)

sealed interface PlanAction {
    data class Undo(val change: PlanChange) : PlanAction

    data class Retry(val change: PlanChange) : PlanAction
}

/** One change to the meal plan; [entryId] is null for a new meal. */
sealed interface PlanChange {
    data class Put(
        val date: LocalDate,
        val entryId: Long?,
        val entryType: String,
        val recipeId: String?,
        val title: String,
        val text: String,
        val name: String,
    ) : PlanChange

    data class Remove(val entryId: Long) : PlanChange
}

private data class SyncPresentation(
    val status: SyncStatus,
    val userRefresh: Boolean,
    val waitingMessage: String?,
    val refreshAsked: Boolean,
    val notice: SyncNotice?,
)

private data class PlanPresentation(val plan: TonightPlan, val shopping: ShoppingHint?)

/**
 * Reads every dashboard section from Room first. Home refresh queues the existing full background
 * worker and is deliberately independent from the state flow, so a disconnected server never hides
 * recipes that are already cached.
 */
@HiltViewModel
class HomeViewModel
@Inject
constructor(
    private val recipeRepository: RecipeRepository,
    private val recipeHistoryRepository: RecipeHistoryRepository,
    settingsRepository: SettingsRepository,
    private val syncScheduler: SyncScheduler,
    private val syncStatusRepository: SyncStatusRepository,
    networkMonitor: NetworkMonitor,
    private val mealPlanRepository: MealPlanRepository,
    shoppingListRepository: ShoppingListRepository,
    unsentChangesRepository: UnsentChangesRepository,
    timelineRepository: RecipeTimelineRepository,
    private val json: Json,
) : ViewModel() {

    private val userRefreshRequested = MutableStateFlow(false)

    /** Stays set after a refresh, so its result is still told once it is over. */
    private val refreshAsked = MutableStateFlow(false)

    private val _planMessage = MutableStateFlow<PlanMessage?>(null)
    val planMessage: StateFlow<PlanMessage?> = _planMessage.asStateFlow()

    private val _isPlanning = MutableStateFlow(false)
    val isPlanning: StateFlow<Boolean> = _isPlanning.asStateFlow()
    private var refreshJob: Job? = null

    private val favoriteRecipes = recipeRepository.observeFavoriteRecipes()

    /** Mealie reports the last cooking in the timeline, not with the recipe any more. */
    private val recipes: Flow<List<RecipeSummaryEntity>> =
        combine(
                recipeRepository.observeRecipes(),
                timelineRepository.observeRecent().map(::lastCooked).distinctUntilChanged(),
            ) { recipes, cooked ->
                recipes.map { recipe ->
                    cooked[recipe.id]?.let { recipe.copy(lastMade = it.toString()) } ?: recipe
                }
            }
            .flowOn(Dispatchers.Default)

    private val recipeSections =
        combine(recipes, recipeHistoryRepository.recipeIds) { recipes, historyIds ->
            recipes to recipesForHistory(historyIds, recipes)
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    private val shoppingItems: Flow<List<ShoppingListItemEntity>> =
        shoppingListRepository
            .observeLists()
            .map { lists -> lists.map { it.id } }
            .distinctUntilChanged()
            .flatMapLatest { ids ->
                if (ids.isEmpty()) flowOf(emptyList())
                else
                    combine(ids.map(shoppingListRepository::observeItems)) { lists ->
                        lists.flatMap { it }
                    }
            }

    private val syncPresentation =
        combine(
            syncStatusRepository.status,
            combine(userRefreshRequested, refreshAsked, ::Pair),
            refreshWaitingMessages(
                isWaiting = syncStatusRepository.isRefreshWaiting,
                network = networkMonitor.state,
                syncError = settingsRepository.lastSyncError,
            ),
            unsentChangesRepository.observe(),
            shoppingItems,
        ) { status, (userRefresh, asked), waiting, unsent, items ->
            SyncPresentation(
                status = status,
                userRefresh = userRefresh,
                waitingMessage = waiting,
                refreshAsked = asked,
                notice =
                    syncNotice(
                        status = status,
                        refused = items.count { it.syncError != null },
                        unsent = unsent.total,
                        nowMillis = System.currentTimeMillis(),
                    ),
            )
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    private val plan: Flow<TonightPlan> =
        currentDate().flatMapLatest { today ->
            combine(
                mealPlanRepository.observeMealPlan(today, lastPlannedDay(today)),
                recipes,
            ) { entries, recipes ->
                tonightPlan(today, entries, recipes)
            }
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    private val planPresentation: Flow<PlanPresentation> =
        combine(
                plan,
                plan
                    .map { it.dinner?.recipeId }
                    .distinctUntilChanged()
                    .flatMapLatest { id ->
                        if (id == null) flowOf(emptyList())
                        else
                            recipeRepository.observeRecipeDetail(id).map { detail ->
                                detail
                                    ?.let { decodeRecipeDetail(json, it.detailJson) }
                                    ?.recipeIngredient
                                    .orEmpty()
                            }
                    },
                shoppingItems,
            ) { plan, ingredients, items ->
                PlanPresentation(plan, shoppingHint(ingredients, items))
            }
            .flowOn(Dispatchers.Default)

    val uiState: StateFlow<HomeUiState> =
        combine(
                recipeSections,
                favoriteRecipes,
                settingsRepository.credentials,
                syncPresentation,
                planPresentation,
            ) { (recipes, recentlyViewed), favorites, credentials, sync, planned ->
                HomeUiState(
                    recentlyViewedRecipes = recentlyViewed,
                    recentlyAddedRecipes =
                        sortRecipesByDate(recipes, RecipeSummaryEntity::dateAdded),
                    recentlyCookedRecipes =
                        sortRecipesByDate(recipes, RecipeSummaryEntity::lastMade),
                    favoriteRecipes = sortFavoriteRecipes(favorites, MAX_PREVIEW),
                    serverUrl = credentials.serverUrl,
                    refreshState =
                        RefreshState(
                            // The thin line at the top shows an automatic sync. The pull-to-refresh
                            // indicator is reserved for a gesture explicitly initiated by the user.
                            isRefreshing = isHomePullToRefreshActive(sync.status, sync.userRefresh),
                            errorMessage =
                                homeErrorMessage(sync.status, sync.refreshAsked)
                                    ?.takeIf { sync.waitingMessage == null }
                                    ?.let { "$it Showing saved data." },
                        ),
                    syncStatus = sync.status,
                    waitingMessage = sync.waitingMessage,
                    plan = planned.plan,
                    shopping = planned.shopping,
                    syncNotice = sync.notice,
                    allRecipes = recipes.sortedBy { it.name.lowercase() },
                    isLoaded = true,
                )
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), HomeUiState())

    fun refresh() {
        userRefreshRequested.value = true
        refreshAsked.value = true
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            val before = syncStatusRepository.status.first()
            syncScheduler.syncAll()
            awaitSyncEnd(syncStatusRepository.status)
            userRefreshRequested.value = false
            // An automatic sync that was already running did the work, but it may have been stopped
            // (Wi-Fi gone). Ask again then, so that this refresh still gets a result.
            delay(SYNC_RESULT_DELAY_MS)
            if (
                !syncStatusRepository.isRefreshWaiting.first() &&
                    endedWithoutResult(before, syncStatusRepository.status.first())
            ) {
                syncScheduler.syncAll()
            }
        }
    }

    /** Plans [recipe] for [date], in place of [replaced] when that day already has a meal. */
    fun planRecipe(date: LocalDate, recipe: RecipeSummaryEntity, replaced: PlannedMeal?) {
        change(
            PlanChange.Put(
                date = date,
                entryId = replaced?.entry?.id,
                entryType = replaced?.entry?.entryType ?: "dinner",
                recipeId = recipe.id,
                title = "",
                text = "",
                name = recipe.name,
            )
        )
    }

    fun removeMeal(meal: PlannedMeal) = change(PlanChange.Remove(meal.entry.id))

    fun runPlanAction(action: PlanAction) {
        dismissPlanMessage()
        when (action) {
            is PlanAction.Undo -> change(action.change, isUndo = true)
            is PlanAction.Retry -> change(action.change)
        }
    }

    fun dismissPlanMessage() {
        _planMessage.value = null
    }

    /**
     * The meal plan is changed on the server first (see [MealPlanRepository]), so without a
     * connection nothing changes and the message says so.
     */
    private fun change(change: PlanChange, isUndo: Boolean = false) {
        if (_isPlanning.value) return
        viewModelScope.launch {
            _isPlanning.value = true
            _planMessage.value = null
            val undo = undoOf(change)
            val result = apply(change)
            _isPlanning.value = false
            _planMessage.value =
                result.fold(
                    onSuccess = { created ->
                        if (isUndo) null
                        else
                            (undo ?: created?.let(PlanChange::Remove))?.let {
                                PlanMessage(planChangeText(change), PlanAction.Undo(it))
                            }
                    },
                    onFailure = {
                        PlanMessage(
                            "The plan needs a connection to Mealie. Nothing was changed.",
                            PlanAction.Retry(change),
                        )
                    },
                )
        }
    }

    /** Returns the id of a newly created meal. */
    private suspend fun apply(change: PlanChange): Result<Long?> =
        when (change) {
            is PlanChange.Remove -> mealPlanRepository.deleteEntry(change.entryId).map { null }
            is PlanChange.Put ->
                if (change.entryId == null) {
                    mealPlanRepository
                        .createEntry(
                            date = change.date,
                            entryType = change.entryType,
                            title = change.title,
                            text = change.text,
                            recipeId = change.recipeId,
                        )
                        .map { it.id }
                } else {
                    mealPlanRepository
                        .updateEntry(
                            id = change.entryId,
                            date = change.date,
                            entryType = change.entryType,
                            title = change.title,
                            text = change.text,
                            recipeId = change.recipeId,
                        )
                        .map { null }
                }
        }

    /** The way back, read before the change; a new meal is undone by removing it. */
    private fun undoOf(change: PlanChange): PlanChange? {
        val (id, keepId) =
            when (change) {
                is PlanChange.Remove -> change.entryId to false
                is PlanChange.Put -> (change.entryId ?: return null) to true
            }
        val plan = uiState.value.plan
        val meal =
            (listOfNotNull(plan.dinner) + plan.days.flatMap { it.meals }).firstOrNull {
                it.entry.id == id
            } ?: return null
        return PlanChange.Put(
            date = LocalDate.parse(meal.entry.date),
            entryId = id.takeIf { keepId },
            entryType = meal.entry.entryType,
            recipeId = meal.entry.recipeId,
            title = meal.entry.title,
            text = meal.entry.text,
            name = meal.name,
        )
    }

    private companion object {
        const val MAX_PREVIEW = 5
        const val STOP_TIMEOUT_MS = 5_000L
    }
}

internal fun planChangeText(change: PlanChange, today: LocalDate = LocalDate.now()): String =
    when (change) {
        is PlanChange.Remove -> "Taken off the plan"
        is PlanChange.Put ->
            "${change.name} is planned for " +
                if (change.date == today) "tonight" else weekday(change.date)
    }

/** Today, and the next day once midnight has passed. */
private fun currentDate(): Flow<LocalDate> =
    flow {
            while (true) {
                val now = LocalDateTime.now()
                emit(now.toLocalDate())
                val midnight = now.toLocalDate().plusDays(1).atStartOfDay()
                delay(Duration.between(now, midnight).toMillis() + 1_000L)
            }
        }
        .distinctUntilChanged()

/** Lets the outcome of a sync arrive, which is stored apart from its running state. */
private const val SYNC_RESULT_DELAY_MS = 1_000L

/** Hides the short moment between queuing a refresh and its start. */
private const val WAITING_MESSAGE_DELAY_MS = 1_000L

internal fun endedWithoutResult(before: SyncStatus, after: SyncStatus): Boolean =
    after.state != SyncStatusState.SYNCING &&
        after.errorMessage == null &&
        after.lastSyncAt == before.lastSyncAt

/** Tells why a refresh the user asked for is waiting, for as long as it does. */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun refreshWaitingMessages(
    isWaiting: Flow<Boolean>,
    network: Flow<NetworkState>,
    syncError: Flow<String?>,
): Flow<String?> =
    isWaiting
        .distinctUntilChanged()
        .transformLatest { waiting ->
            emit(null)
            if (waiting) {
                delay(WAITING_MESSAGE_DELAY_MS)
                emitAll(combine(network, syncError, ::refreshWaitingMessage))
            }
        }
        .distinctUntilChanged()

/** With a usable connection and a known error, that error says more than the wait for a retry. */
internal fun refreshWaitingMessage(network: NetworkState, syncError: String?): String? =
    when {
        network == NetworkState.OFFLINE -> "You're offline. Waiting for a connection."
        network == NetworkState.ROAMING -> "Waiting until you're no longer roaming."
        syncError != null -> null
        else -> "Waiting for Android to start the sync."
    }

/** How long a requested sync may take to start before the request counts as over. */
private const val SYNC_START_TIMEOUT_MS = 10_000L

/**
 * Returns when the sync the user asked for is over, or did not start (no connection), so that a
 * later automatic sync does not show the pull indicator again.
 */
internal suspend fun awaitSyncEnd(status: Flow<SyncStatus>) {
    withTimeoutOrNull(SYNC_START_TIMEOUT_MS) {
        status.first { it.state == SyncStatusState.SYNCING }
    } ?: return
    status.first { it.state != SyncStatusState.SYNCING }
}

internal const val HOME_RECIPE_PREVIEW_LIMIT = 5

internal fun isHomePullToRefreshActive(status: SyncStatus, userRefreshRequested: Boolean): Boolean =
    userRefreshRequested && status.state == SyncStatusState.SYNCING

fun sortRecipesByDate(
    recipes: List<RecipeSummaryEntity>,
    date: (RecipeSummaryEntity) -> String?,
    limit: Int = HOME_RECIPE_PREVIEW_LIMIT,
): List<RecipeSummaryEntity> =
    recipes
        .sortedWith(
            compareBy<RecipeSummaryEntity> { date(it).isNullOrBlank() }
                .thenByDescending { date(it).orEmpty() }
                .thenBy { it.name.lowercase() }
        )
        .take(limit.coerceAtLeast(0))

fun sortFavoriteRecipes(
    recipes: List<RecipeSummaryEntity>,
    limit: Int = HOME_RECIPE_PREVIEW_LIMIT,
): List<RecipeSummaryEntity> = recipes.sortedBy { it.name.lowercase() }.take(limit.coerceAtLeast(0))

/** Resolves the ordered local history against cached summaries, omitting missing cache entries. */
fun recipesForHistory(
    historyIds: List<String>,
    recipes: List<RecipeSummaryEntity>,
    limit: Int = HOME_RECIPE_PREVIEW_LIMIT,
): List<RecipeSummaryEntity> {
    val recipesById = recipes.associateBy { it.id }
    return historyIds
        .mapNotNull { recipesById[it] }
        .distinctBy { it.id }
        .take(limit.coerceAtLeast(0))
}
