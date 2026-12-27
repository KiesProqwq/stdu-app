package top.kiespro.stdu.ui.schedule

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.automirrored.outlined.Notes
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Today
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import kotlinx.coroutines.flow.collectLatest
import top.kiespro.stdu.data.academic.TermCalculator
import top.kiespro.stdu.data.model.campusById
import top.kiespro.stdu.ui.adaptive.AdaptivePair
import top.kiespro.stdu.ui.campusmap.ClassroomDirections
import top.kiespro.stdu.data.weather.CampusWeatherRepository
import top.kiespro.stdu.data.weather.HomeBannerKind
import top.kiespro.stdu.data.weather.WeatherAdviceEngine
import top.kiespro.stdu.widget.WidgetWeather
import top.kiespro.stdu.data.model.CourseBlock
import top.kiespro.stdu.data.model.CourseNote
import top.kiespro.stdu.data.model.CustomCourse
import top.kiespro.stdu.data.model.NoteKind
import top.kiespro.stdu.data.model.PeriodTime
import top.kiespro.stdu.ui.GlassBarState
import top.kiespro.stdu.ui.LocalArrangeMode
import top.kiespro.stdu.ui.LocalOpenThemePicker
import top.kiespro.stdu.ui.MainViewModel
import top.kiespro.stdu.ui.adaptive.LocalAdaptiveLayout
import top.kiespro.stdu.ui.glass.GlassElevation
import top.kiespro.stdu.ui.glass.HapticType
import top.kiespro.stdu.ui.glass.liquidGlassSurface
import top.kiespro.stdu.ui.glass.liquidPress
import top.kiespro.stdu.ui.glass.rememberAppHaptics
import top.kiespro.stdu.ui.theme.*
import top.kiespro.stdu.ui.water.ServiceMessage
import top.kiespro.stdu.ui.xuexitong.*
import java.time.LocalDate
import java.time.LocalTime

internal val SCHEDULE_DAY_NAMES = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")
private val EmojiFontFamily by lazy {
    FontFamily(android.graphics.Typeface.create("sans-serif-emoji", android.graphics.Typeface.NORMAL))
}

// 学期/周次选框 chip 配色（跟随当前主题配色与明暗模式）
private val ChipBg get() = if (IsDark) Color(0xFF3A3A42) else Color(0xFFEFF0F3)
private val ChipSelBg get() = BrandGreenSoft
private val ChipText get() = if (IsDark) Color(0xFFE6E6ED) else Color(0xFF3C3C43)
private val ChipSelText get() = BrandAccentText

internal fun periodRangeText(pts: List<PeriodTime>, s: Int, e: Int): String {
    val st = pts.getOrNull(s - 1)?.startText() ?: "--:--"
    val en = pts.getOrNull(e - 1)?.endText() ?: "--:--"
    return "$st – $en"
}

/** 单节写「第3节」，连堂写「3-5节」：手动加的课常常只有一节，写 3-3 节读起来很怪。 */
internal fun periodSpanText(start: Int, end: Int): String =
    if (end <= start) "第${start}节" else "${start}-${end}节"

internal fun isBirthdayToday(birthday: String, today: LocalDate): Boolean {
    val clean = birthday.trim()
    if (clean.isEmpty()) return false
    val full = runCatching { LocalDate.parse(clean) }.getOrNull()
    if (full != null) {
        return full.monthValue == today.monthValue && full.dayOfMonth == today.dayOfMonth
    }
    val parts = clean.split("-", "/", ".").mapNotNull { it.toIntOrNull() }
    return when (parts.size) {
        3 -> parts[1] == today.monthValue && parts[2] == today.dayOfMonth
        2 -> parts[0] == today.monthValue && parts[1] == today.dayOfMonth
        else -> false
    }
}

internal fun buildGreeting(
    rawName: String,
    birthday: String,
    hour: Int,
    today: LocalDate,
    showName: Boolean = true,
    customName: String = "",
): Pair<String, String> {
    val studentName = rawName.trim().ifEmpty { "同学" }
    if (isBirthdayToday(birthday, today)) {
        return "🎂" to "生日快乐，$studentName"
    }
    val displayName = customName.trim().ifEmpty { studentName }
    val (emoji, base) = when (hour) {
        in 5..8 -> "☀️" to "早安"
        in 9..11 -> "🌞" to "上午好"
        in 12..13 -> "🍃" to "午安"
        in 14..17 -> "🌤️" to "下午好"
        in 18..19 -> "🌆" to "傍晚好"
        in 20..21 -> "🌙" to "晚上好"
        in 22..22 -> "🌃" to "晚安"
        else -> "🌌" to "夜深了"
    }
    return emoji to if (showName) "$base，$displayName" else base
}

/** 卡片仅顶部两角圆角，左右与底边铺满屏幕 */
private val CardTopShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ScheduleScreen(viewModel: MainViewModel, xuexitongModel: XuexitongViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val xuexitong by xuexitongModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val haptics = rememberAppHaptics()
    val openThemePicker = LocalOpenThemePicker.current
    val adaptive = LocalAdaptiveLayout.current
    val useTwoPane = adaptive.useScheduleTwoPane

    var showWeekSheet by remember { mutableStateOf(false) }
    var showSearch by remember { mutableStateOf(false) }
    var showPlusSheet by remember { mutableStateOf(false) }
    var exportSheetTab by remember { mutableStateOf<ScheduleExportTab?>(null) }
    var stylePickerCourseName by remember { mutableStateOf<String?>(null) }
    // 画布排课模式：复用主课表本身做编辑器（不是再弹一个填表抽屉）
    var arrange by remember { mutableStateOf<ArrangeState?>(null) }
    var editingCustomCourse by remember { mutableStateOf<CustomCourse?>(null) }
    // 排课模式下让底栏让位，否则液态玻璃底栏会压住底部表单
    val setArrangeMode = LocalArrangeMode.current
    LaunchedEffect(arrange != null) { setArrangeMode(arrange != null) }
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose { setArrangeMode(false) }
    }
    var showNoticeCenter by remember { mutableStateOf(false) }
    var showXuexitongLogin by remember { mutableStateOf(false) }
    var webDetailTarget by remember { mutableStateOf<Pair<String, String>?>(null) }
    var detailCourse by remember { mutableStateOf<CourseBlock?>(null) }
    var conflictGroup by remember { mutableStateOf<ScheduleSlotGroup?>(null) }

    // 宽屏双栏联动状态：跨旋转与折叠展开持久化
    var selectedCourseKey by rememberSaveable { mutableStateOf<String?>(null) }
    var hasAutoSelected by rememberSaveable { mutableStateOf(false) }
    var sidePaneTab by rememberSaveable { mutableStateOf(ScheduleSideTab.DETAIL) }
    var notesScope by rememberSaveable { mutableStateOf(NotesScopeFilter.CURRENT_COURSE) }
    var notesUndoneOnly by rememberSaveable { mutableStateOf(false) }
    var noteMode by rememberSaveable { mutableStateOf(SideNoteMode.LIST) }
    var activeNoteId by rememberSaveable { mutableStateOf<String?>(null) }
    var editNoteCourse by rememberSaveable { mutableStateOf("") }
    var editNoteInitialKind by rememberSaveable { mutableStateOf(NoteKind.NOTE) }
    var todoScope by rememberSaveable { mutableStateOf(TodoScopeFilter.ALL) }

    LaunchedEffect(Unit) { xuexitongModel.enter() }
    LaunchedEffect(state.openNoticesRequested, useTwoPane) {
        if (state.openNoticesRequested) {
            if (useTwoPane) {
                sidePaneTab = ScheduleSideTab.TODO
            } else {
                showNoticeCenter = true
            }
            viewModel.consumeOpenNotices()
        }
    }
    LaunchedEffect(xuexitong.loggedIn, xuexitong.sessionExpired) {
        if (xuexitong.loggedIn && !xuexitong.sessionExpired) showXuexitongLogin = false
    }

    val settings = state.settings
    val term = state.term ?: TermCalculator.autoTerm()
    val termStart = viewModel.termStartOf(settings, term)
    // 教务课表 + 用户手动添加课程（本地）合并展示
    val courses = (state.schedule?.courses.orEmpty()) + state.settings.customCourses.map { it.toCourseBlock() }
    val colorOverrides = remember(settings.courseMeta) { colorOverridesFromMeta(settings.courseMeta) }
    val autoPaletteMap = remember(courses) { paletteMapForCourses(courses) }
    val paletteMap = remember(courses, colorOverrides) { paletteMapForCourses(courses, colorOverrides) }
    val courseVisuals = remember(paletteMap, settings.courseMeta) {
        CourseVisualStyleMap(paletteMap = paletteMap, metaMap = settings.courseMeta)
    }
    val today = TermCalculator.today()
    val realWeek = remember(termStart, today) { TermCalculator.weekOf(termStart, today) }
    val scheduleHasLongshan = state.schedule?.courses?.takeIf { it.isNotEmpty() }?.any { "龙山" in it.campus }
    val effectiveCampusId = settings.effectiveCampusId(scheduleHasLongshan)
    val periodTimes = remember(settings) { settings.periodTimes() }

    val selectedCourse = remember(courses, settings.hiddenCourses, selectedCourseKey) {
        resolveSelectedCourse(courses, settings.hiddenCourses, selectedCourseKey)
    }
    val selectedConflictGroup = remember(courses, settings.hiddenCourses, state.week, selectedCourse) {
        selectedCourse?.let { findConflictGroupForCourse(courses, settings.hiddenCourses, state.week, it) }
    }

    fun selectCourseInPane(course: CourseBlock, switchWeekIfNeeded: Boolean, updateTab: Boolean = false) {
        selectedCourseKey = courseSelectionKey(course)
        hasAutoSelected = true
        if (switchWeekIfNeeded) {
            preferredWeekForCourse(course, state.week, realWeek, settings.termWeeks)?.let(viewModel::selectWeek)
        }
        if (updateTab) {
            val nextTab = nextTabOnCourseTap(sidePaneTab)
            sidePaneTab = nextTab
            if (nextTab == ScheduleSideTab.NOTES && noteMode != SideNoteMode.EDIT) {
                notesScope = NotesScopeFilter.CURRENT_COURSE
                noteMode = SideNoteMode.LIST
            }
        }
    }

    fun selectCourseByNameInPane(rawName: String) {
        matchCourseNameForLink(rawName, courses, settings.hiddenCourses, state.week)?.let { matched ->
            selectCourseInPane(matched, switchWeekIfNeeded = true, updateTab = false)
        }
    }

    // 竖屏展开/旋转到宽屏时，将正在查看的弹窗课程平滑交接到右侧面板
    LaunchedEffect(useTwoPane) {
        if (useTwoPane) {
            detailCourse?.let { c ->
                selectedCourseKey = courseSelectionKey(c)
                hasAutoSelected = true
                sidePaneTab = ScheduleSideTab.DETAIL
                detailCourse = null
            }
            conflictGroup?.let { g ->
                selectedCourseKey = courseSelectionKey(g.primary)
                hasAutoSelected = true
                sidePaneTab = ScheduleSideTab.DETAIL
                conflictGroup = null
            }
        }
    }

    // 桌面 Widget 深链：点击 Widget 课程 → 竖屏弹详情 / 宽屏定位并选中课程
    LaunchedEffect(state.widgetCourseKey, useTwoPane) {
        val key = state.widgetCourseKey ?: return@LaunchedEffect
        viewModel.consumeWidgetCourseKey()
        courses.firstOrNull { it.stableKey == key }?.let { course ->
            if (useTwoPane) {
                selectCourseInPane(course, switchWeekIfNeeded = true, updateTab = false)
                sidePaneTab = ScheduleSideTab.DETAIL
            } else {
                detailCourse = course
            }
        }
    }

    // 笔记提醒通知深链：点通知 → 竖屏弹详情 / 宽屏选中课程并直达笔记工作区
    LaunchedEffect(state.noteCourseRequested, useTwoPane) {
        val name = state.noteCourseRequested ?: return@LaunchedEffect
        viewModel.consumeNoteCourseRequest()
        if (useTwoPane) {
            matchCourseNameForLink(name, courses, settings.hiddenCourses, state.week)?.let { matched ->
                selectCourseInPane(matched, switchWeekIfNeeded = true, updateTab = false)
            }
            notesScope = NotesScopeFilter.CURRENT_COURSE
            noteMode = SideNoteMode.LIST
            sidePaneTab = ScheduleSideTab.NOTES
        } else {
            courses.firstOrNull { it.name == name }?.let { detailCourse = it }
        }
    }

    // 课程笔记一次载入常驻：几十条的小文件，进详情页再读会有可见的空白闪一下
    LaunchedEffect(Unit) {
        if (!state.courseNotesLoaded) viewModel.loadCourseNotes()
    }

    // 分校区实时天气（与桌面 Widget 共享按校区 15 分钟缓存，切换校区时自动切槽并刷新）
    var showWeatherSheet by remember { mutableStateOf(false) }
    var weatherSnapshot by remember(effectiveCampusId) {
        mutableStateOf(CampusWeatherRepository.cached(context, effectiveCampusId))
    }
    val legacyWeatherInfo = remember(effectiveCampusId, weatherSnapshot) {
        if (weatherSnapshot == null) WidgetWeather.cached(context, effectiveCampusId) else null
    }
    LaunchedEffect(effectiveCampusId) {
        CampusWeatherRepository.getOrRefresh(context, effectiveCampusId)?.let {
            weatherSnapshot = it
        }
    }

    // 卡片内容的折射源（与底栏完全同机制）
    val scheduleBackdrop = rememberLayerBackdrop()

    // 轻量问候：按设置决定是否展示称呼及自定义称呼，生日当天切换蛋糕与生日祝福
    val rawName = state.schedule?.student?.name.orEmpty()
    val birthday = state.schedule?.student?.birthday.orEmpty()
    val hour = remember { java.time.LocalTime.now().hour }
    val (greetEmoji, greetingText) = buildGreeting(
        rawName = rawName,
        birthday = birthday,
        hour = hour,
        today = today,
        showName = settings.showGreetingName,
        customName = settings.greetingName,
    )

    // 一级信息与待办倒计时共享单一前台感知时钟：仅在前台每 30 秒更新，切后台自动挂起
    val lifecycleOwner = LocalLifecycleOwner.current
    val clockTick by produceState(
        initialValue = java.time.LocalTime.now() to System.currentTimeMillis(),
        key1 = lifecycleOwner,
    ) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            value = java.time.LocalTime.now() to System.currentTimeMillis()
            while (true) {
                kotlinx.coroutines.delay(30_000)
                value = java.time.LocalTime.now() to System.currentTimeMillis()
            }
        }
    }
    val (nowClock, nowMillis) = clockTick
    val todayVisibleCourses = remember(
        state.schedule,
        settings.customCourses,
        settings.hiddenCourses,
        today,
        termStart,
        settings.termWeeks,
    ) {
        WeatherAdviceEngine.todayVisibleCourses(
            scheduleCourses = state.schedule?.courses.orEmpty(),
            customCourses = settings.customCourses,
            hiddenCourseKeys = settings.hiddenCourses,
            today = today,
            termStart = termStart,
            termWeeks = settings.termWeeks,
        )
    }
    val weatherAdvice = remember(weatherSnapshot, todayVisibleCourses, periodTimes, nowMillis, today) {
        weatherSnapshot?.let { snap ->
            WeatherAdviceEngine.analyze(
                snapshot = snap,
                todayCourses = todayVisibleCourses,
                periodTimes = periodTimes,
                nowMillis = nowMillis,
                today = today,
            )
        }
    }
    val courseStatus = remember(nowClock, courses, settings) {
        computeCourseStatus(
            courses = courses,
            hidden = settings.hiddenCourses,
            today = TermCalculator.today(),
            now = nowClock,
            termStart = termStart,
            termWeeks = settings.termWeeks,
            pts = settings.periodTimes(),
        )
    }
    val nextClassUi = courseStatus?.let {
        NextClassUi(
            statusTitle = it.title,
            courseName = it.name,
            timeText = it.timeText,
            place = it.place,
            startTime = it.timeText.substringBefore("–").substringBefore("-").trim(),
            teacher = it.teacher,
            dayPeriod = it.dayPeriod,
            autoFocus = it.autoFocus,
        )
    }

    val weatherLine = remember(weatherSnapshot, weatherAdvice, legacyWeatherInfo, effectiveCampusId, nowMillis, IsDark, BrandAccentText) {
        val snap = weatherSnapshot
        val adv = weatherAdvice
        val alertColor = when (adv?.homeBanner?.kind) {
            HomeBannerKind.EVENING_COOLING -> BrandAccentText
            else -> if (IsDark) Color(0xFFFFB74D) else Color(0xFFD97706)
        }
        buildAnnotatedString {
            if (snap != null && adv != null) {
                append("${adv.presentation.emoji} ${snap.current.temp}° · ${adv.presentation.label}")
                if (adv.homeBanner.text.isNotBlank()) {
                    append(" · ")
                    if (adv.homeBanner.isAlert) {
                        withStyle(SpanStyle(color = alertColor, fontWeight = FontWeight.Medium)) {
                            append(adv.homeBanner.text)
                        }
                    } else {
                        append(adv.homeBanner.text)
                    }
                }
                if (nowMillis - snap.fetchedAt >= 60 * 60_000L) {
                    withStyle(SpanStyle(color = InkGray.copy(alpha = 0.72f))) {
                        append(" · 缓存")
                    }
                }
            } else if (legacyWeatherInfo != null) {
                append(legacyWeatherInfo.displayLine())
            } else {
                append("${campusById(effectiveCampusId).shortName}天气")
            }
        }
    }

    // 宽屏首次进入自动选中今日正在上/下节课，避免右侧留白；用户主动返回概览后不再强行覆盖
    LaunchedEffect(useTwoPane, courses, settings.hiddenCourses) {
        if (useTwoPane && selectedCourseKey == null && !hasAutoSelected && courses.isNotEmpty()) {
            val defaultCourse = resolveDefaultCourse(
                courses = courses,
                hiddenCourses = settings.hiddenCourses,
                week = state.week,
                today = today,
                now = nowClock,
                termStart = termStart,
                termWeeks = settings.termWeeks,
                periodTimes = periodTimes,
            )
            if (defaultCourse != null) {
                selectedCourseKey = courseSelectionKey(defaultCourse)
            }
            hasAutoSelected = true
        }
    }

    val gridBottomInset = if (adaptive.useNavigationRail) adaptive.bottomBarInset else 116.dp
    val pendingTodoCount = remember(state.courseNotes, xuexitong.tasks, xuexitong.doneTaskKeys) {
        countPendingTodos(state.courseNotes, xuexitong.tasks, xuexitong.doneTaskKeys)
    }

    // 宽屏内联查看/编辑笔记时，系统返回键先收回到笔记列表
    BackHandler(
        enabled = useTwoPane && arrange == null && sidePaneTab == ScheduleSideTab.NOTES && noteMode != SideNoteMode.LIST,
    ) {
        noteMode = SideNoteMode.LIST
        activeNoteId = null
    }

    CompositionLocalProvider(LocalCourseVisuals provides courseVisuals) {
    if (useTwoPane) {
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .background(appBackground())
                .statusBarsPadding()
        ) {
            val sidePaneWidth = (maxWidth * 0.40f).coerceIn(280.dp, 420.dp)
            Row(Modifier.fillMaxSize()) {
                // ---- 左栏：课表头 + 紧凑通知条/智能卡 + 交互课表网格 ----
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    if (arrange == null) {
                        if (adaptive.isCompactHeight) {
                            TwoPaneCompactHeader(
                                greetEmoji = greetEmoji,
                                weatherTempText = weatherSnapshot?.current?.temp?.let { "$it°" },
                                week = state.week,
                                pendingTodoCount = pendingTodoCount,
                                nextClass = nextClassUi,
                                loggedIn = xuexitong.loggedIn,
                                sessionExpired = xuexitong.sessionExpired,
                                onOpenWeather = { showWeatherSheet = true },
                                onPrevWeek = { haptics.tick(); viewModel.changeWeek(-1) },
                                onNextWeek = { haptics.tick(); viewModel.changeWeek(1) },
                                onOpenWeekSheet = { showWeekSheet = true },
                                onOpenTodoPane = {
                                    if (pendingTodoCount > 0 || (xuexitong.loggedIn && !xuexitong.sessionExpired)) {
                                        sidePaneTab = ScheduleSideTab.TODO
                                    } else {
                                        showXuexitongLogin = true
                                    }
                                },
                                onOpenPlus = { showPlusSheet = true },
                            )
                        } else {
                            TwoPaneStandardHeader(
                                greetEmoji = greetEmoji,
                                greetingText = greetingText,
                                weatherLine = weatherLine,
                                week = state.week,
                                backdrop = scheduleBackdrop,
                                onOpenWeather = { showWeatherSheet = true },
                                onPrevWeek = { haptics.tick(); viewModel.changeWeek(-1) },
                                onNextWeek = { haptics.tick(); viewModel.changeWeek(1) },
                                onOpenWeekSheet = { showWeekSheet = true },
                                onOpenPlus = { showPlusSheet = true },
                            )
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp)
                                    .padding(bottom = 8.dp)
                            ) {
                                SmartNoticeCard(
                                    notices = xuexitong.notices,
                                    locallyReadIds = xuexitong.locallyReadIds,
                                    unreadCount = xuexitong.unreadCount,
                                    loggedIn = xuexitong.loggedIn,
                                    sessionExpired = xuexitong.sessionExpired,
                                    lastFetchAt = xuexitong.lastFetchAt,
                                    courses = courses,
                                    nextClass = nextClassUi,
                                    tasks = xuexitong.tasks,
                                    now = nowMillis,
                                    changesCount = xuexitong.changes.size,
                                    backdrop = scheduleBackdrop,
                                    onOpenCenter = { sidePaneTab = ScheduleSideTab.TODO },
                                    onConnect = { showXuexitongLogin = true },
                                )
                            }
                        }
                    } else {
                        ArrangeTopBar(onExit = {
                            arrange = null
                            editingCustomCourse = null
                        })
                        FlowRow(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            itemVerticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "第 ${state.week} 周",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = InkDark,
                            )
                            Text(
                                "左侧点空白格或拖色块，右侧填写课程信息",
                                fontSize = 11.sp,
                                color = InkGray,
                            )
                        }
                    }

                    Box(Modifier.weight(1f)) {
                        Column(
                            Modifier
                                .fillMaxSize()
                                .layerBackdrop(scheduleBackdrop)
                                .background(GlassSurfaceColor, CardTopShape)
                                .border(1.dp, GlassEdge, CardTopShape)
                                .clip(CardTopShape)
                                .then(
                                    if (arrange == null) Modifier.pointerDragWeekSwitch { delta ->
                                        haptics.tick()
                                        viewModel.changeWeek(delta)
                                    }
                                    else Modifier
                                )
                        ) {
                            WeekAnimatedGrid(
                                state = state,
                                courses = courses,
                                paletteMap = paletteMap,
                                termStart = termStart,
                                today = today,
                                nowClock = nowClock,
                                draft = arrange?.let { a ->
                                    GridDraft(
                                        slots = a.slots,
                                        activeIndex = a.activeIndex,
                                        conflictIndexes = a.conflictIndexes,
                                        label = a.name,
                                        place = a.place,
                                        onGesture = a::onGesture,
                                    )
                                },
                                selectedCourseKey = if (arrange == null) selectedCourse?.stableKey else null,
                                bottomInset = gridBottomInset,
                                useNavigationRail = adaptive.useNavigationRail,
                                onSlotClick = { group ->
                                    if (arrange == null) {
                                        val picked = group.courses.firstOrNull { it.stableKey == selectedCourseKey }
                                            ?: group.primary
                                        selectCourseInPane(picked, switchWeekIfNeeded = false, updateTab = true)
                                    }
                                },
                            )
                        }
                    }
                }

                // ---- 垂直细分割线 ----
                Box(
                    Modifier
                        .width(1.dp)
                        .fillMaxHeight()
                        .background(Hairline)
                )

                // ---- 右栏：画布排课表单（排课态）或三页联动工作区（正常态） ----
                Box(
                    Modifier
                        .width(sidePaneWidth)
                        .fillMaxHeight()
                        .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.End))
                ) {
                    val activeArrange = arrange
                    if (activeArrange != null) {
                        Column(
                            Modifier
                                .fillMaxSize()
                                .background(SheetColor)
                                .imePadding()
                                .verticalScroll(rememberScrollState()),
                        ) {
                            ArrangePanel(
                                state = activeArrange,
                                periodTimes = periodTimes,
                                onCancel = {
                                    arrange = null
                                    editingCustomCourse = null
                                },
                                onSave = {
                                    editingCustomCourse?.let { viewModel.removeCustomCourse(it) }
                                    val built = activeArrange.build()
                                    built.forEach { viewModel.addCustomCourse(it) }
                                    built.firstOrNull()?.toCourseBlock()?.let { savedBlock ->
                                        selectedCourseKey = courseSelectionKey(savedBlock)
                                        hasAutoSelected = true
                                    }
                                    val label = activeArrange.name.trim()
                                    val wasEditing = editingCustomCourse != null
                                    editingCustomCourse = null
                                    arrange = null
                                    Toast.makeText(
                                        context,
                                        if (wasEditing) "已更新课程：$label" else "已排入课表：$label",
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                },
                            )
                        }
                    } else {
                        ScheduleSidePane(
                            activeTab = sidePaneTab,
                            onSelectTab = { sidePaneTab = it },
                            selectedCourse = selectedCourse,
                            conflictGroup = selectedConflictGroup,
                            courses = courses,
                            hiddenCourses = settings.hiddenCourses,
                            paletteMap = paletteMap,
                            periodTimes = periodTimes,
                            courseMeta = settings.courseMeta,
                            allNotes = state.courseNotes,
                            xuexitong = xuexitong,
                            currentWeek = state.week,
                            realWeek = realWeek,
                            termWeeks = settings.termWeeks,
                            today = today,
                            nowClock = nowClock,
                            nowMillis = nowMillis,
                            termStart = termStart,
                            isCompactHeight = adaptive.isCompactHeight,
                            bottomInset = adaptive.bottomBarInset,
                            notesScope = notesScope,
                            onNotesScopeChange = { notesScope = it },
                            notesUndoneOnly = notesUndoneOnly,
                            onNotesUndoneOnlyChange = { notesUndoneOnly = it },
                            noteMode = noteMode,
                            activeNoteId = activeNoteId,
                            editNoteCourse = editNoteCourse,
                            editNoteInitialKind = editNoteInitialKind,
                            onNoteModeChange = { nextMode, nextId, courseName, initialKind ->
                                noteMode = nextMode
                                activeNoteId = nextId
                                editNoteCourse = courseName
                                editNoteInitialKind = initialKind
                            },
                            todoScope = todoScope,
                            onTodoScopeChange = { todoScope = it },
                            onSelectCourse = { course, switchWeek ->
                                selectCourseInPane(course, switchWeekIfNeeded = switchWeek, updateTab = false)
                            },
                            onClearSelection = {
                                selectedCourseKey = null
                                hasAutoSelected = true
                            },
                            onSelectCourseByName = ::selectCourseByNameInPane,
                            onJumpToWeek = { targetWeek ->
                                haptics.tick()
                                viewModel.selectWeek(targetWeek)
                            },
                            onStartReschedule = { course ->
                                editingCustomCourse = null
                                arrange = ArrangeState(
                                    courses = courses,
                                    termWeeks = settings.termWeeks,
                                    prefillName = course.name,
                                    prefillPlace = course.place,
                                    prefillSlots = listOf(ArrangeSlot(course.dayOfWeek, course.startPeriod, course.endPeriod)),
                                    prefillWeek = state.week,
                                ).apply {
                                    teacher = course.teacher
                                }
                            },
                            onEditCustomCourse = { course ->
                                val match = settings.customCourses.firstOrNull { it.toCourseBlock() == course }
                                if (match != null) {
                                    editingCustomCourse = match
                                    arrange = ArrangeState(
                                        courses = courses.filterNot { it == course },
                                        termWeeks = settings.termWeeks,
                                        prefillName = match.name,
                                        prefillPlace = match.place,
                                        prefillSlots = listOf(ArrangeSlot(match.dayOfWeek, match.startPeriod, match.endPeriod)),
                                    ).apply {
                                        teacher = match.teacher
                                        startWeek = match.startWeek.coerceIn(1, settings.termWeeks)
                                        endWeek = match.endWeek.coerceIn(startWeek, settings.termWeeks)
                                        oddOnly = match.oddOnly
                                        evenOnly = match.evenOnly
                                    }
                                }
                            },
                            onDeleteCustomCourse = { course ->
                                val match = settings.customCourses.firstOrNull { it.toCourseBlock() == course }
                                if (match != null) {
                                    viewModel.removeCustomCourse(match)
                                    if (selectedCourseKey == course.stableKey) {
                                        selectedCourseKey = null
                                        hasAutoSelected = true
                                    }
                                    Toast.makeText(context, "已删除手动课程《${course.name}》", Toast.LENGTH_SHORT).show()
                                }
                            },
                            onHideCourse = { course ->
                                viewModel.toggleCourseHidden(course.stableKey)
                                if (selectedCourseKey == course.stableKey) {
                                    selectedCourseKey = null
                                    hasAutoSelected = true
                                }
                                Toast.makeText(context, "已隐藏《${course.name}》，可在设置中恢复", Toast.LENGTH_SHORT).show()
                            },
                            onEditCourseStyle = { course ->
                                stylePickerCourseName = course.name
                            },
                            onSaveNote = { saved ->
                                viewModel.saveCourseNote(saved)
                                Toast.makeText(context, "已保存", Toast.LENGTH_SHORT).show()
                            },
                            onDeleteNote = { id -> viewModel.deleteCourseNote(id) },
                            onToggleNoteDone = { note -> viewModel.setCourseNoteDone(note.id, !note.done) },
                            onImportNoteImage = { bytes -> viewModel.importNoteImage(bytes) },
                            onRefreshXuexitong = { xuexitongModel.refresh() },
                            onConnectXuexitong = { showXuexitongLogin = true },
                            onOpenNoticeCenter = { showNoticeCenter = true },
                            onOpenChaoxing = { XuexitongLauncher.open(context) },
                            onTaskDone = { key, done -> xuexitongModel.setTaskDone(key, done) },
                            onApplyChange = { change ->
                                editingCustomCourse = null
                                arrange = buildArrangeState(change, courses, settings.termWeeks, termStart)
                            },
                            onOpenTaskDetail = { title, url -> webDetailTarget = title to url },
                        )
                    }
                }
            }
        }
    } else {
    Column(
        Modifier
            .fillMaxSize()
            .background(appBackground())
            .statusBarsPadding()
    ) {
        if (arrange == null) {
        Spacer(Modifier.height(2.dp))

        // ---- 头部：大 emoji（完全由天气决定）+ 问候 / 天气详情 ----
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                greetEmoji,
                fontSize = 34.sp,
                // ColorOS 等把 emoji 渲染成方形单色字形：强制用系统彩色 emoji 字体
                fontFamily = EmojiFontFamily,
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    greetingText,
                    style = MaterialTheme.typography.titleLarge,
                    color = InkDark,
                )
                Spacer(Modifier.height(2.dp))
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .liquidPress(pressedScale = 0.97f, haptic = HapticType.TICK) {
                            showWeatherSheet = true
                        }
                        .padding(vertical = 1.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = weatherLine,
                        fontSize = 12.sp,
                        color = InkGray,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = "查看天气详情",
                        tint = InkGray.copy(alpha = 0.72f),
                        modifier = Modifier.size(13.dp),
                    )
                }
            }
            GlassCircleButton(Icons.Filled.Add, "添加", scheduleBackdrop) { showPlusSheet = true }
        }

        // ---- 智能双模卡片：学习通通知 / 临近上课 ----
        Spacer(Modifier.height(10.dp))
        Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            SmartNoticeCard(
                notices = xuexitong.notices,
                locallyReadIds = xuexitong.locallyReadIds,
                unreadCount = xuexitong.unreadCount,
                loggedIn = xuexitong.loggedIn,
                sessionExpired = xuexitong.sessionExpired,
                lastFetchAt = xuexitong.lastFetchAt,
                courses = courses,
                nextClass = nextClassUi,
                tasks = xuexitong.tasks,
                now = nowMillis,
                changesCount = xuexitong.changes.size,
                // 与底栏同一套 backdrop：卡片边缘的折射反射课表内容
                backdrop = scheduleBackdrop,
                onOpenCenter = { showNoticeCenter = true },
                onConnect = { showXuexitongLogin = true },
            )
        }

        // ---- 周次上下文（二级信息） ----
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "第 ${state.week} 周",
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = InkDark,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .liquidPress(pressedScale = 0.94f, haptic = HapticType.TICK) { showWeekSheet = true }
                    .padding(horizontal = 4.dp, vertical = 2.dp),
            )
            Text(term.label, fontSize = 11.sp, color = InkGray)
        }
        } else {
            // 排课模式下顶替问候与智能卡的窄条：把可视高度全部让给课表
            ArrangeTopBar(onExit = { arrange = null; editingCustomCourse = null })
            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 7.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "第 ${state.week} 周",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = InkDark,
                )
                Text(
                    "点课表空白格开始排课",
                    fontSize = 11.sp,
                    color = InkGray,
                )
            }
        }

        // ---- 课表卡片：铺满左右与底部，仅顶部大圆角；左右拖拽切换周次 ----
        Box(Modifier.weight(1f)) {
            Column(
                Modifier
                    .fillMaxSize()
                    .layerBackdrop(scheduleBackdrop)
                    .background(GlassSurfaceColor, CardTopShape)
                    .border(1.dp, GlassEdge, CardTopShape)
                    .clip(CardTopShape) // 子元素背景（表头/网格）不越过顶部圆角
                    // 排课时不能再左右拖周次：横向手势要让给"拖着色块换天"
                    .then(
                        if (arrange == null) Modifier.pointerDragWeekSwitch { delta ->
                            haptics.tick()
                            viewModel.changeWeek(delta)
                        }
                        else Modifier
                    )
            ) {
                WeekAnimatedGrid(
                    state = state,
                    courses = courses,
                    paletteMap = paletteMap,
                    termStart = termStart,
                    today = today,
                    nowClock = nowClock,
                    draft = arrange?.let { a ->
                        GridDraft(
                            slots = a.slots,
                            activeIndex = a.activeIndex,
                            conflictIndexes = a.conflictIndexes,
                            label = a.name,
                            place = a.place,
                            onGesture = a::onGesture,
                        )
                    },
                    selectedCourseKey = null,
                    bottomInset = gridBottomInset,
                    useNavigationRail = adaptive.useNavigationRail,
                    onSlotClick = { group ->
                        if (arrange == null) {
                            if (group.hasConflict) conflictGroup = group else detailCourse = group.primary
                        }
                    },
                )
            }
        }

        // 底部精简表单：只填"课程信息"，时间已经在上面拖好了
        arrange?.let { a ->
            ArrangePanel(
                state = a,
                periodTimes = periodTimes,
                onCancel = { arrange = null; editingCustomCourse = null },
                onSave = {
                    editingCustomCourse?.let { viewModel.removeCustomCourse(it) }
                    a.build().forEach { viewModel.addCustomCourse(it) }
                    val label = a.name.trim()
                    val wasEditing = editingCustomCourse != null
                    editingCustomCourse = null
                    arrange = null
                    Toast.makeText(
                        context,
                        if (wasEditing) "已更新课程：$label" else "已排入课表：$label",
                        Toast.LENGTH_SHORT,
                    ).show()
                },
            )
        }
    }
    }

    // ---- 校区天气详情抽屉 ----
    if (showWeatherSheet) {
        WeatherDetailSheet(
            effectiveCampusId = effectiveCampusId,
            initialSnapshot = weatherSnapshot,
            todayCourses = todayVisibleCourses,
            periodTimes = periodTimes,
            nowMillis = nowMillis,
            today = today,
            onSnapshotUpdated = { updated ->
                if (updated.campusId == effectiveCampusId) {
                    weatherSnapshot = updated
                }
            },
            onDismiss = { showWeatherSheet = false },
        )
    }

    // ---- 学习通通知中心抽屉 ----
    if (showNoticeCenter) {
        NoticeCenterSheet(
            notices = xuexitong.notices,
            locallyReadIds = xuexitong.locallyReadIds,
            archivedIds = xuexitong.archivedIds,
            doneTaskKeys = xuexitong.doneTaskKeys,
            unreadCount = xuexitong.unreadCount,
            lastFetchAt = xuexitong.lastFetchAt,
            loggedIn = xuexitong.loggedIn,
            sessionExpired = xuexitong.sessionExpired,
            busy = xuexitong.busy,
            courses = courses,
            onDismiss = { showNoticeCenter = false },
            onRefresh = { xuexitongModel.refresh() },
            onMarkAllRead = { xuexitongModel.markAllRead() },
            onMarkRead = xuexitongModel::markRead,
            onArchive = xuexitongModel::archive,
            onUnarchive = xuexitongModel::unarchive,
            onArchiveRead = { xuexitongModel.archiveRead() },
            onTaskDone = { key, done -> xuexitongModel.setTaskDone(key, done) },
            onConnect = {
                showNoticeCenter = false
                showXuexitongLogin = true
            },
            onOpenChaoxing = { XuexitongLauncher.open(context) },
            now = nowMillis,
            onApplyChange = { change ->
                showNoticeCenter = false
                editingCustomCourse = null
                // 直接进画布排课：调课通知的新时间会作为幽灵块涂在课表上
                arrange = buildArrangeState(change, courses, settings.termWeeks, termStart)
            },
            cxCourses = xuexitong.courses,
            homeworks = xuexitong.homeworks,
            homeworkFailures = xuexitong.homeworkFailures,
            homeworkBusy = xuexitong.homeworkBusy,
            onRefreshHomework = { xuexitongModel.refreshHomework() },
            onOpenDetail = { title, url -> webDetailTarget = title to url },
        )
    }

    webDetailTarget?.let { (detailTitle, detailUrl) ->
        XuexitongWebViewDialog(
            title = detailTitle,
            url = detailUrl,
            cookies = xuexitongModel.cookiesForWebView(),
            cookieHeader = xuexitongModel.cookieHeaderFor(detailUrl),
            onFetchRawHtml = xuexitongModel::fetchRawHtml,
            onDismiss = { webDetailTarget = null },
        )
    }

    // ---- 学习通登录 ----
    if (showXuexitongLogin) {
        ModalBottomSheet(
            onDismissRequest = { showXuexitongLogin = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = SheetColor,
        ) {
            Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 28.dp)) {
                XuexitongLogin(
                    state = xuexitong,
                    model = xuexitongModel,
                    showHeading = true,
                    submitLabel = if (xuexitong.sessionExpired) "重新登录学习通" else "登录学习通",
                )
                ServiceMessage(xuexitong.message, xuexitong.error)
            }
        }
    }

    // ---- "+" 面板 ----
    if (showPlusSheet) {
        ModalBottomSheet(
            onDismissRequest = { showPlusSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = SheetColor,
        ) {
            Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 28.dp)) {
                Text("更多操作", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = InkDark)
                Spacer(Modifier.height(8.dp))
                PlusAction(Icons.Outlined.Checkroom, "添加课程") {
                    showPlusSheet = false
                    editingCustomCourse = null
                    arrange = buildArrangeState(null, courses, settings.termWeeks, termStart)
                }
                PlusAction(Icons.Filled.Search, "搜索课程") { showPlusSheet = false; showSearch = true }
                PlusAction(Icons.Outlined.CalendarMonth, "切换学期 / 周次") { showPlusSheet = false; showWeekSheet = true }
                PlusAction(Icons.Filled.Refresh, "立即刷新") { showPlusSheet = false; viewModel.refresh() }
                PlusAction(Icons.Filled.Today, "回到本周") { showPlusSheet = false; viewModel.jumpToday() }
                PlusAction(Icons.Outlined.Image, "导出高清课表图") {
                    showPlusSheet = false
                    exportSheetTab = ScheduleExportTab.IMAGE
                }
                PlusAction(Icons.Outlined.EventAvailable, "同步日历 / 导出 .ics") {
                    showPlusSheet = false
                    exportSheetTab = ScheduleExportTab.CALENDAR
                }
                PlusAction(Icons.Outlined.Palette, "外观与主题", haptic = HapticType.CONFIRM) {
                    showPlusSheet = false
                    openThemePicker()
                }
                HorizontalDivider(color = Hairline)
                PlusAction(Icons.AutoMirrored.Outlined.Logout, "退出登录", tint = Color(0xFFD64541), haptic = HapticType.REJECT) {
                    showPlusSheet = false
                    viewModel.logout()
                }
            }
        }
    }

    // ---- 导出高清课表图 / 系统日历同步 ----
    exportSheetTab?.let { tab ->
        ScheduleExportSheet(
            initialTab = tab,
            courses = courses,
            hiddenCourses = settings.hiddenCourses,
            paletteMap = paletteMap,
            term = term,
            termStart = termStart,
            termWeeks = settings.termWeeks,
            week = state.week,
            periodTimes = periodTimes,
            defaultShowWeekend = settings.showWeekend,
            campusName = campusById(effectiveCampusId).shortName,
            periodProfileName = settings.activePeriodProfile().name,
            onDismiss = { exportSheetTab = null },
        )
    }

    // ---- 学期 / 周次选择 ----
    if (showWeekSheet) {
        ModalBottomSheet(
            onDismissRequest = { showWeekSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = SheetColor,
        ) {
            Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp)) {
                Text("学期", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = InkDark)
                Spacer(Modifier.height(10.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TermCalculator.selectableTerms(term).forEach { t ->
                        FilterChip(
                            selected = t == term,
                            onClick = {
                                haptics.tick()
                                viewModel.selectTerm(t)
                                showWeekSheet = false
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = ChipBg,
                                selectedContainerColor = ChipSelBg,
                                labelColor = ChipText,
                                selectedLabelColor = ChipSelText,
                            ),
                            label = { Text("${t.xnm}-${(t.xnm + 1) % 100} 第${t.term}学期") },
                        )
                    }
                }

                Spacer(Modifier.height(18.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("周次", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = InkDark)
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = {
                        haptics.tick()
                        viewModel.jumpToday()
                        showWeekSheet = false
                    }) { Text("回到本周", color = BrandAccentText) }
                }
                if (today.isBefore(termStart) || realWeek > settings.termWeeks) {
                    Text(
                        if (today.isBefore(termStart)) "本学期尚未开始" else "本学期已结束（共 ${settings.termWeeks} 周）",
                        fontSize = 12.sp,
                        color = InkGray,
                    )
                    Spacer(Modifier.height(8.dp))
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (w in 1..settings.termWeeks) {
                        FilterChip(
                            selected = w == state.week,
                            onClick = {
                                haptics.tick()
                                viewModel.selectWeek(w)
                                showWeekSheet = false
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = ChipBg,
                                selectedContainerColor = ChipSelBg,
                                labelColor = ChipText,
                                selectedLabelColor = ChipSelText,
                            ),
                            label = {
                                Text(if (w == realWeek && !today.isBefore(termStart)) "本周($w)" else "$w")
                            },
                        )
                    }
                }
            }
        }
    }

    // ---- 搜索 ----
    if (showSearch) {
        SearchSheet(
            courses = courses,
            paletteMap = paletteMap,
            periodTimes = periodTimes,
            onDismiss = { showSearch = false },
            onPick = {
                showSearch = false
                if (useTwoPane) {
                    selectCourseInPane(it, switchWeekIfNeeded = true, updateTab = false)
                    sidePaneTab = ScheduleSideTab.DETAIL
                } else {
                    detailCourse = it
                }
            },
        )
    }

    // ---- 冲突课程选择（仅竖屏单栏使用；宽屏直接在右侧详情区切换） ----
    if (!useTwoPane) {
    conflictGroup?.let { picked ->
        val currentDayCourses = courses.filter {
            it.dayOfWeek == picked.dayOfWeek &&
                it.coversWeek(state.week) &&
                it.stableKey !in settings.hiddenCourses
        }
        val liveGroup = groupDayConflicts(currentDayCourses).firstOrNull { g ->
            g.startPeriod <= picked.endPeriod && picked.startPeriod <= g.endPeriod
        }
        if (liveGroup == null || !liveGroup.hasConflict) {
            LaunchedEffect(picked, liveGroup) { conflictGroup = null }
        } else {
            ConflictCoursesSheet(
                group = liveGroup,
                paletteMap = paletteMap,
                periodTimes = settings.periodTimes(),
                onDismiss = { conflictGroup = null },
                onPickCourse = { course ->
                    conflictGroup = null
                    detailCourse = course
                },
                onHideCourse = { course ->
                    viewModel.toggleCourseHidden(course.stableKey)
                    Toast.makeText(context, "已隐藏《${course.name}》，可在设置中恢复", Toast.LENGTH_SHORT).show()
                },
                onDeleteCustomCourse = { course ->
                    val match = settings.customCourses.firstOrNull { it.toCourseBlock() == course }
                    if (match != null) {
                        viewModel.removeCustomCourse(match)
                        Toast.makeText(context, "已删除手动课程《${course.name}》", Toast.LENGTH_SHORT).show()
                    }
                },
            )
        }
    }

    // ---- 课程详情 ----
    detailCourse?.let { course ->
        var noteEditor by remember(course.stableKey) { mutableStateOf<CourseNote?>(null) }
        var noteEditorOpen by remember(course.stableKey) { mutableStateOf(false) }
        // 查看与编辑分两层：点笔记先看（大图/全文），要改再点笔进编辑器
        var noteView by remember(course.stableKey) { mutableStateOf<CourseNote?>(null) }
        val courseNotes = state.courseNotes.filter { it.course == course.name }
        // 详情页在「查看/编辑/配色选择」开着时收起：两层 BottomSheet 叠在一起，下层卡片会透上来，
        // 看起来像渲染错位；关掉上层（保存/返回）详情页会原样回来
        if (!noteEditorOpen && noteView == null && stylePickerCourseName == null) {
            CourseDetailSheet(
                course = course,
                periodTimes = settings.periodTimes(),
                notes = courseNotes,
                onDismiss = { detailCourse = null },
                onEditStyle = { stylePickerCourseName = course.name },
                onAddNote = {
                    noteEditor = null
                    noteEditorOpen = true
                },
                onOpenNote = { noteView = it },
                onToggleNoteDone = { viewModel.setCourseNoteDone(it.id, !it.done) },
            )
        }
        noteView?.let { viewed ->
            // 笔记可能刚被删除或改了勾选状态，永远按 id 取最新一份
            val live = state.courseNotes.firstOrNull { it.id == viewed.id } ?: viewed
            NoteViewSheet(
                courseName = course.name,
                note = live,
                onDismiss = { noteView = null },
                onEdit = {
                    noteEditor = live
                    noteView = null
                    noteEditorOpen = true
                },
                onDelete = {
                    viewModel.deleteCourseNote(live.id)
                    noteView = null
                },
            )
        }
        if (noteEditorOpen) {
            NoteEditorSheet(
                courseName = course.name,
                existing = noteEditor,
                onDismiss = { noteEditorOpen = false },
                onSave = {
                    viewModel.saveCourseNote(it)
                    noteEditorOpen = false
                    Toast.makeText(context, "已保存", Toast.LENGTH_SHORT).show()
                },
                onDelete = {
                    viewModel.deleteCourseNote(it)
                    noteEditorOpen = false
                },
                onImportImage = { bytes -> viewModel.importNoteImage(bytes) },
            )
        }
    }
    }

    // ---- 单门课程色卡与学科图标自定义 ----
    stylePickerCourseName?.let { targetName ->
        val meta = settings.courseMeta[targetName]
        val autoPal = autoPaletteMap[targetName] ?: paletteFor(targetName)
        CourseStylePickerSheet(
            courseName = targetName,
            autoPalette = autoPal,
            currentColorIndex = meta?.colorIndex,
            currentIconKey = meta?.iconKey,
            onSave = { colorIdx, iconKey ->
                viewModel.setCourseStyle(targetName, colorIdx, iconKey)
            },
            onDismiss = { stylePickerCourseName = null },
        )
    }
    }
}

// ---------------------------------------------------------------- 宽屏左栏头部

@Composable
private fun TwoPaneStandardHeader(
    greetEmoji: String,
    greetingText: String,
    weatherLine: AnnotatedString,
    week: Int,
    backdrop: Backdrop,
    onOpenWeather: () -> Unit,
    onPrevWeek: () -> Unit,
    onNextWeek: () -> Unit,
    onOpenWeekSheet: () -> Unit,
    onOpenPlus: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            greetEmoji,
            fontSize = 28.sp,
            fontFamily = EmojiFontFamily,
        )
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(
                greetingText,
                fontSize = 18.sp,
                lineHeight = 23.sp,
                fontWeight = FontWeight.Bold,
                color = InkDark,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .liquidPress(pressedScale = 0.97f, haptic = HapticType.TICK, onClick = onOpenWeather)
                    .padding(vertical = 1.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = weatherLine,
                    fontSize = 11.5.sp,
                    color = InkGray,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = "查看天气详情",
                    tint = InkGray.copy(alpha = 0.72f),
                    modifier = Modifier.size(13.dp),
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        WeekSwitchCapsule(
            week = week,
            onPrevWeek = onPrevWeek,
            onNextWeek = onNextWeek,
            onOpenWeekSheet = onOpenWeekSheet,
        )
        Spacer(Modifier.width(8.dp))
        GlassCircleButton(Icons.Filled.Add, "添加", backdrop, onClick = onOpenPlus)
    }
}

@Composable
private fun TwoPaneCompactHeader(
    greetEmoji: String,
    weatherTempText: String?,
    week: Int,
    pendingTodoCount: Int,
    nextClass: NextClassUi?,
    loggedIn: Boolean,
    sessionExpired: Boolean,
    onOpenWeather: () -> Unit,
    onPrevWeek: () -> Unit,
    onNextWeek: () -> Unit,
    onOpenWeekSheet: () -> Unit,
    onOpenTodoPane: () -> Unit,
    onOpenPlus: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .liquidPress(pressedScale = 0.92f, haptic = HapticType.TICK, onClick = onOpenWeather)
                .padding(horizontal = 4.dp, vertical = 2.dp),
        ) {
            Text(greetEmoji, fontSize = 19.sp, fontFamily = EmojiFontFamily)
            if (!weatherTempText.isNullOrBlank()) {
                Spacer(Modifier.width(3.dp))
                Text(
                    weatherTempText,
                    fontSize = 11.5.sp,
                    lineHeight = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = InkMid,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
        WeekSwitchCapsule(
            week = week,
            onPrevWeek = onPrevWeek,
            onNextWeek = onNextWeek,
            onOpenWeekSheet = onOpenWeekSheet,
        )
        // 紧凑高度下将通知/下节课折叠成一枚单行胶囊，把垂直空间留给课表网格
        val pillText = when {
            sessionExpired -> "学习通已失效"
            pendingTodoCount > 0 -> "待办 $pendingTodoCount"
            !loggedIn -> "连接学习通"
            nextClass != null && nextClass.courseName.isNotBlank() && nextClass.courseName != "近期无更多课程" ->
                "${nextClass.startTime.takeIf { it.isNotBlank() }?.let { "$it " }.orEmpty()}${nextClass.courseName}"
            else -> "通知/待办"
        }
        val pillBg = when {
            sessionExpired -> NoticeDangerBg
            pendingTodoCount > 0 -> BrandGreenSoft
            else -> CardWhite
        }
        val pillFg = when {
            sessionExpired -> NoticeDangerFg
            pendingTodoCount > 0 -> BrandAccentText
            else -> InkMid
        }
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            Text(
                pillText,
                fontSize = 11.5.sp,
                lineHeight = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = pillFg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(pillBg)
                    .border(1.dp, Hairline, RoundedCornerShape(50))
                    .liquidPress(pressedScale = 0.95f, haptic = HapticType.TICK, onClick = onOpenTodoPane)
                    .padding(horizontal = 10.dp, vertical = 5.dp),
            )
        }
        Box(
            Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(CardWhite)
                .border(1.dp, Hairline, CircleShape)
                .liquidPress(pressedScale = 0.92f, haptic = HapticType.CONFIRM, onClick = onOpenPlus),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.Add, "添加", Modifier.size(17.dp), tint = InkDark)
        }
    }
}

@Composable
private fun WeekSwitchCapsule(
    week: Int,
    onPrevWeek: () -> Unit,
    onNextWeek: () -> Unit,
    onOpenWeekSheet: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(CardWhite)
            .border(1.dp, Hairline, RoundedCornerShape(50))
            .padding(horizontal = 3.dp, vertical = 2.dp),
    ) {
        Icon(
            Icons.Outlined.ChevronLeft,
            "上一周",
            tint = InkMid,
            modifier = Modifier
                .size(24.dp)
                .clip(CircleShape)
                .liquidPress(pressedScale = 0.88f, haptic = HapticType.TICK, onClick = onPrevWeek)
                .padding(3.dp),
        )
        Text(
            "第 $week 周",
            fontSize = 12.5.sp,
            lineHeight = 16.sp,
            fontWeight = FontWeight.SemiBold,
            color = InkDark,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .liquidPress(pressedScale = 0.94f, haptic = HapticType.TICK, onClick = onOpenWeekSheet)
                .padding(horizontal = 5.dp, vertical = 3.dp),
        )
        Icon(
            Icons.Outlined.ChevronRight,
            "下一周",
            tint = InkMid,
            modifier = Modifier
                .size(24.dp)
                .clip(CircleShape)
                .liquidPress(pressedScale = 0.88f, haptic = HapticType.TICK, onClick = onNextWeek)
                .padding(3.dp),
        )
    }
}

// ---------------------------------------------------------------- 周视图网格

@Composable
private fun WeekAnimatedGrid(
    state: top.kiespro.stdu.ui.MainUiState,
    courses: List<CourseBlock>,
    paletteMap: Map<String, CoursePalette>,
    termStart: LocalDate,
    today: LocalDate,
    nowClock: LocalTime,
    draft: GridDraft? = null,
    selectedCourseKey: String? = null,
    bottomInset: Dp = 116.dp,
    useNavigationRail: Boolean = false,
    onSlotClick: (ScheduleSlotGroup) -> Unit,
) {
    val settings = state.settings
    AnimatedContent(
        targetState = state.week,
        transitionSpec = {
            val dir = if (targetState > initialState) 1 else -1
            val move = tween<IntOffset>(300, easing = FastOutSlowInEasing)
            (slideInHorizontally(move) { it * dir } + fadeIn(tween(180))) togetherWith
                (slideOutHorizontally(move) { -it * dir } + fadeOut(tween(180)))
        },
        label = "weekSlide",
    ) { week ->
        val ws = TermCalculator.weekStart(termStart, week)
        val wc = courses.filter { it.coversWeek(week) && it.stableKey !in settings.hiddenCourses }
        val we = ws.plusDays(6)
        val dow = today.takeIf { !it.isBefore(ws) && !it.isAfter(we) }
        val listScroll = rememberScrollState()
        SyncBarScrim(listScroll)
        // 排课时把草稿时段滚进视野：点「加时段」会挑一段最近的空闲时间（常在 9-11 节），
        // 它可能落在屏幕外，不滚过去用户会以为按钮点了没反应
        val draftTop = draft?.slots?.getOrNull(draft.activeIndex)?.start
        val density = androidx.compose.ui.platform.LocalDensity.current
        LaunchedEffect(draftTop) {
            if (draftTop == null) return@LaunchedEffect
            val rowPx = with(density) { ScheduleRowHeight.toPx() }
            // 往上留一行做上下文，别把草稿卡顶到表头下面
            val target = ((draftTop - 2) * rowPx).toInt().coerceAtLeast(0)
            listScroll.animateScrollTo(target)
        }
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(listScroll)
        ) {
            ScheduleGrid(
                weekCourses = wc,
                weekStart = ws,
                today = dow,
                periodTimes = settings.periodTimes(),
                nowTime = nowClock,
                paletteMap = paletteMap,
                showWeekend = settings.showWeekend,
                draft = draft,
                selectedCourseKey = selectedCourseKey,
                onSlotClick = onSlotClick,
            )
            if (useNavigationRail) {
                Spacer(Modifier.navigationBarsPadding().height(bottomInset))
            } else {
                Spacer(Modifier.height(bottomInset))
            }
        }
    }
}

// ---------------------------------------------------------------- 通用组件

@Composable
private fun GlassCircleButton(
    icon: ImageVector,
    contentDescription: String,
    backdrop: Backdrop,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .size(44.dp)
            .liquidPress(pressedScale = 0.92f, haptic = HapticType.CONFIRM, onClick = onClick)
            .liquidGlassSurface(backdrop = backdrop, elevation = GlassElevation.Control),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription, Modifier.size(20.dp), tint = InkDark)
    }
}

@Composable
private fun PlusAction(
    icon: ImageVector,
    title: String,
    tint: Color = InkDark,
    haptic: HapticType = HapticType.TAP,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .liquidPress(pressedScale = 0.985f, pressedAlpha = 0.90f, haptic = haptic, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = if (tint == InkDark) BrandIcon else tint)
        Spacer(Modifier.width(12.dp))
        Text(title, fontSize = 14.sp, color = tint)
    }
}

/** 课表滚动 → 底栏遮罩联动（滚动时加深，静止回透） */
@Composable
private fun SyncBarScrim(scrollState: androidx.compose.foundation.ScrollState) {
    LaunchedEffect(scrollState) {
        snapshotFlow { scrollState.isScrollInProgress }
            .collectLatest { scrolling ->
                animate(
                    initialValue = GlassBarState.scrimBoost,
                    targetValue = if (scrolling) 1f else 0f,
                    animationSpec = tween(400),
                ) { v, _ -> GlassBarState.scrimBoost = v }
            }
    }
}

/** 左右拖拽切换上一周/下一周 */
private fun Modifier.pointerDragWeekSwitch(onSwitch: (Int) -> Unit): Modifier =
    pointerInput(Unit) {
        var acc = 0f
        detectHorizontalDragGestures(
            onDragStart = { acc = 0f },
            onDragEnd = {
                if (acc < -90f) onSwitch(1) else if (acc > 90f) onSwitch(-1)
            },
        ) { change, dragAmount ->
            acc += dragAmount
            change.consume()
        }
    }

// ---------------------------------------------------------------- 冲突课程选择

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConflictCoursesSheet(
    group: ScheduleSlotGroup,
    paletteMap: Map<String, CoursePalette>,
    periodTimes: List<PeriodTime>,
    onDismiss: () -> Unit,
    onPickCourse: (CourseBlock) -> Unit,
    onHideCourse: (CourseBlock) -> Unit,
    onDeleteCustomCourse: (CourseBlock) -> Unit,
) {
    val dayLabel = SCHEDULE_DAY_NAMES[(group.dayOfWeek - 1).coerceIn(0, 6)]
    val spanLabel = periodSpanText(group.startPeriod, group.endPeriod)
    val conflictRed = if (IsDark) Color(0xFFF08A8A) else Color(0xFFD64541)
    val customAmber = if (IsDark) Color(0xFFFBBF24) else Color(0xFFD97706)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = SheetColor,
    ) {
        Column(
            Modifier
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(conflictRed)
                )
                Text(
                    "课程冲突",
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    color = InkDark,
                )
            }
            Text(
                "$dayLabel $spanLabel 共有 ${group.courses.size} 门重叠课程，点击查看详情",
                fontSize = 12.5.sp,
                color = InkMid,
                modifier = Modifier.padding(top = 4.dp),
            )
            Spacer(Modifier.height(14.dp))
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(CardWhite)
                    .border(1.dp, Hairline, RoundedCornerShape(18.dp))
            ) {
                group.courses.forEachIndexed { idx, course ->
                    val pal = paletteMap[course.name] ?: paletteFor(course.name)
                    val tagText = when {
                        course.isCustom -> "手动添加"
                        "重修" in course.className -> "重修"
                        else -> "教务"
                    }
                    val tagTint = when {
                        "重修" in course.className -> conflictRed
                        course.isCustom -> customAmber
                        else -> InkMid
                    }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onPickCourse(course) }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier
                                .width(4.dp)
                                .height(36.dp)
                                .clip(CircleShape)
                                .background(pal.dot)
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    course.name,
                                    fontSize = 14.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = InkDark,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                Box(
                                    Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(tagTint.copy(alpha = 0.14f))
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                ) {
                                    Text(
                                        tagText,
                                        fontSize = 10.sp,
                                        lineHeight = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = tagTint,
                                    )
                                }
                            }
                            Text(
                                "${periodSpanText(course.startPeriod, course.endPeriod)} · ${periodRangeText(periodTimes, course.startPeriod, course.endPeriod)}",
                                fontSize = 12.sp,
                                color = InkMid,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val meta = listOf(course.place, course.teacher).filter { it.isNotBlank() }.joinToString(" · ")
                            if (meta.isNotBlank()) {
                                Text(
                                    meta,
                                    fontSize = 11.5.sp,
                                    color = InkGray,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Spacer(Modifier.width(6.dp))
                        if (course.isCustom) {
                            TextButton(onClick = { onDeleteCustomCourse(course) }) {
                                Text("删除", fontSize = 12.sp, color = conflictRed, fontWeight = FontWeight.Medium)
                            }
                        } else {
                            TextButton(onClick = { onHideCourse(course) }) {
                                Text("隐藏", fontSize = 12.sp, color = InkMid, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                    if (idx < group.courses.lastIndex) {
                        HorizontalDivider(
                            Modifier.padding(start = 30.dp),
                            thickness = 0.5.dp,
                            color = Hairline,
                        )
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- 课程详情

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CourseDetailSheet(
    course: CourseBlock,
    periodTimes: List<PeriodTime>,
    notes: List<CourseNote>,
    onDismiss: () -> Unit,
    onEditStyle: () -> Unit,
    onAddNote: () -> Unit,
    onOpenNote: (CourseNote) -> Unit,
    onToggleNoteDone: (CourseNote) -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = SheetColor,
    ) {
        Column(
            Modifier
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // 用课程自己的配色与学科图标：点头像或右侧胶囊可手动覆盖色卡与图标
                Box(
                    modifier = Modifier
                        .liquidPress(pressedScale = 0.94f, haptic = HapticType.TICK, onClick = onEditStyle),
                ) {
                    CourseMonogram(course.name, size = 58.dp, corner = 17.dp, fontSize = 23.sp)
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .offset(x = 3.dp, y = 3.dp)
                            .size(21.dp)
                            .clip(CircleShape)
                            .background(CardWhite)
                            .border(1.dp, Hairline, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Outlined.Palette,
                            contentDescription = "自定义配色与图标",
                            tint = BrandIcon,
                            modifier = Modifier.size(12.dp),
                        )
                    }
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        course.name,
                        fontSize = 19.sp,
                        lineHeight = 25.sp,
                        fontWeight = FontWeight.Bold,
                        color = InkDark,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        "${course.teacher.ifBlank { "教师待定" }} · ${course.place.ifBlank { "教室待定" }}",
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        color = InkMid,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(BrandGreenSoft)
                        .liquidPress(pressedScale = 0.94f, haptic = HapticType.TICK, onClick = onEditStyle)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Icon(Icons.Outlined.Palette, null, Modifier.size(14.dp), tint = BrandAccentText)
                    Spacer(Modifier.width(4.dp))
                    Text("色卡图标", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = BrandAccentText)
                }
            }
            Spacer(Modifier.height(16.dp))
            DetailInfoRow(
                Icons.Outlined.Schedule, "时间",
                "${SCHEDULE_DAY_NAMES[course.dayOfWeek - 1]} ${periodRangeText(periodTimes, course.startPeriod, course.endPeriod)}（${periodSpanText(course.startPeriod, course.endPeriod)}）",
            )
            DetailInfoRow(Icons.AutoMirrored.Outlined.Notes, "周次", course.weeksText.ifBlank { course.weeks.joinToString("、") })
            DetailInfoRow(Icons.Outlined.LocationOn, "地点", course.place.ifBlank { "—" })
            ClassroomDirections(course.place, course.campus)
            DetailInfoRow(Icons.Outlined.Person, "教师", course.teacher.ifBlank { "—" })
            DetailInfoRow(Icons.Outlined.LocationCity, "校区", course.campus.ifBlank { "—" })
            DetailInfoRow(Icons.Outlined.School, "教学班", course.className.ifBlank { "—" })

            Spacer(Modifier.height(18.dp))
            CourseNotesSection(
                notes = notes,
                onAdd = onAddNote,
                onOpen = onOpenNote,
                onToggleDone = onToggleNoteDone,
            )
        }
    }
}

@Composable
internal fun DetailInfoRow(icon: ImageVector, label: String, value: String) {
    AdaptivePair(
        modifier = Modifier.padding(vertical = 6.dp),
        leading = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(icon, null, Modifier.size(17.dp), tint = InkGray)
                Text(label, fontSize = 13.sp, color = InkGray)
            }
        },
    ) {
        Text(
            value,
            fontSize = 13.sp,
            color = InkDark,
            fontWeight = FontWeight.Medium,
        )
    }
}

// ---------------------------------------------------------------- 搜索

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SearchSheet(
    courses: List<CourseBlock>,
    paletteMap: Map<String, CoursePalette>,
    periodTimes: List<PeriodTime>,
    onDismiss: () -> Unit,
    onPick: (CourseBlock) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = SheetColor,
    ) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("搜索课程 / 教师 / 教室") },
                leadingIcon = { Icon(Icons.Filled.Search, null, tint = InkGray) },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            val trimmed = query.trim()
            val results = if (trimmed.isEmpty()) emptyList() else courses.filter {
                it.name.contains(trimmed, true) ||
                    it.teacher.contains(trimmed, true) ||
                    it.place.contains(trimmed, true)
            }
            if (results.isEmpty()) {
                Text(
                    if (trimmed.isEmpty()) "输入关键词查找本学期课程" else "没有匹配的课程",
                    fontSize = 13.sp,
                    color = InkGray,
                    modifier = Modifier.padding(vertical = 18.dp).fillMaxWidth(),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            } else {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    results.forEach { c ->
                        SearchResultRow(c, periodTimes, paletteMap, onClick = { onPick(c) })
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchResultRow(
    course: CourseBlock,
    periodTimes: List<PeriodTime>,
    paletteMap: Map<String, CoursePalette>,
    onClick: () -> Unit,
) {
    val pal = paletteMap[course.name] ?: paletteFor(course.name)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .liquidPress(pressedScale = 0.985f, pressedAlpha = 0.90f, haptic = HapticType.TAP, onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(pal.container))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(course.name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = InkDark)
            Text(
                "${periodRangeText(periodTimes, course.startPeriod, course.endPeriod)} · ${course.place}",
                fontSize = 12.sp,
                color = InkMid,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(SCHEDULE_DAY_NAMES[course.dayOfWeek - 1], fontSize = 12.sp, color = InkGray)
        Spacer(Modifier.width(8.dp))
        Text("第${course.startPeriod}-${course.endPeriod}节", fontSize = 12.sp, color = InkGray)
    }
}



// ---------------------------------------------------------------- 动态课程状态

private data class CourseStatus(
    val title: String,
    val name: String,
    val timeText: String,
    val place: String,
    /** 任课老师：首页卡把它和教室并排做成两个小胶囊。 */
    val teacher: String = "",
    /** 「周一 第2-3节」：直接给课表格子里的坐标，比纯时间更容易对上课程表。 */
    val dayPeriod: String = "",
    /** 正在上课或距上课 ≤ 30 分钟：首页卡片自动切到课程模式。 */
    val autoFocus: Boolean = false,
)

private fun durationText(minutes: Long): String =
    if (minutes < 60) "${minutes}分钟"
    else "${minutes / 60}小时" + (if (minutes % 60 > 0) "${minutes % 60}分钟" else "")

private fun computeCourseStatus(
    courses: List<CourseBlock>,
    hidden: Set<String>,
    today: LocalDate,
    now: LocalTime,
    termStart: LocalDate,
    termWeeks: Int,
    pts: List<PeriodTime>,
): CourseStatus? {
    if (courses.isEmpty() || pts.isEmpty()) return null
    val realWeek = TermCalculator.weekOf(termStart, today)
    val inTerm = !today.isBefore(termStart) && realWeek <= termWeeks

    fun startOf(p: Int) = pts.getOrNull(p - 1)?.let { LocalTime.of(it.startHour, it.startMinute) }
    fun endOf(p: Int) = pts.getOrNull(p - 1)?.let { LocalTime.of(it.endHour, it.endMinute) }
    fun dayCourses(day: LocalDate, week: Int): List<CourseBlock> =
        courses.filter {
            it.dayOfWeek == day.dayOfWeek.value && week in it.weeks && it.stableKey !in hidden
        }.sortedBy { it.startPeriod }

    // 卡片上「周一 第2-3节」这两个信息来自课表格子本身，用户对着课表能立刻定位
    fun dayPeriodOf(day: LocalDate, c: CourseBlock): String {
        val wd = "一二三四五六日"[day.dayOfWeek.value - 1]
        val start = c.startPeriod
        val end = c.endPeriod
        val period = if (end > start) "第${start}-${end}节" else "第${start}节"
        return "周$wd $period"
    }

    if (inTerm) {
        val list = dayCourses(today, realWeek)
        for (c in list) {
            val st = startOf(c.startPeriod)
            val en = endOf(c.endPeriod)
            if (st != null && en != null && !now.isBefore(st) && !now.isAfter(en)) {
                val mins = java.time.Duration.between(now, en).toMinutes().coerceAtLeast(0)
                return CourseStatus(
                    "正在上课 · 还有${durationText(mins)}下课", c.name, "$st–$en", c.place,
                    teacher = c.teacher,
                    dayPeriod = dayPeriodOf(today, c),
                    autoFocus = true,
                )
            }
        }
        for (c in list) {
            val st = startOf(c.startPeriod) ?: continue
            if (now.isBefore(st)) {
                val mins = java.time.Duration.between(now, st).toMinutes()
                return CourseStatus(
                    "下一节课 · ${durationText(mins)}后", c.name, "$st–${endOf(c.endPeriod)}", c.place,
                    teacher = c.teacher,
                    dayPeriod = dayPeriodOf(today, c),
                    autoFocus = mins <= 30,
                )
            }
        }
    }
    for (d in 1..7L) {
        val day = today.plusDays(d)
        val week = TermCalculator.weekOf(termStart, day)
        if (week < 1 || week > termWeeks) continue
        val first = dayCourses(day, week).firstOrNull() ?: continue
        val st = startOf(first.startPeriod) ?: continue
        val dayLabel = if (d == 1L) "明天" else "周${"一二三四五六日"[day.dayOfWeek.value - 1]}"
        return CourseStatus(
            "下一节课 · $dayLabel $st", first.name, "$st–${endOf(first.endPeriod)}", first.place,
            teacher = first.teacher,
            dayPeriod = dayPeriodOf(day, first),
        )
    }
    return if (inTerm) CourseStatus("今日课程已结束", "近期无更多课程", "", "")
    else CourseStatus("假期中", "暂无课程安排", "", "")
}


/**
 * 进入画布排课模式：
 * - 从「课表异动」进来时，通知里写明的新时间直接作为幽灵块涂在课表上，用户确认即可；
 *   互调 / 停课 / 待确认的原文没写新时间，就留一个空格让他自己点。
 * - 从「+ 添加课程」进来时，自动找当天最近的一个空位作为起点。
 */
private fun buildArrangeState(
    change: top.kiespro.stdu.data.xuexitong.ScheduleChange?,
    courses: List<CourseBlock>,
    termWeeks: Int,
    termStart: LocalDate,
): ArrangeState {
    val known = change != null && change.applicable
    val day = if (known) change.toDate?.dayOfWeek?.value else null
    val start = if (known) change.toStartPeriod else null
    val end = if (known) change.toEndPeriod else null
    val slot = if (day != null && start != null) {
        ArrangeSlot(day, start, (end ?: start).coerceAtLeast(start))
    } else {
        // 没有指定时间：从今天这一列往下找一段两节的空位
        val todayDay = TermCalculator.today().dayOfWeek.value
        firstFreeSlot(courses, todayDay)
    }
    val week = if (known) {
        TermCalculator.weekOf(termStart, change.toDate ?: TermCalculator.today())
            .coerceIn(1, termWeeks)
    } else null
    return ArrangeState(
        courses = courses,
        termWeeks = termWeeks,
        prefillName = change?.courseName.orEmpty(),
        prefillPlace = if (known) change.place.orEmpty() else "",
        prefillSlots = listOf(slot),
        prefillWeek = week,
    )
}

/** 从指定那天开始，找第一段没被占用的两节课 */
private fun firstFreeSlot(courses: List<CourseBlock>, preferredDay: Int): ArrangeSlot {
    val days = listOf(preferredDay, 1, 3, 5, 2, 4, 6, 7).map { ((it - 1) % 7) + 1 }.distinct()
    for (d in days) {
        for (s in 1..11 step 2) {
            val e = s + 1
            val clash = courses.any { c ->
                c.dayOfWeek == d && !(e < c.startPeriod || s > c.endPeriod)
            }
            if (!clash) return ArrangeSlot(d, s, e)
        }
    }
    return ArrangeSlot(preferredDay, 1, 2)
}
