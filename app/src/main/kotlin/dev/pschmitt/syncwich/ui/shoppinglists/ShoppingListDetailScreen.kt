package dev.pschmitt.syncwich.ui.shoppinglists

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.pschmitt.syncwich.data.db.entity.ShoppingListItemEntity
import dev.pschmitt.syncwich.ui.common.EmptyText
import dev.pschmitt.syncwich.ui.common.PlaceholderScreen
import dev.pschmitt.syncwich.ui.common.RefreshErrorBanner
import dev.pschmitt.syncwich.ui.common.emptyText
import dev.pschmitt.syncwich.ui.common.refreshBannerMessage

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShoppingListDetailScreen(
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ShoppingListDetailViewModel = hiltViewModel(),
) {
    val list by viewModel.list.collectAsStateWithLifecycle()
    val items by viewModel.items.collectAsStateWithLifecycle()
    val itemsLoaded by viewModel.itemsLoaded.collectAsStateWithLifecycle()
    val refreshState by viewModel.refreshState.collectAsStateWithLifecycle()
    val itemEditorState by viewModel.itemEditorState.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()

    if (itemEditorState.isOpen) {
        ShoppingItemDialog(
            state = itemEditorState,
            onTextChange = viewModel::onItemTextChange,
            onConfirm = viewModel::confirmItemEditor,
            onDismiss = viewModel::dismissItemEditor,
        )
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(list?.name ?: "Shopping list") },
                navigationIcon = {
                    IconButton(onClick = onBackClick) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                        )
                    }
                },
            )
        },
        floatingActionButton = {
            if (list != null) {
                ExtendedFloatingActionButton(
                    onClick = viewModel::startAddItem,
                    icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                    text = { Text("Add item") },
                    expanded = !listState.canScrollBackward,
                )
            }
        },
    ) { innerPadding ->
        PullToRefreshBox(
            isRefreshing = refreshState.isRefreshing,
            onRefresh = viewModel::refresh,
            modifier = Modifier.fillMaxSize().padding(innerPadding),
        ) {
            if (list == null) {
                PlaceholderScreen(
                    icon = Icons.Filled.ShoppingCart,
                    title =
                        if (refreshState.isRefreshing) "Loading shopping list"
                        else "Shopping list unavailable offline",
                    subtitle =
                        if (refreshState.errorMessage != null) {
                            "This list is not saved on this device yet. Connect to Mealie and try again."
                        } else {
                            "This list hasn't finished syncing yet."
                        },
                    modifier = Modifier.fillMaxSize(),
                    isLoading = refreshState.isRefreshing,
                    onRetry = viewModel::refresh,
                )
            } else if (items.isEmpty()) {
                val text = shoppingItemsEmptyText(itemsLoaded, refreshState.isRefreshing)
                PlaceholderScreen(
                    icon = Icons.Filled.ShoppingCart,
                    title = text.title,
                    subtitle = text.subtitle,
                    modifier = Modifier.fillMaxSize(),
                    isLoading = text.isLoading,
                    onRetry = viewModel::refresh,
                )
            } else {
                LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                    item {
                        RefreshErrorBanner(
                            errorMessage =
                                shoppingItemsBanner(itemsLoaded, refreshState.errorMessage),
                            onRetry = viewModel::refresh,
                        )
                    }
                    items(items, key = { it.id }) { item ->
                        ShoppingListItemRow(
                            item = item,
                            onCheckedChange = { checked -> viewModel.setChecked(item.id, checked) },
                            onRemove = { viewModel.removeItem(item.id) },
                            onEdit = { viewModel.startEditItem(item) },
                            onRetry = { viewModel.retryItem(item.id) },
                        )
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}

internal fun shoppingItemsEmptyText(loaded: Boolean?, isRefreshing: Boolean): EmptyText =
    emptyText(
        loaded = loaded,
        isRefreshing = isRefreshing,
        loading = "Loading shopping list",
        notLoaded =
            EmptyText(
                "This list isn't on this phone yet",
                "Connect to Mealie to load its items. You can already add new ones.",
            ),
        empty = EmptyText("No items yet", "Tap \"Add item\" to add one, or pull to refresh."),
    )

/** Above the items; in a list that was never loaded those are only the ones added here. */
internal fun shoppingItemsBanner(loaded: Boolean?, errorMessage: String?): String? =
    refreshBannerMessage(
        loaded = loaded,
        hasContent = true,
        errorMessage = errorMessage,
        notLoaded = "The rest of this list isn't on this phone yet. Connect to Mealie to load it.",
    )

/**
 * Every action writes to Room before any network request, so the row updates immediately even
 * offline. An item the server does not have yet says so and can still be edited; one it refused
 * shows the reason and can be sent again or discarded.
 */
@Composable
private fun ShoppingListItemRow(
    item: ShoppingListItemEntity,
    onCheckedChange: (Boolean) -> Unit,
    onRemove: () -> Unit,
    onEdit: () -> Unit,
    onRetry: () -> Unit,
) {
    val refused = item.syncError != null
    ListItem(
        headlineContent = {
            Text(
                text = item.display,
                textDecoration = if (item.checked) TextDecoration.LineThrough else null,
                color =
                    if (item.checked) MaterialTheme.colorScheme.onSurfaceVariant
                    else MaterialTheme.colorScheme.onSurface,
            )
        },
        supportingContent =
            shoppingItemSupportingText(item)?.let { text ->
                {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (item.createPending) {
                            Icon(
                                if (refused) Icons.Filled.ErrorOutline else Icons.Filled.Schedule,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                tint =
                                    if (refused) MaterialTheme.colorScheme.error
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(
                            text,
                            color =
                                if (refused) MaterialTheme.colorScheme.error
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
        leadingContent = { Checkbox(checked = item.checked, onCheckedChange = onCheckedChange) },
        trailingContent = {
            Row {
                if (refused) {
                    IconButton(onClick = onRetry) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Send again")
                    }
                }
                if (item.createPending) {
                    IconButton(onClick = onEdit) {
                        Icon(Icons.Filled.Edit, contentDescription = "Edit item")
                    }
                }
                IconButton(onClick = onRemove) {
                    Icon(
                        Icons.Filled.Delete,
                        contentDescription = if (refused) "Discard item" else "Remove item",
                    )
                }
            }
        },
    )
}

/** Mealie's display text already contains the note, so it is only shown when it adds something. */
internal fun shoppingItemSupportingText(item: ShoppingListItemEntity): String? =
    when {
        item.syncError != null -> item.syncError
        item.createPending -> "Waiting to sync"
        else -> item.note?.takeIf { it.isNotBlank() && it !in item.display }
    }

@Composable
private fun ShoppingItemDialog(
    state: ShoppingItemEditorState,
    onTextChange: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (state.editedItemId == null) "Add item" else "Edit item") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = state.display,
                    onValueChange = onTextChange,
                    label = { Text("Item") },
                    singleLine = true,
                    isError = state.errorMessage != null,
                    supportingText = state.errorMessage?.let { { Text(it) } },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(if (state.editedItemId == null) "Add" else "Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}
