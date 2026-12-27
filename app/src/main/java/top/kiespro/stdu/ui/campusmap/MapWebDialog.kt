package top.kiespro.stdu.ui.campusmap

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.view.ViewGroup.LayoutParams
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import top.kiespro.stdu.data.campusmap.CampusMapRepository
import top.kiespro.stdu.ui.theme.BrandAccentText
import top.kiespro.stdu.ui.theme.InkDark

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun MapWebDialog(url: String, close: () -> Unit) {
    var failed by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    MapDialog("在线 3D 地图", close) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (failed) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("在线地图加载失败，仍可使用离线平面图", color = InkDark)
                    TextButton(onClick = { loading = true; failed = false }) { Text("重新加载", color = BrandAccentText) }
                    TextButton(onClick = close) { Text("返回离线地图", color = BrandAccentText) }
                }
            } else {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { context ->
                        WebView(context).apply {
                            // WRAP_CONTENT can produce a zero-height CSS viewport before the first layout.
                            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
                            settings.apply {
                                javaScriptEnabled = true
                                useWideViewPort = true
                                loadWithOverviewMode = true
                                allowFileAccess = false
                                allowContentAccess = false
                                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                                setGeolocationEnabled(false)
                            }
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                    val uri = request.url
                                    return uri.scheme != "https" || uri.host != CampusMapRepository.HOST ||
                                        uri.path?.startsWith("/map/") != true
                                }
                                override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                                    loading = true
                                }
                                override fun onPageFinished(view: WebView, url: String) {
                                    loading = false
                                }
                                override fun onReceivedError(view: WebView, req: WebResourceRequest, error: WebResourceError) {
                                    if (req.isForMainFrame) failed = true
                                }
                                override fun onReceivedHttpError(view: WebView, req: WebResourceRequest, res: WebResourceResponse) {
                                    if (req.isForMainFrame) failed = true
                                }
                            }
                            loadUrl(url)
                        }
                    },
                    onRelease = {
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
