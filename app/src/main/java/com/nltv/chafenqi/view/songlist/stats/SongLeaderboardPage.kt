package com.nltv.chafenqi.view.songlist.stats

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.nltv.chafenqi.data.leaderboard.ChunithmDiffLeaderboard
import com.nltv.chafenqi.data.leaderboard.ChunithmDiffLeaderboardItem
import com.nltv.chafenqi.data.leaderboard.MaimaiDiffLeaderboard
import com.nltv.chafenqi.data.leaderboard.MaimaiDiffLeaderboardItem
import com.nltv.chafenqi.extension.RATE_STRINGS_CHUNITHM
import com.nltv.chafenqi.storage.user.CFQUser
import com.nltv.chafenqi.view.module.RatingBadge
import org.koin.core.context.GlobalContext
import java.util.Locale

private val RANK_GOLD_COLOR = Color(0xFFC98A00)
private val RANK_SILVER_COLOR = Color(0xFF757E8A)
private val RANK_BRONZE_COLOR = Color(0xFFB86B2B)

internal fun chunithmLeaderboardRate(rankIndex: Int): String? {
    return if (rankIndex in 9..13) RATE_STRINGS_CHUNITHM[13 - rankIndex] else null
}

internal fun maimaiLeaderboardRate(rawRate: String): String {
    return rawRate.trim().replace("p", "+", ignoreCase = true).uppercase(Locale.ROOT)
}

internal fun leaderboardDisplayName(nickname: String, username: String): String {
    return nickname.ifBlank { username }
}

private fun currentLeaderboardUsername(): String {
    return GlobalContext.getOrNull()?.getOrNull<CFQUser>()?.username.orEmpty()
}

@Composable
internal fun ChunithmLeaderboardPage(chart: SongChartKey) {
    val model = viewModel<SongStatsPageViewModel>()
    val results by model.chunithmLeaderboards.collectAsStateWithLifecycle()
    val leaderboard = results[chart]?.getOrElse { emptyList() }

    LaunchedEffect(chart) {
        model.fetchLeaderboard(chart)
    }

    AnimatedContent(targetState = leaderboard != null, label = "Load Animation") {
        when (it) {
            true -> {
                if (leaderboard != null && leaderboard.isNotEmpty()) {
                    ChunithmLeaderboardColumn(
                        leaderboard = leaderboard
                    )
                } else {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(text = "哦不，还没有人游玩过该难度！")
                    }
                }
            }

            false -> {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    CircularProgressIndicator()
                }
            }
        }
    }
}

@Composable
fun ChunithmLeaderboardColumn(leaderboard: ChunithmDiffLeaderboard) {
    ChunithmLeaderboardColumn(
        leaderboard = leaderboard,
        currentUsername = currentLeaderboardUsername()
    )
}

@Composable
internal fun ChunithmLeaderboardColumn(
    leaderboard: ChunithmDiffLeaderboard,
    currentUsername: String
) {
    SongLeaderboardColumn(
        items = leaderboard,
        itemKey = { it.id },
        usernameOf = { it.username },
        currentUsername = currentUsername
    ) { index, item, disableHighlight ->
        ChunithmLeaderboardRow(
            index = index,
            item = item,
            currentUsername = currentUsername,
            disableHighlight = disableHighlight
        )
    }
}

@Composable
fun ChunithmLeaderboardRow(
    index: Int,
    item: ChunithmDiffLeaderboardItem,
    disableHighlight: Boolean = false
) {
    ChunithmLeaderboardRow(
        index = index,
        item = item,
        currentUsername = currentLeaderboardUsername(),
        disableHighlight = disableHighlight
    )
}

@Composable
private fun ChunithmLeaderboardRow(
    index: Int,
    item: ChunithmDiffLeaderboardItem,
    currentUsername: String,
    disableHighlight: Boolean
) {
    SongLeaderboardRowCard(
        index = index,
        displayName = leaderboardDisplayName(item.nickname, item.username),
        scoreText = item.score.toString(),
        rate = chunithmLeaderboardRate(item.rankIndex),
        isCurrentUser = currentUsername.isNotEmpty() && item.username == currentUsername,
        disableHighlight = disableHighlight
    )
}

@Composable
internal fun MaimaiLeaderboardPage(chart: SongChartKey) {
    val model = viewModel<SongStatsPageViewModel>()
    val results by model.maimaiLeaderboards.collectAsStateWithLifecycle()
    val leaderboard = results[chart]?.getOrElse { emptyList() }

    LaunchedEffect(chart) {
        model.fetchLeaderboard(chart)
    }

    AnimatedContent(targetState = leaderboard != null, label = "Load Animation") {
        when (it) {
            true -> {
                if (leaderboard != null && leaderboard.isNotEmpty()) {
                    MaimaiLeaderboardColumn(
                        leaderboard = leaderboard
                    )
                } else {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(text = "哦不，还没有人游玩过该难度！")
                    }
                }
            }

            false -> {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    CircularProgressIndicator()
                }
            }
        }
    }
}

@Composable
fun MaimaiLeaderboardColumn(leaderboard: MaimaiDiffLeaderboard) {
    MaimaiLeaderboardColumn(
        leaderboard = leaderboard,
        currentUsername = currentLeaderboardUsername()
    )
}

@Composable
internal fun MaimaiLeaderboardColumn(
    leaderboard: MaimaiDiffLeaderboard,
    currentUsername: String
) {
    SongLeaderboardColumn(
        items = leaderboard,
        itemKey = { it.id },
        usernameOf = { it.username },
        currentUsername = currentUsername
    ) { index, item, disableHighlight ->
        MaimaiLeaderboardRow(
            index = index,
            item = item,
            currentUsername = currentUsername,
            disableHighlight = disableHighlight
        )
    }
}

@Composable
fun MaimaiLeaderboardRow(
    index: Int,
    item: MaimaiDiffLeaderboardItem,
    disableHighlight: Boolean = false
) {
    MaimaiLeaderboardRow(
        index = index,
        item = item,
        currentUsername = currentLeaderboardUsername(),
        disableHighlight = disableHighlight
    )
}

@Composable
private fun MaimaiLeaderboardRow(
    index: Int,
    item: MaimaiDiffLeaderboardItem,
    currentUsername: String,
    disableHighlight: Boolean
) {
    SongLeaderboardRowCard(
        index = index,
        displayName = leaderboardDisplayName(item.nickname, item.username),
        scoreText = "${String.format(Locale.getDefault(), "%.4f", item.achievements)}%",
        rate = maimaiLeaderboardRate(item.rate),
        isCurrentUser = currentUsername.isNotEmpty() && item.username == currentUsername,
        disableHighlight = disableHighlight
    )
}

@Composable
private fun <T> SongLeaderboardColumn(
    items: List<T>,
    itemKey: (T) -> Any,
    usernameOf: (T) -> String,
    currentUsername: String,
    rowContent: @Composable (index: Int, item: T, disableHighlight: Boolean) -> Unit
) {
    val listState = rememberLazyListState()
    val userIndex = if (currentUsername.isNotEmpty()) {
        items.indexOfFirst { usernameOf(it) == currentUsername }
    } else {
        -1
    }
    val userEntry = items.getOrNull(userIndex)

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = listState,
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(
                start = 12.dp,
                end = 12.dp,
                top = 8.dp,
                bottom = if (userEntry != null) 88.dp else 12.dp
            )
        ) {
            items(
                count = items.size,
                key = { index -> itemKey(items[index]) },
                itemContent = { index ->
                    rowContent(index, items[index], false)
                }
            )
        }

        if (userEntry != null) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .background(MaterialTheme.colorScheme.surface)
            ) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    rowContent(userIndex, userEntry, true)
                }
            }
        }
    }
}

@Composable
internal fun SongLeaderboardRowCard(
    index: Int,
    displayName: String,
    scoreText: String,
    rate: String?,
    isCurrentUser: Boolean,
    modifier: Modifier = Modifier,
    disableHighlight: Boolean = false
) {
    val isHighlighted = isCurrentUser && !disableHighlight
    val cardColors = if (isHighlighted) {
        CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
        )
    } else {
        CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        )
    }
    val rankColor = if (isHighlighted) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        when (index) {
            0 -> RANK_GOLD_COLOR
            1 -> RANK_SILVER_COLOR
            2 -> RANK_BRONZE_COLOR
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        }
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = cardColors,
        border = if (isHighlighted) {
            BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
        } else {
            null
        }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "#${index + 1}",
                modifier = Modifier.widthIn(min = 36.dp),
                color = rankColor,
                maxLines = 1,
                softWrap = false,
                style = MaterialTheme.typography.titleSmall.copy(
                    fontWeight = FontWeight.Bold,
                    fontFeatureSettings = "tnum"
                )
            )
            Text(
                text = displayName,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (!rate.isNullOrEmpty()) {
                    RatingBadge(rate = rate)
                }
                Text(
                    text = scoreText,
                    maxLines = 1,
                    softWrap = false,
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontWeight = FontWeight.Bold,
                        fontFeatureSettings = "tnum"
                    )
                )
            }
        }
    }
}

@Preview(showBackground = true, widthDp = 320, fontScale = 1.3f)
@Composable
private fun ChunithmLeaderboardNarrowLargeFontPreview() {
    ChunithmLeaderboardColumn(
        leaderboard = listOf(
            ChunithmDiffLeaderboardItem(
                id = 1,
                username = "user1",
                nickname = "超级无敌特别长的一个玩家昵称测试溢出省略号",
                score = 1009850,
                rankIndex = 13
            ),
            ChunithmDiffLeaderboardItem(
                id = 2,
                username = "user2",
                nickname = "Player2",
                score = 1008200,
                rankIndex = 12
            ),
            ChunithmDiffLeaderboardItem(
                id = 3,
                username = "user3",
                nickname = "   ",
                score = 1006400,
                rankIndex = 11
            ),
            ChunithmDiffLeaderboardItem(
                id = 4,
                username = "me_user",
                nickname = "当前登录用户超长昵称也要保持单行",
                score = 998500,
                rankIndex = 9
            ),
            ChunithmDiffLeaderboardItem(
                id = 5,
                username = "user5",
                nickname = "Player5",
                score = 970000,
                rankIndex = 7
            )
        ),
        currentUsername = "me_user"
    )
}

@Preview(showBackground = true, widthDp = 320, fontScale = 1.3f)
@Composable
private fun MaimaiLeaderboardNarrowLargeFontPreview() {
    MaimaiLeaderboardColumn(
        leaderboard = listOf(
            MaimaiDiffLeaderboardItem(
                id = 1,
                username = "mai1",
                nickname = "舞萌超长昵称测试SSS+大字号不折行",
                achievements = 100.9876
            ),
            MaimaiDiffLeaderboardItem(
                id = 2,
                username = "mai2",
                nickname = "",
                achievements = 100.4321
            ),
            MaimaiDiffLeaderboardItem(
                id = 3,
                username = "mai3",
                nickname = "Player3",
                achievements = 99.8765
            ),
            MaimaiDiffLeaderboardItem(
                id = 4,
                username = "me_mai",
                nickname = "我自己的超长舞萌昵称",
                achievements = 97.5000
            )
        ),
        currentUsername = "me_mai"
    )
}