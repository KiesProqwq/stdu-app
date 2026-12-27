package top.kiespro.stdu.ui.profile

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Badge
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import top.kiespro.stdu.notify.CourseLiveIsland
import top.kiespro.stdu.notify.LiveUpdates
import top.kiespro.stdu.notify.LiveAlarms
import top.kiespro.stdu.ui.adaptive.AdaptivePair
import top.kiespro.stdu.ui.glass.HapticType
import top.kiespro.stdu.ui.glass.liquidPress
import top.kiespro.stdu.ui.glass.rememberAppHaptics
import top.kiespro.stdu.ui.theme.*

internal val DangerBg: Color get() = if (IsDark) Color(0x33C0392B) else Color(0xFFFFF1F0)
internal val DangerFg: Color get() = if (IsDark) Color(0xFFFF9B95) else Color(0xFFD64541)
private val LocalSettingsCompact = compositionLocalOf { false }

@Composable
fun SettingsTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = MaterialTheme.colorScheme.copy(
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
fun SettingsPage(
    title: String,
    onBack: (() -> Unit)? = null,
    compact: Boolean = false,
    trailing: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val haptics = rememberAppHaptics()
    CompositionLocalProvider(LocalSettingsCompact provides compact) {
        Column(
            Modifier.fillMaxSize().background(appBackground()).statusBarsPadding().imePadding()
                .verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(top = 8.dp, bottom = 116.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 16.dp),
        ) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = if (compact) 42.dp else 48.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onBack != null) IconButton(onClick = { haptics.tap(); onBack() }) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回", tint = InkDark, modifier = Modifier.size(24.dp))
                }
                Text(
                    title,
                    color = InkDark,
                    fontSize = if (onBack == null) 28.sp else 22.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                trailing?.invoke(this)
            }
            content()
        }
    }
}

@Composable
fun SettingsSection(title: String? = null, danger: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    val compact = LocalSettingsCompact.current
    Column {
        if (title != null) Text(
            title,
            color = InkGray,
            fontSize = if (compact) 12.sp else 13.sp,
            modifier = Modifier.padding(
                start = 4.dp,
                top = if (compact) 0.dp else 4.dp,
                bottom = if (compact) 4.dp else 8.dp,
            ),
        )
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(if (compact) 14.dp else 16.dp))
                .background(if (danger) DangerBg else CardWhite),
            content = content,
        )
    }
}

@Composable
fun SettingsItem(title: String, icon: ImageVector, subtitle: String? = null, value: String? = null,
    enabled: Boolean = true, danger: Boolean = false, divider: Boolean = false,
    valueColor: Color = InkGray, iconTint: Color = BrandIcon, onClick: () -> Unit) {
    val compact = LocalSettingsCompact.current
    SettingsRow(
        title, icon, subtitle, enabled, danger, onClick,
        iconTint = iconTint, value = value, valueColor = valueColor,
    ) {
        Icon(
            Icons.AutoMirrored.Outlined.KeyboardArrowRight,
            null,
            tint = if (danger) DangerFg else InkGray,
            modifier = Modifier.size(if (compact) 18.dp else 20.dp),
        )
    }
    if (divider) SettingsDivider()
}

@Composable
internal fun SettingsSwitchItem(title: String, icon: ImageVector, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit,
    enabled: Boolean = true, divider: Boolean = false, subtitleColor: Color = InkGray) {
    val haptics = rememberAppHaptics()
    SettingsRow(title, icon, subtitle, enabled, false, { onChange(!checked) }, subtitleColor, haptic = HapticType.CONFIRM) {
        Switch(
            checked,
            onCheckedChange = {
                haptics.confirm()
                onChange(it)
            },
            enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedTrackColor = BrandGreen,
                checkedThumbColor = BrandOnColor,
            ),
        )
    }
    if (divider) SettingsDivider()
}

@Composable
internal fun AccountItem(title: String, icon: ImageVector, account: String, loggedIn: Boolean, busy: Boolean, onClick: () -> Unit, divider: Boolean = false) {
    SettingsRow(title, icon, account.ifBlank { "未登录" }, true, false, onClick) {
        val tint = if (loggedIn) BrandAccentText else InkGray
        if (busy) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = BrandAccentText)
        else Text(if (loggedIn) "已登录" else "未登录", color = tint, fontSize = 11.sp,
            modifier = Modifier.clip(RoundedCornerShape(20.dp)).background(tint.copy(alpha = 0.10f)).padding(horizontal = 9.dp, vertical = 5.dp))
        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = InkGray, modifier = Modifier.size(20.dp))
    }
    if (divider) SettingsDivider()
}

@Composable
private fun SettingsRow(title: String, icon: ImageVector, subtitle: String?, enabled: Boolean, danger: Boolean,
    onClick: () -> Unit, subtitleColor: Color = InkGray, iconTint: Color = BrandIcon,
    value: String? = null, valueColor: Color = InkGray,
    haptic: HapticType = if (danger) HapticType.REJECT else HapticType.TAP,
    trailing: @Composable RowScope.() -> Unit) {
    val compact = LocalSettingsCompact.current
    val shownSubtitle = subtitle?.takeIf { it.isNotBlank() }
    val minHeight = when {
        shownSubtitle != null -> if (compact) 60.dp else 72.dp
        compact -> 48.dp
        else -> 56.dp
    }
    Row(
        Modifier
            .fillMaxWidth()
            .liquidPress(
                enabled = enabled,
                pressedScale = 0.985f,
                pressedAlpha = 0.92f,
                haptic = haptic,
                onClick = onClick,
            )
            .heightIn(min = minHeight)
            .padding(horizontal = if (compact) 14.dp else 16.dp, vertical = if (compact) 6.dp else 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            icon,
            null,
            tint = (if (danger) DangerFg else iconTint).copy(alpha = if (enabled) 1f else .4f),
            modifier = Modifier.size(if (compact) 22.dp else 24.dp),
        )
        SettingsRowText(
            title = title,
            subtitle = shownSubtitle,
            titleColor = if (danger) DangerFg else InkDark,
            subtitleColor = subtitleColor,
            value = value,
            valueColor = valueColor,
            modifier = Modifier.weight(1f),
        )
        trailing()
    }
}

@Composable
internal fun SettingsRowText(
    title: String,
    subtitle: String?,
    titleColor: Color,
    subtitleColor: Color,
    value: String?,
    valueColor: Color,
    modifier: Modifier = Modifier,
    titleWeight: FontWeight = FontWeight.Medium,
) {
    Layout(
        modifier = modifier,
        content = {
            Text(
                title,
                style = LocalTextStyle.current.copy(lineBreak = LineBreak.Heading),
                fontSize = 15.sp,
                fontWeight = titleWeight,
                color = titleColor,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall.copy(lineBreak = LineBreak.Heading),
                    color = subtitleColor,
                )
            }
            if (!value.isNullOrBlank()) {
                Text(
                    value,
                    style = MaterialTheme.typography.bodySmall,
                    color = valueColor,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
    ) { children, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val heading = children.first().measure(loose)
        val detail = if (subtitle.isNullOrBlank()) null else children[1].measure(loose)
        val status = if (value.isNullOrBlank()) null else children.last().measure(loose)
        val gap = 3.dp.roundToPx()
        val statusSpace = if (status == null) 0 else status.width + 12.dp.roundToPx()
        val width = constraints.constrainWidth(maxOf(heading.width, detail?.width ?: 0) + statusSpace)

        // 短说明旁的数值与箭头居中。长说明独占整行，只有标题也放不下时才另起一行显示数值。
        val stacked = status != null && heading.width + statusSpace > width
        val headerHeight = if (stacked) heading.height else maxOf(heading.height, status?.height ?: 0)
        val labelsHeight = headerHeight + if (detail == null) 0 else gap + detail.height
        val height = labelsHeight + if (status != null && stacked) gap + status.height else 0
        layout(width, height) {
            heading.placeRelative(0, (headerHeight - heading.height) / 2)
            detail?.placeRelative(0, headerHeight + gap)
            if (status != null) {
                if (stacked) {
                    status.placeRelative(0, labelsHeight + gap)
                } else {
                    val besideDetail = detail != null && detail.width + statusSpace <= width
                    val availableHeight = if (besideDetail) labelsHeight else headerHeight
                    status.placeRelative(width - status.width, (availableHeight - status.height) / 2)
                }
            }
        }
    }
}

@Composable
internal fun SettingsDivider() {
    val compact = LocalSettingsCompact.current
    HorizontalDivider(Modifier.padding(start = if (compact) 48.dp else 52.dp), thickness = .5.dp, color = Hairline)
}

@Composable
internal fun SettingsValue(label: String, value: String, valueColor: Color = InkGray) {
    AdaptivePair(
        modifier = Modifier.padding(16.dp),
        leading = { Text(label, color = InkMid, style = MaterialTheme.typography.bodyMedium) },
    ) {
        Text(value.ifBlank { "暂无信息" }, color = valueColor, fontSize = 13.sp)
    }
}

@Composable
fun SettingsHint(text: String, error: Boolean = false) {
    Text(
        text,
        color = if (error) MaterialTheme.colorScheme.error else InkGray,
        style = MaterialTheme.typography.bodySmall.copy(lineBreak = LineBreak.Heading),
        lineHeight = 18.sp,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
    )
}

@Composable
internal fun StudentAvatar(name: String, large: Boolean = false) {
    Box(Modifier.size(if (large) 76.dp else 52.dp).clip(CircleShape).background(BrandGreen), contentAlignment = Alignment.Center) {
        Text(name.trim().take(1).ifBlank { "学" }, color = BrandOnColor, fontSize = if (large) 30.sp else 22.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
internal fun GreetingSettingsSection(
    showGreetingName: Boolean,
    greetingName: String,
    fallbackName: String,
    onToggleShow: (Boolean) -> Unit,
    onEditName: () -> Unit,
    subtitleColor: Color = InkGray,
    valueColor: Color = InkGray,
) {
    val resolvedName = greetingName.trim().ifEmpty { fallbackName.trim().ifEmpty { "同学" } }
    SettingsSection("首页问候") {
        SettingsSwitchItem(
            title = "问候语显示称呼",
            icon = Icons.Outlined.Badge,
            subtitle = if (showGreetingName) {
                "首页显示「午安，$resolvedName」"
            } else {
                "仅显示问候语，不显示称呼"
            },
            checked = showGreetingName,
            onChange = onToggleShow,
            divider = true,
            subtitleColor = subtitleColor,
        )
        SettingsItem(
            title = "自定义称呼",
            icon = Icons.Outlined.Edit,
            subtitle = if (greetingName.isNotBlank()) "留空可恢复默认称呼" else "默认使用教务姓名",
            value = greetingName.ifBlank { "默认" },
            valueColor = valueColor,
            onClick = onEditName,
        )
    }
}

@Composable
internal fun LiveIslandSettingsSection(
    enabled: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var notifyGranted by remember { mutableStateOf(LiveUpdates.canPostNotifications(context)) }
    var batteryExempt by remember { mutableStateOf(LiveAlarms.isBatteryExempt(context)) }
    var exactGranted by remember { mutableStateOf(LiveAlarms.canScheduleExact(context)) }
    var promotedGranted by remember { mutableStateOf(LiveUpdates.canPostPromotedLiveUpdates(context)) }

    DisposableEffect(lifecycleOwner, context, enabled) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                notifyGranted = LiveUpdates.canPostNotifications(context)
                batteryExempt = LiveAlarms.isBatteryExempt(context)
                exactGranted = LiveAlarms.canScheduleExact(context)
                promotedGranted = LiveUpdates.canPostPromotedLiveUpdates(context)
                LiveAlarms.reschedule(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        notifyGranted = granted || LiveUpdates.canPostNotifications(context)
        promotedGranted = LiveUpdates.canPostPromotedLiveUpdates(context)
        if (notifyGranted) {
            CourseLiveIsland.ensureChannel(context)
            LiveAlarms.reschedule(context)
        }
    }

    fun requestNotificationAccess() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            permLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            LiveUpdates.openNotificationSettings(context)
        }
    }

    val nativeLiveSupported = LiveUpdates.supportsNativeLiveUpdates()

    SettingsSection("灵动岛与实况通知") {
        SettingsSwitchItem(
            title = "课前 20 分钟灵动岛",
            icon = Icons.Outlined.NotificationsActive,
            subtitle = if (nativeLiveSupported) {
                "上课前 20 分钟在状态栏胶囊与锁屏显示倒计时及教室"
            } else {
                "上课前 20 分钟以常驻进度通知显示倒计时及教室"
            },
            checked = enabled,
            onChange = { next ->
                onToggle(next)
                if (next && !notifyGranted) requestNotificationAccess()
            },
            divider = true,
        )
        if (!notifyGranted) {
            SettingsItem(
                title = "开启系统通知权限",
                icon = Icons.Outlined.NotificationsOff,
                subtitle = "允许通知后即可使用课前和二课提醒",
                value = "去开启",
                valueColor = DangerFg,
            ) { requestNotificationAccess() }
        } else if (!exactGranted) {
            SettingsItem(
                title = "闹钟和提醒",
                icon = Icons.Outlined.Tune,
                subtitle = "允许精确定时后自动更新排程，无需重新开启提醒",
                value = "去允许",
                valueColor = DangerFg,
                divider = true,
            ) { LiveAlarms.openSettings(context) }
        }
        if (notifyGranted && nativeLiveSupported) {
            SettingsItem(
                title = "系统实况通知权限",
                icon = if (promotedGranted) Icons.Outlined.CheckCircle else Icons.Outlined.Tune,
                subtitle = if (promotedGranted) {
                    "已允许实况通知，胶囊样式和显示位置由系统决定"
                } else {
                    "需在系统设置允许实时更新，未授权时降级为常驻进度通知"
                },
                value = if (promotedGranted) "已开启" else "去授权",
                divider = true,
                valueColor = if (promotedGranted) BrandAccentText else DangerFg,
            ) {
                LiveUpdates.openLiveUpdateSettings(context)
            }
        }
        if (notifyGranted) {
            val colorOs = Build.BRAND.lowercase() in setOf("oppo", "oneplus", "realme")
            SettingsItem(
                title = "后台提醒",
                icon = if (batteryExempt) Icons.Outlined.CheckCircle else Icons.Outlined.Tune,
                subtitle = when {
                    batteryExempt -> "铁大通已获电池优化豁免，无需再设置"
                    colorOs -> "若仍延迟，可在「耗电管理」允许后台行为，可能增加耗电"
                    else -> "若提醒延迟，可在应用耗电设置中允许后台运行，可能增加耗电"
                },
                value = if (batteryExempt) "已允许" else "查看设置",
            ) { LiveAlarms.openBatterySettings(context) }
        }
    }
    SettingsHint("未开启实况通知时，仍可在通知栏查看课前和二课倒计时。")
}
