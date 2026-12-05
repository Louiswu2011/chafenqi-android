package com.nltv.chafenqi.view.settings

import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil3.annotation.ExperimentalCoilApi
import coil3.imageLoader
import com.nltv.chafenqi.BuildConfig
import com.nltv.chafenqi.R
import com.nltv.chafenqi.cacheStore
import com.nltv.chafenqi.networking.CFQServer
import com.nltv.chafenqi.networking.InvalidTokenException
import com.nltv.chafenqi.ChafenqiApplication
import com.nltv.chafenqi.storage.user.AuthCacheStore
import com.nltv.chafenqi.storage.user.CFQUser
import com.nltv.chafenqi.tile.UpdaterTileService
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.format
import kotlinx.datetime.format.FormatStringsInDatetimeFormats
import kotlinx.datetime.format.byUnicodePattern
import kotlinx.datetime.toLocalDateTime
import java.util.concurrent.Executor
import kotlin.time.ExperimentalTime

data class SettingsUiState(
    val sponsorList: List<String> = listOf(),
    val membershipStatus: String = ""
)

data class DeveloperInfo(
    val name: String = "",
    val contribution: String = ""
)

val DEVELOPERS = listOf(
    DeveloperInfo("louiswu2011", "主程序"),
    DeveloperInfo("0Shu", "美术支持"),
    DeveloperInfo("C.C.Duck", "配色方案"),
    DeveloperInfo("SoreHait", "技术支持"),
    DeveloperInfo("Diving-Fish", "舞萌DX数据支持"),
    DeveloperInfo("bakapiano", "国服代理传分方案"),
    DeveloperInfo("sdvx.in", "中二节奏谱面数据")
)

val GAME_LIST = listOf(
    "中二节奏NEW",
    "舞萌DX"
)

class SettingsPageViewModel : ViewModel() {
    private val _uiState = MutableStateFlow(SettingsUiState())
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    var showLogoutAlert by mutableStateOf(false)
    var showReloadListAlert by mutableStateOf(false)
    var showClearCacheAlert by mutableStateOf(false)

    var isReloadingList by mutableStateOf(false)
    var diskCacheSize by mutableStateOf("")

    val user = CFQUser.getInstance()
    val username = user.username
    val token = user.token
    val bindQQ = user.remoteOptions.bindQQ

    var fishTokenState by mutableStateOf(user.remoteOptions.fishToken)
        private set

    var bindQQState by mutableStateOf(user.remoteOptions.bindQQ)
        private set

    fun updateFishTokenState(newToken: String) {
        user.remoteOptions.fishToken = newToken
        fishTokenState = newToken
    }

    fun updateBindQQState(newQQ: String) {
        user.remoteOptions.bindQQ = newQQ
        bindQQState = newQQ
    }

    suspend fun isAppVersionLatest(): Boolean {
        val versionData = CFQServer.apiFetchLatestVersion()
        val fullVersionString = BuildConfig.VERSION_NAME
        val versionCode = fullVersionString.split(" ")[0]
        val buildNumber = fullVersionString.split(" ")[1]
            .removePrefix("(")
            .removeSuffix(")")
            .toInt()
        return versionData.isLatest(versionCode, buildNumber)
    }

    fun updateSponsorList() {
        viewModelScope.launch {
            _uiState.update { currentValue ->
                currentValue.copy(
                    sponsorList = CFQServer.statSponsorList()
                )
            }
        }
    }

    @OptIn(FormatStringsInDatetimeFormats::class, ExperimentalTime::class)
    fun updateUserPremiumTime() {
        viewModelScope.launch {
            val time = try {
                CFQServer.apiCheckPremiumTime(user.token)
            } catch (e: CancellationException) {
                throw e
            } catch (_: InvalidTokenException) {
                return@launch
            }
            val nowInstant = Clock.System.now()
            val premiumInstant = Instant.fromEpochSeconds(time)
            val dateString = premiumInstant
                .toLocalDateTime(TimeZone.currentSystemDefault())
                .format(LocalDateTime.Format { byUnicodePattern("yyyy-MM-dd") })

            val statusString = if (premiumInstant > nowInstant) {
                "有效期至$dateString"
            } else {
                "已于${dateString}过期"
            }

            _uiState.update { currentValue ->
                currentValue.copy(
                    membershipStatus = statusString
                )
            }
        }
    }

    suspend fun clearCachedCredentials(context: Context): Boolean =
        try {
            AuthCacheStore.clear(context.cacheStore)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("SettingsPageViewModel", "Failed to clear credentials from cache.")
            false
        }

    fun clearCoilCache(context: Context) {
        val imageLoader = context.imageLoader
        val diskCache = imageLoader.diskCache
        val memoryCache = imageLoader.memoryCache

        diskCache?.clear()
        memoryCache?.clear()
        getCoilDiskCacheSize(context)
    }

    fun getCoilDiskCacheSize(context: Context) {
        val diskCache = context.imageLoader.diskCache
        diskCacheSize = when (val sizeInBytes = diskCache?.size ?: 0) {
            in 1..1024 -> {
                "${sizeInBytes}B"
            }

            in 1025..1024 * 1024 -> {
                "${String.format("%.2f", sizeInBytes / 1024f)}KB"
            }

            in 1024 * 1024 + 1..1024 * 1024 * 1024 -> {
                "${String.format("%.2f", sizeInBytes / 1024f / 1024f)}MB"
            }

            in 1024 * 1024 * 1024 + 1..Long.MAX_VALUE -> {
                "${String.format("%.2f", sizeInBytes / 1024f / 1024f / 1024f)}GB"
            }

            else -> {
                ""
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    fun requestAddTile(context: Context) {
        val statusBarManager = context.getSystemService(StatusBarManager::class.java)
        statusBarManager.requestAddTileService(
            ComponentName(context, UpdaterTileService::class.java),
            "传分代理",
            Icon.createWithResource(context, R.drawable.tile_upload_icon),
            Executor { }
        ) { }
    }

}