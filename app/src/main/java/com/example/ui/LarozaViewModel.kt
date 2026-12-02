package com.example.ui

import android.app.Application
import android.util.Log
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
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

    private val _activeServer = MutableStateFlow<WatchServer?>(null)
    val activeServer: StateFlow<WatchServer?> = _activeServer.asStateFlow()

    // One job per loader: a newer request cancels the older one so stale results never win.
    private var homeJob: Job? = null
    private var categoryJob: Job? = null
    private var searchJob: Job? = null
    private var detailJob: Job? = null
    private var playerJob: Job? = null
    private var autoLinkJob: Job? = null
    private var lastDetailUrl: String? = null

    /** Launch for storage writes: report failures instead of crashing viewModelScope. */
    private fun launchSafely(label: String, block: suspend () -> Unit) = viewModelScope.launch {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "$label failed", e)
        }
    }

    private companion object {
        const val TAG = "LarozaViewModel"
    }

    init {
        bootstrapAndLoadHome()
    }

    fun bootstrapAndLoadHome() {
        homeJob?.cancel()
        homeJob = viewModelScope.launch {
            _homeState.value = UiState.Loading
            val resolved = repository.initializeAndDiscover()
            if (resolved.isFailure) {
                _homeState.value = UiState.Error(
                    resolved.exceptionOrNull()?.message
                        ?: "Could not locate active Laroza domain."
                )
                return@launch
            }
            fetchHome()
        }
    }

    fun loadHomeFeed() {
        homeJob?.cancel()
        homeJob = viewModelScope.launch { fetchHome() }
    }

    private suspend fun fetchHome() {
        _homeState.value = UiState.Loading
        val result = repository.getHomeFeed()
        currentCoroutineContext().ensureActive()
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

    fun selectCategory(tab: CategoryTab) {
        _selectedCategory.value = tab
        categoryJob?.cancel()
        if (tab.id == "all" || tab.pathOrUrl == "/") {
            _categoryItemsState.value = UiState.Success(emptyList())
            return
        }
        categoryJob = viewModelScope.launch {
            _categoryItemsState.value = UiState.Loading
            val res = repository.getCategoryItems(tab.pathOrUrl, page = 1)
            ensureActive()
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
        searchJob?.cancel()
        if (q.isBlank()) {
            _searchState.value = UiState.Success(emptyList())
            return
        }
        searchJob = viewModelScope.launch {
            _searchState.value = UiState.Loading
            val res = repository.search(q)
            ensureActive()
            _searchState.value = res.fold(
                onSuccess = { UiState.Success(it) },
                onFailure = { UiState.Error(it.message ?: "Search failed.") }
            )
        }
    }

    fun loadDetail(pageUrl: String, force: Boolean = false) {
        // Returning from the player (or recomposing) shouldn't refetch the title already shown.
        val current = _detailState.value
        lastDetailUrl = pageUrl
        if (!force && current is UiState.Success && isSamePage(current.data.pageUrl, pageUrl)) return
        detailJob?.cancel()
        detailJob = viewModelScope.launch {
            _detailState.value = UiState.Loading
            val res = repository.getDetail(pageUrl)
            ensureActive()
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
        launchSafely("recordHistory") {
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
        _activeServer.value = server
        playerJob?.cancel()
        playerJob = viewModelScope.launch {
            _playerState.value = UiState.Loading
            val res = repository.resolveStream(server)
            ensureActive()
            _playerState.value = res.fold(
                onSuccess = { UiState.Success(it) },
                onFailure = { UiState.Error(it.message ?: "Could not load stream from ${server.name}") }
            )
        }
    }

    /** Called by the player UI when ExoPlayer or the embed WebView reports a fatal error. */
    fun reportPlaybackError(message: String) {
        _playerState.value = UiState.Error(message)
    }

    fun retryPlayback() {
        _activeServer.value?.let(::selectPlaybackServer)
    }

    fun bookmarkKey(url: String): String = repository.bookmarkKey(url)

    fun isSamePage(a: String, b: String): Boolean = bookmarkKey(a) == bookmarkKey(b)

    fun toggleBookmark(detail: MediaDetail) {
        launchSafely("toggleBookmark") {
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
        launchSafely("clearHistory") {
            repository.clearHistory()
        }
    }

    fun forceAutoLinkDomain() {
        if (autoLinkJob?.isActive == true) return // ignore repeated taps while a scan runs
        autoLinkJob = viewModelScope.launch {
            val res = repository.forceAutoLinkNewDomain()
            if (res.isSuccess) {
                loadHomeFeed()
                // Re-run whatever else was showing an error so it picks up the new domain.
                (_detailState.value as? UiState.Error)?.let { lastDetailUrl?.let { loadDetail(it, force = true) } }
                if (_playerState.value is UiState.Error) retryPlayback()
            } else {
                val msg = res.exceptionOrNull()?.message ?: "Auto-discovery failed."
                if (_homeState.value !is UiState.Success) _homeState.value = UiState.Error(msg)
                if (_detailState.value is UiState.Error) _detailState.value = UiState.Error(msg)
                if (_playerState.value is UiState.Error) _playerState.value = UiState.Error(msg)
            }
        }
    }

    fun isAllowedHost(url: String): Boolean = repository.isAllowedLarozaHost(url)
}
