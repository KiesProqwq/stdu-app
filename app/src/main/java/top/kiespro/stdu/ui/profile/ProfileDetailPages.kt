package top.kiespro.stdu.ui.profile

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Login
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.NewReleases
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import top.kiespro.stdu.BuildConfig
import top.kiespro.stdu.R
import top.kiespro.stdu.data.laundry.YiheLaundryApi
import top.kiespro.stdu.data.update.ChangelogEntry
import top.kiespro.stdu.data.update.ChangelogParser
import top.kiespro.stdu.ui.MainUiState
import top.kiespro.stdu.ui.MainViewModel
import top.kiespro.stdu.ui.glass.HapticType
import top.kiespro.stdu.ui.glass.liquidPress
import top.kiespro.stdu.ui.glass.rememberAppHaptics
import top.kiespro.stdu.ui.laundry.LaundryExternalLauncher
import top.kiespro.stdu.ui.laundry.LaundryLoginCard
import top.kiespro.stdu.ui.laundry.LaundryUiState
import top.kiespro.stdu.ui.laundry.LaundryViewModel
import top.kiespro.stdu.ui.theme.*
import top.kiespro.stdu.ui.water.WaterLogin
import top.kiespro.stdu.ui.water.WaterProviderSelector
import top.kiespro.stdu.ui.water.WaterUiState
import top.kiespro.stdu.ui.water.WaterViewModel
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.*

@Composable
internal fun LoadingHint(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = BrandGreen)
        Text(text, color = InkGray, fontSize = 12.sp)
    }
}

@Composable
internal fun SyncSummary(state: MainUiState, onSync: () -> Unit) {
    val busy = state.syncing || state.backgroundSyncing
    val error = state.syncMessage ?: state.backgroundSyncError
    val status = when {
        busy -> "同步中"
        error != null -> "同步失败"
        state.settings.lastSyncAt > 0 -> "已同步"
        else -> "未同步"
    }
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(BrandGreenSoft).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(Icons.Outlined.Sync, null, tint = BrandIcon, modifier = Modifier.size(24.dp))
        Column(Modifier.weight(1f)) {
            Text("当前状态：$status", color = InkDark, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            val at = state.settings.lastSyncAt
            val time = if (at > 0) Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("M月d日 HH:mm", Locale.CHINA)) else "从未同步"
            Text("上次同步：$time", color = InkGray, fontSize = 11.sp, modifier = Modifier.padding(top = 3.dp))
        }
        TextButton(onClick = onSync, enabled = !busy) {
            if (busy) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = BrandGreen)
            else Text("立即同步", fontSize = 12.sp)
        }
    }
    error?.takeUnless { busy }?.let { SettingsHint(it, error = true) }
}

@Composable
internal fun WaterAccountPage(state: WaterUiState, model: WaterViewModel, confirm: (String) -> Unit) {
    WaterProviderSelector(
        selected = state.provider,
        tmallLoggedIn = state.tmallLoggedIn,
        life798LoggedIn = state.life798LoggedIn,
        enabled = !state.busy,
        onSelect = model::switchProvider,
    )
    if (state.loggedIn) {
        ServiceAccountDetails(maskAccount(state.account), state.busy, state.provider.label, { confirm("water-login") }, { confirm("water") })
    } else WaterLogin(state, model)
    if (state.busy) LoadingHint("正在处理${state.provider.label}账户…")
    state.message?.let { SettingsHint(it, state.error) }
}

@Composable
internal fun LaundryAccountPage(state: LaundryUiState, model: LaundryViewModel, confirm: (String) -> Unit) {
    val context = LocalContext.current
    val acc = state.account
    if (acc != null) {
        val balanceText = buildString {
            append("¥${YiheLaundryApi.formatBalance(acc.totalBalanceLi)}")
            if (acc.giftBalanceLi > 0) append("（含赠 ¥${YiheLaundryApi.formatBalance(acc.giftBalanceLi)}）")
        }
        SettingsSection {
            SettingsValue("平台", "一合物联")
            SettingsValue("账号", maskAccount(acc.phone))
            SettingsValue("官方 App 余额", balanceText)
            SettingsItem("刷新余额", Icons.Outlined.Refresh, enabled = !state.busy && !state.refreshing, divider = true) {
                model.refreshAll(silent = false)
            }
            SettingsItem("打开一合物联 App 充值", Icons.AutoMirrored.Outlined.OpenInNew, "仅官方 App 充值可进入当前余额", enabled = !state.busy, divider = true) {
                LaundryExternalLauncher.openYiheAppForWeChatRecharge(context)
            }
            SettingsItem("重新登录", Icons.AutoMirrored.Outlined.Login, enabled = !state.busy) {
                confirm("laundry-login")
            }
        }
        SettingsSection(danger = true) {
            SettingsItem("退出洗衣账户", Icons.AutoMirrored.Outlined.Logout, enabled = !state.busy, danger = true) {
                confirm("laundry")
            }
        }
    } else {
        LaundryLoginCard(state, model)
    }
    if (state.noticeDismissed || (!state.loggedIn && state.loginPromptDismissed)) {
        SettingsSection("服务页显示") {
            SettingsItem("恢复洗衣页使用说明与登录提示", Icons.Outlined.Visibility, enabled = !state.busy) {
                model.restorePrompts()
            }
        }
    }
    if (state.busy || state.refreshing) LoadingHint(state.busyHint ?: "正在刷新洗衣账户…")
    state.message?.let { SettingsHint(it, state.error) }
    SettingsHint("仅官方「一合物联」App 充值会进入此账户余额，支付宝小程序与官方 App 余额不互通；不登录也可在服务页查洗衣机占用并跳转支付宝开启。")
}

@Composable
private fun ServiceAccountDetails(account: String, busy: Boolean, name: String, relogin: () -> Unit, logout: () -> Unit) {
    SettingsSection {
        SettingsValue("账号", account); SettingsValue("账户状态", "已登录")
        SettingsItem("重新登录", Icons.AutoMirrored.Outlined.Login, enabled = !busy, onClick = relogin)
    }
    SettingsSection(danger = true) {
        SettingsItem("退出${name}账户", Icons.AutoMirrored.Outlined.Logout, enabled = !busy, danger = true, onClick = logout)
    }
}

@Composable
internal fun AboutPage(
    openChangelog: () -> Unit,
    openLicenses: () -> Unit,
    state: MainUiState,
    onCheckUpdate: () -> Unit,
    onOpenUpdate: (top.kiespro.stdu.data.update.UpdateInfo) -> Unit,
    onCheckTmcampusUpdate: () -> Unit,
    onOpenTmcampusUpdate: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Image(painterResource(R.drawable.ic_app_logo), "铁大通图标", Modifier.size(72.dp).clip(RoundedCornerShape(18.dp)))
        Text("铁大通", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = InkDark)
        Text("版本 ${BuildConfig.VERSION_NAME}", color = InkGray, fontSize = 13.sp)
    }
    top.kiespro.stdu.ui.update.UpdateRow(
        checking = state.updateChecking,
        latest = state.updateAvailable,
        hint = state.updateHint,
        hintError = state.updateHintError,
        onCheck = {
            // 已经查到新版本时再点一次，打开应用内更新弹窗而不是重新检查
            val found = state.updateAvailable
            if (found != null) onOpenUpdate(found) else onCheckUpdate()
        },
    )
    top.kiespro.stdu.ui.update.TmcampusUpdateRow(
        checking = state.tmcampusChecking,
        installedVersion = state.tmcampusInstalledVersion,
        latest = state.tmcampusUpdate,
        hint = state.tmcampusHint,
        hintError = state.tmcampusHintError,
        onCheckOrOpen = {
            val found = state.tmcampusUpdate
            if (found != null && found.status != top.kiespro.stdu.data.update.TmcampusUpdateStatus.UP_TO_DATE) {
                onOpenTmcampusUpdate()
            } else {
                onCheckTmcampusUpdate()
            }
        },
    )
    SettingsSection {
        SettingsItem(
            title = "更新日志",
            icon = Icons.Outlined.History,
            subtitle = "查看历次更新内容",
            value = "v${BuildConfig.VERSION_NAME}",
            divider = true,
            onClick = openChangelog,
        )
        SettingsItem("开源许可", Icons.Outlined.Description, onClick = openLicenses)
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SettingsHint("铁大通由 KiesPro 独立开发，非学校官方应用。")
        SettingsHint("联系邮箱 1511936608@qq.com")
    }
    SettingsHint("校园地图的设计与实现参考了 andylumax33-glitch 的项目，感谢作者分享！")
    LegalLinks()
}

/**
 * 每次更新后首次打开 App 时在「我的」页名字卡与「课程与同步」之间展示的更新日志提示条。
 */
@Composable
internal fun UpdateLogPromptBanner(
    versionName: String,
    summary: String,
    onOpen: () -> Unit,
    onDismiss: () -> Unit,
) {
    val haptics = rememberAppHaptics()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(BrandGreenSoft)
            .liquidPress(
                pressedScale = 0.985f,
                pressedAlpha = 0.92f,
                haptic = HapticType.TAP,
                onClick = onOpen,
            )
            .padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 6.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .padding(top = 2.dp)
                .size(36.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(BrandGreen),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Outlined.NewReleases,
                contentDescription = null,
                tint = BrandOnColor,
                modifier = Modifier.size(20.dp),
            )
        }
        Column(Modifier.weight(1f)) {
            FlowRow(
                itemVerticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = "已更新至 v$versionName",
                    color = InkDark,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "更新日志",
                    color = BrandAccentText,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(CardWhite.copy(alpha = 0.78f))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
            Text(
                text = summary,
                color = InkMid,
                style = MaterialTheme.typography.bodySmall.copy(lineBreak = LineBreak.Heading),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 4.dp),
            )
            Text(
                text = "查看完整更新日志 ›",
                color = BrandAccentText,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(top = 5.dp),
            )
        }
        IconButton(
            onClick = {
                haptics.tap()
                onDismiss()
            },
            modifier = Modifier.size(32.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.Close,
                contentDescription = "关闭更新日志提示",
                tint = InkGray,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
internal fun ChangelogPage(
    model: ProfileInfoViewModel,
    seenBeforeVersionCode: Int,
) {
    val state by model.changelog.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { model.loadChangelog() }
    if (state.loading) LoadingHint("正在读取更新日志…")
    state.error?.let {
        SettingsHint(it, error = true)
        TextButton(onClick = model::loadChangelog) { Text("重试") }
    }
    if (!state.loading && state.error == null && state.entries.isEmpty()) {
        SettingsHint("暂无更新日志记录")
    }
    state.entries.forEach { entry ->
        val isCurrent = entry.versionCode == BuildConfig.VERSION_CODE ||
            (BuildConfig.VERSION_CODE == 0 && entry.version == BuildConfig.VERSION_NAME)
        val isNewlyUpdated = ChangelogParser.isEntryNewlyUpdated(
            entry = entry,
            entries = state.entries,
            currentVersionCode = BuildConfig.VERSION_CODE,
            seenBeforeVersionCode = seenBeforeVersionCode,
        )
        ChangelogEntryCard(
            entry = entry,
            isCurrent = isCurrent,
            isNewlyUpdated = isNewlyUpdated,
        )
    }
    if (state.entries.isNotEmpty()) {
        SettingsHint("可随时在「我的 → 关于 → 更新日志」中查看当前及历次版本更新记录")
    }
}

@Composable
private fun ChangelogEntryCard(
    entry: ChangelogEntry,
    isCurrent: Boolean,
    isNewlyUpdated: Boolean,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(CardWhite)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FlowRow(
                modifier = Modifier.weight(1f),
                itemVerticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = "v${entry.version}",
                    color = InkDark,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                )
                when {
                    isNewlyUpdated && isCurrent -> Text(
                        text = "本次更新",
                        color = BrandOnColor,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(BrandGreen)
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                    isNewlyUpdated -> Text(
                        text = "新更新",
                        color = BrandOnColor,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(BrandGreen)
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                    isCurrent -> Text(
                        text = "当前版本",
                        color = BrandAccentText,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(BrandGreenSoft)
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                }
            }
            if (entry.date.isNotBlank()) {
                Text(
                    text = entry.date,
                    color = InkGray,
                    fontSize = 12.sp,
                )
            }
        }
        HorizontalDivider(thickness = 0.5.dp, color = Hairline)
        entry.sections.forEach { section ->
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (section.heading.isNotBlank()) {
                    val isFeature = "新增" in section.heading
                    Text(
                        text = section.heading,
                        color = if (isFeature) BrandAccentText else InkMid,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (isFeature) BrandGreenSoft else SageBg)
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
                section.items.forEach { bullet ->
                    val dotColor = if ("新增" in section.heading) BrandIcon else InkGray
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "•",
                            color = dotColor,
                            fontSize = 13.sp,
                            lineHeight = 20.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = buildAnnotatedString {
                                if (bullet.lead.isNotBlank()) {
                                    withStyle(SpanStyle(color = InkDark, fontWeight = FontWeight.SemiBold)) {
                                        append(bullet.lead)
                                        if (bullet.body.isNotBlank()) append("：")
                                    }
                                }
                                append(bullet.body)
                            },
                            color = InkMid,
                            fontSize = 13.sp,
                            lineHeight = 20.sp,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun LicensesPage(model: ProfileInfoViewModel) {
    val state by model.licenses.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { model.loadLicenses() }
    if (state.loading) LoadingHint("正在读取开源许可…")
    state.error?.let {
        SettingsHint(it, error = true)
        TextButton(onClick = model::loadLicenses) { Text("重试") }
    }
    if (state.text.isNotBlank()) Text(state.text, fontSize = 12.sp, lineHeight = 19.sp, color = InkMid)
    if (!state.loading && state.error == null && state.text.isBlank()) SettingsHint("暂无许可信息")
}

@Composable
internal fun CourseManagement(state: MainUiState, model: MainViewModel) {
    val courses = state.schedule?.courses.orEmpty().sortedWith(compareBy({ it.dayOfWeek }, { it.startPeriod }))
    val custom = state.settings.customCourses
    val hidden = state.settings.hiddenCourses
    var pendingDelete by remember { mutableStateOf<top.kiespro.stdu.data.model.CustomCourse?>(null) }
    SettingsHint("教务课程隐藏仅影响本地显示，不影响同步数据")
    if (hidden.isNotEmpty()) TextButton(onClick = model::restoreAllCourses) { Text("恢复全部隐藏课程") }
    if (courses.isEmpty() && custom.isEmpty()) SettingsHint(if (state.syncing || state.backgroundSyncing) "正在同步课程…" else "暂无课程数据，可先同步或在首页添加课程")
    if (courses.isNotEmpty()) SettingsSection("教务课程 · ${courses.size} 项") {
        courses.forEach { course ->
            val isHidden = course.stableKey in hidden
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(course.name, color = if (isHidden) InkGray else InkDark, fontSize = 14.sp,
                        textDecoration = if (isHidden) TextDecoration.LineThrough else null)
                    val day = listOf("一", "二", "三", "四", "五", "六", "日").getOrElse(course.dayOfWeek - 1) { "?" }
                    Text("周$day 第${course.startPeriod}-${course.endPeriod}节 · ${course.place.ifBlank { "待定" }} · ${course.teacher.ifBlank { "—" }} · ${course.weeksText}",
                        color = InkGray, fontSize = 11.sp, lineHeight = 16.sp)
                }
                TextButton(onClick = { model.toggleCourseHidden(course.stableKey) }) { Text(if (isHidden) "显示" else "隐藏") }
            }
        }
    }
    if (custom.isNotEmpty()) SettingsSection("手动添加 · ${custom.size} 项") {
        custom.forEach { course ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(course.name, color = InkDark, fontSize = 14.sp)
                    Text("第${course.startPeriod}-${course.endPeriod}节 · ${course.startWeek}-${course.endWeek}周", color = InkGray, fontSize = 11.sp)
                }
                TextButton(onClick = { pendingDelete = course }) { Text("删除", color = DangerFg) }
            }
        }
    }
    pendingDelete?.let { course ->
        AlertDialog(onDismissRequest = { pendingDelete = null }, title = { Text("删除手动课程？") },
            text = { Text(course.name) }, confirmButton = { TextButton(onClick = { model.removeCustomCourse(course); pendingDelete = null }) { Text("删除", color = DangerFg) } },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("取消") } }, containerColor = CardWhite)
    }
}
