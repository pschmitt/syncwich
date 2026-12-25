package dev.pschmitt.syncwich.ui.recipes

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.pschmitt.syncwich.data.api.dto.RecipeDetailDto
import dev.pschmitt.syncwich.data.repository.RecipeRepository
import dev.pschmitt.syncwich.data.repository.RecipeStepProgressRepository
import dev.pschmitt.syncwich.data.repository.RecipeTimelineRepository
import dev.pschmitt.syncwich.data.settings.SettingsRepository
import dev.pschmitt.syncwich.timer.CookTimer
import dev.pschmitt.syncwich.timer.CookTimers
import dev.pschmitt.syncwich.timer.TimerAlert
import dev.pschmitt.syncwich.ui.navigation.Route
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

data class CookUiState(
    val recipe: RecipeDetailDto? = null,
    val imageIndex: RecipeImageIndex = RecipeImageIndex.EMPTY,
    val factor: Double = 1.0,
    /** Null until it is known where cooking goes on. */
    val step: Int? = null,
    /** Set when neither the phone nor the server could provide the recipe. */
    val isUnavailable: Boolean = false,
)

@HiltViewModel
class CookViewModel
@Inject
constructor(
    private val savedStateHandle: SavedStateHandle,
    private val recipeRepository: RecipeRepository,
    private val stepProgressRepository: RecipeStepProgressRepository,
    private val timelineRepository: RecipeTimelineRepository,
    private val timers: CookTimers,
    settingsRepository: SettingsRepository,
    private val json: Json,
) : ViewModel() {

    private val route = savedStateHandle.toRoute<Route.Cook>()
    private val step: StateFlow<Int?> = savedStateHandle.getStateFlow(STEP_KEY, null)
    private val isUnavailable = MutableStateFlow(false)

    /** The app's one timer, which may belong to another recipe. */
    val timer: StateFlow<CookTimer?> = timers.timer
    val timerAlert: StateFlow<TimerAlert> = timers.alert

    private val recipe: Flow<RecipeDetailDto?> =
        (if (route.recipeId.isBlank()) recipeRepository.observeRecipeDetailBySlug(route.slug)
            else recipeRepository.observeRecipeDetail(route.recipeId))
            .map { it?.detailJson }
            .distinctUntilChanged()
            .map { raw -> raw?.let { decodeRecipeDetail(json, it) } }
            .flowOn(Dispatchers.Default)

    val uiState: StateFlow<CookUiState> =
        combine(recipe, settingsRepository.credentials, step, isUnavailable) {
                recipe,
                credentials,
                step,
                unavailable ->
                CookUiState(
                    recipe = recipe,
                    imageIndex =
                        recipe?.let { recipeImageIndex(credentials.serverUrl, it) }
                            ?: RecipeImageIndex.EMPTY,
                    factor =
                        if (route.servings <= 0f) 1.0
                        else servingsFactor(recipe?.recipeServings, route.servings.toDouble()),
                    step = step,
                    isUnavailable = unavailable && recipe == null,
                )
            }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), CookUiState())

    val completedSteps: StateFlow<Set<Int>> =
        stepProgressRepository
            .observeCompleted(route.recipeId)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    init {
        load()
        viewModelScope.launch {
            val loaded = recipe.filterNotNull().first()
            if (step.value == null) {
                savedStateHandle[STEP_KEY] =
                    firstOpenStep(
                        loaded.recipeInstructions.size,
                        stepProgressRepository.observeCompleted(loaded.id).first(),
                    )
            }
        }
    }

    /** The recipe is normally on the phone already; only a missing one needs the server. */
    fun load() {
        viewModelScope.launch {
            isUnavailable.value = false
            if (recipe.first() == null) {
                recipeRepository.refreshRecipeDetail(route.recipeId, route.slug, true)
                isUnavailable.value = recipe.first() == null
            }
        }
    }

    fun previous() {
        savedStateHandle[STEP_KEY] = ((step.value ?: 0) - 1).coerceAtLeast(0)
    }

    fun next() {
        val current = step.value ?: return
        setStepCompleted(current, true)
        savedStateHandle[STEP_KEY] = current + 1
    }

    fun setStepCompleted(index: Int, completed: Boolean) {
        val recipeId = uiState.value.recipe?.id ?: return
        viewModelScope.launch {
            stepProgressRepository.setCompleted(recipeId, index, completed)
        }
    }

    /**
     * Saved on the phone first, so finishing works offline; the next cooking starts afresh. Goes on
     * after this screen is closed: a cancelled request could be sent a second time later.
     */
    fun finish() {
        val recipeId = uiState.value.recipe?.id ?: return
        // One that still runs goes on: something may be in the oven.
        if (timer.value?.let { it.isRinging && it.recipeId == recipeId } == true) timers.stop()
        viewModelScope.launch {
            withContext(NonCancellable) {
                stepProgressRepository.clear(recipeId)
                timelineRepository.recordMadeThis(recipeId)
            }
        }
    }

    fun startTimer(seconds: Int) {
        val recipe = uiState.value.recipe ?: return
        timers.start(
            CookTimer(
                recipeId = recipe.id,
                slug = recipe.slug,
                recipeName = recipe.name,
                servings = route.servings,
                step = step.value ?: 0,
                endsAt = System.currentTimeMillis() + seconds * 1_000L,
            )
        )
    }

    fun stopTimer() = timers.stop()

    /** The screen counts along, so it is on time even when the alarm is not. */
    fun onTimerOver() {
        timer.value?.let { timers.ring(it.endsAt) }
    }

    /** After a permission may have changed, in a dialog or in the phone's settings. */
    fun refreshTimer() = timers.restore()

    private companion object {
        const val STEP_KEY = "cook_step"
    }
}
