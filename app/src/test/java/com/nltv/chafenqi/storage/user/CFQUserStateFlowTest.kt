package com.nltv.chafenqi.storage.user

import com.nltv.chafenqi.CFQUserStateViewModel
import com.nltv.chafenqi.model.user.chunithm.UserChunithmBestScoreEntry
import com.nltv.chafenqi.model.user.chunithm.UserChunithmExtraInfo
import com.nltv.chafenqi.model.user.chunithm.UserChunithmNameplateEntry
import com.nltv.chafenqi.model.user.chunithm.UserChunithmPlayerInfoEntry
import com.nltv.chafenqi.model.user.chunithm.UserChunithmRatingList
import com.nltv.chafenqi.model.user.chunithm.UserChunithmRatingListEntry
import com.nltv.chafenqi.model.user.chunithm.UserChunithmRecentScoreEntry
import com.nltv.chafenqi.model.user.maimai.UserMaimaiAvatarEntry
import com.nltv.chafenqi.model.user.maimai.UserMaimaiBestScoreEntry
import com.nltv.chafenqi.model.user.maimai.UserMaimaiExtraInfo
import com.nltv.chafenqi.model.user.maimai.UserMaimaiPlayerInfoEntry
import com.nltv.chafenqi.model.user.maimai.UserMaimaiRecentScoreEntry
import com.nltv.chafenqi.storage.log.ChunithmLogData
import com.nltv.chafenqi.storage.log.MaimaiLogData
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module

@OptIn(ExperimentalCoroutinesApi::class)
class CFQUserStateFlowTest {
    @After
    fun tearDown() {
        stopKoin()
    }

    private fun maiRecent(id: Int, ts: Long) = UserMaimaiRecentScoreEntry(
        timestamp = ts,
        track = 1,
        musicId = id,
        difficulty = "master",
        type = "dx",
        achievements = 100.5,
        newRecord = false,
        dxScore = 2000,
        judgeStatus = "fc",
        syncStatus = "",
        noteTap = emptyList(),
        noteHold = emptyList(),
        noteSlide = emptyList(),
        noteTouch = emptyList(),
        noteBreak = emptyList(),
        maxCombo = "",
        maxSync = "",
        players = emptyList(),
    )

    private fun chuRecent(id: Int, ts: Long) = UserChunithmRecentScoreEntry(
        timestamp = ts,
        track = 1,
        musicId = id,
        difficulty = "master",
        score = 1_005_000,
        newRecord = false,
        judgeCritical = 100,
        judgeJustice = 5,
        judgeAttack = 0,
        judgeMiss = 0,
        noteTap = "",
        noteHold = "",
        noteSlide = "",
        noteAir = "",
        noteFlick = "",
        rankIndex = 0,
        clearStatus = "",
        judgeStatus = "",
        chainStatus = "",
    )

    private fun sampleMaimaiSnapshot(tag: String, ratingBase: Int): MaimaiSnapshot {
        val info = listOf(UserMaimaiPlayerInfoEntry(timestamp = 1_700_000_000L + ratingBase, nickname = tag, rating = ratingBase))
        val best = listOf(UserMaimaiBestScoreEntry(musicId = ratingBase, levelIndex = 3, achievements = 100.5))
        val recent = listOf(maiRecent(id = ratingBase, ts = 1_700_000_100L + ratingBase))
        val extra = UserMaimaiExtraInfo(
            avatars = listOf(
                UserMaimaiAvatarEntry(
                    name = tag,
                    url = "https://example.com/$tag.png",
                    description = tag,
                    area = tag,
                    current = true,
                )
            )
        )
        return MaimaiSnapshot(
            info = info,
            best = best,
            recent = recent,
            extra = extra,
            isExtraEmpty = false,
            log = MaimaiLogData(recentEntries = recent, deltaEntries = info),
            isBasicEmpty = true, // verify apply() normalizes this to false
            pastBest = best,
            newBest = best,
            pastRating = ratingBase,
            newRating = ratingBase / 3,
            updateTime = "time-$tag",
            recommendList = listOf(MaimaiRecentLineup(recent.first(), tag)),
            levelInfo = listOf(MaimaiLevelInfo(levelString = tag, levelIndex = 1, musicCount = ratingBase)),
        )
    }

    private fun sampleChunithmSnapshot(tag: String, idBase: Int, ratingBase: Double): ChunithmSnapshot {
        val info = listOf(UserChunithmPlayerInfoEntry(timestamp = 1_700_000_000L + idBase, nickname = tag, rating = ratingBase))
        val best = listOf(
            UserChunithmBestScoreEntry(
                musicId = idBase,
                levelIndex = 3,
                score = 1_005_000,
                rankIndex = 12,
                clearStatus = "clear",
                judgeStatus = "fc",
                chainStatus = "",
                lastModified = 1_700_000_000L,
            )
        )
        val recent = listOf(chuRecent(id = idBase, ts = 1_700_000_200L + idBase))
        val ratingEntry = UserChunithmRatingListEntry(index = 0, musicId = idBase, score = 1_005_000, levelIndex = 3)
        val rating = UserChunithmRatingList(best = listOf(ratingEntry), new = listOf(ratingEntry))
        val extra = UserChunithmExtraInfo(
            nameplates = listOf(UserChunithmNameplateEntry(name = tag, url = "https://example.com/$tag.png", current = true))
        )
        return ChunithmSnapshot(
            info = info,
            best = best,
            recent = recent,
            rating = rating,
            extra = extra,
            isExtraEmpty = false,
            log = ChunithmLogData(recentEntries = recent, deltaEntries = info),
            isBasicEmpty = true, // verify apply() normalizes this to false
            bestList = rating.best,
            newList = rating.new,
            bestRating = ratingBase,
            newRating = ratingBase / 2.0,
            updateTime = "time-$tag",
            recommendList = listOf(ChunithmRecentLineup(recent.first(), tag)),
            levelInfo = listOf(ChunithmLevelInfo(levelString = tag, levelIndex = 2, musicCount = idBase)),
        )
    }

    @Test
    fun `initial snapshot is empty and matches compatibility projections`() {
        val user = CFQUser()
        startKoin { modules(module { single { user } }) }
        val viewModel = CFQUserStateViewModel()

        val state = user.state.value
        assertEquals(UserSnapshot(), state)
        assertSame(MaimaiSnapshot.EMPTY, state.maimai)
        assertSame(ChunithmSnapshot.EMPTY, state.chunithm)
        assertEquals(state, viewModel.userState.value)

        assertTrue(state.maimai.isBasicEmpty)
        assertTrue(state.maimai.isExtraEmpty)
        assertTrue(state.maimai.info.isEmpty())
        assertTrue(state.maimai.best.isEmpty())
        assertTrue(state.maimai.recent.isEmpty())
        assertEquals(UserMaimaiExtraInfo(), state.maimai.extra)
        assertNull(state.maimai.log)
        assertTrue(state.maimai.pastBest.isEmpty())
        assertTrue(state.maimai.newBest.isEmpty())
        assertEquals(0, state.maimai.pastRating)
        assertEquals(0, state.maimai.newRating)
        assertEquals("", state.maimai.updateTime)
        assertTrue(state.maimai.recommendList.isEmpty())
        assertTrue(state.maimai.levelInfo.isEmpty())

        assertTrue(user.maimai.isBasicEmpty)
        assertTrue(user.maimai.isExtraEmpty)
        assertEquals(state.maimai.info, user.maimai.info)
        assertEquals(state.maimai.best, user.maimai.best)
        assertEquals(state.maimai.recent, user.maimai.recent)
        assertEquals(state.maimai.extra, user.maimai.extra)
        assertNull(user.maimai.log)
        assertEquals(state.maimai.pastBest, user.maimai.aux.pastBest)
        assertEquals(state.maimai.newBest, user.maimai.aux.newBest)
        assertEquals(state.maimai.pastRating, user.maimai.aux.pastRating)
        assertEquals(state.maimai.newRating, user.maimai.aux.newRating)
        assertEquals(state.maimai.updateTime, user.maimai.aux.updateTime)
        assertEquals(state.maimai.recommendList, user.maimai.aux.recommendList)
        assertEquals(state.maimai.levelInfo, user.maimai.aux.levelInfo)

        assertTrue(state.chunithm.isBasicEmpty)
        assertTrue(state.chunithm.isExtraEmpty)
        assertTrue(state.chunithm.info.isEmpty())
        assertTrue(state.chunithm.best.isEmpty())
        assertTrue(state.chunithm.recent.isEmpty())
        assertEquals(UserChunithmRatingList(), state.chunithm.rating)
        assertEquals(UserChunithmExtraInfo(), state.chunithm.extra)
        assertNull(state.chunithm.log)
        assertTrue(state.chunithm.bestList.isEmpty())
        assertTrue(state.chunithm.newList.isEmpty())
        assertEquals(0.0, state.chunithm.bestRating, 0.0)
        assertEquals(0.0, state.chunithm.newRating, 0.0)
        assertEquals("", state.chunithm.updateTime)
        assertTrue(state.chunithm.recommendList.isEmpty())
        assertTrue(state.chunithm.levelInfo.isEmpty())

        assertTrue(user.chunithm.isBasicEmpty)
        assertTrue(user.chunithm.isExtraEmpty)
        assertEquals(state.chunithm.info, user.chunithm.info)
        assertEquals(state.chunithm.best, user.chunithm.best)
        assertEquals(state.chunithm.recent, user.chunithm.recent)
        assertEquals(state.chunithm.rating, user.chunithm.rating)
        assertEquals(state.chunithm.extra, user.chunithm.extra)
        assertNull(user.chunithm.log)
        assertEquals(state.chunithm.bestList, user.chunithm.aux.bestList)
        assertEquals(state.chunithm.newList, user.chunithm.aux.newList)
        assertEquals(state.chunithm.bestRating, user.chunithm.aux.bestRating, 0.0)
        assertEquals(state.chunithm.newRating, user.chunithm.aux.newRating, 0.0)
        assertEquals(state.chunithm.updateTime, user.chunithm.aux.updateTime)
        assertEquals(state.chunithm.recommendList, user.chunithm.aux.recommendList)
        assertEquals(state.chunithm.levelInfo, user.chunithm.aux.levelInfo)
    }

    @Test
    fun `apply emits complete snapshot atomically and syncs compatibility projections`() = runTest {
        val user = CFQUser()
        val emissions = mutableListOf<UserSnapshot>()
        val collectJob = launch(UnconfinedTestDispatcher(testScheduler)) {
            user.state.collect { emissions.add(it) }
        }
        try {
            val mai = sampleMaimaiSnapshot("alpha", ratingBase = 15000)
            val chu = sampleChunithmSnapshot("beta", idBase = 77, ratingBase = 16.5)

            user.maimai.apply(mai)
            assertEquals(2, emissions.size)
            val afterMai = emissions[1].maimai
            assertFalse(afterMai.isBasicEmpty)
            assertEquals(mai.copy(isBasicEmpty = false), afterMai)
            assertEquals(afterMai.info, user.maimai.info)
            assertEquals(afterMai.best, user.maimai.best)
            assertEquals(afterMai.recent, user.maimai.recent)
            assertEquals(afterMai.extra, user.maimai.extra)
            assertEquals(afterMai.log, user.maimai.log)
            assertEquals(afterMai.isExtraEmpty, user.maimai.isExtraEmpty)
            assertFalse(user.maimai.isBasicEmpty)
            assertEquals(afterMai.pastBest, user.maimai.aux.pastBest)
            assertEquals(afterMai.newBest, user.maimai.aux.newBest)
            assertEquals(afterMai.pastRating, user.maimai.aux.pastRating)
            assertEquals(afterMai.newRating, user.maimai.aux.newRating)
            assertEquals(afterMai.updateTime, user.maimai.aux.updateTime)
            assertEquals(afterMai.recommendList, user.maimai.aux.recommendList)
            assertEquals(afterMai.levelInfo, user.maimai.aux.levelInfo)
            assertEquals(ChunithmSnapshot.EMPTY, emissions[1].chunithm)

            user.chunithm.apply(chu)
            assertEquals(3, emissions.size)
            val afterChu = emissions[2].chunithm
            assertFalse(afterChu.isBasicEmpty)
            assertEquals(chu.copy(isBasicEmpty = false), afterChu)
            assertEquals(afterChu.info, user.chunithm.info)
            assertEquals(afterChu.best, user.chunithm.best)
            assertEquals(afterChu.recent, user.chunithm.recent)
            assertEquals(afterChu.rating, user.chunithm.rating)
            assertEquals(afterChu.extra, user.chunithm.extra)
            assertEquals(afterChu.log, user.chunithm.log)
            assertEquals(afterChu.isExtraEmpty, user.chunithm.isExtraEmpty)
            assertFalse(user.chunithm.isBasicEmpty)
            assertEquals(afterChu.bestList, user.chunithm.aux.bestList)
            assertEquals(afterChu.newList, user.chunithm.aux.newList)
            assertEquals(afterChu.bestRating, user.chunithm.aux.bestRating, 0.0)
            assertEquals(afterChu.newRating, user.chunithm.aux.newRating, 0.0)
            assertEquals(afterChu.updateTime, user.chunithm.aux.updateTime)
            assertEquals(afterChu.recommendList, user.chunithm.aux.recommendList)
            assertEquals(afterChu.levelInfo, user.chunithm.aux.levelInfo)
            assertEquals(afterMai, emissions[2].maimai)
        } finally {
            collectJob.cancel()
        }
    }

    @Test
    fun `applyIfTokenMatches rejects empty, logged-out, and switched tokens while accepting matching token`() {
        val user = CFQUser()
        val maiA = sampleMaimaiSnapshot("userA", ratingBase = 14000)
        val chuA = sampleChunithmSnapshot("userA", idBase = 10, ratingBase = 15.2)
        val maiB = sampleMaimaiSnapshot("userB", ratingBase = 11000)
        val chuB = sampleChunithmSnapshot("userB", idBase = 20, ratingBase = 13.1)

        // Empty token must never match even when logged out
        assertFalse(user.applyMaimaiIfTokenMatches("", maiA))
        assertFalse(user.applyChunithmIfTokenMatches("", chuA))
        assertEquals(MaimaiSnapshot.EMPTY, user.state.value.maimai)
        assertEquals(ChunithmSnapshot.EMPTY, user.state.value.chunithm)

        // Matching token succeeds
        user.token = "token-a"
        assertTrue(user.applyMaimaiIfTokenMatches("token-a", maiA))
        assertTrue(user.applyChunithmIfTokenMatches("token-a", chuA))
        assertEquals(maiA.copy(isBasicEmpty = false), user.state.value.maimai)
        assertEquals(chuA.copy(isBasicEmpty = false), user.state.value.chunithm)

        // After logout, stale token-a load is rejected
        user.clearProfile()
        assertFalse(user.applyMaimaiIfTokenMatches("token-a", maiA))
        assertFalse(user.applyChunithmIfTokenMatches("token-a", chuA))
        assertEquals(MaimaiSnapshot.EMPTY, user.state.value.maimai)
        assertEquals(ChunithmSnapshot.EMPTY, user.state.value.chunithm)

        // After switching to token-b, stale token-a load cannot overwrite token-b data
        user.token = "token-b"
        assertTrue(user.applyMaimaiIfTokenMatches("token-b", maiB))
        assertTrue(user.applyChunithmIfTokenMatches("token-b", chuB))
        assertFalse(user.applyMaimaiIfTokenMatches("token-a", maiA))
        assertFalse(user.applyChunithmIfTokenMatches("token-a", chuA))
        assertEquals(maiB.copy(isBasicEmpty = false), user.state.value.maimai)
        assertEquals(chuB.copy(isBasicEmpty = false), user.state.value.chunithm)
    }

    @Test
    fun `clearProfile atomically resets credentials and game snapshots while preserving mode`() = runTest {
        val user = CFQUser()
        user.token = "token-active"
        user.userId = 99L
        user.username = "player"
        user.isPremium = true
        user.mode = 0
        user.remoteOptions.maimaiFavList = "1,2,3"
        user.maimai.apply(sampleMaimaiSnapshot("active", ratingBase = 15500))
        user.chunithm.apply(sampleChunithmSnapshot("active", idBase = 55, ratingBase = 16.8))

        val emissions = mutableListOf<UserSnapshot>()
        val collectJob = launch(UnconfinedTestDispatcher(testScheduler)) {
            user.state.collect { emissions.add(it) }
        }
        try {
            assertEquals(1, emissions.size)

            user.clearProfile()

            assertEquals(2, emissions.size)
            val cleared = emissions[1]
            assertEquals(UserSnapshot(mode = 0), cleared)
            assertEquals("", user.token)
            assertEquals(-1L, user.userId)
            assertEquals("", user.username)
            assertFalse(user.isPremium)
            assertEquals(0, user.mode)
            assertTrue(user.maimai.isBasicEmpty)
            assertTrue(user.chunithm.isBasicEmpty)
            assertEquals("", user.remoteOptions.maimaiFavList)
        } finally {
            collectJob.cancel()
        }
    }

    @Test
    fun `concurrent snapshot writes and state reads never observe torn fields`() {
        val user = CFQUser()
        val maiA = sampleMaimaiSnapshot("A", ratingBase = 15000)
        val maiB = sampleMaimaiSnapshot("B", ratingBase = 12000)
        val chuA = sampleChunithmSnapshot("A", idBase = 11, ratingBase = 16.5)
        val chuB = sampleChunithmSnapshot("B", idBase = 22, ratingBase = 14.0)

        val executor = Executors.newFixedThreadPool(6)
        val startGate = CountDownLatch(1)
        val failures = java.util.concurrent.ConcurrentLinkedQueue<Throwable>()
        try {
            val futures = mutableListOf<java.util.concurrent.Future<*>>()
            // 2 maimai writers
            repeat(2) { writerIdx ->
                futures += executor.submit {
                    try {
                        startGate.await()
                        for (i in 0 until 2000) {
                            user.maimai.apply(if ((i + writerIdx) % 2 == 0) maiA else maiB)
                        }
                    } catch (t: Throwable) {
                        failures.add(t)
                    }
                }
            }
            // 2 chunithm writers
            repeat(2) { writerIdx ->
                futures += executor.submit {
                    try {
                        startGate.await()
                        for (i in 0 until 2000) {
                            user.chunithm.apply(if ((i + writerIdx) % 2 == 0) chuA else chuB)
                        }
                    } catch (t: Throwable) {
                        failures.add(t)
                    }
                }
            }
            // 2 readers checking internal consistency of every observed snapshot
            repeat(2) {
                futures += executor.submit {
                    try {
                        startGate.await()
                        for (i in 0 until 5000) {
                            val snap = user.state.value
                            val m = snap.maimai
                            if (!m.isBasicEmpty) {
                                when (m.updateTime) {
                                    "time-A" -> {
                                        assertEquals(15000, m.pastRating)
                                        assertEquals("A", m.info.single().nickname)
                                        assertEquals(15000, m.best.single().musicId)
                                        assertEquals("A", m.recommendList.single().tag)
                                    }
                                    "time-B" -> {
                                        assertEquals(12000, m.pastRating)
                                        assertEquals("B", m.info.single().nickname)
                                        assertEquals(12000, m.best.single().musicId)
                                        assertEquals("B", m.recommendList.single().tag)
                                    }
                                    else -> error("Unexpected maimai updateTime: ${m.updateTime}")
                                }
                            }
                            val c = snap.chunithm
                            if (!c.isBasicEmpty) {
                                when (c.updateTime) {
                                    "time-A" -> {
                                        assertEquals(16.5, c.bestRating, 0.0)
                                        assertEquals("A", c.info.single().nickname)
                                        assertEquals(11, c.best.single().musicId)
                                        assertEquals("A", c.recommendList.single().tag)
                                    }
                                    "time-B" -> {
                                        assertEquals(14.0, c.bestRating, 0.0)
                                        assertEquals("B", c.info.single().nickname)
                                        assertEquals(22, c.best.single().musicId)
                                        assertEquals("B", c.recommendList.single().tag)
                                    }
                                    else -> error("Unexpected chunithm updateTime: ${c.updateTime}")
                                }
                            }
                        }
                    } catch (t: Throwable) {
                        failures.add(t)
                    }
                }
            }

            startGate.countDown()
            futures.forEach { it.get(30, TimeUnit.SECONDS) }
            if (failures.isNotEmpty()) {
                throw AssertionError("Concurrent failures: ${failures.first()}", failures.first())
            }
        } finally {
            executor.shutdownNow()
        }

        // Racing applyIfTokenMatches against clearProfile must never leave data with an empty token
        repeat(200) {
            user.token = "session-race"
            val raceExecutor = Executors.newFixedThreadPool(2)
            val latch = CountDownLatch(1)
            try {
                val f1 = raceExecutor.submit {
                    latch.await()
                    user.applyMaimaiIfTokenMatches("session-race", maiA)
                }
                val f2 = raceExecutor.submit {
                    latch.await()
                    user.clearProfile()
                }
                latch.countDown()
                f1.get(5, TimeUnit.SECONDS)
                f2.get(5, TimeUnit.SECONDS)
                val finalState = user.state.value
                assertEquals("", finalState.token)
                assertTrue(finalState.maimai.isBasicEmpty)
                assertEquals(MaimaiSnapshot.EMPTY, finalState.maimai)
            } finally {
                raceExecutor.shutdownNow()
            }
        }
    }

    @Test
    fun `game reset and viewModel userState reflect single-game resets and live updates`() = runTest {
        val user = CFQUser()
        startKoin { modules(module { single { user } }) }
        val viewModel = CFQUserStateViewModel()

        val emissions = mutableListOf<UserSnapshot>()
        val collectJob = launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.userState.collect { emissions.add(it) }
        }
        try {
            val mai = sampleMaimaiSnapshot("mai", ratingBase = 15000)
            val chu = sampleChunithmSnapshot("chu", idBase = 88, ratingBase = 16.0)
            user.token = "live-tok"
            user.maimai.apply(mai)
            user.chunithm.apply(chu)

            val oldMaiLog = user.maimai.log!!
            val oldChuLog = user.chunithm.log!!
            assertTrue(oldMaiLog.dayPlayed >= 0)
            assertTrue(oldChuLog.dayPlayed >= 0)

            user.maimai.aux.reset()
            assertEquals(0, user.maimai.aux.pastRating)
            assertEquals("", user.maimai.aux.updateTime)
            assertTrue(user.maimai.aux.recommendList.isEmpty())
            assertFalse(user.maimai.isBasicEmpty)

            user.maimai.reset()
            assertEquals(MaimaiSnapshot.EMPTY, user.state.value.maimai)
            assertEquals(-1, oldMaiLog.dayPlayed)
            assertTrue(oldMaiLog.records.isEmpty())
            assertEquals("live-tok", user.state.value.token)
            assertEquals(chu.copy(isBasicEmpty = false), user.state.value.chunithm)

            user.chunithm.reset()
            assertEquals(ChunithmSnapshot.EMPTY, user.state.value.chunithm)
            assertEquals(-1, oldChuLog.dayPlayed)
            assertTrue(oldChuLog.records.isEmpty())
            assertEquals("live-tok", user.state.value.token)

            assertSame(user.state.value, emissions.last())
        } finally {
            collectJob.cancel()
        }
    }
}
