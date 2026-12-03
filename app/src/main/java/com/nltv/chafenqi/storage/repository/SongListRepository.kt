package com.nltv.chafenqi.storage.repository

import android.content.Context
import android.util.Log
import androidx.datastore.preferences.core.stringPreferencesKey
import com.nltv.chafenqi.extension.CHUNITHM_GENRE_STRINGS
import com.nltv.chafenqi.extension.CHUNITHM_VERSION_STRINGS
import com.nltv.chafenqi.extension.MAIMAI_GENRE_STRINGS
import com.nltv.chafenqi.extension.MAIMAI_VERSION_STRINGS
import com.nltv.chafenqi.storage.SettingsStore.Companion.settingsStore
import com.nltv.chafenqi.storage.songlist.chunithm.ChunithmMusicEntry
import com.nltv.chafenqi.storage.songlist.maimai.MaimaiGenreEntry
import com.nltv.chafenqi.storage.songlist.maimai.MaimaiMusicEntry
import com.nltv.chafenqi.storage.songlist.maimai.MaimaiVersionEntry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

class SongListRepository(
    private val local: SongListLocalStore,
    private val remote: SongListRemote,
    private val versionStore: SongListVersionStore,
) {
    companion object {
        private const val TAG = "SongListRepository"
    }

    private val json = Json { ignoreUnknownKeys = true }

    // === StateFlows (list form — for filtering/iteration) ===

    private val _maimaiMusicList = MutableStateFlow<List<MaimaiMusicEntry>>(emptyList())
    val maimaiMusicList: StateFlow<List<MaimaiMusicEntry>> = _maimaiMusicList.asStateFlow()

    private val _maimaiGenreList = MutableStateFlow<List<MaimaiGenreEntry>>(emptyList())
    val maimaiGenreList: StateFlow<List<MaimaiGenreEntry>> = _maimaiGenreList.asStateFlow()

    private val _maimaiVersionList = MutableStateFlow<List<MaimaiVersionEntry>>(emptyList())
    val maimaiVersionList: StateFlow<List<MaimaiVersionEntry>> = _maimaiVersionList.asStateFlow()

    private val _chunithmMusicList = MutableStateFlow<List<ChunithmMusicEntry>>(emptyList())
    val chunithmMusicList: StateFlow<List<ChunithmMusicEntry>> = _chunithmMusicList.asStateFlow()

    // === Map indices (O(1) lookup by musicId) ===

    private val _maimaiMusicMap = MutableStateFlow<Map<Int, MaimaiMusicEntry>>(emptyMap())
    val maimaiMusicMap: StateFlow<Map<Int, MaimaiMusicEntry>> = _maimaiMusicMap.asStateFlow()

    private val _chunithmMusicMap = MutableStateFlow<Map<Int, ChunithmMusicEntry>>(emptyMap())
    val chunithmMusicMap: StateFlow<Map<Int, ChunithmMusicEntry>> = _chunithmMusicMap.asStateFlow()

    // === Filter strings (replaces global var in Values.kt) ===

    private val _maimaiGenreStrings = MutableStateFlow<List<String>>(emptyList())
    val maimaiGenreStrings: StateFlow<List<String>> = _maimaiGenreStrings.asStateFlow()

    private val _maimaiVersionStrings = MutableStateFlow<Map<Int, String>>(emptyMap())
    val maimaiVersionStrings: StateFlow<Map<Int, String>> = _maimaiVersionStrings.asStateFlow()

    private val _chunithmGenreStrings = MutableStateFlow<List<String>>(emptyList())
    val chunithmGenreStrings: StateFlow<List<String>> = _chunithmGenreStrings.asStateFlow()

    private val _chunithmVersionStrings = MutableStateFlow<List<String>>(emptyList())
    val chunithmVersionStrings: StateFlow<List<String>> = _chunithmVersionStrings.asStateFlow()

    // === Initialization ===

    fun initFromRoom(scope: CoroutineScope) {
        scope.launch(Dispatchers.IO) {
            // Observe Room Flow → update memory StateFlows
            launch { local.maimaiMusic().collect { applyMaimaiMusic(it) } }
            launch { local.maimaiGenres().collect { _maimaiGenreList.value = it } }
            launch { local.maimaiVersions().collect { _maimaiVersionList.value = it } }
            launch { local.chunithmMusic().collect { applyChunithmMusic(it) } }
        }
    }

    private fun applyMaimaiMusic(list: List<MaimaiMusicEntry>) {
        _maimaiMusicList.value = list
        _maimaiMusicMap.value = list.associateBy { it.musicId }
    }

    private fun applyChunithmMusic(list: List<ChunithmMusicEntry>) {
        _chunithmMusicList.value = list
        _chunithmMusicMap.value = list.associateBy { it.musicId }
    }

    // === Remote fetch + cache ===

    /** DataStore → Room migration on first run, then [refresh]. */
    suspend fun refreshFromServer(shouldValidate: Boolean = true, context: Context) {
        migrateFromDataStoreIfNeeded(context)
        refresh(shouldValidate)
    }

    /**
     * Brings the song lists up to date. Each game is judged on its own:
     * download when [shouldValidate] is false, the local list is empty, or the remote version differs
     * from the stored one. When the remote version cannot be obtained, local data is kept.
     * Only lists that downloaded and parsed successfully (and are non-empty) replace the local ones,
     * and the version is stored only after all lists of that game were written.
     */
    suspend fun refresh(shouldValidate: Boolean = true) {
        ensureLocalLoaded()

        refreshMaimai(shouldValidate)
        refreshChunithm(shouldValidate)

        loadFilterResources()
    }

    private suspend fun ensureLocalLoaded() {
        if (_maimaiMusicList.value.isEmpty()) applyMaimaiMusic(local.maimaiMusic().first())
        if (_maimaiGenreList.value.isEmpty()) _maimaiGenreList.value = local.maimaiGenres().first()
        if (_maimaiVersionList.value.isEmpty()) _maimaiVersionList.value = local.maimaiVersions().first()
        if (_chunithmMusicList.value.isEmpty()) applyChunithmMusic(local.chunithmMusic().first())
    }

    private suspend fun shouldDownload(
        game: SongListGame,
        tag: String,
        shouldValidate: Boolean,
        hasLocalData: Boolean,
    ): Pair<Boolean, String?> {
        if (!shouldValidate) return true to null
        val remoteVersion = remote.resourceVersion(tag)?.takeIf { it.isNotBlank() }
        if (!hasLocalData) return true to remoteVersion
        if (remoteVersion == null) return false to null
        return (remoteVersion != versionStore.get(game)) to remoteVersion
    }

    private suspend fun refreshMaimai(shouldValidate: Boolean) {
        val (download, remoteVersion) = shouldDownload(
            SongListGame.MAIMAI, "maimai_song_list", shouldValidate, _maimaiMusicList.value.isNotEmpty(),
        )
        if (!download) return

        val music = remote.fetchMaimaiMusic().parseList<MaimaiMusicEntry>()
        val genres = remote.fetchMaimaiGenres().parseList<MaimaiGenreEntry>()
        val versions = remote.fetchMaimaiVersions().parseList<MaimaiVersionEntry>()

        music?.let { local.replaceMaimaiMusic(it); applyMaimaiMusic(it) }
        genres?.let { local.replaceMaimaiGenres(it); _maimaiGenreList.value = it }
        versions?.let { local.replaceMaimaiVersions(it); _maimaiVersionList.value = it }

        if (music != null && genres != null && versions != null && remoteVersion != null) {
            versionStore.set(SongListGame.MAIMAI, remoteVersion)
        }
        Log.i(TAG, "Maimai song list refreshed: music=${music?.size}, genre=${genres?.size}, version=${versions?.size}")
    }

    private suspend fun refreshChunithm(shouldValidate: Boolean) {
        val (download, remoteVersion) = shouldDownload(
            SongListGame.CHUNITHM, "chunithm_song_list", shouldValidate, _chunithmMusicList.value.isNotEmpty(),
        )
        if (!download) return

        val music = remote.fetchChunithmMusic().parseList<ChunithmMusicEntry>()
        music?.let { local.replaceChunithmMusic(it); applyChunithmMusic(it) }

        if (music != null && remoteVersion != null) {
            versionStore.set(SongListGame.CHUNITHM, remoteVersion)
        }
        Log.i(TAG, "Chunithm song list refreshed: music=${music?.size}")
    }

    /** Null when the response is missing, unparsable or empty. */
    private inline fun <reified T> String?.parseList(): List<T>? {
        if (this.isNullOrBlank()) return null
        return try {
            json.decodeFromString<List<T>>(this).takeIf { it.isNotEmpty() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Failed to parse song list response: $e")
            null
        }
    }

    // === DataStore → Room migration ===

    private suspend fun migrateFromDataStoreIfNeeded(context: Context) {
        try {
            val store = context.settingsStore
            if (local.maimaiMusic().first().isNotEmpty()) return // Already migrated

            val maiMusicKey = stringPreferencesKey("maimaiMusicList")
            val maiGenreKey = stringPreferencesKey("maimaiGenreList")
            val maiVersionKey = stringPreferencesKey("maimaiVersionList")
            val chuMusicKey = stringPreferencesKey("chunithmMusicList")

            val maiMusicStr = store.data.map { it[maiMusicKey] ?: "" }.first()
            if (maiMusicStr.isNotEmpty()) {
                local.replaceMaimaiMusic(json.decodeFromString(maiMusicStr))
            }

            val maiGenreStr = store.data.map { it[maiGenreKey] ?: "" }.first()
            if (maiGenreStr.isNotEmpty()) {
                local.replaceMaimaiGenres(json.decodeFromString(maiGenreStr))
            }

            val maiVerStr = store.data.map { it[maiVersionKey] ?: "" }.first()
            if (maiVerStr.isNotEmpty()) {
                local.replaceMaimaiVersions(json.decodeFromString(maiVerStr))
            }

            val chuMusicStr = store.data.map { it[chuMusicKey] ?: "" }.first()
            if (chuMusicStr.isNotEmpty()) {
                local.replaceChunithmMusic(json.decodeFromString(chuMusicStr))
            }

            Log.i(TAG, "DataStore → Room migration complete")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "DataStore migration failed, will fetch from server: $e")
        }
    }

    // === Filter resources (populates global extension constants) ===

    private fun loadFilterResources() {
        _maimaiGenreStrings.value = _maimaiGenreList.value.map { it.genre }.distinct()
        _maimaiVersionStrings.value = _maimaiVersionList.value.associate { it.version to it.title }
        _chunithmGenreStrings.value = _chunithmMusicList.value.map { it.genre }.distinct()
        _chunithmVersionStrings.value = _chunithmMusicList.value.map { it.from }.distinct()

        // Backward compat: keep global vars populated
        MAIMAI_GENRE_STRINGS = _maimaiGenreStrings.value
        MAIMAI_VERSION_STRINGS = _maimaiVersionStrings.value
        CHUNITHM_GENRE_STRINGS = _chunithmGenreStrings.value
        CHUNITHM_VERSION_STRINGS = _chunithmVersionStrings.value
        Log.i(TAG, "Filter resources loaded")
    }

    // === O(1) lookup helpers ===

    fun getMaimaiEntry(musicId: Int): MaimaiMusicEntry? =
        _maimaiMusicMap.value[musicId]

    fun getChunithmEntry(musicId: Int): ChunithmMusicEntry? =
        _chunithmMusicMap.value[musicId]

    // === Clear ===

    suspend fun clearAll() {
        local.clearAll()
        versionStore.clear()
        _maimaiMusicList.value = emptyList()
        _maimaiMusicMap.value = emptyMap()
        _maimaiGenreList.value = emptyList()
        _maimaiVersionList.value = emptyList()
        _chunithmMusicList.value = emptyList()
        _chunithmMusicMap.value = emptyMap()
    }
}
