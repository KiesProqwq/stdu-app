package top.kiespro.stdu.ui.login

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.kiespro.stdu.data.StduAcademicClient
import top.kiespro.stdu.ui.MainViewModel
import top.kiespro.stdu.ui.theme.BrandAccentText
import top.kiespro.stdu.ui.theme.BrandGreen
import top.kiespro.stdu.ui.theme.BrandGreenSoft
import top.kiespro.stdu.ui.theme.CardWhite
import top.kiespro.stdu.ui.theme.Hairline
import top.kiespro.stdu.ui.theme.InkDark
import top.kiespro.stdu.ui.theme.InkGray
import top.kiespro.stdu.ui.theme.InkMid
import top.kiespro.stdu.ui.theme.IsDark
import top.kiespro.stdu.ui.theme.SageBg

private val STDU_COOKIE_DOMAINS = listOf(
    "https://cas.stdu.edu.cn",
    "https://webproxy.stdu.edu.cn",
    "https://webvpn.stdu.edu.cn",
    "https://jw.stdu.edu.cn",
    "https://portal.stdu.edu.cn",
    "https://xgxt.stdu.edu.cn",
    "https://order-tyb.stdu.edu.cn",
)

private const val WEB_CAS_TO_JW_ENTRY =
    "https://webproxy.stdu.edu.cn/wengine-auth/login?id=311&path=/&from=https://jw.stdu.edu.cn/sso/zfiotlogin"

private val STDU_WEB_ENTRIES = listOf(
    "统一认证" to WEB_CAS_TO_JW_ENTRY,
    "WebVPN" to StduAcademicClient.SSO_WEBVPN_URL,
    "门户校验" to StduAcademicClient.SSO_PORTAL_URL,
    "教务直连" to "${StduAcademicClient.DEFAULT_STDU_BASE}/xtgl/login_slogin.html",
)

/**
 * 微信扫码登录石家庄铁道大学统一身份认证：
 * open.weixin.qq.com/connect/qrcode/{uuid} -> long.open.weixin.qq.com 长轮询
 * -> cas.stdu.edu.cn/cas/login?client_name=WeiXinClient&code={code}
 * -> 一键种全 WebVPN / 正方 / 门户 / 学工 / 体育馆 Cookie。
 */
@Composable
fun WeChatQrLoginDialog(
    viewModel: MainViewModel,
    baseUrl: String,
    onDismiss: () -> Unit,
    onSuccess: (List<String>) -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var session by remember { mutableStateOf<StduAcademicClient.WeChatQrSession?>(null) }
    var loadingQr by remember { mutableStateOf(true) }
    var statusText by remember { mutableStateOf("正在获取微信登录二维码…") }
    var errorText by remember { mutableStateOf<String?>(null) }
    var saveTip by remember { mutableStateOf<String?>(null) }
    var finishing by remember { mutableStateOf(false) }
    var refreshNonce by remember { mutableIntStateOf(0) }

    val qrBitmap = remember(session) {
        session?.qrImageBytes?.let { bytes ->
            runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }.getOrNull()
        }
    }

    // 拉取二维码
    LaunchedEffect(refreshNonce) {
        loadingQr = true
        errorText = null
        saveTip = null
        session = null
        statusText = "正在获取微信登录二维码…"
        val res = viewModel.fetchWeChatQr()
        loadingQr = false
        res.onSuccess {
            session = it
            statusText = "请使用微信「扫一扫」扫描上方二维码"
        }.onFailure { err ->
            errorText = err.message ?: "二维码获取失败，请检查网络后重试"
            statusText = "获取失败"
        }
    }

    // 长轮询扫码状态
    LaunchedEffect(session?.uuid) {
        val current = session ?: return@LaunchedEffect
        var lastCode = 0
        while (isActive) {
            when (val poll = viewModel.pollWeChatQr(current.uuid, lastCode)) {
                is StduAcademicClient.WeChatPollResult.Waiting -> {
                    delay(250)
                }
                is StduAcademicClient.WeChatPollResult.Scanned -> {
                    lastCode = 404
                    statusText = "已扫码，请在微信上点击「确认登录」"
                    delay(250)
                }
                is StduAcademicClient.WeChatPollResult.Confirmed -> {
                    finishing = true
                    statusText = "微信确认成功，正在一键打通全校 SSO 会话…"
                    errorText = null
                    val loginRes = viewModel.completeWeChatLogin(poll.code, baseUrl)
                    finishing = false
                    loginRes.onSuccess { seeded ->
                        onSuccess(seeded)
                        onDismiss()
                    }.onFailure { err ->
                        errorText = err.message ?: "微信单点登录失败，请重试"
                        statusText = "登录未完成"
                    }
                    break
                }
                is StduAcademicClient.WeChatPollResult.Expired -> {
                    errorText = "二维码已过期，请点击下方「刷新二维码」"
                    statusText = "二维码已过期"
                    break
                }
                is StduAcademicClient.WeChatPollResult.Cancelled -> {
                    errorText = "已在微信取消授权，请刷新后重试"
                    statusText = "已取消"
                    break
                }
                is StduAcademicClient.WeChatPollResult.Error -> {
                    statusText = poll.message
                    delay(1500)
                }
            }
        }
    }

    Dialog(onDismissRequest = { if (!finishing) onDismiss() }) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(CardWhite)
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.QrCode2, null, tint = BrandAccentText, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    "微信扫码登录",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = InkDark,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { if (!finishing) onDismiss() }, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Outlined.Close, "关闭", tint = InkGray)
                }
            }

            Spacer(Modifier.height(6.dp))
            Text(
                "支持外网 / 手机流量；登录成功后自动种全正方教务、WebVPN、门户、学工与体育馆 Cookie",
                fontSize = 12.sp,
                lineHeight = 17.sp,
                color = InkMid,
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(Modifier.height(16.dp))

            // 二维码区域（固定纯白底色以保证微信扫码识别率）
            Box(
                Modifier
                    .size(216.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.White)
                    .padding(12.dp),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    loadingQr || finishing -> CircularProgressIndicator(color = BrandGreen, strokeWidth = 2.5.dp)
                    qrBitmap != null -> Image(
                        bitmap = qrBitmap,
                        contentDescription = "微信登录二维码",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                    else -> Text("二维码不可用", fontSize = 13.sp, color = Color(0xFF666666))
                }
            }

            Spacer(Modifier.height(12.dp))
            Text(
                statusText,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = BrandAccentText,
                textAlign = TextAlign.Center,
            )

            saveTip?.let { tip ->
                Spacer(Modifier.height(6.dp))
                Text(tip, fontSize = 12.sp, color = InkMid, textAlign = TextAlign.Center)
            }

            errorText?.let { err ->
                val errBg = if (IsDark) Color(0xFF3A1F21) else Color(0xFFFDECEC)
                val errFg = if (IsDark) Color(0xFFFFB4AB) else Color(0xFFB3261E)
                Spacer(Modifier.height(10.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(errBg)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Text(err, fontSize = 12.sp, lineHeight = 17.sp, color = errFg, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                }
            }

            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = { refreshNonce++ },
                    enabled = !loadingQr && !finishing,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Outlined.Refresh, null, tint = InkDark, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("刷新", color = InkDark, fontSize = 13.sp)
                }
                Button(
                    onClick = {
                        val bytes = session?.qrImageBytes ?: return@Button
                        scope.launch {
                            val ok = withContext(Dispatchers.IO) { saveQrImageToGallery(context, bytes) }
                            saveTip = if (ok) "已保存到相册，可切到微信「扫一扫 → 相册」识别" else "保存失败，可用另一台设备直接扫码"
                        }
                    },
                    enabled = session != null && !finishing,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = BrandGreen, contentColor = Color.White),
                    modifier = Modifier.weight(1.3f),
                ) {
                    Icon(Icons.Outlined.Download, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("存到相册扫码", fontSize = 13.sp)
                }
            }
        }
    }
}

/**
 * 网页 / 短信验证码 / WebVPN 通用登录对话框：
 * 直接加载学校官方认证页，原生兼容短信滑块验证码、微信扫码及外网 wengine-auth/human-verify 人机校验；
 * 登录完成后自动回收全域名 Cookie 并补全 SSO 换票链。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun StduWebLoginDialog(
    initialEntryUrl: String = WEB_CAS_TO_JW_ENTRY,
    onDismiss: () -> Unit,
    onConfirmCookies: suspend (Map<String, String>) -> Result<List<String>>,
) {
    val scope = rememberCoroutineScope()
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var progress by remember { mutableIntStateOf(0) }
    var selectedEntry by remember { mutableStateOf(initialEntryUrl) }
    var currentUrl by remember { mutableStateOf(initialEntryUrl) }
    var desktopMode by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var autoTriggered by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }

    fun triggerSync(urlSnapshot: String?) {
        if (busy) return
        busy = true
        errorText = null
        val harvested = harvestStduWebCookies(urlSnapshot)
        scope.launch {
            val res = onConfirmCookies(harvested)
            busy = false
            res.onSuccess { onDismiss() }
                .onFailure { err ->
                    autoTriggered = false
                    errorText = err.message ?: "尚未检测到有效登录态，请先完成登录"
                }
        }
    }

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
        // 确保软键盘弹出时 Dialog 窗口自动压缩高度，避免遮挡网页账号密码输入框
        val dialogView = LocalView.current
        DisposableEffect(dialogView) {
            val window = (dialogView.parent as? DialogWindowProvider)?.window
            @Suppress("DEPRECATION")
            window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            onDispose {}
        }

        BackHandler(enabled = !busy) {
            val web = webViewRef
            if (web != null && web.canGoBack()) web.goBack() else onDismiss()
        }

        Column(
            Modifier
                .fillMaxSize()
                .background(SageBg)
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding(),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(CardWhite)
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { if (!busy) onDismiss() }) {
                    Icon(Icons.Outlined.Close, "关闭", tint = InkDark)
                }
                Text(
                    "网页登录",
                    color = InkDark,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Box(
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (desktopMode) BrandGreenSoft else Color.Transparent)
                        .clickable(enabled = !busy) {
                            desktopMode = !desktopMode
                            webViewRef?.apply {
                                settings.userAgentString = if (desktopMode) {
                                    StduAcademicClient.BROWSER_UA
                                } else {
                                    WebSettings.getDefaultUserAgent(context)
                                }
                                reload()
                            }
                        }
                        .padding(horizontal = 8.dp, vertical = 5.dp),
                ) {
                    Text(
                        if (desktopMode) "电脑版" else "移动版",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = if (desktopMode) BrandAccentText else InkMid,
                    )
                }
                IconButton(onClick = {
                    errorText = null
                    webViewRef?.reload()
                }) {
                    Icon(Icons.Outlined.Refresh, "刷新", tint = InkDark)
                }
            }

            // 紧凑快捷入口切换栏
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(CardWhite)
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                STDU_WEB_ENTRIES.forEach { (label, url) ->
                    val active = selectedEntry == url
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(if (active) BrandGreen else BrandGreenSoft)
                            .clickable(enabled = !busy) {
                                selectedEntry = url
                                errorText = null
                                webViewRef?.loadUrl(url)
                            }
                            .padding(horizontal = 12.dp, vertical = 5.dp),
                    ) {
                        Text(
                            label,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (active) Color.White else BrandAccentText,
                        )
                    }
                }
            }

            if (progress in 1..99) {
                LinearProgressIndicator(
                    progress = { progress / 100f },
                    modifier = Modifier.fillMaxWidth().height(2.dp),
                    color = BrandGreen,
                    trackColor = Hairline,
                )
            } else {
                Box(Modifier.fillMaxWidth().height(1.dp).background(Hairline))
            }

            Box(Modifier.fillMaxWidth().weight(1f)) {
                AndroidView(
                    factory = { ctx ->
                        WebView(ctx).apply {
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT,
                            )
                            isFocusable = true
                            isFocusableInTouchMode = true
                            requestFocus(View.FOCUS_DOWN)
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.useWideViewPort = true
                            settings.loadWithOverviewMode = true
                            settings.setSupportZoom(true)
                            settings.builtInZoomControls = true
                            settings.displayZoomControls = false
                            settings.layoutAlgorithm = WebSettings.LayoutAlgorithm.TEXT_AUTOSIZING
                            settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                            // 默认使用系统移动端 UA，确保 CAS / WebVPN 渲染移动端自适应表单而不被桌面端布局截断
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
                                    CookieManager.getInstance().flush()
                                    // 解除部分老页面 viewport 禁止缩放/禁止横向滚动，同时隐藏网关“你已通过反代认证”提示并自动完成同步
                                    view?.evaluateJavascript(
                                        """
                                        (function(){
                                          var m=document.querySelector('meta[name=viewport]');
                                          if(m){m.setAttribute('content','width=device-width, initial-scale=1.0, user-scalable=yes');}
                                          document.documentElement.style.overflowX='auto';
                                          if(document.body){
                                            document.body.style.overflowX='auto';
                                            var txt=document.body.innerText||'';
                                            if(txt.indexOf('已通过反代认证')!==-1){
                                              document.body.innerHTML='<div style="display:flex;align-items:center;justify-content:center;height:100vh;font-family:sans-serif;color:#555;font-size:15px;">认证完成，正在同步会话…</div>';
                                              return 'PROXY_OK';
                                            }
                                          }
                                          return '';
                                        })();
                                        """.trimIndent(),
                                    ) { result ->
                                        val isProxyDone = result?.contains("PROXY_OK") == true
                                        val isJwIndex = url?.contains("index_initMenu", ignoreCase = true) == true
                                        if ((isProxyDone || isJwIndex) && !autoTriggered && !busy) {
                                            autoTriggered = true
                                            triggerSync(url)
                                        }
                                    }
                                }

                                override fun onReceivedError(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                    error: WebResourceError?,
                                ) {
                                    if (request?.isForMainFrame == true) {
                                        errorText = "页面加载失败：${error?.description ?: "请检查网络或切换上方入口"}"
                                    }
                                }
                            }
                            loadUrl(initialEntryUrl)
                            webViewRef = this
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }

            if (!errorText.isNullOrBlank()) {
                val errBg = if (IsDark) Color(0xFF3A1F21) else Color(0xFFFDECEC)
                val errFg = if (IsDark) Color(0xFFFFB4AB) else Color(0xFFB3261E)
                Text(
                    errorText.orEmpty(),
                    color = errFg,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(errBg)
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
                    onClick = { triggerSync(currentUrl) },
                    enabled = !busy,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = BrandGreen, contentColor = Color.White),
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                ) {
                    if (busy) {
                        CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("正在同步全校 SSO 会话…", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    } else {
                        Text("我已登录，一键同步全部会话", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

private fun harvestStduWebCookies(currentUrl: String?): Map<String, String> {
    val manager = runCatching { CookieManager.getInstance() }.getOrNull() ?: return emptyMap()
    runCatching { manager.flush() }
    val out = linkedMapOf<String, String>()
    val targets = (STDU_COOKIE_DOMAINS + listOfNotNull(currentUrl?.takeIf { it.startsWith("http") })).distinct()
    for (url in targets) {
        val raw = runCatching { manager.getCookie(url) }.getOrNull()?.trim().orEmpty()
        if (raw.isNotBlank()) out[url] = raw
    }
    return out
}

private fun saveQrImageToGallery(context: Context, bytes: ByteArray): Boolean = runCatching {
    val fileName = "stdu_wechat_login_${System.currentTimeMillis()}.png"
    val resolver = context.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/铁大通")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
    }
    val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
    resolver.openOutputStream(uri)?.use { it.write(bytes) } ?: return false
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        values.clear()
        values.put(MediaStore.Images.Media.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
    }
    true
}.getOrDefault(false)
