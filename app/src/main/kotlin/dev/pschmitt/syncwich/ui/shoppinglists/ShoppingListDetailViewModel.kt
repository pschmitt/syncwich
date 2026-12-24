package dev.pschmitt.syncwich.ui.shoppinglists

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.pschmitt.syncwich.data.db.entity.ShoppingListEntity
import dev.pschmitt.syncwich.data.db.entity.ShoppingListItemEntity
import dev.pschmitt.syncwich.data.repository.ShoppingListRepository
import dev.pschmitt.syncwich.sync.SyncScheduler
import dev.pschmitt.syncwich.ui.common.RefreshState
import dev.pschmitt.syncwich.ui.common.refreshErrorMessage
import dev.pschmitt.syncwich.ui.navigation.Route
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** In-screen dialog state for a new item, or for a waiting one when [editedItemId] is set. */
data class ShoppingItemEditorState(
    val isOpen: Boolean = false,
    val editedItemId: String? = null,
    val display: String = "",
    val errorMessage: String? = null,
)

@HiltViewModel
class ShoppingListDetailViewModel
@Inject
constructor(
    private val repository: ShoppingListRepository,
    private val syncScheduler: SyncScheduler,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private val listId: String = savedStateHandle.toRoute<Route.ShoppingListDetail>().listId
    private val _refreshState = MutableStateFlow(RefreshState())
    val refreshState: StateFlow<RefreshState> = _refreshState.asStateFlow()

    private val _itemEditorState = MutableStateFlow(ShoppingItemEditorState())
    val itemEditorState: StateFlow<ShoppingItemEditorState> = _itemEditorState.asStateFlow()

    val list: StateFlow<ShoppingListEntity?> =
        repository
            .observeList(listId)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val items: StateFlow<List<ShoppingListItemEntity>> =
        repository
            .observeItems(listId)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Null until the cache answered. */
    val itemsLoaded: StateFlow<Boolean?> =
        repository
            .observeItemsLoaded(listId)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    init {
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

    fun startAddItem() {
        _itemEditorState.value = ShoppingItemEditorState(isOpen = true)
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
        val text = state.display.trim()
        if (text.isEmpty()) {
            _itemEditorState.update { it.copy(errorMessage = "Enter an item") }
            return
        }
        dismissItemEditor()
        change {
            if (state.editedItemId == null) repository.addItem(listId, text)
            else repository.editWaitingItem(state.editedItemId, text)
        }
    }
}
