package top.kiespro.stdu.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Widgets
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.fastCoerceIn
import androidx.compose.ui.util.fastRoundToInt
import androidx.compose.ui.util.lerp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.InnerShadow
import com.kyant.backdrop.shadow.Shadow
import com.kyant.shapes.Capsule
import kotlinx.coroutines.launch
import top.kiespro.stdu.ui.adaptive.LocalAdaptiveLayout
import top.kiespro.stdu.ui.campusnet.CampusNetBanner
import top.kiespro.stdu.ui.campusnet.CampusNetViewModel
import top.kiespro.stdu.ui.card.CampusCardViewModel
import top.kiespro.stdu.ui.card.IdentityQrDialog
import top.kiespro.stdu.ui.ekta.EktaViewModel
import top.kiespro.stdu.ui.gym.GymViewModel
import top.kiespro.stdu.ui.outing.OutingViewModel
import top.kiespro.stdu.ui.glass.AppSprings
import top.kiespro.stdu.ui.glass.DampedDragAnimation
import top.kiespro.stdu.ui.glass.GlassElevation
import top.kiespro.stdu.ui.glass.HapticType
import top.kiespro.stdu.ui.glass.InteractiveHighlight
import top.kiespro.stdu.ui.glass.backdropBlurIfSupported
import top.kiespro.stdu.ui.glass.liquidGlassSurface
import top.kiespro.stdu.ui.glass.liquidPress
import top.kiespro.stdu.ui.glass.rememberAppHaptics
import top.kiespro.stdu.ui.laundry.LaundryViewModel
import top.kiespro.stdu.ui.misc.MiscScreen
import top.kiespro.stdu.ui.misc.MiscViewModel
import top.kiespro.stdu.ui.navigation.LocalPageActive
import top.kiespro.stdu.ui.navigation.LocalPredictiveBack
import top.kiespro.stdu.ui.profile.ProfileScreen
import top.kiespro.stdu.ui.schedule.ScheduleScreen
import top.kiespro.stdu.ui.service.ServiceScreen
import top.kiespro.stdu.ui.theme.BarCenterVeil
import top.kiespro.stdu.ui.theme.BarScrim
import top.kiespro.stdu.ui.theme.BarTopGlint
import top.kiespro.stdu.ui.theme.BrandAccentText
import top.kiespro.stdu.ui.theme.BrandBarTint
import top.kiespro.stdu.ui.theme.BrandGreen
import top.kiespro.stdu.ui.theme.BrandGreenSoft
import top.kiespro.stdu.ui.theme.CardWhite
import top.kiespro.stdu.ui.theme.Hairline
import top.kiespro.stdu.ui.theme.InkMid
import top.kiespro.stdu.ui.theme.IsDark
import top.kiespro.stdu.ui.theme.ThemeMode
import top.kiespro.stdu.ui.theme.ThemePickerSheet
import top.kiespro.stdu.ui.theme.ThemePreference
import top.kiespro.stdu.ui.theme.appBackground
import top.kiespro.stdu.ui.water.WaterViewModel
import kotlin.math.abs
import kotlin.math.sign

private val TabInk: Color
    get() = Color(0xFF9AA3B2)

/** 课表滚动联动：滚动时底栏遮罩加深（ScheduleScreen 写入，底栏读取） */
object GlassBarState {
    var scrimBoost by mutableStateOf(0f)
}
private val BarHeight = 64.dp
private val BarBottomGap = 10.dp
internal val GlassBottomBarInset = BarHeight + BarBottomGap
private val PillHeight = 56.dp
private val RailWidth = 76.dp
private const val TabsCount = 4

private val TabDefs = listOf(
    Triple(0, Icons.Outlined.CalendarMonth, "课程"),
    Triple(1, Icons.Outlined.Dashboard, "服务"),
    Triple(2, Icons.Outlined.Widgets, "杂项"),
    Triple(3, Icons.Outlined.Person, "我的"),
)

/** 选项内容的按压缩放系数（拖动药丸时图标随之放大） */
val LocalTabPressScale = staticCompositionLocalOf<() -> Float> { { 1f } }

/** 画布排课模式开关：开启时底栏让位，把底部空间还给排课表单 */
val LocalArrangeMode = staticCompositionLocalOf<(Boolean) -> Unit> { {} }

/** 全局随时调取全屏门禁身份码弹窗 */
val LocalOpenIdentityQr = staticCompositionLocalOf<() -> Unit> { {} }

/** 全局随时打开主题外观选择面板 */
val LocalOpenThemePicker = staticCompositionLocalOf<() -> Unit> { {} }

/** 主框架：内容 + 悬浮液态玻璃底栏（backdrop 实时折射课程内容） */
@Composable
fun MainScaffold(viewModel: MainViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val waterModel: WaterViewModel = viewModel()
    val laundryModel: LaundryViewModel = viewModel()
    val miscModel: MiscViewModel = viewModel()
    val reminderChannels = state.settings.newsReminderChannels()
    val newsEnabled = state.bootstrapped && state.settings.legalAccepted && reminderChannels.isNotEmpty()
    val newsUnread = if (newsEnabled) {
        val news by miscModel.news.collectAsStateWithLifecycle()
        LifecycleStartEffect(miscModel) {
            miscModel.refreshNews()
            onStopOrDispose { }
        }
        news.feed.unreadCount(reminderChannels)
    } else 0
    val cardModel: CampusCardViewModel = viewModel()
    val outingModel: OutingViewModel = viewModel()
    val ektaModel: EktaViewModel = viewModel()
    val campusNetModel: CampusNetViewModel = viewModel()
    val gymModel: GymViewModel = viewModel()
    val xuexitongModel: top.kiespro.stdu.ui.xuexitong.XuexitongViewModel = viewModel()
    val communityModel: top.kiespro.stdu.ui.community.CommunityViewModel = viewModel()
    val campusNetState by campusNetModel.state.collectAsStateWithLifecycle()
    top.kiespro.stdu.ui.xuexitong.XuexitongNotificationPermissionEffect(xuexitongModel)
    LaunchedEffect(state.settings.account) {
        cardModel.hydrateForAccount(state.settings.account)
    }
    var showIdentityQr by remember { mutableStateOf(false) }
    var showThemePicker by remember { mutableStateOf(false) }
    val tabStateHolder = rememberSaveableStateHolder()
    val backdrop = rememberLayerBackdrop()
    // 画布排课模式：底栏让位，否则会压住底部的排课表单（demo 也是这么处理的）
    var arrangeActive by remember { mutableStateOf(false) }
    val adaptive = LocalAdaptiveLayout.current
    val useRail = adaptive.useNavigationRail

    val density = LocalDensity.current
    val sheetBackdropScaleState = animateFloatAsState(
        targetValue = if (showThemePicker) 0.985f else 1f,
        animationSpec = AppSprings.Sheet,
        label = "themeSheetBackdropScale",
    )
    val sheetBackdropBlurDpState = animateDpAsState(
        targetValue = if (showThemePicker) 10.dp else 0.dp,
        animationSpec = AppSprings.SheetDp,
        label = "themeSheetBackdropBlur",
    )
    // 宽屏模式内容区右侧（排课收起侧栏时双侧）避开横向刘海与导航栏
    val contentSafeInsets = if (useRail) {
        val sides = if (arrangeActive) WindowInsetsSides.Horizontal else WindowInsetsSides.End
        WindowInsets.displayCutout.union(WindowInsets.navigationBars).only(sides)
    } else {
        WindowInsets(0, 0, 0, 0)
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(appBackground())
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val scale = sheetBackdropScaleState.value
                    scaleX = scale
                    scaleY = scale
                }
                .backdropBlurIfSupported {
                    with(density) { sheetBackdropBlurDpState.value.toPx() }
                }
        ) {
            Row(Modifier.fillMaxSize()) {
                if (useRail) {
                    androidx.compose.animation.AnimatedVisibility(
                        visible = !arrangeActive,
                        enter = fadeIn(tween(150)) + expandHorizontally(tween(180)),
                        exit = fadeOut(tween(120)) + shrinkHorizontally(tween(160)),
                    ) {
                        GlassNavigationRail(
                            selected = state.selectedTab,
                            newsUnread = newsUnread,
                            onTabSelected = viewModel::setTab,
                            compactHeight = adaptive.isCompactHeight,
                        )
                    }
                }

                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .windowInsetsPadding(contentSafeInsets)
                ) {
                    // 内容注册为玻璃折射源：仅在底栏模式下供液态玻璃底栏实时折射
                    Box(
                        Modifier
                            .fillMaxSize()
                            .then(if (!useRail) Modifier.layerBackdrop(backdrop) else Modifier)
                    ) {
                        AnimatedContent(
                            targetState = state.selectedTab,
                            transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(180)) },
                            label = "tab",
                        ) { tab ->
                            tabStateHolder.SaveableStateProvider(tab) {
                                CompositionLocalProvider(
                                    LocalPredictiveBack provides state.settings.predictiveBack,
                                    LocalPageActive provides (tab == state.selectedTab),
                                    LocalArrangeMode provides { on: Boolean -> arrangeActive = on },
                                    LocalOpenIdentityQr provides { showIdentityQr = true },
                                    LocalOpenThemePicker provides { showThemePicker = true },
                                ) {
                                    when (tab) {
                                        1 -> ServiceScreen(waterModel, laundryModel)
                                        2 -> MiscScreen(viewModel, miscModel, cardModel, outingModel, ektaModel, campusNetModel, gymModel)
                                        3 -> ProfileScreen(viewModel, waterModel, laundryModel, xuexitongModel, communityModel)
                                        else -> ScheduleScreen(viewModel, xuexitongModel)
                                    }
                                }
                            }
                        }
                    }

                    // 顶部校园网待认证非侵入式玻璃横幅（仅 ON_RESUME 检测到 Captive Portal 且不在认证页时展示）
                    val openCampusNetPanel: () -> Unit = {
                        top.kiespro.stdu.ui.misc.CampusNetDeepLink.pendingOpen = true
                        viewModel.setTab(2)
                    }
                    CampusNetBanner(
                        visible = campusNetState.captiveBannerVisible &&
                            !top.kiespro.stdu.ui.misc.CampusNetDeepLink.panelActive,
                        busy = campusNetState.captiveBannerBusy,
                        needsManualHandling = campusNetState.isLockedOrNeedsConfirm || !campusNetState.hasUsableCredentials,
                        message = campusNetState.captiveBannerMessage,
                        backdrop = if (!useRail) backdrop else null,
                        onPrimaryAction = { campusNetModel.onBannerPrimaryAction(openCampusNetPanel) },
                        onOpenPanel = openCampusNetPanel,
                        onDismiss = campusNetModel::dismissCaptiveBanner,
                        modifier = Modifier.align(Alignment.TopCenter),
                    )

                    // 排课模式收起底栏：底部整块让给排课表单，避免两张卡叠在一起
                    if (!useRail) {
                        androidx.compose.animation.AnimatedVisibility(
                            visible = !arrangeActive,
                            enter = fadeIn(tween(120)),
                            exit = fadeOut(tween(120)),
                            modifier = Modifier.align(Alignment.BottomCenter),
                        ) {
                            GlassBottomBar(
                                selected = state.selectedTab,
                                newsUnread = newsUnread,
                                onTabSelected = viewModel::setTab,
                                backdrop = backdrop,
                                modifier = Modifier
                                    .padding(horizontal = 20.dp)
                                    .navigationBarsPadding()
                                    .padding(bottom = BarBottomGap),
                            )
                        }
                    }
                }
            }
        }

        ThemePickerSheet(
            visible = showThemePicker,
            currentColorArgb = state.settings.themeColorArgb,
            currentMode = ThemeMode.of(state.settings.themeMode),
            useDynamicColor = state.settings.useDynamicColor,
            onPreviewColor = viewModel::previewThemeColor,
            onCommitColor = viewModel::setThemeColor,
            onSelectMode = viewModel::setThemeMode,
            onToggleDynamicColor = viewModel::setUseDynamicColor,
            onDismiss = { showThemePicker = false },
        )
    }

    // 检查更新：每次打开/回到前台都检查更新（仅在「推迟 12 小时」期内跳过）
    val context = androidx.compose.ui.platform.LocalContext.current
    val downloadState by viewModel.apkDownloadState.collectAsStateWithLifecycle()
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    val scheduleHasLongshan = state.schedule?.courses?.takeIf { it.isNotEmpty() }?.any { "龙山" in it.campus }
    val effectiveCampusId = state.settings.effectiveCampusId(scheduleHasLongshan)
    val uxOptIn = state.settings.uxImprovementEnabled
    val uxSettingsSummary = if (uxOptIn) {
        val themeLabel = ThemePreference.summaryLabel(
            state.settings.themeMode,
            state.settings.themeColorArgb,
            state.settings.useDynamicColor,
        )
        val syncLabel = if (state.settings.autoSync) "开" else "关"
        val weekendLabel = if (state.settings.showWeekend) "开" else "关"
        "外观:$themeLabel · 自动同步:$syncLabel · 周末:$weekendLabel · 作息:${state.settings.activePeriodProfile().name}"
    } else ""
    val communityAllowed = state.bootstrapped && state.settings.legalAccepted && !state.settings.communitySyncPaused
    val latestCommunityAllowed by rememberUpdatedState(communityAllowed)
    val latestCampusId by rememberUpdatedState(effectiveCampusId)
    val latestUxOptIn by rememberUpdatedState(uxOptIn)
    val latestUxSettings by rememberUpdatedState(uxSettingsSummary)
    LaunchedEffect(communityAllowed, effectiveCampusId, uxOptIn) {
        if (communityAllowed) {
            communityModel.pingOnStart(effectiveCampusId, uxOptIn, uxSettingsSummary)
        }
    }
    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            when (event) {
                androidx.lifecycle.Lifecycle.Event.ON_START -> {
                    viewModel.autoCheckUpdate()
                    if (latestCommunityAllowed) {
                        communityModel.pingOnStart(latestCampusId, latestUxOptIn, latestUxSettings)
                    }
                }
                androidx.lifecycle.Lifecycle.Event.ON_RESUME -> {
                    viewModel.resumePendingInstall(context)
                    viewModel.refreshInstalledTmcampus()
                    campusNetModel.checkCaptiveBannerOnResume()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // 应用内下载完成且尚未拉起过安装器时，自动调起系统安装界面
    LaunchedEffect(downloadState) {
        val ready = downloadState as? top.kiespro.stdu.data.update.ApkDownloadState.ReadyToInstall
        if (ready != null && !ready.autoLaunched) {
            viewModel.installDownloadedApk(context)
        }
    }

    state.updateAvailable?.let { info ->
        top.kiespro.stdu.ui.update.UpdateDialog(
            info = info,
            downloadState = downloadState,
            onStartDownload = { url -> viewModel.startAppApkDownload(info, url) },
            onCancelDownload = { viewModel.cancelApkDownload() },
            onInstallReady = { viewModel.installDownloadedApk(context) },
            onOpenBrowser = { url -> top.kiespro.stdu.ui.update.openUpdateUrl(context, url) },
            onLater = { viewModel.dismissUpdatePrompt() },
            onSnooze12Hours = { viewModel.snoozeUpdate12Hours() },
        )
    }

    if (state.tmcampusDialogVisible) {
        state.tmcampusUpdate?.let { tmInfo ->
            top.kiespro.stdu.ui.update.TmcampusUpdateDialog(
                info = tmInfo,
                downloadState = downloadState,
                onStartDownload = { url -> viewModel.startTmcampusApkDownload(tmInfo, url) },
                onCancelDownload = { viewModel.cancelApkDownload() },
                onInstallReady = { viewModel.installDownloadedApk(context) },
                onOpenBrowser = { url -> top.kiespro.stdu.ui.update.openUpdateUrl(context, url) },
                onDismiss = { viewModel.dismissTmcampusDialog() },
            )
        }
    }
    if (showIdentityQr) {
        IdentityQrDialog(
            cardViewModel = cardModel,
            fallbackAccount = state.settings.account,
            fallbackName = state.schedule?.student?.name.orEmpty(),
            preventScreenshot = state.settings.identityQrPreventScreenshot,
            onTogglePreventScreenshot = viewModel::setIdentityQrPreventScreenshot,
            onDismiss = { showIdentityQr = false },
        )
    }
}

/**
 * 液态玻璃底栏（AndroidLiquidGlass 官方 LiquidBottomTabs 交互）：
 * - 药丸可随手指在选项间无极拖动，松手回弹到最近档位，边缘经过时 lens 色散折射
 * - 手指按下时整体微微放大，药丸带阻尼压缩 + 速度挤压形变
 * - 高光跟随手指位置（AGSL 镜面反射）
 */
@Composable
private fun GlassBottomBar(
    selected: Int,
    newsUnread: Int,
    onTabSelected: (Int) -> Unit,
    backdrop: Backdrop,
    modifier: Modifier = Modifier,
) {
    val tabsBackdrop = rememberLayerBackdrop()
    val barBackdrop = rememberLayerBackdrop()
    val haptics = rememberAppHaptics()
    val latestSelected by rememberUpdatedState(selected)

    BoxWithConstraints(modifier, contentAlignment = Alignment.CenterStart) {
        val density = LocalDensity.current
        val tabWidth = with(density) {
            (constraints.maxWidth.toFloat() - 8f.dp.toPx()) / TabsCount
        }

        // 边缘挤压位移：药丸拖到边缘时整体内容被轻微“推挤”
        val offsetAnimation = remember { Animatable(0f) }
        val panelOffset by remember(density) {
            derivedStateOf {
                val fraction = (offsetAnimation.value / constraints.maxWidth).fastCoerceIn(-1f, 1f)
                with(density) {
                    4f.dp.toPx() * fraction.sign * EaseOut.transform(abs(fraction))
                }
            }
        }
        val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr
        val animationScope = rememberCoroutineScope()
        var lastHapticSlot by remember { mutableIntStateOf(selected) }
        val dampedDragAnimation = remember(animationScope) {
            DampedDragAnimation(
                animationScope = animationScope,
                initialValue = selected.toFloat(),
                valueRange = 0f..(TabsCount - 1).toFloat(),
                visibilityThreshold = 0.001f,
                initialScale = 1f,
                pressedScale = 61.5f / 56f, // 按压放大约 1.1 倍（用户要求再降 50%）
                onDragStarted = {
                    lastHapticSlot = latestSelected
                },
                onDragStopped = {
                    val targetIndex = targetValue.fastRoundToInt().fastCoerceIn(0, TabsCount - 1)
                    animateToValue(targetIndex.toFloat())
                    animationScope.launch {
                        offsetAnimation.animateTo(0f, spring(1f, 300f, 0.5f))
                    }
                    if (targetIndex != latestSelected && targetIndex != lastHapticSlot) {
                        haptics.tick()
                    }
                    onTabSelected(targetIndex)
                },
                onDrag = { _, dragAmount ->
                    val nextVal = (targetValue + dragAmount.x / tabWidth * if (isLtr) 1f else -1f)
                        .fastCoerceIn(0f, (TabsCount - 1).toFloat())
                    updateValue(nextVal)
                    val crossedSlot = nextVal.fastRoundToInt().fastCoerceIn(0, TabsCount - 1)
                    if (crossedSlot != lastHapticSlot) {
                        lastHapticSlot = crossedSlot
                        haptics.tick()
                    }
                    animationScope.launch {
                        offsetAnimation.snapTo(offsetAnimation.value + dragAmount.x)
                    }
                },
            )
        }
        // 外部（点击 tab）驱动的选择同步：首次直接落位，之后带弹性动画
        var firstSync by remember { mutableStateOf(true) }
        LaunchedEffect(selected) {
            if (firstSync) {
                firstSync = false
                dampedDragAnimation.updateValue(selected.toFloat())
            } else {
                dampedDragAnimation.animateToValue(selected.toFloat())
            }
        }
        // 镜面高光：高光中心始终跟随药丸当前位置
        val interactiveHighlight = remember(animationScope) {
            InteractiveHighlight(animationScope = animationScope, position = { size, offset ->
                Offset(
                    if (isLtr) (dampedDragAnimation.value + 0.5f) * tabWidth + panelOffset
                    else size.width - (dampedDragAnimation.value + 0.5f) * tabWidth + panelOffset,
                    size.height / 2f,
                )
            })
        }
        // 拖动经过时按压缩放系数提供给 tab 内容
        val tabPressScale = { lerp(1f, 1.1f, dampedDragAnimation.pressProgress) }
        // 手指按在底栏任意位置时整体微微放大
        val barPress = remember { Animatable(0f) }

        CompositionLocalProvider(LocalTabPressScale provides tabPressScale) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(BarHeight)
                .graphicsLayer {
                    val s = 1f + 0.015f * barPress.value
                    scaleX = s
                    scaleY = s
                }
                .pointerInput(animationScope) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        animationScope.launch { barPress.animateTo(1f, spring(1f, 500f, 0.001f)) }
                        waitForUpOrCancellation(PointerEventPass.Initial)
                        animationScope.launch { barPress.animateTo(0f, spring(0.8f, 320f, 0.001f)) }
                    }
                },
            contentAlignment = Alignment.CenterStart,
        ) {
                // 1) 隐藏的品牌色内容层：被药丸折射后，选中项呈现主题强调色
                val barTint = BrandBarTint
                Row(
                    Modifier
                        .clearAndSetSemantics {}
                        .alpha(0f)
                        .layerBackdrop(tabsBackdrop)
                        .graphicsLayer {
                            translationX = panelOffset
                            colorFilter = ColorFilter.tint(barTint)
                        }
                        .padding(horizontal = 4.dp)
                        .fillMaxWidth()
                        .height(PillHeight),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TabDefs.forEach { (i, icon, label) ->
                        TabContent(icon, label, if (i == 2) newsUnread else 0, Modifier.weight(1f))
                    }
                }

                // 2) 玻璃底板：统一 LiquidGlassSurface（Chrome 层）；onSurface 三层动态遮罩
                Row(
                    Modifier
                        .graphicsLayer { translationX = panelOffset }
                        .layerBackdrop(barBackdrop)
                        .liquidGlassSurface(
                            backdrop = backdrop,
                            elevation = GlassElevation.Chrome,
                            lensDp = 26.dp,
                            chromatic = true,
                            pressProgress = { dampedDragAnimation.pressProgress },
                            onSurface = {
                                // ① 滚动联动基础遮罩
                                drawRect(
                                    BarScrim.copy(
                                        alpha = BarScrim.alpha + 0.18f * GlassBarState.scrimBoost
                                    )
                                )
                                // ② 分区渲染：中心 80% 内容区垫层，边缘 10% 通透
                                drawRect(
                                    Brush.horizontalGradient(
                                        listOf(
                                            BarCenterVeil.copy(alpha = 0f),
                                            BarCenterVeil,
                                            BarCenterVeil,
                                            BarCenterVeil.copy(alpha = 0f),
                                        ),
                                        startX = 0f,
                                        endX = size.width,
                                    )
                                )
                                // ③ 顶缘 1~2dp 高光条
                                drawRect(
                                    Brush.verticalGradient(
                                        listOf(BarTopGlint, Color.Transparent),
                                        startY = 0f,
                                        endY = 2f.dp.toPx(),
                                    )
                                )
                            },
                        )
                        .then(interactiveHighlight.modifier)
                        .height(BarHeight)
                        .fillMaxWidth(),
                ) {}

                // 3) 可见 tab 文字（可点击），绘制在玻璃板之上
                Row(
                    Modifier
                        .graphicsLayer { translationX = panelOffset }
                        .height(BarHeight)
                        .fillMaxWidth()
                        .padding(4f.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TabDefs.forEach { (i, icon, label) ->
                        SelectableTab(
                            i,
                            icon,
                            label,
                            if (i == 2) newsUnread else 0,
                            onSelected = { idx ->
                                if (idx != selected) haptics.tick()
                                onTabSelected(idx)
                            },
                            Modifier.weight(1f),
                        )
                    }
                }

                // 3) 可拖动放大镜药丸：lens 色散折射 + 按压压缩 + 速度形变
                Box(
                    Modifier
                        .padding(horizontal = 4f.dp)
                        .graphicsLayer {
                            translationX =
                                if (isLtr) dampedDragAnimation.value * tabWidth + panelOffset
                                else size.width - (dampedDragAnimation.value + 1f) * tabWidth + panelOffset
                        }
                        .then(interactiveHighlight.gestureModifier)
                        .then(dampedDragAnimation.modifier)
                        .drawBackdrop(
                            // 场景 + 底栏自身 + 品牌色内容层：透过药丸能看到底栏边缘被折射"缩小"
                            backdrop = rememberCombinedBackdrop(backdrop, barBackdrop, tabsBackdrop),
                            shape = { Capsule() },
                            effects = {
                                val progress = dampedDragAnimation.pressProgress
                                if (progress > 0.001f) {
                                    lens(
                                        10f.dp.toPx() * progress,
                                        14f.dp.toPx() * progress,
                                        chromaticAberration = true
                                    )
                                }
                            },
                            highlight = {
                                val progress = dampedDragAnimation.pressProgress
                                Highlight.Default.copy(alpha = progress)
                            },
                            shadow = {
                                val progress = dampedDragAnimation.pressProgress
                                Shadow(alpha = progress)
                            },
                            innerShadow = {
                                val progress = dampedDragAnimation.pressProgress
                                InnerShadow(
                                    radius = 8f.dp * progress,
                                    alpha = progress
                                )
                            },
                            layerBlock = {
                                scaleX = dampedDragAnimation.scaleX
                                scaleY = dampedDragAnimation.scaleY
                                val velocity = dampedDragAnimation.velocity / 10f
                                scaleX /= 1f - (velocity * 0.75f).fastCoerceIn(-0.2f, 0.2f)
                                scaleY *= 1f - (velocity * 0.25f).fastCoerceIn(-0.2f, 0.2f)
                            },
                            onDrawSurface = {
                                val progress = dampedDragAnimation.pressProgress
                                // 底栏自身的奶白层已在折射背景中，这里只补极薄的一层
                                drawRect(
                                    Color.White.copy(alpha = 0.05f),
                                    alpha = 1f - progress
                                )
                                drawRect(Color.Black.copy(alpha = 0.03f * progress))
                            },
                        )
                        .height(PillHeight)
                        .fillMaxWidth(1f / TabsCount)
                )
            }
        }
    }
}

/** 底栏 tab 内容（隐藏层与可见层共用，保证折射对位） */
@Composable
private fun TabContent(
    icon: ImageVector,
    label: String,
    unread: Int,
    modifier: Modifier = Modifier,
) {
    val pressScale = LocalTabPressScale.current
    Row(
        modifier.fillMaxSize(),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.graphicsLayer {
                val s = pressScale()
                scaleX = s
                scaleY = s
            },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                icon,
                contentDescription = label,
                tint = TabInk,
                modifier = Modifier.size(21.dp),
            )
            Spacer(Modifier.size(4.dp))
            TabLabel(label, unread, TabInk, FontWeight.Medium)
        }
    }
}

@Composable
private fun TabLabel(
    label: String,
    unread: Int,
    color: Color,
    weight: FontWeight,
    compact: Boolean = false,
) {
    Box {
        Text(
            text = label,
            fontSize = if (compact) 11.sp else 12.sp,
            lineHeight = if (compact) 14.sp else 16.sp,
            color = color,
            fontWeight = weight,
            maxLines = 1,
        )
        if (unread > 0) {
            Text(
                text = if (unread > 99) "99+" else unread.toString(),
                fontSize = 10.sp,
                lineHeight = 12.sp,
                fontWeight = FontWeight.Bold,
                color = BrandAccentText,
                modifier = Modifier.align(Alignment.TopEnd).offset(x = 9.dp, y = (-10).dp)
                    .clearAndSetSemantics { contentDescription = "$unread 条讯息待读" },
            )
        }
    }
}

@Composable
private fun SelectableTab(
    index: Int,
    icon: ImageVector,
    label: String,
    unread: Int,
    onSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    TabContent(
        icon,
        label,
        unread,
        modifier.clickable(interactionSource = interaction, indication = null) { onSelected(index) },
    )
}

/**
 * 宽屏/横屏左侧导航轨：与液态玻璃底栏共用 4 个主导航项（课程/服务/杂项/我的），
 * 自动避开刘海与系统栏，并在低矮横屏下压缩纵向间距。
 */
@Composable
private fun GlassNavigationRail(
    selected: Int,
    newsUnread: Int,
    onTabSelected: (Int) -> Unit,
    compactHeight: Boolean,
    modifier: Modifier = Modifier,
) {
    val railBg = CardWhite.copy(alpha = if (IsDark) 0.90f else 0.94f)
    val railInsets = WindowInsets.displayCutout
        .union(WindowInsets.statusBars)
        .union(WindowInsets.navigationBars)
        .only(WindowInsetsSides.Start + WindowInsetsSides.Top + WindowInsetsSides.Bottom)
    val verticalPadding = if (compactHeight) 8.dp else 16.dp
    val itemSpacing = if (compactHeight) 4.dp else 10.dp

    Row(
        modifier = modifier
            .fillMaxHeight()
            .background(railBg),
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxHeight()
                .windowInsetsPadding(railInsets)
                .width(RailWidth),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .heightIn(min = maxHeight)
                    .padding(horizontal = 8.dp, vertical = verticalPadding),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(itemSpacing, Alignment.CenterVertically),
            ) {
                TabDefs.forEach { (index, icon, label) ->
                    RailTabItem(
                        icon = icon,
                        label = label,
                        unread = if (index == 2) newsUnread else 0,
                        isSelected = index == selected,
                        compactHeight = compactHeight,
                        onClick = { onTabSelected(index) },
                    )
                }
            }
        }
        Box(
            Modifier
                .fillMaxHeight()
                .width(0.5.dp)
                .background(Hairline),
        )
    }
}

@Composable
private fun RailTabItem(
    icon: ImageVector,
    label: String,
    unread: Int,
    isSelected: Boolean,
    compactHeight: Boolean,
    onClick: () -> Unit,
) {
    val pillBg by animateColorAsState(
        targetValue = if (isSelected) BrandGreenSoft else Color.Transparent,
        animationSpec = tween(180),
        label = "railPillBg",
    )
    val pillBorder by animateColorAsState(
        targetValue = if (isSelected) {
            BrandGreen.copy(alpha = if (IsDark) 0.34f else 0.16f)
        } else {
            Color.Transparent
        },
        animationSpec = tween(180),
        label = "railPillBorder",
    )
    val contentColor by animateColorAsState(
        targetValue = if (isSelected) BrandAccentText else InkMid,
        animationSpec = tween(180),
        label = "railContentColor",
    )
    val pillWidth by animateDpAsState(
        targetValue = if (isSelected) 54.dp else 40.dp,
        animationSpec = AppSprings.FluidDp,
        label = "railPillWidth",
    )
    val pillHeight = if (compactHeight) 28.dp else 32.dp
    val iconSize = if (compactHeight) 20.dp else 22.dp
    val itemVerticalPad = if (compactHeight) 4.dp else 6.dp
    val labelGap = if (compactHeight) 2.dp else 4.dp

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .semantics { selected = isSelected }
            .liquidPress(
                pressedScale = 0.93f,
                pressedAlpha = 0.90f,
                haptic = if (isSelected) HapticType.NONE else HapticType.TICK,
                role = Role.Tab,
                onClick = onClick,
            )
            .padding(vertical = itemVerticalPad),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .width(pillWidth)
                .height(pillHeight)
                .clip(RoundedCornerShape(50))
                .background(pillBg)
                .border(0.75.dp, pillBorder, RoundedCornerShape(50)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = contentColor,
                modifier = Modifier.size(iconSize),
            )
        }
        Spacer(Modifier.height(labelGap))
        TabLabel(label, unread, contentColor, if (isSelected) FontWeight.SemiBold else FontWeight.Medium, compactHeight)
    }
}
