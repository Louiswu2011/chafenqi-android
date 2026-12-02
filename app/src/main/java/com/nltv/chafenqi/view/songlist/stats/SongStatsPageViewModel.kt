package com.nltv.chafenqi.view.songlist.stats

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Leaderboard
import androidx.compose.material.icons.filled.PieChart
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Leaderboard
import androidx.compose.material.icons.outlined.PieChart
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nltv.chafenqi.ChafenqiApplication
import com.nltv.chafenqi.data.GameMusicStat
import com.nltv.chafenqi.data.leaderboard.ChunithmDiffLeaderboard
import com.nltv.chafenqi.data.leaderboard.MaimaiDiffLeaderboard
import com.nltv.chafenqi.networking.CFQServer
import com.nltv.chafenqi.storage.user.CFQUser
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.IOException

data class SongStatsTabItem(
    val title: String,
    val unselectedIcon: ImageVector,
    val selectedIcon: ImageVector
)

class SongStatsPageViewModel : ViewModel() {
    private val repository = ChafenqiApplication.getRepository()
    val chunithmSongs = repository.chunithmMusicList
    val maimaiSongs = repository.maimaiMusicList

    private val token = CFQUser.getInstance().token

    private val chunithmLeaderboard = SongRequestCache<ChunithmDiffLeaderboard>()
    private val maimaiLeaderboard = SongRequestCache<MaimaiDiffLeaderboard>()
    private val musicStats = SongRequestCache<GameMusicStat>()

    internal val chunithmLeaderboards = chunithmLeaderboard.results
    internal val maimaiLeaderboards = maimaiLeaderboard.results
    internal val stats = musicStats.results

    val statsTabs = listOf(
        SongStatsTabItem(
            title = "排行榜",
            unselectedIcon = Icons.Outlined.Leaderboard,
            selectedIcon = Icons.Filled.Leaderboard
        ),
        SongStatsTabItem(
            title = "统计信息",
            unselectedIcon = Icons.Outlined.PieChart,
            selectedIcon = Icons.Filled.PieChart
        ),
        SongStatsTabItem(
            title = "游玩记录",
            unselectedIcon = Icons.Outlined.History,
            selectedIcon = Icons.Filled.History
        )
    )

    internal fun fetchLeaderboard(chart: SongChartKey) {
        viewModelScope.launch {
            val queries = mapOf(
                "music_id" to chart.musicId.toString(),
                "level_index" to chart.difficulty.toString()
            )
            when (chart.mode) {
                0 -> chunithmLeaderboard.load(chart) {
                    fetchSongData("chunithm", "leaderboard", queries)
                }

                1 -> maimaiLeaderboard.load(chart) {
                    fetchSongData("maimai", "leaderboard", queries + ("type" to chart.type))
                }
            }
        }
    }

    internal fun fetchStats(chart: SongChartKey) {
        viewModelScope.launch {
            musicStats.load(chart) {
                fetchSongData(
                    game = if (chart.mode == 0) "chunithm" else "maimai",
                    endpoint = "stat",
                    queries = mapOf(
                        "musicId" to chart.statsMusicId.toString(),
                        "levelIndex" to chart.difficulty.toString(),
                        "type" to chart.type
                    )
                )
            }
        }
    }

    private suspend inline fun <reified T> fetchSongData(
        game: String,
        endpoint: String,
        queries: Map<String, String>
    ): T = withContext(Dispatchers.IO) {
        val response = CFQServer.fetchFromServer(
            method = "GET",
            path = "api/user/$game/$endpoint",
            queries = queries,
            token = token,
            shouldHandleErrorCode = false
        )
        if (!response.status.isSuccess()) {
            throw IOException("$game/$endpoint returned ${response.status.value}")
        }
        Json.decodeFromString(response.bodyAsText())
    }
}
