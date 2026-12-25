package dev.pschmitt.syncwich.ui.shoppinglists

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.pschmitt.syncwich.data.db.entity.ShoppingListEntity
import dev.pschmitt.syncwich.data.db.entity.ShoppingListItemEntity
import dev.pschmitt.syncwich.data.repository.ShoppingListRepository
import dev.pschmitt.syncwich.sync.SyncScheduler
import dev.pschmitt.syncwich.ui.common.RefreshState
import dev.pschmitt.syncwich.ui.common.refreshErrorMessage
import dev.pschmitt.syncwich.ui.navigation.Route
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** In-screen dialog state for editing an item that was not sent yet. */
data class ShoppingItemEditorState(
    val isOpen: Boolean = false,
    val editedItemId: String? = null,
    val display: String = "",
    val errorMessage: String? = null,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ShoppingListDetailViewModel
@Inject
constructor(
    private val repository: ShoppingListRepository,
    private val syncScheduler: SyncScheduler,
    private val savedStateHandle: SavedStateHandle,
) : ViewModel() {

    /**
     * The list of [Route.ShoppingListDetail], or the one the Shopping tab opened with [open] when
     * there is only one.
     */
    private val listIds: StateFlow<String> = savedStateHandle.getStateFlow(LIST_ID_KEY, "")
    private val listId: String
        get() = listIds.value

    private val _refreshState = MutableStateFlow(RefreshState())
    val refreshState: StateFlow<RefreshState> = _refreshState.asStateFlow()

    private val _itemEditorState = MutableStateFlow(ShoppingItemEditorState())
    val itemEditorState: StateFlow<ShoppingItemEditorState> = _itemEditorState.asStateFlow()

    val list: StateFlow<ShoppingListEntity?> =
        listIds
            .flatMapLatest(repository::observeList)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val items: StateFlow<List<ShoppingListItemEntity>> =
        listIds
            .flatMapLatest(repository::observeItems)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Null until the cache answered. */
    val itemsLoaded: StateFlow<Boolean?> =
        listIds
            .flatMapLatest(repository::observeItemsLoaded)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val waitingCount: StateFlow<Int> =
        listIds
            .flatMapLatest(repository::observeWaitingCount)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    init {
        if (listId.isNotEmpty()) refresh()
    }

    /** Shows [id] when this screen was not opened for a list of its own. */
    fun open(id: String) {
        if (listId == id) return
        savedStateHandle[LIST_ID_KEY] = id
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            _refreshState.value = RefreshState(isRefreshing = true)
            // What is still waiting stays marked in the list; the refresh reports being offline.
            repository.syncPendingChanges()
            _refreshState.value =
                RefreshState(
                    errorMessage = refreshErrorMessage(repository.refreshListDetail(listId))
                )
        }
    }

    /**
     * Every change is written to Room first, so the list shows it at once, and is then sent as soon
     * as there is a connection.
     */
    private fun change(block: suspend () -> Unit) {
        viewModelScope.launch {
            block()
            syncScheduler.sendShoppingChanges()
        }
    }

    fun setChecked(itemId: String, checked: Boolean) = change {
        repository.setItemChecked(itemId, checked)
    }

    fun removeItem(itemId: String) = change { repository.removeItem(itemId) }

    fun retryItem(itemId: String) = change { repository.retryItem(itemId) }

    /** Adds what was typed; a comma starts another item, as in "milk, 2 onions". */
    fun addItems(input: String) = change {
        newItemTexts(input).forEach { repository.addItem(listId, it) }
    }

    fun startEditItem(item: ShoppingListItemEntity) {
        _itemEditorState.value =
            ShoppingItemEditorState(isOpen = true, editedItemId = item.id, display = item.display)
    }

    fun onItemTextChange(value: String) {
        _itemEditorState.update { it.copy(display = value, errorMessage = null) }
    }

    fun dismissItemEditor() {
        _itemEditorState.value = ShoppingItemEditorState()
    }

    fun confirmItemEditor() {
        val state = _itemEditorState.value
        if (state.editedItemId == null) return
        val text = state.display.trim()
        if (text.isEmpty()) {
            _itemEditorState.update { it.copy(errorMessage = "Enter an item") }
            return
        }
        dismissItemEditor()
        change {
            repository.editWaitingItem(state.editedItemId, text)
        }
    }

    private companion object {
        /** The name of the route's argument, see [Route.ShoppingListDetail.listId]. */
        const val LIST_ID_KEY = "listId"
    }
}

/** Splits at commas, but not inside a number such as "1,5 l milk". */
internal fun newItemTexts(input: String): List<String> =
    input.split(Regex(""",(?!\d)|\n""")).map(String::trim).filter(String::isNotEmpty)
