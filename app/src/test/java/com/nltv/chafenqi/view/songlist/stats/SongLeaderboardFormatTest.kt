package com.nltv.chafenqi.view.songlist.stats

import org.junit.Assert.assertEquals
import org.junit.Test

class SongLeaderboardFormatTest {
    @Test
    fun chunithmLeaderboardRateDerivesGradeFromScore() {
        assertEquals("D", chunithmLeaderboardRate(499999))
        assertEquals("AAA", chunithmLeaderboardRate(950000))
        assertEquals("S", chunithmLeaderboardRate(975000))
        assertEquals("S+", chunithmLeaderboardRate(990000))
        assertEquals("SS", chunithmLeaderboardRate(1000000))
        assertEquals("SS+", chunithmLeaderboardRate(1005000))
        assertEquals("SSS", chunithmLeaderboardRate(1008768))
        assertEquals("SSS+", chunithmLeaderboardRate(1009000))
    }

    @Test
    fun maimaiLeaderboardRateNormalizesCaseAndPlusSuffix() {
        assertEquals("SSS+", maimaiLeaderboardRate("SSS+"))
        assertEquals("SSS+", maimaiLeaderboardRate("sssp"))
        assertEquals("SSS+", maimaiLeaderboardRate("SSSP"))
        assertEquals("SS+", maimaiLeaderboardRate("SS+"))
        assertEquals("SS+", maimaiLeaderboardRate("ssp"))
        assertEquals("S+", maimaiLeaderboardRate("sp"))
        assertEquals("S+", maimaiLeaderboardRate("s+"))
        assertEquals("AAA", maimaiLeaderboardRate("aaa"))
        assertEquals("SSS+", maimaiLeaderboardRate("  sssp  "))
        assertEquals("", maimaiLeaderboardRate(""))
    }

    @Test
    fun leaderboardDisplayNameFallsBackToUsernameWhenBlank() {
        assertEquals("Player1", leaderboardDisplayName("Player1", "user1"))
        assertEquals("user1", leaderboardDisplayName("", "user1"))
        assertEquals("user1", leaderboardDisplayName("   ", "user1"))
        assertEquals("user1", leaderboardDisplayName("\t\n", "user1"))
    }
}
