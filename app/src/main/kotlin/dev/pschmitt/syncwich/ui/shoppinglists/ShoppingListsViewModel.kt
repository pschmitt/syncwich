package dev.pschmitt.syncwich.ui.shoppinglists

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.pschmitt.syncwich.data.db.entity.ShoppingListEntity
import dev.pschmitt.syncwich.data.repository.ShoppingListRepository
import dev.pschmitt.syncwich.ui.common.RefreshState
import dev.pschmitt.syncwich.ui.common.refreshErrorMessage
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@HiltViewModel
class ShoppingListsViewModel @Inject constructor(private val repository: ShoppingListRepository) :
    ViewModel() {

    private val _refreshState = MutableStateFlow(RefreshState())
    val refreshState: StateFlow<RefreshState> = _refreshState.asStateFlow()

    val lists: StateFlow<List<ShoppingListEntity>> =
        repository
            .observeLists()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Null until the cache answered. */
    val listsLoaded: StateFlow<Boolean?> =
        repository
            .observeListsLoaded()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Unticked items by list, only for lists whose items are on this phone. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val openCounts: StateFlow<Map<String, Int>> =
        lists
            .flatMapLatest { lists ->
                if (lists.isEmpty()) flowOf(emptyMap())
                else
                    combine(
                        lists.map { list ->
                            combine(
                                repository.observeItems(list.id),
                                repository.observeItemsLoaded(list.id),
                            ) { items, loaded ->
                                if (loaded) list.id to items.count { !it.checked } else null
                            }
                        }
                    ) { counts ->
                        counts.filterNotNull().toMap()
                    }
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            _refreshState.value = RefreshState(isRefreshing = true)
            _refreshState.value =
                RefreshState(errorMessage = refreshErrorMessage(repository.refreshLists()))
        }
    }
}
