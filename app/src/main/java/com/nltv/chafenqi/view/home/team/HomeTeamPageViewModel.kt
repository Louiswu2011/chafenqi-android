package com.nltv.chafenqi.view.home.team

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.filled.Ballot
import androidx.compose.material.icons.filled.GroupAdd
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.PeopleOutline
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Ballot
import androidx.compose.material.icons.outlined.GroupAdd
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.People
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.SnackbarHostState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nltv.chafenqi.extension.toChunithmCoverPath
import com.nltv.chafenqi.extension.toMaimaiCoverPath
import com.nltv.chafenqi.model.team.TeamBasicInfo
import com.nltv.chafenqi.model.team.TeamBulletinBoardEntry
import com.nltv.chafenqi.model.team.TeamInfo
import com.nltv.chafenqi.networking.CFQTeamServer
import com.nltv.chafenqi.ChafenqiApplication
import com.nltv.chafenqi.storage.user.CFQUser
import com.nltv.chafenqi.view.songlist.chunithmDifficultyColors
import com.nltv.chafenqi.view.songlist.chunithmDifficultyTitles
import com.nltv.chafenqi.view.songlist.maimaiDifficultyColors
import com.nltv.chafenqi.view.songlist.maimaiDifficultyTitles
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class HomeTeamPageUiState(
    val currentTeamId: Int? = null,
    val team: TeamInfo = TeamInfo.empty,
    val isTeamAdmin: Boolean = false,
    val searchResult: List<TeamBasicInfo>? = null,
    val isLoading: Boolean = true,
    val selectedBulletinEntryId: Int? = null,
) {
    val selectedBulletinEntry: TeamBulletinBoardEntry?
        get() = selectedBulletinEntryId?.let { id -> team.bulletinBoard.firstOrNull { it.id == id } }

    internal fun withTeam(teamId: Int?, team: TeamInfo) = copy(
        currentTeamId = teamId,
        team = team,
        selectedBulletinEntryId = selectedBulletinEntryId?.takeIf { id ->
            teamId == currentTeamId && team.bulletinBoard.any { it.id == id }
        },
    )
}

class HomeTeamPageViewModel internal constructor(
    user: CFQUser,
    private val addBulletinEntry: suspend (String, Int, Int, String) -> String,
    private val fetchBulletinEntries: suspend (String, Int, Int) -> List<TeamBulletinBoardEntry>?,
) : ViewModel() {
    constructor() : this(
        CFQUser.getInstance(),
        addBulletinEntry = { token, mode, teamId, content ->
            withContext(Dispatchers.IO) {
                CFQTeamServer.addTeamBulletinBoardEntry(token, mode, teamId, content)
            }
        },
        fetchBulletinEntries = { token, mode, teamId ->
            withContext(Dispatchers.IO) {
                CFQTeamServer.getTeamBulletinBoard(token, mode, teamId)
            }
        },
    )

    data class HomeTeamPageTab(
        val title: String,
        val icon: ImageVector,
        val iconSelected: ImageVector,
    )
    data class HomeTeamHelpData(
        val title: String,
        val content: String,
        val icon: ImageVector,
    )

    private val _uiState = MutableStateFlow(HomeTeamPageUiState())
    val uiState = _uiState.asStateFlow()

    private val _publishingBulletinForTeams = MutableStateFlow<Set<Int>>(emptySet())
    internal val publishingBulletinForTeams = _publishingBulletinForTeams.asStateFlow()

    val mode = user.mode
    val token = user.token
    val userId = user.userId
    val username = user.username

    fun refresh() {
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update {
                it.copy(
                    isLoading = true
                )
            }

            val currentTeam = CFQTeamServer.fetchCurrentTeam(CFQUser.getInstance().token, mode)
            if (currentTeam == null) {
                _uiState.update {
                    it.withTeam(null, it.team).copy(isLoading = false)
                }
                return@launch
            }

            val teamInfo = CFQTeamServer.fetchTeamInfo(CFQUser.getInstance().token, mode, currentTeam)
            if (teamInfo == null) {
                _uiState.update {
                    it.withTeam(null, it.team).copy(isLoading = false)
                }
                return@launch
            }

            _uiState.update {
                it.withTeam(currentTeam, teamInfo).copy(
                    isTeamAdmin = teamInfo.info.leaderUserId == userId,
                    isLoading = false
                )
            }
        }
    }

    internal fun selectBulletinEntry(teamId: Int, entryId: Int) {
        _uiState.update { state ->
            if (state.currentTeamId == teamId && state.team.bulletinBoard.any { it.id == entryId }) {
                state.copy(selectedBulletinEntryId = entryId)
            } else {
                state
            }
        }
    }

    internal fun dismissBulletinEntry() {
        _uiState.update { it.copy(selectedBulletinEntryId = null) }
    }

    internal fun publishBulletin(teamId: Int, content: String): Deferred<String>? {
        val alreadyPublishing = _publishingBulletinForTeams.getAndUpdate { it + teamId }
        if (teamId in alreadyPublishing) return null

        return viewModelScope.async(start = CoroutineStart.UNDISPATCHED) {
            try {
                ensureActive()
                val result = addBulletinEntry(token, mode, teamId, content)
                ensureActive()
                if (result.isEmpty()) refreshBulletinBoard(teamId)
                result
            } finally {
                _publishingBulletinForTeams.update { it - teamId }
            }
        }
    }

    private suspend fun refreshBulletinBoard(teamId: Int) {
        val entries = fetchBulletinEntries(token, mode, teamId)
        currentCoroutineContext().ensureActive()
        if (entries == null) return
        _uiState.update { state ->
            if (state.currentTeamId == teamId) {
                state.withTeam(teamId, state.team.copy(bulletinBoard = entries))
            } else {
                state
            }
        }
    }

    fun getCoverPath(courseTrack: TeamBasicInfo.CourseTrack): String {
       return when (mode) {
            0 -> { ChafenqiApplication.getRepository().chunithmMusicList.value.firstOrNull { it.musicId == courseTrack.musicId.toInt() }?.musicId?.toChunithmCoverPath() ?: return "" }
            1 -> { ChafenqiApplication.getRepository().maimaiMusicList.value.firstOrNull { it.musicId == courseTrack.musicId.toInt() }?.coverId?.toMaimaiCoverPath() ?: return "" }
            else -> ""
        }
    }

    fun getTitle(courseTrack: TeamBasicInfo.CourseTrack): String {
        return when (mode) {
            0 -> ChafenqiApplication.getRepository().chunithmMusicList.value.firstOrNull { it.musicId == courseTrack.musicId.toInt() }?.title?: ""
            1 -> ChafenqiApplication.getRepository().maimaiMusicList.value.firstOrNull { it.musicId == courseTrack.musicId.toInt() }?.title?: ""
            else -> ""
        }
    }

    fun getArtist(courseTrack: TeamBasicInfo.CourseTrack): String {
        return when (mode) {
            0 -> ChafenqiApplication.getRepository().chunithmMusicList.value.firstOrNull { it.musicId == courseTrack.musicId.toInt() }?.artist?: ""
            1 -> ChafenqiApplication.getRepository().maimaiMusicList.value.firstOrNull { it.musicId == courseTrack.musicId.toInt() }?.basicInfo?.artist ?: ""
            else -> ""
        }
    }

    fun getDifficultyString(courseTrack: TeamBasicInfo.CourseTrack): String {
        return when (mode) {
            0 -> chunithmDifficultyTitles[courseTrack.levelIndex]
            1 -> maimaiDifficultyTitles[courseTrack.levelIndex]
            else -> ""
        }
    }

    fun getDifficultyColor(courseTrack: TeamBasicInfo.CourseTrack): Color {
        return when (mode) {
            0 -> chunithmDifficultyColors[courseTrack.levelIndex]
            1 -> maimaiDifficultyColors[courseTrack.levelIndex]
            else -> Color.Transparent
        }
    }

    fun getDifficultyColorLong(courseTrack: TeamBasicInfo.CourseTrack): Long {
        return when (mode) {
            0 -> chunithmDifficultyColors[courseTrack.levelIndex].value.toLong()
            1 -> maimaiDifficultyColors[courseTrack.levelIndex].value.toLong()
            else -> Color.Transparent.value.toLong()
        }
    }

    fun deleteBulletinBoardEntry(teamId: Int, id: Int, snackbarHostState: SnackbarHostState) {
        viewModelScope.launch {
            val result = CFQTeamServer.deleteTeamBulletinBoardEntry(token, mode, teamId, id)
            if (result.isEmpty()) {
                refresh()
            } else {
                snackbarHostState.showSnackbar("删除失败，$result")
            }
        }
    }

    fun pinBulletinBoardEntry(teamId: Int, id: Int, snackbarHostState: SnackbarHostState) {
        viewModelScope.launch {
            val result = CFQTeamServer.adminSetPinnedMessage(token, mode, teamId, id)
            if (result) {
                refresh()
            } else {
                snackbarHostState.showSnackbar("置顶失败，请联系开发者")
            }
        }
    }

    fun unpinBulletinBoardEntry(teamId: Int, snackbarHostState: SnackbarHostState) {
        viewModelScope.launch {
            val result =
                CFQTeamServer.adminResetPinnedMessage(token, mode, teamId)
            if (result) {
                refresh()
            } else {
                snackbarHostState.showSnackbar("取消置顶失败，请联系开发者")
            }
        }
    }


    val tabs = listOf(
        HomeTeamPageTab(
            title = "成员",
            icon = Icons.Outlined.People,
            iconSelected = Icons.Filled.People
        ),
        HomeTeamPageTab(
            title = "动态",
            icon = Icons.Outlined.History,
            iconSelected = Icons.Filled.History
        ),
        HomeTeamPageTab(
            title = "组曲挑战",
            icon = Icons.Outlined.Ballot,
            iconSelected = Icons.Filled.Ballot
        ),
        HomeTeamPageTab(
            title = "留言板",
            icon = Icons.AutoMirrored.Outlined.Chat,
            iconSelected = Icons.AutoMirrored.Filled.Chat
        )
    )

    val introTabs = listOf(
        HomeTeamPageTab(
            title = "加入团队",
            icon = Icons.Outlined.Search,
            iconSelected = Icons.Filled.Search
        ),
        HomeTeamPageTab(
            title = "创建团队",
            icon = Icons.Outlined.GroupAdd,
            iconSelected = Icons.Filled.GroupAdd
        )
    )
    
    val helpData = listOf(
        HomeTeamHelpData(
            title = "团队信息",
            content = "位于团队页面上方的团队信息区域，点击任意项目可以显示该项详细信息",
            icon = Icons.Outlined.Info
        ),
        HomeTeamHelpData(
            title = "成员列表",
            content = "显示当前团队成员信息，按照加入时间排序，点击任意成员可显示成员详细信息",
            icon = Icons.Outlined.People
        ),
        HomeTeamHelpData(
            title = "团队动态列表",
            content = "显示团队动态，包括成员变动，团队信息变动及组曲挑战变动等",
            icon = Icons.Outlined.History
        ),
        HomeTeamHelpData(
            title = "组曲挑战",
            content = "显示当前团队的组曲挑战，在1PC内按顺序连续游玩指定谱面后上传成绩，即可参与组曲挑战",
            icon = Icons.Outlined.Ballot
        ),
        HomeTeamHelpData(
            title = "留言板",
            content = "显示团队留言板，长按以管理自己的留言，队长可长按管理任意留言",
            icon = Icons.AutoMirrored.Outlined.Chat
        ),
        HomeTeamHelpData(
            title = "更多",
            content = "当前团队人数上限为20人，团队在订阅会员过期后仍可正常使用，但无法变更团队内的成员",
            icon = Icons.Outlined.MoreHoriz
        ),
    )
}