package top.kiespro.stdu.ui.misc

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Widgets
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import top.kiespro.stdu.data.academic.StduAcademicClient
import top.kiespro.stdu.data.academic.TermCalculator
import top.kiespro.stdu.data.campusnet.CampusNetConnectionStatus
import top.kiespro.stdu.data.food.FoodWheelScope
import top.kiespro.stdu.data.food.LongshanFoodRules
import top.kiespro.stdu.data.gym.StduGymClient
import top.kiespro.stdu.data.model.MiscEntryId
import top.kiespro.stdu.data.model.MiscLayoutPolicy
import top.kiespro.stdu.data.model.campusById
import top.kiespro.stdu.ui.LocalOpenIdentityQr
import top.kiespro.stdu.ui.MainViewModel
import top.kiespro.stdu.ui.adaptive.AdaptiveCenteredContainer
import top.kiespro.stdu.ui.adaptive.LocalAdaptiveLayout
import top.kiespro.stdu.ui.campusnet.CampusNetPanel
import top.kiespro.stdu.ui.campusmap.CampusMapPanel
import top.kiespro.stdu.data.campusmap.MapCampus
import top.kiespro.stdu.ui.campusnet.CampusNetUiState
import top.kiespro.stdu.ui.campusnet.CampusNetViewModel
import top.kiespro.stdu.ui.card.CampusCardPanel
import top.kiespro.stdu.ui.card.CampusCardViewModel
import top.kiespro.stdu.ui.ekta.EktaCreditScreen
import top.kiespro.stdu.ui.ekta.EktaPanel
import top.kiespro.stdu.ui.ekta.EktaViewModel
import top.kiespro.stdu.ui.gym.GymBookingScreen
import top.kiespro.stdu.ui.gym.GymViewModel
import top.kiespro.stdu.ui.glass.HapticType
import top.kiespro.stdu.ui.glass.liquidPress
import top.kiespro.stdu.ui.login.StduWebLoginDialog
import top.kiespro.stdu.ui.navigation.LocalPageActive
import top.kiespro.stdu.ui.navigation.PageStack
import top.kiespro.stdu.ui.outing.OutingPanel
import top.kiespro.stdu.ui.outing.OutingViewModel
import top.kiespro.stdu.ui.profile.*
import top.kiespro.stdu.ui.scanner.QrScannerContract
import top.kiespro.stdu.ui.theme.BrandAccentText
import top.kiespro.stdu.ui.theme.BrandGreenSoft
import top.kiespro.stdu.ui.theme.BrandIcon
import top.kiespro.stdu.ui.theme.CardWhite
import top.kiespro.stdu.ui.theme.Hairline
import top.kiespro.stdu.ui.theme.InkDark
import top.kiespro.stdu.ui.theme.InkGray
import top.kiespro.stdu.ui.theme.InkMid
import top.kiespro.stdu.ui.theme.IsDark
import top.kiespro.stdu.ui.theme.SheetColor
import top.kiespro.stdu.ui.theme.appBackground
import java.net.URLEncoder
import java.util.Locale

internal object EktaDeepLink {
    var pendingOpen by mutableStateOf(false)
}

internal object CampusNetDeepLink {
    var pendingOpen by mutableStateOf(false)
    var panelActive by mutableStateOf(false)
}

internal enum class MiscPage(val title: String, val parent: MiscPage? = null) {
    HOME("杂项"),
    CUSTOMIZE("杂项入口与排序"),
    EMPTY_CLASSROOM("空教室"),
    GRADES("成绩查询"),
    EXAMS("考试查询"),
    EKTA("第二课堂"),
    EKTA_CREDIT("诚信管理", EKTA),
    JWC_INFO("讯息"),
    LIBRARY("图书系统"),
    CAMPUS_CARD("校园卡"),
    OUTING("龙山外出登记"),
    CAMPUS_NET("校园网认证"),
    CAMPUS_MAP("校园室内导航"),
    GYM_BOOKING("体育馆预约"),
    FOOD_WHEEL("随机吃什么"),
}

private fun MiscEntryId.toMiscPageOrNull(): MiscPage? = when (this) {
    MiscEntryId.EMPTY_CLASSROOM -> MiscPage.EMPTY_CLASSROOM
    MiscEntryId.GRADES -> MiscPage.GRADES
    MiscEntryId.EXAMS -> MiscPage.EXAMS
    MiscEntryId.EKTA -> MiscPage.EKTA
    MiscEntryId.JWC_INFO -> MiscPage.JWC_INFO
    MiscEntryId.OUTING -> MiscPage.OUTING
    MiscEntryId.CAMPUS_NET -> MiscPage.CAMPUS_NET
    MiscEntryId.CAMPUS_MAP -> MiscPage.CAMPUS_MAP
    MiscEntryId.GYM_BOOKING -> MiscPage.GYM_BOOKING
    MiscEntryId.FOOD_WHEEL -> MiscPage.FOOD_WHEEL
    MiscEntryId.LIBRARY -> MiscPage.LIBRARY
    MiscEntryId.CAMPUS_CARD -> MiscPage.CAMPUS_CARD
    MiscEntryId.IDENTITY_QR -> null
}

@Composable
fun MiscScreen(
    mainViewModel: MainViewModel,
    miscViewModel: MiscViewModel,
    cardViewModel: CampusCardViewModel,
    outingViewModel: OutingViewModel,
    ektaViewModel: EktaViewModel,
    campusNetViewModel: CampusNetViewModel,
    gymViewModel: GymViewModel,
) {
    val adaptive = LocalAdaptiveLayout.current
    val useMasterDetail = adaptive.useMasterDetail
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val mainState by mainViewModel.state.collectAsStateWithLifecycle()
    val miscState by miscViewModel.state.collectAsStateWithLifecycle()
    val news by miscViewModel.news.collectAsStateWithLifecycle()
    val reminderChannels = mainState.settings.newsReminderChannels()
    var showNewsSettings by rememberSaveable { mutableStateOf(false) }
    val cardState by cardViewModel.state.collectAsStateWithLifecycle()
    val outingState by outingViewModel.state.collectAsStateWithLifecycle()
    val ektaState by ektaViewModel.state.collectAsStateWithLifecycle()
    val campusNetState by campusNetViewModel.state.collectAsStateWithLifecycle()
    val gymState by gymViewModel.state.collectAsStateWithLifecycle()
    val openIdentityQr = LocalOpenIdentityQr.current
    var showPortalVerify by rememberSaveable { mutableStateOf(false) }
    var showGymVerify by rememberSaveable { mutableStateOf(false) }
    var xgxtVerifyUrl by rememberSaveable { mutableStateOf<String?>(null) }
    var showEktaLogoutConfirm by rememberSaveable { mutableStateOf(false) }
    val ektaQrLauncher = rememberLauncherForActivityResult(QrScannerContract()) { raw ->
        if (!raw.isNullOrBlank()) {
            ektaViewModel.handleQrScanResult(raw)
        }
    }
    val currentTerm = mainState.term ?: TermCalculator.autoTerm()
    val account = mainState.settings.account
    val exams = if (miscState.examAccount == account) miscState.exams else emptyMap()
    val scheduleHasLongshan = mainState.schedule?.courses?.takeIf { it.isNotEmpty() }?.any { "龙山" in it.campus }
    val preferredCampusId = mainState.settings.effectiveCampusId(scheduleHasLongshan)
    val preferredCampus = campusById(preferredCampusId)

    LaunchedEffect(account, currentTerm, preferredCampusId) {
        miscViewModel.enter(
            currentTerm = currentTerm,
            currentWeek = mainState.week,
            preferredCampusId = preferredCampusId,
        )
        ektaViewModel.refreshEntryMetaIfLoggedIn()
    }
    LaunchedEffect(account, currentTerm) {
        miscViewModel.loadExams(account, currentTerm)
    }
    LaunchedEffect(reminderChannels.isNotEmpty()) {
        if (reminderChannels.isNotEmpty() && mainState.settings.legalAccepted) miscViewModel.refreshNews()
    }

    val pageStateHolder = rememberSaveableStateHolder()
    var stack by rememberSaveable { mutableStateOf(listOf(MiscPage.HOME.name)) }
    val currentPage = remember(stack) {
        runCatching { MiscPage.valueOf(stack.lastOrNull() ?: MiscPage.HOME.name) }.getOrDefault(MiscPage.HOME)
    }
    val foodWheelVisible = remember(mainState.settings.miscVisibilityOverrides, preferredCampusId) {
        MiscLayoutPolicy.isVisible(MiscEntryId.FOOD_WHEEL, preferredCampusId, mainState.settings.miscVisibilityOverrides)
    }
    LaunchedEffect(foodWheelVisible) {
        if (!foodWheelVisible && MiscPage.FOOD_WHEEL.name in stack) {
            stack = stack.filterNot { it == MiscPage.FOOD_WHEEL.name }.ifEmpty { listOf(MiscPage.HOME.name) }
        }
    }
    val gymVisible = remember(mainState.settings.miscVisibilityOverrides, preferredCampusId) {
        MiscLayoutPolicy.isVisible(MiscEntryId.GYM_BOOKING, preferredCampusId, mainState.settings.miscVisibilityOverrides)
    }
    LaunchedEffect(gymVisible) {
        if (!gymVisible) {
            if (MiscPage.GYM_BOOKING.name in stack) {
                stack = stack.filterNot { it == MiscPage.GYM_BOOKING.name }.ifEmpty { listOf(MiscPage.HOME.name) }
            }
            gymViewModel.resetSelectionOnLeave()
        }
    }
    fun go(next: MiscPage) {
        // Restore a map across rotation, but start each new visit on the user's preferred campus.
        if (next == MiscPage.CAMPUS_MAP && currentPage != next) pageStateHolder.removeState(next.name)
        if (currentPage.parent == next) {
            stack = stack.dropLast(1)
        } else if (useMasterDetail && next.parent == null) {
            stack = if (next == MiscPage.HOME) {
                listOf(MiscPage.HOME.name)
            } else {
                listOf(MiscPage.HOME.name, next.name)
            }
        } else if (stack.lastOrNull() != next.name) {
            stack = stack + next.name
        }
    }
    fun back() {
        if (stack.size > 1) stack = stack.dropLast(1)
    }
    LaunchedEffect(EktaDeepLink.pendingOpen) {
        if (EktaDeepLink.pendingOpen) {
            EktaDeepLink.pendingOpen = false
            go(MiscPage.EKTA)
        }
    }
    LaunchedEffect(CampusNetDeepLink.pendingOpen) {
        if (CampusNetDeepLink.pendingOpen) {
            CampusNetDeepLink.pendingOpen = false
            go(MiscPage.CAMPUS_NET)
        }
    }

    val compactMisc = mainState.settings.compactMiscLayout
    val sectionOrder = mainState.settings.miscSectionOrder
    val entryOrder = mainState.settings.miscEntryOrder
    val visibilityOverrides = mainState.settings.miscVisibilityOverrides
    LaunchedEffect(visibilityOverrides, currentPage) {
        if (currentPage == MiscPage.JWC_INFO && visibilityOverrides[MiscEntryId.JWC_INFO.id] == false) back()
    }
    val openCanteenCount = remember(miscState.foodWheelAllShops) {
        LongshanFoodRules.countOpenShops(
            miscState.foodWheelAllShops,
            FoodWheelScope.CANTEEN_F1_F2,
        )
    }
    val visibleGroups = remember(sectionOrder, entryOrder, visibilityOverrides, preferredCampusId) {
        MiscLayoutPolicy.groupedVisibleEntries(
            customSectionOrder = sectionOrder,
            customEntryOrder = entryOrder,
            campusId = preferredCampusId,
            overrides = visibilityOverrides,
        )
    }

    @Composable
    fun MiscHomePane(selectedPage: MiscPage?, twoPane: Boolean) {
        fun desc(text: String): String? = if (compactMisc) null else text

        @Composable
        fun MiscEntryRow(entry: MiscEntryId, divider: Boolean) {
            val selected = twoPane && entry.toMiscPageOrNull() == selectedPage
            when (entry) {
                MiscEntryId.EMPTY_CLASSROOM -> MiscSelectableEntryRow(
                    title = entry.title,
                    icon = miscEntryIcon(entry),
                    subtitle = desc("直接展示${preferredCampus.shortName}当前时段全部空闲教室"),
                    value = preferredCampus.shortName,
                    compact = compactMisc,
                    selected = selected,
                    divider = divider,
                ) { go(MiscPage.EMPTY_CLASSROOM) }

                MiscEntryId.GRADES -> MiscSelectableEntryRow(
                    title = entry.title,
                    icon = miscEntryIcon(entry),
                    subtitle = desc("正方教务各学期成绩、绩点与加权均分"),
                    value = if (miscState.grades.isNotEmpty()) "${miscState.grades.size} 门" else null,
                    compact = compactMisc,
                    selected = selected,
                    divider = divider,
                ) { go(MiscPage.GRADES) }

                MiscEntryId.EXAMS -> MiscSelectableEntryRow(
                    title = entry.title,
                    icon = miscEntryIcon(entry),
                    subtitle = desc("正方教务考试时间、考场与座位号"),
                    value = examEntryText(exams[currentTerm]),
                    compact = compactMisc,
                    selected = selected,
                    divider = divider,
                ) { go(MiscPage.EXAMS) }

                MiscEntryId.EKTA -> {
                    val unattended = ektaState.registrationSummary.unattendedCount
                    MiscSelectableEntryRow(
                        title = entry.title,
                        icon = miscEntryIcon(entry),
                        subtitle = desc("五育学时成绩单、已报名活动、扫码签到、诚信申诉与奖励申报"),
                        value = when {
                            ektaState.showNoticeRedDot && ektaState.serverUnreadNotices > 0 ->
                                "${ektaState.serverUnreadNotices} 条新通知"
                            unattended > 0 -> "$unattended 场未参加"
                            ektaState.profile != null -> {
                                val h = "%.2f".format(Locale.US, ektaState.profile!!.hours).trimEnd('0').trimEnd('.')
                                "$h 学时"
                            }
                            ektaState.loggedIn -> "已登录"
                            else -> null
                        },
                        valueColor = if (unattended > 0 || ektaState.showNoticeRedDot) BrandAccentText else InkGray,
                        compact = compactMisc,
                        selected = selected,
                        divider = divider,
                    ) { go(MiscPage.EKTA) }
                }

                MiscEntryId.JWC_INFO -> {
                    val count = news.feed.unreadCount(reminderChannels)
                    MiscSelectableEntryRow(
                        title = entry.title,
                        icon = miscEntryIcon(entry),
                        subtitle = desc("新闻动态、教学相关"),
                        value = if (count > 0) "$count 条待读" else null,
                        valueColor = BrandAccentText,
                        compact = compactMisc,
                        selected = selected,
                        divider = divider,
                    ) { go(MiscPage.JWC_INFO) }
                }

                MiscEntryId.OUTING -> MiscSelectableEntryRow(
                    title = entry.title,
                    icon = miscEntryIcon(entry),
                    subtitle = desc("当日外出快速报备，自动获得龙山及校本部门禁权限"),
                    value = outingState.records.firstOrNull()?.let { rec ->
                        listOf(rec.departTime.take(5), rec.returnTime.take(5))
                            .filter { it.isNotBlank() }
                            .joinToString("–")
                            .takeIf { it.isNotBlank() }
                    },
                    compact = compactMisc,
                    selected = selected,
                    divider = divider,
                ) { go(MiscPage.OUTING) }

                MiscEntryId.CAMPUS_NET -> MiscSelectableEntryRow(
                    title = entry.title,
                    icon = miscEntryIcon(entry),
                    subtitle = desc("校园网一键认证、流量统计与在线设备管理"),
                    value = campusNetEntryValue(campusNetState),
                    valueColor = campusNetEntryValueColor(campusNetState),
                    compact = compactMisc,
                    selected = selected,
                    divider = divider,
                ) { go(MiscPage.CAMPUS_NET) }

                MiscEntryId.CAMPUS_MAP -> MiscSelectableEntryRow(
                    title = entry.title,
                    icon = miscEntryIcon(entry),
                    subtitle = desc("离线查教室、看楼层图、规划路线，可切换校区"),
                    value = MapCampus.fromId(preferredCampusId).title,
                    compact = compactMisc,
                    selected = selected,
                    divider = divider,
                ) { go(MiscPage.CAMPUS_MAP) }

                MiscEntryId.GYM_BOOKING -> MiscSelectableEntryRow(
                    title = entry.title,
                    icon = miscEntryIcon(entry),
                    subtitle = desc("查空闲时段，按平面图预约羽毛球与乒乓球场地"),
                    value = if (gymState.upcomingReservations.isNotEmpty()) {
                        "待到场 ${gymState.upcomingReservations.size} 场"
                    } else {
                        "校本部"
                    },
                    valueColor = if (gymState.upcomingReservations.isNotEmpty()) BrandAccentText else InkGray,
                    compact = compactMisc,
                    selected = selected,
                    divider = divider,
                ) { go(MiscPage.GYM_BOOKING) }

                MiscEntryId.FOOD_WHEEL -> MiscSelectableEntryRow(
                    title = entry.title,
                    icon = miscEntryIcon(entry),
                    subtitle = desc("龙山食堂一二楼与周边营业商户实时同步，转出下一顿"),
                    value = if (openCanteenCount > 0) "$openCanteenCount 家营业" else "去转一下",
                    compact = compactMisc,
                    selected = selected,
                    divider = divider,
                ) { go(MiscPage.FOOD_WHEEL) }

                MiscEntryId.LIBRARY -> MiscSelectableEntryRow(
                    title = entry.title,
                    icon = miscEntryIcon(entry),
                    subtitle = desc("馆藏书目查询与借阅统计"),
                    value = miscState.libraryStats?.let { "在借 ${it.borrowCount} 册" },
                    compact = compactMisc,
                    selected = selected,
                    divider = divider,
                ) { go(MiscPage.LIBRARY) }

                MiscEntryId.CAMPUS_CARD -> MiscSelectableEntryRow(
                    title = entry.title,
                    icon = miscEntryIcon(entry),
                    subtitle = desc("门户公网直查余额、消费流水与近 6 月趋势"),
                    value = cardState.info?.let { "¥${String.format(Locale.US, "%.2f", it.balance)}" },
                    compact = compactMisc,
                    selected = selected,
                    divider = divider,
                ) { go(MiscPage.CAMPUS_CARD) }

                MiscEntryId.IDENTITY_QR -> MiscSelectableEntryRow(
                    title = entry.title,
                    icon = miscEntryIcon(entry),
                    subtitle = desc("随行校园门禁二维码，一次绑定离线秒开"),
                    value = if (cardState.identityProfile != null) "已绑定" else "去绑定",
                    compact = compactMisc,
                    selected = false,
                    divider = divider,
                ) { openIdentityQr() }
            }
        }

        val customizeActive = twoPane && selectedPage == MiscPage.CUSTOMIZE
        Column(
            Modifier
                .fillMaxSize()
                .background(appBackground())
                .statusBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(
                    top = if (adaptive.isCompactHeight) 4.dp else 8.dp,
                    bottom = adaptive.bottomBarInset + navBarBottom,
                ),
            verticalArrangement = Arrangement.spacedBy(if (compactMisc) 10.dp else 16.dp),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = if (compactMisc || adaptive.isCompactHeight) 42.dp else 48.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    MiscPage.HOME.title,
                    color = InkDark,
                    fontSize = if (adaptive.isCompactHeight) 24.sp else 28.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                Row(
                    Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(if (customizeActive) BrandGreenSoft else CardWhite)
                        .liquidPress(
                            pressedScale = 0.95f,
                            pressedAlpha = 0.9f,
                            haptic = HapticType.TAP,
                        ) { go(MiscPage.CUSTOMIZE) }
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(
                        Icons.Outlined.Tune,
                        contentDescription = "编辑杂项入口与排序",
                        tint = BrandAccentText,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        "编辑",
                        color = if (customizeActive) BrandAccentText else InkDark,
                        fontSize = 13.sp,
                        fontWeight = if (customizeActive) FontWeight.SemiBold else FontWeight.Medium,
                    )
                }
            }

            if (visibleGroups.isEmpty()) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(if (compactMisc) 14.dp else 16.dp))
                        .background(CardWhite)
                        .padding(horizontal = 16.dp, vertical = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("已隐藏全部杂项入口", color = InkDark, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Text("点右上角「编辑」可重新显示，或一键恢复默认。", color = InkMid, fontSize = 12.sp)
                    TextButton(onClick = mainViewModel::resetMiscLayout) {
                        Text("恢复默认", color = BrandAccentText, fontWeight = FontWeight.SemiBold)
                    }
                }
            } else {
                visibleGroups.forEach { (section, entries) ->
                    Column {
                        Text(
                            section.title,
                            color = InkGray,
                            fontSize = if (compactMisc) 12.sp else 13.sp,
                            modifier = Modifier.padding(
                                start = 4.dp,
                                top = if (compactMisc) 0.dp else 4.dp,
                                bottom = if (compactMisc) 4.dp else 8.dp,
                            ),
                        )
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(if (compactMisc) 14.dp else 16.dp))
                                .background(CardWhite),
                        ) {
                            entries.forEachIndexed { idx, entry ->
                                MiscEntryRow(entry, divider = idx < entries.lastIndex)
                            }
                        }
                    }
                }
            }
            SettingsHint("默认校区可在「我的 → 所在校区」中切换；快递取件已移至「服务 → 快递」。")
        }
    }

    @Composable
    fun MiscDetailContent(page: MiscPage, showBack: Boolean) {
        val backAction: (() -> Unit)? = if (showBack) ::back else null
        when (page) {
            MiscPage.HOME -> Unit
            MiscPage.JWC_INFO -> {
                LaunchedEffect(Unit) { miscViewModel.refreshNews() }
                val refresh: () -> Unit = { miscViewModel.refreshNews(force = true) }
                MiscSubPage(
                    title = page.title,
                    onBack = backAction,
                    trailing = {
                        IconButton(onClick = { showNewsSettings = true }) {
                            Icon(
                                if (reminderChannels.isEmpty()) Icons.Outlined.NotificationsOff else Icons.Outlined.Notifications,
                                "设置讯息待读提醒", tint = InkDark, modifier = Modifier.size(22.dp),
                            )
                        }
                        IconButton(onClick = refresh, enabled = !news.refreshing) {
                            Icon(Icons.Outlined.Refresh, "刷新讯息", tint = InkDark, modifier = Modifier.size(22.dp))
                        }
                    },
                ) {
                    JwcNewsPanel(news, reminderChannels, miscViewModel::markNewsRead, refresh)
                }
            }
            MiscPage.CAMPUS_MAP -> CampusMapPanel(MapCampus.fromId(preferredCampusId), onBack = backAction)
            MiscPage.GYM_BOOKING -> {
                LaunchedEffect(mainState.settings.account) {
                    gymViewModel.enter(mainState.settings.account)
                }
                GymBookingScreen(
                    state = gymState,
                    viewModel = gymViewModel,
                    onBack = backAction,
                    onOpenGymVerify = { showGymVerify = true },
                )
            }
            MiscPage.CUSTOMIZE -> {
                MiscLayoutEditorPage(
                    customSectionOrder = mainState.settings.miscSectionOrder,
                    customEntryOrder = mainState.settings.miscEntryOrder,
                    visibilityOverrides = mainState.settings.miscVisibilityOverrides,
                    campusId = preferredCampusId,
                    onBack = ::back,
                    onSectionOrderChange = mainViewModel::setMiscSectionOrder,
                    onEntryOrderChange = mainViewModel::setMiscEntryOrder,
                    onToggleVisible = { entry, visible ->
                        mainViewModel.setMiscEntryVisible(entry, visible, preferredCampusId)
                    },
                    onReset = mainViewModel::resetMiscLayout,
                )
            }

            MiscPage.EMPTY_CLASSROOM -> {
                LaunchedEffect(currentTerm, preferredCampusId) {
                    miscViewModel.ensureEmptyClassroomsLoaded(currentTerm)
                }
                MiscSubPage(
                    title = page.title,
                    onBack = backAction,
                    trailing = {
                        IconButton(
                            onClick = { miscViewModel.queryEmptyClassrooms(currentTerm, forceRefresh = true) },
                            enabled = !miscState.roomsLoading,
                        ) {
                            Icon(Icons.Outlined.Refresh, "刷新", tint = InkDark, modifier = Modifier.size(22.dp))
                        }
                    },
                ) {
                    EmptyClassroomPanel(
                        state = miscState,
                        currentTerm = currentTerm,
                        maxWeeks = mainState.settings.termWeeks,
                        onSelectCampus = { miscViewModel.selectCampus(it, currentTerm) },
                        onSelectBuildingName = miscViewModel::selectBuildingName,
                        onSelectRoomType = { miscViewModel.selectRoomType(it, currentTerm) },
                        onSelectWeek = { miscViewModel.selectRoomWeek(it, mainState.settings.termWeeks, currentTerm) },
                        onSelectDay = { miscViewModel.selectRoomDay(it, currentTerm) },
                        onTogglePeriod = { miscViewModel.togglePeriod(it, currentTerm) },
                        onSetPeriods = { miscViewModel.setPeriods(it, currentTerm) },
                        onKeywordChange = miscViewModel::setRoomKeyword,
                        onToggleSortByFreeDuration = miscViewModel::toggleSortRoomsByFreeDuration,
                        onRetryFreeSpans = { miscViewModel.queryEmptyClassrooms(currentTerm) },
                    )
                }
            }

            MiscPage.GRADES -> {
                MiscSubPage(
                    title = page.title,
                    onBack = backAction,
                ) {
                    GradesPanel(
                        state = miscState,
                        onRefresh = miscViewModel::refreshGrades,
                        onSelectTerm = miscViewModel::selectGradeTerm,
                    )
                }
            }

            MiscPage.EXAMS -> {
                var term by remember(account, currentTerm) { mutableStateOf(currentTerm) }
                val state = exams[term] ?: ExamUiState(loading = true)
                LaunchedEffect(account, term) {
                    miscViewModel.loadExams(account, term)
                }
                MiscSubPage(
                    title = page.title,
                    onBack = backAction,
                    trailing = {
                        IconButton(
                            onClick = { miscViewModel.loadExams(account, term, force = true) },
                            enabled = !state.loading,
                        ) {
                            Icon(Icons.Outlined.Refresh, "刷新考试安排", tint = InkDark, modifier = Modifier.size(22.dp))
                        }
                    },
                ) {
                    ExamsPanel(
                        state = state,
                        term = term,
                        currentTerm = currentTerm,
                        onSelectTerm = { term = it },
                    )
                }
            }

            MiscPage.EKTA -> {
                LaunchedEffect(Unit) {
                    ektaViewModel.enter()
                }
                val launchEktaQr = {
                    ektaQrLauncher.launch("对准第二课堂签到 / 签退二维码即可自动识别")
                }
                MiscSubPage(
                    title = page.title,
                    onBack = backAction,
                    trailing = if (ektaState.loggedIn) {
                        {
                            IconButton(
                                onClick = launchEktaQr,
                                enabled = !ektaState.qrSubmitting,
                            ) {
                                Icon(Icons.Outlined.QrCodeScanner, "扫码签到/签退", tint = InkDark, modifier = Modifier.size(22.dp))
                            }
                            IconButton(onClick = ektaViewModel::openNotices) {
                                Box {
                                    Icon(Icons.Outlined.Notifications, "二课通知", tint = InkDark, modifier = Modifier.size(22.dp))
                                    if (ektaState.showNoticeRedDot) {
                                        Box(
                                            Modifier
                                                .align(Alignment.TopEnd)
                                                .size(8.dp)
                                                .clip(CircleShape)
                                                .background(Color(0xFFE53935)),
                                        )
                                    }
                                }
                            }
                            IconButton(
                                onClick = ektaViewModel::refreshCurrentTab,
                                enabled = !ektaState.activeTabBusy,
                            ) {
                                Icon(Icons.Outlined.Refresh, "刷新第二课堂", tint = InkDark, modifier = Modifier.size(22.dp))
                            }
                            IconButton(onClick = { showEktaLogoutConfirm = true }) {
                                Icon(Icons.AutoMirrored.Outlined.Logout, "退出第二课堂", tint = InkDark, modifier = Modifier.size(22.dp))
                            }
                        }
                    } else null,
                ) {
                    EktaPanel(
                        state = ektaState,
                        viewModel = ektaViewModel,
                        onLaunchQrScan = launchEktaQr,
                        onOpenCredit = { go(MiscPage.EKTA_CREDIT) },
                    )
                }
            }

            MiscPage.EKTA_CREDIT -> {
                LaunchedEffect(currentPage, ektaState.hydrated, ektaState.loggedIn) {
                    if (currentPage == page && !ektaState.loggedIn) {
                        if (!ektaState.hydrated) ektaViewModel.enter() else back()
                    }
                }
                MiscSubPage(title = page.title, onBack = ::back) {
                    if (ektaState.loggedIn) EktaCreditScreen(ektaState, ektaViewModel)
                }
            }

            MiscPage.LIBRARY -> {
                LaunchedEffect(mainState.settings.account) {
                    miscViewModel.ensureLibraryEntered()
                }
                MiscSubPage(
                    title = page.title,
                    onBack = backAction,
                    trailing = {
                        IconButton(
                            onClick = miscViewModel::refreshLibraryStats,
                            enabled = !miscState.libraryStatsLoading,
                        ) {
                            Icon(Icons.Outlined.Refresh, "刷新借阅统计", tint = InkDark, modifier = Modifier.size(22.dp))
                        }
                    },
                ) {
                    LibraryPanel(
                        state = miscState,
                        onRefreshStats = miscViewModel::refreshLibraryStats,
                        onKeywordChange = miscViewModel::setLibraryKeyword,
                        onSearch = miscViewModel::searchLibrary,
                        onSelectField = miscViewModel::selectLibraryField,
                        onSelectCampusScope = miscViewModel::selectLibraryCampusScope,
                        onSelectLocation = miscViewModel::selectLibraryLocation,
                        onSelectDocType = miscViewModel::selectLibraryDocType,
                        onSelectSortField = miscViewModel::selectLibrarySortField,
                        onLoadMore = miscViewModel::loadMoreLibrary,
                        onOpenBook = miscViewModel::openBookHoldings,
                        onDismissBook = miscViewModel::dismissBookHoldings,
                    )
                }
            }

            MiscPage.CAMPUS_CARD -> {
                LaunchedEffect(mainState.settings.account) {
                    cardViewModel.ensureEntered(mainState.settings.account)
                }
                MiscSubPage(
                    title = page.title,
                    onBack = backAction,
                    trailing = {
                        IconButton(onClick = openIdentityQr) {
                            Icon(Icons.Outlined.QrCode2, "门禁身份码", tint = InkDark, modifier = Modifier.size(22.dp))
                        }
                        IconButton(
                            onClick = cardViewModel::refreshAll,
                            enabled = !cardState.loading,
                        ) {
                            Icon(Icons.Outlined.Refresh, "刷新校园卡", tint = InkDark, modifier = Modifier.size(22.dp))
                        }
                    },
                ) {
                    CampusCardPanel(
                        state = cardState,
                        onRefresh = cardViewModel::refreshAll,
                        onOpenIdentityQr = openIdentityQr,
                        onOpenPortalVerify = { showPortalVerify = true },
                        onSelectTrendMonths = cardViewModel::selectTrendMonths,
                        onSelectRangeDays = cardViewModel::selectRangeDays,
                        onSelectTransactionType = cardViewModel::selectTransactionType,
                        onLoadMoreTransactions = cardViewModel::loadMoreTransactions,
                    )
                }
            }

            MiscPage.OUTING -> {
                LaunchedEffect(mainState.settings.account) {
                    outingViewModel.enter(mainState.settings.account)
                }
                MiscSubPage(
                    title = page.title,
                    onBack = backAction,
                    trailing = {
                        IconButton(onClick = openIdentityQr) {
                            Icon(Icons.Outlined.QrCode2, "门禁身份码", tint = InkDark, modifier = Modifier.size(22.dp))
                        }
                        IconButton(
                            onClick = outingViewModel::refreshAll,
                            enabled = !outingState.loading,
                        ) {
                            Icon(Icons.Outlined.Refresh, "刷新表单", tint = InkDark, modifier = Modifier.size(22.dp))
                        }
                    },
                ) {
                    OutingPanel(
                        state = outingState,
                        onRefresh = outingViewModel::refreshAll,
                        onOpenXgxtVerify = {
                            xgxtVerifyUrl = "${StduAcademicClient.SSO_XGXT_URL}?service=${URLEncoder.encode("https://xgxt.stdu.edu.cn/information/1/wcdj", "UTF-8")}"
                        },
                        onOpenLeaveApply = { leaveUrl ->
                            xgxtVerifyUrl = "${StduAcademicClient.SSO_XGXT_URL}?service=${URLEncoder.encode(leaveUrl, "UTF-8")}"
                        },
                        onOpenIdentityQr = openIdentityQr,
                        onSelectPreset = outingViewModel::applyPreset,
                        onSavePreset = outingViewModel::saveCurrentAsPreset,
                        onDeletePreset = outingViewModel::deletePreset,
                        onDepartTimeChange = outingViewModel::setDepartTime,
                        onReturnTimeChange = outingViewModel::setReturnTime,
                        onQuickDuration = outingViewModel::applyQuickDuration,
                        onReturnBeforeCurfew = outingViewModel::applyReturnBeforeCurfew,
                        onReasonChange = outingViewModel::setReason,
                        onDestinationChange = outingViewModel::setDestination,
                        onSubmit = outingViewModel::submit,
                        onDismissSubmitSuccess = outingViewModel::dismissSubmitSuccess,
                    )
                }
            }

            MiscPage.CAMPUS_NET -> {
                val isPageActive = LocalPageActive.current
                DisposableEffect(isPageActive) {
                    CampusNetDeepLink.panelActive = isPageActive
                    onDispose { CampusNetDeepLink.panelActive = false }
                }
                LaunchedEffect(isPageActive) {
                    if (isPageActive) campusNetViewModel.enterPanel()
                }
                MiscSubPage(
                    title = page.title,
                    onBack = backAction,
                    trailing = {
                        IconButton(
                            onClick = { campusNetViewModel.refresh(fetchUcenter = true) },
                            enabled = !campusNetState.loading && !campusNetState.authBusy,
                        ) {
                            Icon(Icons.Outlined.Refresh, "刷新校园网状态", tint = InkDark, modifier = Modifier.size(22.dp))
                        }
                    },
                ) {
                    CampusNetPanel(
                        state = campusNetState,
                        onRefresh = { campusNetViewModel.refresh(fetchUcenter = true) },
                        onLogin = { campusNetViewModel.login(userConfirmedUnlock = false) },
                        onConfirmUnlockAndRetry = campusNetViewModel::confirmUnlockAndRetry,
                        onLogout = campusNetViewModel::logoutCurrent,
                        onKickDevice = campusNetViewModel::kickDevice,
                        onSaveCredentials = { netAccount, netPassword, gateway, loginAfterSave ->
                            campusNetViewModel.saveCredentials(netAccount, netPassword, gateway, loginAfterSave)
                        },
                        onConfirmSelection = campusNetViewModel::confirmSelection,
                        onDismissSelection = campusNetViewModel::dismissSelectionPrompt,
                        onClearFeedback = campusNetViewModel::clearFeedback,
                    )
                }
            }

            MiscPage.FOOD_WHEEL -> {
                val isPageActive = LocalPageActive.current
                LaunchedEffect(isPageActive) {
                    if (isPageActive) miscViewModel.refreshFoodWheel()
                }
                MiscSubPage(
                    title = page.title,
                    onBack = backAction,
                    trailing = {
                        IconButton(
                            onClick = miscViewModel::refreshFoodWheel,
                            enabled = !miscState.foodWheelLoading,
                        ) {
                            Icon(Icons.Outlined.Refresh, "刷新商户", tint = InkDark, modifier = Modifier.size(22.dp))
                        }
                    },
                ) {
                    FoodWheelPanel(
                        state = miscState,
                        onRefresh = miscViewModel::refreshFoodWheel,
                        onSelectScope = miscViewModel::selectFoodWheelScope,
                        onToggleExclude = miscViewModel::toggleFoodWheelExcluded,
                        onExcludeAndRespin = miscViewModel::excludeFoodWheelShop,
                        onClearExclusions = miscViewModel::clearFoodWheelExclusions,
                        onRecordWin = miscViewModel::recordFoodWheelWin,
                    )
                }
            }
        }
    }

    SettingsTheme {
        if (useMasterDetail) {
            BackHandler(enabled = LocalPageActive.current && stack.size > 1, onBack = ::back)
            BoxWithConstraints(
                Modifier
                    .fillMaxSize()
                    .background(appBackground()),
            ) {
                val masterWidth = (maxWidth * 0.36f).coerceIn(280.dp, 360.dp)
                Row(Modifier.fillMaxSize()) {
                    Box(Modifier.width(masterWidth).fillMaxHeight()) {
                        pageStateHolder.SaveableStateProvider(MiscPage.HOME.name) {
                            MiscHomePane(selectedPage = currentPage.parent ?: currentPage, twoPane = true)
                        }
                    }
                    Box(Modifier.fillMaxHeight().width(1.dp).background(Hairline))
                    Box(Modifier.weight(1f).fillMaxHeight()) {
                        AnimatedContent(
                            targetState = currentPage,
                            transitionSpec = { fadeIn(tween(150)) togetherWith fadeOut(tween(120)) },
                            label = "misc-detail",
                        ) { targetPage ->
                            if (targetPage == MiscPage.HOME) {
                                MiscDetailOverviewPane(
                                    campusName = preferredCampus.shortName,
                                    visibleEntries = visibleGroups.flatMap { it.second },
                                    gradesCount = miscState.grades.size,
                                    cardBalance = cardState.info?.balance,
                                    libraryBorrowCount = miscState.libraryStats?.borrowCount,
                                    bottomInset = adaptive.bottomBarInset + navBarBottom,
                                    onSelectEntry = { entry ->
                                        val next = entry.toMiscPageOrNull()
                                        if (next != null) go(next) else openIdentityQr()
                                    },
                                )
                            } else {
                                pageStateHolder.SaveableStateProvider(targetPage.name) {
                                    MiscDetailContent(page = targetPage, showBack = false)
                                }
                            }
                        }
                    }
                }
            }
        } else {
            PageStack(stack, ::back) { key ->
                val page = runCatching { MiscPage.valueOf(key) }.getOrDefault(MiscPage.HOME)
                pageStateHolder.SaveableStateProvider(page.name) {
                    if (page == MiscPage.HOME) {
                        MiscHomePane(selectedPage = null, twoPane = false)
                    } else {
                        MiscDetailContent(page = page, showBack = true)
                    }
                }
            }
        }
    }

    if (showNewsSettings) {
        NewsReminderDialog(
            settings = mainState.settings,
            onEnabled = mainViewModel::setNewsRemindersEnabled,
            onChannel = mainViewModel::setNewsChannelReminder,
            onDismiss = { showNewsSettings = false },
        )
    }
    if (showPortalVerify) {
        StduWebLoginDialog(
            initialEntryUrl = StduAcademicClient.SSO_PORTAL_URL,
            onDismiss = { showPortalVerify = false },
            onConfirmCookies = { cookies ->
                mainViewModel.completeWebViewLogin(cookies, mainState.settings.baseUrl, syncAfter = false)
                    .onSuccess { cardViewModel.refreshAll() }
            },
        )
    }
    if (showGymVerify) {
        StduWebLoginDialog(
            initialEntryUrl = "${StduGymClient.DEFAULT_GYM_BASE}/api/cas/login",
            onDismiss = { showGymVerify = false },
            onConfirmCookies = { cookies ->
                mainViewModel.completeWebViewLogin(cookies, mainState.settings.baseUrl, syncAfter = false)
                    .onSuccess { gymViewModel.refreshAll(forceReauth = true) }
            },
        )
    }
    xgxtVerifyUrl?.let { targetUrl ->
        StduWebLoginDialog(
            initialEntryUrl = targetUrl,
            onDismiss = { xgxtVerifyUrl = null },
            onConfirmCookies = { cookies ->
                mainViewModel.completeWebViewLogin(cookies, mainState.settings.baseUrl, syncAfter = false)
                    .onSuccess { outingViewModel.refreshAll() }
            },
        )
    }
    if (showEktaLogoutConfirm) {
        AlertDialog(
            onDismissRequest = { showEktaLogoutConfirm = false },
            containerColor = SheetColor,
            title = { Text("退出第二课堂", color = InkDark, fontWeight = FontWeight.Bold) },
            text = { Text("仅清除本机保存的第二课堂登录凭据与缓存，不影响教务与学工账号。", color = InkMid) },
            confirmButton = {
                TextButton(onClick = {
                    showEktaLogoutConfirm = false
                    ektaViewModel.logout()
                }) {
                    Text("确认退出", color = InkDark, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showEktaLogoutConfirm = false }) {
                    Text("取消", color = InkMid)
                }
            },
        )
    }
}

@Composable
private fun MiscSelectableEntryRow(
    title: String,
    icon: ImageVector,
    subtitle: String? = null,
    value: String? = null,
    valueColor: Color = InkGray,
    compact: Boolean = false,
    selected: Boolean = false,
    divider: Boolean = false,
    onClick: () -> Unit,
) {
    val shownSubtitle = subtitle?.takeIf { it.isNotBlank() }
    val minHeight = when {
        shownSubtitle != null -> if (compact) 60.dp else 72.dp
        compact -> 48.dp
        else -> 56.dp
    }
    Box(
        Modifier
            .fillMaxWidth()
            .then(
                if (selected) {
                    Modifier
                        .padding(horizontal = 4.dp, vertical = 2.dp)
                        .clip(RoundedCornerShape(if (compact) 10.dp else 12.dp))
                        .background(BrandGreenSoft)
                } else {
                    Modifier
                },
            ),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .liquidPress(
                    pressedScale = 0.985f,
                    pressedAlpha = 0.92f,
                    haptic = HapticType.TAP,
                    onClick = onClick,
                )
                .heightIn(min = minHeight)
                .padding(
                    start = if (selected) 8.dp else if (compact) 14.dp else 16.dp,
                    end = if (selected) 10.dp else if (compact) 14.dp else 16.dp,
                    top = if (compact) 6.dp else 10.dp,
                    bottom = if (compact) 6.dp else 10.dp,
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (selected) {
                Box(
                    Modifier
                        .width(3.dp)
                        .height(22.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(BrandAccentText),
                )
            }
            Icon(
                icon,
                null,
                tint = if (selected) BrandAccentText else BrandIcon,
                modifier = Modifier.size(if (compact) 22.dp else 24.dp),
            )
            SettingsRowText(
                title = title,
                subtitle = shownSubtitle,
                titleColor = InkDark,
                subtitleColor = InkGray,
                value = value,
                valueColor = if (selected) BrandAccentText else valueColor,
                titleWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            Icon(
                Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                null,
                tint = if (selected) BrandAccentText else InkGray,
                modifier = Modifier.size(if (compact) 18.dp else 20.dp),
            )
        }
    }
    if (divider && !selected) {
        HorizontalDivider(
            Modifier.padding(start = if (compact) 48.dp else 52.dp),
            thickness = 0.5.dp,
            color = Hairline,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MiscDetailOverviewPane(
    campusName: String,
    visibleEntries: List<MiscEntryId>,
    gradesCount: Int,
    cardBalance: Double?,
    libraryBorrowCount: Int?,
    bottomInset: androidx.compose.ui.unit.Dp,
    onSelectEntry: (MiscEntryId) -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .background(appBackground())
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp)
            .padding(top = 28.dp, bottom = bottomInset),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        AdaptiveCenteredContainer(maxWidth = 520.dp) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(CardWhite)
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    Modifier
                        .size(56.dp)
                        .clip(CircleShape)
                        .background(BrandGreenSoft),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Outlined.Widgets,
                        contentDescription = null,
                        tint = BrandAccentText,
                        modifier = Modifier.size(28.dp),
                    )
                }
                Text(
                    "从左侧选择工具",
                    color = InkDark,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    "点击左侧任意校园工具，将在此处直接展开使用，无需来回切换页面。",
                    color = InkMid,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    textAlign = TextAlign.Center,
                )

                val cachedTags = buildList {
                    add("当前校区 · $campusName")
                    if (gradesCount > 0) add("已同步成绩 $gradesCount 门")
                    cardBalance?.let { add("校园卡 ¥${String.format(Locale.US, "%.2f", it)}") }
                    libraryBorrowCount?.let { add("在借图书 $it 册") }
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                ) {
                    cachedTags.forEach { tag ->
                        Text(
                            text = tag,
                            color = BrandAccentText,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(BrandGreenSoft)
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                        )
                    }
                }

                if (visibleEntries.isNotEmpty()) {
                    HorizontalDivider(
                        modifier = Modifier.padding(top = 6.dp),
                        thickness = 0.5.dp,
                        color = Hairline,
                    )
                    Text(
                        "快速打开",
                        color = InkGray,
                        fontSize = 12.sp,
                        modifier = Modifier.align(Alignment.Start),
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        visibleEntries.take(6).forEach { entry ->
                            Row(
                                Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(BrandGreenSoft)
                                    .liquidPress(
                                        pressedScale = 0.96f,
                                        pressedAlpha = 0.9f,
                                        haptic = HapticType.TAP,
                                    ) { onSelectEntry(entry) }
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    miscEntryIcon(entry),
                                    contentDescription = null,
                                    tint = BrandAccentText,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    entry.title,
                                    color = InkDark,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MiscSubPage(
    title: String,
    onBack: (() -> Unit)?,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val adaptive = LocalAdaptiveLayout.current
    Column(
        Modifier
            .fillMaxSize()
            .background(appBackground())
            .statusBarsPadding(),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = if (adaptive.isCompactHeight) 44.dp else 52.dp)
                .padding(
                    start = if (onBack == null) 20.dp else 8.dp,
                    end = 8.dp,
                    top = 4.dp,
                    bottom = 4.dp,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onBack != null) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回", tint = InkDark, modifier = Modifier.size(24.dp))
                }
            }
            Text(
                title,
                color = InkDark,
                fontSize = if (adaptive.isCompactHeight) 20.sp else 22.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            trailing?.invoke()
        }
        content()
    }
}

private fun campusNetEntryValue(state: CampusNetUiState): String? = when {
    state.isLockedOrNeedsConfirm -> "凭据待确认"
    state.snapshot.status == CampusNetConnectionStatus.ONLINE -> "已在线"
    !state.hasUsableCredentials -> when (state.snapshot.status) {
        CampusNetConnectionStatus.CAPTIVE_PORTAL -> "待认证"
        CampusNetConnectionStatus.UNKNOWN,
        CampusNetConnectionStatus.NO_WIFI,
        CampusNetConnectionStatus.NOT_CAMPUS_WIFI,
        -> "待设置"
        CampusNetConnectionStatus.ONLINE -> "已在线"
    }
    state.snapshot.status == CampusNetConnectionStatus.CAPTIVE_PORTAL -> "待认证"
    state.snapshot.status == CampusNetConnectionStatus.NO_WIFI -> "未连 Wi-Fi"
    state.snapshot.status == CampusNetConnectionStatus.NOT_CAMPUS_WIFI -> "未连校园网"
    else -> null
}

private fun campusNetEntryValueColor(state: CampusNetUiState): Color = when {
    state.isLockedOrNeedsConfirm -> DangerFg
    state.snapshot.status == CampusNetConnectionStatus.ONLINE ->
        if (IsDark) Color(0xFF4ADE80) else Color(0xFF15803D)
    state.snapshot.status == CampusNetConnectionStatus.CAPTIVE_PORTAL ->
        if (IsDark) Color(0xFFFBBF24) else Color(0xFFD97706)
    else -> InkGray
}
