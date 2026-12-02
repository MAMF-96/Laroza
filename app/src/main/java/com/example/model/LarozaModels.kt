package com.example.model

import com.squareup.moshi.JsonClass

data class MediaItem(
    val id: String,
    val title: String,
    val posterUrl: String,
    val pageUrl: String,
    val category: String = "",
    val badge: String = "",
    val year: String = "",
    val isSeries: Boolean = false
)

data class CategoryTab(
    val id: String,
    val label: String,
    val pathOrUrl: String
)

data class HomeFeed(
    val activeDomain: String,
    val featured: List<MediaItem>,
    val latestEpisodes: List<MediaItem>,
    val latestMovies: List<MediaItem>,
    val trending: List<MediaItem>,
    val categories: List<CategoryTab>
)

data class WatchServer(
    val name: String,
    val url: String,
    val referer: String,
    val isDirectStream: Boolean = false
)

data class EpisodeItem(
    val title: String,
    val numberLabel: String,
    val pageUrl: String,
    val posterUrl: String = ""
)

data class MediaDetail(
    val title: String,
    val posterUrl: String,
    val synopsis: String,
    val category: String,
    val tags: List<String>,
    val pageUrl: String,
    val servers: List<WatchServer>,
    val episodes: List<EpisodeItem>
)

sealed class PlayableStream {
    data class DirectMedia(
        val streamUrl: String,
        val referer: String,
        val serverName: String
    ) : PlayableStream()

    data class LockedEmbed(
        val embedUrl: String,
        val referer: String,
        val serverName: String
    ) : PlayableStream()
}

enum class MirrorHealth {
    DISCOVERING,
    LINKED,
    REDIRECTED,
    OFFLINE
}

@JsonClass(generateAdapter = true)
data class MirrorCandidate(
    val baseUrl: String,
    val source: String,
    val latencyMs: Long = -1L,
    val isReachable: Boolean = false,
    val lastCheckedEpochMs: Long = 0L
)

data class DomainSyncState(
    val activeDomain: String = "",
    val health: MirrorHealth = MirrorHealth.DISCOVERING,
    val latencyMs: Long = 0L,
    val discoveryMethod: String = "Initializing…",
    val verifiedMirrors: List<MirrorCandidate> = emptyList(),
    val discoveryLogs: List<String> = emptyList(),
    val lastSyncedEpochMs: Long = 0L
)

@JsonClass(generateAdapter = true)
data class SavedMediaItem(
    val pageUrl: String,
    val title: String,
    val posterUrl: String,
    val category: String,
    val badge: String,
    val savedAtEpochMs: Long
)

@JsonClass(generateAdapter = true)
data class WatchHistoryItem(
    val pageUrl: String,
    val title: String,
    val posterUrl: String,
    val serverName: String,
    val watchedAtEpochMs: Long
)
