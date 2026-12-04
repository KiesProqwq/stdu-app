package top.kiespro.stdu.ui.water

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.launch
import top.kiespro.stdu.data.water.WaterVoucherApi
import top.kiespro.stdu.ui.theme.CardWhite
import top.kiespro.stdu.ui.theme.InkDark
import top.kiespro.stdu.ui.theme.InkMid
import top.kiespro.stdu.ui.theme.appBackground

internal object ElemeWebCookies {
    private val COOKIE_URLS = listOf(
        "https://ele.me",
        "https://h5.ele.me",
        "https://tb.ele.me",
        "https://waimai-guide.ele.me",
    )

    fun harvestFromWebView(currentUrl: String? = null): Map<String, String> {
        val manager = runCatching { CookieManager.getInstance() }.getOrNull() ?: return emptyMap()
        runCatching { manager.flush() }
        val urls = buildList {
            addAll(COOKIE_URLS)
            if (!currentUrl.isNullOrBlank() && currentUrl.contains("ele.me", ignoreCase = true)) {
                add(currentUrl)
            }
        }
        val merged = LinkedHashMap<String, String>()
        for (url in urls) {
            val raw = runCatching { manager.getCookie(url) }.getOrNull().orEmpty()
            if (raw.isBlank()) continue
            raw.split(';').forEach { part ->
                val p = part.trim()
                val eq = p.indexOf('=')
                if (eq > 0) {
                    val k = p.substring(0, eq).trim()
                    val v = p.substring(eq + 1).trim()
                    if (k.isNotBlank() && v.isNotBlank()) merged[k] = v
                }
            }
        }
        return merged
    }

    fun clearWebViewCookies() {
        runCatching {
            val manager = CookieManager.getInstance()
            val expired = "Expires=Thu, 01 Jan 1970 00:00:00 GMT; Path=/"
            for (url in COOKIE_URLS) {
                val raw = manager.getCookie(url).orEmpty()
                raw.split(';').forEach { part ->
                    val name = part.substringBefore('=').trim()
                    if (name.isNotBlank()) {
                        manager.setCookie(url, "$name=; $expired")
                        manager.setCookie(url, "$name=; Domain=.ele.me; $expired")
                    }
                }
            }
            manager.flush()
        }
    }
}

/**
 * In-app WebView login for Taobao Flash-Buy (`.ele.me` session) used solely to claim the daily
 * 0.1 CNY Tmall Campus drinking water voucher via `waimai-guide.ele.me`.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun VoucherWebLoginDialog(
    onDismiss: () -> Unit,
    onConfirmCookies: suspend (Map<String, String>) -> Result<String>,
) {
    val scope = rememberCoroutineScope()
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var progress by remember { mutableIntStateOf(0) }
    var currentUrl by remember { mutableStateOf(WaterVoucherApi.LOGIN_URL) }
    var usingFallback by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            webViewRef?.apply {
                stopLoading()
                destroy()
            }
            webViewRef = null
        }
    }

    Dialog(
        onDismissRequest = { if (!busy) onDismiss() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        BackHandler(enabled = !busy) {
            val web = webViewRef
            if (web != null && web.canGoBack()) web.goBack() else onDismiss()
        }

        Column(
            Modifier
                .fillMaxSize()
                .background(appBackground())
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(CardWhite)
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { if (!busy) onDismiss() }) {
                    Icon(Icons.Outlined.Close, "关闭", tint = InkDark)
                }
                Text(
                    "登录淘宝闪购 · 自动领饮水券",
                    color = InkDark,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = {
                        errorText = null
                        usingFallback = !usingFallback
                        val nextUrl = if (usingFallback) WaterVoucherApi.FALLBACK_LOGIN_URL else WaterVoucherApi.LOGIN_URL
                        currentUrl = nextUrl
                        webViewRef?.loadUrl(nextUrl)
                    },
                    enabled = !busy,
                ) {
                    Text(if (usingFallback) "主登录页" else "备用页", fontSize = 12.sp)
                }
                IconButton(onClick = {
                    errorText = null
                    webViewRef?.reload()
                }) {
                    Icon(Icons.Outlined.Refresh, "刷新", tint = InkDark)
                }
            }

            if (progress in 1..99) {
                LinearProgressIndicator(
                    progress = { progress / 100f },
                    modifier = Modifier.fillMaxWidth().height(2.dp),
                    color = ServiceKind.Drinking.action,
                    trackColor = ServiceKind.Drinking.soft,
                )
            }

            Text(
                "请用与天猫校园绑定的手机号登录；登录完成后点底部按钮，之后每天打开喝水页自动领 0.1 元饮水券。",
                color = InkMid,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ServiceKind.Drinking.soft)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            )

            Box(Modifier.fillMaxWidth().weight(1f)) {
                AndroidView(
                    factory = { ctx ->
                        WebView(ctx).apply {
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.loadWithOverviewMode = true
                            settings.useWideViewPort = true
                            settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                            CookieManager.getInstance().setAcceptCookie(true)
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                            webChromeClient = object : WebChromeClient() {
                                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                    progress = newProgress
                                }
                            }
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                ): Boolean {
                                    val scheme = request?.url?.scheme?.lowercase().orEmpty()
                                    // Stay inside WebView; block external app jump schemes (taobao://, eleme://, etc.)
                                    return scheme != "http" && scheme != "https"
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    if (!url.isNullOrBlank()) currentUrl = url
                                }

                                override fun onReceivedError(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                    error: WebResourceError?,
                                ) {
                                    if (request?.isForMainFrame == true) {
                                        errorText = "页面加载失败：${error?.description ?: "请检查网络或切换备用页"}"
                                    }
                                }
                            }
                            loadUrl(WaterVoucherApi.LOGIN_URL)
                            webViewRef = this
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }

            if (!errorText.isNullOrBlank()) {
                Text(
                    errorText.orEmpty(),
                    color = MaterialTheme.colorScheme.error,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f))
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }

            Column(
                Modifier
                    .fillMaxWidth()
                    .background(CardWhite)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Button(
                    onClick = {
                        if (busy) return@Button
                        busy = true
                        errorText = null
                        val harvested = ElemeWebCookies.harvestFromWebView(currentUrl)
                        scope.launch {
                            val result = onConfirmCookies(harvested)
                            busy = false
                            result.onSuccess { onDismiss() }
                                .onFailure { err ->
                                    errorText = err.message ?: "未检测到登录状态，请确认短信登录成功后再试"
                                }
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ServiceKind.Drinking.action,
                        contentColor = Color.White,
                    ),
                ) {
                    if (busy) {
                        CircularProgressIndicator(
                            Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = Color.White,
                        )
                        Spacer(Modifier.size(8.dp))
                        Text("正在验证并领取今日饮水券…", fontWeight = FontWeight.SemiBold)
                    } else {
                        Text("登录好了，开启每日自动领券", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}
