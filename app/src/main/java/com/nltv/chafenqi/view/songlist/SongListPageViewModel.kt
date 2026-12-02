package com.nltv.chafenqi.view.songlist

import androidx.annotation.MainThread
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateList
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nltv.chafenqi.ChafenqiApplication
import com.nltv.chafenqi.extension.CHUNITHM_GENRE_STRINGS
import com.nltv.chafenqi.extension.CHUNITHM_LEVEL_STRINGS
import com.nltv.chafenqi.extension.CHUNITHM_VERSION_STRINGS
import com.nltv.chafenqi.extension.MAIMAI_GENRE_STRINGS
import com.nltv.chafenqi.extension.MAIMAI_LEVEL_STRINGS
import com.nltv.chafenqi.extension.MAIMAI_VERSION_STRINGS
import com.nltv.chafenqi.extension.toLevelIndex
import com.nltv.chafenqi.storage.songlist.chunithm.ChunithmMusicEntry
import com.nltv.chafenqi.storage.songlist.maimai.MaimaiMusicEntry
import com.nltv.chafenqi.storage.user.CFQUser
import com.nltv.chafenqi.storage.user.FavoriteSongIds
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class SongListUiState(
    val maiMusicList: List<MaimaiMusicEntry> = emptyList(),
    val chuMusicList: List<ChunithmMusicEntry> = emptyList(),
    val maiSearchResult: List<MaimaiMusicEntry> = listOf(),
    val chuSearchResult: List<ChunithmMusicEntry> = listOf()
)

class SongListPageViewModel private constructor(
    private val chunithmSongs: StateFlow<List<ChunithmMusicEntry>>,
    private val maimaiSongs: StateFlow<List<MaimaiMusicEntry>>,
    val user: CFQUser,
    private val filterDispatcher: CoroutineDispatcher
) : ViewModel() {
    constructor() : this(
        ChafenqiApplication.getRepository().chunithmMusicList,
        ChafenqiApplication.getRepository().maimaiMusicList,
        CFQUser.getInstance(),
        Dispatchers.Default
    )

    private val _uiState = MutableStateFlow(SongListUiState())
    val uiState: StateFlow<SongListUiState> = _uiState.asStateFlow()

    val origMaiMusicList get() = maimaiSongs.value
    val origChuMusicList get() = chunithmSongs.value

    private val _searchQuery = MutableStateFlow("")
    val searchQuery = _searchQuery.asStateFlow()
    var isSearchBarActive by mutableStateOf(false)

    var filterFavorite by mutableStateOf(false)
    var filterPlayed by mutableStateOf(false)

    var filterLevel by mutableStateOf(false)
    var filterMaimaiLevelList =
        MutableList(MAIMAI_LEVEL_STRINGS.size) { false }.toMutableStateList()
    var filterChunithmLevelList =
        MutableList(CHUNITHM_LEVEL_STRINGS.size) { false }.toMutableStateList()

    var filterConstant by mutableStateOf(false)
    var filterConstantUpperBound by mutableFloatStateOf(0f)
    var filterConstantLowerBound by mutableFloatStateOf(0f)

    var filterGenre by mutableStateOf(false)
    var filterMaimaiGenreList =
        MutableList(MAIMAI_GENRE_STRINGS.size) { false }.toMutableStateList()
    var filterChunithmGenreList =
        MutableList(CHUNITHM_GENRE_STRINGS.size) { false }.toMutableStateList()

    var filterVersion by mutableStateOf(false)
    var filterMaimaiVersionList =
        MutableList(MAIMAI_VERSION_STRINGS.size) { false }.toMutableStateList()
    var filterChunithmVersionList =
        MutableList(CHUNITHM_VERSION_STRINGS.size) { false }.toMutableStateList()

    var showFilterLevelDialog by mutableStateOf(false)
    var showFilterConstantDialog by mutableStateOf(false)
    var showFilterGenreDialog by mutableStateOf(false)
    var showFilterVersionDialog by mutableStateOf(false)

    private val selection = MutableStateFlow(currentSelection())

    init {
        viewModelScope.launch {
            selection.collectLatest { selected ->
                when (selected.mode) {
                    0 -> observeSongs(
                        selected = selected,
                        songs = chunithmSongs,
                        favorites = user.remoteOptions.chunithmFavorites,
                        filter = { songs, favoriteIds ->
                            selected.filters.chunithm(songs, favoriteIds, selected.chunithmPlayed)
                        },
                        matches = { song, query ->
                            song.title.contains(query, ignoreCase = true) ||
                                song.artist.contains(query, ignoreCase = true)
                        },
                        publish = { filtered, matches ->
                            _uiState.value = _uiState.value.copy(
                                chuMusicList = filtered,
                                chuSearchResult = matches
                            )
                        }
                    )

                    1 -> observeSongs(
                        selected = selected,
                        songs = maimaiSongs,
                        favorites = user.remoteOptions.maimaiFavorites,
                        filter = { songs, favoriteIds ->
                            selected.filters.maimai(songs, favoriteIds, selected.maimaiPlayed)
                        },
                        matches = { song, query ->
                            song.title.contains(query, ignoreCase = true) ||
                                song.basicInfo.artist.contains(query, ignoreCase = true)
                        },
                        publish = { filtered, matches ->
                            _uiState.value = _uiState.value.copy(
                                maiMusicList = filtered,
                                maiSearchResult = matches
                            )
                        }
                    )
                }
            }
        }
    }

    @MainThread
    fun update() {
        selection.value = currentSelection()
    }

    fun onSearchQueryChange(newQuery: String) {
        _searchQuery.value = newQuery
    }

    private fun currentSelection(): SongListSelection {
        val mode = user.mode
        val isChunithm = mode == 0
        return SongListSelection(
            mode = mode,
            favoritesOnly = filterFavorite && !filterPlayed,
            filters = SongListFilters(
                constantRange = (filterConstantLowerBound..filterConstantUpperBound)
                    .takeIf { filterConstant && !it.isEmpty() },
                levels = when {
                    !filterLevel -> emptyList()
                    isChunithm -> filterChunithmLevelList.toList()
                    else -> filterMaimaiLevelList.toList()
                },
                genres = when {
                    !filterGenre -> emptyList()
                    isChunithm -> filterChunithmGenreList.toList()
                    else -> filterMaimaiGenreList.toList()
                },
                versions = when {
                    !filterVersion -> emptyList()
                    isChunithm -> filterChunithmVersionList.toList()
                    else -> filterMaimaiVersionList.toList()
                }
            ),
            chunithmPlayed = user.chunithm.best.takeIf { filterPlayed && isChunithm }
                ?.map { it.associatedMusicEntry },
            maimaiPlayed = user.maimai.best.takeIf { filterPlayed && !isChunithm }
                ?.map { it.associatedMusicEntry }
        )
    }

    private suspend fun <Song> observeSongs(
        selected: SongListSelection,
        songs: StateFlow<List<Song>>,
        favorites: StateFlow<FavoriteSongIds>,
        filter: (List<Song>, Set<Int>?) -> List<Song>,
        matches: (Song, String) -> Boolean,
        publish: (List<Song>, List<Song>) -> Unit
    ) {
        val selectedFavorites = if (selected.favoritesOnly) favorites else flowOf(null)
        var previousSongs: List<Song>? = null
        var previousFavorites: FavoriteSongIds? = null
        var filteredSongs = emptyList<Song>()

        combine(
            songs,
            selectedFavorites,
            searchQuery,
            ::SongListInput
        ).collectLatest { input ->
            if (input.songs !== previousSongs || input.favorites !== previousFavorites) {
                filteredSongs = withContext(filterDispatcher) {
                    filter(input.songs, input.favorites?.ids)
                }
                previousSongs = input.songs
                previousFavorites = input.favorites
            }
            val filtered = filteredSongs
            val searchResults = if (input.query.isEmpty()) {
                emptyList()
            } else {
                withContext(filterDispatcher) {
                    filtered.filter { matches(it, input.query) }
                }
            }

            if (selected === selection.value && selected.mode == user.mode &&
                input.songs === songs.value &&
                (!selected.favoritesOnly || input.favorites === favorites.value) &&
                input.query == searchQuery.value
            ) {
                publish(filtered, searchResults)
            }
        }
    }

    companion object {
        internal fun createForTest(
            chunithmSongs: StateFlow<List<ChunithmMusicEntry>>,
            maimaiSongs: StateFlow<List<MaimaiMusicEntry>>,
            user: CFQUser,
            dispatcher: CoroutineDispatcher
        ) = SongListPageViewModel(chunithmSongs, maimaiSongs, user, dispatcher)
    }
}

private data class SongListSelection(
    val mode: Int,
    val favoritesOnly: Boolean,
    val filters: SongListFilters,
    val chunithmPlayed: List<ChunithmMusicEntry>?,
    val maimaiPlayed: List<MaimaiMusicEntry>?
)

private data class SongListInput<Song>(
    val songs: List<Song>,
    val favorites: FavoriteSongIds?,
    val query: String
)

private data class SongListFilters(
    val constantRange: ClosedFloatingPointRange<Float>?,
    val levels: List<Boolean>,
    val genres: List<Boolean>,
    val versions: List<Boolean>
) {
    fun maimai(
        songs: List<MaimaiMusicEntry>,
        favoriteIds: Set<Int>?,
        played: List<MaimaiMusicEntry>?
    ): List<MaimaiMusicEntry> {
        var result = when {
            played != null -> played.distinct()
            favoriteIds != null -> songs.filter { it.musicId in favoriteIds }
            else -> songs
        }
        if (constantRange != null) {
            result = result.filter {
                for (constant in it.constants) {
                    if (constantRange.contains(constant)) {
                        return@filter true
                    }
                }
                return@filter false
            }
        }
        if (levels.any { it }) {
            result = result.filter {
                for (level in it.level) {
                    val levelIndex = level.toLevelIndex(1)
                    if (levelIndex > 0 && levels.getOrElse(levelIndex) { false }) {
                        return@filter true
                    }
                }
                return@filter false
            }
        }
        if (genres.any { it }) {
            result = result.filter {
                genres.getOrElse(MAIMAI_GENRE_STRINGS.indexOf(it.basicInfo.genre)) { false }
            }
        }
        if (versions.any { it }) {
            result = result.filter {
                val version = MAIMAI_VERSION_STRINGS.keys.last { version ->
                    version <= it.basicInfo.version
                }
                val versionIndex = MAIMAI_VERSION_STRINGS.keys.indexOf(version)
                if (versionIndex < 0) return@filter false
                versions[versionIndex]
            }
        }
        return result
    }

    fun chunithm(
        songs: List<ChunithmMusicEntry>,
        favoriteIds: Set<Int>?,
        played: List<ChunithmMusicEntry>?
    ): List<ChunithmMusicEntry> {
        var result = when {
            played != null -> played.distinct()
            favoriteIds != null -> songs.filter { it.musicId in favoriteIds }
            else -> songs
        }
        if (constantRange != null) {
            result = result.filter {
                for (constant in it.charts.constants) {
                    if (constant > 0.0 && constantRange.contains(constant)) {
                        return@filter true
                    }
                }
                return@filter false
            }
        }
        if (levels.isNotEmpty()) {
            result = result.filter {
                for (level in it.charts.levels) {
                    val levelIndex = level.toLevelIndex(0)
                    if (levelIndex < 0) return@filter false
                    if (level != "0" && levels[levelIndex]) {
                        return@filter true
                    }
                }
                return@filter false
            }
        }
        if (genres.any { it }) {
            result = result.filter {
                genres.getOrElse(CHUNITHM_GENRE_STRINGS.indexOf(it.genre)) { false }
            }
        }
        if (versions.any { it }) {
            result = result.filter {
                val versionIndex = CHUNITHM_VERSION_STRINGS.indexOf(it.from)
                if (versionIndex < 0) return@filter false
                versions[versionIndex]
            }
        }
        return result
    }
}
