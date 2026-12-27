package top.kiespro.stdu.ui.campusnet

import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.AddToHomeScreen
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Computer
import androidx.compose.material.icons.outlined.DashboardCustomize
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.GppMaybe
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Laptop
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material.icons.outlined.Tablet
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import top.kiespro.stdu.campusnet.CampusNetShortcutHelper
import top.kiespro.stdu.data.campusnet.CampusNetAuthLogItem
import top.kiespro.stdu.data.campusnet.CampusNetConnectionStatus
import top.kiespro.stdu.data.campusnet.CampusNetOnlineDevice
import top.kiespro.stdu.data.campusnet.CampusNetSelectionOption
import top.kiespro.stdu.data.campusnet.CampusNetSelectionType
import top.kiespro.stdu.data.campusnet.DEFAULT_GATEWAY_URL
import top.kiespro.stdu.data.campusnet.formatTrafficBytes
import top.kiespro.stdu.ui.adaptive.AdaptivePair
import top.kiespro.stdu.ui.glass.HapticType
import top.kiespro.stdu.ui.glass.liquidPress
import top.kiespro.stdu.ui.glass.rememberAppHaptics
import top.kiespro.stdu.ui.theme.BrandAccentText
import top.kiespro.stdu.ui.theme.BrandGreen
import top.kiespro.stdu.ui.theme.BrandGreenSoft
import top.kiespro.stdu.ui.theme.BrandIcon
import top.kiespro.stdu.ui.theme.BrandOnColor
import top.kiespro.stdu.ui.theme.CardWhite
import top.kiespro.stdu.ui.theme.Hairline
import top.kiespro.stdu.ui.theme.InkDark
import top.kiespro.stdu.ui.theme.InkGray
import top.kiespro.stdu.ui.theme.InkMid
import top.kiespro.stdu.ui.theme.IsDark
import top.kiespro.stdu.ui.theme.SheetColor
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val StatusGreen = Color(0xFF16A34A)
private val StatusAmber = Color(0xFFD97706)
private val StatusMuted = Color(0xFF94A3B8)

private val OnlineHeroStart = Color(0xFF0E9F6E)
private val OnlineHeroEnd = Color(0xFF174B8E)
private val CaptiveHeroStart = Color(0xFFD97706)
private val CaptiveHeroEnd = Color(0xFFB45309)
private val LockedHeroStart = Color(0xFFC62828)
private val LockedHeroEnd = Color(0xFF8E1B2A)
private val OfflineHeroStart = Color(0xFF475569)
private val OfflineHeroEnd = Color(0xFF1E293B)

private val DangerBgColor: Color get() = if (IsDark) Color(0x33C0392B) else Color(0xFFFFF1F0)
private val DangerFgColor: Color get() = if (IsDark) Color(0xFFFF9B95) else Color(0xFFD64541)
private val SuccessBgColor: Color get() = if (IsDark) Color(0x2E16A34A) else Color(0xFFECFDF3)
private val SuccessFgColor: Color get() = if (IsDark) Color(0xFF6EE7B7) else Color(0xFF15803D)

/**
 * 校园网认证与流量监控面板（位于「杂项 → 校园网认证」）。
 * 仅展示石家庄铁道大学校园网（Panabit RAAS）真实连接状态、流量统计与在线设备信息。
 */
@Composable
fun CampusNetPanel(
    state: CampusNetUiState,
    onRefresh: () -> Unit,
    onLogin: () -> Unit,
    onConfirmUnlockAndRetry: () -> Unit,
    onLogout: () -> Unit,
    onKickDevice: (String) -> Unit,
    onSaveCredentials: (String, String?, String, Boolean) -> Unit,
    onConfirmSelection: (CampusNetSelectionOption, Boolean) -> Unit,
    onDismissSelection: () -> Unit,
    onClearFeedback: () -> Unit,
) {
    val context = LocalContext.current
    val haptics = rememberAppHaptics()

    var showEditCredentialsDialog by rememberSaveable { mutableStateOf(false) }
    var logsExpanded by rememberSaveable { mutableStateOf(false) }
    var pendingKickDevice by remember { mutableStateOf<CampusNetOnlineDevice?>(null) }
    var showLogoutConfirm by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(state.expandCredentialsNonce) {
        if (state.expandCredentialsNonce > 0 && state.hasUsableCredentials) {
            showEditCredentialsDialog = true
        }
    }

    // 冷却倒计时实时刷新，仅在存在未到期冷却时间戳时运行，到期即停
    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(state.config.lockedUntilMillis) {
        nowMillis = System.currentTimeMillis()
        while (true) {
            val remainingMs = state.config.lockedUntilMillis - nowMillis
            if (remainingMs <= 0L) break
            delay(minOf(1_000L, remainingMs + 25L))
            nowMillis = System.currentTimeMillis()
        }
    }
    val remainingCooldownSeconds = if (state.config.lockedUntilMillis > nowMillis) {
        (state.config.lockedUntilMillis - nowMillis + 999L) / 1_000L
    } else {
        0L
    }
    val isLocked = state.config.needsCredentialConfirm || remainingCooldownSeconds > 0L

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 108.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (!state.hasUsableCredentials) {
            // 首次设置引导：顶部精简实时状态栏 + 展开的账号密码设置卡片
            item {
                CompactLiveStatusBar(
                    state = state,
                    onRefresh = {
                        haptics.tap()
                        onRefresh()
                    },
                )
            }

            state.feedback?.let { fb ->
                item {
                    FeedbackBanner(
                        feedback = fb,
                        onDismiss = onClearFeedback,
                    )
                }
            }

            item {
                FirstTimeSetupCard(
                    state = state,
                    onSubmit = { account, password, gateway, loginAfterSave ->
                        haptics.confirm()
                        onSaveCredentials(account, password, gateway, loginAfterSave)
                    },
                )
            }
        } else {
            // 1) 顶部状态主卡 + 一键认证 / 下线
            item {
                StatusHeroCard(
                    state = state,
                    isLocked = isLocked,
                    onRefresh = {
                        haptics.tap()
                        onRefresh()
                    },
                    onLogin = {
                        haptics.confirm()
                        onLogin()
                    },
                    onRequestLogout = {
                        haptics.tap()
                        showLogoutConfirm = true
                    },
                )
            }

            // 1.5) 防锁定警告条（凭据待确认或冷却中）
            if (isLocked) {
                item {
                    LockoutWarningCard(
                        reason = state.config.lockoutReason,
                        remainingSeconds = remainingCooldownSeconds,
                        busy = state.authBusy,
                        onEditCredentials = {
                            haptics.tap()
                            showEditCredentialsDialog = true
                        },
                        onConfirmAndRetry = {
                            haptics.confirm()
                            onConfirmUnlockAndRetry()
                        },
                    )
                }
            }

            // 操作结果反馈条
            state.feedback?.let { fb ->
                item {
                    FeedbackBanner(
                        feedback = fb,
                        onDismiss = onClearFeedback,
                    )
                }
            }

            // 2) 真实流量统计 + 在线设备列表（含踢下线） + 折叠认证记录
            item {
                TrafficAndDevicesCard(
                    state = state,
                    logsExpanded = logsExpanded,
                    onToggleLogs = {
                        haptics.tap()
                        logsExpanded = !logsExpanded
                    },
                    onRequestKick = { dev ->
                        haptics.tap()
                        pendingKickDevice = dev
                    },
                )
            }

            // 3) 账号与密码卡（点击或点「修改密码」弹窗编辑）
            item {
                AccountCredentialsCard(
                    state = state,
                    onEditClick = {
                        haptics.tap()
                        showEditCredentialsDialog = true
                    },
                )
            }

            // 4) 快捷入口：1×1 桌面小组件 + 控制中心磁贴提示
            item {
                QuickAccessCard(
                    onPinShortcut = {
                        haptics.confirm()
                        if (!CampusNetShortcutHelper.canPinWidget(context)) {
                            Toast.makeText(context, "当前桌面不支持直接添加，请在桌面小组件列表中找到「校园网认证」", Toast.LENGTH_LONG).show()
                        } else {
                            val requested = CampusNetShortcutHelper.requestPinCampusNetWidget(context)
                            val tip = if (requested) "已请求添加 1×1「校园网认证」桌面小组件" else "添加桌面小组件失败，请在桌面小组件列表手动添加"
                            Toast.makeText(context, tip, Toast.LENGTH_SHORT).show()
                        }
                    },
                )
            }
        }
    }

    // 修改账号密码弹窗
    if (showEditCredentialsDialog) {
        EditCredentialsDialog(
            state = state,
            onDismiss = { showEditCredentialsDialog = false },
            onConfirm = { account, password, gateway ->
                haptics.confirm()
                showEditCredentialsDialog = false
                onSaveCredentials(account, password, gateway, false)
            },
        )
    }

    // 运营商 / 宽带账号选择弹窗
    state.selectionPrompt?.let { prompt ->
        CampusNetSelectionDialog(
            prompt = prompt,
            onConfirm = { option, rememberDefault ->
                haptics.confirm()
                onConfirmSelection(option, rememberDefault)
            },
            onDismiss = onDismissSelection,
        )
    }

    // 踢下线确认弹窗
    pendingKickDevice?.let { dev ->
        val devLabel = dev.device.ifBlank { dev.devTypeText.ifBlank { "未知设备" } }
        AlertDialog(
            onDismissRequest = { pendingKickDevice = null },
            containerColor = SheetColor,
            title = {
                Text(
                    text = if (dev.isCurrent) "踢下线本机设备" else "将该设备踢下线",
                    color = InkDark,
                    fontWeight = FontWeight.Bold,
                )
            },
            text = {
                val detail = buildString {
                    append("确认将「$devLabel」")
                    if (dev.userIp.isNotBlank()) append("（${dev.userIp}）")
                    append("强制下线？")
                    if (dev.isCurrent) {
                        append("\n\n该设备为当前手机，下线后需重新点击「一键认证」恢复校园网连接。")
                    }
                }
                Text(detail, color = InkMid, fontSize = 14.sp, lineHeight = 20.sp)
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        haptics.reject()
                        val sid = dev.sessionId
                        pendingKickDevice = null
                        onKickDevice(sid)
                    },
                ) {
                    Text("确认踢下线", color = DangerFgColor, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingKickDevice = null }) {
                    Text("取消", color = InkMid)
                }
            },
        )
    }

    // 当前设备下线确认弹窗
    if (showLogoutConfirm) {
        AlertDialog(
            onDismissRequest = { showLogoutConfirm = false },
            containerColor = SheetColor,
            title = { Text("校园网下线", color = InkDark, fontWeight = FontWeight.Bold) },
            text = { Text("确认断开当前设备的校园网认证？下线后可随时再次一键认证。", color = InkMid, fontSize = 14.sp) },
            confirmButton = {
                TextButton(
                    onClick = {
                        haptics.reject()
                        showLogoutConfirm = false
                        onLogout()
                    },
                ) {
                    Text("确认下线", color = DangerFgColor, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showLogoutConfirm = false }) {
                    Text("取消", color = InkMid)
                }
            },
        )
    }
}

@Composable
private fun StatusHeroCard(
    state: CampusNetUiState,
    isLocked: Boolean,
    onRefresh: () -> Unit,
    onLogin: () -> Unit,
    onRequestLogout: () -> Unit,
) {
    val snapshot = state.snapshot
    val currentDevice = remember(snapshot.onlineDevices) {
        snapshot.onlineDevices.firstOrNull { it.isCurrent }
    }
    val heroColors = when {
        isLocked -> listOf(LockedHeroStart, LockedHeroEnd)
        snapshot.status == CampusNetConnectionStatus.ONLINE -> listOf(OnlineHeroStart, OnlineHeroEnd)
        snapshot.status == CampusNetConnectionStatus.CAPTIVE_PORTAL -> listOf(CaptiveHeroStart, CaptiveHeroEnd)
        else -> listOf(OfflineHeroStart, OfflineHeroEnd)
    }
    val (statusLabel, dotColor) = when {
        isLocked -> "凭据待确认" to Color(0xFFFF8A80)
        snapshot.status == CampusNetConnectionStatus.ONLINE -> "已在线" to Color(0xFF4ADE80)
        snapshot.status == CampusNetConnectionStatus.CAPTIVE_PORTAL -> "待认证" to Color(0xFFFDE047)
        snapshot.status == CampusNetConnectionStatus.NOT_CAMPUS_WIFI -> "未连校园网" to StatusMuted
        snapshot.status == CampusNetConnectionStatus.NO_WIFI -> "未连接 Wi-Fi" to StatusMuted
        else -> "状态未知" to StatusMuted
    }
    val ipDisplay = snapshot.currentIp.ifBlank { currentDevice?.userIp.orEmpty() }
    val gatewayHost = remember(snapshot.gatewayBaseUrl, state.config.gatewayBaseUrl) {
        extractGatewayHost(snapshot.gatewayBaseUrl.ifBlank { state.config.gatewayBaseUrl })
    }
    val durationText = currentDevice?.elapsed?.takeIf { it.isNotBlank() }
        ?: snapshot.loginStartTime.takeIf { it.isNotBlank() }?.let { "登录于 $it" }
    val accountText = snapshot.username.ifBlank { state.effectiveAccountDisplay }

    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(Brush.linearGradient(heroColors))
            .padding(18.dp),
    ) {
        // 顶栏：实时状态胶囊 + 运营商 + 网关主机 + 刷新按钮
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color.White.copy(alpha = 0.20f))
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(dotColor),
                )
                Text(
                    text = statusLabel,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                )
            }

            if (snapshot.carrierName.isNotBlank()) {
                HeroMetaPill(snapshot.carrierName)
            }
            if (gatewayHost.isNotBlank()) {
                HeroMetaPill(gatewayHost)
            }

            Spacer(Modifier.weight(1f))

            Box(
                Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.16f))
                    .clickable(enabled = !state.loading && !state.authBusy, onClick = onRefresh),
                contentAlignment = Alignment.Center,
            ) {
                if (state.loading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(15.dp),
                        strokeWidth = 2.dp,
                        color = Color.White,
                    )
                } else {
                    Icon(
                        imageVector = Icons.Outlined.Refresh,
                        contentDescription = "刷新状态",
                        tint = Color.White,
                        modifier = Modifier.size(17.dp),
                    )
                }
            }
        }

        Spacer(Modifier.height(16.dp))

        // 主体：IP 地址或清晰状态标题 + 账号与在线时长
        Text(
            text = when {
                ipDisplay.isNotBlank() -> ipDisplay
                snapshot.status == CampusNetConnectionStatus.CAPTIVE_PORTAL -> "校园网待认证"
                snapshot.status == CampusNetConnectionStatus.NO_WIFI -> "未连接 Wi-Fi"
                snapshot.status == CampusNetConnectionStatus.NOT_CAMPUS_WIFI -> "当前非校园网环境"
                else -> "点击下方刷新或认证"
            },
            fontSize = if (ipDisplay.isNotBlank()) 28.sp else 22.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = if (ipDisplay.isNotBlank()) FontFamily.Monospace else FontFamily.Default,
            color = Color.White,
            letterSpacing = if (ipDisplay.isNotBlank()) (-0.3).sp else 0.sp,
        )

        Spacer(Modifier.height(6.dp))

        val metaItems = buildList {
            if (accountText.isNotBlank()) add("账号 $accountText")
            if (!durationText.isNullOrBlank()) add("在线 $durationText")
            if (isEmpty()) add("石家庄铁道大学校园网认证")
        }
        Text(
            text = metaItems.joinToString(" · "),
            fontSize = 12.sp,
            color = Color.White.copy(alpha = 0.84f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )

        Spacer(Modifier.height(16.dp))

        // 主操作按钮：在线时「下线」，否则「一键认证」
        val isOnline = snapshot.status == CampusNetConnectionStatus.ONLINE
        val ctaEnabled = !state.authBusy && (isOnline || !isLocked)
        val ctaBg = if (isOnline) Color.White.copy(alpha = 0.20f) else Color.White
        val ctaFg = if (isOnline) Color.White else heroColors.last()

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(if (ctaEnabled) ctaBg else ctaBg.copy(alpha = 0.55f))
                .liquidPress(
                    enabled = ctaEnabled,
                    pressedScale = 0.975f,
                    haptic = HapticType.NONE,
                    onClick = if (isOnline) onRequestLogout else onLogin,
                )
                .padding(vertical = 12.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (state.authBusy) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.2.dp,
                    color = ctaFg,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (isOnline) "正在下线…" else "正在认证…",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = ctaFg,
                )
            } else {
                Icon(
                    imageVector = if (isOnline) Icons.AutoMirrored.Outlined.Logout else Icons.Outlined.Bolt,
                    contentDescription = null,
                    tint = ctaFg,
                    modifier = Modifier.size(19.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = when {
                        isOnline -> "下线"
                        isLocked -> "请先确认下方凭据提示"
                        else -> "一键认证"
                    },
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = ctaFg,
                )
            }
        }
    }
}

@Composable
private fun HeroMetaPill(text: String) {
    Text(
        text = text,
        fontSize = 11.sp,
        fontWeight = FontWeight.Medium,
        color = Color.White.copy(alpha = 0.92f),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .clip(RoundedCornerShape(20.dp))
            .background(Color.White.copy(alpha = 0.15f))
            .padding(horizontal = 8.dp, vertical = 4.dp),
    )
}

@Composable
private fun LockoutWarningCard(
    reason: String,
    remainingSeconds: Long,
    busy: Boolean,
    onEditCredentials: () -> Unit,
    onConfirmAndRetry: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(DangerBgColor)
            .border(BorderStroke(1.dp, DangerFgColor.copy(alpha = 0.35f)), RoundedCornerShape(18.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.GppMaybe,
                contentDescription = null,
                tint = DangerFgColor,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = "账号保护已暂停自动重试",
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = DangerFgColor,
            )
        }

        val detailText = buildString {
            append(reason.ifBlank { "认证凭据或账号状态存在异常，已暂停自动重试以防账号锁定。" })
            if (remainingSeconds > 0L) {
                val mins = remainingSeconds / 60L
                val secs = remainingSeconds % 60L
                append("\n冷却剩余：")
                if (mins > 0L) append("${mins}分")
                append("${secs}秒")
            }
            append("\n请先核对校园网账号密码，确认无误后再手动重试。")
        }
        Text(
            text = detailText,
            fontSize = 12.sp,
            lineHeight = 18.sp,
            color = InkDark,
        )

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(11.dp))
                    .background(CardWhite)
                    .clickable(onClick = onEditCredentials)
                    .padding(vertical = 9.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text("修改密码", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = InkDark)
            }
            val canRetryNow = !busy && remainingSeconds <= 0L
            Box(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(11.dp))
                    .background(if (canRetryNow) DangerFgColor else DangerFgColor.copy(alpha = 0.45f))
                    .clickable(enabled = canRetryNow, onClick = onConfirmAndRetry)
                    .padding(vertical = 9.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = when {
                        busy -> "重试中…"
                        remainingSeconds > 0L -> "冷却中 (${remainingSeconds}s)"
                        else -> "确认后重试"
                    },
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                )
            }
        }
    }
}

@Composable
private fun FeedbackBanner(
    feedback: CampusNetFeedback,
    onDismiss: () -> Unit,
) {
    val bg = if (feedback.isError) DangerBgColor else SuccessBgColor
    val fg = if (feedback.isError) DangerFgColor else SuccessFgColor
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = if (feedback.isError) Icons.Outlined.GppMaybe else Icons.Outlined.CheckCircle,
            contentDescription = null,
            tint = fg,
            modifier = Modifier.size(17.dp),
        )
        Text(
            text = feedback.text,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            color = fg,
            modifier = Modifier.weight(1f),
        )
        Icon(
            imageVector = Icons.Outlined.Close,
            contentDescription = "关闭提示",
            tint = fg.copy(alpha = 0.78f),
            modifier = Modifier
                .size(16.dp)
                .clickable(onClick = onDismiss),
        )
    }
}

@Composable
private fun TrafficAndDevicesCard(
    state: CampusNetUiState,
    logsExpanded: Boolean,
    onToggleLogs: () -> Unit,
    onRequestKick: (CampusNetOnlineDevice) -> Unit,
) {
    val snapshot = state.snapshot
    val hasSnapshotData = snapshot.fetchedAtMillis > 0L || snapshot.onlineDevices.isNotEmpty() || snapshot.recentLogs.isNotEmpty()
    val isOfflineCache = snapshot.fetchedAtMillis > 0L && (
        snapshot.status == CampusNetConnectionStatus.NO_WIFI ||
            snapshot.status == CampusNetConnectionStatus.NOT_CAMPUS_WIFI ||
            !snapshot.ucenterAvailable
        )

    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(CardWhite)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AdaptivePair(
            leading = { Text("流量与在线设备", style = MaterialTheme.typography.titleMedium, color = InkDark) },
        ) {
            if (snapshot.fetchedAtMillis > 0L) {
                Text(
                    text = if (isOfflineCache) {
                        "离线缓存 · ${formatTimeShort(snapshot.fetchedAtMillis)}"
                    } else {
                        "更新于 ${formatTimeOnly(snapshot.fetchedAtMillis)}"
                    },
                    fontSize = 11.sp,
                    color = InkGray,
                )
            }
        }

        // 2x2 真实流量与设备数统计格
        val sessionText = if (hasSnapshotData && (snapshot.currentSessionTrafficBytes > 0L || snapshot.onlineDevices.isNotEmpty())) {
            formatTrafficBytes(snapshot.currentSessionTrafficBytes)
        } else "—"
        val monthText = if (hasSnapshotData && (snapshot.monthTrafficBytes > 0L || snapshot.ucenterAvailable)) {
            formatTrafficBytes(snapshot.monthTrafficBytes)
        } else "—"
        val last30Text = if (hasSnapshotData && (snapshot.last30DaysTrafficBytes > 0L || snapshot.ucenterAvailable)) {
            formatTrafficBytes(snapshot.last30DaysTrafficBytes)
        } else "—"
        val onlineCountDisplay = if (hasSnapshotData) "${snapshot.onlineCount} 台" else "—"

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                StatTile("本次流量", sessionText, BrandAccentText, Modifier.weight(1f))
                StatTile("本月已用", monthText, InkDark, Modifier.weight(1f))
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                StatTile("近 30 天", last30Text, InkDark, Modifier.weight(1f))
                StatTile(
                    "在线设备数",
                    onlineCountDisplay,
                    if (snapshot.onlineCount > 0) StatusGreen else InkMid,
                    Modifier.weight(1f),
                )
            }
        }

        if (!snapshot.ucenterAvailable && snapshot.status == CampusNetConnectionStatus.ONLINE) {
            Text(
                text = "校园网用户中心暂未返回详细数据，可下拉或点击右上角刷新重试。",
                fontSize = 11.sp,
                color = InkGray,
                lineHeight = 16.sp,
            )
        }

        HorizontalDivider(thickness = 0.5.dp, color = Hairline)

        // 在线设备列表
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "在线设备",
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = InkDark,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "${snapshot.onlineDevices.size} 台在线",
                fontSize = 12.sp,
                color = InkGray,
            )
        }

        if (snapshot.onlineDevices.isEmpty()) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(SheetColor)
                    .padding(vertical = 18.dp, horizontal = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (snapshot.status == CampusNetConnectionStatus.ONLINE) {
                        "暂未获取到在线终端详情"
                    } else {
                        "连接校园网后展示在线设备，可一键踢下线解决设备超限"
                    },
                    fontSize = 12.sp,
                    color = InkGray,
                )
            }
        } else {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(SheetColor),
            ) {
                snapshot.onlineDevices.forEachIndexed { idx, device ->
                    OnlineDeviceRow(
                        device = device,
                        kicking = state.kickingSessionId == device.sessionId,
                        enabled = state.kickingSessionId == null && !state.authBusy,
                        onKickClick = { onRequestKick(device) },
                    )
                    if (idx < snapshot.onlineDevices.lastIndex) {
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 14.dp),
                            thickness = 0.5.dp,
                            color = Hairline,
                        )
                    }
                }
            }
        }

        // 折叠最近认证记录（最多 10 条）
        val recentLogs = remember(snapshot.recentLogs) { snapshot.recentLogs.take(10) }
        HorizontalDivider(thickness = 0.5.dp, color = Hairline)

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickable(onClick = onToggleLogs)
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.History,
                contentDescription = null,
                tint = BrandIcon,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = "最近认证记录",
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = InkDark,
                modifier = Modifier.weight(1f),
            )
            if (recentLogs.isNotEmpty()) {
                Text(
                    text = "${recentLogs.size} 条",
                    fontSize = 12.sp,
                    color = InkGray,
                )
            }
            Icon(
                imageVector = if (logsExpanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                contentDescription = if (logsExpanded) "收起" else "展开",
                tint = InkGray,
                modifier = Modifier.size(20.dp),
            )
        }

        AnimatedVisibility(
            visible = logsExpanded,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            if (recentLogs.isEmpty()) {
                Text(
                    text = "暂无最近认证记录",
                    fontSize = 12.sp,
                    color = InkGray,
                    modifier = Modifier.padding(vertical = 6.dp),
                )
            } else {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(SheetColor),
                ) {
                    recentLogs.forEachIndexed { idx, log ->
                        AuthLogRow(log)
                        if (idx < recentLogs.lastIndex) {
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 12.dp),
                                thickness = 0.5.dp,
                                color = Hairline,
                            )
                        }
                    }
                }
            }
        }

        if (snapshot.fetchedAtMillis > 0L) {
            val footer = if (isOfflineCache) {
                "离线缓存 · ${formatTimeFull(snapshot.fetchedAtMillis)}（连接校园网后自动同步最新数据）"
            } else {
                "数据更新于 ${formatTimeFull(snapshot.fetchedAtMillis)}"
            }
            Text(
                text = footer,
                fontSize = 11.sp,
                color = InkGray,
            )
        }
    }
}

@Composable
private fun StatTile(
    label: String,
    value: String,
    valueColor: Color,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(13.dp))
            .background(SheetColor)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            color = InkGray,
            maxLines = 1,
        )
        Text(
            text = value,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            color = valueColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun OnlineDeviceRow(
    device: CampusNetOnlineDevice,
    kicking: Boolean,
    enabled: Boolean,
    onKickClick: () -> Unit,
) {
    val name = device.device.ifBlank { device.devTypeText.ifBlank { "在线终端" } }
    val trafficText = device.totalTrafficText.ifBlank { formatTrafficBytes(device.totalTrafficBytes) }
    val metaParts = buildList {
        if (device.userIp.isNotBlank()) add(device.userIp)
        if (device.elapsed.isNotBlank()) add(device.elapsed)
        if (trafficText.isNotBlank()) add(trafficText)
    }

    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(if (device.isCurrent) BrandGreenSoft else CardWhite),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = deviceIconFor(device.devTypeText, device.device),
                contentDescription = null,
                tint = if (device.isCurrent) BrandIcon else InkMid,
                modifier = Modifier.size(18.dp),
            )
        }

        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            FlowRow(
                itemVerticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = name,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = InkDark,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (device.isCurrent) {
                    Text(
                        text = "本机",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = BrandAccentText,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(BrandGreenSoft)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                if (device.devTypeText.isNotBlank() && !device.devTypeText.equals(name, ignoreCase = true)) {
                    Text(
                        text = device.devTypeText,
                        fontSize = 10.sp,
                        color = InkGray,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (metaParts.isNotEmpty()) {
                Text(
                    text = metaParts.joinToString(" · "),
                    fontSize = 11.sp,
                    color = InkMid,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(DangerBgColor)
                .clickable(enabled = enabled && device.sessionId.isNotBlank(), onClick = onKickClick)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (kicking) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 2.dp,
                    color = DangerFgColor,
                )
            } else {
                Text(
                    text = "踢下线",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = DangerFgColor,
                )
            }
        }
    }
}

@Composable
private fun AuthLogRow(log: CampusNetAuthLogItem) {
    val title = log.termDisplay.ifBlank { log.device.ifBlank { "校园网终端" } }
    val traffic = log.totalTrafficText.ifBlank { formatTrafficBytes(log.totalTrafficBytes) }
    val timeRange = listOf(log.startTime, log.endTime)
        .filter { it.isNotBlank() }
        .joinToString(" ~ ")

    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            FlowRow(
                itemVerticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = title,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = InkDark,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (log.ispName.isNotBlank()) {
                    Text(
                        text = log.ispName,
                        fontSize = 10.sp,
                        color = BrandAccentText,
                        modifier = Modifier
                            .clip(RoundedCornerShape(5.dp))
                            .background(BrandGreenSoft)
                            .padding(horizontal = 5.dp, vertical = 1.dp),
                    )
                }
            }
            val sub = listOf(log.ip, timeRange).filter { it.isNotBlank() }.joinToString(" · ")
            if (sub.isNotBlank()) {
                Text(
                    text = sub,
                    fontSize = 11.sp,
                    color = InkGray,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = traffic,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = InkDark,
            )
            if (log.sessionTimeText.isNotBlank()) {
                Text(
                    text = log.sessionTimeText,
                    fontSize = 11.sp,
                    color = InkGray,
                )
            }
        }
    }
}

@Composable
private fun CompactLiveStatusBar(
    state: CampusNetUiState,
    onRefresh: () -> Unit,
) {
    val snapshot = state.snapshot
    val (statusLabel, dotColor, pillBg, pillFg) = when (snapshot.status) {
        CampusNetConnectionStatus.ONLINE ->
            Quadruple("已在线", StatusGreen, SuccessBgColor, SuccessFgColor)
        CampusNetConnectionStatus.CAPTIVE_PORTAL ->
            Quadruple(
                "待认证",
                StatusAmber,
                if (IsDark) Color(0x2EF59E0B) else Color(0xFFFFFBEB),
                if (IsDark) Color(0xFFFBBF24) else StatusAmber,
            )
        CampusNetConnectionStatus.NOT_CAMPUS_WIFI ->
            Quadruple("未连校园网", StatusMuted, SheetColor, InkMid)
        CampusNetConnectionStatus.NO_WIFI ->
            Quadruple("未连接 Wi-Fi", StatusMuted, SheetColor, InkMid)
        CampusNetConnectionStatus.UNKNOWN ->
            Quadruple("状态未知", StatusMuted, SheetColor, InkMid)
    }
    val gatewayHost = remember(snapshot.gatewayBaseUrl, state.config.gatewayBaseUrl) {
        extractGatewayHost(snapshot.gatewayBaseUrl.ifBlank { state.config.gatewayBaseUrl })
    }
    val busy = state.loading || state.authBusy || state.savingCredentials

    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(CardWhite)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            Modifier
                .clip(RoundedCornerShape(20.dp))
                .background(pillBg)
                .padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(dotColor),
            )
            Text(
                text = statusLabel,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = pillFg,
            )
        }

        val subInfo = buildList {
            if (snapshot.currentIp.isNotBlank()) add(snapshot.currentIp)
            if (gatewayHost.isNotBlank()) add(gatewayHost)
        }.joinToString(" · ")
        if (subInfo.isNotBlank()) {
            Text(
                text = subInfo,
                fontSize = 12.sp,
                color = InkGray,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        } else {
            Spacer(Modifier.weight(1f))
        }

        Box(
            Modifier
                .size(30.dp)
                .clip(CircleShape)
                .background(SheetColor)
                .clickable(enabled = !busy, onClick = onRefresh),
            contentAlignment = Alignment.Center,
        ) {
            if (state.loading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 2.dp,
                    color = BrandAccentText,
                )
            } else {
                Icon(
                    imageVector = Icons.Outlined.Refresh,
                    contentDescription = "刷新状态",
                    tint = InkMid,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

private data class Quadruple<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

@Composable
private fun FirstTimeSetupCard(
    state: CampusNetUiState,
    onSubmit: (String, String?, String, Boolean) -> Unit,
) {
    val config = state.config
    var account by rememberSaveable {
        mutableStateOf(config.customAccount.ifBlank { state.academicAccount })
    }
    var accountEditedByUser by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(config.customAccount, state.academicAccount) {
        if (!accountEditedByUser && account.isBlank()) {
            val suggested = config.customAccount.ifBlank { state.academicAccount }
            if (suggested.isNotBlank()) {
                account = suggested
            }
        }
    }

    var password by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var advancedExpanded by rememberSaveable { mutableStateOf(false) }
    var gatewayUrl by rememberSaveable {
        mutableStateOf(config.gatewayBaseUrl.ifBlank { DEFAULT_GATEWAY_URL })
    }
    var gatewayEditedByUser by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(config.gatewayBaseUrl) {
        if (!gatewayEditedByUser && config.gatewayBaseUrl.isNotBlank()) {
            gatewayUrl = config.gatewayBaseUrl
        }
    }
    var validationError by remember { mutableStateOf<String?>(null) }
    var lastRequestedLogin by remember { mutableStateOf(false) }

    val busy = state.savingCredentials || state.authBusy
    val fieldColors = campusNetFieldColors()

    fun submit(loginAfterSave: Boolean) {
        val cleanAccount = account.trim()
        if (cleanAccount.isBlank()) {
            validationError = "请输入校园网账号"
            return
        }
        if (password.isBlank()) {
            validationError = "请输入校园网密码"
            return
        }
        validationError = null
        lastRequestedLogin = loginAfterSave
        onSubmit(
            cleanAccount,
            password,
            gatewayUrl.trim().ifBlank { DEFAULT_GATEWAY_URL },
            loginAfterSave,
        )
    }

    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(CardWhite)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(BrandGreenSoft),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Outlined.Key,
                    contentDescription = null,
                    tint = BrandIcon,
                    modifier = Modifier.size(22.dp),
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = "设置校园网账号密码",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = InkDark,
                )
                Text(
                    text = "首次使用请先配置独立的校园网账号与密码",
                    fontSize = 12.sp,
                    color = InkGray,
                )
            }
        }

        Text(
            text = "账号一般为学号，密码为自己设置的校园网密码，保存后本机加密存储，支持一键认证。",
            fontSize = 12.sp,
            lineHeight = 18.sp,
            color = InkMid,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(SheetColor)
                .padding(horizontal = 12.dp, vertical = 10.dp),
        )

        OutlinedTextField(
            value = account,
            onValueChange = {
                account = it
                accountEditedByUser = true
                if (validationError != null) validationError = null
            },
            label = { Text("校园网账号") },
            placeholder = { Text("请输入学号或校园网账号", color = InkGray) },
            singleLine = true,
            enabled = !busy,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Ascii,
                imeAction = ImeAction.Next,
            ),
            colors = fieldColors,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth(),
        )

        OutlinedTextField(
            value = password,
            onValueChange = {
                password = it
                if (validationError != null) validationError = null
            },
            label = { Text("校园网密码") },
            placeholder = { Text("请输入自己设置的校园网密码", color = InkGray) },
            singleLine = true,
            enabled = !busy,
            visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Password,
                imeAction = ImeAction.Done,
            ),
            trailingIcon = {
                IconButton(onClick = { passwordVisible = !passwordVisible }) {
                    Icon(
                        imageVector = if (passwordVisible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                        contentDescription = if (passwordVisible) "隐藏密码" else "显示密码",
                        tint = InkGray,
                    )
                }
            },
            colors = fieldColors,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth(),
        )

        // 高级设置折叠：网关地址
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(enabled = !busy) { advancedExpanded = !advancedExpanded }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(Icons.Outlined.Tune, null, tint = InkGray, modifier = Modifier.size(16.dp))
                Text("高级设置（网关地址）", fontSize = 12.sp, color = InkMid, modifier = Modifier.weight(1f))
                Icon(
                    imageVector = if (advancedExpanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    contentDescription = null,
                    tint = InkGray,
                    modifier = Modifier.size(18.dp),
                )
            }

            AnimatedVisibility(
                visible = advancedExpanded,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut(),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(
                        value = gatewayUrl,
                        onValueChange = {
                            gatewayUrl = it
                            gatewayEditedByUser = true
                        },
                        label = { Text("认证网关地址") },
                        placeholder = { Text(DEFAULT_GATEWAY_URL, color = InkGray) },
                        singleLine = true,
                        enabled = !busy,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Uri,
                            imeAction = ImeAction.Done,
                        ),
                        colors = fieldColors,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (gatewayUrl.trim() != DEFAULT_GATEWAY_URL) {
                        Text(
                            text = "恢复默认网关 ($DEFAULT_GATEWAY_URL)",
                            fontSize = 11.sp,
                            color = BrandAccentText,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable(enabled = !busy) {
                                    gatewayUrl = DEFAULT_GATEWAY_URL
                                    gatewayEditedByUser = true
                                }
                                .padding(vertical = 2.dp),
                        )
                    }
                }
            }
        }

        validationError?.let { err ->
            Text(
                text = err,
                fontSize = 12.sp,
                color = DangerFgColor,
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // 主按钮：保存并一键认证
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(13.dp))
                    .background(if (!busy) BrandGreen else BrandGreen.copy(alpha = 0.65f))
                    .liquidPress(
                        enabled = !busy,
                        pressedScale = 0.975f,
                        haptic = HapticType.NONE,
                        onClick = { submit(loginAfterSave = true) },
                    )
                    .padding(vertical = 12.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (busy && (lastRequestedLogin || state.authBusy)) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(17.dp),
                        strokeWidth = 2.dp,
                        color = BrandOnColor,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (state.authBusy && !state.savingCredentials) "正在认证…" else "正在保存并认证…",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = BrandOnColor,
                    )
                } else {
                    Icon(
                        imageVector = Icons.Outlined.Bolt,
                        contentDescription = null,
                        tint = BrandOnColor,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "保存并一键认证",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = BrandOnColor,
                    )
                }
            }

            // 次按钮：仅保存账号密码（离校预先配置时可用）
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(13.dp))
                    .background(SheetColor)
                    .border(BorderStroke(1.dp, Hairline), RoundedCornerShape(13.dp))
                    .liquidPress(
                        enabled = !busy,
                        pressedScale = 0.98f,
                        haptic = HapticType.NONE,
                        onClick = { submit(loginAfterSave = false) },
                    )
                    .padding(vertical = 11.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (state.savingCredentials && !lastRequestedLogin) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = BrandAccentText,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "正在保存…",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = InkDark,
                    )
                } else {
                    Text(
                        text = "仅保存账号密码",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = InkDark,
                    )
                }
            }
        }
    }
}

@Composable
private fun AccountCredentialsCard(
    state: CampusNetUiState,
    onEditClick: () -> Unit,
) {
    val config = state.config
    val gatewayHost = remember(config.gatewayBaseUrl) {
        extractGatewayHost(config.gatewayBaseUrl.ifBlank { DEFAULT_GATEWAY_URL })
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(CardWhite)
            .liquidPress(
                pressedScale = 0.985f,
                haptic = HapticType.NONE,
                onClick = onEditClick,
            )
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(BrandGreenSoft),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Outlined.Key,
                contentDescription = null,
                tint = BrandIcon,
                modifier = Modifier.size(19.dp),
            )
        }

        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = "账号与密码",
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = InkDark,
            )
            Text(
                text = config.customAccount.ifBlank { "未设置账号" },
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = InkMid,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val meta = buildList {
                add("密码已加密保存")
                if (gatewayHost.isNotBlank()) add(gatewayHost)
            }.joinToString(" · ")
            Text(
                text = meta,
                fontSize = 11.sp,
                color = InkGray,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(BrandGreenSoft)
                .clickable(onClick = onEditClick)
                .padding(horizontal = 12.dp, vertical = 7.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "修改密码",
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = BrandAccentText,
            )
        }
    }
}

@Composable
private fun EditCredentialsDialog(
    state: CampusNetUiState,
    onDismiss: () -> Unit,
    onConfirm: (String, String?, String) -> Unit,
) {
    val config = state.config
    var account by remember(config.customAccount) { mutableStateOf(config.customAccount) }
    var password by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var advancedExpanded by remember { mutableStateOf(false) }
    var gatewayUrl by remember(config.gatewayBaseUrl) {
        mutableStateOf(config.gatewayBaseUrl.ifBlank { DEFAULT_GATEWAY_URL })
    }
    var validationError by remember { mutableStateOf<String?>(null) }

    val fieldColors = campusNetFieldColors()
    val accountUnchanged = account.trim() == config.customAccount && config.hasCustomPassword

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SheetColor,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Outlined.Key, null, tint = BrandIcon, modifier = Modifier.size(20.dp))
                Text(
                    text = "修改校园网账号密码",
                    color = InkDark,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = account,
                    onValueChange = {
                        account = it
                        if (validationError != null) validationError = null
                    },
                    label = { Text("校园网账号") },
                    placeholder = { Text("学号或校园网账号", color = InkGray) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Ascii,
                        imeAction = ImeAction.Next,
                    ),
                    colors = fieldColors,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedTextField(
                    value = password,
                    onValueChange = {
                        password = it
                        if (validationError != null) validationError = null
                    },
                    label = { Text("新校园网密码") },
                    placeholder = {
                        Text(
                            text = if (accountUnchanged) "输入新密码（留空则保持原密码）" else "请输入该账号的校园网密码",
                            color = InkGray,
                        )
                    },
                    singleLine = true,
                    visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Done,
                    ),
                    trailingIcon = {
                        IconButton(onClick = { passwordVisible = !passwordVisible }) {
                            Icon(
                                imageVector = if (passwordVisible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                contentDescription = if (passwordVisible) "隐藏密码" else "显示密码",
                                tint = InkGray,
                            )
                        }
                    },
                    colors = fieldColors,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )

                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { advancedExpanded = !advancedExpanded }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(Icons.Outlined.Tune, null, tint = InkGray, modifier = Modifier.size(16.dp))
                    Text("高级：认证网关地址", fontSize = 12.sp, color = InkMid, modifier = Modifier.weight(1f))
                    Icon(
                        imageVector = if (advancedExpanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                        contentDescription = null,
                        tint = InkGray,
                        modifier = Modifier.size(18.dp),
                    )
                }

                AnimatedVisibility(
                    visible = advancedExpanded,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut(),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(
                            value = gatewayUrl,
                            onValueChange = { gatewayUrl = it },
                            label = { Text("认证网关地址") },
                            placeholder = { Text(DEFAULT_GATEWAY_URL, color = InkGray) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Uri,
                                imeAction = ImeAction.Done,
                            ),
                            colors = fieldColors,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (gatewayUrl.trim() != DEFAULT_GATEWAY_URL) {
                            Text(
                                text = "恢复默认网关 ($DEFAULT_GATEWAY_URL)",
                                fontSize = 11.sp,
                                color = BrandAccentText,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable { gatewayUrl = DEFAULT_GATEWAY_URL }
                                    .padding(vertical = 2.dp),
                            )
                        }
                    }
                }

                validationError?.let { err ->
                    Text(
                        text = err,
                        fontSize = 12.sp,
                        color = DangerFgColor,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val cleanAccount = account.trim()
                    val cleanPassword = password.takeIf { it.isNotBlank() }
                    val cleanGateway = gatewayUrl.trim().ifBlank { DEFAULT_GATEWAY_URL }
                    when {
                        cleanAccount.isBlank() ->
                            validationError = "请输入校园网账号"
                        cleanPassword == null && (!config.hasCustomPassword || cleanAccount != config.customAccount) ->
                            validationError = if (cleanAccount != config.customAccount) {
                                "更改账号后请输入该账号的校园网密码"
                            } else {
                                "请输入校园网密码"
                            }
                        else -> {
                            validationError = null
                            onConfirm(cleanAccount, cleanPassword, cleanGateway)
                        }
                    }
                },
            ) {
                Text("保存修改", color = BrandAccentText, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = InkMid)
            }
        },
    )
}

@Composable
private fun campusNetFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = BrandGreen,
    unfocusedBorderColor = Hairline,
    focusedLabelColor = BrandAccentText,
    unfocusedLabelColor = InkMid,
    focusedTextColor = InkDark,
    unfocusedTextColor = InkDark,
    cursorColor = BrandGreen,
)

@Composable
private fun QuickAccessCard(
    onPinShortcut: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(CardWhite),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .liquidPress(
                    pressedScale = 0.985f,
                    haptic = HapticType.NONE,
                    onClick = onPinShortcut,
                )
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(BrandGreenSoft),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.AddToHomeScreen,
                    contentDescription = null,
                    tint = BrandIcon,
                    modifier = Modifier.size(19.dp),
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "添加 1×1 桌面小组件",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = InkDark,
                )
                Text(
                    text = "桌面一键后台静默认证并实时显示「已在线 / 待认证」，无打开应用闪动",
                    fontSize = 11.sp,
                    color = InkGray,
                    lineHeight = 16.sp,
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                contentDescription = null,
                tint = InkGray,
                modifier = Modifier.size(20.dp),
            )
        }

        HorizontalDivider(
            modifier = Modifier.padding(start = 64.dp, end = 16.dp),
            thickness = 0.5.dp,
            color = Hairline,
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(SheetColor),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Outlined.DashboardCustomize,
                    contentDescription = null,
                    tint = InkMid,
                    modifier = Modifier.size(19.dp),
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "快捷开关磁贴",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = InkDark,
                )
                Text(
                    text = "下拉控制中心编辑添加「校园网认证」磁贴",
                    fontSize = 12.sp,
                    color = InkMid,
                )
            }
        }
    }
}

@Composable
private fun CampusNetSelectionDialog(
    prompt: CampusNetSelectionPrompt,
    onConfirm: (CampusNetSelectionOption, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val haptics = rememberAppHaptics()
    var selectedId by remember(prompt) {
        mutableStateOf(
            prompt.options.firstOrNull { it.isCurrent }?.id
                ?: prompt.options.firstOrNull()?.id.orEmpty(),
        )
    }
    var rememberDefault by remember(prompt) { mutableStateOf(true) }

    val titleText = when (prompt.type) {
        CampusNetSelectionType.RADIUS_PROXY -> "选择宽带运营商账号"
        CampusNetSelectionType.PORTAL_ISP -> "选择上网运营商"
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SheetColor,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Outlined.Wifi, null, tint = BrandIcon, modifier = Modifier.size(20.dp))
                Text(titleText, color = InkDark, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "检测到多个可用接入选项，请选择本次登录使用的运营商：",
                    fontSize = 12.sp,
                    color = InkMid,
                )
                prompt.options.forEach { opt ->
                    val active = opt.id == selectedId
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (active) BrandGreenSoft else CardWhite)
                            .clickable {
                                haptics.tick()
                                selectedId = opt.id
                            }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = active,
                            onClick = {
                                haptics.tick()
                                selectedId = opt.id
                            },
                            colors = RadioButtonDefaults.colors(
                                selectedColor = BrandGreen,
                                unselectedColor = InkGray,
                            ),
                        )
                        Column(Modifier.weight(1f)) {
                            FlowRow(
                                itemVerticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    text = opt.label.ifBlank { opt.ispName.ifBlank { opt.id } },
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = InkDark,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (opt.isCurrent) {
                                    Text(
                                        text = "上次",
                                        fontSize = 10.sp,
                                        color = BrandAccentText,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(5.dp))
                                            .background(CardWhite)
                                            .padding(horizontal = 5.dp, vertical = 1.dp),
                                    )
                                }
                            }
                            if (opt.ispName.isNotBlank() && opt.ispName != opt.label) {
                                Text(
                                    text = opt.ispName,
                                    fontSize = 11.sp,
                                    color = InkGray,
                                )
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { rememberDefault = !rememberDefault }
                        .padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = rememberDefault,
                        onCheckedChange = { rememberDefault = it },
                        colors = CheckboxDefaults.colors(
                            checkedColor = BrandGreen,
                            checkmarkColor = BrandOnColor,
                        ),
                    )
                    Text(
                        text = "记住为默认选项（下次一键自动登录）",
                        fontSize = 12.sp,
                        color = InkMid,
                    )
                }
            }
        },
        confirmButton = {
            val chosen = prompt.options.firstOrNull { it.id == selectedId }
            TextButton(
                enabled = chosen != null,
                onClick = {
                    if (chosen != null) onConfirm(chosen, rememberDefault)
                },
            ) {
                Text("确认并登录", color = BrandAccentText, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = InkMid)
            }
        },
    )
}

private fun extractGatewayHost(url: String): String =
    runCatching { Uri.parse(url).host.orEmpty() }
        .getOrDefault("")
        .ifBlank { url.removePrefix("http://").removePrefix("https://").substringBefore("/").substringBefore(":") }

private fun deviceIconFor(devTypeText: String, deviceName: String): ImageVector {
    val combined = "$devTypeText $deviceName".lowercase(Locale.ROOT)
    return when {
        "phone" in combined || "android" in combined || "iphone" in combined || "手机" in combined || "mobile" in combined ->
            Icons.Outlined.Smartphone
        "ipad" in combined || "tablet" in combined || "pad" in combined || "平板" in combined ->
            Icons.Outlined.Tablet
        "mac" in combined || "laptop" in combined || "book" in combined || "笔记本" in combined ->
            Icons.Outlined.Laptop
        "win" in combined || "pc" in combined || "linux" in combined || "电脑" in combined ->
            Icons.Outlined.Computer
        else -> Icons.Outlined.Devices
    }
}

private fun formatTimeOnly(millis: Long): String =
    runCatching { SimpleDateFormat("HH:mm", Locale.CHINA).format(Date(millis)) }.getOrDefault("")

private fun formatTimeShort(millis: Long): String =
    runCatching { SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date(millis)) }.getOrDefault("")

private fun formatTimeFull(millis: Long): String =
    runCatching { SimpleDateFormat("MM-dd HH:mm:ss", Locale.CHINA).format(Date(millis)) }.getOrDefault("")
