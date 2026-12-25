package dev.pschmitt.syncwich.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.NewReleases
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material.icons.filled.RestaurantMenu
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import dev.pschmitt.syncwich.data.api.recipeImageUrl
import dev.pschmitt.syncwich.data.db.entity.RecipeSummaryEntity
import dev.pschmitt.syncwich.sync.SyncStatusState
import dev.pschmitt.syncwich.ui.common.IconTextButton
import dev.pschmitt.syncwich.ui.common.RefreshErrorBanner
import dev.pschmitt.syncwich.ui.common.RefreshWaitingBanner
import dev.pschmitt.syncwich.ui.recipes.formatRating
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    onRecipeClick: (RecipeSummaryEntity) -> Unit,
    onRecipesClick: () -> Unit,
    onFavoritesClick: () -> Unit,
    onSettingsClick: () -> Unit,
    modifier: Modifier = Modifier,
    onMealClick: (recipeId: String, slug: String) -> Unit = { _, _ -> },
    onCookClick: (recipeId: String, slug: String) -> Unit = { _, _ -> },
    onShoppingListClick: (listId: String) -> Unit = {},
    onMealPlanClick: () -> Unit = {},
    onSyncNoticeClick: () -> Unit = onSettingsClick,
    viewModel: HomeViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val planMessage by viewModel.planMessage.collectAsStateWithLifecycle()
    val isPlanning by viewModel.isPlanning.collectAsStateWithLifecycle()
    var pickFor by rememberSaveable { mutableStateOf<String?>(null) }

    Box(modifier = modifier.fillMaxSize()) {
        PullToRefreshBox(
            isRefreshing = uiState.refreshState.isRefreshing,
            onRefresh = viewModel::refresh,
            modifier = Modifier.fillMaxSize(),
        ) {
            if (uiState.isLoaded) {
                HomeContent(
                    uiState = uiState,
                    isPlanning = isPlanning,
                    onRecipeClick = onRecipeClick,
                    onRecipesClick = onRecipesClick,
                    onFavoritesClick = onFavoritesClick,
                    onSettingsClick = onSettingsClick,
                    onMealClick = onMealClick,
                    onCookClick = onCookClick,
                    onShoppingListClick = onShoppingListClick,
                    onMealPlanClick = onMealPlanClick,
                    onSyncNoticeClick = onSyncNoticeClick,
                    onPick = { pickFor = it.toString() },
                    onPlanTonight = { viewModel.planRecipe(uiState.plan.today, it, null) },
                    onRefresh = viewModel::refresh,
                )
            }
        }
        planMessage?.let { message ->
            PlanMessageBar(
                message = message,
                onAction = { viewModel.runPlanAction(message.action) },
                onTimeout = viewModel::dismissPlanMessage,
                modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp),
            )
        }
    }

    pickFor?.let(LocalDate::parse)?.let { date ->
        val planned = uiState.plan.dinner?.takeIf { date == uiState.plan.today }
        MealPickerSheet(
            title =
                if (date == uiState.plan.today) "What's for tonight?"
                else "What's for ${weekday(date)}?",
            recipes = uiState.allRecipes,
            serverUrl = uiState.serverUrl,
            today = uiState.plan.today,
            onPick = {
                pickFor = null
                viewModel.planRecipe(date, it, planned)
            },
            onRemove =
                planned?.let {
                    {
                        pickFor = null
                        viewModel.removeMeal(it)
                    }
                },
            onDismiss = { pickFor = null },
        )
    }
}

/** Home as a function of its state: tonight first, the rest of the week, then the recipe rows. */
@Composable
internal fun HomeContent(
    uiState: HomeUiState,
    isPlanning: Boolean,
    onRecipeClick: (RecipeSummaryEntity) -> Unit,
    onRecipesClick: () -> Unit,
    onFavoritesClick: () -> Unit,
    onSettingsClick: () -> Unit,
    onMealClick: (String, String) -> Unit,
    onCookClick: (String, String) -> Unit,
    onShoppingListClick: (String) -> Unit,
    onMealPlanClick: () -> Unit,
    onSyncNoticeClick: () -> Unit,
    onPick: (LocalDate) -> Unit,
    onPlanTonight: (RecipeSummaryEntity) -> Unit,
    onRefresh: () -> Unit,
) {
    val plan = uiState.plan
    val cookedLately = uiState.recentlyCookedRecipes.filterNot { it.lastMade.isNullOrBlank() }
    val side = Modifier.padding(horizontal = 20.dp)
    val listState = rememberLazyListState()
    val isScrolled by remember { derivedStateOf { listState.canScrollBackward } }
    Box {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().testTag("home-content"),
            contentPadding = PaddingValues(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            item {
                TonightHero(
                    plan = plan,
                    serverUrl = uiState.serverUrl,
                    isSyncing = uiState.syncStatus.state == SyncStatusState.SYNCING,
                    notice = uiState.syncNotice,
                    isPlanning = isPlanning,
                    onMealClick = onMealClick,
                    onCookClick = onCookClick,
                    onPick = { onPick(plan.today) },
                    onSettingsClick = onSettingsClick,
                    onSyncNoticeClick = onSyncNoticeClick,
                )
            }
            uiState.waitingMessage?.let { message -> item { RefreshWaitingBanner(message) } }
            if (uiState.refreshState.errorMessage != null) {
                item {
                    RefreshErrorBanner(
                        errorMessage = uiState.refreshState.errorMessage,
                        onRetry = onRefresh,
                    )
                }
            }
            uiState.shopping?.let { hint ->
                item {
                    ShoppingHintRow(
                        hint = hint,
                        onClick = { onShoppingListClick(hint.listId) },
                        modifier = side,
                    )
                }
            }
            if (uiState.allRecipes.isEmpty() && !uiState.refreshState.isRefreshing) {
                item {
                    Text(
                        if (uiState.syncStatus.lastSyncAt == null) {
                            "Your recipes show up here once they are loaded from Mealie. Pull " +
                                "down to load them now."
                        } else {
                            "There are no recipes in Mealie yet. Add the first one on the " +
                                "Recipes page."
                        },
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = side,
                    )
                }
            }
            if (plan.dinner == null && cookedLately.isNotEmpty()) {
                item {
                    CookedLately(
                        recipes = cookedLately.take(COOKED_LATELY_LIMIT),
                        serverUrl = uiState.serverUrl,
                        today = plan.today,
                        enabled = !isPlanning,
                        onPlan = onPlanTonight,
                        modifier = side,
                    )
                }
            }
            item {
                RestOfTheWeek(
                    plan = plan,
                    enabled = !isPlanning,
                    onMealClick = onMealClick,
                    onPick = onPick,
                    onMealPlanClick = onMealPlanClick,
                    modifier = side,
                )
            }
            if (uiState.recentlyViewedRecipes.isNotEmpty()) {
                item {
                    RecipeSection(
                        title = "Recently viewed",
                        icon = Icons.Filled.History,
                        iconTestTag = "recently-viewed",
                        recipes = uiState.recentlyViewedRecipes,
                        serverUrl = uiState.serverUrl,
                        onRecipeClick = onRecipeClick,
                        onSeeAll = onRecipesClick,
                    )
                }
            }
            if (uiState.recentlyAddedRecipes.isNotEmpty()) {
                item {
                    RecipeSection(
                        title = "Recently added",
                        icon = Icons.Filled.NewReleases,
                        iconTestTag = "recently-added",
                        recipes = uiState.recentlyAddedRecipes,
                        serverUrl = uiState.serverUrl,
                        onRecipeClick = onRecipeClick,
                        onSeeAll = onRecipesClick,
                    )
                }
            }
            if (plan.dinner != null && cookedLately.isNotEmpty()) {
                item {
                    RecipeSection(
                        title = "Cooked lately",
                        icon = Icons.Filled.RestaurantMenu,
                        iconTestTag = "cooked-recently",
                        recipes = cookedLately,
                        serverUrl = uiState.serverUrl,
                        onRecipeClick = onRecipeClick,
                        onSeeAll = onRecipesClick,
                    )
                }
            }
            if (uiState.favoriteRecipes.isNotEmpty()) {
                item {
                    FavoriteSection(
                        recipes = uiState.favoriteRecipes,
                        serverUrl = uiState.serverUrl,
                        onRecipeClick = onRecipeClick,
                        onOpenFavorites = onFavoritesClick,
                    )
                }
            }
        }
        // Keeps the clock readable once text scrolls behind it.
        if (isScrolled) {
            Spacer(
                Modifier.fillMaxWidth()
                    .windowInsetsTopHeight(WindowInsets.statusBars)
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.92f))
            )
        }
    }
}

private const val COOKED_LATELY_LIMIT = 3

@Composable
private fun RecipeSection(
    title: String,
    icon: ImageVector,
    iconTestTag: String,
    recipes: List<RecipeSummaryEntity>,
    serverUrl: String,
    onRecipeClick: (RecipeSummaryEntity) -> Unit,
    onSeeAll: () -> Unit,
) {
    Column {
        HomeSectionHeader(
            title = title,
            icon = icon,
            iconTestTag = iconTestTag,
            actionLabel = "All recipes",
            onAction = onSeeAll,
            modifier = Modifier.padding(horizontal = 20.dp),
        )
        Spacer(Modifier.height(8.dp))
        RecipeRow(
            recipes = recipes,
            serverUrl = serverUrl,
            onRecipeClick = onRecipeClick,
        )
    }
}

@Composable
private fun FavoriteSection(
    recipes: List<RecipeSummaryEntity>,
    serverUrl: String,
    onRecipeClick: (RecipeSummaryEntity) -> Unit,
    onOpenFavorites: () -> Unit,
) {
    Column {
        HomeSectionHeader(
            title = "Favorites",
            icon = Icons.Filled.Favorite,
            iconTestTag = "favorites",
            actionLabel = "All favorites",
            onAction = onOpenFavorites,
            modifier = Modifier.padding(horizontal = 20.dp),
        )
        Spacer(Modifier.height(8.dp))
        RecipeRow(
            recipes = recipes,
            serverUrl = serverUrl,
            onRecipeClick = onRecipeClick,
        )
    }
}

@Composable
internal fun HomeSectionHeader(
    title: String,
    icon: ImageVector,
    iconTestTag: String,
    actionLabel: String,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
    actionIcon: ImageVector = Icons.AutoMirrored.Filled.ArrowForward,
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier.fillMaxWidth()) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(24.dp).testTag("home-section-icon-$iconTestTag"),
        )
        Spacer(Modifier.width(8.dp))
        Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
        IconTextButton(text = actionLabel, icon = actionIcon, onClick = onAction)
    }
}

@Composable
private fun RecipeRow(
    recipes: List<RecipeSummaryEntity>,
    serverUrl: String,
    onRecipeClick: (RecipeSummaryEntity) -> Unit,
) {
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(horizontal = 20.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        items(recipes, key = { it.id }) { recipe ->
            HomeRecipeCard(
                recipe = recipe,
                serverUrl = serverUrl,
                onClick = { onRecipeClick(recipe) },
            )
        }
    }
}

@Composable
internal fun HomeRecipeCard(
    recipe: RecipeSummaryEntity,
    serverUrl: String,
    onClick: () -> Unit,
) {
    Card(
        onClick = onClick,
        modifier =
            Modifier.width(184.dp).height(HOME_RECIPE_CARD_HEIGHT).testTag("home-recipe-card"),
        shape = MaterialTheme.shapes.large,
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier =
                    Modifier.fillMaxWidth()
                        .height(124.dp)
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) {
                val imageUrl = recipeImageUrl(serverUrl, recipe.id, recipe.image)
                if (imageUrl != null) {
                    AsyncImage(
                        model = imageUrl,
                        contentDescription = recipe.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(
                        Icons.Filled.Restaurant,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(40.dp),
                    )
                }
            }
            Column(modifier = Modifier.padding(12.dp)) {
                Text(
                    recipe.name,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                recipe.rating?.let { rating ->
                    Row(
                        modifier = Modifier.padding(top = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            Icons.Filled.Star,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            " ${formatRating(rating)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

internal val HOME_RECIPE_CARD_HEIGHT = 244.dp
