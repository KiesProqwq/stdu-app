package top.kiespro.stdu.ui.misc

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import top.kiespro.stdu.data.academic.StduAcademicClient
import top.kiespro.stdu.data.academic.TermCalculator
import top.kiespro.stdu.data.food.FoodWheelScope
import top.kiespro.stdu.data.food.LongshanFoodRules
import top.kiespro.stdu.data.model.MiscEntryId
import top.kiespro.stdu.data.model.MiscLayoutPolicy
import top.kiespro.stdu.data.model.campusById
import top.kiespro.stdu.ui.LocalOpenIdentityQr
import top.kiespro.stdu.ui.MainViewModel
import top.kiespro.stdu.ui.card.CampusCardPanel
import top.kiespro.stdu.ui.card.CampusCardViewModel
import top.kiespro.stdu.ui.ekta.EktaPanel
import top.kiespro.stdu.ui.ekta.EktaViewModel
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
import top.kiespro.stdu.ui.theme.CardWhite
import top.kiespro.stdu.ui.theme.InkDark
import top.kiespro.stdu.ui.theme.InkMid
import top.kiespro.stdu.ui.theme.SheetColor
import top.kiespro.stdu.ui.theme.appBackground
import java.net.URLEncoder
import java.util.Locale

internal object EktaDeepLink {
    var pendingOpen by mutableStateOf(false)
}

internal enum class MiscPage(val title: String) {
    HOME("杂项"),
    CUSTOMIZE("杂项入口与排序"),
    EMPTY_CLASSROOM("空教室"),
    GRADES("成绩查询"),
    EXAMS("考试查询"),
    EKTA("第二课堂"),
    LIBRARY("图书系统"),
    CAMPUS_CARD("校园卡"),
    OUTING("龙山外出登记"),
    FOOD_WHEEL("随机吃什么"),
}

@Composable
fun MiscScreen(
    mainViewModel: MainViewModel,
    miscViewModel: MiscViewModel,
    cardViewModel: CampusCardViewModel,
    outingViewModel: OutingViewModel,
    ektaViewModel: EktaViewModel,
) {
    val mainState by mainViewModel.state.collectAsStateWithLifecycle()
    val miscState by miscViewModel.state.collectAsStateWithLifecycle()
    val cardState by cardViewModel.state.collectAsStateWithLifecycle()
    val outingState by outingViewModel.state.collectAsStateWithLifecycle()
    val ektaState by ektaViewModel.state.collectAsStateWithLifecycle()
    val openIdentityQr = LocalOpenIdentityQr.current
    var showPortalVerify by rememberSaveable { mutableStateOf(false) }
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

    val pageStateHolder = rememberSaveableStateHolder()
    var stack by rememberSaveable { mutableStateOf(listOf(MiscPage.HOME.name)) }
    val foodWheelVisible = remember(mainState.settings.miscVisibilityOverrides, preferredCampusId) {
        MiscLayoutPolicy.isVisible(MiscEntryId.FOOD_WHEEL, preferredCampusId, mainState.settings.miscVisibilityOverrides)
    }
    LaunchedEffect(foodWheelVisible) {
        if (!foodWheelVisible && MiscPage.FOOD_WHEEL.name in stack) {
            stack = stack.filterNot { it == MiscPage.FOOD_WHEEL.name }.ifEmpty { listOf(MiscPage.HOME.name) }
        }
    }
    LaunchedEffect(EktaDeepLink.pendingOpen) {
        if (EktaDeepLink.pendingOpen) {
            EktaDeepLink.pendingOpen = false
            if (stack.lastOrNull() != MiscPage.EKTA.name) stack = stack + MiscPage.EKTA.name
        }
    }
    fun go(next: MiscPage) {
        if (stack.lastOrNull() != next.name) stack = stack + next.name
    }
    fun back() {
        if (stack.size > 1) stack = stack.dropLast(1)
    }

    SettingsTheme {
        PageStack(stack, ::back) { key ->
            val page = runCatching { MiscPage.valueOf(key) }.getOrDefault(MiscPage.HOME)
            pageStateHolder.SaveableStateProvider(page.name) {
                when (page) {
                    MiscPage.HOME -> {
                        val compactMisc = mainState.settings.compactMiscLayout
                        val sectionOrder = mainState.settings.miscSectionOrder
                        val entryOrder = mainState.settings.miscEntryOrder
                        val visibilityOverrides = mainState.settings.miscVisibilityOverrides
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
                        fun desc(text: String): String? = if (compactMisc) null else text

                        @Composable
                        fun MiscEntryRow(entry: MiscEntryId, divider: Boolean) {
                            when (entry) {
                                MiscEntryId.EMPTY_CLASSROOM -> SettingsItem(
                                    title = entry.title,
                                    icon = miscEntryIcon(entry),
                                    subtitle = desc("直接展示${preferredCampus.shortName}当前时段全部空闲教室"),
                                    value = preferredCampus.shortName,
                                    divider = divider,
                                ) { go(MiscPage.EMPTY_CLASSROOM) }

                                MiscEntryId.GRADES -> SettingsItem(
                                    title = entry.title,
                                    icon = miscEntryIcon(entry),
                                    subtitle = desc("正方教务各学期成绩、绩点与加权均分"),
                                    value = if (miscState.grades.isNotEmpty()) "${miscState.grades.size} 门" else null,
                                    divider = divider,
                                ) { go(MiscPage.GRADES) }

                                MiscEntryId.EXAMS -> SettingsItem(
                                    title = entry.title,
                                    icon = miscEntryIcon(entry),
                                    subtitle = desc("正方教务考试时间、考场与座位号"),
                                    value = examEntryText(exams[currentTerm]),
                                    divider = divider,
                                ) { go(MiscPage.EXAMS) }

                                MiscEntryId.EKTA -> SettingsItem(
                                    title = entry.title,
                                    icon = miscEntryIcon(entry),
                                    subtitle = desc("五育学时成绩单、活动报名、扫码签到、诚信申诉与奖励申报"),
                                    value = when {
                                        ektaState.showNoticeRedDot && ektaState.serverUnreadNotices > 0 ->
                                            "${ektaState.serverUnreadNotices} 条新通知"
                                        ektaState.profile != null -> {
                                            val h = "%.2f".format(Locale.US, ektaState.profile!!.hours).trimEnd('0').trimEnd('.')
                                            "$h 学时"
                                        }
                                        ektaState.loggedIn -> "已登录"
                                        else -> null
                                    },
                                    divider = divider,
                                ) { go(MiscPage.EKTA) }

                                MiscEntryId.OUTING -> SettingsItem(
                                    title = entry.title,
                                    icon = miscEntryIcon(entry),
                                    subtitle = desc("当日外出快速报备，自动获得龙山及校本部门禁权限"),
                                    value = outingState.records.firstOrNull()?.let { rec ->
                                        listOf(rec.departTime.take(5), rec.returnTime.take(5))
                                            .filter { it.isNotBlank() }
                                            .joinToString("–")
                                            .takeIf { it.isNotBlank() }
                                    },
                                    divider = divider,
                                ) { go(MiscPage.OUTING) }

                                MiscEntryId.FOOD_WHEEL -> SettingsItem(
                                    title = entry.title,
                                    icon = miscEntryIcon(entry),
                                    subtitle = desc("龙山食堂一二楼与周边营业商户实时同步，转出下一顿"),
                                    value = if (openCanteenCount > 0) "$openCanteenCount 家营业" else "去转一下",
                                    divider = divider,
                                ) { go(MiscPage.FOOD_WHEEL) }

                                MiscEntryId.LIBRARY -> SettingsItem(
                                    title = entry.title,
                                    icon = miscEntryIcon(entry),
                                    subtitle = desc("馆藏书目查询与借阅统计"),
                                    value = miscState.libraryStats?.let { "在借 ${it.borrowCount} 册" },
                                    divider = divider,
                                ) { go(MiscPage.LIBRARY) }

                                MiscEntryId.CAMPUS_CARD -> SettingsItem(
                                    title = entry.title,
                                    icon = miscEntryIcon(entry),
                                    subtitle = desc("门户公网直查余额、消费流水与近 6 月趋势"),
                                    value = cardState.info?.let { "¥${String.format(Locale.US, "%.2f", it.balance)}" },
                                    divider = divider,
                                ) { go(MiscPage.CAMPUS_CARD) }

                                MiscEntryId.IDENTITY_QR -> SettingsItem(
                                    title = entry.title,
                                    icon = miscEntryIcon(entry),
                                    subtitle = desc("随行校园门禁二维码，一次绑定离线秒开"),
                                    value = if (cardState.identityProfile != null) "已绑定" else "去绑定",
                                    divider = divider,
                                ) { openIdentityQr() }
                            }
                        }

                        SettingsPage(
                            title = page.title,
                            onBack = null,
                            compact = compactMisc,
                            trailing = {
                                Row(
                                    Modifier
                                        .clip(RoundedCornerShape(20.dp))
                                        .background(CardWhite)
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
                                    Text("编辑", color = InkDark, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                }
                            },
                        ) {
                            if (visibleGroups.isEmpty()) {
                                SettingsSection {
                                    Column(
                                        Modifier
                                            .fillMaxWidth()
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
                                }
                            } else {
                                visibleGroups.forEach { (section, entries) ->
                                    SettingsSection(section.title) {
                                        entries.forEachIndexed { idx, entry ->
                                            MiscEntryRow(entry, divider = idx < entries.lastIndex)
                                        }
                                    }
                                }
                            }
                            SettingsHint("默认校区可在「我的 → 所在校区」中切换；快递取件已移至「服务 → 快递」。")
                        }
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
                            onBack = ::back,
                            trailing = {
                                IconButton(
                                    onClick = { miscViewModel.queryEmptyClassrooms(currentTerm) },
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
                            )
                        }
                    }

                    MiscPage.GRADES -> {
                        MiscSubPage(
                            title = page.title,
                            onBack = ::back,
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
                            onBack = ::back,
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
                            onBack = ::back,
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
                            )
                        }
                    }

                    MiscPage.LIBRARY -> {
                        LaunchedEffect(mainState.settings.account) {
                            miscViewModel.ensureLibraryEntered()
                        }
                        MiscSubPage(
                            title = page.title,
                            onBack = ::back,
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
                            onBack = ::back,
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
                            onBack = ::back,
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

                    MiscPage.FOOD_WHEEL -> {
                        val isPageActive = LocalPageActive.current
                        LaunchedEffect(isPageActive) {
                            if (isPageActive) miscViewModel.refreshFoodWheel()
                        }
                        MiscSubPage(
                            title = page.title,
                            onBack = ::back,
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
        }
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
private fun MiscSubPage(
    title: String,
    onBack: () -> Unit,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .background(appBackground())
            .statusBarsPadding(),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回", tint = InkDark, modifier = Modifier.size(24.dp))
            }
            Text(
                title,
                color = InkDark,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            trailing?.invoke()
        }
        content()
    }
}
