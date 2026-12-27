package top.kiespro.stdu.ui.campusmap

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.view.ViewGroup.LayoutParams
import android.webkit.JavascriptInterface
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import top.kiespro.stdu.data.campusmap.CampusMapRepository
import top.kiespro.stdu.ui.theme.BrandAccentText
import top.kiespro.stdu.ui.theme.CardWhite
import top.kiespro.stdu.ui.theme.InkDark
import top.kiespro.stdu.ui.theme.InkMid
import top.kiespro.stdu.ui.theme.SageBg

private class MapJsHostBridge(
    private val webViewRef: () -> WebView?,
    private val onEvent: (MapWebEvent) -> Unit,
) {
    @JavascriptInterface
    fun postMessage(payload: String?) {
        if (payload.isNullOrEmpty() || payload.length > 8192) return
        val view = webViewRef() ?: return
        view.post {
            if (!CampusMapRepository.isTrustedMapUri(view.url)) return@post
            parseMapWebEvent(payload)?.let(onEvent)
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun MapWebView(
    url: String,
    controller: MapBridgeController,
    onEvent: (MapWebEvent) -> Unit,
    onLegacyDetected: (Boolean) -> Unit,
    onLink: (String) -> Unit,
    onPlan: (String) -> Unit,
    close: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val latestEvent by rememberUpdatedState(onEvent)
    val latestLegacy by rememberUpdatedState(onLegacyDetected)
    val share by rememberUpdatedState(onLink)
    val offline by rememberUpdatedState(onPlan)
    val background = SageBg.toArgb()
    var failed by remember(url) { mutableStateOf(false) }
    var loading by remember(url) { mutableStateOf(true) }
    var reloadKey by remember(url) { mutableIntStateOf(0) }

    key(url, reloadKey) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (failed) {
                Column(
                    Modifier.padding(24.dp).background(CardWhite, RoundedCornerShape(20.dp)).padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text("在线 3D 地图加载失败", color = InkDark, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                    Text("离线搜索、2D 平面图与路线规划仍可正常使用", color = InkMid, fontSize = 13.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { loading = true; failed = false; reloadKey++ }) {
                            Text("重新加载", color = BrandAccentText)
                        }
                        TextButton(onClick = close) {
                            Text("切换离线 2D", color = BrandAccentText)
                        }
                    }
                }
            } else {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { context ->
                        var self: WebView? = null
                        WebView(context).apply {
                            self = this
                            // WRAP_CONTENT can produce a zero-height CSS viewport before the first layout.
                            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
                            setBackgroundColor(background)
                            settings.apply {
                                javaScriptEnabled = true
                                domStorageEnabled = true
                                useWideViewPort = true
                                loadWithOverviewMode = true
                                allowFileAccess = false
                                allowContentAccess = false
                                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                                setGeolocationEnabled(false)
                            }
                            addJavascriptInterface(
                                MapJsHostBridge({ self }) { event ->
                                    if (event is MapWebEvent.Ready) {
                                        latestLegacy(false)
                                        controller.markReady()
                                    }
                                    latestEvent(event)
                                },
                                "StduMapHost",
                            )
                            controller.attach(this)
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                    val uri = request.url
                                    if (uri.scheme != "https" || uri.host != CampusMapRepository.HOST ||
                                        uri.path != "/map/" || uri.port !in listOf(-1, 443)
                                    ) return true
                                    if (request.isForMainFrame && uri.getQueryParameter("native2d") == "1") {
                                        offline(uri.toString())
                                        return true
                                    }
                                    return false
                                }

                                override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                                    CampusMapRepository.shareLink(url)?.let(share)
                                }

                                override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                                    loading = true
                                    controller.resetReady()
                                    latestLegacy(false)
                                }

                                override fun onPageFinished(view: WebView, url: String) {
                                    loading = false
                                    if (!CampusMapRepository.isTrustedMapUri(url)) {
                                        failed = true
                                        return
                                    }
                                    // Distinguish hybrid canvas bridge, legacy shell=app map, and non-map error pages.
                                    view.evaluateJavascript(
                                        "(function(){if(window.CampusMapBridge||window.__stduCanvasBridgePending)return 'bridge';if(document.getElementById('viewport'))return 'legacy';return 'invalid'})()",
                                    ) { result ->
                                        when (result) {
                                            "\"bridge\"" -> latestLegacy(false)
                                            "\"legacy\"" -> latestLegacy(true)
                                            else -> {
                                                view.clearCache(true)
                                                latestLegacy(false)
                                                failed = true
                                            }
                                        }
                                    }
                                }

                                override fun onReceivedError(view: WebView, req: WebResourceRequest, error: WebResourceError) {
                                    if (req.isForMainFrame) failed = true
                                }

                                override fun onReceivedHttpError(view: WebView, req: WebResourceRequest, res: WebResourceResponse) {
                                    if (req.isForMainFrame) failed = true
                                }
                            }
                            loadUrl(url, mapOf("Cache-Control" to "no-cache"))
                        }
                    },
                    onRelease = {
                        controller.detach(it)
                        it.removeJavascriptInterface("StduMapHost")
                        it.stopLoading()
                        it.webViewClient = WebViewClient()
                        it.loadUrl("about:blank")
                        it.destroy()
                    },
                )
                if (loading) CircularProgressIndicator(color = BrandAccentText)
            }
        }
    }
}
