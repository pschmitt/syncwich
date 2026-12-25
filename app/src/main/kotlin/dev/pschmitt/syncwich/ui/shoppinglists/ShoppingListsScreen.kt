package dev.pschmitt.syncwich.ui.shoppinglists

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.pschmitt.syncwich.data.db.entity.ShoppingListEntity
import dev.pschmitt.syncwich.ui.common.EmptyText
import dev.pschmitt.syncwich.ui.common.NavigationTitle
import dev.pschmitt.syncwich.ui.common.PlaceholderScreen
import dev.pschmitt.syncwich.ui.common.RefreshErrorBanner
import dev.pschmitt.syncwich.ui.common.emptyText
import dev.pschmitt.syncwich.ui.common.refreshBannerMessage
import dev.pschmitt.syncwich.ui.navigation.TopLevelDestination

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShoppingListsScreen(
    onListClick: (String) -> Unit,
    modifier: Modifier = Modifier,
    onSettingsClick: () -> Unit = {},
    viewModel: ShoppingListsViewModel = hiltViewModel(),
    detailViewModel: ShoppingListDetailViewModel = hiltViewModel(),
) {
    val lists by viewModel.lists.collectAsStateWithLifecycle()
    val listsLoaded by viewModel.listsLoaded.collectAsStateWithLifecycle()
    // With a single list there is nothing to choose, so the tab is that list.
    val onlyList = lists.singleOrNull()
    if (onlyList != null) {
        LaunchedEffect(onlyList.id) { detailViewModel.open(onlyList.id) }
        ShoppingListDetailScreen(
            onBackClick = null,
            modifier = modifier,
            onSettingsClick = onSettingsClick,
            viewModel = detailViewModel,
        )
        return
    }
    val openCounts by viewModel.openCounts.collectAsStateWithLifecycle()
    val refreshState by viewModel.refreshState.collectAsStateWithLifecycle()

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = {
                    NavigationTitle(TopLevelDestination.SHOPPING_LISTS.icon, "Shopping Lists")
                },
                actions = {
                    IconButton(onClick = onSettingsClick) {
                        Icon(Icons.Filled.Settings, contentDescription = "Settings")
                    }
                },
            )
        },
    ) { innerPadding ->
        PullToRefreshBox(
            isRefreshing = refreshState.isRefreshing,
            onRefresh = viewModel::refresh,
            modifier = Modifier.fillMaxSize().padding(innerPadding),
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                RefreshErrorBanner(
                    errorMessage =
                        refreshBannerMessage(
                            loaded = listsLoaded,
                            hasContent = lists.isNotEmpty(),
                            errorMessage = refreshState.errorMessage,
                            notLoaded = LISTS_NOT_LOADED.subtitle,
                        ),
                    onRetry = viewModel::refresh,
                )
                if (lists.isEmpty()) {
                    val text = shoppingListsEmptyText(listsLoaded, refreshState.isRefreshing)
                    PlaceholderScreen(
                        icon = Icons.Filled.ShoppingCart,
                        title = text.title,
                        subtitle = text.subtitle,
                        modifier = Modifier.weight(1f),
                        isLoading = text.isLoading,
                        onRetry = viewModel::refresh,
                    )
                } else {
                    LazyColumn(modifier = Modifier.weight(1f)) {
                        items(lists, key = { it.id }) { list ->
                            ShoppingListRow(
                                list = list,
                                left = openCounts[list.id],
                                onClick = { onListClick(list.id) },
                            )
                            HorizontalDivider()
                        }
                    }
                }
            }
        }
    }
}

private val LISTS_NOT_LOADED =
    EmptyText(
        "Shopping lists aren't on this phone yet",
        "Connect to Mealie to load your shopping lists.",
    )

internal fun shoppingListsEmptyText(loaded: Boolean?, isRefreshing: Boolean): EmptyText =
    emptyText(
        loaded = loaded,
        isRefreshing = isRefreshing,
        loading = "Loading shopping lists",
        notLoaded = LISTS_NOT_LOADED,
        empty =
            EmptyText(
                "No shopping lists yet",
                "Lists you create in Mealie show up here.",
            ),
    )

@Composable
private fun ShoppingListRow(list: ShoppingListEntity, left: Int?, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(list.name, style = MaterialTheme.typography.titleMedium) },
        supportingContent =
            left?.let {
                {
                    Text(
                        when (it) {
                            0 -> "Nothing left"
                            1 -> "1 thing left"
                            else -> "$it things left"
                        }
                    )
                }
            },
        leadingContent = { Icon(Icons.Filled.ShoppingCart, contentDescription = null) },
        trailingContent = {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
        },
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
    )
}
