package com.nltv.chafenqi.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VersionDataTest {
    @Test
    fun parsesCiFormatVersionName() {
        val data = VersionData.fromVersionName("1.2.12 (1801)")
        assertEquals("1.2.12", data.androidVersionCode)
        assertEquals("1801", data.androidBuild)
    }

    @Test
    fun isLatestComparesBuildNumberOnly() {
        val server = VersionData("1.2.12", "1801")
        assertTrue(server.isLatest("1.2.12", 1801))
        assertTrue(server.isLatest("1.2.12", 1802))
        assertFalse(server.isLatest("1.2.11", 1667))
    }

    @Test
    fun currentMatchesBuildConfig() {
        val parsed = VersionData.fromVersionName(com.nltv.chafenqi.BuildConfig.VERSION_NAME)
        assertEquals(parsed, VersionData.current)
    }
}
