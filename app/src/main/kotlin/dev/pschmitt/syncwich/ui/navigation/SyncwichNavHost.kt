package dev.pschmitt.syncwich.ui.navigation

import android.content.Intent
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import dev.pschmitt.syncwich.ui.cookbooks.CookbookDetailScreen
import dev.pschmitt.syncwich.ui.cookbooks.CookbookEditorScreen
import dev.pschmitt.syncwich.ui.cookbooks.CookbooksScreen
import dev.pschmitt.syncwich.ui.foods.FoodEditorScreen
import dev.pschmitt.syncwich.ui.foods.FoodsScreen
import dev.pschmitt.syncwich.ui.home.HomeScreen
import dev.pschmitt.syncwich.ui.initialsync.InitialSyncScreen
import dev.pschmitt.syncwich.ui.labels.LabelEditorScreen
import dev.pschmitt.syncwich.ui.labels.LabelsScreen
import dev.pschmitt.syncwich.ui.mealplan.MealPlanScreen
import dev.pschmitt.syncwich.ui.onboarding.OnboardingScreen
import dev.pschmitt.syncwich.ui.organizers.CategoriesScreen
import dev.pschmitt.syncwich.ui.organizers.CategoryEditorScreen
import dev.pschmitt.syncwich.ui.organizers.TagEditorScreen
import dev.pschmitt.syncwich.ui.organizers.TagsScreen
import dev.pschmitt.syncwich.ui.organizers.ToolEditorScreen
import dev.pschmitt.syncwich.ui.organizers.ToolsScreen
import dev.pschmitt.syncwich.ui.recipeautomations.RecipeAutomationEditorScreen
import dev.pschmitt.syncwich.ui.recipeautomations.RecipeAutomationsScreen
import dev.pschmitt.syncwich.ui.recipes.CookScreen
import dev.pschmitt.syncwich.ui.recipes.FavoritesScreen
import dev.pschmitt.syncwich.ui.recipes.RecipeDetailScreen
import dev.pschmitt.syncwich.ui.recipes.RecipeEditorScreen
import dev.pschmitt.syncwich.ui.recipes.RecipeTimelineScreen
import dev.pschmitt.syncwich.ui.recipes.RecipesScreen
import dev.pschmitt.syncwich.ui.settings.ConnectionSettingsScreen
import dev.pschmitt.syncwich.ui.settings.DataManagementScreen
import dev.pschmitt.syncwich.ui.settings.LibrariesScreen
import dev.pschmitt.syncwich.ui.settings.SettingsCategory
import dev.pschmitt.syncwich.ui.settings.SettingsCategoryScreen
import dev.pschmitt.syncwich.ui.settings.SettingsScreen
import dev.pschmitt.syncwich.ui.shoppinglists.ShoppingListDetailScreen
import dev.pschmitt.syncwich.ui.shoppinglists.ShoppingListsScreen
import dev.pschmitt.syncwich.ui.units.UnitEditorScreen
import dev.pschmitt.syncwich.ui.units.UnitsScreen

private data class TopLevelNavItem(
    val destination: TopLevelDestination,
    val label: String,
)

internal fun shouldResetHomeStack(destination: TopLevelDestination): Boolean =
    destination == TopLevelDestination.HOME

internal fun shouldNavigateToHome(isAlreadyOnHome: Boolean): Boolean = !isAlreadyOnHome

internal fun shouldNavigateToTopLevel(isAlreadyOnList: Boolean): Boolean = !isAlreadyOnList

internal fun shouldOpenFreshTopLevelRoot(didPopToRoot: Boolean): Boolean = !didPopToRoot

/**
 * Returns to a bottom-navigation destination's root screen instead of restoring a nested child. The
 * root may already be in the active stack (in which case popping is enough) or may have been
 * removed by another top-level navigation action (in which case a fresh root is opened).
 */
internal fun navigateToTopLevelRoot(
    navController: NavHostController,
    destination: TopLevelDestination,
) {
    if (
        shouldOpenFreshTopLevelRoot(
            navController.popBackStack(destination.route, inclusive = false)
        )
    ) {
        navController.navigate(destination.route) { launchSingleTop = true }
    }
}

private val topLevelNavItems =
    listOf(
        TopLevelNavItem(TopLevelDestination.HOME, "Tonight"),
        TopLevelNavItem(TopLevelDestination.RECIPES, "Recipes"),
        TopLevelNavItem(TopLevelDestination.FAVORITES, "Favorites"),
        TopLevelNavItem(TopLevelDestination.MEAL_PLAN, "Meal Plan"),
        TopLevelNavItem(TopLevelDestination.SHOPPING_LISTS, "Shopping"),
        TopLevelNavItem(TopLevelDestination.COOKBOOKS, "Cookbooks"),
        TopLevelNavItem(TopLevelDestination.SETTINGS, "Settings"),
    )

/**
 * The app's main scaffold: a Material 3 bottom navigation bar switching between the five v1
 * top-level destinations, plus a Settings entry point reachable from each screen's own top app bar
 * (see SW-11 - each top-level screen owns its `TopAppBar`, not this outer `Scaffold`).
 *
 * @param startDestination [Route.Onboarding] until a server URL + API token are saved, otherwise
 *   [Route.Home] - see `MainActivity`, which reads `SettingsRepository.isConfigured` for this.
 */
@Composable
fun SyncwichNavHost(
    modifier: Modifier = Modifier,
    startDestination: Route = Route.Home,
    incomingIntent: Intent? = null,
) {
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }
    val navigationBarViewModel: NavigationBarViewModel = hiltViewModel()
    val recipeHistoryViewModel: RecipeHistoryViewModel = hiltViewModel()
    val openRecipe: (String, String) -> Unit = { recipeId, slug ->
        recipeHistoryViewModel.recordOpen(recipeId)
        navController.navigate(Route.RecipeDetail(recipeId, slug))
    }
    val visibleNavBarItemKeys by
        navigationBarViewModel.visibleItemKeys.collectAsStateWithLifecycle()
    val resolvedTopLevelNavItems = visibleNavBarItemKeys.mapNotNull { key ->
        topLevelNavItems.firstOrNull { it.destination.key == key }
    }

    LaunchedEffect(incomingIntent) {
        if (startDestination is Route.Onboarding || startDestination is Route.InitialSync)
            return@LaunchedEffect
        val cooking = parseTimerIntent(incomingIntent)
        if (cooking != null) {
            val entry = navController.currentBackStackEntry
            val isOpen =
                entry?.destination?.hasRoute(Route.Cook::class) == true &&
                    entry.toRoute<Route.Cook>().recipeId == cooking.recipeId
            if (!isOpen) navController.navigate(cooking)
            return@LaunchedEffect
        }
        when (val target = parseMealieIntent(incomingIntent)) {
            is MealieLinkTarget.Recipe ->
                navController.navigate(Route.RecipeDetail(slug = target.slug)) {
                    launchSingleTop = true
                }
            is MealieLinkTarget.Cookbook ->
                navController.navigate(Route.CookbookDetail(slug = target.slug)) {
                    launchSingleTop = true
                }
            null -> {
                val sharedRecipeUrl = parseSharedRecipeUrl(incomingIntent)
                val sharedAssetUri = parseSharedAssetUri(incomingIntent)
                if (sharedRecipeUrl != null) {
                    navController.navigate(Route.RecipeEditor(importUrl = sharedRecipeUrl)) {
                        launchSingleTop = true
                    }
                } else if (sharedAssetUri != null) {
                    navController.navigate(Route.RecipeEditor(sharedAssetUri = sharedAssetUri)) {
                        launchSingleTop = true
                    }
                } else if (
                    incomingIntent?.action == Intent.ACTION_VIEW ||
                        incomingIntent?.action == Intent.ACTION_SEND
                ) {
                    snackbarHostState.showSnackbar(
                        "This isn't a supported Mealie recipe, cookbook, or image."
                    )
                }
            }
        }
    }

    Scaffold(
        modifier = modifier,
        // Each destination owns its content scaffold and applies the status-bar inset alongside
        // its own top app bar. Applying the outer scaffold's default system-bar insets here would
        // offset that whole destination a second time; NavigationBar still contributes its full
        // height (including the navigation-bar inset) to the content padding below.
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            val backStackEntry by navController.currentBackStackEntryAsState()
            val currentDestination = backStackEntry?.destination
            // No bottom nav during onboarding - none of the four tabs are usable yet without a
            // connected server.
            val onOnboarding =
                currentDestination?.hasRoute(Route.Onboarding::class) == true ||
                    currentDestination?.hasRoute(Route.InitialSync::class) == true

            // Cooking takes the whole screen: large targets, and nothing to hit by accident.
            val onCooking = currentDestination?.hasRoute(Route.Cook::class) == true

            if (!onOnboarding && !onCooking) {
                NavigationBar {
                    resolvedTopLevelNavItems.forEach { item ->
                        val selected =
                            currentDestination?.hierarchy?.any {
                                item.destination.routeTypes.any { routeType ->
                                    it.hasRoute(routeType)
                                }
                            } == true
                        NavigationBarItem(
                            selected = selected,
                            onClick = {
                                if (shouldResetHomeStack(item.destination)) {
                                    if (
                                        !shouldNavigateToHome(
                                            currentDestination?.hasRoute(Route.Home::class) == true
                                        )
                                    ) {
                                        return@NavigationBarItem
                                    }
                                    // Home is a reset point: selecting it from a recipe/detail
                                    // stack must never restore stale child content or leave the
                                    // user one back press away from the same page again.
                                    navController.navigate(Route.Home) {
                                        popUpTo(navController.graph.findStartDestination().id) {
                                            saveState = false
                                        }
                                        launchSingleTop = true
                                        restoreState = false
                                    }
                                } else {
                                    if (
                                        !shouldNavigateToTopLevel(
                                            currentDestination?.hasRoute(
                                                item.destination.route::class
                                            ) == true
                                        )
                                    ) {
                                        return@NavigationBarItem
                                    }
                                    navigateToTopLevelRoot(navController, item.destination)
                                }
                            },
                            icon = { Icon(item.destination.icon, contentDescription = item.label) },
                            label = { Text(item.label) },
                        )
                    }
                }
            }
        },
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = startDestination,
            // Consumed, so that no screen adds the space of the navigation bar a second time.
            modifier = Modifier.padding(innerPadding).consumeWindowInsets(innerPadding),
        ) {
            composable<Route.Onboarding> {
                OnboardingScreen(
                    onConnected = {
                        navController.navigate(Route.InitialSync) {
                            popUpTo(Route.Onboarding) { inclusive = true }
                            launchSingleTop = true
                        }
                    }
                )
            }
            composable<Route.InitialSync> {
                InitialSyncScreen(
                    onFinished = {
                        navController.navigate(Route.Home) {
                            popUpTo(Route.InitialSync) { inclusive = true }
                            launchSingleTop = true
                        }
                    },
                    onCancel = {
                        navController.navigate(Route.Home) {
                            popUpTo(Route.InitialSync) { inclusive = true }
                            launchSingleTop = true
                        }
                    },
                )
            }
            composable<Route.Home> {
                HomeScreen(
                    onRecipeClick = { recipe -> openRecipe(recipe.id, recipe.slug) },
                    onRecipesClick = { navController.navigate(Route.Recipes) },
                    onFavoritesClick = { navController.navigate(Route.Favorites) },
                    onSettingsClick = { navController.navigate(Route.Settings) },
                    onMealClick = openRecipe,
                    onCookClick = { recipeId, slug ->
                        recipeHistoryViewModel.recordOpen(recipeId)
                        navController.navigate(Route.Cook(recipeId, slug))
                    },
                    onShoppingListClick = { listId ->
                        navController.navigate(Route.ShoppingListDetail(listId))
                    },
                    onMealPlanClick = { navController.navigate(Route.MealPlan) },
                    onSyncNoticeClick = {
                        navController.navigate(Route.SettingsCategory(SettingsCategory.Sync))
                    },
                )
            }
            composable<Route.Recipes> {
                RecipesScreen(
                    onRecipeClick = { recipe -> openRecipe(recipe.id, recipe.slug) },
                    onCreateClick = { navController.navigate(Route.RecipeEditor()) },
                    onImportUrlClick = { url ->
                        navController.navigate(Route.RecipeEditor(importUrl = url))
                    },
                    onSettingsClick = { navController.navigate(Route.Settings) },
                )
            }
            composable<Route.TagRecipes> { backStackEntry ->
                val route = backStackEntry.toRoute<Route.TagRecipes>()
                RecipesScreen(
                    initialTagId = route.tagId,
                    onRecipeClick = { recipe -> openRecipe(recipe.id, recipe.slug) },
                    onCreateClick = { navController.navigate(Route.RecipeEditor()) },
                    onImportUrlClick = { url ->
                        navController.navigate(Route.RecipeEditor(importUrl = url))
                    },
                    onSettingsClick = { navController.navigate(Route.Settings) },
                )
            }
            composable<Route.CategoryRecipes> { backStackEntry ->
                val route = backStackEntry.toRoute<Route.CategoryRecipes>()
                RecipesScreen(
                    initialCategoryId = route.categoryId,
                    onRecipeClick = { recipe -> openRecipe(recipe.id, recipe.slug) },
                    onCreateClick = { navController.navigate(Route.RecipeEditor()) },
                    onImportUrlClick = { url ->
                        navController.navigate(Route.RecipeEditor(importUrl = url))
                    },
                    onSettingsClick = { navController.navigate(Route.Settings) },
                )
            }
            composable<Route.Favorites> {
                FavoritesScreen(
                    onRecipeClick = { recipe -> openRecipe(recipe.id, recipe.slug) },
                    onSettingsClick = { navController.navigate(Route.Settings) },
                )
            }
            composable<Route.MealPlan> {
                MealPlanScreen(
                    onRecipeClick = { recipeId, slug -> openRecipe(recipeId, slug) },
                    onSettingsClick = { navController.navigate(Route.Settings) },
                )
            }
            composable<Route.ShoppingLists> {
                ShoppingListsScreen(
                    onListClick = { listId ->
                        navController.navigate(Route.ShoppingListDetail(listId))
                    },
                    onSettingsClick = { navController.navigate(Route.Settings) },
                )
            }
            composable<Route.Cookbooks> {
                CookbooksScreen(
                    onCookbookClick = { cookbookId ->
                        navController.navigate(Route.CookbookDetail(cookbookId))
                    },
                    onCreateClick = { navController.navigate(Route.CookbookEditor()) },
                    onSettingsClick = { navController.navigate(Route.Settings) },
                )
            }
            composable<Route.CookbookDetail> {
                CookbookDetailScreen(
                    onRecipeClick = { recipeId, slug -> openRecipe(recipeId, slug) },
                    onEditClick = { cookbookId ->
                        navController.navigate(Route.CookbookEditor(cookbookId))
                    },
                    onDeleted = { navController.popBackStack() },
                    onBack = { navController.popBackStack() },
                )
            }
            composable<Route.CookbookEditor> {
                CookbookEditorScreen(
                    onSaved = { navController.popBackStack() },
                    onBack = { navController.popBackStack() },
                )
            }
            composable<Route.Settings> {
                SettingsScreen(
                    onBack = { navController.popBackStack() },
                    onCategoryClick = { category ->
                        navController.navigate(Route.SettingsCategory(category))
                    },
                    onDataManagementClick = { navController.navigate(Route.DataManagement) },
                )
            }
            composable<Route.DataManagement> {
                DataManagementScreen(
                    onBack = { navController.popBackStack() },
                    onFoodsClick = { navController.navigate(Route.Foods) },
                    onCategoriesClick = { navController.navigate(Route.Categories) },
                    onTagsClick = { navController.navigate(Route.Tags) },
                    onToolsClick = { navController.navigate(Route.Tools) },
                    onUnitsClick = { navController.navigate(Route.Units) },
                    onLabelsClick = { navController.navigate(Route.Labels) },
                    onRecipeActionsClick = { navController.navigate(Route.RecipeAutomations) },
                )
            }
            composable<Route.Foods> {
                FoodsScreen(
                    onBack = { navController.popBackStack() },
                    onFoodClick = { foodId -> navController.navigate(Route.FoodEditor(foodId)) },
                    onCreateClick = { navController.navigate(Route.FoodEditor()) },
                )
            }
            composable<Route.FoodEditor> {
                FoodEditorScreen(
                    onSaved = { navController.popBackStack() },
                    onBack = { navController.popBackStack() },
                )
            }
            composable<Route.Categories> {
                CategoriesScreen(
                    onBack = { navController.popBackStack() },
                    onCategoryClick = { id -> navController.navigate(Route.CategoryEditor(id)) },
                    onCreateClick = { navController.navigate(Route.CategoryEditor()) },
                )
            }
            composable<Route.CategoryEditor> {
                CategoryEditorScreen(
                    onSaved = { navController.popBackStack() },
                    onBack = { navController.popBackStack() },
                )
            }
            composable<Route.Tags> {
                TagsScreen(
                    onBack = { navController.popBackStack() },
                    onTagClick = { id -> navController.navigate(Route.TagEditor(id)) },
                    onCreateClick = { navController.navigate(Route.TagEditor()) },
                )
            }
            composable<Route.TagEditor> {
                TagEditorScreen(
                    onSaved = { navController.popBackStack() },
                    onBack = { navController.popBackStack() },
                )
            }
            composable<Route.Tools> {
                ToolsScreen(
                    onBack = { navController.popBackStack() },
                    onToolClick = { id -> navController.navigate(Route.ToolEditor(id)) },
                    onCreateClick = { navController.navigate(Route.ToolEditor()) },
                )
            }
            composable<Route.ToolEditor> {
                ToolEditorScreen(
                    onSaved = { navController.popBackStack() },
                    onBack = { navController.popBackStack() },
                )
            }
            composable<Route.Units> {
                UnitsScreen(
                    onBack = { navController.popBackStack() },
                    onUnitClick = { id -> navController.navigate(Route.UnitEditor(id)) },
                    onCreateClick = { navController.navigate(Route.UnitEditor()) },
                )
            }
            composable<Route.UnitEditor> {
                UnitEditorScreen(
                    onSaved = { navController.popBackStack() },
                    onBack = { navController.popBackStack() },
                )
            }
            composable<Route.Labels> {
                LabelsScreen(
                    onBack = { navController.popBackStack() },
                    onLabelClick = { id -> navController.navigate(Route.LabelEditor(id)) },
                    onCreateClick = { navController.navigate(Route.LabelEditor()) },
                )
            }
            composable<Route.LabelEditor> {
                LabelEditorScreen(
                    onSaved = { navController.popBackStack() },
                    onBack = { navController.popBackStack() },
                )
            }
            composable<Route.RecipeAutomations> {
                RecipeAutomationsScreen(
                    onBack = { navController.popBackStack() },
                    onAutomationClick = { id ->
                        navController.navigate(Route.RecipeAutomationEditor(id))
                    },
                    onCreateClick = { navController.navigate(Route.RecipeAutomationEditor()) },
                )
            }
            composable<Route.RecipeAutomationEditor> {
                RecipeAutomationEditorScreen(
                    onSaved = { navController.popBackStack() },
                    onBack = { navController.popBackStack() },
                )
            }
            composable<Route.SettingsCategory> { backStackEntry ->
                val route = backStackEntry.toRoute<Route.SettingsCategory>()
                SettingsCategoryScreen(
                    category = route.category,
                    onBack = { navController.popBackStack() },
                    onChangeConnection = { navController.navigate(Route.SettingsConnection) },
                    onShowLibraries = { navController.navigate(Route.Libraries) },
                    onSignedOut = {
                        navController.navigate(Route.Onboarding) { popUpTo(0) { inclusive = true } }
                    },
                )
            }
            composable<Route.Libraries> {
                LibrariesScreen(onBack = { navController.popBackStack() })
            }
            composable<Route.SettingsConnection> {
                ConnectionSettingsScreen(
                    onBack = { navController.popBackStack() },
                    onSaved = { navController.popBackStack() },
                    viewModel = hiltViewModel(),
                )
            }
            composable<Route.RecipeDetail> {
                RecipeDetailScreen(
                    onBack = { navController.popBackStack() },
                    onEditClick = { recipeId, _ ->
                        navController.navigate(Route.RecipeEditor(recipeId))
                    },
                    onOpenTimeline = { recipeId ->
                        navController.navigate(Route.RecipeTimeline(recipeId))
                    },
                    onCookClick = { recipeId, slug, servings ->
                        navController.navigate(Route.Cook(recipeId, slug, servings))
                    },
                    onDeleted = { navController.popBackStack() },
                    onOpenCookbook = { cookbookId ->
                        navController.navigate(Route.CookbookDetail(cookbookId))
                    },
                    onOpenTag = { tagId -> navController.navigate(Route.TagRecipes(tagId)) },
                    onOpenCategory = { categoryId ->
                        navController.navigate(Route.CategoryRecipes(categoryId))
                    },
                    onEditIngredient = { seedName ->
                        navController.navigate(Route.FoodEditor(seedName = seedName))
                    },
                )
            }
            composable<Route.Cook> { CookScreen(onClose = { navController.popBackStack() }) }
            composable<Route.RecipeEditor> {
                RecipeEditorScreen(
                    onSaved = { navController.popBackStack() },
                    onBack = { navController.popBackStack() },
                )
            }
            composable<Route.RecipeTimeline> {
                RecipeTimelineScreen(onBack = { navController.popBackStack() })
            }
            composable<Route.ShoppingListDetail> {
                ShoppingListDetailScreen(onBackClick = { navController.popBackStack() })
            }
        }
    }
}
