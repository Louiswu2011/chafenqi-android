package com.nltv.chafenqi.networking

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import java.io.IOException
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class CFQServerAuthTest {
    private lateinit var originalClient: HttpClient

    @Before
    fun saveClient() {
        originalClient = CFQServer.client
    }

    @After
    fun restoreClient() {
        CFQServer.client = originalClient
    }

    private fun mockClient(handler: suspend MockRequestHandleScope.() -> HttpResponseData): HttpClient =
        HttpClient(MockEngine { handler() }) {
            install(ContentNegotiation) {
                json()
            }
        }

    @Test
    fun `fetchFromServer throws InvalidTokenException on 401`() = runTest {
        CFQServer.client = mockClient {
            respond(
                content = "Unauthorized",
                status = HttpStatusCode.Unauthorized,
                headers = headersOf(HttpHeaders.ContentType, "text/plain"),
            )
        }

        var caughtInvalidToken = false
        try {
            CFQServer.fetchFromServer("GET", "api/user/info", token = "expired-token")
        } catch (_: InvalidTokenException) {
            caughtInvalidToken = true
        }
        assertTrue("Expected InvalidTokenException on 401 response", caughtInvalidToken)
    }

    @Test
    fun `apiUserInfo throws InvalidTokenException on 401 instead of returning null`() = runTest {
        CFQServer.client = mockClient {
            respond(
                content = "Unauthorized",
                status = HttpStatusCode.Unauthorized,
                headers = headersOf(HttpHeaders.ContentType, "text/plain"),
            )
        }

        var caughtInvalidToken = false
        try {
            CFQServer.apiUserInfo("expired-token")
        } catch (_: InvalidTokenException) {
            caughtInvalidToken = true
        }
        assertTrue("apiUserInfo must rethrow InvalidTokenException on 401", caughtInvalidToken)
    }

    @Test
    fun `apiUserInfo returns null on IOException or 500`() = runTest {
        CFQServer.client = mockClient {
            throw IOException("network unreachable")
        }
        assertNull(CFQServer.apiUserInfo("valid-token"))

        CFQServer.client = mockClient {
            respond(
                content = "Internal Server Error",
                status = HttpStatusCode.InternalServerError,
                headers = headersOf(HttpHeaders.ContentType, "text/plain"),
            )
        }
        assertNull(CFQServer.apiUserInfo("valid-token"))
    }

    @Test
    fun `apiCheckPremiumTime throws InvalidTokenException on 401 and returns 0 on network error`() = runTest {
        CFQServer.client = mockClient {
            respond(
                content = "Unauthorized",
                status = HttpStatusCode.Unauthorized,
                headers = headersOf(HttpHeaders.ContentType, "text/plain"),
            )
        }

        var caughtInvalidToken = false
        try {
            CFQServer.apiCheckPremiumTime("expired-token")
        } catch (_: InvalidTokenException) {
            caughtInvalidToken = true
        }
        assertTrue("apiCheckPremiumTime must rethrow InvalidTokenException on 401", caughtInvalidToken)

        CFQServer.client = mockClient {
            throw IOException("network down")
        }
        assertEquals(0L, CFQServer.apiCheckPremiumTime("valid-token"))
    }

    @Test
    fun `authLogin returns Unauthorized pair on 401 without throwing InvalidTokenException`() = runTest {
        CFQServer.client = mockClient {
            respond(
                content = "",
                status = HttpStatusCode.Unauthorized,
                headers = headersOf(HttpHeaders.ContentType, "text/plain"),
            )
        }

        val (status, body) = CFQServer.authLogin("alice", "bad-hash")
        assertEquals(HttpStatusCode.Unauthorized, status)
        assertEquals("", body)
    }

    @Test
    fun `logResponseDetailsIfDebug logs only when isDebug is true`() = runTest {
        val secretJwt = "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.sig"
        CFQServer.client = mockClient {
            respond(
                content = secretJwt,
                status = HttpStatusCode.OK,
                headers = headersOf("X-Secret-Header", "top-secret"),
            )
        }
        val response = CFQServer.fetchFromServer("POST", "api/auth/login")

        val releaseLines = mutableListOf<String>()
        CFQServer.logResponseDetailsIfDebug(
            path = "api/auth/login",
            response = response,
            isDebug = false,
            logLine = { releaseLines += it },
        )
        assertTrue("Release builds must not log response headers or body", releaseLines.isEmpty())

        val debugLines = mutableListOf<String>()
        CFQServer.logResponseDetailsIfDebug(
            path = "api/auth/login",
            response = response,
            isDebug = true,
            logLine = { debugLines += it },
        )
        assertEquals(4, debugLines.size)
        assertTrue(debugLines.any { it.contains(secretJwt.take(50)) })
    }

    @Test
    fun `dead handleErrorCode and shouldHandleErrorCode parameter are removed`() {
        val companionMethods = CFQServer.Companion::class.java.declaredMethods
        assertFalse(
            "handleErrorCode should be removed from CFQServer.Companion",
            companionMethods.any { it.name == "handleErrorCode" },
        )
        val fetchMethods = companionMethods.filter { it.name == "fetchFromServer" }
        assertTrue("fetchFromServer should exist", fetchMethods.isNotEmpty())
        assertTrue(
            "fetchFromServer should no longer take boolean shouldHandleErrorCode parameter",
            fetchMethods.none { m -> m.parameterTypes.any { it == Boolean::class.javaPrimitiveType } },
        )
    }
}
