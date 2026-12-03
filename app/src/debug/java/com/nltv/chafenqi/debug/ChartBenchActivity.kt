package com.nltv.chafenqi.debug

import android.os.Bundle
import android.util.Log
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import com.nltv.chafenqi.ui.theme.ChafenqiTheme
import com.nltv.chafenqi.view.songlist.ChartPlayerWebView
import com.nltv.chafenqi.view.songlist.MaimaiChartPreviewLogic
import com.nltv.chafenqi.view.songlist.PlayerMessage
import java.io.File

private const val TAG = "CHART_BENCH"
private const val LOG_CHUNK = 3000

/** Debug-only: runs the chart player's auto bench on a bundled sample chart and logs / saves the report. */
class ChartBenchActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val scale = if (intent.hasExtra("scale")) intent.getFloatExtra("scale", 0f).toDouble().takeIf { it > 0 } else null
        val url = MaimaiChartPreviewLogic.buildUrl(
            musicId = 900002, type = "DX", levelIndex = 3, bench = true, scale = scale
        )
        Log.i(TAG, "start $url")

        setContent {
            ChafenqiTheme {
                ChartPlayerWebView(
                    url = url,
                    onMessage = ::onPlayerMessage,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }

    private fun onPlayerMessage(msg: PlayerMessage) {
        when (msg) {
            is PlayerMessage.Bench -> {
                val json = msg.reportJson
                json.chunked(LOG_CHUNK).forEachIndexed { i, part -> Log.i(TAG, "[$i] $part") }
                val file = File(filesDir, "chart-bench-${System.currentTimeMillis()}.json")
                file.writeText(json)
                Log.i(TAG, "saved ${file.absolutePath}")
            }
            is PlayerMessage.Error -> Log.e(TAG, "player error: ${msg.message}")
            PlayerMessage.Ready, PlayerMessage.Close -> Log.i(TAG, "player $msg")
        }
    }
}
