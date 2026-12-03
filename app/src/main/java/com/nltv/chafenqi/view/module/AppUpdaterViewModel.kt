package com.nltv.chafenqi.view.module

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.annotation.MainThread
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nltv.chafenqi.BuildConfig
import com.nltv.chafenqi.networking.CFQServer
import io.ktor.client.call.body
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.HttpStatement
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

internal sealed interface AppDownloadState {
    data object Idle : AppDownloadState
    data class Downloading(val progress: Float?) : AppDownloadState
    data class Failed(val error: Exception) : AppDownloadState
}

class AppUpdaterViewModel : ViewModel() {
    private val _downloadState = MutableStateFlow<AppDownloadState>(AppDownloadState.Idle)
    internal val downloadState = _downloadState.asStateFlow()
    private var downloadJob: Job? = null

    var showConfirmDialog by mutableStateOf(false)
        private set

    var latestVersionCode = ""
    var latestBuildNumber = 0
    private val currentVersionString = BuildConfig.VERSION_NAME
    val currentVersionCode = currentVersionString.split(" ")[0]
    val currentBuildNumber = currentVersionString.split(" ")[1]
        .removePrefix("(")
        .removeSuffix(")")
        .toInt()

    @MainThread
    fun startUpdate(context: Context) {
        val appContext = context.applicationContext
        startUpdate(
            cacheDirectory = appContext.cacheDir,
            ioDispatcher = Dispatchers.IO,
            updateRequest = {
                CFQServer.client.prepareGet("${CFQServer.defaultPath}/api/resource/app/android/latest")
            }
        ) { install(appContext, it) }
    }

    @MainThread
    internal fun startUpdate(
        cacheDirectory: File,
        ioDispatcher: CoroutineDispatcher,
        updateRequest: suspend () -> HttpStatement,
        installApk: (File) -> Unit
    ) {
        if (downloadJob?.isCompleted == false) return
        showConfirmDialog = false

        downloadJob = viewModelScope.launch(start = CoroutineStart.LAZY) {
            _downloadState.value = AppDownloadState.Downloading(progress = null)
            var result: AppDownloadState = AppDownloadState.Idle
            var uninstalledApk: File? = null
            try {
                val apkFile = withContext(ioDispatcher) {
                    downloadApk(cacheDirectory, updateRequest).also { uninstalledApk = it }
                }
                ensureActive()
                installApk(apkFile)
                uninstalledApk = null
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                result = AppDownloadState.Failed(error)
            } finally {
                uninstalledApk?.let { file ->
                    withContext(NonCancellable + ioDispatcher) { file.delete() }
                }
                downloadJob = null
                _downloadState.value = result
            }
        }
        downloadJob?.start()
    }

    private suspend fun downloadApk(
        cacheDirectory: File,
        updateRequest: suspend () -> HttpStatement
    ): File {
        val part = Files.createTempFile(cacheDirectory.toPath(), "update-", ".part")
        try {
            updateRequest().execute { response ->
                if (response.status != HttpStatusCode.OK) {
                    throw IOException("Unexpected APK response status ${response.status}")
                }
                val length = response.headers[HttpHeaders.ContentLength]?.let { header ->
                    header.toLongOrNull()?.takeIf { it > 0 }
                        ?: throw IOException("Invalid APK content length")
                }
                _downloadState.value = AppDownloadState.Downloading(length?.let { 0f })
                val channel: ByteReadChannel = response.body()
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                var written = 0L
                Files.newOutputStream(part).buffered().use { output ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = channel.readAvailable(buffer)
                        if (count == -1) break
                        written += count
                        if (length != null && written > length) {
                            throw IOException("APK response exceeds its content length")
                        }
                        output.write(buffer, 0, count)
                        if (length != null) {
                            _downloadState.value = AppDownloadState.Downloading(written.toFloat() / length)
                        }
                    }
                    channel.closedCause?.let { throw it }
                }
                if (written == 0L || (length != null && written != length)) {
                    throw IOException("Incomplete APK response")
                }
            }

            currentCoroutineContext().ensureActive()
            val destination = part.resolveSibling(part.fileName.toString().removeSuffix(".part") + ".apk")
            return Files.move(part, destination, StandardCopyOption.ATOMIC_MOVE).toFile()
        } finally {
            Files.deleteIfExists(part)
        }
    }

    fun dismissConfirmation() {
        showConfirmDialog = false
    }

    fun dismissDownloadFailure() {
        if (_downloadState.value is AppDownloadState.Failed) {
            _downloadState.value = AppDownloadState.Idle
        }
    }

    private fun install(context: Context, file: File) {
        val apkUri = FileProvider.getUriForFile(context, "com.nltv.chafenqi.provider", file)
        val intent = Intent(Intent.ACTION_VIEW)
        intent.setDataAndType(
            apkUri,
            "application/vnd.android.package-archive"
        )
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(intent)
    }

    fun checkUpdates(snackbarHostState: SnackbarHostState, silent: Boolean = false) {
        if (downloadJob?.isCompleted == false) return

        viewModelScope.launch {
            val versionData = CFQServer.apiFetchLatestVersion()
            if (downloadJob?.isCompleted == false) return@launch
            Log.i(
                "AppUpdater",
                "Current version: $currentVersionCode (${currentBuildNumber}), latest version: ${versionData.androidVersionCode} (${versionData.androidBuild})"
            )
            if (!versionData.isLatest(currentVersionCode, currentBuildNumber)) {
                latestVersionCode = versionData.androidVersionCode
                latestBuildNumber = versionData.androidBuild.toIntOrNull() ?: 0
                showConfirmDialog = true
            } else {
                if (!silent) {
                    snackbarHostState.showSnackbar("当前已是最新版本")
                }
            }
        }
    }
}
