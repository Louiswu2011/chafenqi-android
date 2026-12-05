package com.nltv.chafenqi.view.login

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.nltv.chafenqi.UIState
import com.nltv.chafenqi.model.user.UserInfo
import com.nltv.chafenqi.networking.CFQServer
import com.nltv.chafenqi.storage.user.AuthCacheStore
import com.nltv.chafenqi.storage.user.CFQUser
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import java.io.IOException
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module

@OptIn(ExperimentalTime::class)
class LoginAuthLogicTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var originalClient: HttpClient
    private lateinit var user: CFQUser

    @Before
    fun setUp() {
        originalClient = CFQServer.client
        user = CFQUser()
        startKoin { modules(module { single { user } }) }
    }

    @After
    fun tearDown() {
        CFQServer.client = originalClient
        stopKoin()
    }

    @Test
    fun `classifyLoginResponse maps HTTP status codes and bodies accurately`() {
        assertEquals(
            LoginResponseOutcome.Success("jwt-token"),
            classifyLoginResponse(HttpStatusCode.OK, "jwt-token"),
        )
        assertEquals(
            LoginResponseOutcome.Failure("未知错误，请重试"),
            classifyLoginResponse(HttpStatusCode.OK, ""),
        )
        assertEquals(
            LoginResponseOutcome.Failure("用户名或密码错误，请重试"),
            classifyLoginResponse(HttpStatusCode.BadRequest, "MISMATCH"),
        )
        assertEquals(
            LoginResponseOutcome.Failure("用户名或密码错误，请重试"),
            classifyLoginResponse(HttpStatusCode.Unauthorized, ""),
        )
        assertEquals(
            LoginResponseOutcome.Failure("请求参数错误，请重试"),
            classifyLoginResponse(HttpStatusCode.BadRequest, "INVALID"),
        )
        assertEquals(
            LoginResponseOutcome.Failure("请求过于频繁，请稍后再试"),
            classifyLoginResponse(HttpStatusCode.TooManyRequests, ""),
        )
        listOf(
            HttpStatusCode.InternalServerError,
            HttpStatusCode.BadGateway,
            HttpStatusCode.ServiceUnavailable,
        ).forEach { serverError ->
            assertEquals(
                LoginResponseOutcome.Failure("服务器出错，请稍后再试"),
                classifyLoginResponse(serverError, ""),
            )
        }
        assertEquals(
            LoginResponseOutcome.Failure("登录失败（404），请重试"),
            classifyLoginResponse(HttpStatusCode.NotFound, ""),
        )
    }

    @Test
    fun `cached login clears cache and user state and shows expired prompt on 401`() = runTest {
        CFQServer.client = HttpClient(MockEngine {
            respond(
                content = "Unauthorized",
                status = HttpStatusCode.Unauthorized,
                headers = headersOf(HttpHeaders.ContentType, "text/plain"),
            )
        })

        val store = PreferenceDataStoreFactory.create(
            scope = backgroundScope,
            produceFile = { tempFolder.newFile("auth_401.preferences_pb") },
        )
        AuthCacheStore.saveCredentials(store, token = "expired-token", username = "alice", isPremium = true)

        val viewModel = LoginPageViewModel()
        var loggedIn = true
        val snackbarMessages = mutableListOf<String>()
        val otherExceptions = mutableListOf<Exception>()

        viewModel.performCachedLogin(
            token = "expired-token",
            username = "alice",
            readCachedPremium = { AuthCacheStore.read(store).isPremium },
            onPremiumResolved = { AuthCacheStore.savePremium(store, it) },
            clearCache = { AuthCacheStore.clear(store) },
            loadUserData = { error("Should not load user data after 401") },
            setLoggedIn = { loggedIn = it },
            showExpiredMessage = { snackbarMessages += it },
            onOtherException = { otherExceptions += it },
        )

        val cachedAfter = AuthCacheStore.read(store)
        assertEquals("", cachedAfter.token)
        assertEquals("", cachedAfter.username)
        assertFalse(cachedAfter.isPremium)
        assertEquals("", user.token)
        assertFalse(user.isPremium)
        assertFalse(loggedIn)
        assertEquals(UIState.Pending, viewModel.loginUiState.value.loginState)
        assertEquals(listOf("登录已过期，请重新登录"), snackbarMessages)
        assertTrue("InvalidTokenException must not be forwarded to Crashlytics handler", otherExceptions.isEmpty())
    }

    @Test
    fun `cached login keeps token and cached isPremium on network error`() = runTest {
        CFQServer.client = HttpClient(MockEngine {
            throw IOException("offline")
        })

        val store = PreferenceDataStoreFactory.create(
            scope = backgroundScope,
            produceFile = { tempFolder.newFile("auth_offline.preferences_pb") },
        )
        AuthCacheStore.saveCredentials(store, token = "cached-token", username = "alice", isPremium = true)

        val viewModel = LoginPageViewModel()
        var loggedIn = false
        val snackbarMessages = mutableListOf<String>()
        val otherExceptions = mutableListOf<Exception>()

        viewModel.performCachedLogin(
            token = "cached-token",
            username = "alice",
            readCachedPremium = { AuthCacheStore.read(store).isPremium },
            onPremiumResolved = { AuthCacheStore.savePremium(store, it) },
            clearCache = { AuthCacheStore.clear(store) },
            loadUserData = { },
            setLoggedIn = { loggedIn = it },
            showExpiredMessage = { snackbarMessages += it },
            onOtherException = { otherExceptions += it },
        )

        val cachedAfter = AuthCacheStore.read(store)
        assertEquals("cached-token", cachedAfter.token)
        assertEquals("alice", cachedAfter.username)
        assertTrue(cachedAfter.isPremium)
        assertTrue(user.isPremium)
        assertTrue(loggedIn)
        assertEquals(UIState.Pending, viewModel.loginUiState.value.loginState)
        assertTrue(snackbarMessages.isEmpty())
        assertTrue(otherExceptions.isEmpty())
    }

    @Test
    fun `cached login updates cachedIsPremium when apiUserInfo resolves and clear removes it`() = runTest {
        val futureUntil = Clock.System.now().epochSeconds + 3600L
        val info = UserInfo(
            id = 7L,
            username = "alice",
            password = "",
            premiumUntil = futureUntil,
            bindQQ = "",
            createdAt = 1L,
            lastLogin = 2L,
        )
        CFQServer.client = HttpClient(MockEngine { request ->
            when (request.url.encodedPath) {
                "/api/user/info" -> respond(
                    content = Json.encodeToString(info),
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, "application/json"),
                )
                else -> respond(
                    content = "",
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, "text/plain"),
                )
            }
        })

        val store = PreferenceDataStoreFactory.create(
            scope = backgroundScope,
            produceFile = { tempFolder.newFile("auth_resolve.preferences_pb") },
        )
        AuthCacheStore.saveCredentials(store, token = "cached-token", username = "alice", isPremium = false)

        val viewModel = LoginPageViewModel()
        var loggedIn = false

        viewModel.performCachedLogin(
            token = "cached-token",
            username = "alice",
            readCachedPremium = { AuthCacheStore.read(store).isPremium },
            onPremiumResolved = { AuthCacheStore.savePremium(store, it) },
            clearCache = { AuthCacheStore.clear(store) },
            loadUserData = { },
            setLoggedIn = { loggedIn = it },
            showExpiredMessage = { },
            onOtherException = { throw it },
        )

        assertTrue(loggedIn)
        assertTrue(user.isPremium)
        assertTrue(AuthCacheStore.read(store).isPremium)

        AuthCacheStore.clear(store)
        val cleared = AuthCacheStore.read(store)
        assertEquals("", cleared.token)
        assertEquals("", cleared.username)
        assertFalse(cleared.isPremium)
    }
}
