package top.kiespro.stdu.ui.gym

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.kiespro.stdu.data.gym.GymBookingLogic
import top.kiespro.stdu.data.gym.GymNotification
import top.kiespro.stdu.data.gym.GymOpeningRules
import top.kiespro.stdu.data.gym.GymReservation
import top.kiespro.stdu.data.gym.GymReservationTab
import top.kiespro.stdu.data.gym.GymSportType
import top.kiespro.stdu.ui.adaptive.AdaptiveCenteredContainer
import top.kiespro.stdu.ui.adaptive.AdaptivePair
import top.kiespro.stdu.ui.glass.HapticType
import top.kiespro.stdu.ui.glass.liquidPress
import top.kiespro.stdu.ui.theme.BrandAccentText
import top.kiespro.stdu.ui.theme.BrandGreen
import top.kiespro.stdu.ui.theme.BrandGreenSoft
import top.kiespro.stdu.ui.theme.CardWhite
import top.kiespro.stdu.ui.theme.Hairline
import top.kiespro.stdu.ui.theme.InkDark
import top.kiespro.stdu.ui.theme.InkGray
import top.kiespro.stdu.ui.theme.InkMid
import top.kiespro.stdu.ui.theme.IsDark
import top.kiespro.stdu.ui.theme.SheetColor

@Composable
internal fun GymMyReservationsBody(
    state: GymUiState,
    onSelectTab: (GymReservationTab) -> Unit,
    onRefresh: () -> Unit,
    onOpenDetail: (Int) -> Unit,
    onCancelReservation: (GymReservation) -> Unit,
    onPreviewLocation: (GymSportType, Int) -> Unit,
    onOpenVerify: () -> Unit,
) {
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    var pendingCancel by remember { mutableStateOf<GymReservation?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        AdaptiveCenteredContainer(maxWidth = 680.dp) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .padding(bottom = navBarBottom + 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // 四状态分段筛选
                val trackBg = if (IsDark) Color(0xFF1C1D22) else Color(0xFFEBEDF2)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(trackBg)
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    GymReservationTab.entries.forEach { tab ->
                        val active = tab == state.myTab
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(34.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (active) CardWhite else Color.Transparent)
                                .liquidPress(
                                    pressedScale = 0.97f,
                                    pressedAlpha = 0.92f,
                                    haptic = HapticType.TICK,
                                    onClick = { onSelectTab(tab) },
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = tab.label,
                                color = if (active) BrandAccentText else InkMid,
                                fontSize = 13.sp,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            )
                        }
                    }
                }

                if (!state.infoBanner.isNullOrBlank()) {
                    GymStatusNoticeCard(
                        title = "操作结果",
                        message = state.infoBanner,
                        isError = false,
                    )
                }

                when {
                    state.myLoading -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(160.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(CardWhite),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(
                                color = BrandGreen,
                                strokeWidth = 2.5.dp,
                                modifier = Modifier.size(26.dp),
                            )
                        }
                    }
                    state.myError != null -> {
                        GymErrorRetryCard(
                            message = state.myError,
                            authRequired = state.authRequired,
                            onRetry = onRefresh,
                            onOpenVerify = onOpenVerify,
                        )
                    }
                    state.myReservations.isEmpty() -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(CardWhite)
                                .padding(vertical = 36.dp, horizontal = 16.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("暂无${state.myTab.label}记录", color = InkGray, fontSize = 13.sp)
                        }
                    }
                    else -> {
                        state.myReservations.forEach { item ->
                            ReservationRecordCard(
                                item = item,
                                cancelBeforeHours = state.rules.cancelBeforeHours,
                                cancelling = state.cancellingId == item.id,
                                onClick = { onOpenDetail(item.id) },
                                onPreviewLocation = {
                                    val sport = item.sportType
                                    val num = item.venueNumber
                                    if (sport != null && num != null) onPreviewLocation(sport, num)
                                },
                                onRequestCancel = { pendingCancel = item },
                            )
                        }
                    }
                }
            }
        }
    }

    pendingCancel?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingCancel = null },
            containerColor = SheetColor,
            title = { Text("取消预约", color = InkDark, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "确定取消 ${target.venueName}（${target.date} ${target.startTime}–${target.endTime}）的预约吗？取消后名额立即释放，不计入 7 天次数。",
                    color = InkMid,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val toCancel = target
                    pendingCancel = null
                    onCancelReservation(toCancel)
                }) {
                    Text("确认取消", color = Color(0xFFD93025), fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingCancel = null }) {
                    Text("先留着", color = InkMid)
                }
            },
        )
    }
}

@Composable
private fun ReservationRecordCard(
    item: GymReservation,
    cancelBeforeHours: Int,
    cancelling: Boolean,
    onClick: () -> Unit,
    onPreviewLocation: () -> Unit,
    onRequestCancel: () -> Unit,
) {
    val statusMeta = reservationStatusMeta(item.status)
    val sport = item.sportType
    val num = item.venueNumber
    val position = if (sport != null && num != null) GymBookingLogic.describePosition(sport, num) else ""

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(CardWhite)
            .liquidPress(
                pressedScale = 0.985f,
                pressedAlpha = 0.95f,
                haptic = HapticType.TAP,
                onClick = onClick,
            )
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = item.venueName,
                color = InkDark,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            if (item.isCompanion) {
                Text(
                    text = "随行",
                    color = BrandAccentText,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(BrandGreenSoft)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
            Text(
                text = statusMeta.label,
                color = statusMeta.fg,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(statusMeta.bg)
                    .padding(horizontal = 7.dp, vertical = 3.dp),
            )
        }

        Text(
            text = "${item.date}  ${item.startTime} – ${item.endTime}",
            color = BrandAccentText,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
        )

        if (position.isNotBlank()) {
            Text("位置：$position", color = InkMid, fontSize = 12.sp)
        }
        if (item.isCompanion && item.bookerName.isNotBlank()) {
            Text("主预约人：${item.bookerName}（${item.bookerUsername}）", color = InkMid, fontSize = 12.sp)
        }
        if (item.companionCount > 0) {
            Text("随行人员：${item.companionCount} 人", color = InkMid, fontSize = 12.sp)
        }
        if (item.no.isNotBlank()) {
            Text("预约号：${item.no}", color = InkGray, fontSize = 11.sp)
        }

        val showLocation = sport != null && num != null
        val showCancelArea = item.status == "booked" && !item.isCompanion
        if (showLocation || showCancelArea) {
            HorizontalDivider(thickness = 0.5.dp, color = Hairline)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (showLocation) {
                    OutlinedButton(
                        onClick = onPreviewLocation,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, Hairline),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.height(34.dp),
                    ) {
                        Icon(Icons.Outlined.LocationOn, contentDescription = null, tint = BrandAccentText, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("查看位置", color = InkDark, fontSize = 12.sp)
                    }
                }
                Spacer(Modifier.weight(1f))
                if (showCancelArea) {
                    if (item.cancellable) {
                        OutlinedButton(
                            onClick = onRequestCancel,
                            enabled = !cancelling,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, Color(0xFFD93025).copy(alpha = 0.5f)),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier.height(34.dp),
                        ) {
                            if (cancelling) {
                                CircularProgressIndicator(
                                    color = Color(0xFFD93025),
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(14.dp),
                                )
                            } else {
                                Text("取消预约", color = Color(0xFFD93025), fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                    } else {
                        Text(
                            text = "开场前 $cancelBeforeHours 小时内不可取消",
                            color = InkGray,
                            fontSize = 11.sp,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun GymRulesBody(rules: GymOpeningRules) {
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val seasonLabel = if (rules.season.equals("summer", ignoreCase = true)) "夏季" else "冬季"
    val summerMonthsText = rules.summerMonths.split(",").map { it.trim() }.filter { it.isNotBlank() }.joinToString("、") + " 月"
    val maxHours = rules.maxSlotsPerBooking * 0.5
    val maxHoursText = if (maxHours % 1.0 == 0.0) "${maxHours.toInt()}" else "$maxHours"

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        AdaptiveCenteredContainer(maxWidth = 680.dp) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .padding(bottom = navBarBottom + 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // 开放时间摘要卡（无花哨插图）
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(CardWhite)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(Icons.Outlined.Schedule, contentDescription = null, tint = BrandAccentText, modifier = Modifier.size(16.dp))
                        Text("当前${seasonLabel}开放时间", color = InkMid, fontSize = 13.sp)
                    }
                    Text(
                        text = "${rules.openStart} – ${rules.openEnd}",
                        color = InkDark,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "夏季（$summerMonthsText）：${rules.summerOpen}–${rules.summerClose}  ·  冬季：${rules.winterOpen}–${rules.winterClose}",
                        color = InkGray,
                        fontSize = 12.sp,
                    )
                }

                // 关键指标卡
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(CardWhite)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("预约时间与次数", color = InkDark, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    RuleRow("可约日期", "今天起未来 ${rules.bookingDays} 天内")
                    HorizontalDivider(thickness = 0.5.dp, color = Hairline)
                    RuleRow("放号时间", "每天 ${rules.openTime} 开放最远一天")
                    HorizontalDivider(thickness = 0.5.dp, color = Hairline)
                    RuleRow("单次时长", "30 分钟起，最多 ${rules.maxSlotsPerBooking} 段（$maxHoursText 小时），需连续")
                    HorizontalDivider(thickness = 0.5.dp, color = Hairline)
                    RuleRow("预约次数", "每人任意连续 7 天内最多 ${rules.maxPerWeek} 次（已取消不计入）")
                    HorizontalDivider(thickness = 0.5.dp, color = Hairline)
                    RuleRow("刷闸入场", "开场前 ${rules.entryAdvanceMinutes} 分钟起可入场，至预约结束")
                }

                // 优先场、互斥与违约说明
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(CardWhite)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("选场与取消规则", color = InkDark, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    RuleBullet("优先场地", "当天任意身份均可预约。次日及以后，教职工优先场（教优）仅限教职工，学生优先场（学优）仅限学生。")
                    RuleBullet("时段互斥", "同一时段不能同时预约不同场馆；一段结束时另一段刚好开始按不重叠处理。")
                    RuleBullet("随行人员", "确认预约时可按完整学号或姓名添加本校随行人员，不带人可直接留空。")
                    RuleBullet("取消与违约", "开场前 ${rules.cancelBeforeHours} 小时及以上可在「我的预约」免费取消；开场后未到场由巡检标记违约，违约后禁约 ${rules.banDays} 天。")
                }
            }
        }
    }
}

@Composable
private fun RuleRow(label: String, value: String) {
    AdaptivePair(
        leading = { Text(label, color = InkMid, fontSize = 13.sp) },
    ) {
        Text(value, color = InkDark, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun RuleBullet(title: String, desc: String) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text("· $title", color = InkDark, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Text(desc, color = InkMid, fontSize = 12.sp, lineHeight = 18.sp)
    }
}

@Composable
internal fun GymReservationDetailDialog(
    detailState: GymReservationDetailState,
    rules: GymOpeningRules,
    cancellingId: Int?,
    onDismiss: () -> Unit,
    onCancelReservation: (GymReservation) -> Unit,
    onPreviewLocation: (GymSportType, Int) -> Unit,
) {
    val r = detailState.reservation
    var confirmCancel by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SheetColor,
        title = {
            Text(r?.venueName ?: "预约详情", color = InkDark, fontWeight = FontWeight.Bold, fontSize = 17.sp)
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (detailState.loading && r == null) {
                    Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = BrandGreen, strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
                    }
                } else if (r != null) {
                    val statusMeta = reservationStatusMeta(r.status)
                    DetailRow("状态", statusMeta.label)
                    DetailRow("预约号", r.no.ifBlank { "-" })
                    DetailRow("日期", r.date)
                    DetailRow("时段", "${r.startTime} – ${r.endTime}")
                    if (r.isCompanion && r.bookerName.isNotBlank()) {
                        DetailRow("主预约人", "${r.bookerName}（${r.bookerUsername}）")
                    }
                    if (r.bookerUnit.isNotBlank()) {
                        DetailRow("单位", r.bookerUnit)
                    }
                    if (r.companions.isNotEmpty()) {
                        val names = r.companions.joinToString("、") { c ->
                            if (c.username.isNotBlank()) "${c.name}（${c.username}）" else c.name
                        }
                        DetailRow("随行人员", names)
                    }
                    if (r.createdAt.isNotBlank()) {
                        DetailRow("下单时间", r.createdAt)
                    }
                    if (r.isCompanion) {
                        Text(
                            "你是本次预约的随行人员，如需取消请联系主预约人。",
                            color = InkGray,
                            fontSize = 12.sp,
                        )
                    } else if (r.status == "booked" && !r.cancellable) {
                        Text(
                            "开场前 ${rules.cancelBeforeHours} 小时内不可取消。",
                            color = InkGray,
                            fontSize = 12.sp,
                        )
                    }
                }
                if (detailState.logs.isNotEmpty()) {
                    HorizontalDivider(thickness = 0.5.dp, color = Hairline, modifier = Modifier.padding(vertical = 4.dp))
                    Text("变更记录", color = InkDark, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    detailState.logs.forEach { log ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (IsDark) Color(0xFF23252C) else Color(0xFFF5F6FA))
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            AdaptivePair(
                                leading = { Text(log.action, color = InkDark, fontSize = 12.sp, fontWeight = FontWeight.SemiBold) },
                            ) {
                                Text(log.createdAt, color = InkGray, fontSize = 11.sp)
                            }
                            if (log.operator.isNotBlank()) {
                                val op = if (log.operatorTypeText.isNotBlank()) "${log.operator}（${log.operatorTypeText}）" else log.operator
                                Text(op, color = InkMid, fontSize = 11.sp)
                            }
                            if (log.detail.isNotBlank()) {
                                Text(log.detail, color = InkGray, fontSize = 11.sp)
                            }
                        }
                    }
                }
                if (!detailState.error.isNullOrBlank()) {
                    Text(detailState.error, color = Color(0xFFD93025), fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val sport = r?.sportType
                val num = r?.venueNumber
                if (sport != null && num != null) {
                    TextButton(onClick = { onPreviewLocation(sport, num) }) {
                        Text("看位置", color = BrandAccentText)
                    }
                }
                if (r != null && r.status == "booked" && !r.isCompanion && r.cancellable) {
                    TextButton(
                        enabled = cancellingId != r.id,
                        onClick = { confirmCancel = true },
                    ) {
                        Text("取消预约", color = Color(0xFFD93025), fontWeight = FontWeight.SemiBold)
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text("关闭", color = InkDark)
                }
            }
        },
    )

    if (confirmCancel && r != null) {
        AlertDialog(
            onDismissRequest = { confirmCancel = false },
            containerColor = SheetColor,
            title = { Text("确认取消预约", color = InkDark, fontWeight = FontWeight.Bold) },
            text = { Text("取消后名额会立即释放，是否继续？", color = InkMid, fontSize = 14.sp) },
            confirmButton = {
                TextButton(onClick = {
                    confirmCancel = false
                    onCancelReservation(r)
                }) {
                    Text("确认取消", color = Color(0xFFD93025), fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmCancel = false }) {
                    Text("先留着", color = InkMid)
                }
            },
        )
    }
}

@Composable
internal fun GymLocationPreviewDialog(
    sport: GymSportType,
    venueNumber: Int,
    onDismiss: () -> Unit,
) {
    val pos = GymBookingLogic.describePosition(sport, venueNumber)
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SheetColor,
        title = {
            Text("${sport.label} $venueNumber ${sport.unitSuffix}", color = InkDark, fontWeight = FontWeight.Bold)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (pos.isNotBlank()) {
                    Text("校本部体育馆 · ${sport.hallName} · $pos", color = InkMid, fontSize = 13.sp)
                }
                GymLocationPreviewPlan(sport = sport, highlightNumber = venueNumber)
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("知道了", color = BrandAccentText, fontWeight = FontWeight.SemiBold)
            }
        },
    )
}

@Composable
internal fun GymNotificationsDialog(
    loading: Boolean,
    notifications: List<GymNotification>,
    onDismiss: () -> Unit,
    onMarkAllRead: () -> Unit,
    onClickItem: (GymNotification) -> Unit,
) {
    val unread = notifications.count { !it.isRead }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SheetColor,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("场馆消息", color = InkDark, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                if (unread > 0) {
                    TextButton(onClick = onMarkAllRead) {
                        Text("全部已读", color = BrandAccentText, fontSize = 12.sp)
                    }
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 380.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (loading) {
                    Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = BrandGreen, strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
                    }
                } else if (notifications.isEmpty()) {
                    Text("暂无场馆消息", color = InkGray, fontSize = 13.sp, modifier = Modifier.padding(vertical = 12.dp))
                } else {
                    notifications.forEach { n ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    if (!n.isRead) BrandGreenSoft
                                    else if (IsDark) Color(0xFF23252C) else Color(0xFFF5F6FA),
                                )
                                .liquidPress(onClick = { onClickItem(n) })
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            AdaptivePair(
                                leading = {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        if (!n.isRead) {
                                            Box(Modifier.size(6.dp).clip(CircleShape).background(BrandGreen))
                                        }
                                        Text(n.title, color = InkDark, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                },
                            ) {
                                Text(n.createdAt, color = InkGray, style = MaterialTheme.typography.labelSmall)
                            }
                            Text(n.content, color = InkMid, fontSize = 12.sp, lineHeight = 17.sp)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("关闭", color = InkDark)
            }
        },
    )
}

@Composable
private fun DetailRow(label: String, value: String) {
    AdaptivePair(
        leading = { Text(label, color = InkGray, style = MaterialTheme.typography.bodySmall) },
    ) {
        Text(value, color = InkDark, fontSize = 13.sp)
    }
}

private data class StatusBadgeStyle(val label: String, val fg: Color, val bg: Color)

@Composable
private fun reservationStatusMeta(status: String): StatusBadgeStyle = when (status) {
    "booked" -> StatusBadgeStyle("待到场", BrandAccentText, BrandGreenSoft)
    "done" -> StatusBadgeStyle(
        "已完成",
        if (IsDark) Color(0xFF4ADE80) else Color(0xFF15803D),
        if (IsDark) Color(0xFF173123) else Color(0xFFE7F7ED),
    )
    "violated" -> StatusBadgeStyle(
        "已违约",
        Color(0xFFD93025),
        if (IsDark) Color(0xFF331B1B) else Color(0xFFFDECEC),
    )
    "cancelled" -> StatusBadgeStyle(
        "已取消",
        InkGray,
        if (IsDark) Color(0xFF282930) else Color(0xFFECEEF2),
    )
    else -> StatusBadgeStyle(
        status.ifBlank { "-" },
        InkMid,
        if (IsDark) Color(0xFF282930) else Color(0xFFECEEF2),
    )
}
