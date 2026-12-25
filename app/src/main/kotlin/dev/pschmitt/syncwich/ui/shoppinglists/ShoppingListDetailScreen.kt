package dev.pschmitt.syncwich.ui.shoppinglists

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.pschmitt.syncwich.data.db.entity.ShoppingListItemEntity
import dev.pschmitt.syncwich.ui.common.EmptyText
import dev.pschmitt.syncwich.ui.common.IconTextButton
import dev.pschmitt.syncwich.ui.common.PlaceholderScreen
import dev.pschmitt.syncwich.ui.common.RefreshErrorBanner
import dev.pschmitt.syncwich.ui.common.StatusPill
import dev.pschmitt.syncwich.ui.common.emptyText
import dev.pschmitt.syncwich.ui.common.refreshBannerMessage
import dev.pschmitt.syncwich.ui.recipes.splitAmount

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShoppingListDetailScreen(
    onBackClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    onSettingsClick: (() -> Unit)? = null,
    viewModel: ShoppingListDetailViewModel = hiltViewModel(),
) {
    val list by viewModel.list.collectAsStateWithLifecycle()
    val items by viewModel.items.collectAsStateWithLifecycle()
    val itemsLoaded by viewModel.itemsLoaded.collectAsStateWithLifecycle()
    val refreshState by viewModel.refreshState.collectAsStateWithLifecycle()
    val itemEditorState by viewModel.itemEditorState.collectAsStateWithLifecycle()
    val waitingCount by viewModel.waitingCount.collectAsStateWithLifecycle()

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
                title = { Text(list?.name ?: "Shopping list", maxLines = 1) },
                navigationIcon = {
                    if (onBackClick != null) {
                        IconButton(onClick = onBackClick) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Back",
                            )
                        }
                    }
                },
                actions = {
                    if (onSettingsClick != null) {
                        IconButton(onClick = onSettingsClick) {
                            Icon(Icons.Filled.Settings, contentDescription = "Settings")
                        }
                    }
                },
            )
        },
        bottomBar = { if (list != null) AddItemField(onAdd = viewModel::addItems) },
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
                ShoppingItems(
                    items = items,
                    waitingCount = waitingCount,
                    banner =
                        shoppingItemsBanner(itemsLoaded, refreshState.errorMessage, waitingCount),
                    onRefresh = viewModel::refresh,
                    onCheckedChange = viewModel::setChecked,
                    onRemove = viewModel::removeItem,
                    onEdit = viewModel::startEditItem,
                    onRetry = viewModel::retryItem,
                )
            }
        }
    }
}

@Composable
internal fun ShoppingItems(
    items: List<ShoppingListItemEntity>,
    waitingCount: Int,
    banner: String?,
    onRefresh: () -> Unit,
    onCheckedChange: (String, Boolean) -> Unit,
    onRemove: (String) -> Unit,
    onEdit: (ShoppingListItemEntity) -> Unit,
    onRetry: (String) -> Unit,
) {
    val listState = rememberLazyListState()
    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(bottom = 16.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item { ShoppingHeadline(items, waitingCount) }
        item { RefreshErrorBanner(errorMessage = banner, onRetry = onRefresh) }
        items(items, key = { it.id }) { item ->
            ShoppingListItemRow(
                item = item,
                onCheckedChange = { onCheckedChange(item.id, it) },
                onRemove = { onRemove(item.id) },
                onEdit = { onEdit(item) },
                onRetry = { onRetry(item.id) },
            )
            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant,
                modifier = Modifier.padding(horizontal = 20.dp),
            )
        }
    }
}

@Composable
private fun ShoppingHeadline(items: List<ShoppingListItemEntity>, waitingCount: Int) {
    val refused = items.count { it.syncError != null }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 12.dp),
    ) {
        Text(
            thingsLeftText(items),
            style = MaterialTheme.typography.displaySmall,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        if (refused > 0) {
            StatusPill(
                text = "$refused to fix",
                icon = Icons.Filled.Warning,
                container = MaterialTheme.colorScheme.error,
                content = MaterialTheme.colorScheme.onError,
            )
        } else if (waitingCount > 0) {
            StatusPill(
                text = "$waitingCount to send",
                icon = Icons.Filled.Schedule,
                container = MaterialTheme.colorScheme.tertiaryContainer,
                content = MaterialTheme.colorScheme.onTertiaryContainer,
            )
        }
    }
}

internal fun thingsLeftText(items: List<ShoppingListItemEntity>): String =
    when (val left = items.count { !it.checked }) {
        0 -> "All done"
        1 -> "1 thing left"
        else -> "$left things left"
    }

/** Always in reach; the field keeps the focus, so several items can be typed in a row. */
@Composable
internal fun AddItemField(onAdd: (String) -> Unit, modifier: Modifier = Modifier) {
    var text by rememberSaveable { mutableStateOf("") }
    val add = {
        if (text.isNotBlank()) {
            onAdd(text)
            text = ""
        }
    }
    TextField(
        value = text,
        onValueChange = { text = it },
        placeholder = { Text("Add milk, 2 onions…") },
        trailingIcon = {
            IconButton(onClick = add, enabled = text.isNotBlank()) {
                Icon(Icons.Filled.Add, contentDescription = "Add item")
            }
        },
        singleLine = true,
        shape = CircleShape,
        keyboardOptions =
            KeyboardOptions(
                capitalization = KeyboardCapitalization.Sentences,
                imeAction = ImeAction.Done,
            ),
        keyboardActions = KeyboardActions(onDone = { add() }),
        colors =
            TextFieldDefaults.colors(
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
            ),
        modifier =
            modifier
                .fillMaxWidth()
                .imePadding()
                .padding(horizontal = 20.dp, vertical = 10.dp)
                .semantics { contentDescription = "New shopping item" },
    )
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
        empty = EmptyText("No items yet", "Type below to add one, or pull to refresh."),
    )

/**
 * Above the items; in a list that was never loaded those are only the ones added here. Being
 * offline is not worth a banner while the headline already says that changes wait.
 */
internal fun shoppingItemsBanner(
    loaded: Boolean?,
    errorMessage: String?,
    waitingCount: Int = 0,
): String? =
    refreshBannerMessage(
        loaded = loaded,
        hasContent = true,
        errorMessage = errorMessage.takeIf { waitingCount == 0 },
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
    val colors = MaterialTheme.colorScheme
    val line = splitAmount(item.display)
    val textColor = if (item.checked) colors.onSurfaceVariant else colors.onSurface
    val strike = if (item.checked) TextDecoration.LineThrough else null
    var menuOpen by remember { mutableStateOf(false) }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier =
            Modifier.fillMaxWidth()
                .toggleable(
                    value = item.checked,
                    role = Role.Checkbox,
                    onValueChange = onCheckedChange,
                )
                .heightIn(min = 58.dp)
                .padding(start = 20.dp, end = 8.dp),
    ) {
        RoundedCheck(item.checked)
        Column(modifier = Modifier.weight(1f).padding(horizontal = 14.dp, vertical = 8.dp)) {
            Text(
                line.name,
                style = MaterialTheme.typography.titleMedium.copy(fontSize = 19.sp),
                textDecoration = strike,
                color = textColor,
            )
            shoppingItemSupportingText(item)?.let { text ->
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val color = if (refused) colors.error else colors.onSurfaceVariant
                    if (item.createPending) {
                        Icon(
                            if (refused) Icons.Filled.ErrorOutline else Icons.Filled.Schedule,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = color,
                        )
                    }
                    Text(text, style = MaterialTheme.typography.bodyMedium, color = color)
                }
            }
        }
        line.amount?.let {
            Text(it, style = MaterialTheme.typography.bodyLarge, color = textColor)
        }
        if (refused) {
            IconButton(onClick = onRetry) {
                Icon(Icons.Filled.Refresh, contentDescription = "Send again")
            }
        }
        Box {
            IconButton(onClick = { menuOpen = true }) {
                Icon(
                    Icons.Filled.MoreVert,
                    contentDescription = "More for ${line.name}",
                    tint = colors.onSurfaceVariant,
                )
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                if (item.createPending) {
                    DropdownMenuItem(
                        text = { Text("Edit item") },
                        leadingIcon = { Icon(Icons.Filled.Edit, contentDescription = null) },
                        onClick = {
                            menuOpen = false
                            onEdit()
                        },
                    )
                }
                DropdownMenuItem(
                    text = { Text(if (refused) "Discard item" else "Remove item") },
                    leadingIcon = { Icon(Icons.Filled.Delete, contentDescription = null) },
                    onClick = {
                        menuOpen = false
                        onRemove()
                    },
                )
            }
        }
    }
}

/** Larger and softer than Material's own checkbox, for a thumb in the shop. */
@Composable
private fun RoundedCheck(checked: Boolean) {
    val colors = MaterialTheme.colorScheme
    Box(
        contentAlignment = Alignment.Center,
        modifier =
            Modifier.size(28.dp)
                .background(if (checked) colors.primary else Color.Transparent, CHECK_SHAPE)
                .border(2.dp, if (checked) colors.primary else colors.outline, CHECK_SHAPE),
    ) {
        if (checked) {
            Icon(
                Icons.Filled.Check,
                contentDescription = null,
                tint = colors.onPrimary,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

private val CHECK_SHAPE = RoundedCornerShape(9.dp)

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
        title = { Text("Edit item") },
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
            IconTextButton("Save", Icons.Filled.Check, onConfirm)
        },
        dismissButton = {
            IconTextButton("Cancel", Icons.Filled.Close, onDismiss)
        },
    )
}
