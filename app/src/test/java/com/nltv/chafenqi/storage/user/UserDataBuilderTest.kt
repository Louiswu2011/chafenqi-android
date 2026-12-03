package com.nltv.chafenqi.storage.user

import com.nltv.chafenqi.model.user.chunithm.UserChunithmBestScoreEntry
import com.nltv.chafenqi.model.user.chunithm.UserChunithmPlayerInfoEntry
import com.nltv.chafenqi.model.user.chunithm.UserChunithmRatingList
import com.nltv.chafenqi.model.user.chunithm.UserChunithmRatingListEntry
import com.nltv.chafenqi.model.user.chunithm.UserChunithmRecentScoreEntry
import com.nltv.chafenqi.model.user.maimai.UserMaimaiBestScoreEntry
import com.nltv.chafenqi.model.user.maimai.UserMaimaiPlayerInfoEntry
import com.nltv.chafenqi.model.user.maimai.UserMaimaiRecentScoreEntry
import com.nltv.chafenqi.storage.songlist.chunithm.ChunithmMusicCharts
import com.nltv.chafenqi.storage.songlist.chunithm.ChunithmMusicEntry
import com.nltv.chafenqi.storage.songlist.chunithm.ChunithmMusicMasterChart
import com.nltv.chafenqi.storage.songlist.chunithm.ChunithmMusicWEChart
import com.nltv.chafenqi.storage.songlist.maimai.MaimaiBasicInfoEntry
import com.nltv.chafenqi.storage.songlist.maimai.MaimaiMusicEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UserDataBuilderTest {
    // ---- maimai helpers ----

    private fun maiMusic(id: Int, isNew: Boolean, constant: Double = 5.0 + id * 0.3) =
        MaimaiMusicEntry(
            musicId = id,
            title = "m$id",
            constants = listOf(constant),
            level = listOf("12"),
            basicInfo = MaimaiBasicInfoEntry(isNew = isNew),
        )

    private fun maiBest(id: Int, achievements: Double = 100.0) =
        UserMaimaiBestScoreEntry(musicId = id, levelIndex = 0, achievements = achievements)

    private fun maiRecent(
        id: Int,
        ts: Long,
        ach: Double = 90.0,
        status: String = "",
        newRecord: Boolean = false,
    ) = UserMaimaiRecentScoreEntry(
        timestamp = ts, track = 1, musicId = id, difficulty = "basic", type = "dx",
        achievements = ach, newRecord = newRecord, dxScore = 0, judgeStatus = status,
        syncStatus = "", noteTap = emptyList(), noteHold = emptyList(), noteSlide = emptyList(),
        noteTouch = emptyList(), noteBreak = emptyList(), maxCombo = "", maxSync = "", players = emptyList(),
    )

    private fun buildMai(
        music: List<MaimaiMusicEntry>,
        best: List<UserMaimaiBestScoreEntry> = emptyList(),
        recent: List<UserMaimaiRecentScoreEntry> = emptyList(),
    ) = buildMaimaiSnapshot(
        info = listOf(UserMaimaiPlayerInfoEntry(timestamp = 1_700_000_000L)),
        best = best,
        recent = recent,
        extra = null,
        musicList = music,
        musicMap = music.associateBy { it.musicId },
        is24Hour = true,
    )

    @Test
    fun `maimai splits best into past 35 and new 15 sorted by rating`() {
        val music = (1..40).map { maiMusic(it, isNew = false) } + (101..120).map { maiMusic(it, isNew = true) }
        val best = music.map { maiBest(it.musicId) } + maiBest(999)

        val s = buildMai(music, best)

        assertEquals(35, s.pastBest.size)
        assertEquals((40 downTo 6).toList(), s.pastBest.map { it.musicId })
        assertEquals(15, s.newBest.size)
        assertEquals((120 downTo 106).toList(), s.newBest.map { it.musicId })
        assertTrue("unknown songs must be dropped", s.best.none { it.musicId == 999 })
        assertEquals(60, s.best.size)
        assertTrue(s.pastRating > 0 && s.newRating > 0)
    }

    @Test
    fun `maimai recommend list has expected tags and order`() {
        val music = listOf(maiMusic(1, false))
        val recent = listOf(
            maiRecent(1, ts = 10, ach = 100.9, status = "applus"),
            maiRecent(1, ts = 20, ach = 100.8, status = "ap"),
            maiRecent(1, ts = 30, ach = 100.1, status = "fc"),
            maiRecent(1, ts = 40, ach = 99.5),
            maiRecent(1, ts = 5, ach = 100.95),
            maiRecent(1, ts = 3, ach = 90.0, newRecord = true),
            maiRecent(1, ts = 50, ach = 80.0),
        )

        val s = buildMai(music, recent = recent)

        assertEquals(
            listOf("AP+", "AP", "FC", "高分", "最近一首", "新纪录"),
            s.recommendList.map { it.tag },
        )
        assertEquals(listOf(10L, 20L, 30L, 5L, 50L, 3L), s.recommendList.map { it.entry.timestamp })
    }

    @Test
    fun `maimai building twice gives identical results without accumulating`() {
        val music = listOf(maiMusic(1, false), maiMusic(2, true))
        val best = listOf(maiBest(1), maiBest(2))
        val recent = listOf(maiRecent(1, 10, status = "ap"), maiRecent(2, 20))

        val first = buildMai(music, best, recent)
        val second = buildMai(music, best, recent)

        // the log objects have no value equality, compare everything else
        assertEquals(first.copy(log = null), second.copy(log = null))
        assertEquals(first.recommendList.size, second.recommendList.size)
        assertEquals(first.levelInfo.size, second.levelInfo.size)
    }

    @Test
    fun `maimai with empty music list returns default aux without throwing`() {
        val s = buildMai(emptyList(), listOf(maiBest(1)), listOf(maiRecent(1, 1)))
        assertTrue(s.recommendList.isEmpty())
        assertTrue(s.levelInfo.isEmpty())
        assertTrue(s.pastBest.isEmpty() && s.newBest.isEmpty())
        assertEquals(0, s.pastRating)
        assertEquals("", s.updateTime)
        assertEquals(1, s.best.size)
    }

    // ---- chunithm helpers ----

    private fun chuMusic(id: Int, we: Boolean = false) =
        ChunithmMusicEntry(
            musicId = id,
            title = "c$id",
            charts = ChunithmMusicCharts(
                master = ChunithmMusicMasterChart(enabled = true, constant = 10.0, level = "10"),
                worldsend = ChunithmMusicWEChart(enabled = we),
            ),
        )

    private fun chuBest(id: Int, score: Int = 1_000_000) = UserChunithmBestScoreEntry(
        musicId = id, levelIndex = 3, score = score, rankIndex = 0, clearStatus = "",
        judgeStatus = "", chainStatus = "", lastModified = 0L,
    )

    private fun chuRecent(id: Int, ts: Long) = UserChunithmRecentScoreEntry(
        timestamp = ts, track = 1, musicId = id, difficulty = "master", score = 1_000_000,
        newRecord = false, judgeCritical = 0, judgeJustice = 0, judgeAttack = 0, judgeMiss = 0,
        noteTap = "", noteHold = "", noteSlide = "", noteAir = "", noteFlick = "",
        rankIndex = 0, clearStatus = "", judgeStatus = "", chainStatus = "",
    )

    private fun chuRating(id: Int, score: Int) =
        UserChunithmRatingListEntry(index = 0, musicId = id, score = score, levelIndex = 3)

    private fun buildChu(
        music: List<ChunithmMusicEntry>,
        best: List<UserChunithmBestScoreEntry> = emptyList(),
        recent: List<UserChunithmRecentScoreEntry> = emptyList(),
        rating: UserChunithmRatingList = UserChunithmRatingList(),
    ) = buildChunithmSnapshot(
        info = listOf(UserChunithmPlayerInfoEntry(timestamp = 1_700_000_000L)),
        best = best,
        recent = recent,
        rating = rating,
        extra = null,
        musicList = music,
        musicMap = music.associateBy { it.musicId },
        is24Hour = false,
    )

    @Test
    fun `chunithm removes WE songs from best recent and rating lists`() {
        val music = listOf(chuMusic(1), chuMusic(2, we = true))
        val s = buildChu(
            music,
            best = listOf(chuBest(1), chuBest(2)),
            recent = listOf(chuRecent(1, 1), chuRecent(2, 2)),
            rating = UserChunithmRatingList(
                best = listOf(chuRating(1, 1_000_000), chuRating(2, 1_000_000)),
                new = listOf(chuRating(1, 1_000_000), chuRating(2, 1_000_000)),
                candidate = listOf(chuRating(1, 1_000_000), chuRating(2, 1_000_000)),
            ),
        )

        assertEquals(listOf(1), s.best.map { it.musicId })
        assertEquals(listOf(1), s.recent.map { it.musicId })
        assertEquals(listOf(1), s.rating.best.map { it.musicId })
        assertEquals(listOf(1), s.rating.new.map { it.musicId })
        assertEquals(listOf(1), s.rating.candidate.map { it.musicId })
    }

    @Test
    fun `chunithm best and new rating are computed from rating lists`() {
        val music = listOf(chuMusic(1), chuMusic(2))
        val s = buildChu(
            music,
            rating = UserChunithmRatingList(
                best = listOf(chuRating(1, 1_000_000), chuRating(2, 1_000_000)),
                new = listOf(chuRating(1, 1_009_000)),
            ),
        )
        // (11.0 + 11.0) / 30 = 0.7333 -> 0.73 ; 12.15 / 20 = 0.6075 -> 0.6
        assertEquals(0.73, s.bestRating, 1e-9)
        assertEquals(0.6, s.newRating, 1e-9)
        assertEquals(2, s.bestList.size)
    }

    @Test
    fun `chunithm building twice gives identical results`() {
        val music = listOf(chuMusic(1))
        val recent = listOf(chuRecent(1, 5), chuRecent(1, 9))
        val a = buildChu(music, listOf(chuBest(1)), recent)
        val b = buildChu(music, listOf(chuBest(1)), recent)
        assertEquals(a.copy(log = null), b.copy(log = null))
        assertEquals(a.recommendList.size, b.recommendList.size)
    }

    @Test
    fun `chunithm with empty music list returns default aux without throwing`() {
        val s = buildChu(emptyList(), listOf(chuBest(1)), listOf(chuRecent(1, 1)))
        assertTrue(s.recommendList.isEmpty() && s.levelInfo.isEmpty())
        assertEquals(0.0, s.bestRating, 0.0)
        assertEquals("", s.updateTime)
        assertEquals(1, s.best.size)
    }
}
