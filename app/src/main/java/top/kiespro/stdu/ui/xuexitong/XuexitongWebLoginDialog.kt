package top.kiespro.stdu.ui.xuexitong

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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import top.kiespro.stdu.ui.theme.BrandGreen
import kotlinx.coroutines.launch

/**
 * 网页登录学习通对话框（双通道登录的网页/扫码/短信通道）。
 *
 * 直接加载学习通官方登录页，滑块、短信验证码、单位账号和扫码全部由官方页处理，
 * 登录完成后点击底部按钮，按子域回收 Cookie 并立即向学习通验收。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun XuexitongWebLoginDialog(
    onDismiss: () -> Unit,
    onConfirmCookies: suspend (Map<String, String>) -> Result<Int>,
) {
    val scope = rememberCoroutineScope()
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var progress by remember { mutableIntStateOf(0) }
    var currentUrl by remember { mutableStateOf(XuexitongWebCookies.LOGIN_ENTRY_URL) }
    var canGoBack by remember { mutableStateOf(false) }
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
                IconButton(onClick = { if (!busy) onDismiss() }) {
                    Icon(Icons.Outlined.Close, "关闭", tint = NoticeInk)
                }
                Text(
                    "网页登录学习通",
                    color = NoticeInk,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = {
                    errorText = null
                    webViewRef?.reload()
                }) {
                    Icon(Icons.Outlined.Refresh, "刷新", tint = NoticeInk)
                }
            }

            if (progress in 1..99) {
                LinearProgressIndicator(
                    progress = { progress / 100f },
                    modifier = Modifier.fillMaxWidth().height(2.dp),
                    color = BrandGreen,
                    trackColor = NoticeHairline,
                )
            } else {
                Box(Modifier.fillMaxWidth().height(1.dp).background(NoticeHairline))
            }

            Text(
                "支持手机号短信、单位账号或学习通扫码；登录进入首页后点击下方按钮同步。",
                color = NoticeMeta,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(NoticeBlueSoft)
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
                                override fun onPageFinished(view: WebView?, url: String?) {
                                    if (!url.isNullOrBlank()) currentUrl = url
                                    canGoBack = view?.canGoBack() == true
                                }

                                override fun onReceivedError(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                    error: WebResourceError?,
                                ) {
                                    if (request?.isForMainFrame == true) {
                                        errorText = "页面加载失败：${error?.description ?: "请检查网络"}"
                                    }
                                }
                            }
                            loadUrl(XuexitongWebCookies.LOGIN_ENTRY_URL)
                            webViewRef = this
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }

            if (!errorText.isNullOrBlank()) {
                Text(
                    errorText.orEmpty(),
                    color = NoticeDangerFg,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(NoticeDangerBg)
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }

            Column(
                Modifier
                    .fillMaxWidth()
                    .background(NoticeCard)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Button(
                    onClick = {
                        if (busy) return@Button
                        busy = true
                        errorText = null
                        val harvested = XuexitongWebCookies.harvestFromWebView(currentUrl)
                        scope.launch {
                            val result = onConfirmCookies(harvested)
                            busy = false
                            result.onSuccess {
                                onDismiss()
                            }.onFailure { err ->
                                errorText = err.message ?: "还没检测到登录状态，请确认登录后重试"
                            }
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = BrandGreen,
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
                        Text("正在验收登录态…", fontWeight = FontWeight.SemiBold)
                    } else {
                        Text("登录好了，同步登录态", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}
