package top.kiespro.stdu.ui.xuexitong

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import top.kiespro.stdu.ui.theme.BrandGreen
import kotlinx.coroutines.launch
import okhttp3.Cookie

/**
 * 内置 WebView 免登查看作业/任务详情。
 *
 * 1. 打开前把学习通分域 Cookie 铺进 WebView CookieManager，并在首请求附带 Cookie 请求头；
 * 2. 若学习通返回「请查看您的浏览器是否已经禁用cookie功能」伪 200 页面，
 *    自动用 OkHttp 已认证会话代拉页面 HTML 并通过 loadDataWithBaseURL 渲染；
 * 3. 只提供查看与原生交互，不代做也不代交作业。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun XuexitongWebViewDialog(
    title: String,
    url: String,
    cookies: List<Cookie>,
    cookieHeader: String,
    onFetchRawHtml: suspend (String) -> String,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val injectedCount = remember(url, cookies) {
        XuexitongWebCookies.injectToWebView(url, cookies)
    }

    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var progress by remember { mutableIntStateOf(0) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var fallbackUsed by remember(url) { mutableStateOf(false) }

    DisposableEffect(Unit) {
        onDispose {
            webViewRef?.apply {
                stopLoading()
                destroy()
            }
            webViewRef = null
        }
    }

    fun loadTarget(view: WebView) {
        errorText = null
        fallbackUsed = false
        XuexitongWebCookies.injectToWebView(url, cookies)
        if (cookieHeader.isNotBlank()) {
            view.loadUrl(url, mapOf("Cookie" to cookieHeader))
        } else {
            view.loadUrl(url)
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        BackHandler {
            val web = webViewRef
            if (web != null && web.canGoBack()) {
                web.goBack()
            } else {
                onDismiss()
            }
        }

        Column(
            Modifier
                .fillMaxSize()
                .background(NoticeBg)
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(NoticeCard)
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Outlined.Close, "关闭", tint = NoticeInk)
                }
                Text(
                    title.ifBlank { "作业详情" },
                    color = NoticeInk,
                    fontSize = 15.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { webViewRef?.let(::loadTarget) }) {
                    Icon(Icons.Outlined.Refresh, "刷新", tint = NoticeInk)
                }
                IconButton(onClick = {
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                    }
                }) {
                    Icon(Icons.Outlined.OpenInBrowser, "在浏览器打开", tint = NoticeInk)
                }
            }

            if (progress in 1..99) {
                LinearProgressIndicator(
                    progress = { progress / 100f },
                    modifier = Modifier.fillMaxWidth().height(2.dp),
                    color = NoticeBlue,
                    trackColor = NoticeHairline,
                )
            } else {
                Box(Modifier.fillMaxWidth().height(1.dp).background(NoticeHairline))
            }

            if (injectedCount == 0) {
                Text(
                    "未检测到学习通 Cookie，页面里可能需要手动登录一次",
                    color = NoticeDangerFg,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(NoticeDangerBg)
                        .padding(horizontal = 14.dp, vertical = 7.dp),
                )
            }

            Box(Modifier.fillMaxWidth().weight(1f)) {
                AndroidView(
                    factory = { ctx ->
                        WebView(ctx).apply {
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.loadWithOverviewMode = true
                            settings.useWideViewPort = true
                            settings.builtInZoomControls = true
                            settings.displayZoomControls = false
                            settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                            CookieManager.getInstance().setAcceptCookie(true)
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                            webChromeClient = object : WebChromeClient() {
                                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                    progress = newProgress
                                }
                            }
                            webViewClient = object : WebViewClient() {
                                override fun onReceivedError(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                    error: WebResourceError?,
                                ) {
                                    if (request?.isForMainFrame == true) {
                                        errorText = error?.description?.toString() ?: "页面加载失败"
                                    }
                                }

                                override fun onPageFinished(view: WebView?, finishedUrl: String?) {
                                    val targetView = view ?: return
                                    val current = finishedUrl ?: url
                                    if (fallbackUsed) return
                                    targetView.evaluateJavascript(
                                        "(function(){return document.body ? document.body.innerText : '';})()",
                                    ) { rawText ->
                                        val body = rawText.orEmpty()
                                        if (!body.contains("禁用cookie", ignoreCase = true) &&
                                            !body.contains("禁用 cookie", ignoreCase = true)
                                        ) {
                                            return@evaluateJavascript
                                        }
                                        if (fallbackUsed) return@evaluateJavascript
                                        fallbackUsed = true
                                        scope.launch {
                                            runCatching { onFetchRawHtml(current) }.onSuccess { html ->
                                                if (html.isNotBlank()) {
                                                    targetView.loadDataWithBaseURL(
                                                        current,
                                                        html,
                                                        "text/html",
                                                        "UTF-8",
                                                        current,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            loadTarget(this)
                            webViewRef = this
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )

                if (errorText != null) {
                    Column(
                        Modifier
                            .fillMaxSize()
                            .background(NoticeBg)
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            "页面加载失败",
                            color = NoticeInk,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            errorText.orEmpty(),
                            color = NoticeMeta,
                            fontSize = 12.5.sp,
                            lineHeight = 18.sp,
                        )
                        Spacer(Modifier.height(16.dp))
                        Button(
                            onClick = { webViewRef?.let(::loadTarget) },
                            shape = RoundedCornerShape(50),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = BrandGreen,
                                contentColor = Color.White,
                            ),
                        ) {
                            Text("重试", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}
