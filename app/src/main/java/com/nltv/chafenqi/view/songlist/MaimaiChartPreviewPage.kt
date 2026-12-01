package com.nltv.chafenqi.view.songlist

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.navigation.NavController
import androidx.webkit.WebViewAssetLoader
import java.io.ByteArrayInputStream
import java.io.IOException
import com.nltv.chafenqi.BuildConfig
import com.nltv.chafenqi.ChafenqiApplication

private const val BRIDGE_NAME = "ChartPlayerAndroid"

/** Prototype page: plays a bundled sample chart in a WebView. Debug builds only (see SongDetailPage). */
@SuppressLint("SetJavaScriptEnabled")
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

    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val url = remember(music.musicId, type, levelIndex) {
        MaimaiChartPreviewLogic.buildUrl(music.musicId, type, levelIndex, debug = BuildConfig.DEBUG)
    }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val webView = remember {
        WebView(context).also { it.setBackgroundColor(android.graphics.Color.BLACK) }
    }
    // The back stack entry may be popped from the JS thread callback; always go through the main thread.
    val onClose = { navController.navigateUp(); Unit }

    BackHandler { navController.navigateUp() }

    DisposableEffect(webView) {
        val assetLoader = WebViewAssetLoader.Builder()
            .setDomain(MaimaiChartPreviewLogic.ASSET_HOST)
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(context))
            .build()

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mediaPlaybackRequiresUserGesture = false
            cacheMode = WebSettings.LOAD_NO_CACHE
        }
        webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView,
                request: WebResourceRequest
            ): WebResourceResponse? =
                serveAudioWithRange(context, request) ?: assetLoader.shouldInterceptRequest(request.url)

            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest
            ): Boolean = request.url.host != MaimaiChartPreviewLogic.ASSET_HOST

            override fun onReceivedHttpError(
                view: WebView,
                request: WebResourceRequest,
                errorResponse: WebResourceResponse
            ) {
                if (request.isForMainFrame) errorText = "播放器资源缺失"
            }

            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: WebResourceError
            ) {
                if (request.isForMainFrame) errorText = "播放器加载失败"
            }
        }
        webView.addJavascriptInterface(object {
            @JavascriptInterface
            fun postMessage(json: String) {
                // Runs on a WebView binder thread; hop to the main thread.
                mainHandler.post {
                    when (val msg = MaimaiChartPreviewLogic.parseMessage(json)) {
                        PlayerMessage.Close -> onClose()
                        is PlayerMessage.Error -> errorText = msg.message.ifBlank { "预览出错" }
                        PlayerMessage.Ready, null -> Unit
                    }
                }
            }
        }, BRIDGE_NAME)
        webView.loadUrl(url)

        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> {
                    webView.evaluateJavascript("window.chartPlayer && chartPlayer.pause()", null)
                    webView.onPause()
                }
                Lifecycle.Event.ON_RESUME -> webView.onResume()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            mainHandler.removeCallbacksAndMessages(null)
            webView.evaluateJavascript("window.chartPlayer && chartPlayer.destroy()", null)
            webView.removeJavascriptInterface(BRIDGE_NAME)
            webView.loadUrl("about:blank")
            webView.destroy()
        }
    }

    Box(Modifier.fillMaxSize()) {
        AndroidView(
            factory = { webView },
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
        )
        errorText?.let { text ->
            PreviewError(text = text, onBack = { navController.navigateUp() })
        }
    }
}

/**
 * AssetsPathHandler ignores `Range` and always answers 200 with the whole file, which makes Chromium treat
 * the audio as unseekable. Serve .wav assets ourselves with 200/206/416 and `Accept-Ranges`.
 */
private fun serveAudioWithRange(context: Context, request: WebResourceRequest): WebResourceResponse? {
    val path = request.url.path ?: return null
    if (!path.startsWith("/assets/chart-player/") || !path.endsWith(".wav")) return null
    val bytes = try {
        context.assets.open(path.removePrefix("/assets/")).use { it.readBytes() }
    } catch (e: IOException) {
        return null
    }
    val total = bytes.size.toLong()
    val rangeHeader = request.requestHeaders.entries
        .firstOrNull { it.key.equals("Range", ignoreCase = true) }?.value
    val range = rangeHeader?.let { ByteRangeParser.parse(it, total) }
    val headers = mutableMapOf("Accept-Ranges" to "bytes")
    return when (range) {
        null -> {
            headers["Content-Length"] = total.toString()
            WebResourceResponse("audio/wav", null, 200, "OK", headers, ByteArrayInputStream(bytes))
        }
        ByteRangeParser.Unsatisfiable -> {
            headers["Content-Range"] = "bytes */$total"
            WebResourceResponse("audio/wav", null, 416, "Range Not Satisfiable", headers, ByteArrayInputStream(ByteArray(0)))
        }
        is ByteRange -> {
            headers["Content-Range"] = range.contentRange(total)
            headers["Content-Length"] = range.length.toString()
            WebResourceResponse(
                "audio/wav", null, 206, "Partial Content", headers,
                ByteArrayInputStream(bytes, range.start.toInt(), range.length.toInt())
            )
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
