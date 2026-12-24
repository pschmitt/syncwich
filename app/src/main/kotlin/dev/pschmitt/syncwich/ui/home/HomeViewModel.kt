package dev.pschmitt.syncwich.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.pschmitt.syncwich.data.db.entity.RecipeSummaryEntity
import dev.pschmitt.syncwich.data.repository.RecipeHistoryRepository
import dev.pschmitt.syncwich.data.repository.RecipeRepository
import dev.pschmitt.syncwich.data.settings.SettingsRepository
import dev.pschmitt.syncwich.sync.NetworkMonitor
import dev.pschmitt.syncwich.sync.NetworkState
import dev.pschmitt.syncwich.sync.SyncScheduler
import dev.pschmitt.syncwich.sync.SyncStatus
import dev.pschmitt.syncwich.sync.SyncStatusRepository
import dev.pschmitt.syncwich.sync.SyncStatusState
import dev.pschmitt.syncwich.ui.common.RefreshState
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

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
)

private data class SyncPresentation(
    val status: SyncStatus,
    val userRefresh: Boolean,
    val waitingMessage: String?,
)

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
) : ViewModel() {

    private val userRefreshRequested = MutableStateFlow(false)
    private var refreshJob: Job? = null

    private val favoriteRecipes = recipeRepository.observeFavoriteRecipes()

    private val recipeSections =
        combine(recipeRepository.observeRecipes(), recipeHistoryRepository.recipeIds) {
            recipes,
            historyIds ->
            recipes to recipesForHistory(historyIds, recipes)
        }

    private val syncPresentation =
        combine(
            syncStatusRepository.status,
            userRefreshRequested,
            refreshWaitingMessages(
                isWaiting = syncStatusRepository.isRefreshWaiting,
                network = networkMonitor.state,
                syncError = settingsRepository.lastSyncError,
            ),
            ::SyncPresentation,
        )

    val uiState: StateFlow<HomeUiState> =
        combine(
                recipeSections,
                favoriteRecipes,
                settingsRepository.credentials,
                syncPresentation,
            ) { (recipes, recentlyViewed), favorites, credentials, sync ->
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
                            // The Home sync card owns automatic-sync feedback. The pull-to-refresh
                            // indicator is reserved for a gesture explicitly initiated by the user.
                            isRefreshing = isHomePullToRefreshActive(sync.status, sync.userRefresh),
                            errorMessage =
                                sync.status.errorMessage
                                    ?.takeIf { sync.waitingMessage == null }
                                    ?.let { "$it Showing saved data." },
                        ),
                    syncStatus = sync.status,
                    waitingMessage = sync.waitingMessage,
                )
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), HomeUiState())

    fun refresh() {
        userRefreshRequested.value = true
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

    private companion object {
        const val MAX_PREVIEW = 5
        const val STOP_TIMEOUT_MS = 5_000L
    }
}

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
