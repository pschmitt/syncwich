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
import dev.pschmitt.syncwich.ui.navigation.Route
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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

/** [endsAt] in wall-clock time, so the timer is still right after the app was in the background. */
data class CookTimer(val step: Int, val endsAt: Long)

@HiltViewModel
class CookViewModel
@Inject
constructor(
    private val savedStateHandle: SavedStateHandle,
    private val recipeRepository: RecipeRepository,
    private val stepProgressRepository: RecipeStepProgressRepository,
    private val timelineRepository: RecipeTimelineRepository,
    settingsRepository: SettingsRepository,
    private val json: Json,
) : ViewModel() {

    private val route = savedStateHandle.toRoute<Route.Cook>()
    private val step: StateFlow<Int?> = savedStateHandle.getStateFlow(STEP_KEY, null)
    private val isUnavailable = MutableStateFlow(false)

    private val _timer =
        MutableStateFlow(
            savedStateHandle.get<Long>(TIMER_END_KEY)?.let {
                CookTimer(savedStateHandle[TIMER_STEP_KEY] ?: 0, it)
            }
        )
    val timer: StateFlow<CookTimer?> = _timer.asStateFlow()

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
        viewModelScope.launch {
            withContext(NonCancellable) {
                stepProgressRepository.clear(recipeId)
                timelineRepository.recordMadeThis(recipeId)
            }
        }
    }

    fun startTimer(seconds: Int) {
        val timer = CookTimer(step.value ?: 0, System.currentTimeMillis() + seconds * 1_000L)
        savedStateHandle[TIMER_STEP_KEY] = timer.step
        savedStateHandle[TIMER_END_KEY] = timer.endsAt
        _timer.value = timer
    }

    fun stopTimer() {
        savedStateHandle.remove<Long>(TIMER_END_KEY)
        _timer.value = null
    }

    private companion object {
        const val STEP_KEY = "cook_step"
        const val TIMER_STEP_KEY = "cook_timer_step"
        const val TIMER_END_KEY = "cook_timer_end"
    }
}
