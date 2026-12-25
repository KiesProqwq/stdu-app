package top.kiespro.stdu.ui.welcome

import android.os.Build
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.delay
import top.kiespro.stdu.R
import top.kiespro.stdu.SyncScheduler
import top.kiespro.stdu.data.academic.TermCalculator
import top.kiespro.stdu.data.model.campusById
import top.kiespro.stdu.ui.MainUiState
import top.kiespro.stdu.ui.MainViewModel
import top.kiespro.stdu.ui.adaptive.AdaptiveCenteredContainer
import top.kiespro.stdu.ui.adaptive.LocalAdaptiveLayout
import top.kiespro.stdu.ui.adaptive.WindowWidthClass
import top.kiespro.stdu.ui.glass.AppSprings
import top.kiespro.stdu.ui.glass.HapticType
import top.kiespro.stdu.ui.glass.backdropBlurIfSupported
import top.kiespro.stdu.ui.glass.liquidPress
import top.kiespro.stdu.ui.laundry.LaundryLoginCard
import top.kiespro.stdu.ui.laundry.LaundryViewModel
import top.kiespro.stdu.ui.login.TeachingLoginForm
import top.kiespro.stdu.ui.navigation.LocalPredictiveBack
import top.kiespro.stdu.ui.navigation.PageMotion
import top.kiespro.stdu.ui.navigation.PageStack
import top.kiespro.stdu.ui.profile.*
import top.kiespro.stdu.ui.theme.*
import top.kiespro.stdu.ui.water.*
import top.kiespro.stdu.ui.xuexitong.XuexitongLogin
import top.kiespro.stdu.ui.xuexitong.XuexitongNotificationPermissionEffect
import top.kiespro.stdu.ui.xuexitong.XuexitongViewModel

private enum class WelcomeStep(val label: String, val title: String, val subtitle: String) {
    INTRO("欢迎", "欢迎使用铁大通", "课表、饮水、洗衣与常用校园工具，一站搞定。"),
    TEACHING("教务", "连接教务账户", "使用石家庄铁道大学统一身份认证学号和密码，自动同步课表与校历。"),
    SERVICES("服务", "连接校园服务", "按需连接喝水、洗衣与学习通账号，未连接的项目之后随时可在「我的」添加。"),
    PREFERENCES("偏好", "确认校区与课表偏好", "先确认校区、作息与课表设置，下方还可自由定制主题外观。"),
    READY("完成", "一切准备就绪", "你的校园日常已配置完成。"),
}

private val SetupSteps = listOf(
    WelcomeStep.TEACHING,
    WelcomeStep.SERVICES,
    WelcomeStep.PREFERENCES,
    WelcomeStep.READY,
)

private val SpectrumRingColors = listOf(
    Color(0xFFFF4D4D),
    Color(0xFFFFC107),
    Color(0xFF2ECC71),
    Color(0xFF00BCD4),
    Color(0xFF536DFE),
    Color(0xFFE040FB),
    Color(0xFFFF4D4D),
)

@Composable
fun WelcomeScreen(mainModel: MainViewModel) {
    val main by mainModel.state.collectAsStateWithLifecycle()
    // Same activity-scoped models as the bottom navigation and account settings.
    val waterModel: WaterViewModel = viewModel()
    val laundryModel: LaundryViewModel = viewModel()
    val xuexitongModel: XuexitongViewModel = viewModel()
    val water by waterModel.state.collectAsStateWithLifecycle()
    val laundry by laundryModel.state.collectAsStateWithLifecycle()
    val xuexitong by xuexitongModel.state.collectAsStateWithLifecycle()
    XuexitongNotificationPermissionEffect(xuexitongModel)

    var step by rememberSaveable { mutableIntStateOf(main.settings.welcomeStep) }
    var agreed by rememberSaveable { mutableStateOf(main.settings.legalAccepted) }
    var showAgreePrompt by rememberSaveable { mutableStateOf(false) }
    var agreeNudgeTick by remember { mutableIntStateOf(0) }
    var openLegalDocName by rememberSaveable { mutableStateOf<String?>(null) }
    var service by rememberSaveable { mutableStateOf<String?>(null) }
    var editor by rememberSaveable { mutableStateOf<String?>(null) }
    var showThemePicker by rememberSaveable { mutableStateOf(false) }

    val holder = rememberSaveableStateHolder()
    val keyboard = LocalSoftwareKeyboardController.current
    val density = LocalDensity.current

    val busy = main.loginBusy || main.firstFetchActive || main.welcomeSaving ||
        water.busy || laundry.busy || xuexitong.busy

    val scheduleHasLongshan = main.schedule?.courses?.takeIf { it.isNotEmpty() }?.any { "龙山" in it.campus }
    val effectiveCampusId = main.settings.effectiveCampusId(scheduleHasLongshan)
    val currentCampus = campusById(effectiveCampusId)
    val connectedServicesCount = listOf(
        water.anyLoggedIn,
        laundry.loggedIn,
        xuexitong.loggedIn && !xuexitong.sessionExpired,
    ).count { it }

    fun go(next: Int) {
        keyboard?.hide()
        service = null
        step = next.coerceIn(0, WelcomeStep.entries.lastIndex)
        mainModel.setWelcomeStep(step)
    }

    fun back() {
        keyboard?.hide()
        if (!main.loginBusy && !main.firstFetchActive && !main.welcomeSaving) {
            if (service != null) service = null else go(step - 1)
        }
    }

    LaunchedEffect(water.loggedIn, laundry.loggedIn, xuexitong.loggedIn) {
        if ((service == "water" && water.loggedIn) ||
            (service == "laundry" && laundry.loggedIn) ||
            (service == "xuexitong" && xuexitong.loggedIn)
        ) {
            service = null
        }
    }

    val sheetBackdropScale by animateFloatAsState(
        targetValue = if (showThemePicker) 0.985f else 1f,
        animationSpec = AppSprings.Sheet,
        label = "welcomeThemeBackdropScale",
    )
    val sheetBackdropBlurDp by animateDpAsState(
        targetValue = if (showThemePicker) 10.dp else 0.dp,
        animationSpec = AppSprings.SheetDp,
        label = "welcomeThemeBackdropBlur",
    )
    val sheetBackdropBlurPx = with(density) { sheetBackdropBlurDp.toPx() }

    val pages = WelcomeStep.entries.take(step + 1).map { it.name } + listOfNotNull(service)

    Box(
        Modifier
            .fillMaxSize()
            .background(appBackground()),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = sheetBackdropScale
                    scaleY = sheetBackdropScale
                }
                .backdropBlurIfSupported(sheetBackdropBlurPx),
        ) {
            SettingsTheme {
                CompositionLocalProvider(LocalPredictiveBack provides main.settings.predictiveBack) {
                    val isService = service != null
                    val current = WelcomeStep.entries[step]
                    val canContinue = !busy &&
                        (current != WelcomeStep.INTRO || agreed) &&
                        (current != WelcomeStep.TEACHING || (main.loggedIn && !main.firstFetchFailed))
                    WelcomeLayout(
                        step = current,
                        onBack = if (current == WelcomeStep.INTRO) null else ::back,
                        backEnabled = !main.loginBusy && !main.firstFetchActive && !main.welcomeSaving,
                        onJumpStep = { target ->
                            if (!busy && !isService && target < current.ordinal) go(target)
                        },
                        nextLabel = when {
                            isService -> "返回账户列表"
                            current == WelcomeStep.INTRO -> "同意并开始设置"
                            current == WelcomeStep.SERVICES && connectedServicesCount == 0 -> "暂不连接，下一步"
                            current == WelcomeStep.READY -> if (main.loggedIn) "开始使用" else "完成并去登录"
                            else -> "下一步"
                        },
                        nextEnabled = if (isService) !busy else canContinue,
                        onBlockedNext = if (!isService && current == WelcomeStep.INTRO && !busy && !agreed) {
                            {
                                showAgreePrompt = true
                                agreeNudgeTick++
                            }
                        } else {
                            null
                        },
                        saving = main.welcomeSaving,
                        onNext = {
                            if (isService) {
                                keyboard?.hide()
                                service = null
                            } else if (current == WelcomeStep.INTRO) {
                                showAgreePrompt = false
                                mainModel.acceptLegal()
                                go(current.ordinal + 1)
                            } else if (current == WelcomeStep.READY) {
                                mainModel.finishWelcome()
                            } else {
                                go(current.ordinal + 1)
                            }
                        },
                        skip = if (current == WelcomeStep.TEACHING && !main.loggedIn && !busy) {
                            { go(current.ordinal + 1) }
                        } else {
                            null
                        },
                        error = main.welcomeError,
                        servicePage = isService,
                        readyLoggedIn = main.loggedIn,
                        footerTop = if (!isService && current == WelcomeStep.INTRO) {
                            {
                                IntroConsentBar(
                                    agreed = agreed,
                                    showPrompt = showAgreePrompt,
                                    nudgeTick = agreeNudgeTick,
                                    onToggleAgreed = { checked ->
                                        agreed = checked
                                        if (checked) showAgreePrompt = false
                                    },
                                    onOpenDoc = { doc -> openLegalDocName = doc.name },
                                )
                            }
                        } else {
                            null
                        },
                    ) {
                        PageStack(pages, ::back, motion = PageMotion.WELCOME) { page ->
                            holder.SaveableStateProvider(page) {
                                val pageStep = if (page == "water" || page == "laundry" || page == "xuexitong") {
                                    WelcomeStep.SERVICES
                                } else {
                                    WelcomeStep.valueOf(page)
                                }
                                WelcomeBody(
                                    step = pageStep,
                                    title = when (page) {
                                        "water" -> "登录喝水账户"
                                        "laundry" -> "登录洗衣账户"
                                        "xuexitong" -> "登录学习通账户"
                                        else -> pageStep.title
                                    },
                                    subtitle = when (page) {
                                        "water" -> "支持天猫校园与慧生活798双平台，可按需连接一个或两个。"
                                        "laundry" -> "登录一合物联账户以查询余额与直接启动宿舍洗衣机；不登录也可查占用。"
                                        "xuexitong" -> "登录后自动汇总作业、签到与课程公告，课表页会显示通知卡片。"
                                        else -> if (pageStep == WelcomeStep.READY && !main.loggedIn) {
                                            "外观与课表偏好已保存，接下来登录教务账户即可同步课程。"
                                        } else {
                                            pageStep.subtitle
                                        }
                                    },
                                    isService = page == "water" || page == "laundry" || page == "xuexitong",
                                ) {
                                    when (page) {
                                        "water" -> {
                                            WaterProviderSelector(
                                                selected = water.provider,
                                                tmallLoggedIn = water.tmallLoggedIn,
                                                life798LoggedIn = water.life798LoggedIn,
                                                enabled = !water.busy,
                                                onSelect = waterModel::switchProvider,
                                            )
                                            WaterLogin(water, waterModel, showHeading = false)
                                            ServiceMessage(water.message, water.error)
                                        }
                                        "laundry" -> {
                                            LifeTheme(ServiceKind.Laundry) {
                                                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                                    LaundryLoginCard(laundry, laundryModel)
                                                    ServiceMessage(laundry.message, laundry.error)
                                                }
                                            }
                                        }
                                        "xuexitong" -> {
                                            XuexitongLogin(xuexitong, xuexitongModel, showHeading = false, submitLabel = "登录学习通")
                                            ServiceMessage(xuexitong.message, xuexitong.error)
                                        }
                                        else -> when (pageStep) {
                                            WelcomeStep.INTRO -> WelcomeIntro()
                                            WelcomeStep.TEACHING -> TeachingSetup(main, mainModel)
                                            WelcomeStep.SERVICES -> {
                                                SettingsSection {
                                                    SetupAccountItem(
                                                        title = "喝水账户",
                                                        icon = Icons.Outlined.WaterDrop,
                                                        subtitle = if (water.anyLoggedIn) water.accountSummary else "天猫校园 · 慧生活798，扫码即开饮水机",
                                                        connected = water.anyLoggedIn,
                                                        busy = water.busy,
                                                        iconTint = ServiceKind.Drinking.ink,
                                                        badgeBg = ServiceKind.Drinking.soft,
                                                    ) { service = "water" }
                                                    SettingsDivider()
                                                    SetupAccountItem(
                                                        title = "洗衣账户",
                                                        icon = Icons.Outlined.LocalLaundryService,
                                                        subtitle = if (laundry.loggedIn) laundry.accountSummary else "一合物联 · 查询余额与宿舍洗衣机状态",
                                                        connected = laundry.loggedIn,
                                                        busy = laundry.busy,
                                                        iconTint = ServiceKind.Laundry.ink,
                                                        badgeBg = ServiceKind.Laundry.soft,
                                                    ) { service = "laundry" }
                                                    SettingsDivider()
                                                    SetupAccountItem(
                                                        title = "学习通账户",
                                                        icon = Icons.Outlined.Notifications,
                                                        subtitle = if (xuexitong.loggedIn) maskAccount(xuexitong.phone) else "自动汇总作业、签到与课程公告",
                                                        connected = xuexitong.loggedIn && !xuexitong.sessionExpired,
                                                        busy = xuexitong.busy,
                                                        iconTint = BrandIcon,
                                                        badgeBg = BrandGreenSoft,
                                                    ) { service = "xuexitong" }
                                                }
                                                SettingsHint("三个服务账户均相互独立且完全可选，之后随时可在「我的 → 校园服务账户」中管理。")
                                            }
                                            WelcomeStep.PREFERENCES -> {
                                                SettingsSection("校区与作息") {
                                                    val term = main.term ?: TermCalculator.autoTerm()
                                                    val activePeriod = main.settings.activePeriodProfile()
                                                    SettingsItem(
                                                        title = "所在校区",
                                                        icon = Icons.Outlined.LocationOn,
                                                        subtitle = "切换时同步匹配作息方案，兼作默认校区",
                                                        value = currentCampus.shortName,
                                                        divider = true,
                                                        valueColor = InkMid,
                                                    ) { editor = "campus" }
                                                    SettingsItem(
                                                        title = "作息方案",
                                                        icon = Icons.Outlined.Schedule,
                                                        subtitle = "${activePeriod.name} · ${activePeriod.periods.size}节",
                                                        value = "切换",
                                                        divider = true,
                                                        valueColor = InkMid,
                                                    ) { editor = "periods" }
                                                    SettingsItem(
                                                        title = "第一周第一天",
                                                        icon = Icons.Outlined.Event,
                                                        value = mainModel.termStartOf(main.settings, term).toString(),
                                                        divider = true,
                                                        valueColor = InkMid,
                                                    ) { editor = "date" }
                                                    SettingsItem(
                                                        title = "学期周数",
                                                        icon = Icons.Outlined.CalendarMonth,
                                                        value = "${main.settings.termWeeks} 周",
                                                        valueColor = InkMid,
                                                    ) { editor = "weeks" }
                                                }
                                                SettingsSection("课表显示与同步") {
                                                    SettingsSwitchItem(
                                                        title = "显示周末",
                                                        icon = Icons.Outlined.DateRange,
                                                        subtitle = "在课表中显示周六、周日",
                                                        checked = main.settings.showWeekend,
                                                        onChange = mainModel::setShowWeekend,
                                                        divider = true,
                                                        subtitleColor = InkMid,
                                                    )
                                                    SettingsSwitchItem(
                                                        title = "自动更新课程表",
                                                        icon = Icons.Outlined.Sync,
                                                        subtitle = "启动时同步，每 ${SyncScheduler.PERIOD_HOURS} 小时后台更新",
                                                        checked = main.settings.autoSync,
                                                        onChange = mainModel::setAutoSync,
                                                        subtitleColor = InkMid,
                                                    )
                                                }
                                                if (!main.settings.hasAuthCredential) {
                                                    SettingsHint("登录教务账户时勾选“记住密码”或使用网页/扫码登录，即可使用后台自动更新。")
                                                }
                                                GreetingSettingsSection(
                                                    showGreetingName = main.settings.showGreetingName,
                                                    greetingName = main.settings.greetingName,
                                                    fallbackName = main.schedule?.student?.name.orEmpty(),
                                                    onToggleShow = mainModel::setShowGreetingName,
                                                    onEditName = { editor = "greeting-name" },
                                                    subtitleColor = InkMid,
                                                    valueColor = InkMid,
                                                )
                                                WelcomeThemeSection(
                                                    currentMode = ThemePreference.mode,
                                                    currentColorArgb = ThemePreference.seedColorArgb,
                                                    useDynamicColor = ThemePreference.useDynamicColor,
                                                    onSelectMode = mainModel::setThemeMode,
                                                    onSelectColor = mainModel::setThemeColor,
                                                    onToggleDynamicColor = mainModel::setUseDynamicColor,
                                                    onOpenPalette = { showThemePicker = true },
                                                )
                                            }
                                            WelcomeStep.READY -> {
                                                val themeSummary = ThemePreference.summaryLabel(
                                                    ThemePreference.mode.stored,
                                                    ThemePreference.seedColorArgb,
                                                    ThemePreference.useDynamicColor,
                                                )
                                                val courseCount = main.schedule?.courses?.size ?: 0
                                                ReadyMark()
                                                SettingsSection("账户连接") {
                                                    SetupStatus(
                                                        title = "教务账户",
                                                        status = when {
                                                            main.loggedIn && courseCount > 0 -> "已同步 $courseCount 门课"
                                                            main.loggedIn -> "已保存"
                                                            else -> "稍后登录"
                                                        },
                                                        connected = main.loggedIn,
                                                        divider = true,
                                                    )
                                                    SetupStatus(
                                                        title = "喝水账户",
                                                        status = if (water.anyLoggedIn) "已连接" else "稍后添加",
                                                        connected = water.anyLoggedIn,
                                                        divider = true,
                                                    )
                                                    SetupStatus(
                                                        title = "洗衣账户",
                                                        status = if (laundry.loggedIn) "已连接" else "稍后添加",
                                                        connected = laundry.loggedIn,
                                                        divider = true,
                                                    )
                                                    SetupStatus(
                                                        title = "学习通账户",
                                                        status = if (xuexitong.loggedIn && !xuexitong.sessionExpired) "已连接" else "稍后添加",
                                                        connected = xuexitong.loggedIn && !xuexitong.sessionExpired,
                                                    )
                                                }
                                                SettingsSection("外观与课表偏好") {
                                                    ThemeSummaryRow(
                                                        summary = themeSummary,
                                                        swatchColor = BrandGreen,
                                                        divider = true,
                                                    )
                                                    SummaryValueRow("所在校区", currentCampus.shortName, divider = true)
                                                    SummaryValueRow("作息方案", main.settings.activePeriodProfile().name, divider = true)
                                                    SummaryValueRow("显示周末", if (main.settings.showWeekend) "开启" else "关闭", divider = true)
                                                    SummaryValueRow("自动更新", if (main.settings.autoSync) "开启" else "关闭", divider = true)
                                                    SummaryValueRow("学期周数", "${main.settings.termWeeks} 周")
                                                }
                                                SettingsHint("主题配色可在首页右上角「+」或「我的 → 应用设置」随时调整；常用饮水机与洗衣机可在「服务」页扫码添加。")
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                ProfileEditors(
                    editor = editor,
                    settings = main.settings,
                    start = mainModel.termStartOf(main.settings, main.term ?: TermCalculator.autoTerm()),
                    model = mainModel,
                    effectiveCampusId = effectiveCampusId,
                    fallbackGreetingName = main.schedule?.student?.name.orEmpty(),
                ) { editor = null }

                LegalDocType.entries.firstOrNull { it.name == openLegalDocName }?.let { doc ->
                    LegalDocumentDialog(doc = doc, onDismiss = { openLegalDocName = null })
                }
            }
        }

        ThemePickerSheet(
            visible = showThemePicker,
            currentColorArgb = main.settings.themeColorArgb,
            currentMode = ThemeMode.of(main.settings.themeMode),
            useDynamicColor = main.settings.useDynamicColor,
            onPreviewColor = mainModel::previewThemeColor,
            onCommitColor = mainModel::setThemeColor,
            onSelectMode = mainModel::setThemeMode,
            onToggleDynamicColor = mainModel::setUseDynamicColor,
            onDismiss = { showThemePicker = false },
        )
    }
}

@Composable
private fun WelcomeLayout(
    step: WelcomeStep,
    onBack: (() -> Unit)?,
    backEnabled: Boolean,
    onJumpStep: (Int) -> Unit,
    nextLabel: String,
    nextEnabled: Boolean,
    onBlockedNext: (() -> Unit)? = null,
    saving: Boolean,
    onNext: () -> Unit,
    skip: (() -> Unit)?,
    error: String?,
    servicePage: Boolean,
    readyLoggedIn: Boolean,
    footerTop: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val showProgressHeader = step != WelcomeStep.INTRO
    val primaryHaptic = if (step == WelcomeStep.READY && !servicePage) HapticType.CONFIRM else HapticType.TAP
    val isWide = LocalAdaptiveLayout.current.widthClass != WindowWidthClass.Compact

    Column(
        Modifier
            .fillMaxSize()
            .background(appBackground())
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
            .navigationBarsPadding()
            .imePadding(),
    ) {
        AnimatedVisibility(
            visible = showProgressHeader,
            enter = fadeIn(tween(220)) + expandVertically(tween(260, easing = FastOutSlowInEasing)),
            exit = fadeOut(tween(140)) + shrinkVertically(tween(200, easing = FastOutSlowInEasing)),
        ) {
            val headerContent: @Composable () -> Unit = {
                Column(Modifier.fillMaxWidth()) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp)
                            .height(48.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                            if (onBack != null) {
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(CircleShape)
                                        .liquidPress(
                                            enabled = backEnabled,
                                            pressedScale = 0.90f,
                                            haptic = HapticType.TAP,
                                            role = Role.Button,
                                            onClick = onBack,
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        Icons.AutoMirrored.Outlined.ArrowBack,
                                        contentDescription = "上一步",
                                        tint = InkDark.copy(alpha = if (backEnabled) 1f else 0.4f),
                                        modifier = Modifier.size(22.dp),
                                    )
                                }
                            }
                        }
                        Text(
                            text = if (servicePage) "服务账户连接" else "初次设置",
                            color = InkMid,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f),
                        )
                        val setupIdx = (step.ordinal).coerceIn(1, SetupSteps.size)
                        Text(
                            text = "$setupIdx / ${SetupSteps.size}",
                            color = InkMid,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (IsDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.05f))
                                .padding(horizontal = 9.dp, vertical = 4.dp),
                        )
                    }
                    WelcomeProgressBar(
                        step = step,
                        interactive = !servicePage && backEnabled,
                        onJumpStep = onJumpStep,
                    )
                }
            }
            if (isWide) {
                AdaptiveCenteredContainer(maxWidth = 520.dp) { headerContent() }
            } else {
                headerContent()
            }
        }

        Box(Modifier.weight(1f).fillMaxWidth()) { content() }

        if (footerTop != null) {
            HorizontalDivider(thickness = 0.5.dp, color = Hairline)
        }

        val footerContent: @Composable () -> Unit = {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(top = 8.dp, bottom = 12.dp),
            ) {
                if (footerTop != null) {
                    footerTop()
                    Spacer(Modifier.height(10.dp))
                }

                if (error != null) {
                    Text(
                        error,
                        color = MaterialTheme.colorScheme.error,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                }

                val buttonBg by animateColorAsState(
                    targetValue = if (nextEnabled) BrandGreen else BrandGreen.copy(alpha = 0.36f),
                    animationSpec = tween(180),
                    label = "welcomeButtonBg",
                )
                val buttonFg = BrandOnColor.copy(alpha = if (nextEnabled) 1f else 0.72f)
                val buttonInteractive = nextEnabled || onBlockedNext != null

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(buttonBg)
                        .liquidPress(
                            enabled = buttonInteractive,
                            pressedScale = if (nextEnabled) 0.975f else 0.99f,
                            pressedAlpha = if (nextEnabled) 0.90f else 0.96f,
                            haptic = if (nextEnabled) primaryHaptic else HapticType.REJECT,
                            role = Role.Button,
                            onClick = { if (nextEnabled) onNext() else onBlockedNext?.invoke() },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (saving) {
                        CircularProgressIndicator(
                            Modifier.size(20.dp),
                            color = BrandOnColor,
                            strokeWidth = 2.dp,
                        )
                    } else {
                        AnimatedContent(
                            targetState = Triple(nextLabel, servicePage, step == WelcomeStep.READY && readyLoggedIn),
                            transitionSpec = { fadeIn(tween(140)) togetherWith fadeOut(tween(100)) },
                            label = "welcome-action-label",
                        ) { (label, isBackAction, isFinishCheck) ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                if (isBackAction) {
                                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, null, tint = buttonFg, modifier = Modifier.size(18.dp))
                                }
                                Text(label, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = buttonFg)
                                if (!isBackAction) {
                                    Icon(
                                        imageVector = if (isFinishCheck) Icons.Outlined.Check else Icons.AutoMirrored.Outlined.ArrowForward,
                                        contentDescription = null,
                                        tint = buttonFg,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }
                    }
                }

                Box(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = if (skip != null) 42.dp else 32.dp)
                        .padding(top = if (skip != null) 2.dp else 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (skip != null) {
                        Text(
                            text = "暂时跳过，先看后续设置",
                            color = InkMid,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .liquidPress(
                                    pressedScale = 0.96f,
                                    haptic = HapticType.TAP,
                                    role = Role.Button,
                                    onClick = skip,
                                )
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                        )
                    } else {
                        val hint = when {
                            servicePage -> "连接成功后将自动返回，也可稍后再添"
                            step == WelcomeStep.INTRO -> "KiesPro 独立开发（非学校官方应用）· 同意前不发起联网采集或同步"
                            step == WelcomeStep.SERVICES -> "全部可选，之后随时可在「我的」连接"
                            step == WelcomeStep.PREFERENCES -> "主题与课表设置即时生效，随时可重新调整"
                            step == WelcomeStep.READY -> "之后可在「我的 → 应用设置」重新打开本引导"
                            else -> null
                        }
                        if (hint != null) {
                            Text(
                                text = hint,
                                color = InkGray,
                                fontSize = if (step == WelcomeStep.INTRO) 11.sp else 12.sp,
                                lineHeight = 16.sp,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            }
        }
        if (isWide) {
            AdaptiveCenteredContainer(maxWidth = 520.dp) { footerContent() }
        } else {
            footerContent()
        }
    }
}

@Composable
private fun WelcomeProgressBar(
    step: WelcomeStep,
    interactive: Boolean,
    onJumpStep: (Int) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 6.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SetupSteps.forEach { item ->
                val isActive = item == step
                val isCompleted = item.ordinal < step.ordinal
                val barColor by animateColorAsState(
                    targetValue = when {
                        isActive -> BrandGreen
                        isCompleted -> BrandGreen.copy(alpha = 0.42f)
                        else -> Hairline
                    },
                    animationSpec = tween(260),
                    label = "stepBarColor",
                )
                val barHeight by animateDpAsState(
                    targetValue = if (isActive) 4.dp else 3.dp,
                    animationSpec = AppSprings.FluidDp,
                    label = "stepBarHeight",
                )
                Box(
                    Modifier
                        .weight(1f)
                        .height(barHeight)
                        .clip(CircleShape)
                        .background(barColor),
                )
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SetupSteps.forEach { item ->
                val isActive = item == step
                val isCompleted = item.ordinal < step.ordinal
                val canTap = interactive && isCompleted
                val textColor by animateColorAsState(
                    targetValue = when {
                        isActive -> BrandAccentText
                        isCompleted -> InkMid
                        else -> InkGray
                    },
                    animationSpec = tween(220),
                    label = "stepLabelColor",
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .then(
                            if (canTap) {
                                Modifier.liquidPress(
                                    pressedScale = 0.95f,
                                    haptic = HapticType.TICK,
                                    role = Role.Tab,
                                    onClick = { onJumpStep(item.ordinal) },
                                )
                            } else {
                                Modifier
                            },
                        )
                        .padding(vertical = 2.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = item.label,
                        color = textColor,
                        textAlign = TextAlign.Center,
                        fontSize = 12.sp,
                        fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                    )
                }
            }
        }
    }
}

@Composable
private fun WelcomeBody(
    step: WelcomeStep,
    title: String,
    subtitle: String,
    isService: Boolean,
    content: @Composable ColumnScope.() -> Unit,
) {
    val isWide = LocalAdaptiveLayout.current.widthClass != WindowWidthClass.Compact
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val centered = !isService && step == WelcomeStep.INTRO
        val scrollModifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .heightIn(min = maxHeight)
            .padding(horizontal = 20.dp, vertical = if (centered) 12.dp else 16.dp)
        val bodyContent: @Composable ColumnScope.() -> Unit = {
            if (step != WelcomeStep.INTRO) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            title,
                            color = InkDark,
                            fontSize = 26.sp,
                            lineHeight = 33.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f),
                        )
                        if (step == WelcomeStep.SERVICES && !isService) {
                            Text(
                                "可选",
                                color = BrandAccentText,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(20.dp))
                                    .background(BrandGreenSoft)
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                    }
                    Text(subtitle, color = InkMid, fontSize = 14.sp, lineHeight = 21.sp)
                }
            }
            content()
        }
        if (isWide) {
            Box(
                modifier = scrollModifier,
                contentAlignment = if (centered) Alignment.Center else Alignment.TopCenter,
            ) {
                AdaptiveCenteredContainer(maxWidth = 520.dp) {
                    Column(
                        Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(if (centered) 14.dp else 16.dp),
                        content = bodyContent,
                    )
                }
            }
        } else {
            Column(
                scrollModifier,
                verticalArrangement = Arrangement.spacedBy(
                    if (centered) 14.dp else 16.dp,
                    if (centered) Alignment.CenterVertically else Alignment.Top,
                ),
                content = bodyContent,
            )
        }
    }
}

@Composable
private fun WelcomeIntro() {
    IntroReveal(0, scale = true) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            // Subtle ambient theme halo behind the logo
            Box(
                Modifier
                    .size(112.dp)
                    .clip(CircleShape)
                    .background(
                        Brush.radialGradient(
                            colors = listOf(
                                BrandGreen.copy(alpha = if (IsDark) 0.24f else 0.14f),
                                Color.Transparent,
                            ),
                        ),
                    ),
            )
            Image(
                painter = painterResource(R.drawable.ic_app_logo),
                contentDescription = "铁大通 App 图标",
                modifier = Modifier
                    .size(80.dp)
                    .shadow(
                        elevation = 14.dp,
                        shape = RoundedCornerShape(20.dp),
                        ambientColor = BrandGreen.copy(alpha = 0.26f),
                        spotColor = BrandGreen.copy(alpha = 0.26f),
                    )
                    .clip(RoundedCornerShape(20.dp)),
            )
        }
    }
    IntroReveal(70) {
        Column(
            Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = "石家庄铁道大学校园助手",
                color = BrandAccentText,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .background(BrandGreenSoft)
                    .padding(horizontal = 11.dp, vertical = 4.dp),
            )
            Text(
                WelcomeStep.INTRO.title,
                color = InkDark,
                fontSize = 26.sp,
                lineHeight = 33.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center,
            )
            Text(
                WelcomeStep.INTRO.subtitle,
                color = InkMid,
                fontSize = 13.sp,
                lineHeight = 19.sp,
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center,
            )
        }
    }
    IntroReveal(150) {
        SettingsSection {
            WelcomeFeature(
                title = "课表与学习提醒",
                detail = "正方教务自动同步，支持笔记与学习通通知",
                icon = Icons.Outlined.CalendarMonth,
                divider = true,
            )
            WelcomeFeature(
                title = "校园生活服务",
                detail = "喝水扫码即开、宿舍洗衣与快递身份码",
                icon = Icons.Outlined.WaterDrop,
                divider = true,
            )
            WelcomeFeature(
                title = "实用百宝箱",
                detail = "空教室、成绩绩点、门禁码与龙山吃什么",
                icon = Icons.Outlined.Widgets,
                divider = true,
            )
            WelcomeFeature(
                title = "专属个性主题",
                detail = "自由调色板、深浅外观与壁纸动态取色",
                icon = Icons.Outlined.Palette,
            )
        }
    }
}

@Composable
private fun IntroConsentBar(
    agreed: Boolean,
    showPrompt: Boolean,
    nudgeTick: Int,
    onToggleAgreed: (Boolean) -> Unit,
    onOpenDoc: (LegalDocType) -> Unit,
) {
    val errFg = if (IsDark) Color(0xFFFFB4AB) else Color(0xFFB3261E)
    val errBg = if (IsDark) Color(0xFF3A1F21) else Color(0xFFFDECEC)
    val highlighted = showPrompt && !agreed

    val shakeOffset = remember { Animatable(0f) }
    LaunchedEffect(nudgeTick) {
        if (nudgeTick > 0) {
            for (target in listOf(10f, -10f, 7f, -7f, 3f, 0f)) {
                shakeOffset.animateTo(target, tween(45))
            }
        }
    }

    val containerBg by animateColorAsState(
        targetValue = if (highlighted) errBg.copy(alpha = 0.72f) else Color.Transparent,
        animationSpec = tween(180),
        label = "consentBg",
    )
    val borderColor by animateColorAsState(
        targetValue = if (highlighted) errFg.copy(alpha = 0.55f) else Color.Transparent,
        animationSpec = tween(180),
        label = "consentBorder",
    )

    val accentColor = BrandAccentText
    val pressedBg = BrandGreenSoft
    val latestOnOpenDoc by rememberUpdatedState(onOpenDoc)
    val agreementText = remember(accentColor, pressedBg) {
        val linkStyles = TextLinkStyles(
            style = SpanStyle(
                color = accentColor,
                fontWeight = FontWeight.Medium,
            ),
            pressedStyle = SpanStyle(
                color = accentColor.copy(alpha = 0.7f),
                fontWeight = FontWeight.Medium,
                background = pressedBg,
            ),
        )
        buildAnnotatedString {
            append("我已阅读并同意")
            listOf(
                LegalDocType.PRIVACY,
                LegalDocType.PRIVACY_LISTS,
                LegalDocType.TERMS,
            ).forEach { doc ->
                withLink(
                    LinkAnnotation.Clickable(
                        tag = doc.name,
                        styles = linkStyles,
                        linkInteractionListener = { latestOnOpenDoc(doc) },
                    ),
                ) {
                    append("《${doc.title}》")
                }
            }
            append("及")
            withLink(
                LinkAnnotation.Clickable(
                    tag = LegalDocType.UNOFFICIAL.name,
                    styles = linkStyles,
                    linkInteractionListener = { latestOnOpenDoc(LegalDocType.UNOFFICIAL) },
                ),
            ) {
                append("《${LegalDocType.UNOFFICIAL.title}》")
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer { translationX = shakeOffset.value.dp.toPx() }
            .clip(RoundedCornerShape(12.dp))
            .background(containerBg)
            .border(1.dp, borderColor, RoundedCornerShape(12.dp)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onToggleAgreed(!agreed) }
                .padding(start = 2.dp, end = 10.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(
                checked = agreed,
                onCheckedChange = onToggleAgreed,
                colors = CheckboxDefaults.colors(
                    checkedColor = BrandGreen,
                    checkmarkColor = BrandOnColor,
                    uncheckedColor = if (highlighted) errFg else InkGray,
                ),
            )
            Text(
                text = agreementText,
                color = InkDark,
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
                modifier = Modifier.weight(1f),
            )
        }
        AnimatedVisibility(
            visible = highlighted,
            enter = fadeIn(tween(150)) + expandVertically(tween(180)),
            exit = fadeOut(tween(120)) + shrinkVertically(tween(140)),
        ) {
            Row(
                modifier = Modifier.padding(start = 14.dp, end = 10.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Icon(
                    Icons.Outlined.ErrorOutline,
                    contentDescription = null,
                    tint = errFg,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = "请先勾选同意上方协议与声明后再开始设置",
                    color = errFg,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}

@Composable
private fun IntroReveal(delayMillis: Long, scale: Boolean = false, content: @Composable () -> Unit) {
    var appeared by rememberSaveable { mutableStateOf(false) }
    val reveal = remember { Animatable(if (appeared) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (!appeared) {
            appeared = true
            delay(delayMillis)
            reveal.animateTo(1f, tween(380, easing = FastOutSlowInEasing))
        }
    }
    Box(
        Modifier
            .fillMaxWidth()
            .graphicsLayer {
                alpha = reveal.value
                translationY = (1f - reveal.value) * 16.dp.toPx()
                scaleX = if (scale) .94f + .06f * reveal.value else 1f
                scaleY = scaleX
            },
    ) { content() }
}

@Composable
private fun WelcomeFeature(
    title: String,
    detail: String,
    icon: ImageVector,
    divider: Boolean = false,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(BrandGreenSoft),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, tint = BrandIcon, modifier = Modifier.size(18.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = InkDark, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
            Text(detail, color = InkMid, fontSize = 12.sp, lineHeight = 17.sp)
        }
    }
    if (divider) {
        HorizontalDivider(Modifier.padding(start = 60.dp), thickness = 0.5.dp, color = Hairline)
    }
}

@Composable
private fun WelcomeThemeSection(
    currentMode: ThemeMode,
    currentColorArgb: Int,
    useDynamicColor: Boolean,
    onSelectMode: (ThemeMode) -> Unit,
    onSelectColor: (Int) -> Unit,
    onToggleDynamicColor: (Boolean) -> Unit,
    onOpenPalette: () -> Unit,
) {
    val opaqueArgb = currentColorArgb or (0xFF shl 24)
    val dynamicActive = useDynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val isPreset = !dynamicActive && PresetThemeSwatches.any { (argb, _) -> argb == opaqueArgb }
    val isCustomNonPreset = !dynamicActive && !isPreset

    val activeColorLabel = when {
        dynamicActive -> "壁纸动态取色"
        opaqueArgb == DEFAULT_THEME_SEED_ARGB -> "默认 #174B8E"
        else -> formatHexColor(opaqueArgb)
    }

    SettingsSection("外观与主题") {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // 1) 外观模式三段切换（复用 ThemePickerSheet 的弹簧分段器）
            ThemeModeSegmentedControl(
                currentMode = currentMode,
                onSelectMode = onSelectMode,
            )

            // 2) 主题颜色快速预览 + 自定义调色板触发
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "主题颜色",
                        color = InkDark,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(BrandGreenSoft)
                            .padding(horizontal = 9.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(BrandGreen),
                        )
                        Text(
                            text = activeColorLabel,
                            color = BrandAccentText,
                            fontSize = 11.sp,
                            fontFamily = if (!dynamicActive) FontFamily.Monospace else FontFamily.Default,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PresetThemeSwatches.forEach { (swatchArgb, label) ->
                        val selected = !dynamicActive && opaqueArgb == swatchArgb
                        ThemeColorSwatchDot(
                            color = Color(swatchArgb),
                            label = label,
                            selected = selected,
                            onClick = { onSelectColor(swatchArgb) },
                        )
                    }

                    // 自由调色板入口圆钮（当选中非预设色时高亮显示当前自定义色）
                    CustomPaletteDot(
                        activeCustomColor = if (isCustomNonPreset) Color(opaqueArgb) else null,
                        onClick = onOpenPalette,
                    )
                }
            }
        }

        SettingsDivider()

        SettingsItem(
            title = "自定义主题调色板",
            icon = Icons.Outlined.Palette,
            subtitle = "二维色域、色相光谱条与 Hex 色号输入",
            value = if (dynamicActive) "动态取色" else formatHexColor(opaqueArgb),
            divider = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S,
            valueColor = BrandAccentText,
            onClick = onOpenPalette,
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            SettingsSwitchItem(
                title = "跟随壁纸动态取色",
                icon = Icons.Outlined.AutoAwesome,
                subtitle = "开启后自动提取桌面壁纸主色 (Material You)",
                checked = useDynamicColor,
                onChange = onToggleDynamicColor,
                subtitleColor = InkMid,
            )
        }
    }
}

@Composable
private fun CustomPaletteDot(
    activeCustomColor: Color?,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .semantics {
                selected = activeCustomColor != null
                contentDescription = "打开自定义调色板"
            }
            .liquidPress(
                pressedScale = 0.88f,
                haptic = HapticType.TAP,
                role = Role.Button,
                onClick = onClick,
            )
            .border(
                width = 2.2.dp,
                brush = Brush.sweepGradient(SpectrumRingColors),
                shape = CircleShape,
            )
            .padding(4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(CircleShape)
                .background(activeCustomColor ?: if (IsDark) Color(0xFF2B2C34) else Color(0xFFF2F3F7)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (activeCustomColor != null) Icons.Outlined.Tune else Icons.Outlined.Colorize,
                contentDescription = null,
                tint = if (activeCustomColor != null) contrastOnColor(activeCustomColor) else InkDark,
                modifier = Modifier.size(15.dp),
            )
        }
    }
}

@Composable
private fun TeachingSetup(state: MainUiState, model: MainViewModel) {
    when {
        state.firstFetchActive -> LifeCard {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CircularProgressIndicator(Modifier.size(22.dp), color = BrandIcon, strokeWidth = 2.2.dp)
                Text("正在登录并同步课程", color = InkDark, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(14.dp))
            val logs = state.fetchLogs.takeLast(4).ifEmpty { listOf("正在连接教务系统…") }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                logs.forEachIndexed { idx, line ->
                    val latest = idx == logs.lastIndex
                    Text(
                        text = line,
                        color = if (latest) InkDark else InkGray,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                        fontWeight = if (latest) FontWeight.Medium else FontWeight.Normal,
                    )
                }
            }
        }
        state.loggedIn && !state.firstFetchFailed -> {
            val studentName = state.schedule?.student?.name?.takeIf { it.isNotBlank() }
                ?: maskAccount(state.settings.account)
            val courseCount = state.schedule?.courses?.size ?: 0
            LifeCard {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Box(
                        Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(BrandGreenSoft),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Outlined.CheckCircle, null, tint = BrandIcon, modifier = Modifier.size(28.dp))
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            if (state.schedule != null) "教务账户已连接" else "教务账户已保存",
                            color = InkDark,
                            fontSize = 19.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(studentName, color = InkMid, fontSize = 14.sp)
                    }
                }
                Spacer(Modifier.height(14.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(BrandGreenSoft)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    Text(
                        text = if (state.schedule != null) {
                            "${state.term?.label ?: "当前学期"} · 已同步 $courseCount 门课程，点击下一步继续设置。"
                        } else {
                            "凭据已保存，稍后可在「我的 → 同步与数据」中拉取课程。"
                        },
                        color = BrandAccentText,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }
        else -> {
            if (state.firstFetchFailed) {
                LifeCard {
                    val errBg = if (IsDark) Color(0xFF3A1F21) else Color(0xFFFDECEC)
                    val errFg = if (IsDark) Color(0xFFFFB4AB) else Color(0xFFB3261E)
                    Text("课表暂未获取成功", color = errFg, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(errBg)
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                    ) {
                        Text(
                            state.fetchLogs.lastOrNull() ?: "请检查网络和教务账户后重试",
                            color = errFg,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                    Row(Modifier.padding(top = 4.dp)) {
                        TextButton(onClick = model::retryFirstFetch) { Text("重试同步", color = BrandAccentText) }
                        TextButton(onClick = model::skipFirstFetch) { Text("稍后同步", color = InkMid) }
                    }
                }
            }
            TeachingLoginForm(model, if (state.firstFetchFailed) "重新登录并同步" else "登录并同步课表")
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(Icons.Outlined.Lock, null, tint = InkGray, modifier = Modifier.size(14.dp))
                Text(
                    "账号凭据仅经系统加密保存在本机，课表数据直连学校教务系统。",
                    color = InkGray,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                )
            }
        }
    }
}

@Composable
private fun SetupAccountItem(
    title: String,
    icon: ImageVector,
    subtitle: String,
    connected: Boolean,
    busy: Boolean,
    iconTint: Color = BrandIcon,
    badgeBg: Color = BrandGreenSoft,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .liquidPress(
                enabled = !connected && !busy,
                pressedScale = 0.985f,
                pressedAlpha = 0.92f,
                haptic = HapticType.TAP,
                onClick = onClick,
            )
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(badgeBg),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, tint = iconTint, modifier = Modifier.size(22.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, color = InkDark, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = InkMid, fontSize = 12.sp, lineHeight = 18.sp)
        }
        when {
            busy -> CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = BrandIcon)
            connected -> Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .background(BrandGreenSoft)
                    .padding(horizontal = 9.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(Icons.Outlined.CheckCircle, "已连接", tint = BrandIcon, modifier = Modifier.size(14.dp))
                Text("已连接", color = BrandAccentText, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            }
            else -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text("连接", color = BrandAccentText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = InkGray, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun ReadyMark() {
    Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .size(104.dp)
                .clip(CircleShape)
                .background(
                    Brush.radialGradient(
                        colors = listOf(
                            BrandGreen.copy(alpha = if (IsDark) 0.24f else 0.14f),
                            Color.Transparent,
                        ),
                    ),
                ),
        )
        Box(Modifier.size(82.dp), contentAlignment = Alignment.Center) {
            Image(
                painterResource(R.drawable.ic_app_logo),
                contentDescription = null,
                modifier = Modifier
                    .size(68.dp)
                    .clip(RoundedCornerShape(16.dp)),
            )
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(BrandGreen)
                    .border(2.dp, CardWhite, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Outlined.Check,
                    contentDescription = "设置完成",
                    tint = BrandOnColor,
                    modifier = Modifier.size(15.dp),
                )
            }
        }
    }
}

@Composable
private fun SetupStatus(
    title: String,
    status: String,
    connected: Boolean,
    divider: Boolean = false,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, color = InkDark, fontSize = 14.sp, modifier = Modifier.weight(1f))
        Text(
            status,
            color = if (connected) BrandAccentText else InkGray,
            fontSize = 13.sp,
            fontWeight = if (connected) FontWeight.Medium else FontWeight.Normal,
        )
    }
    if (divider) HorizontalDivider(Modifier.padding(horizontal = 16.dp), thickness = 0.5.dp, color = Hairline)
}

@Composable
private fun ThemeSummaryRow(
    summary: String,
    swatchColor: Color,
    divider: Boolean = false,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("外观与主题", color = InkDark, fontSize = 14.sp, modifier = Modifier.weight(1f))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Box(
                Modifier
                    .size(12.dp)
                    .clip(CircleShape)
                    .background(swatchColor)
                    .border(
                        0.6.dp,
                        if (IsDark) Color.White.copy(alpha = 0.25f) else Color.Black.copy(alpha = 0.12f),
                        CircleShape,
                    ),
            )
            Text(summary, color = InkMid, fontSize = 13.sp)
        }
    }
    if (divider) HorizontalDivider(Modifier.padding(horizontal = 16.dp), thickness = 0.5.dp, color = Hairline)
}

@Composable
private fun SummaryValueRow(
    label: String,
    value: String,
    divider: Boolean = false,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = InkDark, fontSize = 14.sp, modifier = Modifier.weight(1f))
        Text(value, color = InkMid, fontSize = 13.sp)
    }
    if (divider) HorizontalDivider(Modifier.padding(horizontal = 16.dp), thickness = 0.5.dp, color = Hairline)
}
