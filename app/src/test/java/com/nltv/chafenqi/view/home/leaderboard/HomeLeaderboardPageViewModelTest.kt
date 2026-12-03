package com.nltv.chafenqi.view.home.leaderboard

import androidx.lifecycle.viewModelScope
import com.nltv.chafenqi.storage.user.CFQUser
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HomeLeaderboardPageViewModelTest {
    @Test
    fun fourBoardsStartInParallelAndOnlyTheFailedBoardIsRetried() = runTest {
        for (mode in 0..1) {
            Dispatchers.setMain(StandardTestDispatcher(testScheduler))
            val calls = mutableMapOf<TotalLeaderboardKind, Int>()
            val responses = TotalLeaderboardKind.entries.associateWith {
                CompletableDeferred<List<HomeLeaderboardRow>>()
            }
            val model = HomeLeaderboardPageViewModel.createForTest(CFQUser().apply { this.mode = mode }) { _, game, kind ->
                assertEquals(mode, game)
                val attempts = calls.getOrDefault(kind, 0) + 1
                calls[kind] = attempts
                if (attempts == 1) responses.getValue(kind).await() else emptyList()
            }
            try {
                model.update()
                runCurrent()
                assertEquals(TotalLeaderboardKind.entries.associateWith { 1 }, calls)

                model.update()
                runCurrent()
                assertEquals(TotalLeaderboardKind.entries.associateWith { 1 }, calls)

                val row = HomeLeaderboardRow(0, "7", "player", "Player", "16")
                responses.getValue(TotalLeaderboardKind.RATING).complete(listOf(row))
                runCurrent()
                responses.getValue(TotalLeaderboardKind.TOTAL_SCORE).complete(emptyList())
                runCurrent()
                responses.getValue(TotalLeaderboardKind.TOTAL_PLAYED)
                    .completeExceptionally(IOException("network"))
                responses.getValue(TotalLeaderboardKind.FIRST).complete(emptyList())
                runCurrent()

                model.update()
                runCurrent()
                assertEquals(
                    TotalLeaderboardKind.entries.associateWith {
                        if (it == TotalLeaderboardKind.TOTAL_PLAYED) 2 else 1
                    },
                    calls
                )
                assertEquals(listOf(row), model.uiState.value.getValue(TotalLeaderboardKind.RATING).getOrThrow())
                assertEquals(emptyList<HomeLeaderboardRow>(), model.uiState.value
                    .getValue(TotalLeaderboardKind.TOTAL_SCORE).getOrThrow())

                model.update()
                runCurrent()
                assertEquals(5, calls.values.sum())
            } finally {
                model.viewModelScope.cancel()
                Dispatchers.resetMain()
            }
        }
    }
}
