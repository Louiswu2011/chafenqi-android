package com.nltv.chafenqi.view.songlist.stats

import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SongRequestCacheTest {
    @Test
    fun returningToTabsReusesInFlightAndCompletedRequests() = runTest {
        val chart = SongChartKey(1, 42, 3, "DX")
        val leaderboards = SongRequestCache<List<Int>>()
        val stats = SongRequestCache<Int>()
        var leaderboardCalls = 0
        var statsCalls = 0
        val reply = CompletableDeferred<Unit>()

        repeat(3) {
            launch {
                leaderboards.load(chart) {
                    leaderboardCalls++
                    reply.await()
                    emptyList()
                }
            }
            launch {
                stats.load(chart) {
                    statsCalls++
                    reply.await()
                    7
                }
            }
            runCurrent()
        }
        assertEquals(1, leaderboardCalls)
        assertEquals(1, statsCalls)
        assertNull(leaderboards.results.value[chart])
        assertNull(stats.results.value[chart])

        reply.complete(Unit)
        runCurrent()
        leaderboards.load(chart) { error("排行榜已加载") }
        stats.load(chart) { error("统计已加载") }
        assertEquals(Result.success(emptyList<Int>()), leaderboards.results.value[chart])
        assertEquals(Result.success(7), stats.results.value[chart])
    }

    @Test
    fun aLateResponseStaysWithItsOwnChart() = runTest {
        val cache = SongRequestCache<Int>()
        val dx = SongChartKey(1, 42, 3, "DX")
        val standard = dx.copy(type = "SD")
        val expert = dx.copy(difficulty = 2)
        val otherSong = dx.copy(musicId = 43)
        val chunithm = standard.copy(mode = 0)
        val late = CompletableDeferred<Int>()

        launch { cache.load(dx) { late.await() } }
        runCurrent()
        cache.load(standard) { 1 }
        cache.load(expert) { 2 }
        cache.load(otherSong) { 3 }
        cache.load(chunithm) { 4 }
        assertNull(cache.results.value[dx])
        late.complete(5)
        runCurrent()
        assertEquals(
            mapOf(standard to 1, expert to 2, otherSong to 3, chunithm to 4, dx to 5),
            cache.results.value.mapValues { it.value.getOrThrow() }
        )
    }

    @Test
    fun transientFailureCanBeRetried() = runTest {
        val chart = SongChartKey(0, 42, 3)
        val cache = SongRequestCache<Int>()
        cache.load(chart) { throw IOException("网络超时") }
        assertTrue(cache.results.value.getValue(chart).isFailure)

        cache.load(chart) { 1 }
        assertEquals(Result.success(1), cache.results.value[chart])
    }

    @Test
    fun cancelledRequestCanBeRetried() = runTest {
        val chart = SongChartKey(0, 42, 3)
        val cache = SongRequestCache<Int>()
        val pending = launch { cache.load(chart) { CompletableDeferred<Int>().await() } }
        runCurrent()
        pending.cancel()
        pending.join()

        cache.load(chart) { 1 }
        assertEquals(Result.success(1), cache.results.value[chart])
    }
}
