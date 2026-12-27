package top.kiespro.stdu.ui.gym

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.kiespro.stdu.data.gym.GymBookingLogic
import top.kiespro.stdu.data.gym.GymDateOption
import top.kiespro.stdu.data.gym.GymSportType
import top.kiespro.stdu.data.gym.GymStartTimeOption
import top.kiespro.stdu.data.gym.GymTimePeriod
import top.kiespro.stdu.data.gym.GymVenueEvaluation
import top.kiespro.stdu.ui.LocalArrangeMode
import top.kiespro.stdu.ui.adaptive.AdaptiveCenteredContainer
import top.kiespro.stdu.ui.adaptive.AdaptivePair
import top.kiespro.stdu.ui.adaptive.LocalAdaptiveLayout
import top.kiespro.stdu.ui.glass.HapticType
import top.kiespro.stdu.ui.glass.liquidPress
import top.kiespro.stdu.ui.navigation.LocalPageActive
import top.kiespro.stdu.ui.theme.BrandAccentText
import top.kiespro.stdu.ui.theme.BrandGreen
import top.kiespro.stdu.ui.theme.BrandGreenSoft
import top.kiespro.stdu.ui.theme.BrandOnColor
import top.kiespro.stdu.ui.theme.CardWhite
import top.kiespro.stdu.ui.theme.Hairline
import top.kiespro.stdu.ui.theme.InkDark
import top.kiespro.stdu.ui.theme.InkGray
import top.kiespro.stdu.ui.theme.InkMid
import top.kiespro.stdu.ui.theme.IsDark
import top.kiespro.stdu.ui.theme.SheetColor
import top.kiespro.stdu.ui.theme.appBackground
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GymBookingScreen(
    state: GymUiState,
    viewModel: GymViewModel,
    onBack: (() -> Unit)?,
    onOpenGymVerify: () -> Unit,
) {
    val isPageActive = LocalPageActive.current
    val setArrangeMode = LocalArrangeMode.current
    // 预约页底部有吸底操作栏，激活时让悬浮底栏退场，离开时恢复
    DisposableEffect(isPageActive) {
        if (isPageActive) setArrangeMode(true)
        onDispose { setArrangeMode(false) }
    }

    val handleBack: () -> Unit = {
        if (!viewModel.navigateBackSubScreen()) {
            onBack?.invoke()
        }
    }
    BackHandler(enabled = isPageActive && state.subScreen != GymSubScreen.TIME_SELECT) {
        viewModel.navigateBackSubScreen()
    }

    val adaptive = LocalAdaptiveLayout.current
    val title = when (state.subScreen) {
        GymSubScreen.TIME_SELECT -> "体育馆预约"
        GymSubScreen.VENUE_SELECT -> "选择场地"
        GymSubScreen.MY_RESERVATIONS -> "我的预约"
        GymSubScreen.RULES -> "预约规则"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(appBackground())
            .statusBarsPadding(),
    ) {
        // 顶部栏（对齐图 1 / 图 2）
        AdaptivePair(
            modifier = Modifier
                .heightIn(min = if (adaptive.isCompactHeight) 44.dp else 52.dp)
                .padding(
                    start = if (onBack == null && state.subScreen == GymSubScreen.TIME_SELECT) 18.dp else 6.dp,
                    end = 10.dp,
                    top = 4.dp,
                    bottom = 4.dp,
                ),
            leading = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (onBack != null || state.subScreen != GymSubScreen.TIME_SELECT) {
                        IconButton(onClick = handleBack) {
                            Icon(
                                Icons.AutoMirrored.Outlined.ArrowBack,
                                contentDescription = "返回",
                                tint = InkDark,
                                modifier = Modifier.size(23.dp),
                            )
                        }
                    }
                    Text(
                        text = title,
                        color = InkDark,
                        fontSize = if (adaptive.isCompactHeight) 19.sp else 21.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            },
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                when (state.subScreen) {
                    GymSubScreen.TIME_SELECT -> {
                        TextButton(
                            onClick = { viewModel.navigateTo(GymSubScreen.RULES) },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            Text("预约规则", color = BrandAccentText, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        }
                        Box(
                            Modifier
                                .height(14.dp)
                                .width(1.dp)
                                .background(Hairline),
                        )
                        TextButton(
                            onClick = { viewModel.navigateTo(GymSubScreen.MY_RESERVATIONS) },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text("我的预约", color = BrandAccentText, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                if (state.unreadNotifications > 0 || state.upcomingReservations.isNotEmpty()) {
                                    Box(
                                        Modifier
                                            .size(6.dp)
                                            .clip(CircleShape)
                                            .background(if (state.unreadNotifications > 0) Color(0xFFE53935) else BrandGreen),
                                    )
                                }
                            }
                        }
                    }
                    GymSubScreen.VENUE_SELECT -> {
                        TextButton(
                            onClick = { viewModel.navigateTo(GymSubScreen.RULES) },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            Text("预约规则", color = BrandAccentText, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                    GymSubScreen.MY_RESERVATIONS -> {
                        IconButton(onClick = viewModel::openNotifications) {
                            Box {
                                Icon(
                                    Icons.Outlined.Notifications,
                                    contentDescription = "消息通知",
                                    tint = InkDark,
                                    modifier = Modifier.size(21.dp),
                                )
                                if (state.unreadNotifications > 0) {
                                    Box(
                                        Modifier
                                            .align(Alignment.TopEnd)
                                            .size(7.dp)
                                            .clip(CircleShape)
                                            .background(Color(0xFFE53935)),
                                    )
                                }
                            }
                        }
                        IconButton(
                            onClick = { viewModel.loadMyReservations() },
                            enabled = !state.myLoading,
                        ) {
                            Icon(
                                Icons.Outlined.Refresh,
                                contentDescription = "刷新记录",
                                tint = InkDark,
                                modifier = Modifier.size(21.dp),
                            )
                        }
                    }
                    GymSubScreen.RULES -> Unit
                }
            }
        }

        // 主体内容
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            AnimatedContent(
                targetState = state.subScreen,
                transitionSpec = { fadeIn(tween(150)) togetherWith fadeOut(tween(120)) },
                label = "gym-sub-screen",
            ) { screen ->
                when (screen) {
                    GymSubScreen.TIME_SELECT -> GymTimeSelectBody(
                        state = state,
                        onSelectDate = viewModel::selectDate,
                        onSelectSport = viewModel::selectSport,
                        onSelectDuration = viewModel::selectDuration,
                        onSelectPeriod = viewModel::selectPeriod,
                        onSelectStartTime = viewModel::selectStartTime,
                        onProceedToVenues = viewModel::proceedToVenueSelection,
                        onOpenMyReservations = { viewModel.navigateTo(GymSubScreen.MY_RESERVATIONS) },
                        onRetry = { viewModel.refreshAll(forceReauth = state.authRequired) },
                        onOpenVerify = onOpenGymVerify,
                        onClearInfo = viewModel::clearInfoBanner,
                    )
                    GymSubScreen.VENUE_SELECT -> GymVenueSelectBody(
                        state = state,
                        onModifyTime = { viewModel.navigateBackSubScreen() },
                        onSetViewMode = viewModel::setVenueViewMode,
                        onToggleUnavailable = viewModel::toggleShowUnavailableInList,
                        onSelectVenue = viewModel::selectVenue,
                        onOpenConfirm = viewModel::openConfirmSheet,
                        onRefresh = { viewModel.refreshAll() },
                        onClearInfo = viewModel::clearInfoBanner,
                    )
                    GymSubScreen.MY_RESERVATIONS -> GymMyReservationsBody(
                        state = state,
                        onSelectTab = viewModel::selectMyTab,
                        onRefresh = { viewModel.loadMyReservations() },
                        onOpenDetail = viewModel::openReservationDetail,
                        onCancelReservation = viewModel::cancelReservation,
                        onPreviewLocation = viewModel::openLocationPreview,
                        onOpenVerify = onOpenGymVerify,
                    )
                    GymSubScreen.RULES -> GymRulesBody(rules = state.rules)
                }
            }
        }
    }

    // 核对预约底部弹窗（含无预览反推式随行人员输入）
    if (state.confirmSheet.visible) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = viewModel::dismissConfirmSheet,
            sheetState = sheetState,
            containerColor = SheetColor,
            dragHandle = null,
        ) {
            GymConfirmSheetContent(
                sheet = state.confirmSheet,
                rules = state.rules,
                onDismiss = viewModel::dismissConfirmSheet,
                onCompanionInputChange = viewModel::onCompanionInputChange,
                onAddCompanion = viewModel::addCompanionByExactInput,
                onRemoveCompanion = viewModel::removeCompanion,
                onSubmit = viewModel::submitBooking,
            )
        }
    }

    // 预约成功确认弹窗
    state.bookingSuccess?.let { created ->
        AlertDialog(
            onDismissRequest = { viewModel.dismissBookingSuccess(openMyReservations = false) },
            containerColor = SheetColor,
            title = {
                Text("预约成功", color = InkDark, fontWeight = FontWeight.Bold, fontSize = 18.sp)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "${created.venueName}  ${created.date}",
                        color = InkDark,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "时段：${created.startTime} – ${created.endTime}",
                        color = BrandAccentText,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    if (created.companions.isNotEmpty()) {
                        Text(
                            text = "随行人员：${created.companions.joinToString("、") { it.name }}",
                            color = InkMid,
                            fontSize = 13.sp,
                        )
                    }
                    if (created.no.isNotBlank()) {
                        Text(
                            text = "预约号：${created.no}",
                            color = InkGray,
                            fontSize = 12.sp,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { viewModel.dismissBookingSuccess(openMyReservations = true) }) {
                    Text("查看我的预约", color = BrandAccentText, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.dismissBookingSuccess(openMyReservations = false) }) {
                    Text("继续预约", color = InkMid)
                }
            },
        )
    }

    // 预约详情 & 变更记录弹窗
    if (state.detailState.visible) {
        GymReservationDetailDialog(
            detailState = state.detailState,
            rules = state.rules,
            cancellingId = state.cancellingId,
            onDismiss = viewModel::dismissReservationDetail,
            onCancelReservation = viewModel::cancelReservation,
            onPreviewLocation = viewModel::openLocationPreview,
        )
    }

    // 场地位置高亮弹窗
    state.locationPreview?.let { (sport, number) ->
        GymLocationPreviewDialog(
            sport = sport,
            venueNumber = number,
            onDismiss = viewModel::dismissLocationPreview,
        )
    }

    // 系统消息通知弹窗
    if (state.notificationsVisible) {
        GymNotificationsDialog(
            loading = state.notificationsLoading,
            notifications = state.notifications,
            onDismiss = viewModel::dismissNotifications,
            onMarkAllRead = viewModel::markAllNotificationsRead,
            onClickItem = viewModel::clickNotification,
        )
    }
}

@Composable
private fun GymTimeSelectBody(
    state: GymUiState,
    onSelectDate: (GymDateOption) -> Unit,
    onSelectSport: (GymSportType) -> Unit,
    onSelectDuration: (Int) -> Unit,
    onSelectPeriod: (GymTimePeriod) -> Unit,
    onSelectStartTime: (GymStartTimeOption) -> Unit,
    onProceedToVenues: () -> Unit,
    onOpenMyReservations: () -> Unit,
    onRetry: () -> Unit,
    onOpenVerify: () -> Unit,
    onClearInfo: () -> Unit,
) {
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val periodOptions = remember(state.startTimeOptions, state.selectedPeriod) {
        state.startTimeOptions.filter { it.period == state.selectedPeriod }
    }
    val maxSlots = state.rules.maxSlotsPerBooking.coerceIn(1, 4)
    val durationChoices = remember(maxSlots) { (1..maxSlots).toList() }

    Column(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
        ) {
            AdaptiveCenteredContainer(maxWidth = 680.dp) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    // 禁约期强提示
                    if (!state.banUntil.isNullOrBlank()) {
                        GymStatusNoticeCard(
                            title = "账号当前处于禁约期",
                            message = "因未按时到场触发违约规则，解封时间：${state.banUntil}。",
                            isError = true,
                        )
                    }

                    // 轻量操作提示条
                    if (!state.infoBanner.isNullOrBlank()) {
                        GymInfoStrip(message = state.infoBanner, onDismiss = onClearInfo)
                    }

                    // 预约日期（图 1 顶部区块）
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "预约日期",
                                color = InkDark,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f),
                            )
                            Text("校本部", color = InkGray, fontSize = 13.sp)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            state.dateOptions.take(3).forEach { opt ->
                                val selected = opt.bookable && opt.isoDate == state.selectedDate
                                DateOptionCard(
                                    option = opt,
                                    selected = selected,
                                    onClick = { onSelectDate(opt) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }

                    // 项目 & 时长组合白卡（简洁无插图，严格对齐图 1）
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(CardWhite)
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                "项目",
                                color = InkDark,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.width(34.dp),
                            )
                            Row(
                                modifier = Modifier.weight(1f),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                GymSportType.entries.forEach { sport ->
                                    val active = sport == state.selectedSport
                                    SelectableInlinePill(
                                        text = sport.label,
                                        selected = active,
                                        onClick = { onSelectSport(sport) },
                                    )
                                }
                            }
                        }

                        HorizontalDivider(thickness = 0.5.dp, color = Hairline)

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                "时长",
                                color = InkDark,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.width(34.dp),
                            )
                            Row(
                                modifier = Modifier.weight(1f),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                durationChoices.forEach { slots ->
                                    val active = slots == state.durationSlots
                                    SelectableInlinePill(
                                        text = GymBookingLogic.formatDurationLabel(slots),
                                        selected = active,
                                        onClick = { onSelectDuration(slots) },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                        }
                    }

                    // 开始时间区块（图 1 下半区）
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        AdaptivePair(
                            leading = { Text("开始时间", color = InkDark, fontSize = 15.sp, fontWeight = FontWeight.Bold) },
                        ) {
                            val openRange = "${state.availability?.openStart ?: state.rules.openStart}–${state.availability?.openEnd ?: state.rules.openEnd}"
                            Text("开放时间 $openRange", color = InkGray, fontSize = 12.sp)
                        }

                        // 上午 / 下午 / 晚上 三段切换
                        PeriodSegmentedBar(
                            selected = state.selectedPeriod,
                            onSelect = onSelectPeriod,
                        )

                        when {
                            state.loading -> {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(160.dp)
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(CardWhite),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        CircularProgressIndicator(
                                            color = BrandGreen,
                                            strokeWidth = 2.5.dp,
                                            modifier = Modifier.size(26.dp),
                                        )
                                        Text("正在查询实时余位…", color = InkMid, fontSize = 13.sp)
                                    }
                                }
                            }
                            state.error != null && state.availability == null -> {
                                GymErrorRetryCard(
                                    message = state.error,
                                    authRequired = state.authRequired,
                                    onRetry = onRetry,
                                    onOpenVerify = onOpenVerify,
                                )
                            }
                            periodOptions.isEmpty() -> {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(CardWhite)
                                        .padding(vertical = 28.dp, horizontal = 16.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text("该时段暂无开放场次", color = InkGray, fontSize = 13.sp)
                                }
                            }
                            else -> {
                                if (state.error != null) {
                                    GymStatusNoticeCard(
                                        title = "余位刷新失败",
                                        message = "${state.error}（当前展示上次结果）",
                                        isError = false,
                                        actionLabel = if (state.authRequired) "网页认证" else "重试",
                                        onAction = if (state.authRequired) onOpenVerify else onRetry,
                                    )
                                }
                                StartTimeGrid(
                                    options = periodOptions,
                                    selectedStartTime = state.selectedStartTime,
                                    onSelect = onSelectStartTime,
                                )
                                Text(
                                    text = "仅统计连续 ${GymBookingLogic.formatDurationLabel(state.durationSlots)}都可用的场地。",
                                    color = InkGray,
                                    fontSize = 12.sp,
                                    modifier = Modifier.padding(start = 2.dp, top = 2.dp),
                                )
                            }
                        }

                        // 若选中时段与本人有效预约重叠，提前温馨提醒并提供直达我的预约
                        state.selectedStartOption?.conflictWithMyReservation?.let { conflict ->
                            GymStatusNoticeCard(
                                title = "与已有预约时段重叠",
                                message = "你已预约 ${conflict.venueName}（${conflict.startTime}–${conflict.endTime}），同一时段不能同时预约不同场馆。",
                                isError = false,
                                actionLabel = "查看我的预约",
                                onAction = onOpenMyReservations,
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                }
            }
        }

        // 吸底操作栏（对齐图 1 底部）
        val selectedOpt = state.selectedStartOption
        val dateTitle = state.selectedDateOption?.title ?: ""
        val subtitle = "$dateTitle · ${state.selectedSport.label} · ${GymBookingLogic.formatDurationLabel(state.durationSlots)}"
        GymBottomActionBar(
            primaryText = selectedOpt?.let { "${it.startTime} – ${it.endTime}" } ?: "请选择开始时间",
            primaryDimmed = selectedOpt == null,
            secondaryText = subtitle,
            buttonText = "选择场地",
            buttonEnabled = selectedOpt != null && state.banUntil.isNullOrBlank(),
            navBarBottom = navBarBottom,
            onButtonClick = onProceedToVenues,
        )
    }
}

@Composable
private fun GymVenueSelectBody(
    state: GymUiState,
    onModifyTime: () -> Unit,
    onSetViewMode: (GymVenueViewMode) -> Unit,
    onToggleUnavailable: () -> Unit,
    onSelectVenue: (Int) -> Unit,
    onOpenConfirm: () -> Unit,
    onRefresh: () -> Unit,
    onClearInfo: () -> Unit,
) {
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val startOpt = state.selectedStartOption
    val dateOpt = state.selectedDateOption
    val evaluations = startOpt?.venueEvaluations.orEmpty()
    val availableEvals = remember(evaluations) {
        evaluations.filter { it.isAvailable }.sortedBy { it.venue.number ?: it.venue.id }
    }
    val unavailableEvals = remember(evaluations) {
        evaluations.filterNot { it.isAvailable }.sortedBy { it.venue.number ?: it.venue.id }
    }
    val footnote = remember(state.availability, dateOpt, state.selectedSport) {
        GymBookingLogic.priorityFootnote(
            venues = state.availability?.venues.orEmpty(),
            dateOption = dateOpt,
            sport = state.selectedSport,
            today = LocalDate.now(),
        )
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
        ) {
            AdaptiveCenteredContainer(maxWidth = 680.dp) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    // 顶部时间摘要卡（图 2 顶部白卡）
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(CardWhite)
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = if (dateOpt != null) "${dateOpt.title}  ${dateOpt.shortDateLabel}  ${dateOpt.weekdayLabel}" else state.selectedDate,
                                color = InkMid,
                                fontSize = 13.sp,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = "修改时间",
                                color = BrandAccentText,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .liquidPress(onClick = onModifyTime)
                                    .padding(horizontal = 4.dp, vertical = 2.dp),
                            )
                        }
                        FlowRow(
                            itemVerticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = startOpt?.let { "${it.startTime} – ${it.endTime}" } ?: "--",
                                color = InkDark,
                                fontSize = 24.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = GymBookingLogic.formatDurationLabel(state.durationSlots),
                                color = InkMid,
                                fontSize = 14.sp,
                                modifier = Modifier.padding(bottom = 2.dp),
                            )
                        }
                    }

                    if (!state.takenOverMessage.isNullOrBlank()) {
                        GymStatusNoticeCard(
                            title = "请重新选择场地",
                            message = state.takenOverMessage,
                            isError = false,
                        )
                    }
                    if (!state.infoBanner.isNullOrBlank()) {
                        GymInfoStrip(message = state.infoBanner, onDismiss = onClearInfo)
                    }

                    // 标题行 + 平面图 / 列表切换（对齐图 2）
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FlowRow(
                            modifier = Modifier.weight(1f),
                            itemVerticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = state.selectedSport.hallName,
                                color = InkDark,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = "${availableEvals.size} ${if (state.selectedSport == GymSportType.BADMINTON) "场" else "台"}可约",
                                color = BrandAccentText,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                        ViewModeToggle(
                            mode = state.venueViewMode,
                            onChange = onSetViewMode,
                        )
                    }

                    if (availableEvals.isEmpty() && evaluations.isEmpty()) {
                        GymErrorRetryCard(
                            message = "暂未获取到该时段场地余位",
                            authRequired = false,
                            onRetry = onRefresh,
                            onOpenVerify = {},
                        )
                    } else if (state.venueViewMode == GymVenueViewMode.FLOOR_PLAN) {
                        GymFloorPlanCard(
                            sport = state.selectedSport,
                            evaluations = evaluations,
                            selectedVenueId = state.selectedVenueId,
                            footnote = footnote,
                            onSelectVenue = onSelectVenue,
                        )
                    } else {
                        VenueListCard(
                            sport = state.selectedSport,
                            available = availableEvals,
                            unavailable = unavailableEvals,
                            selectedVenueId = state.selectedVenueId,
                            showUnavailable = state.showUnavailableInList,
                            onToggleUnavailable = onToggleUnavailable,
                            onSelectVenue = onSelectVenue,
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                }
            }
        }

        // 吸底操作栏（对齐图 2 底部）
        val pickedVenue = state.selectedVenueEvaluation?.venue
        val pickedTitle = if (pickedVenue != null) {
            val numPart = pickedVenue.number?.let { "$it ${state.selectedSport.unitSuffix}" } ?: pickedVenue.name
            "${state.selectedSport.label}  $numPart"
        } else {
            "请选择${if (state.selectedSport == GymSportType.BADMINTON) "场地" else "球台"}"
        }
        val pickedSub = "${dateOpt?.title ?: ""} ${startOpt?.let { "${it.startTime} – ${it.endTime}" } ?: ""}".trim()
        GymBottomActionBar(
            primaryText = pickedTitle,
            primaryDimmed = pickedVenue == null,
            secondaryText = pickedSub,
            buttonText = "核对预约",
            buttonEnabled = pickedVenue != null && state.banUntil.isNullOrBlank(),
            navBarBottom = navBarBottom,
            onButtonClick = onOpenConfirm,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GymConfirmSheetContent(
    sheet: GymConfirmSheetState,
    rules: top.kiespro.stdu.data.gym.GymOpeningRules,
    onDismiss: () -> Unit,
    onCompanionInputChange: (String) -> Unit,
    onAddCompanion: () -> Unit,
    onRemoveCompanion: (Int) -> Unit,
    onSubmit: () -> Unit,
) {
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val venueDisplay = sheet.venueNumber?.let { "${sheet.sport.label}  $it ${sheet.sport.unitSuffix}" } ?: sheet.venueName

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(top = 18.dp, bottom = 18.dp + navBarBottom)
            .imePadding(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "核对预约",
                color = InkDark,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            IconButton(
                onClick = onDismiss,
                enabled = !sheet.submitting,
                modifier = Modifier.size(32.dp),
            ) {
                Icon(Icons.Outlined.Close, contentDescription = "关闭", tint = InkGray, modifier = Modifier.size(20.dp))
            }
        }

        // 核对摘要卡片（简洁无插图）
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(if (IsDark) Color(0xFF1F222A) else Color(0xFFF6F7FA))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(venueDisplay, color = InkDark, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            HorizontalDivider(thickness = 0.5.dp, color = Hairline)
            ConfirmInfoRow("日期", "${sheet.dateShortLabel} ${sheet.weekdayLabel}（${sheet.dateTitle}）")
            ConfirmInfoRow(
                "时间",
                "${sheet.startTime} – ${sheet.endTime} · ${GymBookingLogic.formatDurationLabel(sheet.durationSlots)}",
                highlight = true,
            )
            ConfirmInfoRow("地点", "校本部体育馆 · ${sheet.sport.hallName}")
            GymBookingLogic.describePosition(sheet.sport, sheet.venueNumber)
                .takeIf { it.isNotBlank() }
                ?.let { pos -> ConfirmInfoRow("位置", pos) }
        }

        if (sheet.checking) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CircularProgressIndicator(
                    color = BrandGreen,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(16.dp),
                )
                Text("正在复查实时余位…", color = InkMid, fontSize = 12.sp)
            }
        }

        // 随行人员区块：只通过完整学号反推姓名 / 完整姓名反推学号，绝不展示候选预览列表
        if (!sheet.checking && sheet.companionLimit > 0) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(if (IsDark) Color(0xFF1F222A) else Color(0xFFF6F7FA))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "随行人员（可选）",
                        color = InkDark,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        "已选 ${sheet.selectedCompanions.size} / ${sheet.companionLimit} 人",
                        color = InkGray,
                        fontSize = 12.sp,
                    )
                }

                if (sheet.selectedCompanions.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        sheet.selectedCompanions.forEach { companion ->
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(BrandGreenSoft)
                                    .padding(start = 10.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    text = "${companion.name}（${companion.username}）",
                                    color = BrandAccentText,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                                Icon(
                                    Icons.Outlined.Close,
                                    contentDescription = "移除随行人员",
                                    tint = BrandAccentText,
                                    modifier = Modifier
                                        .size(15.dp)
                                        .clip(CircleShape)
                                        .liquidPress(onClick = { onRemoveCompanion(companion.id) }),
                                )
                            }
                        }
                    }
                } else {
                    Text(
                        "不带人可留空；输入完整学号自动补全姓名，或输入完整姓名自动补全学号。",
                        color = InkGray,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                    )
                }

                if (sheet.selectedCompanions.size < sheet.companionLimit) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = sheet.companionInput,
                            onValueChange = onCompanionInputChange,
                            placeholder = { Text("完整学号或姓名", fontSize = 13.sp, color = InkGray) },
                            singleLine = true,
                            enabled = !sheet.companionLookingUp && !sheet.submitting,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { onAddCompanion() }),
                            shape = RoundedCornerShape(12.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = BrandGreen,
                                unfocusedBorderColor = Hairline,
                                focusedTextColor = InkDark,
                                unfocusedTextColor = InkDark,
                            ),
                            modifier = Modifier.weight(1f),
                        )
                        Button(
                            onClick = onAddCompanion,
                            enabled = !sheet.companionLookingUp && !sheet.submitting && sheet.companionInput.isNotBlank(),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = BrandGreen,
                                contentColor = BrandOnColor,
                            ),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 14.dp),
                        ) {
                            if (sheet.companionLookingUp) {
                                CircularProgressIndicator(
                                    color = BrandOnColor,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(16.dp),
                                )
                            } else {
                                Text("添加", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }

                if (!sheet.companionError.isNullOrBlank()) {
                    Text(
                        text = sheet.companionError,
                        color = Color(0xFFD93025),
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                    )
                }
            }
        }

        Text(
            text = "开场前 ${rules.cancelBeforeHours} 小时以上可免费取消 · 违约禁约 ${rules.banDays} 天 · 同一时段不可预约多个场馆",
            color = InkGray,
            fontSize = 12.sp,
            lineHeight = 17.sp,
        )

        if (!sheet.submitError.isNullOrBlank()) {
            Text(
                text = sheet.submitError,
                color = Color(0xFFD93025),
                fontSize = 12.sp,
                lineHeight = 17.sp,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OutlinedButton(
                onClick = onDismiss,
                enabled = !sheet.submitting,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, Hairline),
                modifier = Modifier.weight(1f).height(46.dp),
            ) {
                Text("返回修改", color = InkDark, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            }
            Button(
                onClick = onSubmit,
                enabled = !sheet.checking && !sheet.submitting,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = BrandGreen,
                    contentColor = BrandOnColor,
                ),
                modifier = Modifier.weight(1.4f).height(46.dp),
            ) {
                if (sheet.submitting) {
                    CircularProgressIndicator(
                        color = BrandOnColor,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(18.dp),
                    )
                } else {
                    Text("确认预约", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun ConfirmInfoRow(
    label: String,
    value: String,
    highlight: Boolean = false,
) {
    AdaptivePair(
        leading = { Text(label, color = InkGray, fontSize = 13.sp) },
    ) {
        Text(
            text = value,
            color = if (highlight) BrandAccentText else InkDark,
            fontSize = 13.sp,
            fontWeight = if (highlight) FontWeight.SemiBold else FontWeight.Medium,
        )
    }
}

@Composable
private fun DateOptionCard(
    option: GymDateOption,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val lockedBg = if (IsDark) Color(0xFF1F2026) else Color(0xFFECEEF2)
    val bg = when {
        !option.bookable -> lockedBg
        selected -> BrandGreen
        else -> CardWhite
    }
    val titleColor = when {
        !option.bookable -> InkGray
        selected -> BrandOnColor
        else -> InkDark
    }
    val subColor = when {
        !option.bookable -> InkGray
        selected -> BrandOnColor.copy(alpha = 0.88f)
        else -> InkMid
    }

    Column(
        modifier = modifier
            .height(74.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(bg)
            .liquidPress(
                pressedScale = 0.96f,
                pressedAlpha = 0.92f,
                haptic = HapticType.TICK,
                onClick = onClick,
            )
            .padding(horizontal = 8.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            if (!option.bookable) {
                Icon(Icons.Outlined.Lock, contentDescription = "未开放", tint = InkGray, modifier = Modifier.size(13.dp))
            }
            Text(
                text = option.title,
                color = titleColor,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = if (option.bookable) option.shortDateLabel else "${option.openTime} 开放",
            color = subColor,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SelectableInlinePill(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) BrandGreenSoft else Color.Transparent)
            .liquidPress(
                pressedScale = 0.96f,
                pressedAlpha = 0.9f,
                haptic = HapticType.TICK,
                onClick = onClick,
            )
            .padding(horizontal = 10.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = if (selected) BrandAccentText else InkMid,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Clip,
        )
    }
}

@Composable
private fun PeriodSegmentedBar(
    selected: GymTimePeriod,
    onSelect: (GymTimePeriod) -> Unit,
) {
    val trackBg = if (IsDark) Color(0xFF1C1D22) else Color(0xFFEBEDF2)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(trackBg)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        GymTimePeriod.entries.forEach { period ->
            val active = period == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(36.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (active) CardWhite else Color.Transparent)
                    .liquidPress(
                        pressedScale = 0.97f,
                        pressedAlpha = 0.92f,
                        haptic = HapticType.TICK,
                        onClick = { onSelect(period) },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = period.label,
                    color = if (active) BrandAccentText else InkMid,
                    fontSize = 14.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                )
            }
        }
    }
}

@Composable
private fun StartTimeGrid(
    options: List<GymStartTimeOption>,
    selectedStartTime: String?,
    onSelect: (GymStartTimeOption) -> Unit,
) {
    val rows = remember(options) { options.chunked(3) }
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        rows.forEach { row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                row.forEach { opt ->
                    val selected = opt.selectable && opt.startTime == selectedStartTime
                    StartTimeTile(
                        option = opt,
                        selected = selected,
                        onClick = { onSelect(opt) },
                        modifier = Modifier.weight(1f),
                    )
                }
                repeat(3 - row.size) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun StartTimeTile(
    option: GymStartTimeOption,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val disabledBg = if (IsDark) Color(0xFF1F2026) else Color(0xFFECEEF2)
    val bg = when {
        selected -> BrandGreen
        option.selectable -> CardWhite
        else -> disabledBg
    }
    val timeColor = when {
        selected -> BrandOnColor
        option.selectable -> InkDark
        else -> InkGray
    }
    val statusText = when {
        option.expired -> "已开始"
        option.availableCount > 0 -> "${option.availableCount} 场可约"
        else -> "无连续空场"
    }
    val statusColor = when {
        selected -> BrandOnColor.copy(alpha = 0.9f)
        option.selectable -> BrandAccentText
        else -> InkGray
    }

    Box(
        modifier = modifier
            .height(82.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(bg)
            .then(
                if (option.selectable) {
                    Modifier.liquidPress(
                        pressedScale = 0.96f,
                        pressedAlpha = 0.92f,
                        haptic = HapticType.TICK,
                        onClick = onClick,
                    )
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 8.dp, vertical = 10.dp),
    ) {
        if (selected) {
            Icon(
                Icons.Outlined.Check,
                contentDescription = "已选",
                tint = BrandOnColor,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(15.dp),
            )
        }
        Column(
            modifier = Modifier.align(Alignment.Center),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Text(
                text = option.startTime,
                color = timeColor,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = statusText,
                color = statusColor,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ViewModeToggle(
    mode: GymVenueViewMode,
    onChange: (GymVenueViewMode) -> Unit,
) {
    val trackBg = if (IsDark) Color(0xFF1C1D22) else Color(0xFFEBEDF2)
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(11.dp))
            .background(trackBg)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        listOf(GymVenueViewMode.FLOOR_PLAN to "平面图", GymVenueViewMode.LIST to "列表").forEach { (m, label) ->
            val active = mode == m
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (active) CardWhite else Color.Transparent)
                    .liquidPress(
                        pressedScale = 0.96f,
                        pressedAlpha = 0.9f,
                        haptic = HapticType.TICK,
                        onClick = { onChange(m) },
                    )
                    .padding(horizontal = 12.dp, vertical = 5.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    color = if (active) BrandAccentText else InkMid,
                    fontSize = 12.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                )
            }
        }
    }
}

@Composable
private fun VenueListCard(
    sport: GymSportType,
    available: List<GymVenueEvaluation>,
    unavailable: List<GymVenueEvaluation>,
    selectedVenueId: Int?,
    showUnavailable: Boolean,
    onToggleUnavailable: () -> Unit,
    onSelectVenue: (Int) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(CardWhite)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "可全程使用",
                color = InkDark,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Text("按编号排列", color = InkGray, fontSize = 12.sp)
        }

        if (available.isEmpty()) {
            Text(
                "当前时段暂无可全程使用的${if (sport == GymSportType.BADMINTON) "场地" else "球台"}",
                color = InkGray,
                fontSize = 13.sp,
                modifier = Modifier.padding(vertical = 8.dp),
            )
        } else {
            val rows = remember(available) { available.chunked(2) }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                rows.forEach { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        row.forEach { eval ->
                            val selected = eval.venue.id == selectedVenueId
                            val label = eval.venue.number?.let { "$it ${sport.unitSuffix}" } ?: eval.venue.name
                            val pos = GymBookingLogic.describePosition(sport, eval.venue.number)
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (selected) BrandGreen else if (IsDark) Color(0xFF23252C) else Color(0xFFF6F7FA))
                                    .then(
                                        if (!selected) {
                                            Modifier.border(
                                                BorderStroke(1.dp, BrandAccentText.copy(alpha = 0.25f)),
                                                RoundedCornerShape(12.dp),
                                            )
                                        } else {
                                            Modifier
                                        },
                                    )
                                    .liquidPress(
                                        pressedScale = 0.97f,
                                        pressedAlpha = 0.92f,
                                        haptic = HapticType.TICK,
                                        onClick = { onSelectVenue(eval.venue.id) },
                                    )
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        text = label,
                                        color = if (selected) BrandOnColor else InkDark,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    if (pos.isNotBlank()) {
                                        Text(
                                            text = pos,
                                            color = if (selected) BrandOnColor.copy(alpha = 0.85f) else InkGray,
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                if (selected) {
                                    Icon(
                                        Icons.Outlined.Check,
                                        contentDescription = "已选",
                                        tint = BrandOnColor,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }
                        }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }

        if (unavailable.isNotEmpty()) {
            HorizontalDivider(thickness = 0.5.dp, color = Hairline)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .liquidPress(onClick = onToggleUnavailable)
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "不可用的${if (sport == GymSportType.BADMINTON) "场地" else "球台"}",
                    color = InkMid,
                    fontSize = 13.sp,
                    modifier = Modifier.weight(1f),
                )
                Text("${unavailable.size} 个", color = InkGray, fontSize = 12.sp)
                Icon(
                    if (showUnavailable) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    contentDescription = null,
                    tint = InkGray,
                    modifier = Modifier.size(18.dp),
                )
            }
            if (showUnavailable) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    unavailable.forEach { eval ->
                        val label = eval.venue.number?.let { "$it ${sport.unitSuffix}" } ?: eval.venue.name
                        AdaptivePair(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (IsDark) Color(0xFF222328) else Color(0xFFF3F4F7))
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            leading = { Text(label, color = InkMid, fontSize = 13.sp, fontWeight = FontWeight.Medium) },
                        ) {
                            Text(eval.reason, color = InkGray, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GymBottomActionBar(
    primaryText: String,
    primaryDimmed: Boolean,
    secondaryText: String,
    buttonText: String,
    buttonEnabled: Boolean,
    navBarBottom: androidx.compose.ui.unit.Dp,
    onButtonClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(CardWhite),
    ) {
        HorizontalDivider(thickness = 0.5.dp, color = Hairline)
        AdaptiveCenteredContainer(maxWidth = 680.dp) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
                    .padding(bottom = navBarBottom),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = primaryText,
                        color = if (primaryDimmed) InkGray else InkDark,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = secondaryText,
                        color = InkMid,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Button(
                    onClick = onButtonClick,
                    enabled = buttonEnabled,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = BrandGreen,
                        contentColor = BrandOnColor,
                        disabledContainerColor = if (IsDark) Color(0xFF2B2D34) else Color(0xFFD6DAE3),
                        disabledContentColor = if (IsDark) InkGray else Color.White,
                    ),
                    contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
                    modifier = Modifier.height(46.dp),
                ) {
                    Text(buttonText, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
internal fun GymInfoStrip(
    message: String,
    onDismiss: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(BrandGreenSoft)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(Icons.Outlined.Info, contentDescription = null, tint = BrandAccentText, modifier = Modifier.size(16.dp))
        Text(
            text = message,
            color = BrandAccentText,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            modifier = Modifier.weight(1f),
        )
        Icon(
            Icons.Outlined.Close,
            contentDescription = "关闭提示",
            tint = BrandAccentText,
            modifier = Modifier
                .size(16.dp)
                .liquidPress(onClick = onDismiss),
        )
    }
}

@Composable
internal fun GymStatusNoticeCard(
    title: String,
    message: String,
    isError: Boolean,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val bg = when {
        isError -> if (IsDark) Color(0xFF331B1B) else Color(0xFFFDF2F2)
        else -> if (IsDark) Color(0xFF2A2418) else Color(0xFFFFF8EC)
    }
    val tint = if (isError) Color(0xFFD93025) else if (IsDark) Color(0xFFFBBF24) else Color(0xFFB45309)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(Icons.Outlined.ErrorOutline, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
            Text(title, color = tint, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            if (!actionLabel.isNullOrBlank() && onAction != null) {
                Text(
                    text = actionLabel,
                    color = BrandAccentText,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .liquidPress(onClick = onAction)
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                )
            }
        }
        Text(message, color = InkMid, fontSize = 12.sp, lineHeight = 17.sp)
    }
}

@Composable
internal fun GymErrorRetryCard(
    message: String,
    authRequired: Boolean,
    onRetry: () -> Unit,
    onOpenVerify: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(CardWhite)
            .padding(horizontal = 16.dp, vertical = 22.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = message,
            color = InkMid,
            fontSize = 13.sp,
            lineHeight = 19.sp,
            textAlign = TextAlign.Center,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (authRequired) {
                Button(
                    onClick = onOpenVerify,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = BrandGreen,
                        contentColor = BrandOnColor,
                    ),
                ) {
                    Text("网页认证", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            OutlinedButton(
                onClick = onRetry,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, Hairline),
            ) {
                Text("重试", color = InkDark, fontSize = 13.sp)
            }
        }
    }
}
