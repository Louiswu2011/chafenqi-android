package com.nltv.chafenqi.tile

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.ClipboardManager
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.util.Log
import android.widget.Toast
import androidx.core.net.toUri
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.preference.PreferenceManager
import com.nltv.chafenqi.cacheStore
import com.nltv.chafenqi.updater.ChafenqiProxy
import com.nltv.chafenqi.updater.ProxyState
import com.nltv.chafenqi.updater.buildUploadLink
import com.nltv.chafenqi.updater.sensitiveClipData
import com.nltv.chafenqi.view.updater.PORTAL_ADDRESS
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.zhanghai.compose.preference.getPreferenceFlow

class UpdaterTileService : TileService() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var listenJob: Job? = null

    override fun onStartListening() {
        super.onStartListening()
        refreshTile(ProxyState.instance.running.value)
        listenJob?.cancel()
        listenJob = serviceScope.launch {
            ProxyState.instance.running.collect { refreshTile(it) }
        }
    }

    override fun onStopListening() {
        listenJob?.cancel()
        listenJob = null
        super.onStopListening()
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun refreshTile(running: Boolean) {
        val tile = qsTile ?: return
        tile.label = "传分代理"
        tile.contentDescription = tile.label
        tile.state = if (running) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.updateTile()
    }

    override fun onClick() {
        super.onClick()
        if (ProxyState.instance.running.value) {
            ChafenqiProxy.stop(applicationContext)
            return
        }
        val prepareIntent = VpnService.prepare(applicationContext)
        if (prepareIntent != null) {
            // First time: only ask for permission, the user taps the tile again afterwards.
            launchAndCollapse(prepareIntent)
        } else {
            ChafenqiProxy.start(applicationContext)
            doExtraActions()
        }
    }

    // The Intent overload is only used below API 34, where the PendingIntent one does not exist.
    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun launchAndCollapse(intent: Intent) {
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                val pendingIntent = PendingIntent.getActivity(
                    applicationContext,
                    0,
                    intent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
                startActivityAndCollapse(pendingIntent)
            } else {
                intent.flags = intent.flags or Intent.FLAG_ACTIVITY_NEW_TASK
                @Suppress("DEPRECATION")
                startActivityAndCollapse(intent)
            }
        } catch (e: Exception) {
            Log.e("TileService", "Cannot launch activity, error: $e")
        }
    }

    private fun doExtraActions() {
        serviceScope.launch {
            val settings =
                PreferenceManager.getDefaultSharedPreferences(applicationContext).getPreferenceFlow()
            val token = withContext(Dispatchers.IO) {
                applicationContext.cacheStore.data.first()[stringPreferencesKey("cachedToken")]
            }

            val qsInheritBaseSettings = settings.value.get<Boolean>("qsInheritBaseSettings")
            val qsCopyTargetGame = settings.value.get<Int>("qsCopyTargetGame") ?: 0
            val qsCopyToClipboard = settings.value.get<Boolean>("qsCopyToClipboard")
            val qsShouldForward = settings.value.get<Boolean>("qsShouldForward")
            val qsShouldAutoJump = settings.value.get<Boolean>("qsShouldAutoJump")

            val updaterShouldForward = settings.value.get<Boolean>("uploadShouldForward")
            val updaterShouldAutoJump = settings.value.get<Boolean>("uploadShouldAutoJump")

            val autoJump: Boolean
            val syncToFish: Int

            if (qsInheritBaseSettings != false) {
                autoJump = qsShouldAutoJump ?: false
                syncToFish = if (qsShouldForward == true) 1 else 0
            } else {
                autoJump = updaterShouldAutoJump ?: false
                syncToFish = if (updaterShouldForward == true) 1 else 0
            }

            if (qsCopyToClipboard == true) {
                val link = buildUploadLink(PORTAL_ADDRESS, qsCopyTargetGame, token, syncToFish)
                if (link == null) {
                    Toast.makeText(applicationContext, "请先打开 App 登录", Toast.LENGTH_SHORT).show()
                } else {
                    val clipboardManager =
                        applicationContext.getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                    clipboardManager.setPrimaryClip(sensitiveClipData("传分链接", link))
                }
            }

            if (autoJump) {
                launchAndCollapse(Intent(Intent.ACTION_VIEW, "weixin://".toUri()))
            }
        }
    }
}
