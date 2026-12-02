package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.MirrorCandidate
import com.example.model.SavedMediaItem
import com.example.model.WatchHistoryItem
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.larozaDataStore: DataStore<Preferences> by preferencesDataStore(name = "laroza_prefs")

class LarozaPreferences(private val context: Context) {

    private val moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()

    private val mirrorListType = Types.newParameterizedType(List::class.java, MirrorCandidate::class.java)
    private val mirrorListAdapter = moshi.adapter<List<MirrorCandidate>>(mirrorListType)

    private val savedListType = Types.newParameterizedType(List::class.java, SavedMediaItem::class.java)
    private val savedListAdapter = moshi.adapter<List<SavedMediaItem>>(savedListType)

    private val historyListType = Types.newParameterizedType(List::class.java, WatchHistoryItem::class.java)
    private val historyListAdapter = moshi.adapter<List<WatchHistoryItem>>(historyListType)

    private object Keys {
        val ACTIVE_DOMAIN = stringPreferencesKey("active_domain")
        val VERIFIED_MIRRORS = stringPreferencesKey("verified_mirrors")
        val LAST_SYNCED_MS = longPreferencesKey("last_synced_ms")
        val SAVED_ITEMS = stringPreferencesKey("saved_items")
        val WATCH_HISTORY = stringPreferencesKey("watch_history")
    }

    val activeDomainFlow: Flow<String> = context.larozaDataStore.data.map { prefs ->
        prefs[Keys.ACTIVE_DOMAIN].orEmpty()
    }

    val verifiedMirrorsFlow: Flow<List<MirrorCandidate>> = context.larozaDataStore.data.map { prefs ->
        val json = prefs[Keys.VERIFIED_MIRRORS]
        if (json.isNullOrBlank()) emptyList()
        else runCatching { mirrorListAdapter.fromJson(json).orEmpty() }.getOrDefault(emptyList())
    }

    val lastSyncedFlow: Flow<Long> = context.larozaDataStore.data.map { prefs ->
        prefs[Keys.LAST_SYNCED_MS] ?: 0L
    }

    val savedItemsFlow: Flow<List<SavedMediaItem>> = context.larozaDataStore.data.map { prefs ->
        val json = prefs[Keys.SAVED_ITEMS]
        if (json.isNullOrBlank()) emptyList()
        else runCatching { savedListAdapter.fromJson(json).orEmpty() }.getOrDefault(emptyList())
    }

    val watchHistoryFlow: Flow<List<WatchHistoryItem>> = context.larozaDataStore.data.map { prefs ->
        val json = prefs[Keys.WATCH_HISTORY]
        if (json.isNullOrBlank()) emptyList()
        else runCatching { historyListAdapter.fromJson(json).orEmpty() }.getOrDefault(emptyList())
    }

    suspend fun getActiveDomain(): String = activeDomainFlow.first()

    suspend fun getVerifiedMirrors(): List<MirrorCandidate> = verifiedMirrorsFlow.first()

    suspend fun saveDomainResolution(
        activeDomain: String,
        mirrors: List<MirrorCandidate>,
        syncedAtMs: Long
    ) {
        context.larozaDataStore.edit { prefs ->
            prefs[Keys.ACTIVE_DOMAIN] = activeDomain
            prefs[Keys.VERIFIED_MIRRORS] = mirrorListAdapter.toJson(mirrors)
            prefs[Keys.LAST_SYNCED_MS] = syncedAtMs
        }
    }

    suspend fun toggleSaved(item: SavedMediaItem): Boolean {
        var isNowSaved = false
        context.larozaDataStore.edit { prefs ->
            val current = prefs[Keys.SAVED_ITEMS]?.let {
                runCatching { savedListAdapter.fromJson(it).orEmpty() }.getOrDefault(emptyList())
            } ?: emptyList()

            val normalizedTarget = normalizePathKey(item.pageUrl)
            val exists = current.any { normalizePathKey(it.pageUrl) == normalizedTarget }
            val updated = if (exists) {
                isNowSaved = false
                current.filterNot { normalizePathKey(it.pageUrl) == normalizedTarget }
            } else {
                isNowSaved = true
                (listOf(item) + current).take(100)
            }
            prefs[Keys.SAVED_ITEMS] = savedListAdapter.toJson(updated)
        }
        return isNowSaved
    }

    suspend fun recordWatchHistory(item: WatchHistoryItem) {
        context.larozaDataStore.edit { prefs ->
            val current = prefs[Keys.WATCH_HISTORY]?.let {
                runCatching { historyListAdapter.fromJson(it).orEmpty() }.getOrDefault(emptyList())
            } ?: emptyList()
            val key = normalizePathKey(item.pageUrl)
            val updated = (listOf(item) + current.filterNot { normalizePathKey(it.pageUrl) == key }).take(40)
            prefs[Keys.WATCH_HISTORY] = historyListAdapter.toJson(updated)
        }
    }

    suspend fun clearHistory() {
        context.larozaDataStore.edit { prefs ->
            prefs.remove(Keys.WATCH_HISTORY)
        }
    }

    private fun normalizePathKey(url: String): String {
        val uri = runCatching { android.net.Uri.parse(url) }.getOrNull() ?: return url
        val path = uri.path.orEmpty()
        val query = uri.query.orEmpty()
        return if (query.isNotEmpty()) "$path?$query" else path
    }
}
