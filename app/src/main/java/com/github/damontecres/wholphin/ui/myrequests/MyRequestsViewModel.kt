package com.github.damontecres.wholphin.ui.myrequests

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.damontecres.wholphin.data.model.MyRequestItem
import com.github.damontecres.wholphin.data.model.MyRequestsFilter
import com.github.damontecres.wholphin.data.model.SeerrItemType
import com.github.damontecres.wholphin.services.MyRequestsService
import com.github.damontecres.wholphin.services.NavigationManager
import com.github.damontecres.wholphin.services.SeerrConnectionStatus
import com.github.damontecres.wholphin.services.SeerrNotConfiguredException
import com.github.damontecres.wholphin.services.SeerrServerRepository
import com.github.damontecres.wholphin.ui.launchIO
import com.github.damontecres.wholphin.ui.nav.Destination
import com.github.damontecres.wholphin.util.MyRequestsFetchResult
import com.github.damontecres.wholphin.util.MyRequestsList
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import timber.log.Timber

sealed interface MyRequestsUiState {
    data object Loading : MyRequestsUiState

    /** No Seerr server set up for this user */
    data object NotConfigured : MyRequestsUiState

    /** Seerr is set up but couldn't be reached, or a query failed */
    data class Error(
        val exception: Throwable?,
    ) : MyRequestsUiState

    data class Success(
        val requests: MyRequestsList,
    ) : MyRequestsUiState
}

/**
 * State for one tab (movies or TV shows) of the My requests page
 */
@HiltViewModel(assistedFactory = MyRequestsViewModel.Factory::class)
class MyRequestsViewModel
    @AssistedInject
    constructor(
        @Assisted private val type: SeerrItemType,
        private val myRequestsService: MyRequestsService,
        private val seerrServerRepository: SeerrServerRepository,
        val navigationManager: NavigationManager,
    ) : ViewModel() {
        @AssistedFactory
        interface Factory {
            fun create(type: SeerrItemType): MyRequestsViewModel
        }

        private val _filter = MutableStateFlow(MyRequestsFilter.ALL)
        val filter: StateFlow<MyRequestsFilter> = _filter

        private val _state = MutableStateFlow<MyRequestsUiState>(MyRequestsUiState.Loading)
        val state: StateFlow<MyRequestsUiState> = _state

        private var loadJob: Job? = null

        init {
            // Reload whenever the Seerr connection changes, which also does the initial load
            viewModelScope.launchIO {
                seerrServerRepository.connection
                    .map { it.connection }
                    .distinctUntilChanged { old, new -> old::class == new::class }
                    .collect { refresh() }
            }
        }

        fun setFilter(filter: MyRequestsFilter) {
            if (_filter.value != filter) {
                _filter.value = filter
                refresh()
            }
        }

        /**
         * Load the first page again. If Seerr failed to connect earlier, try to connect first.
         */
        fun refresh() {
            loadJob?.cancel()
            loadJob =
                viewModelScope.launchIO {
                    _state.update { MyRequestsUiState.Loading }
                    try {
                        when (seerrServerRepository.connection.value.connection) {
                            SeerrConnectionStatus.NotConfigured -> {
                                _state.update { MyRequestsUiState.NotConfigured }
                                return@launchIO
                            }

                            is SeerrConnectionStatus.Error -> {
                                // On success the connection flow emits and triggers another refresh
                                if (!seerrServerRepository.reconnect()) {
                                    val error = seerrServerRepository.connection.value.connection
                                    _state.update {
                                        MyRequestsUiState.Error((error as? SeerrConnectionStatus.Error)?.ex)
                                    }
                                }
                                return@launchIO
                            }

                            is SeerrConnectionStatus.Success -> {}
                        }
                        val currentFilter = filter.value
                        val list =
                            MyRequestsList(
                                fetcher = { page, seen ->
                                    myRequestsService
                                        .fetchPage(type, currentFilter, page, seen)
                                        .let { MyRequestsFetchResult(it.items, it.totalPages, it.totalResults) }
                                },
                                scope = viewModelScope,
                            ).init()
                        _state.update { MyRequestsUiState.Success(list) }
                    } catch (ex: CancellationException) {
                        throw ex
                    } catch (ex: SeerrNotConfiguredException) {
                        _state.update { MyRequestsUiState.NotConfigured }
                    } catch (ex: Exception) {
                        Timber.w(ex, "Error fetching my requests")
                        _state.update { MyRequestsUiState.Error(ex) }
                    }
                }
        }

        fun onClick(item: MyRequestItem) {
            navigationManager.navigateTo(item.destination)
        }

        fun onClickPlay(item: MyRequestItem) {
            val itemId = item.jellyfinItemId
            if (item.playable && itemId != null) {
                navigationManager.navigateTo(Destination.Playback(itemId, item.resumeMs))
            } else {
                onClick(item)
            }
        }
    }
