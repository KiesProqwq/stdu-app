package top.kiespro.stdu.ui.water

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import top.kiespro.stdu.data.water.WaterDevice
import top.kiespro.stdu.data.water.WaterProvider
import top.kiespro.stdu.ui.adaptive.AdaptivePair
import top.kiespro.stdu.ui.adaptive.LocalAdaptiveLayout
import top.kiespro.stdu.ui.navigation.LocalPageActive
import top.kiespro.stdu.ui.scanner.QrScannerContract
import top.kiespro.stdu.ui.theme.*

@Composable
fun WaterScreen(model: WaterViewModel = viewModel(), embedded: Boolean = false) {
    LifeTheme { WaterScreenContent(model, embedded) }
}

@Composable
internal fun LifeTheme(kind: ServiceKind = ServiceKind.Drinking, content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = MaterialTheme.colorScheme.copy(
            primary = kind.ink,
            onPrimary = if (IsDark) Color(0xFF1C1C20) else Color.White,
            primaryContainer = kind.soft,
            onPrimaryContainer = kind.ink,
            surface = CardWhite,
            onSurface = InkDark,
            onSurfaceVariant = InkMid,
            background = SageBg,
            onBackground = InkDark,
        ),
        content = content,
    )
}

@Composable
private fun WaterScreenContent(model: WaterViewModel, embedded: Boolean) {
    val s by model.state.collectAsStateWithLifecycle()
    val downloadState by model.apkDownloadState.collectAsStateWithLifecycle()
    val context = androidx.compose.ui.platform.LocalContext.current
    var showAddDialog by rememberSaveable { mutableStateOf(false) }
    var showManualDialog by rememberSaveable { mutableStateOf(false) }
    var showVoucherLogin by rememberSaveable { mutableStateOf(false) }
    var showVoucherManage by rememberSaveable { mutableStateOf(false) }
    var showTmcampusUpdate by rememberSaveable { mutableStateOf(false) }
    var managing by rememberSaveable { mutableStateOf(false) }

    // Direct scan-to-unlock (does not clutter presets)
    val quickScanner = rememberLauncherForActivityResult(QrScannerContract()) { code ->
        if (!code.isNullOrBlank()) model.scanAndStart(code)
    }
    // Scan-to-add preset machine
    val presetScanner = rememberLauncherForActivityResult(QrScannerContract()) { code ->
        if (!code.isNullOrBlank()) model.bind(code, fromScan = true)
    }

    LaunchedEffect(s.devices.size, s.provider, s.voucherDismissed, s.voucherLoggedIn) {
        if (s.devices.isEmpty() && !(s.provider == WaterProvider.TMALL && !s.voucherLoggedIn && s.voucherDismissed)) {
            managing = false
        }
    }

    val active = LocalPageActive.current
    LifecycleResumeEffect(active) {
        if (active) {
            model.enter()
            model.resumePendingInstall(context)
        }
        onPauseOrDispose { }
    }

    LaunchedEffect(downloadState) {
        val ready = downloadState as? top.kiespro.stdu.data.update.ApkDownloadState.ReadyToInstall
        if (ready != null && !ready.autoLaunched &&
            ready.targetId == top.kiespro.stdu.data.update.AppApkDownloader.TARGET_TMCAMPUS
        ) {
            model.installDownloadedApk(context)
        }
    }

    LifePage(embedded = embedded) {
        if (!embedded) LifeHeader("喝水", "天猫校园 · 慧生活798", Icons.Outlined.WaterDrop)

        WaterProviderSelector(
            selected = s.provider,
            tmallLoggedIn = s.tmallLoggedIn,
            life798LoggedIn = s.life798LoggedIn,
            enabled = !s.busy,
            onSelect = model::switchProvider,
        )

        if (s.provider == WaterProvider.TMALL) {
            val tmInfo = s.tmcampusUpdate
            if (tmInfo != null && (
                    tmInfo.status == top.kiespro.stdu.data.update.TmcampusUpdateStatus.OUTDATED ||
                    (tmInfo.status == top.kiespro.stdu.data.update.TmcampusUpdateStatus.NOT_INSTALLED && !s.tmallLoggedIn)
                )
            ) {
                top.kiespro.stdu.ui.update.TmcampusUpdateStrip(
                    info = tmInfo,
                    onAction = { showTmcampusUpdate = true },
                )
            }
        }

        if (!s.loggedIn) {
            WaterLogin(
                s = s,
                model = model,
                onQuickScan = { quickScanner.launch("扫码识别饮水机平台") },
            )
        } else {
            // Compact top action bar: Direct Scan-to-Unlock + Add Preset
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Button(
                    onClick = { quickScanner.launch("扫码直接解锁饮水机") },
                    enabled = !s.busy && s.startSeconds == 0,
                    modifier = Modifier.weight(1.35f).height(48.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ServiceKind.Drinking.action,
                        contentColor = ServiceKind.Drinking.onAction,
                    ),
                    contentPadding = PaddingValues(horizontal = 14.dp),
                ) {
                    Icon(Icons.Outlined.QrCodeScanner, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (s.startSeconds > 0) "扫码即开 · ${s.startSeconds}s" else "扫码即开",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp,
                    )
                }
                FilledTonalButton(
                    onClick = { showAddDialog = true },
                    enabled = !s.busy,
                    modifier = Modifier.weight(1f).height(48.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = CardWhite,
                        contentColor = InkDark,
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp),
                ) {
                    Icon(Icons.Outlined.Add, null, Modifier.size(18.dp), tint = ServiceKind.Drinking.ink)
                    Spacer(Modifier.width(4.dp))
                    Text("添加常用", fontWeight = FontWeight.Medium, fontSize = 14.sp)
                }
            }

            if (s.provider == WaterProvider.TMALL && (s.voucherLoggedIn || !s.voucherDismissed)) {
                DailyWaterVoucherStrip(
                    loggedIn = s.voucherLoggedIn,
                    claimedToday = s.voucherClaimedToday,
                    busy = s.voucherBusy,
                    expired = s.voucherExpired,
                    note = s.voucherNote,
                    onLogin = { showVoucherLogin = true },
                    onDismiss = model::dismissVoucherPrompt,
                    onManage = { showVoucherManage = true },
                )
            }

            // Preset devices section header
            AdaptivePair(
                modifier = Modifier.padding(horizontal = 2.dp),
                leading = {
                    Text(
                        text = "常用饮水机",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = InkMid,
                    )
                },
            ) {
                if (s.devices.isNotEmpty() || (s.provider == WaterProvider.TMALL && !s.voucherLoggedIn && s.voucherDismissed)) {
                    TextButton(
                        onClick = { managing = !managing },
                        enabled = !s.busy,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        Text(
                            if (managing) "完成" else "管理",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = ServiceKind.Drinking.ink,
                        )
                    }
                }
            }

            // Compact preset device rows (one-tap unlock directly on each row)
            if (s.devices.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(CardWhite)
                        .padding(horizontal = 18.dp, vertical = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text("还没有常用饮水机", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = InkDark)
                    Text(
                        "不常用的机器可直接点上方「扫码即开」；常用机器可点「添加常用」保存，下次一点即开。",
                        fontSize = 12.sp,
                        color = InkGray,
                        lineHeight = 18.sp,
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    s.devices.forEach { device ->
                        PresetWaterDeviceRow(
                            device = device,
                            isTmall = s.provider == WaterProvider.TMALL,
                            managing = managing,
                            busy = s.busy,
                            isProcessing = s.busy && s.processingDeviceId == device.id,
                            cooldownSeconds = s.startSeconds,
                            onUnlock = { model.startDevice(device) },
                            onDelete = { model.removeDevice(device.id) },
                        )
                    }
                }
            }
            if (managing && s.provider == WaterProvider.TMALL && !s.voucherLoggedIn && s.voucherDismissed) {
                TextButton(
                    onClick = model::restoreVoucherPrompt,
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                ) {
                    Text("显示每日 0.1 元饮水券提示", fontSize = 12.sp, color = InkMid)
                }
            }
        }

        ServiceMessage(s.message, s.error, s.loggedIn && (s.refreshFailed || s.error), s.busy, model::refresh)

        // Optional one-tap save chip after direct scan-to-unlock of a non-preset machine
        s.lastQuickDevice?.let { quick ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(ServiceKind.Drinking.soft)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "常用这台「${quick.name}」吗？",
                    fontSize = 13.sp,
                    color = InkDark,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = model::saveLastQuickDevice,
                    enabled = !s.busy,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                ) {
                    Text("存为常用", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = ServiceKind.Drinking.ink)
                }
            }
        }
    }

    if (showTmcampusUpdate) {
        s.tmcampusUpdate?.let { tmInfo ->
            top.kiespro.stdu.ui.update.TmcampusUpdateDialog(
                info = tmInfo,
                downloadState = downloadState,
                onStartDownload = { url -> model.startTmcampusDownload(tmInfo, url) },
                onCancelDownload = model::cancelTmcampusDownload,
                onInstallReady = { model.installDownloadedApk(context) },
                onOpenBrowser = { url -> top.kiespro.stdu.ui.update.openUpdateUrl(context, url) },
                onDismiss = {
                    showTmcampusUpdate = false
                    model.resetTmcampusDownloadIfFinished()
                },
            )
        }
    }

    if (showAddDialog && s.loggedIn) {
        AlertDialog(
            onDismissRequest = { showAddDialog = false },
            title = { Text("添加常用饮水机") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("选择添加方式，保存后可在列表里一键解锁：", color = InkMid, fontSize = 13.sp)
                    Spacer(Modifier.height(4.dp))
                    Button(
                        onClick = {
                            showAddDialog = false
                            presetScanner.launch("扫码添加常用饮水机")
                        },
                        modifier = Modifier.fillMaxWidth().height(46.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ServiceKind.Drinking.action,
                            contentColor = ServiceKind.Drinking.onAction,
                        ),
                    ) {
                        Icon(Icons.Outlined.QrCodeScanner, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("扫码 / 相册识图添加")
                    }
                    OutlinedButton(
                        onClick = {
                            showAddDialog = false
                            showManualDialog = true
                        },
                        modifier = Modifier.fillMaxWidth().height(46.dp),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Icon(Icons.Outlined.Edit, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("手动输入设备编号")
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { showAddDialog = false }) { Text("取消") } },
            containerColor = CardWhite,
        )
    }

    if (showManualDialog && s.loggedIn) {
        var raw by rememberSaveable { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showManualDialog = false },
            title = { Text("手动添加${s.provider.label}饮水机") },
            text = {
                OutlinedTextField(
                    value = raw,
                    onValueChange = { raw = it },
                    label = { Text("设备编号或二维码链接") },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = { showManualDialog = false; model.bind(raw) },
                    enabled = raw.isNotBlank() && !s.busy,
                ) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { showManualDialog = false }) { Text("取消") } },
            containerColor = CardWhite,
        )
    }

    if (showVoucherLogin) {
        VoucherWebLoginDialog(
            onDismiss = { showVoucherLogin = false },
            onConfirmCookies = model::confirmVoucherWebLogin,
        )
    }

    if (showVoucherManage) {
        AlertDialog(
            onDismissRequest = { showVoucherManage = false },
            title = { Text("每日 0.1 元饮水券") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (s.voucherClaimedToday) "今日饮水券已领取。每天打开喝水页面时将自动静默领取，无需再跳转淘宝闪购。"
                        else "每天打开喝水页面时将自动通过淘宝闪购领取天猫校园 0.1 元专享饮水券。",
                        color = InkMid,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                    )
                    Spacer(Modifier.height(4.dp))
                    OutlinedButton(
                        onClick = {
                            showVoucherManage = false
                            model.claimDailyVoucher(silent = false)
                        },
                        enabled = !s.voucherBusy,
                        modifier = Modifier.fillMaxWidth().height(44.dp),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Text("立即检查 / 重新领取")
                    }
                    OutlinedButton(
                        onClick = {
                            showVoucherManage = false
                            showVoucherLogin = true
                        },
                        modifier = Modifier.fillMaxWidth().height(44.dp),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Text("重新登录淘宝闪购")
                    }
                    TextButton(
                        onClick = {
                            showVoucherManage = false
                            model.disconnectVoucher()
                        },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    ) {
                        Text("退出闪购登录并关闭自动领券")
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { showVoucherManage = false }) { Text("关闭") } },
            containerColor = CardWhite,
        )
    }
}

@Composable
private fun DailyWaterVoucherStrip(
    loggedIn: Boolean,
    claimedToday: Boolean,
    busy: Boolean,
    expired: Boolean,
    note: String,
    onLogin: () -> Unit,
    onDismiss: () -> Unit,
    onManage: () -> Unit,
) {
    if (loggedIn) {
        val bg = when {
            expired -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f)
            claimedToday -> Color(0x1407C160)
            else -> ServiceKind.Drinking.soft
        }
        val fg = when {
            expired -> MaterialTheme.colorScheme.error
            claimedToday -> Color(0xFF07C160)
            else -> ServiceKind.Drinking.ink
        }
        val label = when {
            busy -> "自动领 0.1 元饮水券已开启 · 领取中…"
            expired -> "自动领 0.1 元饮水券已过期 · 点此重新登录"
            claimedToday -> "自动领 0.1 元饮水券已开启 · 今日已领"
            note.isNotBlank() -> "自动领券已开启 · $note"
            else -> "自动领 0.1 元饮水券已开启"
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(bg)
                .clickable(enabled = !busy) { if (expired) onLogin() else onManage() }
                .padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (busy) {
                CircularProgressIndicator(
                    modifier = Modifier.size(13.dp),
                    strokeWidth = 1.8.dp,
                    color = fg,
                )
            } else {
                Icon(
                    imageVector = if (claimedToday) Icons.Outlined.CheckCircle else Icons.Outlined.ConfirmationNumber,
                    contentDescription = null,
                    tint = fg,
                    modifier = Modifier.size(15.dp),
                )
            }
            Text(
                text = label,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = Icons.Outlined.ChevronRight,
                contentDescription = null,
                tint = fg.copy(alpha = 0.7f),
                modifier = Modifier.size(16.dp),
            )
        }
        return
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(CardWhite)
            .padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = Icons.Outlined.ConfirmationNumber,
            contentDescription = null,
            tint = ServiceKind.Drinking.ink,
            modifier = Modifier.size(18.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "每日 0.1 元饮水券",
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = InkDark,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "开启后每天打开自动领",
                fontSize = 11.sp,
                color = InkGray,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        TextButton(
            onClick = onDismiss,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
            modifier = Modifier.height(30.dp),
        ) {
            Text("忽略", fontSize = 12.sp, color = InkGray)
        }
        FilledTonalButton(
            onClick = onLogin,
            shape = RoundedCornerShape(12.dp),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
            modifier = Modifier.height(30.dp),
            colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = ServiceKind.Drinking.soft,
                contentColor = ServiceKind.Drinking.ink,
            ),
        ) {
            Text("开启", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun PresetWaterDeviceRow(
    device: WaterDevice,
    isTmall: Boolean,
    managing: Boolean,
    busy: Boolean,
    isProcessing: Boolean,
    cooldownSeconds: Int,
    onUnlock: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(CardWhite)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = device.name,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = InkDark,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val sub = when {
                managing -> listOf(device.address, device.id).filter { it.isNotBlank() }.joinToString(" · ")
                device.address.isNotBlank() -> device.address
                else -> "设备号 ${device.id}"
            }
            Text(
                text = sub,
                fontSize = 12.sp,
                color = InkGray,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        if (managing) {
            IconButton(onClick = onDelete, enabled = !busy) {
                Icon(Icons.Outlined.DeleteOutline, contentDescription = "移除设备", tint = MaterialTheme.colorScheme.error)
            }
        } else {
            Button(
                onClick = onUnlock,
                enabled = !busy && cooldownSeconds == 0,
                shape = RoundedCornerShape(20.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = ServiceKind.Drinking.action,
                    contentColor = ServiceKind.Drinking.onAction,
                ),
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 0.dp),
                modifier = Modifier.height(40.dp),
            ) {
                if (isProcessing) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = ServiceKind.Drinking.onAction)
                } else {
                    Text(
                        text = when {
                            cooldownSeconds > 0 -> "${cooldownSeconds}s"
                            isTmall -> "解锁接水"
                            else -> "启动接水"
                        },
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

@Composable
internal fun WaterProviderSelector(
    selected: WaterProvider,
    tmallLoggedIn: Boolean,
    life798LoggedIn: Boolean,
    enabled: Boolean,
    onSelect: (WaterProvider) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(CardWhite)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        WaterProvider.entries.forEach { item ->
            val isSelected = item == selected
            val isLogged = if (item == WaterProvider.TMALL) tmallLoggedIn else life798LoggedIn
            Row(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 38.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (isSelected) ServiceKind.Drinking.soft else Color.Transparent)
                    .clickable(enabled = enabled) { onSelect(item) },
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = item.label,
                    fontSize = 14.sp,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                    color = if (isSelected) ServiceKind.Drinking.ink else InkMid,
                    modifier = Modifier.weight(1f, fill = false),
                    textAlign = TextAlign.Center,
                )
                if (isLogged) {
                    Spacer(Modifier.width(6.dp))
                    Box(
                        Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF07C160)),
                    )
                }
            }
        }
    }
}

@Composable
internal fun WaterLogin(
    s: WaterUiState,
    model: WaterViewModel,
    showHeading: Boolean = true,
    submitLabel: String? = null,
    onQuickScan: (() -> Unit)? = null,
) {
    when (s.provider) {
        WaterProvider.TMALL -> TmallWaterLogin(
            s = s,
            model = model,
            showHeading = showHeading,
            submitLabel = submitLabel ?: "从天猫校园同步登录态",
            onQuickScan = onQuickScan,
        )
        WaterProvider.LIFE798 -> Life798WaterLogin(
            s = s,
            model = model,
            showHeading = showHeading,
            submitLabel = submitLabel ?: "登录慧生活798",
            onQuickScan = onQuickScan,
        )
    }
}

@Composable
private fun TmallWaterLogin(
    s: WaterUiState,
    model: WaterViewModel,
    showHeading: Boolean,
    submitLabel: String,
    onQuickScan: (() -> Unit)?,
) {
    var showPaste by rememberSaveable { mutableStateOf(false) }

    LifeCard {
        if (showHeading) {
            Text("连接天猫校园直饮水", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = InkDark)
            Spacer(Modifier.height(6.dp))
            Text(
                "同步天猫校园登录态或手动导入 cookie2 后即可扫码接水（有效期约 24 天）",
                color = InkGray,
                fontSize = 12.sp,
            )
            Spacer(Modifier.height(18.dp))
        }
        Button(
            onClick = model::syncFromTmall,
            enabled = !s.busy,
            modifier = Modifier.fillMaxWidth().height(50.dp),
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = ServiceKind.Drinking.action,
                contentColor = ServiceKind.Drinking.onAction,
            ),
        ) {
            if (s.busy) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = ServiceKind.Drinking.onAction)
            } else {
                Icon(Icons.Outlined.Sync, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(submitLabel, fontWeight = FontWeight.SemiBold)
            }
        }
        Spacer(Modifier.height(8.dp))
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            TextButton(onClick = { showPaste = true }, enabled = !s.busy) {
                Text("手动导入 cookie2", fontSize = 13.sp)
            }
            if (onQuickScan != null) {
                TextButton(onClick = onQuickScan, enabled = !s.busy) {
                    Icon(Icons.Outlined.QrCodeScanner, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("扫码识别平台", fontSize = 13.sp)
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Text("登录态仅加密保存在本机，与慧生活798账户互不干扰", color = InkGray, fontSize = 12.sp)
    }

    s.tmallSyncDiag?.let { diag ->
        Spacer(Modifier.height(10.dp))
        TmallSyncDiagnosticCard(diag)
    }

    if (showPaste) {
        var raw by rememberSaveable { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showPaste = false },
            title = { Text("手动导入天猫校园登录态") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("粘贴 .confong.cn 域的 cookie2，或完整 Cookie 头 / JSON", color = InkMid, fontSize = 12.sp)
                    OutlinedTextField(
                        value = raw,
                        onValueChange = { raw = it },
                        label = { Text("cookie2 或 JSON") },
                        minLines = 3,
                        maxLines = 6,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { showPaste = false; model.importManual(raw) },
                    enabled = raw.isNotBlank() && !s.busy,
                ) { Text("导入") }
            },
            dismissButton = { TextButton(onClick = { showPaste = false }) { Text("取消") } },
            containerColor = CardWhite,
        )
    }
}

@Composable
private fun TmallSyncDiagnosticCard(diag: TmallSyncDiagnostic) {
    val context = LocalContext.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(CardWhite)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        AdaptivePair(
            leading = {
                Text(
                    text = "导入步骤诊断（${diag.source}）",
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = InkDark,
                )
            },
        ) {
            TextButton(
                onClick = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("tmall_sync_diag", diag.formatReport()))
                    Toast.makeText(context, "已复制诊断信息（不含敏感凭证）", Toast.LENGTH_SHORT).show()
                },
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                modifier = Modifier.heightIn(min = 28.dp),
            ) {
                Icon(Icons.Outlined.ContentCopy, null, Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
                Text("复制诊断", fontSize = 12.sp)
            }
        }

        diag.steps.forEach { step ->
            val iconTint = if (step.passed) Color(0xFF07C160) else MaterialTheme.colorScheme.error
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = if (step.passed) Icons.Outlined.CheckCircle else Icons.Outlined.ErrorOutline,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.padding(top = 1.dp).size(16.dp),
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(
                        text = "步骤 ${step.index}/5 · ${step.name}",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = if (step.passed) InkDark else MaterialTheme.colorScheme.error,
                    )
                    Text(
                        text = step.detail,
                        fontSize = 11.5.sp,
                        color = InkMid,
                        lineHeight = 16.sp,
                    )
                }
            }
        }

        if (diag.guide.isNotBlank()) {
            Text(
                text = "建议：${diag.guide}",
                fontSize = 12.sp,
                color = InkDark,
                lineHeight = 17.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(ServiceKind.Drinking.soft)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            )
        }
    }
}

@Composable
private fun Life798WaterLogin(
    s: WaterUiState,
    model: WaterViewModel,
    showHeading: Boolean,
    submitLabel: String,
    onQuickScan: (() -> Unit)?,
) {
    LifeCard {
        if (showHeading) {
            Text("登录慧生活798", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = InkDark)
            Spacer(Modifier.height(6.dp))
            Text("首次使用完成登录，之后即可直接启动慧生活798饮水机", color = InkGray, fontSize = 12.sp)
            Spacer(Modifier.height(18.dp))
        }
        OutlinedTextField(
            value = s.phone,
            onValueChange = model::phone,
            label = { Text("手机号") },
            singleLine = true,
            enabled = !s.busy,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = s.graphCode,
                onValueChange = model::graph,
                label = { Text("图形验证码") },
                singleLine = true,
                enabled = !s.busy,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = model::loadCaptcha,
                enabled = !s.busy && s.validPhone && s.life798Configured,
                modifier = Modifier.width(112.dp).height(56.dp),
            ) {
                if (s.captcha != null) Image(s.captcha.asImageBitmap(), "点击刷新图形验证码", Modifier.fillMaxSize())
                else Text("获取图形码", fontSize = 12.sp)
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = s.smsCode,
                onValueChange = model::sms,
                label = { Text("短信验证码") },
                singleLine = true,
                enabled = !s.busy,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = model::sendSms,
                enabled = !s.busy && s.validPhone && s.captcha != null && s.graphCode.isNotBlank() && s.smsSeconds == 0,
                modifier = Modifier.width(112.dp),
            ) {
                Text(if (s.smsSeconds > 0) "${s.smsSeconds}s 后重发" else "发送验证码", fontSize = 12.sp)
            }
        }
        Spacer(Modifier.height(18.dp))
        Button(
            onClick = model::login798,
            enabled = !s.busy && s.validPhone && s.smsCode.isNotBlank() && s.life798Configured,
            modifier = Modifier.fillMaxWidth().height(50.dp),
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = ServiceKind.Drinking.action,
                contentColor = ServiceKind.Drinking.onAction,
            ),
        ) {
            if (s.busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = ServiceKind.Drinking.onAction)
            else Text(submitLabel, fontWeight = FontWeight.SemiBold)
        }
        if (onQuickScan != null) {
            Spacer(Modifier.height(6.dp))
            TextButton(
                onClick = onQuickScan,
                enabled = !s.busy,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            ) {
                Icon(Icons.Outlined.QrCodeScanner, null, Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("不确定平台？扫码识别饮水机", fontSize = 13.sp)
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            if (s.life798Configured) "登录信息加密保存在本机，与天猫校园账户互不干扰"
            else "慧生活798服务暂未配置，请联系应用维护者",
            color = InkGray,
            fontSize = 12.sp,
        )
    }
}

@Composable
internal fun LifePage(embedded: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    val adaptive = LocalAdaptiveLayout.current
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val topPadding = when {
        embedded && adaptive.isCompactHeight -> 6.dp
        embedded -> 10.dp
        adaptive.isCompactHeight -> 8.dp
        else -> 12.dp
    }
    Column(
        Modifier.fillMaxSize().background(appBackground())
            .then(if (embedded) Modifier else Modifier.statusBarsPadding())
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(top = topPadding, bottom = adaptive.bottomBarInset + navBarBottom),
        verticalArrangement = Arrangement.spacedBy(if (adaptive.isCompactHeight) 10.dp else 14.dp),
        content = content,
    )
}

@Composable
internal fun LifeHeader(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    kind: ServiceKind = ServiceKind.Drinking,
) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(kind.soft).padding(20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Icon(icon, null, Modifier.size(44.dp), tint = kind.ink)
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 28.sp, fontWeight = FontWeight.Bold, color = InkDark)
            Spacer(Modifier.height(6.dp))
            Text(subtitle, fontSize = 14.sp, color = InkMid)
        }
    }
}

@Composable
internal fun LifeCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(CardWhite).padding(20.dp),
        content = content,
    )
}
