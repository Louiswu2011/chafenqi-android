package com.nltv.chafenqi.view.songlist.stats

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SongLeaderboardFormatTest {
    @Test
    fun chunithmLeaderboardRateMapsValidRangeAndGuardsOutOfBounds() {
        assertNull(chunithmLeaderboardRate(-1))
        assertNull(chunithmLeaderboardRate(0))
        assertNull(chunithmLeaderboardRate(7))
        assertNull(chunithmLeaderboardRate(8))

        assertEquals("S+", chunithmLeaderboardRate(9))
        assertEquals("SS", chunithmLeaderboardRate(10))
        assertEquals("SS+", chunithmLeaderboardRate(11))
        assertEquals("SSS", chunithmLeaderboardRate(12))
        assertEquals("SSS+", chunithmLeaderboardRate(13))

        assertNull(chunithmLeaderboardRate(14))
        assertNull(chunithmLeaderboardRate(99))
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
