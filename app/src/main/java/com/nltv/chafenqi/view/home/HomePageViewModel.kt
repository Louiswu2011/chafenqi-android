package com.nltv.chafenqi.view.home

import android.annotation.SuppressLint
import android.content.Context
import android.util.Log
import androidx.annotation.MainThread
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import com.nltv.chafenqi.CFQUserStateViewModel
import com.nltv.chafenqi.cacheStore
import com.nltv.chafenqi.data.rank.ChunithmFirstRank
import com.nltv.chafenqi.data.rank.ChunithmRatingRank
import com.nltv.chafenqi.data.rank.ChunithmTotalPlayedRank
import com.nltv.chafenqi.data.rank.ChunithmTotalScoreRank
import com.nltv.chafenqi.data.rank.LeaderboardRank
import com.nltv.chafenqi.data.rank.MaimaiFirstRank
import com.nltv.chafenqi.data.rank.MaimaiRatingRank
import com.nltv.chafenqi.data.rank.MaimaiTotalPlayedRank
import com.nltv.chafenqi.data.rank.MaimaiTotalScoreRank
import com.nltv.chafenqi.model.team.TeamInfo
import com.nltv.chafenqi.model.user.chunithm.UserChunithmRatingListEntry
import com.nltv.chafenqi.model.user.maimai.UserMaimaiBestScoreEntry
import com.nltv.chafenqi.networking.CFQServer
import com.nltv.chafenqi.networking.CFQTeamServer
import com.nltv.chafenqi.ChafenqiApplication
import com.nltv.chafenqi.storage.user.CFQUser
import com.nltv.chafenqi.storage.user.ChunithmRecentLineup
import com.nltv.chafenqi.storage.user.MaimaiRecentLineup
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.format
import kotlinx.datetime.format.char
import kotlinx.datetime.toLocalDateTime
import java.util.Locale
import kotlin.coroutines.coroutineContext
import kotlin.math.ceil
import kotlin.time.ExperimentalTime

data class HomePageUiState(
    val mode: Int = 0,

    val nickname: String = "",
    val rating: String = "",
    val playCount: String = "",
    val canNavigateToRecentList: Boolean = true,
    val canNavigateToRatingList: Boolean = true,
    val canOpenMaimaiInfo: Boolean = false,
    val canOpenChunithmInfo: Boolean = false,
    val shouldShowRatingBar: Boolean = true,

    val nameplateUpdateTime: String = "",

    val maiRecentLineup: List<MaimaiRecentLineup> = listOf(),
    val maiPastRating: String = "",
    val maiNewRating: String = "",
    val maiIndicatorsCount: Int = 0,
    val maiPastIndicatorsCount: Int = 0,
    val maiNewIndicatorsCount: Int = 0,
    val maiPastRatingList: List<UserMaimaiBestScoreEntry> = listOf(),
    val maiNewRatingList: List<UserMaimaiBestScoreEntry> = listOf(),
    val maiCurrentSelectedRatingEntry: UserMaimaiBestScoreEntry = UserMaimaiBestScoreEntry(),
    val maiCurrentSelectedRatingEntryType: String = "",
    val maiCurrentSelectedRatingEntryRank: Int = -1,

    val chuRecentLineup: List<ChunithmRecentLineup> = listOf(),
    val chuMaxRating: String = "",
    val chuBestRating: String = "",
    val chuNewRating: String = "",
    val chuIndicatorsCount: Int = 0,
    val chuPastIndicatorsCount: Int = 0,
    val chuNewIndicatorsCount: Int = 0,
    val chuBestRatingList: List<UserChunithmRatingListEntry> = listOf(),
    val chuNewRatingList: List<UserChunithmRatingListEntry> = listOf(),
    val chuCurrentSelectedRatingEntry: UserChunithmRatingListEntry = UserChunithmRatingListEntry(),
    val chuCurrentSelectedRatingEntryType: String = "",
    val chuCurrentSelectedRatingEntryRank: Int = -1,

    val currentSelectedIndicatorIndex: Int = -1,
    val indicatorHeights: MutableList<Dp> = mutableListOf(),

    val isLoadingLeaderboardBar: Boolean = true,
    val maiLeaderboardRank: MutableList<LeaderboardRank?> = mutableListOf(null, null, null, null),
    val chuLeaderboardRank: MutableList<LeaderboardRank?> = mutableListOf(null, null, null, null),

    val isLogEmpty: Boolean = true,
    val logLastPlayedTime: String = "",
    val logLastPlayedCount: String = "",
    val logLastPlayedDuration: String = "",
    val logLastPlayedAverageScore: String = "",

    val currentTeamId: Int? = null,
    val team: TeamInfo? = null,
)

class HomePageViewModel private constructor(
    val user: CFQUser,
    private val fetchCurrentTeam: suspend (token: String, mode: Int) -> Int?,
    private val fetchTeamInfo: suspend (token: String, mode: Int, teamId: Int) -> TeamInfo?,
) : ViewModel() {
    constructor() : this(
        user = CFQUser.getInstance(),
        fetchCurrentTeam = CFQTeamServer::fetchCurrentTeam,
        fetchTeamInfo = CFQTeamServer::fetchTeamInfo,
    )

    companion object {
        internal fun createForTest(
            user: CFQUser = CFQUser.getInstance(),
            fetchCurrentTeam: suspend (token: String, mode: Int) -> Int? = CFQTeamServer::fetchCurrentTeam,
            fetchTeamInfo: suspend (token: String, mode: Int, teamId: Int) -> TeamInfo? = CFQTeamServer::fetchTeamInfo,
        ) = HomePageViewModel(user, fetchCurrentTeam, fetchTeamInfo)
    }

    private val tag = "HomePageViewModel"

    private val _uiState = MutableStateFlow(HomePageUiState())
    val uiState: StateFlow<HomePageUiState> = _uiState.asStateFlow()

    private var previousIndex = -1
    private var refreshJob: Job? = null
    private var teamLoadGeneration: Long = 0L
    private var teamLoadJob: Job? = null
    internal val currentTeamLoadJob: Job?
        get() = teamLoadJob

    var isLoaded: Boolean = false

    @MainThread
    fun onHomeEnter(defaultGame: Int) {
        if (!isLoaded) {
            user.mode = defaultGame
            isLoaded = true
        }
        update()
    }

    @MainThread
    fun update() {
        syncLocalUiState()
        loadTeamForCurrentState()
    }

    private fun syncLocalUiState() {
        _uiState.update { currentState ->
            val modeChanged = currentState.mode != user.mode
            val preservedTeamId = if (modeChanged) null else currentState.currentTeamId
            val preservedTeam = if (modeChanged) null else currentState.team

            when (user.mode) {
                1 -> {
                    val maiIndicatorsCount = user.maimai.aux.pastBest.size + user.maimai.aux.newBest.size
                    currentState.copy(
                        mode = 1,
                        nickname = user.maimai.info.lastOrNull()?.nickname ?: "",
                        rating = user.maimai.info.lastOrNull()?.rating.toString(),
                        playCount = user.maimai.info.lastOrNull()?.playCount.toString(),
                        canNavigateToRecentList = user.maimai.recent.isNotEmpty(),
                        canNavigateToRatingList = user.maimai.aux.pastBest.isNotEmpty() && user.maimai.aux.newBest.isNotEmpty(),
                        nameplateUpdateTime = user.maimai.aux.updateTime,
                        maiRecentLineup = user.maimai.aux.recommendList.take(3),
                        maiPastRating = user.maimai.aux.pastRating.toString(),
                        maiNewRating = user.maimai.aux.newRating.toString(),
                        maiIndicatorsCount = maiIndicatorsCount,
                        maiPastIndicatorsCount = user.maimai.aux.pastBest.size,
                        maiNewIndicatorsCount = user.maimai.aux.newBest.size,
                        maiPastRatingList = user.maimai.aux.pastBest,
                        maiNewRatingList = user.maimai.aux.newBest,
                        indicatorHeights = MutableList(maiIndicatorsCount) { 20.dp },
                        maiCurrentSelectedRatingEntry = if (user.maimai.aux.pastBest.isNotEmpty()) user.maimai.aux.pastBest.first() else UserMaimaiBestScoreEntry(),
                        maiCurrentSelectedRatingEntryType = "旧曲",
                        maiCurrentSelectedRatingEntryRank = 1,
                        currentSelectedIndicatorIndex = 0,
                        canOpenMaimaiInfo = user.isPremium && !user.maimai.isExtraEmpty,
                        shouldShowRatingBar = user.maimai.aux.newBest.isNotEmpty() || user.maimai.aux.pastBest.isNotEmpty(),
                        currentTeamId = preservedTeamId,
                        team = preservedTeam,
                    )
                }

                0 -> {
                    val chuIndicatorsCount = user.chunithm.aux.bestList.size + user.chunithm.aux.newList.size
                    currentState.copy(
                        mode = 0,
                        nickname = user.chunithm.info.lastOrNull()?.nickname ?: "",
                        rating = String.format(Locale.getDefault(), "%.2f", user.chunithm.info.lastOrNull()?.rating),
                        playCount = user.chunithm.info.lastOrNull()?.playCount.toString(),
                        nameplateUpdateTime = user.chunithm.aux.updateTime,
                        canNavigateToRecentList = user.chunithm.recent.isNotEmpty(),
                        canNavigateToRatingList = !user.chunithm.rating.isEmpty,
                        chuRecentLineup = user.chunithm.aux.recommendList.take(3),
                        chuMaxRating = "",
                        chuBestRating = String.format(Locale.getDefault(), "%.2f", user.chunithm.aux.bestRating),
                        chuNewRating = String.format(Locale.getDefault(), "%.2f", user.chunithm.aux.newRating),
                        chuIndicatorsCount = chuIndicatorsCount,
                        chuBestRatingList = user.chunithm.aux.bestList,
                        chuNewRatingList = user.chunithm.aux.newList,
                        indicatorHeights = MutableList(chuIndicatorsCount) { 20.dp },
                        chuCurrentSelectedRatingEntry = if (user.chunithm.aux.bestList.isNotEmpty()) user.chunithm.aux.bestList.first() else UserChunithmRatingListEntry(),
                        chuCurrentSelectedRatingEntryType = "旧曲",
                        chuCurrentSelectedRatingEntryRank = 1,
                        currentSelectedIndicatorIndex = 0,
                        canOpenChunithmInfo = user.isPremium && !user.chunithm.isExtraEmpty,
                        shouldShowRatingBar = user.chunithm.aux.bestList.isNotEmpty() || user.chunithm.aux.newList.isNotEmpty(),
                        currentTeamId = preservedTeamId,
                        team = preservedTeam,
                    )
                }

                else -> currentState
            }
        }
    }

    private fun loadTeamForCurrentState() {
        val requestMode = user.mode
        val requestToken = user.token
        val generation = ++teamLoadGeneration

        teamLoadJob?.cancel()
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val self = coroutineContext[Job]
            try {
                val teamId = fetchCurrentTeam(requestToken, requestMode)
                ensureActive()
                if (!isCurrentTeamRequest(generation, requestMode, requestToken)) return@launch

                val teamInfo = if (teamId != null) {
                    fetchTeamInfo(requestToken, requestMode, teamId)
                } else {
                    null
                }
                ensureActive()
                if (!isCurrentTeamRequest(generation, requestMode, requestToken)) return@launch

                _uiState.update { currentState ->
                    if (currentState.mode != requestMode) {
                        currentState
                    } else {
                        currentState.copy(
                            currentTeamId = teamId,
                            team = teamInfo,
                        )
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.e(tag, "Failed to load team info for mode $requestMode.", error)
            } finally {
                if (teamLoadJob === self) {
                    teamLoadJob = null
                }
            }
        }
        teamLoadJob = job
        job.start()
    }

    private fun isCurrentTeamRequest(
        generation: Long,
        requestMode: Int,
        requestToken: String,
    ): Boolean = generation == teamLoadGeneration && user.mode == requestMode && user.token == requestToken

    @MainThread
    fun switchGame() {
        switchGame(1 - user.mode)
    }

    @MainThread
    fun switchGame(game: Int) {
        // Log.i(tag, "Switching game mode from ${user.mode} to ${1 - user.mode}...")
        user.mode = game
        update()
    }

    fun navigateToRecentList(navController: NavController) {
        if (!_uiState.value.canNavigateToRecentList) return

        navController.navigate(HomeNavItem.Home.route + "/recent")
    }

    fun navigateToRecentLog(navController: NavController, item: MaimaiRecentLineup) {
        val index = user.maimai.recent.indexOf(item.entry)
        if (!_uiState.value.canNavigateToRecentList || index < 0) return

        navController.navigate(HomeNavItem.Home.route + "/recent/maimai/$index")
    }

    fun navigateToRecentLog(navController: NavController, item: ChunithmRecentLineup) {
        val index = user.chunithm.recent.indexOf(item.entry)
        if (!_uiState.value.canNavigateToRecentList || index < 0) return

        navController.navigate(HomeNavItem.Home.route + "/recent/chunithm/$index")
    }

    fun updateRatingIndicators(touchPoint: Offset, maxWidth: Dp, density: Density) {
        with(density) {
            val indicatorCount =
                if (user.mode == 1) _uiState.value.maiIndicatorsCount else _uiState.value.chuIndicatorsCount
            
            if (indicatorCount <= 0) return

            val x = touchPoint.x.toDp()

            val gridWidth = maxWidth / (indicatorCount * 2 - 1)
            val position = minOf(maxOf(ceil(x / gridWidth / 2).toInt() - 1, 0), indicatorCount - 1)

            val maiPastSize = user.maimai.aux.pastBest.size
            val maiPastLastIndex = user.maimai.aux.pastBest.lastIndex
            val maiPosition = if (position > maiPastLastIndex) position - maiPastSize else position

            val chuPastSize = user.chunithm.aux.bestList.size
            val chuPastLastIndex = user.chunithm.aux.bestList.lastIndex
            val chuPosition = if (position > chuPastLastIndex) position - chuPastSize else position

            if (position != previousIndex) {
                if (user.mode == 1) {
                    _uiState.update { currentValue ->
                        currentValue.copy(
                            currentSelectedIndicatorIndex = position,
                            maiCurrentSelectedRatingEntry = if (position > maiPastLastIndex) user.maimai.aux.newBest[maiPosition] else user.maimai.aux.pastBest[maiPosition],
                            maiCurrentSelectedRatingEntryType = if (position > maiPastLastIndex) "新曲" else "旧曲",
                            maiCurrentSelectedRatingEntryRank = (if (position > maiPastLastIndex) position - maiPastSize else position) + 1
                        )
                    }
                } else if (user.mode == 0) {
                    _uiState.update { currentValue ->
                        currentValue.copy(
                            currentSelectedIndicatorIndex = position,
                            chuCurrentSelectedRatingEntry = if (position > chuPastLastIndex) user.chunithm.aux.newList[chuPosition] else user.chunithm.aux.bestList[chuPosition],
                            chuCurrentSelectedRatingEntryType = if (position > chuPastLastIndex) "新曲" else "旧曲",
                            chuCurrentSelectedRatingEntryRank = (if (position > chuPastLastIndex) position - chuPastSize else position) + 1
                        )
                    }
                }
                previousIndex = position
            }
        }
    }

    fun resetRatingIndicators() {
        _uiState.update { currentValue ->
            currentValue.copy(
                indicatorHeights = MutableList(currentValue.indicatorHeights.size) { 10.dp }
            )
        }
    }

    fun getIndicatorHeight(
        index: Int,
        currentPosition: Int,
        density: Density,
        isTouching: Boolean
    ): Float {
        return with(density) {
            if (isTouching) {
                when (currentPosition) {
                    index -> 22.dp.toPx()
                    index - 1, index + 1 -> 16.dp.toPx()
                    index - 2, index + 2 -> 12.dp.toPx()
                    else -> 10.dp.toPx()
                }
            } else {
                10.dp.toPx()
            }
        }
    }

    @MainThread
    fun refreshUserData(userState: CFQUserStateViewModel, context: Context) {
        refreshUserData(
            setRefreshing = { userState.isRefreshing = it },
            loadMaimai = { userState.loadMaimaiData(context) },
            loadChunithm = { userState.loadChunithmData(context) },
            onSuccess = {
                update()
                Log.i(tag, "Refresh completed.")
            },
            onFailure = { error -> Log.e(tag, "Failed to refresh user data.", error) }
        )
    }

    @MainThread
    internal fun refreshUserData(
        setRefreshing: (Boolean) -> Unit,
        loadMaimai: suspend () -> Unit,
        loadChunithm: suspend () -> Unit,
        onSuccess: () -> Unit,
        onFailure: (Exception) -> Unit
    ) {
        if (refreshJob?.isCompleted == false) return

        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            try {
                setRefreshing(true)
                loadMaimai()
                loadChunithm()
                ensureActive()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                onFailure(error)
                return@launch
            } finally {
                setRefreshing(false)
                refreshJob = null
            }
            onSuccess()
        }
        refreshJob = job
        job.start()
    }

    suspend fun saveCredentialsToCache(context: Context): Boolean {
        val store = context.cacheStore
        val tokenKey = stringPreferencesKey("cachedToken")
        val usernameKey = stringPreferencesKey("cachedUsername")

        return try {
            store.edit {
                it[tokenKey] = user.token
                it[usernameKey] = user.username
            }
            true
        } catch (e: Exception) {
            Log.e(tag, "Failed to save credentials to cache.")
            false
        }
    }

    fun navigateToMusicEntry(bestEntry: UserMaimaiBestScoreEntry, navController: NavController) {
        if (ChafenqiApplication.getRepository().maimaiMusicList.value.isEmpty()) return

        val maiMusicEntryIndex =
            ChafenqiApplication.getRepository().maimaiMusicList.value.indexOf(bestEntry.associatedMusicEntry)
        if (maiMusicEntryIndex < 0) return

        navController.navigate(HomeNavItem.SongList.route + "/maimai/$maiMusicEntryIndex")
    }

    fun navigateToMusicEntry(ratingEntry: UserChunithmRatingListEntry, navController: NavController) {
        if (ChafenqiApplication.getRepository().chunithmMusicList.value.isEmpty()) return

        val chuMusicEntryIndex =
            ChafenqiApplication.getRepository().chunithmMusicList.value.indexOf(ratingEntry.associatedMusicEntry)
        if (chuMusicEntryIndex < 0) return

        navController.navigate(HomeNavItem.SongList.route + "/chunithm/$chuMusicEntryIndex")
    }

    fun fetchLeaderboardRanks() {
        when (user.mode) {
            0 -> {
                if (!_uiState.value.chuLeaderboardRank.all { it != null }) {
                    // Load
                    _uiState.update { currentValue ->
                        currentValue.copy(isLoadingLeaderboardBar = true)
                    }
                    viewModelScope.launch {
                        val ratingRank =
                            CFQServer.apiFetchUserLeaderboardRank<ChunithmRatingRank>(user.token)
                        val totalScoreRank =
                            CFQServer.apiFetchUserLeaderboardRank<ChunithmTotalScoreRank>(user.token)
                        val totalPlayedRank =
                            CFQServer.apiFetchUserLeaderboardRank<ChunithmTotalPlayedRank>(user.token)
                        val firstRank =
                            CFQServer.apiFetchUserLeaderboardRank<ChunithmFirstRank>(user.token)

                        _uiState.update { currentValue ->
                            currentValue.copy(
                                isLoadingLeaderboardBar = false,
                                chuLeaderboardRank = mutableListOf(
                                    ratingRank,
                                    totalScoreRank,
                                    totalPlayedRank,
                                    firstRank
                                )
                            )
                        }
                    }
                }
            }

            1 -> {
                if (!_uiState.value.maiLeaderboardRank.all { it != null }) {
                    // Load
                    _uiState.update { currentValue ->
                        currentValue.copy(isLoadingLeaderboardBar = true)
                    }
                    viewModelScope.launch {
                        val ratingRank =
                            CFQServer.apiFetchUserLeaderboardRank<MaimaiRatingRank>(user.token)
                        val totalScoreRank =
                            CFQServer.apiFetchUserLeaderboardRank<MaimaiTotalScoreRank>(user.token)
                        val totalPlayedRank =
                            CFQServer.apiFetchUserLeaderboardRank<MaimaiTotalPlayedRank>(user.token)
                        val firstRank =
                            CFQServer.apiFetchUserLeaderboardRank<MaimaiFirstRank>(user.token)

                        _uiState.update { currentValue ->
                            currentValue.copy(
                                isLoadingLeaderboardBar = false,
                                maiLeaderboardRank = mutableListOf(
                                    ratingRank,
                                    totalScoreRank,
                                    totalPlayedRank,
                                    firstRank
                                )
                            )
                        }
                    }
                }
            }
        }
    }

    @OptIn(ExperimentalTime::class)
    @SuppressLint("DefaultLocale")
    fun updateLog() {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLogEmpty = true
                )
            }
        }
        when (user.mode) {
            0 -> {
                if (user.chunithm.log == null) return
                if (user.chunithm.log!!.records.isEmpty()) return
                viewModelScope.launch {
                    _uiState.update {
                        it.copy(
                            logLastPlayedTime = user.chunithm.log?.records?.first()?.date?.toLocalDateTime(
                                TimeZone.currentSystemDefault()
                            )?.format(LocalDateTime.Format {
                                year()
                                char('-')
                                monthNumber()
                                char('-')
                                day()
                            }) ?: "",
                            logLastPlayedCount = user.chunithm.log?.records?.first()?.recentEntries?.size?.toString()
                                ?: "",
                            logLastPlayedDuration = user.chunithm.log?.records?.first()?.durationString ?: "",
                            logLastPlayedAverageScore = String.format(Locale.getDefault(), "%.0f", user.chunithm.log?.records?.first()?.averageScore ?: 0),
                            isLogEmpty = false
                        )
                    }
                }
            }
            1 -> {
                if (user.maimai.log == null) return
                if (user.maimai.log!!.records.isEmpty()) return
                viewModelScope.launch {
                    _uiState.update {
                        it.copy(
                            logLastPlayedTime = user.maimai.log?.records?.first()?.date?.toLocalDateTime(
                                TimeZone.currentSystemDefault()
                            )?.format(LocalDateTime.Format {
                                year()
                                char('-')
                                monthNumber()
                                char('-')
                                day()
                            }) ?: "",
                            logLastPlayedCount = user.maimai.log?.records?.first()?.recentEntries?.size?.toString()
                                ?: "",
                            logLastPlayedDuration = user.maimai.log?.records?.first()?.durationString ?: "",
                            logLastPlayedAverageScore = String.format(
                                Locale.getDefault(),
                                "%.4f",
                                user.maimai.log?.records?.first()?.averageScore ?: 0
                            ) + "%",
                            isLogEmpty = false
                        )
                    }
                }
            }
        }
    }
}
