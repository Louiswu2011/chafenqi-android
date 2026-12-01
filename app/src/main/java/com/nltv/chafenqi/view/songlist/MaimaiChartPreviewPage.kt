package com.nltv.chafenqi.view.songlist

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.nltv.chafenqi.BuildConfig
import com.nltv.chafenqi.ChafenqiApplication

/** Prototype page: plays a bundled sample chart in a WebView. Debug builds only (see SongDetailPage). */
@Composable
fun MaimaiChartPreviewPage(
    index: Int,
    levelIndex: Int,
    navController: NavController
) {
    val music = remember(index) {
        ChafenqiApplication.getRepository().maimaiMusicList.value.getOrNull(index)
    }
    val type = music?.let { MaimaiChartPreviewLogic.normalizeType(it.type) }
    var errorText by remember { mutableStateOf<String?>(null) }

    if (music == null || type == null) {
        PreviewError(
            text = if (music == null) "找不到该曲目" else "不支持的谱面类型：${music.type}",
            onBack = { navController.navigateUp() }
        )
        return
    }

    val url = remember(music.musicId, type, levelIndex) {
        MaimaiChartPreviewLogic.buildUrl(music.musicId, type, levelIndex, debug = BuildConfig.DEBUG)
    }

    BackHandler { navController.navigateUp() }

    Box(Modifier.fillMaxSize()) {
        ChartPlayerWebView(
            url = url,
            onMessage = { msg ->
                when (msg) {
                    PlayerMessage.Close -> navController.navigateUp()
                    is PlayerMessage.Error -> errorText = msg.message.ifBlank { "预览出错" }
                    PlayerMessage.Ready, is PlayerMessage.Bench -> Unit
                }
            },
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
        )
        errorText?.let { text ->
            PreviewError(text = text, onBack = { navController.navigateUp() })
        }
    }
}

@Composable
private fun PreviewError(text: String, onBack: () -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            .safeDrawingPadding(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(text = text, color = MaterialTheme.colorScheme.error)
            TextButton(onClick = onBack) { Text("返回") }
        }
    }
}
