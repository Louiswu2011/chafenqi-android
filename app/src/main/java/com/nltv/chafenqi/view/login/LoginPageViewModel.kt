package com.nltv.chafenqi.view.login

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.util.Log
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.firebase.perf.metrics.AddTrace
import com.google.firebase.Firebase
import com.google.firebase.crashlytics.crashlytics
import com.nltv.chafenqi.CFQUserStateViewModel
import com.nltv.chafenqi.UIState
import com.nltv.chafenqi.cacheStore
import com.nltv.chafenqi.networking.CFQServer
import com.nltv.chafenqi.networking.CFQServerSideException
import com.nltv.chafenqi.networking.CredentialsMismatchException
import com.nltv.chafenqi.networking.InvalidTokenException
import com.nltv.chafenqi.networking.UserNotFoundException
import com.nltv.chafenqi.ChafenqiApplication
import com.nltv.chafenqi.storage.user.AuthCacheStore
import com.nltv.chafenqi.storage.user.CFQUser
import io.ktor.http.HttpStatusCode
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.net.ConnectException

internal sealed interface LoginResponseOutcome {
    data class Success(val token: String) : LoginResponseOutcome
    data class Failure(val message: String) : LoginResponseOutcome
}

internal fun classifyLoginResponse(
    status: HttpStatusCode,
    body: String,
): LoginResponseOutcome =
    when {
        status == HttpStatusCode.OK && body.isNotEmpty() -> {
            LoginResponseOutcome.Success(body)
        }
        status == HttpStatusCode.OK -> {
            LoginResponseOutcome.Failure("未知错误，请重试")
        }
        (status == HttpStatusCode.BadRequest && body == "MISMATCH") ||
            status == HttpStatusCode.Unauthorized -> {
            LoginResponseOutcome.Failure("用户名或密码错误，请重试")
        }
        status == HttpStatusCode.BadRequest -> {
            LoginResponseOutcome.Failure("请求参数错误，请重试")
        }
        status == HttpStatusCode.TooManyRequests -> {
            LoginResponseOutcome.Failure("请求过于频繁，请稍后再试")
        }
        status.value in 500..599 -> {
            LoginResponseOutcome.Failure("服务器出错，请稍后再试")
        }
        else -> {
            LoginResponseOutcome.Failure("登录失败（${status.value}），请重试")
        }
    }

class LoginPageViewModel : ViewModel() {
    data class LoginUiState(
        val loginState: UIState = UIState.Pending,
        val loginPromptText: String = ""
    )

    private var loginState = MutableStateFlow(LoginUiState())
    var user by mutableStateOf(CFQUser.getInstance())

    var loginUiState = loginState.asStateFlow()

    @AddTrace(name = "login_cached")
    @Suppress("UNUSED_PARAMETER")
    fun login(
        token: String,
        username: String,
        context: Context,
        shouldValidate: Boolean = true,
        userState: CFQUserStateViewModel,
        snackbarHostState: SnackbarHostState,
        loadFromCache: Boolean = true
    ) {
        viewModelScope.launch {
            performCachedLogin(
                token = token,
                username = username,
                readCachedPremium = { AuthCacheStore.read(context.cacheStore).isPremium },
                onPremiumResolved = { premium -> saveCachedPremium(context, premium) },
                clearCache = { clearCachedCredentials(context) },
                loadUserData = {
                    loadPostLoginData(context, shouldValidate, userState)
                },
                setLoggedIn = { userState.isLoggedIn = it },
                showExpiredMessage = { message -> snackbarHostState.showSnackbar(message) },
                onOtherException = { error -> loginExceptionHandler(context, snackbarHostState, error) },
            )
        }
    }

    internal suspend fun performCachedLogin(
        token: String,
        username: String,
        readCachedPremium: suspend () -> Boolean,
        onPremiumResolved: suspend (Boolean) -> Unit,
        clearCache: suspend () -> Unit,
        loadUserData: suspend () -> Unit,
        setLoggedIn: (Boolean) -> Unit,
        showExpiredMessage: suspend (String) -> Unit,
        onOtherException: suspend (Exception) -> Unit,
    ) {
        updateLoginState(UIState.Loading)
        updateLoginPromptText("登陆中...")

        try {
            val cachedIsPremium = readCachedPremium()
            user.createProfile(
                authToken = token,
                username = username,
                cachedIsPremium = cachedIsPremium,
                onPremiumStatusResolved = onPremiumResolved,
            )

            loadUserData()

            updateLoginState(UIState.Pending)
            setLoggedIn(true)
        } catch (e: CancellationException) {
            updateLoginState(UIState.Pending)
            throw e
        } catch (_: InvalidTokenException) {
            clearCache()
            user.clearProfile()
            setLoggedIn(false)
            updateLoginState(UIState.Pending)
            showExpiredMessage("登录已过期，请重新登录")
        } catch (e: Exception) {
            onOtherException(e)
        }
    }

    @AddTrace(name = "login_fresh")
    fun login(
        username: String,
        passwordHash: String,
        context: Context,
        shouldValidate: Boolean = true,
        userState: CFQUserStateViewModel,
        snackbarHostState: SnackbarHostState
    ) {
        updateLoginState(UIState.Loading)
        updateLoginPromptText("登陆中...")
        viewModelScope.launch {
            try {
                val (status, body) = CFQServer.authLogin(
                    username = username,
                    password = passwordHash
                )

                when (val outcome = classifyLoginResponse(status, body)) {
                    is LoginResponseOutcome.Failure -> {
                        updateLoginState(UIState.Pending)
                        snackbarHostState.showSnackbar(outcome.message)
                    }

                    is LoginResponseOutcome.Success -> {
                        println("Successfully logged in.")
                        user.createProfile(
                            authToken = outcome.token,
                            username = username,
                            cachedIsPremium = false,
                            onPremiumStatusResolved = { premium -> saveCachedPremium(context, premium) },
                        )

                        loadPostLoginData(context, shouldValidate, userState)
                        updateLoginState(UIState.Pending)
                        userState.isLoggedIn = true
                    }
                }
            } catch (e: CancellationException) {
                updateLoginState(UIState.Pending)
                throw e
            } catch (_: InvalidTokenException) {
                user.clearProfile()
                userState.isLoggedIn = false
                updateLoginState(UIState.Pending)
                snackbarHostState.showSnackbar("登录已过期，请重新登录")
            } catch (e: Exception) {
                loginExceptionHandler(context, snackbarHostState, e)
            }
        }
    }

    private suspend fun loadPostLoginData(
        context: Context,
        shouldValidate: Boolean,
        userState: CFQUserStateViewModel,
    ) {
        loadPersistentStorage(context, shouldValidate)

        updateLoginPromptText("加载舞萌DX数据...")
        userState.loadMaimaiData(context)

        updateLoginPromptText("加载中二节奏数据...")
        userState.loadChunithmData(context)
    }

    private suspend fun saveCachedPremium(context: Context, isPremium: Boolean) {
        try {
            AuthCacheStore.savePremium(context.cacheStore, isPremium)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("LoginPageViewModel", "Failed to save cachedIsPremium: $e")
        }
    }

    private suspend fun clearCachedCredentials(context: Context) {
        try {
            AuthCacheStore.clear(context.cacheStore)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("LoginPageViewModel", "Failed to clear cached credentials: $e")
        }
    }

    private suspend fun loginExceptionHandler(context: Context, snackbarHostState: SnackbarHostState, e: Exception) {
        updateLoginState(UIState.Pending)
        Log.e("LoginPageViewModel", "$e ${e::class.simpleName}")
        val result = when (e) {
            is UserNotFoundException, is CredentialsMismatchException -> {
                snackbarHostState.showSnackbar("用户名或密码错误",
                    withDismissAction = true,
                    actionLabel = "复制日志")
            }

            is CFQServerSideException -> {
                snackbarHostState.showSnackbar("服务器出错，请稍后再试",
                    withDismissAction = true,
                    actionLabel = "复制日志")
            }

            is ConnectException -> {
                snackbarHostState.showSnackbar("无法连接到服务器，请稍后再试",
                    withDismissAction = true,
                    actionLabel = "复制日志")
            }

            else -> {
                snackbarHostState.showSnackbar(
                    message = "未知错误: ${e.localizedMessage}",
                    withDismissAction = true,
                    actionLabel = "复制日志"
                )
            }
        }
        if (result == SnackbarResult.ActionPerformed) {
            try {
                val clipboardManager =
                    context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val clipData = ClipData.newPlainText(
                    "Exceptions",
                    "${e.message}\n${e.stackTraceToString()}"
                )
                clipboardManager.setPrimaryClip(clipData)
            } catch (e: Exception) {
                snackbarHostState.showSnackbar("复制日志失败")
            }
        }
        Firebase.crashlytics.apply { 
            setCustomKey("loginException", e::class.simpleName ?: "Unknown")
            setCustomKey("location", "LoginPageViewModel")
            recordException(e)
        }
    }

    private suspend fun loadPersistentStorage(context: Context, shouldValidate: Boolean) {
        updateLoginPromptText("加载歌曲列表...")
        val repo = ChafenqiApplication.getRepository()
        repo.refreshFromServer(shouldValidate = shouldValidate, context = context)
    }

    fun clearPersistentStorage(context: Context) {
        viewModelScope.launch {
            ChafenqiApplication.getRepository().clearAll()
        }
    }


    private fun updateLoginPromptText(newText: String) {
        loginState.update { state ->
            state.copy(
                loginState = state.loginState,
                loginPromptText = newText
            )
        }
    }

    private fun updateLoginState(newState: UIState) {
        loginState.update { state ->
            state.copy(
                loginState = newState,
                loginPromptText = state.loginPromptText
            )
        }
    }

    suspend fun getCachedCredentials(context: Context): List<String> {
        val credentials = AuthCacheStore.read(context.cacheStore)
        return listOf(credentials.token, credentials.username)
    }

}