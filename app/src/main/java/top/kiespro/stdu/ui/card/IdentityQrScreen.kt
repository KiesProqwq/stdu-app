package top.kiespro.stdu.ui.card

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.view.View
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.kiespro.stdu.data.card.CampusCardIdentityProfile
import top.kiespro.stdu.data.card.CampusCardQrCodec
import top.kiespro.stdu.ui.glass.rememberAppHaptics
import top.kiespro.stdu.ui.scanner.QrScannerContract
import top.kiespro.stdu.ui.scanner.decodeQrFromUri
import java.time.LocalDateTime

// 严格复刻「随行校园-门禁二维码」官方视觉色板
private val GateBgTop = Color(0xFF1BD486)
private val GateBgMid = Color(0xFF16C882)
private val GateBgBottom = Color(0xFF0BB584)
private val GateHeaderCard = Color(0xCC8288B8)
private val GateTopIcon = Color(0xFF1A4B38)
private val GateTitleMint = Color(0xFFD5F9E8)
private val GateQrBorder = Color(0xFFDCDCDC)
private val GateWarningRed = Color(0xFFC82828)

/**
 * 全屏「门禁二维码」弹窗：
 * - 严格复刻随行校园门禁二维码页面结构、配色与元素比例；
 * - 打开时自动拉满屏幕亮度便于闸机扫码，关闭时恢复原亮度；
 * - 支持可选防截屏保护（FLAG_SECURE），退到后台或息屏时自动收起弹窗；
 * - 每 30 秒自动刷新时间戳，点击二维码可手动立即刷新；
 * - 首次使用支持从相册识别门禁码截图或相机扫码导入，一次提取永久离线出码。
 */
@Composable
fun IdentityQrDialog(
    cardViewModel: CampusCardViewModel,
    fallbackAccount: String,
    fallbackName: String,
    preventScreenshot: Boolean = true,
    onTogglePreventScreenshot: (Boolean) -> Unit = {},
    onDismiss: () -> Unit,
) {
    val state by cardViewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val haptics = rememberAppHaptics()
    val scope = rememberCoroutineScope()
    val autoCloseGuard = remember { IdentityQrAutoCloseGuard() }
    val latestOnDismiss by rememberUpdatedState(onDismiss)

    var refreshTick by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var menuExpanded by remember { mutableStateOf(false) }
    var showOffsetDialog by remember { mutableStateOf(false) }
    var importBusy by remember { mutableStateOf(false) }
    var importError by remember { mutableStateOf<String?>(null) }

    val profile = state.identityProfile

    // 前台可见时每 30 秒自动刷新一次离线二维码时间戳；切后台暂停，回到前台立即补刷
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(profile, lifecycleOwner) {
        if (profile == null) return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            refreshTick = System.currentTimeMillis()
            while (true) {
                delay(30_000L)
                refreshTick = System.currentTimeMillis()
            }
        }
    }

    val qrBitmap by produceState<ImageBitmap?>(initialValue = null, key1 = profile, key2 = refreshTick) {
        val current = profile ?: run {
            value = null
            return@produceState
        }
        value = withContext(Dispatchers.Default) {
            val code = CampusCardQrCodec.encode(current, LocalDateTime.now())
            CampusCardQrCodec.renderQrBitmap(code, sizePx = 768).asImageBitmap()
        }
    }

    // 相册导入随行校园门禁二维码截图
    val galleryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        autoCloseGuard.endExternalImport()
        if (uri == null) return@rememberLauncherForActivityResult
        importBusy = true
        importError = null
        scope.launch {
            val raw = withContext(Dispatchers.IO) { decodeQrFromUri(context, uri) }
            importBusy = false
            if (raw.isNullOrBlank()) {
                importError = "未能从图片中识别到二维码，请选择清晰的门禁二维码截图"
            } else {
                cardViewModel.importIdentityQr(raw, fallbackAccount)
                    .onSuccess {
                        refreshTick = System.currentTimeMillis()
                        haptics.confirm()
                    }
                    .onFailure { err ->
                        importError = err.message ?: "二维码格式不匹配"
                    }
            }
        }
    }

    // 相机扫码导入随行校园门禁二维码
    val scanLauncher = rememberLauncherForActivityResult(QrScannerContract()) { raw ->
        autoCloseGuard.endExternalImport()
        if (raw.isNullOrBlank()) return@rememberLauncherForActivityResult
        importError = null
        cardViewModel.importIdentityQr(raw, fallbackAccount)
            .onSuccess {
                refreshTick = System.currentTimeMillis()
                haptics.confirm()
            }
            .onFailure { err ->
                importError = err.message ?: "二维码格式不匹配"
            }
    }

    fun launchGalleryImport() {
        autoCloseGuard.beginExternalImport()
        runCatching {
            galleryLauncher.launch("image/*")
        }.onFailure {
            autoCloseGuard.endExternalImport()
            importError = "无法打开系统相册，请改用相机扫码导入"
        }
    }

    fun launchScannerImport() {
        autoCloseGuard.beginExternalImport()
        runCatching {
            scanLauncher.launch("扫描随行校园门禁二维码完成一次绑定")
        }.onFailure {
            autoCloseGuard.endExternalImport()
            importError = "无法打开扫码页面，请改用相册导入"
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
            securePolicy = if (preventScreenshot) {
                SecureFlagPolicy.SecureOn
            } else {
                SecureFlagPolicy.SecureOff
            },
        ),
    ) {
        val dialogView = LocalView.current
        fun resolveDialogWindow() = (dialogView.parent as? DialogWindowProvider)?.window
        fun resolveHostWindow() = context.findActivity()?.window

        fun dismissForBackground() {
            // 同步先隐藏 Dialog 窗口，避免切回前台首帧闪现门禁二维码
            resolveDialogWindow()?.decorView?.visibility = View.INVISIBLE
            latestOnDismiss()
        }

        // 打开门禁二维码时自动提升窗口亮度至最高，退出自动恢复
        DisposableEffect(dialogView) {
            val targetWindow = resolveDialogWindow() ?: resolveHostWindow()
            val previousBrightness = targetWindow?.attributes?.screenBrightness
            if (targetWindow != null) {
                val params = targetWindow.attributes
                params.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_FULL
                targetWindow.attributes = params
            }
            onDispose {
                if (targetWindow != null && previousBrightness != null) {
                    val params = targetWindow.attributes
                    params.screenBrightness = previousBrightness
                    targetWindow.attributes = params
                }
            }
        }

        // 同步宿主 Activity 窗口的 FLAG_SECURE，避免菜单、校准弹窗或多任务卡片泄露画面
        DisposableEffect(dialogView, preventScreenshot) {
            val dialogWindow = resolveDialogWindow()
            val guardedHost = resolveHostWindow()?.takeIf { it !== dialogWindow }
            if (!preventScreenshot || guardedHost == null) {
                onDispose {}
            } else {
                val hadSecure = (guardedHost.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0
                if (!hadSecure) {
                    guardedHost.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
                onDispose {
                    if (!hadSecure) {
                        guardedHost.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    }
                }
            }
        }

        // 退到后台（ON_STOP）自动关闭门禁码弹窗；主动调起相册/扫码导入期间暂缓
        DisposableEffect(lifecycleOwner, autoCloseGuard) {
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_STOP -> {
                        val changingConfig = context.findActivity()?.isChangingConfigurations == true
                        if (autoCloseGuard.onStop(isChangingConfigurations = changingConfig)) {
                            dismissForBackground()
                        }
                    }
                    Lifecycle.Event.ON_RESUME -> autoCloseGuard.onResume()
                    else -> Unit
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
        }

        // 息屏（ACTION_SCREEN_OFF）立即自动关闭门禁码弹窗，不等待锁屏动画结束
        DisposableEffect(context, autoCloseGuard) {
            val appContext = context.applicationContext
            val screenOffReceiver = object : BroadcastReceiver() {
                override fun onReceive(ctx: Context?, intent: Intent?) {
                    if (intent?.action == Intent.ACTION_SCREEN_OFF && autoCloseGuard.onScreenOff()) {
                        dismissForBackground()
                    }
                }
            }
            ContextCompat.registerReceiver(
                appContext,
                screenOffReceiver,
                IntentFilter(Intent.ACTION_SCREEN_OFF),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            onDispose {
                try {
                    appContext.unregisterReceiver(screenOffReceiver)
                } catch (_: Exception) {
                }
            }
        }

        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(GateBgTop, GateBgMid, GateBgBottom),
                    ),
                )
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            Column(
                Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // 顶部栏：左侧返回尖括号 + 居中「门禁二维码」+ 右侧低干扰菜单
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .padding(horizontal = 6.dp),
                ) {
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.align(Alignment.CenterStart),
                    ) {
                        Icon(
                            Icons.AutoMirrored.Outlined.KeyboardArrowLeft,
                            contentDescription = "返回",
                            tint = GateTopIcon,
                            modifier = Modifier.size(30.dp),
                        )
                    }

                    Text(
                        text = "门禁二维码",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Normal,
                        color = GateTitleMint,
                        modifier = Modifier.align(Alignment.Center),
                    )

                    Box(Modifier.align(Alignment.CenterEnd)) {
                        IconButton(onClick = { menuExpanded = true }) {
                            Icon(
                                Icons.Outlined.MoreVert,
                                contentDescription = "更多选项",
                                tint = GateTopIcon.copy(alpha = 0.6f),
                                modifier = Modifier.size(22.dp),
                            )
                        }
                        DropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false },
                        ) {
                            if (profile != null) {
                                DropdownMenuItem(
                                    text = { Text("立即刷新二维码") },
                                    leadingIcon = { Icon(Icons.Outlined.Refresh, null, Modifier.size(18.dp)) },
                                    onClick = {
                                        menuExpanded = false
                                        refreshTick = System.currentTimeMillis()
                                    },
                                )
                            }
                            DropdownMenuItem(
                                text = {
                                    Column {
                                        Text("防截屏保护")
                                        Text(
                                            text = if (preventScreenshot) "已开启 · 禁止截屏与录屏" else "已关闭 · 允许截屏",
                                            fontSize = 11.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                },
                                leadingIcon = {
                                    Icon(
                                        Icons.Outlined.Security,
                                        null,
                                        Modifier.size(18.dp),
                                        tint = if (preventScreenshot) GateBgBottom else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                },
                                trailingIcon = {
                                    Switch(
                                        checked = preventScreenshot,
                                        onCheckedChange = null,
                                        modifier = Modifier.scale(0.8f),
                                        colors = SwitchDefaults.colors(
                                            checkedTrackColor = GateBgMid,
                                            checkedThumbColor = Color.White,
                                        ),
                                    )
                                },
                                onClick = {
                                    haptics.confirm()
                                    onTogglePreventScreenshot(!preventScreenshot)
                                },
                            )
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text("从相册导入门禁码截图") },
                                leadingIcon = { Icon(Icons.Outlined.PhotoLibrary, null, Modifier.size(18.dp)) },
                                onClick = {
                                    menuExpanded = false
                                    launchGalleryImport()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("扫码导入门禁码") },
                                leadingIcon = { Icon(Icons.Outlined.QrCodeScanner, null, Modifier.size(18.dp)) },
                                onClick = {
                                    menuExpanded = false
                                    launchScannerImport()
                                },
                            )
                            if (profile != null) {
                                DropdownMenuItem(
                                    text = {
                                        val mins = profile.clockOffsetSeconds / 60
                                        Text(if (mins == 0L) "时钟偏移校准" else "时钟偏移校准（${mins} 分钟）")
                                    },
                                    leadingIcon = { Icon(Icons.Outlined.Schedule, null, Modifier.size(18.dp)) },
                                    onClick = {
                                        menuExpanded = false
                                        showOffsetDialog = true
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text("清除已绑定身份码", color = GateWarningRed) },
                                    leadingIcon = { Icon(Icons.Outlined.DeleteOutline, null, Modifier.size(18.dp), tint = GateWarningRed) },
                                    onClick = {
                                        menuExpanded = false
                                        cardViewModel.clearIdentityProfile()
                                    },
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(44.dp))

                // 顶部半透明紫灰信息卡（比下方白卡略窄，圆角顶边紧贴白卡顶部）
                val displayName = profile?.name?.ifBlank { fallbackName } ?: fallbackName.ifBlank { "未绑定身份码" }
                val displaySchool = profile?.schoolName?.ifBlank { "铁道大学" } ?: "铁道大学"
                val displayId = profile?.studentId?.ifBlank { fallbackAccount } ?: fallbackAccount
                val headerTextShadow = Shadow(
                    color = Color.Black.copy(alpha = 0.24f),
                    offset = Offset(0f, 1.5f),
                    blurRadius = 4f,
                )

                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp)
                        .clip(RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp))
                        .background(GateHeaderCard)
                        .padding(horizontal = 16.dp, vertical = 15.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StudentCapAvatar(Modifier.size(60.dp))
                    Spacer(Modifier.width(18.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = displayName,
                            style = TextStyle(
                                color = Color.White,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Medium,
                                shadow = headerTextShadow,
                            ),
                        )
                        Spacer(Modifier.height(8.dp))
                        FlowRow(
                            itemVerticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = displaySchool,
                                style = TextStyle(
                                    color = Color.White.copy(alpha = 0.96f),
                                    fontSize = 14.sp,
                                    shadow = headerTextShadow,
                                ),
                            )
                            if (displayId.isNotBlank()) {
                                Text(
                                    text = displayId,
                                    style = TextStyle(
                                        color = Color.White.copy(alpha = 0.96f),
                                        fontSize = 14.sp,
                                        shadow = headerTextShadow,
                                    ),
                                )
                            }
                        }
                    }
                }

                // 主白色二维码卡片（紧贴上方紫灰条）
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.White)
                        .padding(horizontal = 28.dp, vertical = 68.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (profile != null) {
                        val interaction = remember { MutableInteractionSource() }
                        Box(
                            Modifier
                                .fillMaxWidth(0.74f)
                                .aspectRatio(1f)
                                .border(1.dp, GateQrBorder)
                                .background(Color.White)
                                .padding(6.dp)
                                .clickable(interactionSource = interaction, indication = null) {
                                    refreshTick = System.currentTimeMillis()
                                    haptics.tick()
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            val bmp = qrBitmap
                            if (bmp != null) {
                                Image(
                                    bitmap = bmp,
                                    contentDescription = "门禁身份二维码",
                                    contentScale = ContentScale.Fit,
                                    filterQuality = FilterQuality.None,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            } else {
                                CircularProgressIndicator(
                                    color = GateBgMid,
                                    strokeWidth = 2.5.dp,
                                    modifier = Modifier.size(32.dp),
                                )
                            }
                        }
                    } else {
                        // 尚未导入固定模板：直接在白卡内提供一步导入
                        Column(
                            Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Icon(
                                Icons.Outlined.QrCode2,
                                contentDescription = null,
                                tint = GateBgMid,
                                modifier = Modifier.size(48.dp),
                            )
                            Spacer(Modifier.height(12.dp))
                            Text(
                                "首次使用需绑定一次门禁身份码",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFF1D1D1F),
                                textAlign = TextAlign.Center,
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "导入一次随行校园「门禁二维码」截图即可提取固定卡号，以后离线实时生成，外网/断网秒开",
                                fontSize = 12.sp,
                                lineHeight = 18.sp,
                                color = Color(0xFF666A73),
                                textAlign = TextAlign.Center,
                            )
                            importError?.let { err ->
                                Spacer(Modifier.height(10.dp))
                                Text(
                                    err,
                                    fontSize = 12.sp,
                                    lineHeight = 17.sp,
                                    color = GateWarningRed,
                                    textAlign = TextAlign.Center,
                                )
                            }
                            Spacer(Modifier.height(18.dp))
                            Button(
                                onClick = { launchGalleryImport() },
                                enabled = !importBusy,
                                modifier = Modifier.fillMaxWidth().height(46.dp),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = GateBgMid,
                                    contentColor = Color.White,
                                ),
                            ) {
                                if (importBusy) {
                                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
                                } else {
                                    Icon(Icons.Outlined.PhotoLibrary, null, Modifier.size(18.dp))
                                }
                                Spacer(Modifier.width(8.dp))
                                Text("从相册选择门禁码截图", fontWeight = FontWeight.SemiBold)
                            }
                            Spacer(Modifier.height(10.dp))
                            OutlinedButton(
                                onClick = { launchScannerImport() },
                                enabled = !importBusy,
                                modifier = Modifier.fillMaxWidth().height(44.dp),
                                shape = RoundedCornerShape(12.dp),
                            ) {
                                Icon(Icons.Outlined.QrCodeScanner, null, Modifier.size(18.dp), tint = GateBgBottom)
                                Spacer(Modifier.width(8.dp))
                                Text("相机扫码导入", color = GateBgBottom, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }

                Spacer(Modifier.height(26.dp))

                // 底部红色安全提示（与截图逐字一致）
                Text(
                    text = "提示：请勿将身份码告知他人，防止被他人使用",
                    color = GateWarningRed,
                    fontSize = 14.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 20.dp),
                )
            }
        }
    }

    if (showOffsetDialog && profile != null) {
        ClockOffsetCalibrationDialog(
            currentOffsetSeconds = profile.clockOffsetSeconds,
            onDismiss = { showOffsetDialog = false },
            onSave = { seconds ->
                cardViewModel.updateClockOffset(seconds)
                refreshTick = System.currentTimeMillis()
                showOffsetDialog = false
            },
        )
    }
}

/**
 * 复刻截图中左侧戴棒球帽卡通男生头像（纯矢量 Canvas，不引入额外图片资源）。
 */
@Composable
private fun StudentCapAvatar(modifier: Modifier = Modifier) {
    Canvas(modifier.clip(CircleShape)) {
        val w = size.width
        val h = size.height
        val circlePath = Path().apply { addOval(Rect(0f, 0f, w, h)) }

        clipPath(circlePath) {
            // 柔和白底 + 右下对角淡紫粉衬底
            drawRect(Color(0xFFF6F2FA))
            val diag = Path().apply {
                moveTo(w * 0.15f, h)
                lineTo(w, h * 0.15f)
                lineTo(w, h)
                close()
            }
            drawPath(diag, Color(0xFFE0D1EC))

            // 红色上衣肩膀 + 领口
            drawOval(
                color = Color(0xFFD95264),
                topLeft = Offset(w * 0.14f, h * 0.72f),
                size = Size(w * 0.72f, h * 0.42f),
            )
            drawOval(
                color = Color(0xFFBC3C4F),
                topLeft = Offset(w * 0.34f, h * 0.72f),
                size = Size(w * 0.32f, h * 0.16f),
            )

            // 脖子
            drawRoundRect(
                color = Color(0xFFF5BFA6),
                topLeft = Offset(w * 0.43f, h * 0.64f),
                size = Size(w * 0.14f, h * 0.16f),
                cornerRadius = CornerRadius(w * 0.06f, w * 0.06f),
            )

            // 左右耳
            drawCircle(Color(0xFFF5C1A8), radius = w * 0.075f, center = Offset(w * 0.25f, h * 0.50f))
            drawCircle(Color(0xFFF5C1A8), radius = w * 0.075f, center = Offset(w * 0.75f, h * 0.50f))

            // 脸部
            drawOval(
                color = Color(0xFFFFD8C4),
                topLeft = Offset(w * 0.26f, h * 0.27f),
                size = Size(w * 0.48f, h * 0.44f),
            )

            // 两侧鬓角头发
            drawRoundRect(
                color = Color(0xFF5A3E36),
                topLeft = Offset(w * 0.25f, h * 0.35f),
                size = Size(w * 0.06f, h * 0.14f),
                cornerRadius = CornerRadius(w * 0.03f, w * 0.03f),
            )
            drawRoundRect(
                color = Color(0xFF5A3E36),
                topLeft = Offset(w * 0.69f, h * 0.35f),
                size = Size(w * 0.06f, h * 0.14f),
                cornerRadius = CornerRadius(w * 0.03f, w * 0.03f),
            )

            // 眼睛、红晕与微笑
            drawCircle(Color(0xFF3A2C2A), radius = w * 0.032f, center = Offset(w * 0.40f, h * 0.48f))
            drawCircle(Color(0xFF3A2C2A), radius = w * 0.032f, center = Offset(w * 0.60f, h * 0.48f))
            drawOval(
                color = Color(0x66F08A8A),
                topLeft = Offset(w * 0.31f, h * 0.52f),
                size = Size(w * 0.10f, h * 0.055f),
            )
            drawOval(
                color = Color(0x66F08A8A),
                topLeft = Offset(w * 0.59f, h * 0.52f),
                size = Size(w * 0.10f, h * 0.055f),
            )
            drawArc(
                color = Color(0xFF9C4E4A),
                startAngle = 20f,
                sweepAngle = 140f,
                useCenter = false,
                topLeft = Offset(w * 0.42f, h * 0.54f),
                size = Size(w * 0.16f, h * 0.09f),
                style = Stroke(width = w * 0.032f, cap = StrokeCap.Round),
            )

            // 蓝色棒球帽顶
            drawArc(
                color = Color(0xFF2F3F7A),
                startAngle = 180f,
                sweepAngle = 180f,
                useCenter = true,
                topLeft = Offset(w * 0.23f, h * 0.13f),
                size = Size(w * 0.54f, h * 0.42f),
            )
            // 帽身浅蓝反光带
            drawRoundRect(
                color = Color(0xFF475B9E),
                topLeft = Offset(w * 0.30f, h * 0.28f),
                size = Size(w * 0.40f, h * 0.06f),
                cornerRadius = CornerRadius(w * 0.03f, w * 0.03f),
            )
            // 向右伸出的帽檐
            drawRoundRect(
                color = Color(0xFF212E60),
                topLeft = Offset(w * 0.25f, h * 0.32f),
                size = Size(w * 0.64f, h * 0.075f),
                cornerRadius = CornerRadius(w * 0.04f, w * 0.04f),
            )
        }

        // 外圈白色细描边
        drawCircle(
            color = Color.White.copy(alpha = 0.92f),
            radius = w / 2f - 1.dp.toPx(),
            style = Stroke(width = 1.6.dp.toPx()),
        )
    }
}

@Composable
private fun ClockOffsetCalibrationDialog(
    currentOffsetSeconds: Long,
    onDismiss: () -> Unit,
    onSave: (Long) -> Unit,
) {
    val presets = listOf(
        0L to "不偏移（本机时间）",
        -900L to "回拨 15 分钟",
        -1080L to "回拨 18 分钟",
        -1200L to "回拨 20 分钟",
    )
    var selected by remember { mutableLongStateOf(currentOffsetSeconds) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("时钟偏移校准", fontWeight = FontWeight.SemiBold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "默认使用手机当前时间生成身份码。如果学校闸机与门户服务器时钟存在固定偏差导致无法识别，可在此微调。",
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                )
                presets.forEach { (sec, label) ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { selected = sec }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = selected == sec, onClick = { selected = sec })
                        Spacer(Modifier.width(6.dp))
                        Text(label, fontSize = 14.sp)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(selected) }) {
                Text("保存", fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

/**
 * 门禁身份码弹窗自动收起状态机：
 * - 应用退到后台（ON_STOP）或息屏（ACTION_SCREEN_OFF）时触发一次自动关闭；
 * - 正在调起系统相册或扫码页导入门禁码期间暂缓关闭，防止注销 ActivityResult 回调导致导入中断；
 * - 配置变更重建期间不误触发；同一轮弹窗至多触发一次关闭回调。
 */
internal class IdentityQrAutoCloseGuard {
    var externalImportPending: Boolean = false
        private set
    var dismissed: Boolean = false
        private set

    fun beginExternalImport() {
        externalImportPending = true
    }

    fun endExternalImport() {
        externalImportPending = false
    }

    fun onResume() {
        externalImportPending = false
    }

    fun onStop(isChangingConfigurations: Boolean = false): Boolean {
        if (dismissed || externalImportPending || isChangingConfigurations) return false
        dismissed = true
        return true
    }

    fun onScreenOff(): Boolean {
        if (dismissed || externalImportPending) return false
        dismissed = true
        return true
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
