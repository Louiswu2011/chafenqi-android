package com.nltv.chafenqi.networking

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Modifier

class CFQServerPathsTest {
    @Test
    fun `b30Path and b50Path resolve against defaultPath`() {
        assertEquals("${CFQServer.defaultPath}/api/user/chunithm/image/b30", CFQServer.b30Path)
        assertEquals("${CFQServer.defaultPath}/api/user/maimai/image/b50", CFQServer.b50Path)
    }

    @Test
    fun `b30PathFor and b50PathFor build paths dynamically from baseUrl`() {
        assertEquals(
            "https://example.test/api/user/chunithm/image/b30",
            CFQServer.b30PathFor("https://example.test"),
        )
        assertEquals(
            "https://example.test/api/user/maimai/image/b50",
            CFQServer.b50PathFor("https://example.test"),
        )
        assertEquals(
            "https://example.test/api/user/chunithm/image/b30",
            CFQServer.b30PathFor("https://example.test/"),
        )
        assertEquals(
            "https://example.test/api/user/maimai/image/b50",
            CFQServer.b50PathFor("https://example.test/"),
        )
        assertEquals(CFQServer.b30Path, CFQServer.b30PathFor())
        assertEquals(CFQServer.b50Path, CFQServer.b50PathFor())
    }

    @Test
    fun `defaultPath is read-only and b30Path b50Path are computed getters`() {
        val companionMethods = CFQServer.Companion::class.java.methods.map { it.name }
        assertFalse("setDefaultPath should not exist on CFQServer.Companion", "setDefaultPath" in companionMethods)
        assertFalse(
            "setDefaultServerPath should not exist on CFQServer.Companion",
            "setDefaultServerPath" in companionMethods,
        )
        assertTrue("getDefaultPath should exist on CFQServer.Companion", "getDefaultPath" in companionMethods)
        assertTrue("getB30Path should exist on CFQServer.Companion", "getB30Path" in companionMethods)
        assertTrue("getB50Path should exist on CFQServer.Companion", "getB50Path" in companionMethods)

        val defaultPathField = CFQServer::class.java.getDeclaredField("defaultPath")
        assertTrue("defaultPath backing field should be final", Modifier.isFinal(defaultPathField.modifiers))

        assertTrue(
            "b30Path should be a computed property without a backing field",
            CFQServer::class.java.declaredFields.none { it.name == "b30Path" } &&
                CFQServer.Companion::class.java.declaredFields.none { it.name == "b30Path" },
        )
        assertTrue(
            "b50Path should be a computed property without a backing field",
            CFQServer::class.java.declaredFields.none { it.name == "b50Path" } &&
                CFQServer.Companion::class.java.declaredFields.none { it.name == "b50Path" },
        )
    }
}
