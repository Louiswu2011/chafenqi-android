package com.nltv.chafenqi.view.songlist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MaimaiChartPreviewLogicTest {
    @Test
    fun normalizeType_mapsKnownSpellings() {
        assertEquals("SD", MaimaiChartPreviewLogic.normalizeType("SD"))
        assertEquals("DX", MaimaiChartPreviewLogic.normalizeType("DX"))
        assertEquals("SD", MaimaiChartPreviewLogic.normalizeType("sd"))
        assertEquals("SD", MaimaiChartPreviewLogic.normalizeType("STD"))
        assertEquals("SD", MaimaiChartPreviewLogic.normalizeType(" standard "))
        assertEquals("DX", MaimaiChartPreviewLogic.normalizeType("dx"))
        assertEquals("DX", MaimaiChartPreviewLogic.normalizeType("Deluxe"))
    }

    @Test
    fun normalizeType_rejectsUnknown() {
        assertNull(MaimaiChartPreviewLogic.normalizeType(""))
        assertNull(MaimaiChartPreviewLogic.normalizeType("utage"))
    }

    @Test
    fun buildUrl_containsAllParams() {
        val url = MaimaiChartPreviewLogic.buildUrl(musicId = 11663, type = "DX", levelIndex = 3)
        assertEquals(
            "https://appassets.androidplatform.net/assets/chart-player/index.html" +
                "?musicId=11663&type=DX&levelIndex=3&fallback=sample",
            url
        )
    }

    @Test
    fun buildUrl_debugFlag() {
        val url = MaimaiChartPreviewLogic.buildUrl(1, "SD", 0, debug = true)
        assertEquals(true, url.endsWith("&debug=1"))
    }

    @Test
    fun parseMessage_known() {
        assertEquals(PlayerMessage.Ready, MaimaiChartPreviewLogic.parseMessage("""{"type":"ready"}"""))
        assertEquals(PlayerMessage.Close, MaimaiChartPreviewLogic.parseMessage("""{"type":"close"}"""))
        assertEquals(
            PlayerMessage.Error("暂无该谱面的预览"),
            MaimaiChartPreviewLogic.parseMessage("""{"type":"error","message":"暂无该谱面的预览"}""")
        )
    }

    @Test
    fun parseMessage_errorWithoutMessage() {
        assertEquals(PlayerMessage.Error(""), MaimaiChartPreviewLogic.parseMessage("""{"type":"error"}"""))
    }

    @Test
    fun parseMessage_invalidReturnsNull() {
        assertNull(MaimaiChartPreviewLogic.parseMessage("not json"))
        assertNull(MaimaiChartPreviewLogic.parseMessage("""{"type":"other"}"""))
        assertNull(MaimaiChartPreviewLogic.parseMessage("""{"message":"x"}"""))
        assertNull(MaimaiChartPreviewLogic.parseMessage("[]"))
        assertNull(MaimaiChartPreviewLogic.parseMessage(""))
    }

    @Test
    fun buildUrl_benchAndScale() {
        val url = MaimaiChartPreviewLogic.buildUrl(900002, "DX", 3, bench = true, scale = 3.0)
        assertEquals(true, url.contains("&bench=1"))
        assertEquals(true, url.contains("&debug=1"))
        assertEquals(true, url.endsWith("&scale=3.0"))
        val plain = MaimaiChartPreviewLogic.buildUrl(1, "SD", 0)
        assertEquals(false, plain.contains("bench"))
        assertEquals(false, plain.contains("scale"))
    }

    @Test
    fun buildUrl_benchDoesNotDuplicateDebug() {
        val url = MaimaiChartPreviewLogic.buildUrl(1, "SD", 0, debug = true, bench = true)
        assertEquals(1, Regex("debug=1").findAll(url).count())
    }

    @Test
    fun parseMessage_benchKeepsReport() {
        val msg = MaimaiChartPreviewLogic.parseMessage("""{"type":"bench","report":{"fps":59.5,"seeks":[1,2]}}""")
        assertEquals(PlayerMessage.Bench("""{"fps":59.5,"seeks":[1,2]}"""), msg)
    }

    @Test
    fun parseMessage_benchWithoutReport() {
        assertNull(MaimaiChartPreviewLogic.parseMessage("""{"type":"bench"}"""))
    }
}
