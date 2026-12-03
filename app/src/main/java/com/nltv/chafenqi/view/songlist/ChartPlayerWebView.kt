package com.nltv.chafenqi.view.songlist

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.view.ViewGroup
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.webkit.WebViewAssetLoader
import java.io.ByteArrayInputStream
import java.io.IOException

private const val BRIDGE_NAME = "ChartPlayerAndroid"

/**
 * Hosts the bundled chart player (assets/chart-player) in a WebView: asset loader, audio Range support,
 * the `ChartPlayerAndroid` JS bridge, pause on ON_PAUSE and release on dispose.
 *
 * [onMessage] is always called on the main thread. Page load failures are reported as [PlayerMessage.Error].
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ChartPlayerWebView(
    url: String,
    onMessage: (PlayerMessage) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentOnMessage by rememberUpdatedState(onMessage)
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val webView = remember {
        WebView(context).also {
            // AndroidView defaults to WRAP_CONTENT, which makes WebView lay the page out with a 0px
            // initial containing block (html/body height: 100% collapse, black screen).
            it.layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            it.setBackgroundColor(android.graphics.Color.BLACK)
        }
    }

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
                if (request.isForMainFrame) currentOnMessage(PlayerMessage.Error("播放器资源缺失"))
            }

            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: WebResourceError
            ) {
                if (request.isForMainFrame) currentOnMessage(PlayerMessage.Error("播放器加载失败"))
            }
        }
        webView.addJavascriptInterface(object {
            @JavascriptInterface
            fun postMessage(json: String) {
                // Runs on a WebView binder thread; hop to the main thread.
                mainHandler.post {
                    MaimaiChartPreviewLogic.parseMessage(json)?.let { currentOnMessage(it) }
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

    AndroidView(factory = { webView }, modifier = modifier)
}

/**
 * AssetsPathHandler ignores `Range` and always answers 200 with the whole file, which makes Chromium treat
 * the audio as unseekable. Serve .wav assets ourselves with 200/206/416 and `Accept-Ranges`.
 */
internal fun serveAudioWithRange(context: Context, request: WebResourceRequest): WebResourceResponse? {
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
