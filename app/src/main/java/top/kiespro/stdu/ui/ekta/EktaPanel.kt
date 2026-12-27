package top.kiespro.stdu.ui.ekta

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import top.kiespro.stdu.data.ekta.*
import top.kiespro.stdu.notify.EktaReminderPlanner
import top.kiespro.stdu.notify.EktaReminders
import top.kiespro.stdu.notify.LiveUpdates
import top.kiespro.stdu.ui.glass.HapticType
import top.kiespro.stdu.ui.glass.liquidPress
import top.kiespro.stdu.ui.theme.*
import java.text.SimpleDateFormat
import java.util.*

internal val EktaSoftGreenBg: Color get() = if (IsDark) Color(0xFF173428) else Color(0xFFE4F7EF)
internal val EktaSoftGreenFg: Color get() = if (IsDark) Color(0xFF7FDCA8) else Color(0xFF179669)
internal val EktaSoftAmberBg: Color get() = if (IsDark) Color(0xFF3A2E14) else Color(0xFFFEF3E0)
internal val EktaSoftAmberFg: Color get() = if (IsDark) Color(0xFFFFC96B) else Color(0xFFB7791F)
internal val EktaSoftRedBg: Color get() = if (IsDark) Color(0xFF3A1F1F) else Color(0xFFFDECEC)
internal val EktaSoftRedFg: Color get() = if (IsDark) Color(0xFFF19994) else Color(0xFFD43C3C)
internal val EktaChipIdleBg: Color get() = if (IsDark) Color(0xFF28282F) else Color(0xFFF1F2F6)

@Composable
internal fun EktaPanel(
    state: EktaUiState,
    viewModel: EktaViewModel,
    onLaunchQrScan: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var notifyGranted by remember { mutableStateOf(LiveUpdates.canPostNotifications(context)) }
    var livePromotedGranted by remember { mutableStateOf(LiveUpdates.canPostPromotedLiveUpdates(context)) }

    DisposableEffect(lifecycleOwner, context, state.myActivities) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                notifyGranted = LiveUpdates.canPostNotifications(context)
                livePromotedGranted = LiveUpdates.canPostPromotedLiveUpdates(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val notifyPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        notifyGranted = granted || LiveUpdates.canPostNotifications(context)
        livePromotedGranted = LiveUpdates.canPostPromotedLiveUpdates(context)
        if (notifyGranted) {
            EktaReminders.ensureChannel(context)
            EktaReminders.reschedule(context, state.myActivities)
        }
    }

    if (!state.hydrated) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = BrandGreen, strokeWidth = 2.4.dp)
        }
        return
    }

    if (!state.loggedIn) {
        EktaLoginView(state = state, viewModel = viewModel)
        return
    }

    Column(Modifier.fillMaxSize()) {
        EktaTabBar(
            selected = state.selectedTab,
            unattendedCount = state.registrationSummary.unattendedCount,
            onSelect = viewModel::selectTab,
            modifier = Modifier
                .padding(horizontal = 20.dp)
                .padding(top = 4.dp, bottom = 8.dp),
        )

        // 扫码 / 申报等全局即时反馈横幅
        state.globalBannerMessage?.let { msg ->
            Row(
                Modifier
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 8.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (state.globalBannerIsError) EktaSoftRedBg else EktaSoftGreenBg)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (state.qrSubmitting) {
                    CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = EktaSoftGreenFg)
                    Spacer(Modifier.width(8.dp))
                }
                Text(
                    msg,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (state.globalBannerIsError) EktaSoftRedFg else EktaSoftGreenFg,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = viewModel::clearGlobalBanner, modifier = Modifier.size(24.dp)) {
                    Icon(Icons.Outlined.Close, "关闭", tint = InkGray, modifier = Modifier.size(16.dp))
                }
            }
        }

        // 防违约强提醒置顶卡（仅在临近开始/进行中/临近结束且未忽略时展示，支持手动忽略）
        UrgentSignReminderBanner(
            myActivities = state.myActivities,
            ignoredIds = state.ignoredReminderIds,
            reminderEnabled = state.reminderEnabled,
            notifyGranted = notifyGranted,
            livePromotedGranted = livePromotedGranted,
            onIgnoreActivity = viewModel::ignoreReminderActivity,
            onToggleReminder = viewModel::setReminderEnabled,
            onRequestNotifyPermission = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                    PackageManager.PERMISSION_GRANTED
                ) {
                    notifyPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    LiveUpdates.openLiveUpdateSettings(context)
                }
            },
            onOpenLiveUpdateSettings = { LiveUpdates.openLiveUpdateSettings(context) },
            onLaunchQrScan = onLaunchQrScan,
        )

        Box(Modifier.weight(1f)) {
            when (state.selectedTab) {
                EktaTab.TRANSCRIPT -> EktaTranscriptTab(
                    state = state,
                    onRefresh = viewModel::refreshTranscript,
                    onOpenMyActivities = { viewModel.openMyActivitiesTab() },
                )
                EktaTab.ACTIVITIES -> EktaExploreList(state, viewModel)
                EktaTab.MY_ACTIVITIES -> EktaMyActivitiesTab(state, viewModel, onLaunchQrScan)
                EktaTab.CREDIT -> EktaCreditTab(state, viewModel)
                EktaTab.REWARDS -> EktaRewardsTab(state, viewModel)
            }
        }
    }

    // 活动详情 + 报名/取消（含服务端二次核验）
    state.selectedActivityItem?.let { item ->
        EktaActivityDetailSheet(
            state = state,
            fallback = item,
            onRetry = { viewModel.openActivityDetail(item) },
            onMaterialChange = viewModel::setMaterialInput,
            onEnroll = viewModel::enrollCurrentActivity,
            onOpenCancel = viewModel::openCancelEnrollDialog,
            onLaunchQrScan = onLaunchQrScan,
            onDismiss = viewModel::dismissActivityDetail,
        )
    }

    // 取消报名确认弹窗
    if (state.cancelDialogVisible) {
        state.selectedActivityDetail?.let { detail ->
            EktaCancelEnrollDialog(
                detail = detail,
                reason = state.cancelReasonInput,
                busy = state.enrollBusy,
                onReasonChange = viewModel::setCancelReason,
                onConfirm = viewModel::confirmCancelEnroll,
                onDismiss = viewModel::dismissCancelEnrollDialog,
            )
        }
    }

    // 未读二课通知弹窗
    if (state.noticesSheetVisible) {
        EktaNoticesSheet(
            state = state,
            onLoadMore = viewModel::loadMoreNotices,
            onDismiss = viewModel::dismissNotices,
        )
    }

    // 奖励在线申报弹窗
    state.applyProjectTarget?.let { target ->
        EktaRewardApplySheet(
            state = state,
            target = target,
            onSelectOption = viewModel::selectApplyOption,
            onStartDateChange = viewModel::setApplyStartDate,
            onEndDateChange = viewModel::setApplyEndDate,
            onReportChange = viewModel::setApplyReport,
            onPickProofUri = viewModel::uploadApplyProofUri,
            onRemoveProof = viewModel::removeApplyProof,
            onSubmit = viewModel::submitRewardApplication,
            onDismiss = viewModel::dismissApplySheet,
        )
    }

    // 违约申诉弹窗
    state.appealTarget?.let { target ->
        EktaAppealDialog(
            record = target,
            input = state.appealInput,
            submitting = state.appealSubmitting,
            error = if (state.appealFeedbackIsError) state.appealFeedback else null,
            onInputChange = viewModel::setAppealInput,
            onConfirm = viewModel::submitAppeal,
            onDismiss = viewModel::dismissAppealDialog,
        )
    }
}

// ============================================================ 防违约强提醒置顶卡

@Composable
private fun UrgentSignReminderBanner(
    myActivities: List<EktaMyActivity>,
    ignoredIds: Set<Long>,
    reminderEnabled: Boolean,
    notifyGranted: Boolean,
    livePromotedGranted: Boolean,
    onIgnoreActivity: (Long) -> Unit,
    onToggleReminder: (Boolean) -> Unit,
    onRequestNotifyPermission: () -> Unit,
    onOpenLiveUpdateSettings: () -> Unit,
    onLaunchQrScan: () -> Unit,
) {
    val now = System.currentTimeMillis()
    val urgent = remember(myActivities, ignoredIds) {
        EktaReminderPlanner.urgentBannerActivities(myActivities, now, ignoredIds)
    }
    val hasAnyUpcoming = remember(myActivities, ignoredIds) {
        myActivities.any { it.id !in ignoredIds && it.needsSignReminder(now) }
    }
    val needsLiveGrant = LiveUpdates.supportsNativeLiveUpdates() && notifyGranted && !livePromotedGranted && reminderEnabled
    if (urgent.isEmpty() && (!hasAnyUpcoming || (notifyGranted && !needsLiveGrant))) return

    val lead = urgent.firstOrNull()
    val inProgress = lead != null && lead.startTime <= now && lead.endTime > now
    val bg = if (inProgress) EktaSoftRedBg else EktaSoftAmberBg
    val fg = if (inProgress) EktaSoftRedFg else EktaSoftAmberFg

    Column(
        Modifier
            .padding(horizontal = 20.dp)
            .padding(bottom = 8.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .border(1.dp, fg.copy(alpha = 0.25f), RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (lead != null) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.NotificationsActive, null, tint = fg, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                val statusText = if (inProgress) {
                    "防违约提醒 · 距结束 ${ektaFormatDuration(lead.endTime - now)}"
                } else {
                    "防违约提醒 · ${ektaFormatDuration(lead.startTime - now)}后开始"
                }
                Text(
                    statusText,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = fg,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (urgent.size > 1) {
                    Text("共 ${urgent.size} 场", fontSize = 11.sp, color = fg)
                }
            }
            Text(
                buildString {
                    append(lead.name)
                    if (lead.address.isNotBlank()) append(" · ${lead.address}")
                },
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = InkDark,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "未签到/漏签退不计学时且扣诚信分",
                    fontSize = 11.sp,
                    color = InkMid,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Box(
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(CardWhite.copy(alpha = 0.72f))
                        .liquidPress(pressedScale = 0.95f, haptic = HapticType.TAP) { onIgnoreActivity(lead.id) }
                        .padding(horizontal = 9.dp, vertical = 5.dp),
                ) {
                    Text("忽略", fontSize = 11.sp, fontWeight = FontWeight.Medium, color = InkMid)
                }
                Box(
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(fg)
                        .liquidPress(pressedScale = 0.94f, haptic = HapticType.CONFIRM, onClick = onLaunchQrScan)
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                ) {
                    Text("去扫码", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.White)
                }
            }
        }

        if (!notifyGranted && hasAnyUpcoming) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "未开启通知权限，到点将无法弹出响铃提醒",
                    fontSize = 11.sp,
                    color = EktaSoftRedFg,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(BrandGreenSoft)
                        .liquidPress(pressedScale = 0.95f, haptic = HapticType.CONFIRM, onClick = onRequestNotifyPermission)
                        .padding(horizontal = 9.dp, vertical = 4.dp),
                ) {
                    Text("开启通知", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = BrandAccentText)
                }
            }
        } else if (lead != null && !reminderEnabled) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("二课强提醒已关闭", fontSize = 11.sp, color = fg, modifier = Modifier.weight(1f))
                Box(
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(BrandGreenSoft)
                        .liquidPress(pressedScale = 0.95f, haptic = HapticType.CONFIRM) { onToggleReminder(true) }
                        .padding(horizontal = 9.dp, vertical = 4.dp),
                ) {
                    Text("重新开启", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = BrandAccentText)
                }
            }
        } else if (needsLiveGrant && hasAnyUpcoming) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "未开启实况通知权限，仅以常驻进度通知提醒",
                    fontSize = 11.sp,
                    color = InkMid,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(BrandGreenSoft)
                        .liquidPress(pressedScale = 0.95f, haptic = HapticType.CONFIRM, onClick = onOpenLiveUpdateSettings)
                        .padding(horizontal = 9.dp, vertical = 4.dp),
                ) {
                    Text("开启灵动岛", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = BrandAccentText)
                }
            }
        }
    }
}

// ============================================================ 登录页（独立凭据 + 明确提示）

@Composable
private fun EktaLoginView(
    state: EktaUiState,
    viewModel: EktaViewModel,
) {
    var showPassword by rememberSaveable { mutableStateOf(false) }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(top = 8.dp, bottom = 108.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(EktaSoftAmberBg)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(
                Icons.Outlined.Info,
                contentDescription = null,
                tint = EktaSoftAmberFg,
                modifier = Modifier
                    .padding(top = 1.dp)
                    .size(18.dp),
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("账号体系提醒", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = EktaSoftAmberFg)
                Spacer(Modifier.height(3.dp))
                Text(
                    "第二课堂为独立系统，其账号密码与学工系统、教务系统不同，请勿直接套用学工或统一门户密码，请使用第二课堂专用密码登录。",
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    color = EktaSoftAmberFg,
                )
            }
        }

        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(CardWhite)
                .padding(20.dp),
        ) {
            Text("登录第二课堂", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = InkDark)
            Text(
                "石家庄铁道大学 · 五育学时、活动报名、扫码签到、诚信申诉与奖励申报",
                fontSize = 12.sp,
                color = InkGray,
                modifier = Modifier.padding(top = 4.dp),
            )
            Spacer(Modifier.height(18.dp))

            OutlinedTextField(
                value = state.loginAccount,
                onValueChange = viewModel::setLoginAccount,
                label = { Text("第二课堂账号（学号）") },
                singleLine = true,
                enabled = !state.loginBusy,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number,
                    imeAction = ImeAction.Next,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = state.loginPassword,
                onValueChange = viewModel::setLoginPassword,
                label = { Text("第二课堂密码") },
                singleLine = true,
                enabled = !state.loginBusy,
                visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { viewModel.login() }),
                trailingIcon = {
                    IconButton(onClick = { showPassword = !showPassword }) {
                        Icon(
                            if (showPassword) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                            contentDescription = if (showPassword) "隐藏密码" else "显示密码",
                            tint = InkGray,
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )

            state.loginError?.let { err ->
                Spacer(Modifier.height(10.dp))
                Text(err, fontSize = 12.sp, color = EktaSoftRedFg)
            }

            Spacer(Modifier.height(18.dp))
            Button(
                onClick = viewModel::login,
                enabled = !state.loginBusy && state.loginAccount.isNotBlank() && state.loginPassword.isNotBlank(),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = BrandGreen, contentColor = BrandOnColor),
            ) {
                if (state.loginBusy) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = BrandOnColor)
                    Spacer(Modifier.width(8.dp))
                    Text("登录中…", fontWeight = FontWeight.SemiBold)
                } else {
                    Text("登录", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                }
            }

            Spacer(Modifier.height(12.dp))
            Text(
                "仅与校内第二课堂服务器直连通信，凭据经系统密钥加密后独立保存于本机，与教务和学工账号互不关联。",
                fontSize = 11.sp,
                lineHeight = 16.sp,
                color = InkGray,
            )
        }
    }
}

// ============================================================ 顶部 5 模块分段栏

@Composable
private fun EktaTabBar(
    selected: EktaTab,
    unattendedCount: Int,
    onSelect: (EktaTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(EktaChipIdleBg)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        EktaTab.entries.forEach { tab ->
            val active = tab == selected
            val showCount = tab == EktaTab.MY_ACTIVITIES && unattendedCount > 0
            Row(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (active) CardWhite else Color.Transparent)
                    .liquidPress(
                        pressedScale = 0.96f,
                        haptic = if (active) HapticType.NONE else HapticType.TICK,
                        onClick = { onSelect(tab) },
                    )
                    .padding(vertical = 8.dp, horizontal = 2.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    tab.label,
                    fontSize = 12.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (active) BrandAccentText else InkMid,
                    maxLines = 1,
                )
                if (showCount) {
                    Spacer(Modifier.width(3.dp))
                    Box(
                        Modifier
                            .clip(CircleShape)
                            .background(if (active) BrandGreenSoft else EktaSoftRedBg)
                            .padding(horizontal = 4.dp, vertical = 1.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            if (unattendedCount > 99) "99+" else unattendedCount.toString(),
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (active) BrandAccentText else EktaSoftRedFg,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

// ============================================================ 1) 成绩单与五育学时

@Composable
private fun EktaTranscriptTab(
    state: EktaUiState,
    onRefresh: () -> Unit,
    onOpenMyActivities: () -> Unit,
) {
    val profile = state.profile
    val summary = state.registrationSummary
    val totalMinHours = remember(state.classifies) {
        state.classifies.sumOf { it.minHours }.takeIf { it > 0.0 } ?: 160.0
    }
    val totalHours = profile?.hours ?: state.classifies.sumOf { it.classifyHours }
    val totalScore = profile?.score ?: state.classifies.sumOf { it.classifyScore }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 108.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(CardWhite)
                    .padding(16.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            profile?.name?.takeIf { it.isNotBlank() } ?: "第二课堂成绩单",
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            color = InkDark,
                        )
                        val subtitle = listOfNotNull(
                            profile?.collegeName?.takeIf { it.isNotBlank() },
                            profile?.className?.takeIf { it.isNotBlank() },
                            profile?.code?.takeIf { it.isNotBlank() },
                        ).joinToString(" · ")
                        if (subtitle.isNotBlank()) {
                            Text(
                                subtitle,
                                fontSize = 12.sp,
                                color = InkGray,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                    }
                    EktaActionPill(
                        label = if (state.transcriptLoading) "同步中" else "刷新",
                        loading = state.transcriptLoading,
                        onClick = onRefresh,
                    )
                }

                Spacer(Modifier.height(14.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    MetricBaselineCell(
                        label = "总学时",
                        value = ektaFormatNumber(totalHours),
                        unit = profile?.hourUnit?.ifBlank { "学时" } ?: "学时",
                        modifier = Modifier.weight(1f),
                    )
                    MetricBaselineCell(
                        label = "折算学分",
                        value = "%.2f".format(Locale.US, totalScore),
                        unit = "分",
                        modifier = Modifier.weight(1f),
                    )
                    MetricBaselineCell(
                        label = "诚信分",
                        value = profile?.credit?.let { "%.2f".format(Locale.US, it) } ?: "—",
                        unit = "",
                        modifier = Modifier.weight(1f),
                    )
                }

                Spacer(Modifier.height(12.dp))
                val overallProgress = (totalHours / totalMinHours).toFloat().coerceIn(0f, 1f)
                LinearProgressIndicator(
                    progress = { overallProgress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(CircleShape),
                    color = BrandGreen,
                    trackColor = BrandGreenSoft,
                )
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        "毕业总目标 ${ektaFormatNumber(totalHours)} / ${ektaFormatNumber(totalMinHours)} 学时",
                        fontSize = 11.sp,
                        color = InkGray,
                    )
                    if (state.transcriptFetchedAt > 0L) {
                        Text(
                            "更新于 ${ektaFormatDateTime(state.transcriptFetchedAt)}",
                            fontSize = 11.sp,
                            color = InkGray,
                        )
                    }
                }

                if (summary.unattendedCount > 0 || summary.pendingCount > 0) {
                    Spacer(Modifier.height(10.dp))
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (summary.unattendedCount > 0) EktaSoftAmberBg else EktaChipIdleBg)
                            .liquidPress(pressedScale = 0.985f, haptic = HapticType.TAP, onClick = onOpenMyActivities)
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            Icons.Outlined.EventAvailable,
                            null,
                            tint = if (summary.unattendedCount > 0) EktaSoftAmberFg else BrandAccentText,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(7.dp))
                        val tip = buildString {
                            if (summary.unattendedCount > 0) {
                                append("当前有 ${summary.unattendedCount} 场已报名活动未参加")
                                if (summary.pendingCount > 0) append(" · ${summary.pendingCount} 场待审核")
                            } else {
                                append("有 ${summary.pendingCount} 场报名待审核")
                            }
                        }
                        Text(
                            tip,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (summary.unattendedCount > 0) EktaSoftAmberFg else InkDark,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            "查看 >",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (summary.unattendedCount > 0) EktaSoftAmberFg else BrandAccentText,
                        )
                    }
                }
            }
        }

        state.transcriptError?.let { err ->
            item { EktaErrorBanner(err) }
        }

        if (state.classifies.isEmpty()) {
            item {
                EktaEmptyCard(
                    icon = Icons.Outlined.WorkspacePremium,
                    title = if (state.transcriptLoading) "正在拉取五育学时明细…" else "暂无五育学时数据",
                    subtitle = "点击右上角刷新按钮同步最新成绩单",
                )
            }
        } else {
            items(state.classifies, key = { it.classifyId }) { item ->
                ClassifyHoursCard(item)
            }
        }
    }
}

@Composable
private fun ClassifyHoursCard(item: EktaClassifyHours) {
    var expanded by rememberSaveable(item.classifyId) { mutableStateOf(item.records.isNotEmpty()) }
    val (accent, softBg) = ektaClassifyPalette(item.classifyName)
    val progress = if (item.minHours > 0.0) {
        (item.classifyHours / item.minHours).toFloat().coerceIn(0f, 1f)
    } else 0f

    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(CardWhite)
            .padding(16.dp),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .liquidPress(pressedScale = 0.99f, haptic = HapticType.TAP) { expanded = !expanded },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(softBg),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    item.classifyName.take(1).ifBlank { "育" },
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = accent,
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(item.classifyName, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = InkDark)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "${ektaFormatNumber(item.classifyScore)} / ${ektaFormatNumber(item.minScore)} 学分",
                        fontSize = 11.sp,
                        color = InkGray,
                    )
                }
                Text(
                    "学期最低 ${ektaFormatNumber(item.termMinHours)} 学时 · ${item.records.size} 条记录",
                    fontSize = 11.sp,
                    color = InkGray,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    ektaFormatNumber(item.classifyHours),
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = accent,
                    modifier = Modifier.alignByBaseline(),
                )
                Text(
                    "/${ektaFormatNumber(item.minHours)}",
                    fontSize = 11.sp,
                    color = InkGray,
                    modifier = Modifier.alignByBaseline(),
                )
            }
            Spacer(Modifier.width(4.dp))
            Icon(
                if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                contentDescription = null,
                tint = InkGray,
                modifier = Modifier.size(20.dp),
            )
        }

        Spacer(Modifier.height(10.dp))
        LinearProgressIndicator(
            progress = { progress },
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(CircleShape),
            color = accent,
            trackColor = softBg,
        )

        AnimatedVisibility(visible = expanded) {
            Column(Modifier.padding(top = 12.dp)) {
                if (item.records.isEmpty()) {
                    Text("该分类暂无已获学时记录", fontSize = 12.sp, color = InkGray)
                } else {
                    item.records.forEachIndexed { idx, rec ->
                        if (idx > 0) {
                            HorizontalDivider(
                                color = Hairline,
                                thickness = 0.5.dp,
                                modifier = Modifier.padding(vertical = 8.dp),
                            )
                        }
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    rec.name.ifBlank { "未命名记录" },
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = InkDark,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    listOfNotNull(
                                        rec.sourceLabel,
                                        rec.time.takeIf { it > 0L }?.let(::ektaFormatDate),
                                    ).joinToString(" · "),
                                    fontSize = 11.sp,
                                    color = InkGray,
                                    modifier = Modifier.padding(top = 2.dp),
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(
                                "+${ektaFormatNumber(rec.hours)} 学时",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = accent,
                            )
                        }
                    }
                }
            }
        }
    }
}

// ============================================================ 2) 活动广场与独立「已报名」页

private val ACTIVITY_STATUS_OPTIONS = listOf(
    "5" to "报名中",
    "4,5,6,7" to "全部活动",
    "4" to "报名未开始",
    "6" to "待开始",
    "7" to "进行中",
)

@Composable
private fun EktaMyActivitiesTab(
    state: EktaUiState,
    viewModel: EktaViewModel,
    onLaunchQrScan: () -> Unit,
) {
    val registrations = state.registrations
    val summary = state.registrationSummary
    var keyword by rememberSaveable(registrations.search) { mutableStateOf(registrations.search) }
    val focusManager = LocalFocusManager.current
    fun search(filter: EktaRegistrationFilter = registrations.filter) {
        focusManager.clearFocus()
        viewModel.queryRegistrations(keyword, filter)
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 108.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // 顶部「未参加活动概览」卡：一眼看清当前还剩几场没参加
        item {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(CardWhite)
                    .padding(16.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("当前未参加活动", fontSize = 12.sp, color = InkGray)
                        Spacer(Modifier.height(3.dp))
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(
                                summary.unattendedCount.toString(),
                                fontSize = 28.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (summary.unattendedCount > 0) BrandAccentText else InkDark,
                                modifier = Modifier.alignByBaseline(),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                "场",
                                fontSize = 13.sp,
                                color = InkGray,
                                modifier = Modifier.alignByBaseline(),
                            )
                            if (summary.ongoingCount > 0) {
                                Spacer(Modifier.width(8.dp))
                                EktaTagBadge("${summary.ongoingCount} 场进行中", EktaSoftRedBg, EktaSoftRedFg)
                            }
                        }
                    }
                    EktaActionPill(
                        label = if (registrations.loading && !registrations.appending) "刷新中" else "刷新",
                        loading = registrations.loading && !registrations.appending,
                        onClick = { viewModel.refreshCurrentTab() },
                    )
                }

                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SummaryQuickPill(
                        label = "未参加",
                        count = summary.unattendedCount,
                        selected = registrations.filter == EktaRegistrationFilter.UNATTENDED,
                        accentBg = BrandGreenSoft,
                        accentFg = BrandAccentText,
                        modifier = Modifier.weight(1f),
                    ) { search(EktaRegistrationFilter.UNATTENDED) }
                    SummaryQuickPill(
                        label = "待开始",
                        count = summary.upcomingCount,
                        selected = registrations.filter == EktaRegistrationFilter.UPCOMING,
                        accentBg = EktaSoftGreenBg,
                        accentFg = EktaSoftGreenFg,
                        modifier = Modifier.weight(1f),
                    ) { search(EktaRegistrationFilter.UPCOMING) }
                    SummaryQuickPill(
                        label = "待审核",
                        count = summary.pendingCount,
                        selected = registrations.filter == EktaRegistrationFilter.PENDING,
                        accentBg = EktaSoftAmberBg,
                        accentFg = EktaSoftAmberFg,
                        modifier = Modifier.weight(1f),
                    ) { search(EktaRegistrationFilter.PENDING) }
                }
            }
        }

        // 搜索与状态筛选卡
        item {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(CardWhite)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                EktaCompactSearchBar(
                    value = keyword,
                    placeholder = "搜索已报名的活动",
                    onValueChange = { keyword = it },
                    onSearch = { search() },
                    onClear = {
                        keyword = ""
                        search()
                    },
                )
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    EktaRegistrationFilter.entries.forEach { filter ->
                        FilterChipPill(filter.label, selected = registrations.filter == filter) { search(filter) }
                    }
                }
            }
        }

        if (registrations.loading && !registrations.appending) {
            item { LinearProgressIndicator(Modifier.fillMaxWidth(), color = BrandGreen) }
        }
        if (registrations.error != null && !registrations.appending) {
            item {
                EktaErrorBanner(registrations.error)
                TextButton(onClick = { viewModel.queryRegistrations(registrations.search, registrations.filter) }) {
                    Text("重新查询", color = BrandAccentText)
                }
            }
        }
        if (registrations.items.isEmpty()) {
            if (!registrations.loading && registrations.error == null) {
                item {
                    val isUnattended = registrations.filter == EktaRegistrationFilter.UNATTENDED && registrations.search.isBlank()
                    val filtered = registrations.filter != EktaRegistrationFilter.ALL || registrations.search.isNotBlank()
                    EktaEmptyCard(
                        icon = if (isUnattended) Icons.Outlined.CheckCircleOutline else Icons.Outlined.EventBusy,
                        title = when {
                            isUnattended -> "当前没有未参加的活动"
                            filtered -> "没有符合条件的报名记录"
                            else -> "暂无报名记录"
                        },
                        subtitle = when {
                            isUnattended -> "已报名的活动都已结束；可切到「已结束」看历史或去「找活动」报名"
                            filtered -> "试试其他关键词或切换到「全部」"
                            else -> "在「找活动」报名后，就可以在这里查看进度与签到"
                        },
                    )
                }
            }
            return@LazyColumn
        }

        item {
            val header = if (registrations.filter == EktaRegistrationFilter.UNATTENDED) {
                "当前 ${registrations.total} 场未参加 · 记得按时签到签退防违约"
            } else {
                "共 ${registrations.total} 条「${registrations.filter.label}」记录"
            }
            Text(
                header,
                fontSize = 11.sp,
                color = InkGray,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
        items(registrations.items, key = { it.id }) { record ->
            val activity = record.toActivityItem()
            ActivityItemCard(
                item = activity,
                registration = record,
                onQuickScan = if (record.isUnattended) onLaunchQrScan else null,
            ) { viewModel.openActivityDetail(activity) }
        }
        if (registrations.nextPage != null && (registrations.appending || !registrations.loading)) {
            item {
                val retry = registrations.appending && registrations.error != null
                if (retry) EktaErrorBanner(registrations.error)
                EktaLoadMoreRow(
                    loading = registrations.loading,
                    loaded = registrations.items.size,
                    total = registrations.total,
                    customLabel = if (retry) "重试加载更多" else null,
                    onClick = viewModel::loadMoreRegistrations,
                )
            }
        }
    }
}

@Composable
private fun SummaryQuickPill(
    label: String,
    count: Int,
    selected: Boolean,
    accentBg: Color,
    accentFg: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Row(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) accentBg else EktaChipIdleBg)
            .then(
                if (selected) Modifier.border(1.dp, accentFg.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
                else Modifier
            )
            .liquidPress(pressedScale = 0.96f, haptic = HapticType.TICK, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) accentFg else InkMid,
            maxLines = 1,
        )
        Spacer(Modifier.width(4.dp))
        Text(
            count.toString(),
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            color = if (selected || count > 0) accentFg else InkGray,
            maxLines = 1,
        )
    }
}

@Composable
private fun EktaExploreList(
    state: EktaUiState,
    viewModel: EktaViewModel,
) {
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 108.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(CardWhite)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                EktaCompactSearchBar(
                    value = state.activitySearch,
                    placeholder = "搜索活动名称或关键词",
                    onValueChange = viewModel::setActivitySearch,
                    onSearch = viewModel::searchActivities,
                    onClear = {
                        viewModel.setActivitySearch("")
                        viewModel.searchActivities()
                    },
                )

                // 「仅看我能报」突出开关 + 状态筛选
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (state.onlyEnrollable) EktaSoftGreenBg else EktaChipIdleBg)
                            .border(
                                1.dp,
                                if (state.onlyEnrollable) EktaSoftGreenFg.copy(alpha = 0.45f) else Color.Transparent,
                                RoundedCornerShape(10.dp),
                            )
                            .liquidPress(pressedScale = 0.95f, haptic = HapticType.CONFIRM, onClick = viewModel::toggleOnlyEnrollable)
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            if (state.onlyEnrollable) Icons.Outlined.CheckCircle else Icons.Outlined.FilterAlt,
                            null,
                            tint = if (state.onlyEnrollable) EktaSoftGreenFg else InkMid,
                            modifier = Modifier.size(14.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            "仅看我能报",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (state.onlyEnrollable) EktaSoftGreenFg else InkMid,
                        )
                    }
                    ACTIVITY_STATUS_OPTIONS.forEach { (code, label) ->
                        FilterChipPill(
                            label = label,
                            selected = state.activityStatusFilter == code,
                            onClick = { viewModel.selectActivityStatus(code) },
                        )
                    }
                }

                // 五育分类筛选
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    state.classifyOptions.forEach { opt ->
                        FilterChipPill(
                            label = opt.name,
                            selected = state.activityClassifyId == opt.id,
                            onClick = { viewModel.selectActivityClassify(opt.id) },
                        )
                    }
                }

                // 排序方式
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("排序", fontSize = 11.sp, color = InkGray)
                    state.sortOptions.forEach { opt ->
                        FilterChipPill(
                            label = opt.name,
                            selected = state.activitySortType == opt.id,
                            onClick = { viewModel.selectActivitySort(opt.id) },
                        )
                    }
                }
            }
        }

        state.activitiesError?.let { err ->
            item { EktaErrorBanner(err) }
        }

        if (state.activitiesLoading && state.activities.isEmpty()) {
            item {
                EktaEmptyCard(
                    icon = Icons.Outlined.EventAvailable,
                    title = if (state.onlyEnrollable) "正在筛选你可以报名的活动…" else "正在加载活动列表…",
                    subtitle = "正在从第二课堂服务器拉取数据",
                )
            }
        } else if (state.activities.isEmpty()) {
            item {
                EktaEmptyCard(
                    icon = Icons.Outlined.EventBusy,
                    title = if (state.onlyEnrollable) "当前筛选下暂无你可报名的活动" else "暂无符合条件的活动",
                    subtitle = if (state.onlyEnrollable) "可点击「加载更多」继续翻页扫描，或关闭「仅看我能报」查看全部" else "可切换状态、五育分类或清空搜索词重试",
                )
            }
        } else {
            item {
                val summary = if (state.onlyEnrollable) {
                    "已筛出 ${state.activities.size} 场可报活动（已自动剔除外班未设限活动）"
                } else {
                    "共 ${state.activityTotal} 场活动 · 点击查看详情并报名"
                }
                Text(summary, fontSize = 11.sp, color = InkGray, modifier = Modifier.padding(horizontal = 4.dp))
            }
            items(state.activities, key = { it.id }) { act ->
                ActivityItemCard(item = act, onClick = { viewModel.openActivityDetail(act) })
            }
        }

        if (state.activityHasMorePages && !state.activitiesLoading) {
            item {
                EktaLoadMoreRow(
                    loading = state.activitiesLoadingMore,
                    loaded = state.activities.size,
                    total = if (state.onlyEnrollable) state.activities.size else state.activityTotal,
                    customLabel = if (state.onlyEnrollable) "继续向后扫描可报名活动" else null,
                    onClick = viewModel::loadMoreActivities,
                )
            }
        }
    }
}

@Composable
private fun ActivityItemCard(
    item: EktaActivityItem,
    registration: EktaMyActivity? = null,
    onQuickScan: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val (clsFg, clsBg) = ektaClassifyPalette(item.classifyName)
    val (stBg, stFg) = when (item.activityStatus) {
        5 -> EktaSoftGreenBg to EktaSoftGreenFg
        4, 6 -> EktaSoftAmberBg to EktaSoftAmberFg
        7 -> BrandGreenSoft to BrandAccentText
        else -> EktaChipIdleBg to InkGray
    }
    val now = System.currentTimeMillis()
    val countdownBadge: Pair<String, Boolean>? = remember(registration, now) {
        if (registration == null || !registration.isUnattended) null
        else when {
            registration.startTime > 0L && registration.startTime <= now && registration.endTime > now ->
                "进行中 · 距结束 ${ektaFormatDuration(registration.endTime - now)}" to true
            registration.startTime > now ->
                "${ektaFormatDuration(registration.startTime - now)}后开始" to false
            else -> null
        }
    }

    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(CardWhite)
            .liquidPress(pressedScale = 0.985f, pressedAlpha = 0.93f, haptic = HapticType.TAP, onClick = onClick)
            .padding(15.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (item.classifyName.isNotBlank()) {
                EktaTagBadge(item.classifyName, clsBg, clsFg)
                Spacer(Modifier.width(6.dp))
            }
            EktaTagBadge(item.statusLabel, stBg, stFg)
            if (item.canEnrollNow) {
                Spacer(Modifier.width(6.dp))
                EktaTagBadge("我能报", EktaSoftGreenBg, EktaSoftGreenFg)
            }
            Spacer(Modifier.weight(1f))
            val granted = when (registration?.status) {
                11 -> 0.0
                12 -> registration.grantHours
                else -> null
            }
            Text(
                when {
                    granted != null -> "已获 ${ektaFormatNumber(granted)} 学时"
                    registration != null -> "${ektaFormatNumber(item.hours)} 学时"
                    else -> "+${ektaFormatNumber(item.hours)} 学时"
                },
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = BrandAccentText,
            )
        }

        Spacer(Modifier.height(8.dp))
        Text(
            item.name,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            color = InkDark,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )

        countdownBadge?.let { (text, isLive) ->
            Spacer(Modifier.height(6.dp))
            EktaTagBadge(
                label = text,
                bg = if (isLive) EktaSoftRedBg else EktaSoftAmberBg,
                fg = if (isLive) EktaSoftRedFg else EktaSoftAmberFg,
            )
        }

        Spacer(Modifier.height(8.dp))
        val timeText = ektaFormatRange(item.startTime, item.endTime)
        if (timeText.isNotBlank()) MetaIconLine(Icons.Outlined.Schedule, timeText)
        if (item.address.isNotBlank()) MetaIconLine(Icons.Outlined.LocationOn, item.address)
        Row(
            Modifier
                .fillMaxWidth()
                .padding(top = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                item.organizationName.ifBlank { "校内组织" },
                fontSize = 11.sp,
                color = InkGray,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (registration != null) {
                Spacer(Modifier.width(8.dp))
                EktaRegistrationBadge(registration.registrationStatus, registration.applyStatusLabel)
                if (onQuickScan != null) {
                    Spacer(Modifier.width(6.dp))
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(7.dp))
                            .background(BrandGreenSoft)
                            .liquidPress(pressedScale = 0.94f, haptic = HapticType.CONFIRM, onClick = onQuickScan)
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    ) {
                        Text("扫码签到", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = BrandAccentText)
                    }
                }
            } else if (item.peopleLimit > 0) {
                Spacer(Modifier.width(8.dp))
                Text(
                    "已报 ${item.enrollCount}/${item.peopleLimit}",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (item.enrollCount >= item.peopleLimit) EktaSoftRedFg else InkMid,
                )
            }
        }
    }
}

// ============================================================ 3) 诚信分与违约申诉

private val CREDIT_RECORD_TYPES = listOf(
    3 to "违约扣分",
    2 to "守信记录",
    1 to "待履约",
)

@Composable
private fun EktaCreditTab(
    state: EktaUiState,
    viewModel: EktaViewModel,
) {
    val summary = state.creditSummary

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 108.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(CardWhite)
                    .padding(16.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("当前诚信值", fontSize = 12.sp, color = InkGray)
                        Spacer(Modifier.height(4.dp))
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(
                                summary?.let { "%.2f".format(Locale.US, it.credit) }
                                    ?: state.profile?.let { "%.2f".format(Locale.US, it.credit) }
                                    ?: "—",
                                fontSize = 30.sp,
                                fontWeight = FontWeight.Bold,
                                color = InkDark,
                                modifier = Modifier.alignByBaseline(),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("分", fontSize = 13.sp, color = InkGray, modifier = Modifier.alignByBaseline())
                            if (summary != null) {
                                Spacer(Modifier.width(10.dp))
                                EktaTagBadge(
                                    label = summary.currentGrade,
                                    bg = if (summary.credit >= 80.0) EktaSoftGreenBg else EktaSoftAmberBg,
                                    fg = if (summary.credit >= 80.0) EktaSoftGreenFg else EktaSoftAmberFg,
                                )
                            }
                        }
                    }
                    EktaActionPill(
                        label = if (state.creditLoading) "刷新中" else "刷新",
                        loading = state.creditLoading,
                        onClick = viewModel::refreshCreditAll,
                    )
                }

                Spacer(Modifier.height(10.dp))
                val ruleText = buildString {
                    val threshold = summary?.blacklistThreshold ?: 5
                    val days = summary?.blacklistDays ?: 10
                    append("违约满 $threshold 次将限制报名 $days 天")
                    if (summary?.blacklistActive == true) append(" · 当前处于黑名单")
                    val updated = summary?.faithUpdateTime?.takeIf { it > 0L }
                    if (updated != null) append(" · 更新于 ${ektaFormatDate(updated)}")
                }
                Text(ruleText, fontSize = 11.sp, color = if (summary?.blacklistActive == true) EktaSoftRedFg else InkGray)

                // 防违约强提醒开关行
                Spacer(Modifier.height(10.dp))
                HorizontalDivider(color = Hairline, thickness = 0.5.dp)
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("签到 / 签退防违约强提醒", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = InkDark)
                        Text(
                            "开前 15 分、开始与结前 10 分响铃震动并同步灵动岛进度（当前已排 ${viewModel.upcomingReminderCount()} 个节点）",
                            fontSize = 11.sp,
                            color = InkGray,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                    Switch(
                        checked = state.reminderEnabled,
                        onCheckedChange = viewModel::setReminderEnabled,
                    )
                }
                if (state.ignoredReminderIds.isNotEmpty()) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "已手动忽略 ${state.ignoredReminderIds.size} 场活动的防违约提醒",
                            fontSize = 11.sp,
                            color = InkGray,
                            modifier = Modifier.weight(1f),
                        )
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(EktaChipIdleBg)
                                .liquidPress(pressedScale = 0.95f, haptic = HapticType.TAP, onClick = viewModel::restoreIgnoredReminders)
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            Text("全部恢复", fontSize = 11.sp, fontWeight = FontWeight.Medium, color = BrandAccentText)
                        }
                    }
                }

                if (summary != null && summary.tiers.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        summary.tiers.forEach { tier ->
                            val isCurrent = tier.grade == summary.currentGrade
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (isCurrent) BrandGreenSoft else EktaChipIdleBg)
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                            ) {
                                Text(
                                    "${tier.grade} ${tier.minScore}-${tier.maxScore}",
                                    fontSize = 11.sp,
                                    fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (isCurrent) BrandAccentText else InkGray,
                                )
                            }
                        }
                    }
                }
            }
        }

        state.appealFeedback?.takeIf { state.appealTarget == null }?.let { msg ->
            item {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (state.appealFeedbackIsError) EktaSoftRedBg else EktaSoftGreenBg)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        msg,
                        fontSize = 12.sp,
                        color = if (state.appealFeedbackIsError) EktaSoftRedFg else EktaSoftGreenFg,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = viewModel::clearAppealFeedback) { Text("知道了", fontSize = 12.sp, color = InkMid) }
                }
            }
        }

        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CREDIT_RECORD_TYPES.forEach { (type, label) ->
                    FilterChipPill(
                        label = label,
                        selected = state.creditRecordType == type,
                        onClick = { viewModel.selectCreditRecordType(type) },
                    )
                }
            }
        }

        state.creditError?.let { err ->
            item { EktaErrorBanner(err) }
        }

        if (state.creditLoading && state.creditRecords.isEmpty()) {
            item { EktaEmptyCard(Icons.Outlined.VerifiedUser, "正在加载诚信记录…", "正在拉取违约与守信明细") }
        } else if (state.creditRecords.isEmpty()) {
            item {
                EktaEmptyCard(
                    icon = Icons.Outlined.CheckCircleOutline,
                    title = when (state.creditRecordType) {
                        3 -> "暂无违约扣分记录"
                        2 -> "暂无守信记录"
                        else -> "暂无待履约活动"
                    },
                    subtitle = "保持按时签到签退可维持高诚信分",
                )
            }
        } else {
            items(
                state.creditRecords,
                key = { "${state.creditRecordType}-${it.relationId}-${it.ctime}-${it.startTime}" },
            ) { rec ->
                CreditRecordCard(
                    record = rec,
                    isViolationTab = state.creditRecordType == 3,
                    onAppeal = { viewModel.openAppealDialog(rec) },
                )
            }
            if (state.creditRecords.size < state.creditTotal) {
                item {
                    EktaLoadMoreRow(
                        loading = state.creditLoadingMore,
                        loaded = state.creditRecords.size,
                        total = state.creditTotal,
                        onClick = viewModel::loadMoreCreditRecords,
                    )
                }
            }
        }
    }
}

@Composable
private fun CreditRecordCard(
    record: EktaCreditRecord,
    isViolationTab: Boolean,
    onAppeal: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(CardWhite)
            .padding(15.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (record.classifyName.isNotBlank()) {
                val (fg, bg) = ektaClassifyPalette(record.classifyName)
                EktaTagBadge(record.classifyName, bg, fg)
                Spacer(Modifier.width(6.dp))
            }
            record.appealStatusLabel?.let { label ->
                val (bg, fg) = when (record.appealStatus) {
                    1 -> EktaSoftAmberBg to EktaSoftAmberFg
                    2 -> EktaSoftGreenBg to EktaSoftGreenFg
                    else -> EktaSoftRedBg to EktaSoftRedFg
                }
                EktaTagBadge(label, bg, fg)
            }
            Spacer(Modifier.weight(1f))
            if (isViolationTab && record.amount > 0.0) {
                Text("-${ektaFormatNumber(record.amount)}", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = EktaSoftRedFg)
            } else if (!isViolationTab && record.operator == "+") {
                Text("守信", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = EktaSoftGreenFg)
            }
        }

        Spacer(Modifier.height(8.dp))
        Text(record.relationName.ifBlank { "活动 #${record.relationId}" }, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = InkDark)

        val timeInfo = ektaFormatRange(record.startTime, record.endTime).ifBlank {
            record.ctime.takeIf { it > 0L }?.let(::ektaFormatDateTime).orEmpty()
        }
        if (timeInfo.isNotBlank()) {
            Spacer(Modifier.height(5.dp))
            MetaIconLine(Icons.Outlined.Schedule, timeInfo)
        }
        if (record.comment.isNotBlank()) {
            Text(record.comment, fontSize = 12.sp, color = InkMid, modifier = Modifier.padding(top = 4.dp))
        }

        if (isViolationTab && record.canAppeal) {
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(BrandGreenSoft)
                        .liquidPress(pressedScale = 0.95f, haptic = HapticType.CONFIRM, onClick = onAppeal)
                        .padding(horizontal = 14.dp, vertical = 7.dp),
                ) {
                    Text(
                        if (record.appealStatus == 3) "重新申诉" else "去申诉",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = BrandAccentText,
                    )
                }
            }
        }
    }
}

// ============================================================ 4) 奖励申报记录 & 在线申报

private val REWARD_STATUS_OPTIONS = listOf(
    "0,1,2,3" to "全部",
    "2" to "已通过",
    "1" to "待审核",
    "3" to "被驳回",
    "0" to "已撤销",
)

@Composable
private fun EktaRewardsTab(
    state: EktaUiState,
    viewModel: EktaViewModel,
) {
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 2.dp, bottom = 108.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            EktaSubTabBar(
                tabs = EktaRewardSubTab.entries,
                selected = state.rewardSubTab,
                label = { it.label },
                icon = { if (it == EktaRewardSubTab.MY_RECORDS) Icons.Outlined.History else Icons.Outlined.AddTask },
                onSelect = viewModel::selectRewardSubTab,
            )
        }

        if (state.rewardSubTab == EktaRewardSubTab.MY_RECORDS) {
            item {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    REWARD_STATUS_OPTIONS.forEach { (code, label) ->
                        FilterChipPill(
                            label = label,
                            selected = state.rewardStatusFilter == code,
                            onClick = { viewModel.selectRewardStatus(code) },
                        )
                    }
                }
            }

            state.rewardsError?.let { err -> item { EktaErrorBanner(err) } }

            if (state.rewardsLoading && state.rewards.isEmpty()) {
                item { EktaEmptyCard(Icons.Outlined.EmojiEvents, "正在加载奖励申报记录…", "正在拉取个人项目申报明细") }
            } else if (state.rewards.isEmpty()) {
                item { EktaEmptyCard(Icons.Outlined.EmojiEvents, "暂无奖励申报记录", "可切换到「在线申报」提交新的竞赛或荣誉认证") }
            } else {
                item {
                    Text("共 ${state.rewardTotal} 条申报记录", fontSize = 11.sp, color = InkGray, modifier = Modifier.padding(horizontal = 2.dp))
                }
                items(state.rewards, key = { it.id }) { rec -> RewardRecordCard(rec) }
                if (state.rewards.size < state.rewardTotal) {
                    item {
                        EktaLoadMoreRow(
                            loading = state.rewardsLoadingMore,
                            loaded = state.rewards.size,
                            total = state.rewardTotal,
                            onClick = viewModel::loadMoreRewards,
                        )
                    }
                }
            }
        } else {
            // 在线申报：紧凑搜索与五育筛选条
            item {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(CardWhite)
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    EktaCompactSearchBar(
                        value = state.projectSearch,
                        placeholder = "搜索奖励项目（竞赛 / 志愿 / 证书）",
                        onValueChange = viewModel::setProjectSearch,
                        onSearch = viewModel::searchDeclarableProjects,
                        onClear = {
                            viewModel.setProjectSearch("")
                            viewModel.searchDeclarableProjects()
                        },
                    )
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        state.classifyOptions.forEach { opt ->
                            FilterChipPill(
                                label = opt.name,
                                selected = state.projectClassifyId == opt.id,
                                onClick = { viewModel.selectProjectClassify(opt.id) },
                            )
                        }
                    }
                }
            }

            state.projectsError?.let { err -> item { EktaErrorBanner(err) } }

            if (state.projectsLoading && state.projects.isEmpty()) {
                item { EktaEmptyCard(Icons.Outlined.AddTask, "正在加载可申报项目…", "拉取学校开放的奖励申报目录") }
            } else if (state.projects.isEmpty()) {
                item { EktaEmptyCard(Icons.Outlined.AddTask, "暂无匹配的可申报项目", "尝试切换五育分类或清空搜索词") }
            } else {
                item {
                    Text(
                        "共 ${state.projectTotal} 项可申报 · 点击进入申报表单",
                        fontSize = 11.sp,
                        color = InkGray,
                        modifier = Modifier.padding(horizontal = 2.dp),
                    )
                }
                items(state.projects, key = { it.id }) { proj ->
                    DeclarableProjectCard(proj = proj, onClick = { viewModel.openApplySheet(proj) })
                }
                if (state.projects.size < state.projectTotal) {
                    item {
                        EktaLoadMoreRow(
                            loading = state.projectsLoadingMore,
                            loaded = state.projects.size,
                            total = state.projectTotal,
                            onClick = viewModel::loadMoreDeclarableProjects,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DeclarableProjectCard(
    proj: EktaDeclarableProject,
    onClick: () -> Unit,
) {
    val (clsFg, clsBg) = ektaClassifyPalette(proj.classifyName)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(CardWhite)
            .liquidPress(pressedScale = 0.985f, pressedAlpha = 0.93f, haptic = HapticType.TAP, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            proj.name,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            fontWeight = FontWeight.SemiBold,
            color = InkDark,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (proj.classifyName.isNotBlank()) EktaTagBadge(proj.classifyName, clsBg, clsFg)
                if (proj.limitTypeName.isNotBlank()) EktaTagBadge(proj.limitTypeName, EktaChipIdleBg, InkMid)
                Text(
                    "${proj.optionsCount} 档 · ${proj.applyMembers} 人报",
                    fontSize = 11.sp,
                    color = InkGray,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(BrandGreenSoft)
                    .padding(horizontal = 10.dp, vertical = 5.dp),
            ) {
                Text("去申报", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = BrandAccentText, maxLines = 1)
            }
        }
    }
}

@Composable
private fun RewardRecordCard(rec: EktaRewardRecord) {
    val (clsFg, clsBg) = ektaClassifyPalette(rec.classifyName)
    val (stBg, stFg) = when (rec.status) {
        2 -> EktaSoftGreenBg to EktaSoftGreenFg
        1 -> EktaSoftAmberBg to EktaSoftAmberFg
        3 -> EktaSoftRedBg to EktaSoftRedFg
        else -> EktaChipIdleBg to InkGray
    }
    val displayHours = if (rec.status == 2 && rec.hours > 0.0) rec.hours else rec.optionHours

    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(CardWhite)
            .padding(15.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (rec.classifyName.isNotBlank()) {
                EktaTagBadge(rec.classifyName, clsBg, clsFg)
                Spacer(Modifier.width(6.dp))
            }
            EktaTagBadge(rec.statusLabel, stBg, stFg)
            if (rec.limitTypeName.isNotBlank()) {
                Spacer(Modifier.width(6.dp))
                EktaTagBadge(rec.limitTypeName, EktaChipIdleBg, InkMid)
            }
            Spacer(Modifier.weight(1f))
            if (displayHours > 0.0) {
                Text(
                    "+${ektaFormatNumber(displayHours)} 学时",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (rec.status == 2) EktaSoftGreenFg else InkGray,
                )
            }
        }

        Spacer(Modifier.height(8.dp))
        Text(rec.projectName.ifBlank { "奖励项目 #${rec.id}" }, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = InkDark)
        if (rec.optionName.isNotBlank()) {
            Text("奖项等级：${rec.optionName}", fontSize = 12.sp, color = InkMid, modifier = Modifier.padding(top = 4.dp))
        }
        val dateText = listOfNotNull(
            rec.startTime.takeIf { it > 0L }?.let { "获奖日期 ${ektaFormatDate(it)}" },
            rec.ltime.takeIf { it > 0L }?.let { "审核更新 ${ektaFormatDate(it)}" },
        ).joinToString(" · ")
        if (dateText.isNotBlank()) {
            Text(dateText, fontSize = 11.sp, color = InkGray, modifier = Modifier.padding(top = 5.dp))
        }
        if (rec.remark.isNotBlank()) {
            Text("备注：${rec.remark}", fontSize = 12.sp, color = InkMid, modifier = Modifier.padding(top = 4.dp))
        }
    }
}

// ============================================================ 公共基础组件与格式化

@Composable
private fun <T> EktaSubTabBar(
    tabs: List<T>,
    selected: T,
    label: (T) -> String,
    icon: (T) -> ImageVector,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(EktaChipIdleBg)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        tabs.forEach { sub ->
            val active = selected == sub
            Row(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(9.dp))
                    .background(if (active) CardWhite else Color.Transparent)
                    .liquidPress(
                        pressedScale = 0.97f,
                        haptic = if (active) HapticType.NONE else HapticType.TICK,
                    ) { onSelect(sub) }
                    .padding(vertical = 7.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    icon(sub),
                    null,
                    tint = if (active) BrandAccentText else InkGray,
                    modifier = Modifier.size(15.dp),
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    label(sub),
                    fontSize = 13.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (active) BrandAccentText else InkMid,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun EktaCompactSearchBar(
    value: String,
    placeholder: String,
    onValueChange: (String) -> Unit,
    onSearch: () -> Unit,
    onClear: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(40.dp)
            .clip(RoundedCornerShape(11.dp))
            .background(EktaChipIdleBg)
            .padding(start = 11.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.Search, null, tint = InkGray, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(7.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) {
                Text(
                    placeholder,
                    fontSize = 13.sp,
                    color = InkGray,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = TextStyle(color = InkDark, fontSize = 13.sp),
                cursorBrush = SolidColor(BrandGreen),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSearch() }),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (value.isNotEmpty()) {
            IconButton(onClick = onClear, modifier = Modifier.size(28.dp)) {
                Icon(Icons.Outlined.Close, "清空", tint = InkGray, modifier = Modifier.size(15.dp))
            }
        }
        Box(
            Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(BrandGreenSoft)
                .liquidPress(pressedScale = 0.94f, haptic = HapticType.TAP, onClick = onSearch)
                .padding(horizontal = 10.dp, vertical = 5.dp),
        ) {
            Text("搜索", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = BrandAccentText, maxLines = 1)
        }
    }
}

@Composable
private fun MetricBaselineCell(
    label: String,
    value: String,
    unit: String,
    modifier: Modifier = Modifier,
) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                value,
                fontSize = 21.sp,
                fontWeight = FontWeight.Bold,
                color = InkDark,
                modifier = Modifier.alignByBaseline(),
            )
            if (unit.isNotBlank()) {
                Spacer(Modifier.width(2.dp))
                Text(unit, fontSize = 11.sp, color = InkGray, modifier = Modifier.alignByBaseline())
            }
        }
        Spacer(Modifier.height(3.dp))
        Text(label, fontSize = 11.sp, color = InkGray)
    }
}

@Composable
internal fun EktaActionPill(
    label: String,
    loading: Boolean,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(BrandGreenSoft)
            .liquidPress(enabled = !loading, pressedScale = 0.94f, haptic = HapticType.CONFIRM, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (loading) {
            CircularProgressIndicator(Modifier.size(13.dp), strokeWidth = 1.8.dp, color = BrandAccentText)
        } else {
            Icon(Icons.Outlined.Refresh, null, tint = BrandAccentText, modifier = Modifier.size(14.dp))
        }
        Spacer(Modifier.width(4.dp))
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = BrandAccentText)
    }
}

@Composable
private fun FilterChipPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) BrandGreenSoft else EktaChipIdleBg)
            .then(
                if (selected) Modifier.border(1.dp, BrandAccentText.copy(alpha = 0.25f), RoundedCornerShape(10.dp))
                else Modifier
            )
            .liquidPress(pressedScale = 0.95f, haptic = HapticType.TICK, onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 6.dp),
    ) {
        Text(
            label,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) BrandAccentText else InkMid,
        )
    }
}

@Composable
internal fun EktaRegistrationBadge(status: EktaRegistrationStatus?, label: String) {
    val (bg, fg) = when (status) {
        EktaRegistrationStatus.PENDING, EktaRegistrationStatus.CANCEL_PENDING -> EktaSoftAmberBg to EktaSoftAmberFg
        EktaRegistrationStatus.REJECTED, EktaRegistrationStatus.CANCEL_REJECTED -> EktaSoftRedBg to EktaSoftRedFg
        EktaRegistrationStatus.APPROVED -> EktaSoftGreenBg to EktaSoftGreenFg
        EktaRegistrationStatus.CANCELLED, null -> EktaChipIdleBg to InkGray
    }
    EktaTagBadge(label, bg, fg)
}

@Composable
internal fun EktaTagBadge(label: String, bg: Color, fg: Color) {
    Box(
        Modifier
            .clip(RoundedCornerShape(7.dp))
            .background(bg)
            .padding(horizontal = 7.dp, vertical = 3.dp),
    ) {
        Text(label, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = fg)
    }
}

@Composable
private fun MetaIconLine(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String) {
    Row(Modifier.padding(top = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = InkGray, modifier = Modifier.size(13.dp))
        Spacer(Modifier.width(5.dp))
        Text(text, fontSize = 12.sp, color = InkMid, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun EktaDetailRow(label: String, value: String) {
    if (value.isBlank()) return
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
    ) {
        Text(label, fontSize = 13.sp, color = InkGray, modifier = Modifier.widthIn(min = 76.dp))
        Spacer(Modifier.width(12.dp))
        Text(value, fontSize = 13.sp, color = InkDark, modifier = Modifier.weight(1f))
    }
}

@Composable
internal fun EktaLoadMoreRow(
    loading: Boolean,
    loaded: Int,
    total: Int,
    customLabel: String? = null,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(CardWhite)
            .liquidPress(enabled = !loading, pressedScale = 0.98f, haptic = HapticType.TAP, onClick = onClick)
            .padding(vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (loading) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = BrandGreen)
        } else {
            Text(
                customLabel ?: "加载更多（已显示 $loaded / $total）",
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = BrandAccentText,
            )
        }
    }
}

@Composable
internal fun EktaErrorBanner(message: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(EktaSoftRedBg)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(message, fontSize = 12.sp, color = EktaSoftRedFg, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun EktaEmptyCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(CardWhite)
            .padding(vertical = 36.dp, horizontal = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, tint = InkGray, modifier = Modifier.size(34.dp))
        Spacer(Modifier.height(10.dp))
        Text(title, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = InkDark)
        Spacer(Modifier.height(4.dp))
        Text(subtitle, fontSize = 12.sp, color = InkGray)
    }
}

internal fun ektaClassifyPalette(name: String): Pair<Color, Color> = when {
    "德" in name -> (if (IsDark) Color(0xFFF29A94) else Color(0xFFC93B3B)) to (if (IsDark) Color(0xFF3A1F21) else Color(0xFFFDECEC))
    "智" in name -> (if (IsDark) Color(0xFF8BB8FF) else Color(0xFF1D5BC6)) to (if (IsDark) Color(0xFF172C4D) else Color(0xFFE7F0FF))
    "体" in name -> (if (IsDark) Color(0xFF7FDCA8) else Color(0xFF178F64)) to (if (IsDark) Color(0xFF163428) else Color(0xFFE4F7EF))
    "美" in name -> (if (IsDark) Color(0xFFD5A6FF) else Color(0xFF7B3EC9)) to (if (IsDark) Color(0xFF2E1E42) else Color(0xFFF3EBFF))
    "劳" in name -> (if (IsDark) Color(0xFFFFC96B) else Color(0xFFB77416)) to (if (IsDark) Color(0xFF3A2D14) else Color(0xFFFEF3E0))
    else -> BrandAccentText to BrandGreenSoft
}

internal fun ektaFormatNumber(v: Double): String {
    val s = "%.2f".format(Locale.US, v)
    return s.trimEnd('0').trimEnd('.')
}

internal fun ektaFormatDate(ms: Long): String =
    SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(Date(ms))

internal fun ektaFormatDateTime(ms: Long): String =
    SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date(ms))

internal fun ektaFormatDuration(diffMs: Long): String {
    val totalMin = (diffMs / 60_000L).coerceAtLeast(1L)
    val days = totalMin / (24 * 60)
    val hours = (totalMin % (24 * 60)) / 60
    val mins = totalMin % 60
    return when {
        days > 0 -> if (hours > 0) "${days}天${hours}小时" else "${days}天"
        hours > 0 -> if (mins > 0) "${hours}小时${mins}分钟" else "${hours}小时"
        else -> "${mins}分钟"
    }
}

internal fun ektaFormatRange(startMs: Long, endMs: Long): String {
    if (startMs <= 0L && endMs <= 0L) return ""
    if (startMs > 0L && endMs <= 0L) return ektaFormatDateTime(startMs)
    if (startMs <= 0L) return ektaFormatDateTime(endMs)
    val sDay = ektaFormatDate(startMs)
    val eDay = ektaFormatDate(endMs)
    return if (sDay == eDay) {
        "${ektaFormatDateTime(startMs)}–${SimpleDateFormat("HH:mm", Locale.CHINA).format(Date(endMs))}"
    } else {
        "${ektaFormatDateTime(startMs)} 至 ${ektaFormatDateTime(endMs)}"
    }
}
