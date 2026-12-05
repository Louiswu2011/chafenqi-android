package com.nltv.chafenqi.storage.user

import com.nltv.chafenqi.model.user.UserInfo
import com.nltv.chafenqi.networking.CFQServer
import com.nltv.chafenqi.networking.InvalidTokenException
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import java.io.IOException
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalTime::class)
class CFQUserAuthTest {
    private lateinit var originalClient: HttpClient

    @Before
    fun saveClient() {
        originalClient = CFQServer.client
    }

    @After
    fun restoreClient() {
        CFQServer.client = originalClient
    }

    @Test
    fun `createProfile throws InvalidTokenException and clears user state on 401`() = runTest {
        CFQServer.client = HttpClient(MockEngine {
            respond(
                content = "Unauthorized",
                status = HttpStatusCode.Unauthorized,
                headers = headersOf(HttpHeaders.ContentType, "text/plain"),
            )
        })

        val user = CFQUser().apply {
            token = "stale-token"
            username = "alice"
            userId = 42L
            isPremium = true
        }

        var caughtInvalidToken = false
        try {
            user.createProfile("stale-token", "alice", cachedIsPremium = true)
        } catch (_: InvalidTokenException) {
            caughtInvalidToken = true
        }

        assertTrue("Expected InvalidTokenException from createProfile on 401", caughtInvalidToken)
        assertEquals("", user.token)
        assertEquals("", user.username)
        assertEquals(-1L, user.userId)
        assertFalse(user.isPremium)
    }

    @Test
    fun `createProfile keeps cached isPremium and skips callback on network failure`() = runTest {
        CFQServer.client = HttpClient(MockEngine {
            throw IOException("network unavailable")
        })

        val user = CFQUser()
        val resolvedCallbacks = mutableListOf<Boolean>()

        user.createProfile(
            authToken = "valid-token",
            username = "alice",
            cachedIsPremium = true,
            onPremiumStatusResolved = { resolvedCallbacks += it },
        )

        assertEquals("valid-token", user.token)
        assertEquals("alice", user.username)
        assertEquals(-1L, user.userId)
        assertTrue("Network failure must keep cached isPremium = true", user.isPremium)
        assertTrue("Network failure must not overwrite cached premium via callback", resolvedCallbacks.isEmpty())
    }

    @Test
    fun `createProfile updates isPremium from UserInfo and invokes onPremiumStatusResolved`() = runTest {
        val futureUntil = Clock.System.now().epochSeconds + 86_400L
        val activeUserInfo = UserInfo(
            id = 1234L,
            username = "alice",
            password = "",
            premiumUntil = futureUntil,
            bindQQ = "10001",
            createdAt = 1_700_000_000L,
            lastLogin = 1_700_000_100L,
        )

        CFQServer.client = HttpClient(MockEngine { request ->
            when (request.url.encodedPath) {
                "/api/user/info" -> respond(
                    content = Json.encodeToString(activeUserInfo),
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, "application/json"),
                )
                else -> respond(
                    content = "",
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, "text/plain"),
                )
            }
        }) {
            install(ContentNegotiation) { json() }
        }

        val user = CFQUser()
        val resolvedCallbacks = mutableListOf<Boolean>()

        user.createProfile(
            authToken = "valid-token",
            username = "alice",
            cachedIsPremium = false,
            onPremiumStatusResolved = { resolvedCallbacks += it },
        )

        assertEquals("valid-token", user.token)
        assertEquals("alice", user.username)
        assertEquals(1234L, user.userId)
        assertTrue(user.isPremium)
        assertEquals(listOf(true), resolvedCallbacks)
    }

    @Test
    fun `refreshPremiumStatus preserves cached isPremium on network failure and throws on 401`() = runTest {
        val user = CFQUser().apply {
            token = "active-token"
            username = "alice"
            isPremium = true
        }

        CFQServer.client = HttpClient(MockEngine {
            throw IOException("timeout")
        })
        user.refreshPremiumStatus()
        assertTrue("Network error must not downgrade cached isPremium to false", user.isPremium)

        CFQServer.client = HttpClient(MockEngine {
            respond(
                content = "Unauthorized",
                status = HttpStatusCode.Unauthorized,
                headers = headersOf(HttpHeaders.ContentType, "text/plain"),
            )
        })
        var caughtInvalidToken = false
        try {
            user.refreshPremiumStatus()
        } catch (_: InvalidTokenException) {
            caughtInvalidToken = true
        }
        assertTrue("refreshPremiumStatus must propagate InvalidTokenException on 401", caughtInvalidToken)
    }

    @Test
    fun `CFQUserOptions sync propagates CancellationException`() = runTest {
        val requestStarted = CompletableDeferred<Unit>()
        CFQServer.client = HttpClient(MockEngine {
            requestStarted.complete(Unit)
            awaitCancellation()
        })

        val options = CFQUserOptions()
        var continued = false
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            options.sync("token")
            continued = true
        }
        requestStarted.await()
        job.cancel()
        job.join()

        assertTrue(job.isCancelled)
        assertFalse("Cancelled options sync must not continue with fallback defaults", continued)
    }
}
