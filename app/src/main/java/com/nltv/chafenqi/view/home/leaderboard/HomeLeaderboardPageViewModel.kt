package com.nltv.chafenqi.view.home.leaderboard

import androidx.annotation.MainThread
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.filled.Leaderboard
import androidx.compose.material.icons.filled.PieChart
import androidx.compose.material.icons.filled.WorkspacePremium
import androidx.compose.material.icons.outlined.Leaderboard
import androidx.compose.material.icons.outlined.PieChart
import androidx.compose.material.icons.outlined.WorkspacePremium
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nltv.chafenqi.data.leaderboard.ChunithmFirstLeaderboardItem
import com.nltv.chafenqi.data.leaderboard.ChunithmRatingLeaderboardItem
import com.nltv.chafenqi.data.leaderboard.ChunithmTotalPlayedLeaderboardItem
import com.nltv.chafenqi.data.leaderboard.ChunithmTotalScoreLeaderboardItem
import com.nltv.chafenqi.data.leaderboard.MaimaiFirstLeaderboardItem
import com.nltv.chafenqi.data.leaderboard.MaimaiRatingLeaderboardItem
import com.nltv.chafenqi.data.leaderboard.MaimaiTotalPlayedLeaderboardItem
import com.nltv.chafenqi.data.leaderboard.MaimaiTotalScoreLeaderboardItem
import com.nltv.chafenqi.networking.fetchTotalLeaderboard
import com.nltv.chafenqi.storage.user.CFQUser
import com.nltv.chafenqi.view.songlist.stats.SongStatsTabItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Locale

data class HomeLeaderboardRow(
    val index: Int,
    val uid: String,
    val username: String,
    val nickname: String,
    val info: String,
    val extraInfo: Any? = null
)

internal enum class TotalLeaderboardKind(val path: String) {
    RATING("rating"),
    TOTAL_SCORE("total-score"),
    TOTAL_PLAYED("total-played"),
    FIRST("first")
}

class HomeLeaderboardPageViewModel private constructor(
    user: CFQUser,
    private val fetchRows: suspend (String, Int, TotalLeaderboardKind) -> List<HomeLeaderboardRow>
) : ViewModel() {
    constructor() : this(CFQUser.getInstance(), ::fetchLeaderboardRows)

    companion object {
        internal fun createForTest(
            user: CFQUser,
            fetchRows: suspend (String, Int, TotalLeaderboardKind) -> List<HomeLeaderboardRow>
        ) = HomeLeaderboardPageViewModel(user, fetchRows)
    }

    private val inFlight = mutableSetOf<TotalLeaderboardKind>()
    private val _uiState =
        MutableStateFlow<Map<TotalLeaderboardKind, Result<List<HomeLeaderboardRow>>>>(emptyMap())
    internal val uiState = _uiState.asStateFlow()

    val mode = user.mode
    private val token = user.token

    val statsTabs = listOf(
        SongStatsTabItem(
            title = "Rating",
            unselectedIcon = Icons.Outlined.Leaderboard,
            selectedIcon = Icons.Filled.Leaderboard
        ),
        SongStatsTabItem(
            title = "总分",
            unselectedIcon = Icons.Outlined.PieChart,
            selectedIcon = Icons.Filled.PieChart
        ),
        SongStatsTabItem(
            title = "游玩曲目数",
            unselectedIcon = Icons.AutoMirrored.Outlined.List,
            selectedIcon = Icons.AutoMirrored.Filled.List
        ),
        SongStatsTabItem(
            title = "榜一取得数",
            unselectedIcon = Icons.Outlined.WorkspacePremium,
            selectedIcon = Icons.Filled.WorkspacePremium
        )
    )

    @MainThread
    fun update() {
        if (mode !in 0..1) return
        TotalLeaderboardKind.entries.forEach(::load)
    }

    @MainThread
    internal fun load(kind: TotalLeaderboardKind) {
        viewModelScope.launch {
            if (_uiState.value[kind]?.isSuccess == true || !inFlight.add(kind)) return@launch
            try {
                _uiState.update { it - kind }
                val rows = fetchRows(token, mode, kind)
                ensureActive()
                _uiState.update { it + (kind to Result.success(rows)) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                _uiState.update { it + (kind to Result.failure(failure)) }
            } finally {
                inFlight.remove(kind)
            }
        }
    }
}

private suspend fun fetchLeaderboardRows(
    token: String,
    mode: Int,
    kind: TotalLeaderboardKind
): List<HomeLeaderboardRow> = when (mode) {
    0 -> when (kind) {
        TotalLeaderboardKind.RATING -> fetchTotalLeaderboard<ChunithmRatingLeaderboardItem>(token, mode, kind.path)
            .mapIndexed { index, item ->
                HomeLeaderboardRow(
                    index = index,
                    uid = item.uid.toString(),
                    username = item.username,
                    nickname = item.nickname,
                    info = String.format(Locale.ENGLISH, "%.2f", item.rating)
                )
            }

        TotalLeaderboardKind.TOTAL_SCORE -> fetchTotalLeaderboard<ChunithmTotalScoreLeaderboardItem>(token, mode, kind.path)
            .mapIndexed { index, item ->
                HomeLeaderboardRow(
                    index = index,
                    uid = item.uid.toString(),
                    username = item.username,
                    nickname = item.nickname,
                    info = item.totalScore.toString()
                )
            }

        TotalLeaderboardKind.TOTAL_PLAYED -> fetchTotalLeaderboard<ChunithmTotalPlayedLeaderboardItem>(token, mode, kind.path)
            .mapIndexed { index, item ->
                HomeLeaderboardRow(
                    index = index,
                    uid = item.uid.toString(),
                    username = item.username,
                    nickname = item.nickname,
                    info = item.totalPlayed.toString()
                )
            }

        TotalLeaderboardKind.FIRST -> fetchTotalLeaderboard<ChunithmFirstLeaderboardItem>(token, mode, kind.path)
            .mapIndexed { index, item ->
                HomeLeaderboardRow(
                    index = index,
                    uid = item.uid.toString(),
                    username = item.username,
                    nickname = item.nickname,
                    info = item.firstCount.toString(),
                )
            }
    }

    1 -> when (kind) {
        TotalLeaderboardKind.RATING -> fetchTotalLeaderboard<MaimaiRatingLeaderboardItem>(token, mode, kind.path)
            .mapIndexed { index, item ->
                HomeLeaderboardRow(
                    index = index,
                    uid = item.uid.toString(),
                    username = item.username,
                    nickname = item.nickname,
                    info = item.rating.toString()
                )
            }

        TotalLeaderboardKind.TOTAL_SCORE -> fetchTotalLeaderboard<MaimaiTotalScoreLeaderboardItem>(token, mode, kind.path)
            .mapIndexed { index, item ->
                HomeLeaderboardRow(
                    index = index,
                    uid = item.uid.toString(),
                    username = item.username,
                    nickname = item.nickname,
                    info = String.format(
                        Locale.getDefault(),
                        "%.4f",
                        item.totalAchievements
                    ) + "%"
                )
            }

        TotalLeaderboardKind.TOTAL_PLAYED -> fetchTotalLeaderboard<MaimaiTotalPlayedLeaderboardItem>(token, mode, kind.path)
            .mapIndexed { index, item ->
                HomeLeaderboardRow(
                    index = index,
                    uid = item.uid.toString(),
                    username = item.username,
                    nickname = item.nickname,
                    info = item.totalPlayed.toString()
                )
            }

        TotalLeaderboardKind.FIRST -> fetchTotalLeaderboard<MaimaiFirstLeaderboardItem>(token, mode, kind.path)
            .mapIndexed { index, item ->
                HomeLeaderboardRow(
                    index = index,
                    uid = item.uid.toString(),
                    username = item.username,
                    nickname = item.nickname,
                    info = item.firstCount.toString(),
                )
            }
    }

    else -> emptyList()
}
