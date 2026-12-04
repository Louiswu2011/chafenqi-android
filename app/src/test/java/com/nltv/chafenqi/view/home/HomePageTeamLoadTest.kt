package com.nltv.chafenqi.view.home

import androidx.lifecycle.viewModelScope
import com.nltv.chafenqi.model.team.TeamBasicInfo
import com.nltv.chafenqi.model.team.TeamInfo
import com.nltv.chafenqi.storage.user.CFQUser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HomePageTeamLoadTest {
    private fun teamWith(id: Int, name: String): TeamInfo = TeamInfo.empty.copy(
        info = TeamBasicInfo.empty.copy(
            id = id,
            displayName = name,
        )
    )

    @Test
    fun switchingGameClearsPreviousTeamAndIgnoresLateResponseFromOldGame() = runTest {
        val team0 = teamWith(id = 100, name = "Chuni Team")
        val team1 = teamWith(id = 200, name = "Mai Team")
        val game0RefreshCurrentTeam = CompletableDeferred<Int?>()
        val game1CurrentTeam = CompletableDeferred<Int?>()
        val game1TeamInfo = CompletableDeferred<TeamInfo?>()
        var game0CurrentTeamCalls = 0
        val fetchTeamInfoCalls = mutableListOf<Pair<Int, Int>>()

        testWithModel(
            fetchCurrentTeam = { _, mode ->
                when (mode) {
                    0 -> {
                        game0CurrentTeamCalls++
                        if (game0CurrentTeamCalls == 1) {
                            100
                        } else {
                            // Keep the in-flight game 0 request suspended across cancellation
                            // until game 1 completes, simulating a late response arrival.
                            withContext(NonCancellable) {
                                game0RefreshCurrentTeam.await()
                            }
                        }
                    }

                    1 -> game1CurrentTeam.await()
                    else -> null
                }
            },
            fetchTeamInfo = { _, mode, teamId ->
                fetchTeamInfoCalls += mode to teamId
                when (mode) {
                    0 -> team0
                    1 -> game1TeamInfo.await()
                    else -> null
                }
            }
        ) { model ->
            // Load game 0 team first so game 0 has a visible team in uiState.
            model.onHomeEnter(defaultGame = 0)
            runCurrent()
            assertEquals(0, model.uiState.value.mode)
            assertEquals(100, model.uiState.value.currentTeamId)
            assertEquals(team0, model.uiState.value.team)

            // Start a second game 0 team request and leave its fetchCurrentTeam suspended.
            model.update()
            runCurrent()
            assertEquals(2, game0CurrentTeamCalls)

            // Switch to game 1 while game 0's request is suspended and game 1 hasn't responded yet.
            model.switchGame(1)
            runCurrent()

            // Before game 1 responds, uiState must already reflect mode 1 with no stale game 0 team.
            assertEquals(1, model.uiState.value.mode)
            assertNull(model.uiState.value.currentTeamId)
            assertNull(model.uiState.value.team)

            // Complete game 1 team loading.
            game1CurrentTeam.complete(200)
            runCurrent()
            game1TeamInfo.complete(team1)
            runCurrent()

            assertEquals(1, model.uiState.value.mode)
            assertEquals(200, model.uiState.value.currentTeamId)
            assertEquals(team1, model.uiState.value.team)

            // Release the suspended game 0 fetchCurrentTeam response late.
            game0RefreshCurrentTeam.complete(100)
            runCurrent()

            // Game 0's teamId must never be passed to game 1's fetchTeamInfo or overwrite game 1 state.
            assertTrue(fetchTeamInfoCalls.none { (mode, teamId) -> mode == 1 && teamId == 100 })
            assertEquals(listOf(0 to 100, 1 to 200), fetchTeamInfoCalls)
            assertEquals(1, model.uiState.value.mode)
            assertEquals(200, model.uiState.value.currentTeamId)
            assertEquals(team1, model.uiState.value.team)
        }
    }

    @Test
    fun lateFetchTeamInfoFromPreviousGameDoesNotOverwriteNewGameState() = runTest {
        val team0 = teamWith(id = 100, name = "Chuni Team")
        val team1 = teamWith(id = 200, name = "Mai Team")
        val game0TeamInfo = CompletableDeferred<TeamInfo?>()
        val game1TeamInfo = CompletableDeferred<TeamInfo?>()

        testWithModel(
            fetchCurrentTeam = { _, mode ->
                if (mode == 0) 100 else 200
            },
            fetchTeamInfo = { _, mode, _ ->
                if (mode == 0) {
                    withContext(NonCancellable) {
                        game0TeamInfo.await()
                    }
                } else {
                    game1TeamInfo.await()
                }
            }
        ) { model ->
            model.onHomeEnter(defaultGame = 0)
            runCurrent()

            model.switchGame(1)
            runCurrent()
            assertEquals(1, model.uiState.value.mode)
            assertNull(model.uiState.value.team)

            game1TeamInfo.complete(team1)
            runCurrent()
            assertEquals(team1, model.uiState.value.team)

            game0TeamInfo.complete(team0)
            runCurrent()
            assertEquals(1, model.uiState.value.mode)
            assertEquals(200, model.uiState.value.currentTeamId)
            assertEquals(team1, model.uiState.value.team)
        }
    }

    @Test
    fun concurrentStateUpdatesDoNotRetryNetworkRequests() = runTest {
        val team1 = teamWith(id = 201, name = "Mai Team")
        val currentTeamDeferred = CompletableDeferred<Int?>()
        val teamInfoDeferred = CompletableDeferred<TeamInfo?>()
        var currentTeamCalls = 0
        var teamInfoCalls = 0

        testWithModel(
            fetchCurrentTeam = { _, _ ->
                currentTeamCalls++
                currentTeamDeferred.await()
            },
            fetchTeamInfo = { _, _, _ ->
                teamInfoCalls++
                teamInfoDeferred.await()
            }
        ) { model ->
            model.onHomeEnter(defaultGame = 1)
            runCurrent()
            assertEquals(1, currentTeamCalls)
            assertEquals(0, teamInfoCalls)

            // Mutate _uiState concurrently while fetchCurrentTeam is suspended.
            model.resetRatingIndicators()
            currentTeamDeferred.complete(201)
            runCurrent()

            assertEquals(1, currentTeamCalls)
            assertEquals(1, teamInfoCalls)

            // Mutate _uiState concurrently while fetchTeamInfo is suspended.
            model.resetRatingIndicators()
            teamInfoDeferred.complete(team1)
            runCurrent()

            assertEquals(1, currentTeamCalls)
            assertEquals(1, teamInfoCalls)
            assertEquals(201, model.uiState.value.currentTeamId)
            assertEquals(team1, model.uiState.value.team)
        }
    }

    @Test
    fun nullCurrentTeamSkipsFetchTeamInfoAndClearsTeamState() = runTest {
        val team1 = teamWith(id = 301, name = "Mai Team")
        var currentTeamResponse: Int? = 301
        var teamInfoCalls = 0

        testWithModel(
            fetchCurrentTeam = { _, _ -> currentTeamResponse },
            fetchTeamInfo = { _, _, _ ->
                teamInfoCalls++
                team1
            }
        ) { model ->
            // Initial load when user has a team.
            model.onHomeEnter(defaultGame = 1)
            runCurrent()
            assertEquals(1, teamInfoCalls)
            assertEquals(301, model.uiState.value.currentTeamId)
            assertEquals(team1, model.uiState.value.team)

            // Next load returns null (e.g. user left team).
            currentTeamResponse = null
            model.onHomeEnter(defaultGame = 1)
            runCurrent()

            assertEquals(1, teamInfoCalls)
            assertNull(model.uiState.value.currentTeamId)
            assertNull(model.uiState.value.team)
        }
    }

    @Test
    fun nullCurrentTeamOnFirstLoadNeverCallsFetchTeamInfo() = runTest {
        var teamInfoCalls = 0

        testWithModel(
            fetchCurrentTeam = { _, _ -> null },
            fetchTeamInfo = { _, _, _ ->
                teamInfoCalls++
                teamWith(id = 999, name = "Unexpected")
            }
        ) { model ->
            model.onHomeEnter(defaultGame = 0)
            runCurrent()

            assertEquals(0, teamInfoCalls)
            assertNull(model.uiState.value.currentTeamId)
            assertNull(model.uiState.value.team)
        }
    }

    @Test
    fun onHomeEnterSetsDefaultGameOnceAndIgnoresNonTeamOperations() = runTest {
        val team0 = teamWith(id = 10, name = "Chuni Team")
        val team1 = teamWith(id = 20, name = "Mai Team")
        var currentTeamCalls = 0
        var teamInfoCalls = 0

        val user = CFQUser().apply {
            token = "test-token"
            mode = 1
        }

        testWithModel(
            user = user,
            fetchCurrentTeam = { _, mode ->
                currentTeamCalls++
                if (mode == 0) 10 else 20
            },
            fetchTeamInfo = { _, mode, _ ->
                teamInfoCalls++
                if (mode == 0) team0 else team1
            }
        ) { model ->
            // First entry switches from initial user.mode=1 to defaultGame=0 and loads team once.
            model.onHomeEnter(defaultGame = 0)
            runCurrent()

            assertTrue(model.isLoaded)
            assertEquals(0, model.user.mode)
            assertEquals(0, model.uiState.value.mode)
            assertEquals(10, model.uiState.value.currentTeamId)
            assertEquals(team0, model.uiState.value.team)
            assertEquals(1, currentTeamCalls)
            assertEquals(1, teamInfoCalls)

            // Non-team operations must not trigger any additional team requests.
            model.resetRatingIndicators()
            model.updateLog()
            runCurrent()

            assertEquals(1, currentTeamCalls)
            assertEquals(1, teamInfoCalls)

            // User switches to game 1; a subsequent re-entry preserves mode 1 instead of resetting to defaultGame=0.
            model.switchGame(1)
            runCurrent()
            assertEquals(1, model.uiState.value.mode)
            assertEquals(team1, model.uiState.value.team)
            assertEquals(2, currentTeamCalls)
            assertEquals(2, teamInfoCalls)

            model.onHomeEnter(defaultGame = 0)
            runCurrent()
            assertEquals(1, model.user.mode)
            assertEquals(1, model.uiState.value.mode)
            assertEquals(20, model.uiState.value.currentTeamId)
            assertEquals(team1, model.uiState.value.team)
            assertEquals(3, currentTeamCalls)
            assertEquals(3, teamInfoCalls)

            // Non-team operations still do not re-trigger team requests.
            model.resetRatingIndicators()
            model.updateLog()
            runCurrent()
            assertEquals(3, currentTeamCalls)
            assertEquals(3, teamInfoCalls)
        }
    }

    @Test
    fun cancellingViewModelScopePropagatesCancellationAndCleansUpTeamJob() = runTest {
        val currentTeamStarted = CompletableDeferred<Unit>()
        val currentTeamGate = CompletableDeferred<Int?>()
        var sawCancellation = false
        var teamInfoCalls = 0

        testWithModel(
            fetchCurrentTeam = { _, _ ->
                currentTeamStarted.complete(Unit)
                try {
                    currentTeamGate.await()
                } catch (error: CancellationException) {
                    sawCancellation = true
                    throw error
                }
            },
            fetchTeamInfo = { _, _, _ ->
                teamInfoCalls++
                null
            }
        ) { model ->
            model.onHomeEnter(defaultGame = 0)
            val activeJob = model.currentTeamLoadJob
            assertTrue(activeJob != null && activeJob.isActive)

            runCurrent()
            assertTrue(currentTeamStarted.isCompleted)

            model.viewModelScope.cancel()
            runCurrent()

            assertTrue(sawCancellation)
            assertFalse(model.viewModelScope.isActive)
            assertTrue(activeJob!!.isCancelled)
            assertNull(model.currentTeamLoadJob)
            assertEquals(0, teamInfoCalls)
            assertNull(model.uiState.value.currentTeamId)
            assertNull(model.uiState.value.team)
        }
    }

    @Test
    fun cancellationFromDependencyIsRethrownWithoutUpdatingTeamState() = runTest {
        val remoteDeferred = CompletableDeferred<Int?>()
        var teamInfoCalls = 0

        testWithModel(
            fetchCurrentTeam = { _, _ -> remoteDeferred.await() },
            fetchTeamInfo = { _, _, _ ->
                teamInfoCalls++
                teamWith(id = 404, name = "Should Not Load")
            }
        ) { model ->
            model.onHomeEnter(defaultGame = 0)
            val job = model.currentTeamLoadJob
            runCurrent()

            // Cancel the awaited dependency directly while viewModelScope remains active.
            remoteDeferred.cancel()
            runCurrent()

            assertTrue(model.viewModelScope.isActive)
            assertTrue(job!!.isCancelled)
            assertNull(model.currentTeamLoadJob)
            assertEquals(0, teamInfoCalls)
            assertNull(model.uiState.value.currentTeamId)
            assertNull(model.uiState.value.team)
        }
    }

    private fun TestScope.testWithModel(
        user: CFQUser = CFQUser().apply { token = "test-token" },
        fetchCurrentTeam: suspend (token: String, mode: Int) -> Int?,
        fetchTeamInfo: suspend (token: String, mode: Int, teamId: Int) -> TeamInfo?,
        block: TestScope.(HomePageViewModel) -> Unit,
    ) {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val model = HomePageViewModel.createForTest(
            user = user,
            fetchCurrentTeam = fetchCurrentTeam,
            fetchTeamInfo = fetchTeamInfo,
        )
        try {
            block(model)
        } finally {
            model.viewModelScope.cancel()
            runCurrent()
            Dispatchers.resetMain()
        }
    }
}
