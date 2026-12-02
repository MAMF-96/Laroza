package com.example.data

import android.content.Context
import com.example.model.DomainSyncState
import com.example.model.HomeFeed
import com.example.model.MediaDetail
import com.example.model.MediaItem
import com.example.model.PlayableStream
import com.example.model.SavedMediaItem
import com.example.model.WatchHistoryItem
import com.example.model.WatchServer
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

class LarozaRepository(context: Context) {
    private val preferences = LarozaPreferences(context.applicationContext)
    private val domainResolver = LarozaDomainResolver(preferences)
    private val scraper = LarozaScraper(domainResolver)

    val syncState: StateFlow<DomainSyncState> = domainResolver.syncState
    val savedItemsFlow: Flow<List<SavedMediaItem>> = preferences.savedItemsFlow
    val watchHistoryFlow: Flow<List<WatchHistoryItem>> = preferences.watchHistoryFlow

    suspend fun initializeAndDiscover(): Result<String> {
        domainResolver.initializeFromCache()
        return domainResolver.resolveActiveDomain(forceRediscovery = false)
    }

    suspend fun forceAutoLinkNewDomain(): Result<String> {
        return domainResolver.resolveActiveDomain(forceRediscovery = true)
    }

    suspend fun getHomeFeed(): Result<HomeFeed> = scraper.fetchHomeFeed()

    suspend fun getCategoryItems(pathOrUrl: String, page: Int = 1): Result<List<MediaItem>> =
        scraper.fetchCategory(pathOrUrl, page)

    suspend fun search(query: String): Result<List<MediaItem>> = scraper.search(query)

    suspend fun getDetail(pageUrl: String): Result<MediaDetail> = scraper.fetchDetail(pageUrl)

    suspend fun resolveStream(server: WatchServer): Result<PlayableStream> =
        scraper.resolvePlayableStream(server)

    suspend fun toggleBookmark(item: SavedMediaItem): Boolean = preferences.toggleSaved(item)

    suspend fun recordHistory(item: WatchHistoryItem) = preferences.recordWatchHistory(item)

    suspend fun clearHistory() = preferences.clearHistory()

    /** Path+query key used to match bookmarks across mirror domains. */
    fun bookmarkKey(url: String): String = preferences.normalizePathKey(url)

    fun isAllowedLarozaHost(url: String): Boolean = domainResolver.isAllowedLarozaHost(url)
}
