package com.nltv.chafenqi.view.home.team

import com.nltv.chafenqi.model.team.TeamBulletinBoardEntry
import com.nltv.chafenqi.model.team.TeamInfo
import com.nltv.chafenqi.storage.user.CFQUser
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TeamBulletinBoardTest {
    @Test
    fun pinnedEntryIsSeparatedFromNewestFirstList() {
        val oldest = entry(id = 1, timestamp = 10)
        val pinned = entry(id = 2, timestamp = 20)
        val newest = entry(id = 3, timestamp = 30)
        val entries = listOf(oldest, newest, pinned)

        val rows = BulletinBoardRows(entries, pinnedId = pinned.id)
        assertEquals(pinned, rows.pinned)
        assertEquals(listOf(newest, oldest), rows.regular)

        val missingPin = BulletinBoardRows(entries, pinnedId = 4)
        assertNull(missingPin.pinned)
        assertEquals(listOf(newest, pinned, oldest), missingPin.regular)
    }

    @Test
    fun removedSelectionStaysClosedWhenEntryReturns() {
        val original = entry(id = 1, timestamp = 10)
        val team = TeamInfo.empty.copy(bulletinBoard = listOf(original))
        val state = HomeTeamPageUiState(currentTeamId = 7, team = team, selectedBulletinEntryId = 1)
        val updated = original.copy(content = "更新的留言")
        assertEquals(updated, state.withTeam(7, team.copy(bulletinBoard = listOf(updated))).selectedBulletinEntry)

        val removed = state.withTeam(7, team.copy(bulletinBoard = emptyList()))
        assertNull(removed.selectedBulletinEntryId)
        assertNull(removed.selectedBulletinEntry)
        assertNull(removed.withTeam(7, team).selectedBulletinEntry)
        assertNull(state.withTeam(8, team).selectedBulletinEntry)
    }

    @Test
    fun duplicateSubmissionIsSuppressedAndFailureCanBeRetried() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val requests = mutableListOf<Pair<Int, String>>()
            val refreshes = mutableListOf<Int>()
            val firstResponse = CompletableDeferred<String>()
            val secondResponse = CompletableDeferred<String>()
            val refreshResponse = CompletableDeferred<List<TeamBulletinBoardEntry>?>()
            val viewModel = HomeTeamPageViewModel(
                user = CFQUser(),
                addBulletinEntry = { _, _, teamId, content ->
                    requests += teamId to content
                    if (requests.size == 1) firstResponse.await() else secondResponse.await()
                },
                fetchBulletinEntries = { _, _, teamId ->
                    refreshes += teamId
                    refreshResponse.await()
                },
            )

            val first = checkNotNull(viewModel.publishBulletin(7, "原稿"))
            val duplicate = viewModel.publishBulletin(7, "第二次触发")
            assertEquals(setOf(7), viewModel.publishingBulletinForTeams.value)
            runCurrent()
            assertEquals(listOf(7 to "原稿"), requests)
            assertNull(duplicate)

            firstResponse.complete("网络错误")
            assertEquals("网络错误", first.await())
            assertTrue(viewModel.publishingBulletinForTeams.value.isEmpty())
            assertTrue(refreshes.isEmpty())

            val retry = checkNotNull(viewModel.publishBulletin(7, "原稿"))
            secondResponse.complete("")
            runCurrent()
            assertEquals(listOf(7 to "原稿", 7 to "原稿"), requests)
            assertEquals(listOf(7), refreshes)
            assertEquals(setOf(7), viewModel.publishingBulletinForTeams.value)

            refreshResponse.complete(emptyList())
            assertEquals("", retry.await())
            assertTrue(viewModel.publishingBulletinForTeams.value.isEmpty())
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun separateTeamsPublishIndependentlyAndCancellationReleasesState() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val responses = mapOf(7 to CompletableDeferred<String>(), 8 to CompletableDeferred<String>())
            val refreshes = mutableListOf<Int>()
            val viewModel = HomeTeamPageViewModel(
                user = CFQUser(),
                addBulletinEntry = { _, _, teamId, _ -> responses.getValue(teamId).await() },
                fetchBulletinEntries = { _, _, teamId ->
                    refreshes += teamId
                    null
                },
            )

            val first = checkNotNull(viewModel.publishBulletin(7, "第一队"))
            val second = checkNotNull(viewModel.publishBulletin(8, "第二队"))
            val dismissedSheet = launch { first.await() }
            runCurrent()
            dismissedSheet.cancelAndJoin()
            assertTrue(first.isActive)
            assertEquals(setOf(7, 8), viewModel.publishingBulletinForTeams.value)
            responses.getValue(8).complete("")
            assertEquals("", second.await())
            assertEquals(setOf(7), viewModel.publishingBulletinForTeams.value)
            assertEquals(listOf(8), refreshes)

            first.cancelAndJoin()
            assertTrue(viewModel.publishingBulletinForTeams.value.isEmpty())

            val retry = viewModel.publishBulletin(7, "第一队")
            assertNotNull(retry)
            retry?.cancelAndJoin()
            assertTrue(viewModel.publishingBulletinForTeams.value.isEmpty())
        } finally {
            Dispatchers.resetMain()
        }
    }

    private fun entry(id: Int, timestamp: Long) = TeamBulletinBoardEntry(
        id = id,
        timestamp = timestamp,
        userId = 1,
        content = "留言 $id",
    )
}
