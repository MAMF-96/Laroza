package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.MirrorCandidate
import com.example.model.SavedMediaItem
import com.example.model.WatchHistoryItem
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import android.util.Log
import com.squareup.moshi.JsonAdapter
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.larozaDataStore: DataStore<Preferences> by preferencesDataStore(name = "laroza_prefs")

class LarozaPreferences(private val context: Context) {
    private companion object {
        const val TAG = "LarozaPreferences"
    }

    // All persisted models use @JsonClass codegen adapters (KSP); no reflection needed.
    private val moshi = Moshi.Builder().build()

    /** DataStore read errors (IOException) degrade to empty prefs instead of crashing collectors. */
    private val data: Flow<Preferences> = context.larozaDataStore.data.catch { e ->
        if (e is IOException) {
            Log.e(TAG, "DataStore read failed; using empty preferences", e)
            emit(emptyPreferences())
        } else {
            throw e
        }
    }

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

    val activeDomainFlow: Flow<String> = data.map { prefs ->
        prefs[Keys.ACTIVE_DOMAIN].orEmpty()
    }

    val verifiedMirrorsFlow: Flow<List<MirrorCandidate>> = data.map { prefs ->
        decodeForDisplay(prefs[Keys.VERIFIED_MIRRORS], mirrorListAdapter, "verified_mirrors")
    }

    val lastSyncedFlow: Flow<Long> = data.map { prefs ->
        prefs[Keys.LAST_SYNCED_MS] ?: 0L
    }

    val savedItemsFlow: Flow<List<SavedMediaItem>> = data.map { prefs ->
        decodeForDisplay(prefs[Keys.SAVED_ITEMS], savedListAdapter, "saved_items")
    }

    val watchHistoryFlow: Flow<List<WatchHistoryItem>> = data.map { prefs ->
        decodeForDisplay(prefs[Keys.WATCH_HISTORY], historyListAdapter, "watch_history")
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
            // Strict decode: a corrupt list must not be silently replaced by a 1-item list.
            val current = decodeForWrite(prefs[Keys.SAVED_ITEMS], savedListAdapter)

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
            val current = decodeForWrite(prefs[Keys.WATCH_HISTORY], historyListAdapter)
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

    private fun <T> decodeForDisplay(json: String?, adapter: JsonAdapter<List<T>>, label: String): List<T> {
        if (json.isNullOrBlank()) return emptyList()
        return try {
            adapter.fromJson(json).orEmpty()
        } catch (e: Exception) {
            Log.e(TAG, "Stored $label is unreadable", e)
            emptyList()
        }
    }

    /** Throws on corrupt data so the surrounding edit aborts instead of overwriting stored items. */
    private fun <T> decodeForWrite(json: String?, adapter: JsonAdapter<List<T>>): List<T> {
        if (json.isNullOrBlank()) return emptyList()
        return try {
            adapter.fromJson(json).orEmpty()
        } catch (e: Exception) {
            throw IOException("Stored list is corrupt; refusing to overwrite it", e)
        }
    }

    fun normalizePathKey(url: String): String {
        val uri = runCatching { android.net.Uri.parse(url) }.getOrNull() ?: return url
        val path = uri.path.orEmpty()
        val query = uri.query.orEmpty()
        return if (query.isNotEmpty()) "$path?$query" else path
    }
}
