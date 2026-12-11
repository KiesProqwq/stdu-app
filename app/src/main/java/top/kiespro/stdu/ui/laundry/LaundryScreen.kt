package top.kiespro.stdu.ui.laundry

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import top.kiespro.stdu.data.laundry.YiheDevice
import top.kiespro.stdu.data.laundry.YiheDeviceStatus
import top.kiespro.stdu.data.laundry.YiheLaundryApi
import top.kiespro.stdu.data.laundry.YiheMode
import top.kiespro.stdu.ui.navigation.LocalPageActive
import top.kiespro.stdu.ui.scanner.QrScannerContract
import top.kiespro.stdu.ui.theme.*
import top.kiespro.stdu.ui.water.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LaundryScreen(model: LaundryViewModel = viewModel(), embedded: Boolean = false) {
    LifeTheme(ServiceKind.Laundry) {
        LaundryScreenContent(model = model, embedded = embedded)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LaundryScreenContent(model: LaundryViewModel, embedded: Boolean) {
    val s by model.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val kind = ServiceKind.Laundry

    var showLoginDialog by rememberSaveable { mutableStateOf(false) }
    var showAddDialog by rememberSaveable { mutableStateOf(false) }
    var showManualDialog by rememberSaveable { mutableStateOf(false) }
    var showRechargeDialog by rememberSaveable { mutableStateOf(false) }
    var showLogoutConfirm by rememberSaveable { mutableStateOf(false) }
    var managing by rememberSaveable { mutableStateOf(false) }
    var pendingStart by remember { mutableStateOf<Pair<YiheDevice, YiheMode>?>(null) }

    val quickScanner = rememberLauncherForActivityResult(QrScannerContract()) { code ->
        if (!code.isNullOrBlank()) model.lookupAndOpen(code, saveAsFavorite = false)
    }
    val favoriteScanner = rememberLauncherForActivityResult(QrScannerContract()) { code ->
        if (!code.isNullOrBlank()) model.lookupAndOpen(code, saveAsFavorite = true)
    }

    LaunchedEffect(s.devices.size, s.noticeDismissed, s.loginPromptDismissed, s.loggedIn) {
        if (s.devices.isEmpty() && !s.noticeDismissed && (s.loggedIn || !s.loginPromptDismissed)) {
            managing = false
        }
    }

    val active = LocalPageActive.current
    LifecycleResumeEffect(active) {
        if (active) model.onPageResume()
        onPauseOrDispose { }
    }

    LifePage(embedded = embedded) {
        if (!embedded) LifeHeader("洗衣", "一合物联 · 宿舍洗衣机", Icons.Outlined.LocalLaundryService, kind)

        // Dismissible usage notice card
        if (!s.noticeDismissed) {
            LaundryUsageNoticeCard(
                kind = kind,
                onDismiss = model::dismissNotice,
            )
        }

        // Account & balance card (hidden when unlogged and user chose to ignore login)
        if (s.loggedIn || !s.loginPromptDismissed) {
            LaundryAccountCard(
                state = s,
                kind = kind,
                onLogin = { showLoginDialog = true },
                onDismissLogin = model::dismissLoginPrompt,
                onRecharge = { showRechargeDialog = true },
                onRefresh = { model.refreshAll(silent = false) },
                onLogout = { showLogoutConfirm = true },
            )
        }

        // Primary action row: Scan + Add Favorite
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Button(
                onClick = { quickScanner.launch("扫码查看或启动洗衣机") },
                enabled = !s.busy,
                modifier = Modifier.weight(1.35f).height(48.dp),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = kind.action,
                    contentColor = Color.White,
                ),
                contentPadding = PaddingValues(horizontal = 14.dp),
            ) {
                Icon(Icons.Outlined.QrCodeScanner, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("扫码洗衣", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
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
                Icon(Icons.Outlined.Add, null, Modifier.size(18.dp), tint = kind.ink)
                Spacer(Modifier.width(4.dp))
                Text("添加常用", fontWeight = FontWeight.Medium, fontSize = 14.sp)
            }
        }

        // Busy hint strip (when scanning / starting)
        if (s.busy && !s.busyHint.isNullOrBlank()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(kind.soft)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = kind.ink)
                Text(s.busyHint.orEmpty(), fontSize = 13.sp, color = kind.ink, fontWeight = FontWeight.Medium)
            }
        }

        // Favorite machines header
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "常用洗衣机",
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = InkMid,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (s.devices.isNotEmpty()) {
                    TextButton(
                        onClick = { model.refreshAll(silent = false) },
                        enabled = !s.refreshing && !s.busy,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        if (s.refreshing) {
                            CircularProgressIndicator(Modifier.size(13.dp), strokeWidth = 1.8.dp, color = kind.ink)
                            Spacer(Modifier.width(4.dp))
                        }
                        Text("刷新状态", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = kind.ink)
                    }
                }
                if (s.devices.isNotEmpty() || s.noticeDismissed || (!s.loggedIn && s.loginPromptDismissed)) {
                    TextButton(
                        onClick = { managing = !managing },
                        enabled = !s.busy,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        Text(
                            if (managing) "完成" else "管理",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = InkMid,
                        )
                    }
                }
            }
        }

        // Favorite machine list
        if (s.devices.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(CardWhite)
                    .padding(horizontal = 18.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text("还没有常用洗衣机", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = InkDark)
                Text(
                    "添加宿舍楼层的洗衣机后，无需登录即可远程查看是否被占用，点开机器可直接跳转支付宝小程序启动。",
                    fontSize = 12.sp,
                    color = InkGray,
                    lineHeight = 18.sp,
                )
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                s.devices.forEach { device ->
                    LaundryDeviceRow(
                        device = device,
                        status = s.statuses[device.devMac],
                        loading = device.devMac in s.loadingStatusMacs,
                        kind = kind,
                        managing = managing,
                        onClick = { model.openDevice(device) },
                        onDelete = { model.removeDevice(device.devMac) },
                    )
                }
            }
        }

        if (managing && (s.noticeDismissed || (!s.loggedIn && s.loginPromptDismissed))) {
            TextButton(
                onClick = model::restorePrompts,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            ) {
                Text("恢复使用说明与账号登录入口", fontSize = 12.sp, color = InkMid)
            }
        }

        ServiceMessage(
            message = s.message,
            error = s.error,
            retry = s.error && s.devices.isNotEmpty(),
            busy = s.busy || s.refreshing,
            onRetry = { model.refreshAll(silent = false) },
        )
    }

    // Machine detail & start bottom sheet
    s.activeDevice?.let { device ->
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { if (!s.busy) model.closeDeviceSheet() },
            sheetState = sheetState,
            containerColor = SheetColor,
        ) {
            LaundryDeviceSheetContent(
                device = device,
                status = s.statuses[device.devMac],
                loadingStatus = device.devMac in s.loadingStatusMacs,
                isFavorite = s.devices.any { it.devMac == device.devMac },
                state = s,
                kind = kind,
                onRefreshStatus = { model.refreshSingleDevice(device) },
                onToggleFavorite = { model.toggleFavorite(device) },
                onSelectMode = model::selectMode,
                onRequestStart = { mode -> pendingStart = device to mode },
                onOpenAlipay = { LaundryExternalLauncher.openAlipayMiniProgram(context, device.devMac) },
                onOpenYiheApp = { LaundryExternalLauncher.openYiheAppForWeChatRecharge(context) },
                onOpenLogin = { showLoginDialog = true },
            )
        }
    }

    // Confirm real-money start dialog
    pendingStart?.let { (device, mode) ->
        AlertDialog(
            onDismissRequest = { pendingStart = null },
            title = { Text("确认启动洗衣机") },
            text = {
                Text(
                    "设备：${device.devName}\n模式：${mode.label}（¥${YiheLaundryApi.formatCompactPrice(mode.priceLi)}）\n\n确认后将从一合物联账户余额扣款并立即下发启动指令；若设备未响应将自动撤单退费。",
                    fontSize = 14.sp,
                    color = InkMid,
                    lineHeight = 20.sp,
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        pendingStart = null
                        model.startDevice(device, mode)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = kind.action, contentColor = Color.White),
                ) {
                    Text("确认启动")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingStart = null }) { Text("取消") }
            },
            containerColor = CardWhite,
        )
    }

    // Add favorite chooser dialog
    if (showAddDialog) {
        AlertDialog(
            onDismissRequest = { showAddDialog = false },
            title = { Text("添加常用洗衣机") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("添加后可在宿舍直接查看每台洗衣机是否空闲：", color = InkMid, fontSize = 13.sp)
                    Spacer(Modifier.height(4.dp))
                    Button(
                        onClick = {
                            showAddDialog = false
                            favoriteScanner.launch("扫码添加常用洗衣机")
                        },
                        modifier = Modifier.fillMaxWidth().height(46.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = kind.action, contentColor = Color.White),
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

    // Manual devMac input dialog
    if (showManualDialog) {
        var raw by rememberSaveable { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showManualDialog = false },
            title = { Text("输入洗衣机编号") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "输入机身二维码旁的设备号（如 YH2436000903）或扫码链接：",
                        fontSize = 13.sp,
                        color = InkMid,
                    )
                    OutlinedTextField(
                        value = raw,
                        onValueChange = { raw = it },
                        singleLine = true,
                        placeholder = { Text("例如 YH2436000903") },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showManualDialog = false
                        model.lookupAndOpen(raw, saveAsFavorite = true)
                    },
                    enabled = raw.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = kind.action, contentColor = Color.White),
                ) {
                    Text("添加")
                }
            },
            dismissButton = {
                TextButton(onClick = { showManualDialog = false }) { Text("取消") }
            },
            containerColor = CardWhite,
        )
    }

    // Login dialog (SMS or Password)
    if (showLoginDialog) {
        LaundryLoginDialog(
            state = s,
            kind = kind,
            onDismiss = { showLoginDialog = false },
            onSendSms = model::sendSmsCode,
            onLoginSms = { phone, code -> model.loginBySms(phone, code) { showLoginDialog = false } },
            onLoginPwd = { phone, pwd -> model.loginByPassword(phone, pwd) { showLoginDialog = false } },
        )
    }

    // Recharge dialog (Official Yihe App for App balance + Alipay MiniProgram for direct pay; NO WeChat MiniProgram)
    if (showRechargeDialog) {
        val defaultMac = s.activeDevice?.devMac ?: s.devices.firstOrNull()?.devMac
        AlertDialog(
            onDismissRequest = { showRechargeDialog = false },
            title = { Text("充值与付款说明") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "仅官方「一合物联」App 充值会进入当前账户余额；支付宝小程序与官方 App 余额不互通。",
                        fontSize = 13.sp,
                        color = InkMid,
                        lineHeight = 19.sp,
                    )
                    Button(
                        onClick = {
                            showRechargeDialog = false
                            LaundryExternalLauncher.openYiheAppForWeChatRecharge(context)
                        },
                        modifier = Modifier.fillMaxWidth().height(46.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = kind.action,
                            contentColor = Color.White,
                        ),
                    ) {
                        Text("打开一合物联 App（充值余额）", fontWeight = FontWeight.SemiBold)
                    }
                    OutlinedButton(
                        onClick = {
                            showRechargeDialog = false
                            LaundryExternalLauncher.openAlipayMiniProgram(context, defaultMac)
                        },
                        modifier = Modifier.fillMaxWidth().height(46.dp),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Text("改用支付宝小程序直付（不进当前余额）", fontWeight = FontWeight.Medium, color = Color(0xFF1677FF))
                    }
                    Text(
                        "在官方 App 充完余额后切回铁大通会自动刷新余额。",
                        fontSize = 11.sp,
                        color = InkGray,
                        lineHeight = 16.sp,
                    )
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showRechargeDialog = false }) { Text("关闭") }
            },
            containerColor = CardWhite,
        )
    }

    // Logout confirmation dialog
    if (showLogoutConfirm) {
        AlertDialog(
            onDismissRequest = { showLogoutConfirm = false },
            title = { Text("退出一合物联账户") },
            text = { Text("退出后仍可免登录查看常用洗衣机的空闲状态。", fontSize = 14.sp, color = InkMid) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showLogoutConfirm = false
                        model.logout()
                    },
                ) {
                    Text("退出", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showLogoutConfirm = false }) { Text("取消") }
            },
            containerColor = CardWhite,
        )
    }
}

@Composable
private fun LaundryUsageNoticeCard(
    kind: ServiceKind,
    onDismiss: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(kind.soft)
            .padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(Icons.Outlined.Info, contentDescription = null, modifier = Modifier.size(16.dp), tint = kind.ink)
                Text("使用说明", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = kind.ink)
            }
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.size(28.dp),
            ) {
                Icon(Icons.Outlined.Close, contentDescription = "关闭提示", modifier = Modifier.size(16.dp), tint = kind.ink)
            }
        }
        Text(
            text = "• 余额直购仅支持先在官方「一合物联」App 充值，且支付宝与 App 余额不互通。\n" +
                "• 不登录账号也能直接跳转支付宝小程序免扫码开洗衣机。\n" +
                "• 日常仅建议不登录，用来查看洗衣机是否被占用。",
            fontSize = 12.sp,
            color = InkMid,
            lineHeight = 18.sp,
            modifier = Modifier.padding(end = 6.dp),
        )
    }
}

@Composable
private fun LaundryAccountCard(
    state: LaundryUiState,
    kind: ServiceKind,
    onLogin: () -> Unit,
    onDismissLogin: () -> Unit,
    onRecharge: () -> Unit,
    onRefresh: () -> Unit,
    onLogout: () -> Unit,
) {
    val acc = state.account
    val pillBg = if (IsDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.045f)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(CardWhite)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (acc == null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(kind.soft),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Outlined.LocalLaundryService, null, Modifier.size(21.dp), tint = kind.ink)
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("一合物联 · 未登录", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = InkDark)
                    Text("建议直接免登录查占用；有官方 App 余额再登录", fontSize = 12.sp, color = InkGray)
                }
                FilledTonalButton(
                    onClick = onLogin,
                    enabled = !state.busy,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = kind.soft,
                        contentColor = kind.ink,
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                    modifier = Modifier.height(34.dp),
                ) {
                    Text("登录", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                }
                IconButton(
                    onClick = onDismissLogin,
                    enabled = !state.busy,
                    modifier = Modifier.size(30.dp),
                ) {
                    Icon(Icons.Outlined.Close, contentDescription = "忽略登录建议", tint = InkGray, modifier = Modifier.size(17.dp))
                }
            }
        } else {
            // Top row: icon + account phone + refresh/logout icons (never squeezes balance)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(kind.soft),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Outlined.AccountBalanceWallet, null, Modifier.size(19.dp), tint = kind.ink)
                }
                Text(
                    text = "一合物联 · ${state.maskedPhone}",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = InkMid,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    IconButton(
                        onClick = onRefresh,
                        enabled = !state.refreshing && !state.busy,
                        modifier = Modifier.size(32.dp),
                    ) {
                        Icon(
                            Icons.Outlined.Refresh,
                            contentDescription = "刷新余额",
                            tint = InkMid,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    IconButton(
                        onClick = onLogout,
                        enabled = !state.busy,
                        modifier = Modifier.size(32.dp),
                    ) {
                        Icon(
                            Icons.AutoMirrored.Outlined.Logout,
                            contentDescription = "退出",
                            tint = InkGray,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }

            // Bottom row: balance value + recharge button aligned horizontally
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "¥${YiheLaundryApi.formatBalance(acc.totalBalanceLi)}",
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                        color = InkDark,
                        maxLines = 1,
                        softWrap = false,
                    )
                    if (acc.giftBalanceLi > 0) {
                        Text(
                            text = "含赠 ¥${YiheLaundryApi.formatBalance(acc.giftBalanceLi)}",
                            fontSize = 11.sp,
                            color = kind.ink,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier
                                .padding(bottom = 3.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(kind.soft)
                                .padding(horizontal = 6.dp, vertical = 1.dp),
                        )
                    } else {
                        Text(
                            text = "可用余额",
                            fontSize = 12.sp,
                            color = InkGray,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(bottom = 3.dp),
                        )
                    }
                }
                FilledTonalButton(
                    onClick = onRecharge,
                    enabled = !state.busy,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = pillBg,
                        contentColor = InkDark,
                    ),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
                    modifier = Modifier.height(36.dp),
                ) {
                    Text("充值", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

@Composable
private fun LaundryDeviceRow(
    device: YiheDevice,
    status: YiheDeviceStatus?,
    loading: Boolean,
    kind: ServiceKind,
    managing: Boolean,
    onClick: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(CardWhite)
            .clickable(enabled = !managing, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(kind.soft),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Outlined.LocalLaundryService, null, Modifier.size(23.dp), tint = kind.ink)
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = device.devName,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = InkDark,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val subtitle = buildString {
                append(device.devMac)
                if (device.areaName.isNotBlank()) append(" · ").append(device.areaName)
                if (!device.is4G) append(" · 蓝牙款")
            }
            Text(
                text = subtitle,
                fontSize = 12.sp,
                color = InkGray,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (managing) {
            IconButton(onClick = onDelete) {
                Icon(Icons.Outlined.DeleteOutline, contentDescription = "删除", tint = MaterialTheme.colorScheme.error)
            }
        } else {
            StatusBadge(status = status, loading = loading)
        }
    }
}

@Composable
private fun StatusBadge(status: YiheDeviceStatus?, loading: Boolean) {
    val (label, bg, fg) = when {
        loading && status == null -> Triple(
            "查询中",
            if (IsDark) Color.White.copy(alpha = 0.08f) else Color(0xFFF0F2F5),
            InkGray,
        )
        status == null -> Triple(
            "未知",
            if (IsDark) Color.White.copy(alpha = 0.08f) else Color(0xFFF0F2F5),
            InkGray,
        )
        !status.isUse -> Triple(
            "已禁用",
            if (IsDark) Color(0xFF3A2022) else Color(0xFFFDECEC),
            if (IsDark) Color(0xFFFF8A80) else Color(0xFFC62828),
        )
        !status.online -> Triple(
            "离线",
            if (IsDark) Color.White.copy(alpha = 0.08f) else Color(0xFFEDEDEF),
            InkGray,
        )
        status.isFault -> Triple(
            "故障",
            if (IsDark) Color(0xFF3A2022) else Color(0xFFFDECEC),
            if (IsDark) Color(0xFFFF8A80) else Color(0xFFC62828),
        )
        status.isIdle -> Triple(
            "空闲可用",
            if (IsDark) Color(0xFF133827) else Color(0xFFE7F7EE),
            if (IsDark) Color(0xFF6FE3A8) else Color(0xFF137A4B),
        )
        status.isInUse -> Triple(
            "使用中",
            if (IsDark) Color(0xFF3B2B15) else Color(0xFFFFF3E0),
            if (IsDark) Color(0xFFFFCA7A) else Color(0xFFC76A00),
        )
        else -> Triple(
            status.useDesc.ifBlank { "未知" },
            if (IsDark) Color.White.copy(alpha = 0.08f) else Color(0xFFF0F2F5),
            InkGray,
        )
    }

    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (loading) {
            CircularProgressIndicator(Modifier.size(11.dp), strokeWidth = 1.6.dp, color = fg)
        }
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = fg)
    }
}

@Composable
private fun LaundryDeviceSheetContent(
    device: YiheDevice,
    status: YiheDeviceStatus?,
    loadingStatus: Boolean,
    isFavorite: Boolean,
    state: LaundryUiState,
    kind: ServiceKind,
    onRefreshStatus: () -> Unit,
    onToggleFavorite: () -> Unit,
    onSelectMode: (Int) -> Unit,
    onRequestStart: (YiheMode) -> Unit,
    onOpenAlipay: () -> Unit,
    onOpenYiheApp: () -> Unit,
    onOpenLogin: () -> Unit,
) {
    val displayModes = device.displayModes
    val selectedMode = displayModes.firstOrNull { it.chooseIdx == state.selectedChooseIdx }
    val acc = state.account
    val balanceLi = acc?.totalBalanceLi ?: 0
    val hasEnoughBalance = acc != null && selectedMode != null && balanceLi >= selectedMode.priceLi
    val canStartNow = hasEnoughBalance && device.is4G && (status == null || status.isIdle) && !state.busy

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp)
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(device.devName, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = InkDark)
                val meta = buildString {
                    if (device.ispName.isNotBlank()) append(device.ispName).append(" · ")
                    if (device.areaName.isNotBlank()) append(device.areaName).append(" · ")
                    append(device.devMac)
                }
                Text(meta, fontSize = 12.sp, color = InkGray)
            }
            StatusBadge(status = status, loading = loadingStatus)
            IconButton(onClick = onRefreshStatus, enabled = !loadingStatus && !state.busy) {
                Icon(Icons.Outlined.Refresh, contentDescription = "刷新状态", tint = InkMid)
            }
            IconButton(onClick = onToggleFavorite, enabled = !state.busy) {
                Icon(
                    if (isFavorite) Icons.Outlined.Star else Icons.Outlined.StarBorder,
                    contentDescription = if (isFavorite) "取消收藏" else "收藏常用",
                    tint = if (isFavorite) kind.ink else InkGray,
                )
            }
        }

        if (status != null && status.isFault && status.errDesc.isNotBlank()) {
            Text(
                "设备故障：${status.errDesc}",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.errorContainer)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }

        if (acc == null) {
            // Unlogged mode: do not show washing modes; keep it clean for occupancy check + Alipay jump.
            Text(
                text = "未登录可直接跳转支付宝小程序免扫码开洗衣机（支付宝与官方 App 余额不互通）。",
                fontSize = 12.sp,
                color = InkGray,
                lineHeight = 18.sp,
            )
            Button(
                onClick = onOpenAlipay,
                enabled = !state.busy,
                modifier = Modifier.fillMaxWidth().height(50.dp),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF1677FF),
                    contentColor = Color.White,
                ),
            ) {
                Text("跳转支付宝小程序开洗衣机（免扫码）", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }
            if (!state.loginPromptDismissed) {
                TextButton(
                    onClick = onOpenLogin,
                    enabled = !state.busy,
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                ) {
                    Text("已有官方 App 余额？登录账号直接启动", fontSize = 13.sp, color = kind.ink)
                }
            }
        } else {
            if (!device.is4G) {
                Text(
                    "该设备为蓝牙连接款（非 4G），请直接通过下方支付宝小程序或官方一合物联 App 启动。",
                    fontSize = 12.sp,
                    color = InkMid,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(kind.soft)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }

            // Mode selector (shown only when logged in)
            if (displayModes.isNotEmpty()) {
                Text("选择洗涤模式", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = InkMid)
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    displayModes.chunked(2).forEach { rowModes ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            rowModes.forEach { mode ->
                                val selected = mode.chooseIdx == state.selectedChooseIdx
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(if (selected) kind.soft else CardWhite)
                                        .border(
                                            width = if (selected) 1.5.dp else 1.dp,
                                            color = if (selected) kind.action else Hairline,
                                            shape = RoundedCornerShape(16.dp),
                                        )
                                        .clickable(enabled = !state.busy) { onSelectMode(mode.chooseIdx) }
                                        .padding(vertical = 12.dp, horizontal = 12.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        text = "¥${YiheLaundryApi.formatCompactPrice(mode.priceLi)}",
                                        fontSize = 18.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (selected) kind.ink else InkDark,
                                    )
                                    Text(
                                        text = mode.label,
                                        fontSize = 13.sp,
                                        color = if (selected) kind.ink else InkMid,
                                    )
                                }
                            }
                            if (rowModes.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }

            // Balance status line
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (IsDark) Color.White.copy(alpha = 0.05f) else Color.Black.copy(alpha = 0.03f))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("官方 App 余额", fontSize = 13.sp, color = InkMid)
                val shortage = if (selectedMode != null && balanceLi < selectedMode.priceLi) {
                    "（还差 ¥${YiheLaundryApi.formatBalance(selectedMode.priceLi - balanceLi)}）"
                } else {
                    ""
                }
                Text(
                    "¥${YiheLaundryApi.formatBalance(balanceLi)}$shortage",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (shortage.isNotEmpty()) MaterialTheme.colorScheme.error else InkDark,
                )
            }

            if (state.busy && !state.busyHint.isNullOrBlank()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = kind.ink)
                    Spacer(Modifier.width(8.dp))
                    Text(state.busyHint.orEmpty(), fontSize = 13.sp, color = kind.ink, fontWeight = FontWeight.Medium)
                }
            }

            // Primary native start button when balance covers selected mode
            if (device.is4G && (selectedMode == null || hasEnoughBalance)) {
                val btnText = when {
                    selectedMode == null -> "请先选择洗涤模式"
                    status != null && status.isInUse -> "洗衣机使用中"
                    status != null && !status.online -> "设备离线"
                    status != null && status.isFault -> "设备异常"
                    else -> "余额启动 · ${selectedMode.label} ¥${YiheLaundryApi.formatCompactPrice(selectedMode.priceLi)}"
                }
                Button(
                    onClick = { selectedMode?.let(onRequestStart) },
                    enabled = canStartNow,
                    modifier = Modifier.fillMaxWidth().height(50.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = kind.action, contentColor = Color.White),
                ) {
                    Text(btnText, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                }
            }

            // Recharge / direct pay options (Alipay & App balances are NOT shared; NO WeChat MiniProgram)
            val showExternalPrimary = !device.is4G || (selectedMode != null && !hasEnoughBalance)
            if (showExternalPrimary) {
                Button(
                    onClick = onOpenYiheApp,
                    enabled = !state.busy,
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = kind.action,
                        contentColor = Color.White,
                    ),
                ) {
                    Text("打开一合物联 App（充值余额）", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
                OutlinedButton(
                    onClick = onOpenAlipay,
                    enabled = !state.busy,
                    modifier = Modifier.fillMaxWidth().height(46.dp),
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, Hairline),
                ) {
                    Text("改用支付宝小程序直付（不扣 App 余额）", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = Color(0xFF1677FF))
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = onOpenYiheApp,
                        enabled = !state.busy,
                        modifier = Modifier.weight(1f).height(42.dp),
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, Hairline),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) {
                        Text("官方 App 充值", fontSize = 13.sp, color = InkMid)
                    }
                    OutlinedButton(
                        onClick = onOpenAlipay,
                        enabled = !state.busy,
                        modifier = Modifier.weight(1f).height(42.dp),
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, Hairline),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) {
                        Text("支付宝直付", fontSize = 13.sp, color = InkMid)
                    }
                }
            }
        }
    }
}

@Composable
internal fun LaundryLoginCard(state: LaundryUiState, model: LaundryViewModel) {
    val kind = ServiceKind.Laundry
    var mode by rememberSaveable { mutableIntStateOf(0) }
    var phone by rememberSaveable { mutableStateOf("") }
    var smsCode by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var showPwd by rememberSaveable { mutableStateOf(false) }
    val validPhone = YiheLaundryApi.isValidPhone(phone)

    LifeCard {
        Text("登录一合物联账户", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = InkDark)
        Spacer(Modifier.height(12.dp))
        LaundryLoginFields(
            state = state,
            kind = kind,
            mode = mode,
            onModeChange = { mode = it },
            phone = phone,
            onPhoneChange = { phone = it },
            smsCode = smsCode,
            onSmsCodeChange = { smsCode = it },
            password = password,
            onPasswordChange = { password = it },
            showPwd = showPwd,
            onToggleShowPwd = { showPwd = !showPwd },
            onSendSms = model::sendSmsCode,
        )
        Spacer(Modifier.height(14.dp))
        Button(
            onClick = {
                if (mode == 0) model.loginBySms(phone, smsCode)
                else model.loginByPassword(phone, password)
            },
            enabled = !state.busy && validPhone && (if (mode == 0) smsCode.length >= 4 else password.isNotBlank()),
            modifier = Modifier.fillMaxWidth().height(48.dp),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = kind.action, contentColor = Color.White),
        ) {
            if (state.busy) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
            } else {
                Text("登录", fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun LaundryLoginFields(
    state: LaundryUiState,
    kind: ServiceKind,
    mode: Int,
    onModeChange: (Int) -> Unit,
    phone: String,
    onPhoneChange: (String) -> Unit,
    smsCode: String,
    onSmsCodeChange: (String) -> Unit,
    password: String,
    onPasswordChange: (String) -> Unit,
    showPwd: Boolean,
    onToggleShowPwd: () -> Unit,
    onSendSms: (String) -> Unit,
) {
    val validPhone = YiheLaundryApi.isValidPhone(phone)
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(if (IsDark) Color.White.copy(alpha = 0.06f) else Color.Black.copy(alpha = 0.04f))
                .padding(3.dp),
        ) {
            listOf("短信登录", "密码登录").forEachIndexed { idx, label ->
                val active = mode == idx
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (active) CardWhite else Color.Transparent)
                        .clickable(enabled = !state.busy) { onModeChange(idx) }
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label,
                        fontSize = 13.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (active) kind.ink else InkMid,
                    )
                }
            }
        }

        OutlinedTextField(
            value = phone,
            onValueChange = { if (it.length <= 11) onPhoneChange(it.filter(Char::isDigit)) },
            label = { Text("手机号") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
        )

        if (mode == 0) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = smsCode,
                    onValueChange = { if (it.length <= 8) onSmsCodeChange(it.filter(Char::isDigit)) },
                    label = { Text("短信验证码") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                )
                TextButton(
                    onClick = { onSendSms(phone) },
                    enabled = !state.busy && validPhone && state.smsSeconds == 0,
                ) {
                    Text(
                        if (state.smsSeconds > 0) "${state.smsSeconds}s" else "获取验证码",
                        fontSize = 13.sp,
                        color = if (!state.busy && validPhone && state.smsSeconds == 0) kind.ink else InkGray,
                    )
                }
            }
        } else {
            OutlinedTextField(
                value = password,
                onValueChange = onPasswordChange,
                label = { Text("密码") },
                singleLine = true,
                visualTransformation = if (showPwd) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = onToggleShowPwd) {
                        Icon(
                            if (showPwd) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                            contentDescription = if (showPwd) "隐藏密码" else "显示密码",
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
            )
        }

        if (state.error && !state.message.isNullOrBlank()) {
            Text(state.message.orEmpty(), fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
        }

        Text(
            "手机号加密保存在本机，用于一合物联接口签名；无需频繁重登。",
            fontSize = 11.sp,
            color = InkGray,
            lineHeight = 16.sp,
        )
    }
}

@Composable
private fun LaundryLoginDialog(
    state: LaundryUiState,
    kind: ServiceKind,
    onDismiss: () -> Unit,
    onSendSms: (String) -> Unit,
    onLoginSms: (String, String) -> Unit,
    onLoginPwd: (String, String) -> Unit,
) {
    var mode by rememberSaveable { mutableIntStateOf(0) } // 0 = SMS, 1 = Password
    var phone by rememberSaveable { mutableStateOf("") }
    var smsCode by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var showPwd by rememberSaveable { mutableStateOf(false) }

    val validPhone = YiheLaundryApi.isValidPhone(phone)

    AlertDialog(
        onDismissRequest = { if (!state.busy) onDismiss() },
        title = { Text("登录一合物联账户") },
        text = {
            LaundryLoginFields(
                state = state,
                kind = kind,
                mode = mode,
                onModeChange = { mode = it },
                phone = phone,
                onPhoneChange = { phone = it },
                smsCode = smsCode,
                onSmsCodeChange = { smsCode = it },
                password = password,
                onPasswordChange = { password = it },
                showPwd = showPwd,
                onToggleShowPwd = { showPwd = !showPwd },
                onSendSms = onSendSms,
            )
        },
        confirmButton = {
            Button(
                onClick = {
                    if (mode == 0) onLoginSms(phone, smsCode)
                    else onLoginPwd(phone, password)
                },
                enabled = !state.busy && validPhone && (if (mode == 0) smsCode.length >= 4 else password.isNotBlank()),
                colors = ButtonDefaults.buttonColors(containerColor = kind.action, contentColor = Color.White),
            ) {
                if (state.busy) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                } else {
                    Text("登录")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !state.busy) { Text("取消") }
        },
        containerColor = CardWhite,
    )
}
