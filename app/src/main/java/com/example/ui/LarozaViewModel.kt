package com.example.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.LarozaRepository
import com.example.model.CategoryTab
import com.example.model.DomainSyncState
import com.example.model.HomeFeed
import com.example.model.MediaDetail
import com.example.model.MediaItem
import com.example.model.PlayableStream
import com.example.model.SavedMediaItem
import com.example.model.WatchHistoryItem
import com.example.model.WatchServer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed class UiState<out T> {
    data object Loading : UiState<Nothing>()
    data class Success<T>(val data: T) : UiState<T>()
    data class Error(val message: String) : UiState<Nothing>()
}

class LarozaViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = LarozaRepository(application)

    val syncState: StateFlow<DomainSyncState> = repository.syncState

    val savedItems: StateFlow<List<SavedMediaItem>> = repository.savedItemsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val watchHistory: StateFlow<List<WatchHistoryItem>> = repository.watchHistoryFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _homeState = MutableStateFlow<UiState<HomeFeed>>(UiState.Loading)
    val homeState: StateFlow<UiState<HomeFeed>> = _homeState.asStateFlow()

    private val _selectedCategory = MutableStateFlow<CategoryTab?>(null)
    val selectedCategory: StateFlow<CategoryTab?> = _selectedCategory.asStateFlow()

    private val _categoryItemsState = MutableStateFlow<UiState<List<MediaItem>>>(UiState.Success(emptyList()))
    val categoryItemsState: StateFlow<UiState<List<MediaItem>>> = _categoryItemsState.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _searchState = MutableStateFlow<UiState<List<MediaItem>>>(UiState.Success(emptyList()))
    val searchState: StateFlow<UiState<List<MediaItem>>> = _searchState.asStateFlow()

    private val _detailState = MutableStateFlow<UiState<MediaDetail>>(UiState.Loading)
    val detailState: StateFlow<UiState<MediaDetail>> = _detailState.asStateFlow()

    private val _playerState = MutableStateFlow<UiState<PlayableStream>>(UiState.Loading)
    val playerState: StateFlow<UiState<PlayableStream>> = _playerState.asStateFlow()

    private val _activeServers = MutableStateFlow<List<WatchServer>>(emptyList())
    val activeServers: StateFlow<List<WatchServer>> = _activeServers.asStateFlow()

    private val _activePlayerTitle = MutableStateFlow("")
    val activePlayerTitle: StateFlow<String> = _activePlayerTitle.asStateFlow()

    init {
        bootstrapAndLoadHome()
    }

    fun bootstrapAndLoadHome() {
        viewModelScope.launch {
            _homeState.value = UiState.Loading
            val resolved = repository.initializeAndDiscover()
            if (resolved.isFailure) {
                _homeState.value = UiState.Error(
                    resolved.exceptionOrNull()?.message
                        ?: "Could not locate active Laroza domain."
                )
                return@launch
            }
            loadHomeFeed()
        }
    }

    fun loadHomeFeed() {
        viewModelScope.launch {
            _homeState.value = UiState.Loading
            val result = repository.getHomeFeed()
            _homeState.value = result.fold(
                onSuccess = { feed ->
                    if (_selectedCategory.value == null && feed.categories.isNotEmpty()) {
                        _selectedCategory.value = feed.categories.first()
                    }
                    UiState.Success(feed)
                },
                onFailure = { err ->
                    UiState.Error(err.message ?: "Failed to load Laroza catalog.")
                }
            )
        }
    }

    fun selectCategory(tab: CategoryTab) {
        _selectedCategory.value = tab
        if (tab.id == "all" || tab.pathOrUrl == "/") {
            _categoryItemsState.value = UiState.Success(emptyList())
            return
        }
        viewModelScope.launch {
            _categoryItemsState.value = UiState.Loading
            val res = repository.getCategoryItems(tab.pathOrUrl, page = 1)
            _categoryItemsState.value = res.fold(
                onSuccess = { UiState.Success(it) },
                onFailure = { UiState.Error(it.message ?: "Failed to load category.") }
            )
        }
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun runSearch(query: String = _searchQuery.value) {
        val q = query.trim()
        _searchQuery.value = q
        if (q.isBlank()) {
            _searchState.value = UiState.Success(emptyList())
            return
        }
        viewModelScope.launch {
            _searchState.value = UiState.Loading
            val res = repository.search(q)
            _searchState.value = res.fold(
                onSuccess = { UiState.Success(it) },
                onFailure = { UiState.Error(it.message ?: "Search failed.") }
            )
        }
    }

    fun loadDetail(pageUrl: String) {
        viewModelScope.launch {
            _detailState.value = UiState.Loading
            val res = repository.getDetail(pageUrl)
            _detailState.value = res.fold(
                onSuccess = { UiState.Success(it) },
                onFailure = { UiState.Error(it.message ?: "Could not load title details.") }
            )
        }
    }

    fun startPlayback(
        title: String,
        posterUrl: String,
        pageUrl: String,
        servers: List<WatchServer>,
        selectedServer: WatchServer
    ) {
        _activePlayerTitle.value = title
        _activeServers.value = servers
        viewModelScope.launch {
            repository.recordHistory(
                WatchHistoryItem(
                    pageUrl = pageUrl,
                    title = title,
                    posterUrl = posterUrl,
                    serverName = selectedServer.name,
                    watchedAtEpochMs = System.currentTimeMillis()
                )
            )
        }
        selectPlaybackServer(selectedServer)
    }

    fun selectPlaybackServer(server: WatchServer) {
        viewModelScope.launch {
            _playerState.value = UiState.Loading
            val res = repository.resolveStream(server)
            _playerState.value = res.fold(
                onSuccess = { UiState.Success(it) },
                onFailure = { UiState.Error(it.message ?: "Could not load stream from ${server.name}") }
            )
        }
    }

    fun toggleBookmark(detail: MediaDetail) {
        viewModelScope.launch {
            repository.toggleBookmark(
                SavedMediaItem(
                    pageUrl = detail.pageUrl,
                    title = detail.title,
                    posterUrl = detail.posterUrl,
                    category = detail.category,
                    badge = "",
                    savedAtEpochMs = System.currentTimeMillis()
                )
            )
        }
    }

    fun clearHistory() {
        viewModelScope.launch {
            repository.clearHistory()
        }
    }

    fun forceAutoLinkDomain() {
        viewModelScope.launch {
            val res = repository.forceAutoLinkNewDomain()
            if (res.isSuccess) {
                loadHomeFeed()
            }
        }
    }

    fun isAllowedHost(url: String): Boolean = repository.isAllowedLarozaHost(url)
}
