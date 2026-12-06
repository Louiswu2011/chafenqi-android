package com.nltv.chafenqi.view.home.team

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import com.nltv.chafenqi.extension.TEAM_BULLETIN_MESSAGE_LENGTH
import com.nltv.chafenqi.extension.toDateString
import com.nltv.chafenqi.model.team.TeamBulletinBoardEntry
import com.nltv.chafenqi.model.team.TeamMember

internal class BulletinBoardRows(entries: List<TeamBulletinBoardEntry>, pinnedId: Int?) {
    val pinned = pinnedId?.takeIf { it >= 0 }?.let { id -> entries.firstOrNull { it.id == id } }
    val regular = entries.filterNot { it.id == pinned?.id }.sortedByDescending { it.timestamp }
}

@Composable
fun HomeTeamPageBulletinBoardSection(snackbarHostState: SnackbarHostState) {
    val model: HomeTeamPageViewModel = viewModel()
    val state by model.uiState.collectAsStateWithLifecycle()
    val teamId = state.currentTeamId ?: return
    val entries = state.team.bulletinBoard
    val pinnedId = state.team.info.pinnedMessageId
    val rows = remember(entries, pinnedId) { BulletinBoardRows(entries, pinnedId) }

    DisposableEffect(model) {
        onDispose { model.dismissBulletinEntry() }
    }

    BulletinBoardContent(
        rows = rows,
        members = state.team.members,
        onSelect = { entryId -> model.selectBulletinEntry(teamId, entryId) },
    )

    state.selectedBulletinEntry?.let { entry ->
        HomeTeamPageBulletinBoardActionSheet(
            canDelete = entry.userId == model.userId,
            isLeader = state.isTeamAdmin,
            isPinned = entry.id == pinnedId,
            onDelete = { model.deleteBulletinBoardEntry(teamId, entry.id, snackbarHostState) },
            onTogglePin = {
                if (entry.id == pinnedId) {
                    model.unpinBulletinBoardEntry(teamId, snackbarHostState)
                } else {
                    model.pinBulletinBoardEntry(teamId, entry.id, snackbarHostState)
                }
            },
            onDismiss = model::dismissBulletinEntry,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BulletinBoardContent(
    rows: BulletinBoardRows,
    members: List<TeamMember>,
    onSelect: (Int) -> Unit,
) {
    val membersByUserId = remember(members) { members.associateBy { it.userId } }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 8.dp),
    ) {
        rows.pinned?.let { entry ->
            item(key = entry.id) {
                HomeTeamPageBulletinBoardEntry(
                    entry = entry,
                    member = membersByUserId[entry.userId],
                    modifier = Modifier.combinedClickable(onClick = {}, onLongClick = { onSelect(entry.id) }),
                )
            }
            item(key = "pinned-divider") {
                HorizontalDivider()
            }
        }
        items(rows.regular, key = { it.id }) { entry ->
            HomeTeamPageBulletinBoardEntry(
                entry = entry,
                member = membersByUserId[entry.userId],
                modifier = Modifier.combinedClickable(onClick = {}, onLongClick = { onSelect(entry.id) }),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HomeTeamPageBulletinBoardActionSheet(
    canDelete: Boolean,
    isLeader: Boolean,
    isPinned: Boolean,
    onDelete: () -> Unit,
    onTogglePin: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss
    ) {
        ListItem(
            leadingContent = {
                Icon(
                    Icons.Default.DeleteForever,
                    contentDescription = "删除",
                    modifier = Modifier.padding(end = 10.dp),
                    tint = if (canDelete) Color.Red else Color.Gray
                )
            },
            headlineContent = {
                Text(text = "删除")
            },
            modifier = Modifier.clickable(enabled = canDelete) {
                onDelete()
                onDismiss()
            }
        )
        if (isLeader) {
            ListItem(
                leadingContent = {
                    Icon(
                        Icons.Default.PushPin,
                        contentDescription = "置顶",
                        modifier = Modifier.padding(end = 10.dp)
                    )
                },
                headlineContent = {
                    Text(text = if (isPinned) "取消置顶" else "置顶")
                },
                modifier = Modifier.clickable {
                    onTogglePin()
                    onDismiss()
                }
            )
        }
    }
}

@Composable
private fun HomeTeamPageBulletinBoardEntry(
    entry: TeamBulletinBoardEntry,
    member: TeamMember?,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current

    Card (
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp)
            .then(modifier),
        elevation = CardDefaults.cardElevation(
            defaultElevation = 4.dp,
            pressedElevation = 6.dp
        )
    ) {
        Row (
            modifier = Modifier
                .fillMaxSize()
                .padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AsyncImage(
                model = member?.avatar ?: "",
                contentDescription = "成员头像",
                modifier = Modifier
                    .size(72.dp)
                    .clip(RoundedCornerShape(size = 12.dp))
            )

            Column (
                modifier = Modifier
                    .fillMaxSize(),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.Start
            ) {
                Row (
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(text = member?.nickname?: "", style = MaterialTheme.typography.bodySmall)
                    Text(text = entry.timestamp.toDateString(context), style = MaterialTheme.typography.bodySmall)
                }
                HorizontalDivider()
                Column (
                    modifier = Modifier.fillMaxSize()
                ) {
                    Text(text = entry.content, fontWeight = FontWeight.Bold, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

@Composable
internal fun BulletinComposeSheet(
    content: String,
    isPublishing: Boolean,
    onContentChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onSubmit: () -> Unit,
) {
    Column(
        modifier = Modifier
            .padding(horizontal = 10.dp)
            .padding(bottom = 40.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        TextField(
            value = content,
            onValueChange = onContentChange,
            enabled = !isPublishing,
            supportingText = {
                Text(
                    text = "${content.length} / $TEAM_BULLETIN_MESSAGE_LENGTH",
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.End,
                    color = if (content.length > TEAM_BULLETIN_MESSAGE_LENGTH) MaterialTheme.colorScheme.error else Color.Unspecified
                )
            },
            modifier = Modifier
                .fillMaxWidth()
                .height(400.dp),
            placeholder = {
                Text(text = "在这里输入你的留言...")
            }
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(onClick = onDismiss) {
                    Text(text = "取消")
                }
                Button(
                    onClick = onSubmit,
                    enabled = !isPublishing && content.isNotBlank() && content.length <= TEAM_BULLETIN_MESSAGE_LENGTH,
                ) {
                    Text(text = "提交")
                }
            }
        }
    }
}
