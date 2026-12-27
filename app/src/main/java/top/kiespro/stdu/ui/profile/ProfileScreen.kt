package top.kiespro.stdu.ui.profile

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.*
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import top.kiespro.stdu.BuildConfig
import top.kiespro.stdu.SyncScheduler
import top.kiespro.stdu.data.academic.TermCalculator
import top.kiespro.stdu.data.model.MiscEntryId
import top.kiespro.stdu.data.model.MiscLayoutPolicy
import top.kiespro.stdu.data.model.campusById
import top.kiespro.stdu.data.update.ChangelogParser
import top.kiespro.stdu.ui.LocalOpenThemePicker
import top.kiespro.stdu.ui.MainViewModel
import top.kiespro.stdu.ui.adaptive.AdaptiveCenteredContainer
import top.kiespro.stdu.ui.adaptive.LocalAdaptiveLayout
import top.kiespro.stdu.ui.community.CommunityViewModel
import top.kiespro.stdu.ui.community.DirectMessagesPage
import top.kiespro.stdu.ui.community.FeedbackPage
import top.kiespro.stdu.ui.community.GuestbookPage
import top.kiespro.stdu.ui.discover.DiscoverScreen
import top.kiespro.stdu.ui.glass.HapticType
import top.kiespro.stdu.ui.glass.liquidPress
import top.kiespro.stdu.ui.glass.rememberAppHaptics
import top.kiespro.stdu.ui.laundry.LaundryViewModel
import top.kiespro.stdu.ui.login.StduWebLoginDialog
import top.kiespro.stdu.ui.login.WeChatQrLoginDialog
import top.kiespro.stdu.ui.misc.MiscLayoutEditorPage
import top.kiespro.stdu.ui.misc.NewsReminderControls
import top.kiespro.stdu.ui.navigation.LocalPageActive
import top.kiespro.stdu.ui.navigation.PageStack
import top.kiespro.stdu.ui.schedule.ScheduleExportSheet
import top.kiespro.stdu.ui.schedule.ScheduleExportTab
import top.kiespro.stdu.ui.theme.BrandAccentText
import top.kiespro.stdu.ui.theme.BrandGreenSoft
import top.kiespro.stdu.ui.theme.CardWhite
import top.kiespro.stdu.ui.theme.Hairline
import top.kiespro.stdu.ui.theme.InkDark
import top.kiespro.stdu.ui.theme.InkGray
import top.kiespro.stdu.ui.theme.ThemePreference
import top.kiespro.stdu.ui.theme.appBackground
import top.kiespro.stdu.ui.theme.colorOverridesFromMeta
import top.kiespro.stdu.ui.theme.paletteMapForCourses
import top.kiespro.stdu.ui.water.WaterViewModel
import top.kiespro.stdu.ui.xuexitong.XuexitongAccountPage
import top.kiespro.stdu.ui.xuexitong.XuexitongViewModel
import androidx.lifecycle.viewmodel.compose.viewModel as composeViewModel

@Composable
fun ProfileScreen(
    viewModel: MainViewModel,
    waterModel: WaterViewModel,
    laundryModel: LaundryViewModel,
    xuexitongModel: XuexitongViewModel,
    communityModel: CommunityViewModel,
) {
    val adaptive = LocalAdaptiveLayout.current
    val useMasterDetail = adaptive.useMasterDetail
    val state by viewModel.state.collectAsStateWithLifecycle()
    val water by waterModel.state.collectAsStateWithLifecycle()
    val laundry by laundryModel.state.collectAsStateWithLifecycle()
    val xuexitong by xuexitongModel.state.collectAsStateWithLifecycle()
    val community by communityModel.state.collectAsStateWithLifecycle()
    val infoModel: ProfileInfoViewModel = composeViewModel()
    val changelog by infoModel.changelog.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val openThemePicker = LocalOpenThemePicker.current
    val haptics = rememberAppHaptics()
    val pageStateHolder = rememberSaveableStateHolder()
    var stack by rememberSaveable { mutableStateOf(listOf(ProfilePage.HOME.name)) }
    val detailStack = remember(stack) {
        if (stack.size > 1) stack.drop(1) else listOf(ProfilePage.ACCOUNT.name)
    }
    val activeMasterSection = remember(detailStack) {
        val root = runCatching { ProfilePage.valueOf(detailStack.first()) }.getOrDefault(ProfilePage.ACCOUNT)
        profileMasterSectionOf(root)
    }
    val isAtMasterRoot = stack.size <= 1 || (stack.size == 2 && stack.last() == ProfilePage.ACCOUNT.name)

    fun go(next: ProfilePage) {
        stack = if (useMasterDetail && stack.size <= 1) {
            listOf(ProfilePage.HOME.name, ProfilePage.ACCOUNT.name, next.name)
        } else {
            pushProfilePage(stack, next)
        }
    }
    fun selectMaster(section: ProfilePage) {
        stack = if (useMasterDetail) {
            if (section == ProfilePage.ACCOUNT) {
                listOf(ProfilePage.HOME.name)
            } else {
                listOf(ProfilePage.HOME.name, section.name)
            }
        } else {
            pushProfilePage(stack, section)
        }
    }
    fun back() { stack = popProfilePage(stack) }
    var changelogSeenBefore by rememberSaveable { mutableIntStateOf(BuildConfig.VERSION_CODE) }
    LaunchedEffect(Unit) { infoModel.loadChangelog() }
    var editor by rememberSaveable { mutableStateOf<String?>(null) }
    var confirm by rememberSaveable { mutableStateOf<String?>(null) }
    var scheduleExportTab by remember { mutableStateOf<ScheduleExportTab?>(null) }
    var showWeChatSso by rememberSaveable { mutableStateOf(false) }
    var showWebSso by rememberSaveable { mutableStateOf(false) }
    var showUxConsentDialog by rememberSaveable { mutableStateOf(false) }
    var ssoStatus by remember { mutableStateOf<String?>(null) }
    var ssoBusy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val s = state.settings
    val student = state.schedule?.student
    val name = student?.name?.takeIf { it.isNotBlank() } ?: s.account.ifBlank { "当前用户" }
    val studentId = student?.studentId?.takeIf { it.isNotBlank() } ?: s.account
    val term = state.term ?: TermCalculator.autoTerm()
    val start = viewModel.termStartOf(s, term)
    val today = TermCalculator.today()
    val week = TermCalculator.weekOf(start, today)
    val weekText = when {
        today.isBefore(start) -> "尚未开学 · 共 ${s.termWeeks} 周"
        week > s.termWeeks -> "学期已结束 · 共 ${s.termWeeks} 周"
        else -> "当前第 $week 周 · 共 ${s.termWeeks} 周"
    }
    val scheduleHasLongshan = state.schedule?.courses?.takeIf { it.isNotEmpty() }?.any { "龙山" in it.campus }
    val currentCampus = campusById(s.effectiveCampusId(scheduleHasLongshan))
    val currentVersionCode = BuildConfig.VERSION_CODE
    val currentVersionName = BuildConfig.VERSION_NAME
    val showChangelogBanner = state.bootstrapped &&
        ChangelogParser.shouldShowUpdateBanner(
            currentVersionCode = currentVersionCode,
            lastSeenVersionCode = s.lastSeenChangelogVersionCode,
        )
    val currentChangelogEntry = changelog.entries.firstOrNull {
        it.versionCode == currentVersionCode || it.version == currentVersionName
    }
    val changelogSummary = currentChangelogEntry?.let { ChangelogParser.summarize(it) }
        ?: "点击查看本次及历次版本具体更新内容"
    fun openChangelogFromBanner() {
        changelogSeenBefore = s.lastSeenChangelogVersionCode
        viewModel.markChangelogSeen(currentVersionCode)
        stack = if (useMasterDetail) {
            listOf(ProfilePage.HOME.name, ProfilePage.ABOUT.name, ProfilePage.CHANGELOG.name)
        } else {
            pushProfilePage(stack, ProfilePage.CHANGELOG)
        }
    }
    @Composable
    fun ProfileHomePane(activeMaster: ProfilePage?, twoPane: Boolean) {
        val accountSelected = twoPane && activeMaster == ProfilePage.ACCOUNT
        ProfileScrollPage(title = ProfilePage.HOME.title, onBack = null) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(if (accountSelected) BrandGreenSoft else CardWhite)
                    .liquidPress(pressedScale = 0.985f, pressedAlpha = 0.92f, haptic = HapticType.TAP) {
                        selectMaster(ProfilePage.ACCOUNT)
                    }
                    .padding(
                        start = if (accountSelected) 10.dp else 16.dp,
                        end = 16.dp,
                        top = 16.dp,
                        bottom = 16.dp,
                    ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (accountSelected) {
                    Box(
                        Modifier
                            .width(3.dp)
                            .height(34.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(BrandAccentText),
                    )
                }
                StudentAvatar(name)
                Column(Modifier.weight(1f)) {
                    Text(name, color = InkDark, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Text(
                        "学号 ${studentId.ifBlank { "暂无信息" }}",
                        color = if (accountSelected) BrandAccentText else InkGray,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                Icon(
                    Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                    null,
                    tint = if (accountSelected) BrandAccentText else InkGray,
                )
            }
            AnimatedVisibility(
                visible = showChangelogBanner,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically(),
            ) {
                UpdateLogPromptBanner(
                    versionName = currentChangelogEntry?.version ?: currentVersionName,
                    summary = changelogSummary,
                    onOpen = ::openChangelogFromBanner,
                    onDismiss = { viewModel.markChangelogSeen(currentVersionCode) },
                )
            }
            SettingsSection("课程与同步") {
                ProfileMasterItem(
                    title = "所在校区",
                    icon = Icons.Outlined.LocationOn,
                    subtitle = "切换时同步匹配作息方案，兼作默认校区",
                    value = currentCampus.shortName,
                    selected = false,
                    divider = true,
                ) { editor = "campus" }
                ProfileMasterItem(
                    title = "课程表设置",
                    icon = Icons.Outlined.CalendarMonth,
                    subtitle = "学期、上课时间、显示设置",
                    selected = twoPane && activeMaster == ProfilePage.SCHEDULE,
                    divider = true,
                ) { selectMaster(ProfilePage.SCHEDULE) }
                ProfileMasterItem(
                    title = "同步与数据",
                    icon = Icons.Outlined.Sync,
                    subtitle = "教务同步、自动更新",
                    selected = twoPane && activeMaster == ProfilePage.SYNC,
                ) { selectMaster(ProfilePage.SYNC) }
            }
            SettingsSection("互动与反馈") {
                ProfileMasterItem(
                    title = "互动与反馈",
                    icon = Icons.Outlined.Forum,
                    subtitle = "定向消息 · 公开留言室 · 用户反馈",
                    value = if (community.unreadCount > 0) "${community.unreadCount} 条未读" else null,
                    valueColor = if (community.unreadCount > 0) DangerFg else InkGray,
                    selected = twoPane && activeMaster == ProfilePage.COMMUNITY,
                ) {
                    if (!s.uxImprovementPrompted) {
                        showUxConsentDialog = true
                    } else {
                        selectMaster(ProfilePage.COMMUNITY)
                    }
                }
            }
            SettingsSection("校园服务") {
                ProfileMasterItem(
                    title = "校园服务账户",
                    icon = Icons.Outlined.WaterDrop,
                    subtitle = "喝水 · 洗衣 · 学习通",
                    selected = twoPane && activeMaster == ProfilePage.SERVICES,
                ) { selectMaster(ProfilePage.SERVICES) }
            }
            SettingsSection("其他") {
                ProfileMasterItem(
                    title = "应用设置",
                    icon = Icons.Outlined.Settings,
                    selected = twoPane && activeMaster == ProfilePage.APP,
                    divider = true,
                ) { selectMaster(ProfilePage.APP) }
                ProfileMasterItem(
                    title = "关于",
                    icon = Icons.Outlined.Info,
                    selected = twoPane && activeMaster == ProfilePage.ABOUT,
                ) { selectMaster(ProfilePage.ABOUT) }
            }
        }
    }

    @Composable
    fun ProfileDetailEntry(page: ProfilePage, showBack: Boolean, constrainWidth: Boolean) {
        when (page) {
            ProfilePage.INSIGHTS -> DiscoverScreen(viewModel, onBack = if (showBack) ::back else null)
            ProfilePage.MISC_LAYOUT -> MiscLayoutEditorPage(
                customSectionOrder = s.miscSectionOrder,
                customEntryOrder = s.miscEntryOrder,
                visibilityOverrides = s.miscVisibilityOverrides,
                campusId = currentCampus.id,
                onBack = ::back,
                onSectionOrderChange = viewModel::setMiscSectionOrder,
                onEntryOrderChange = viewModel::setMiscEntryOrder,
                onToggleVisible = { entry, visible ->
                    viewModel.setMiscEntryVisible(entry, visible, currentCampus.id)
                },
                onReset = viewModel::resetMiscLayout,
            )
            else -> pageStateHolder.SaveableStateProvider(page.name) {
                ProfileScrollPage(
                    title = page.title,
                    onBack = if (showBack) ::back else null,
                    maxWidth = if (constrainWidth) 760.dp else null,
                ) {
                    when (page) {
                        ProfilePage.HOME -> Unit
                        ProfilePage.ACCOUNT -> {
                            Column(
                                Modifier.fillMaxWidth().padding(vertical = 8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                StudentAvatar(name, large = true)
                                Text(name, fontSize = 21.sp, fontWeight = FontWeight.Bold, color = InkDark)
                                Text("学号 ${studentId.ifBlank { "暂无信息" }}", color = InkGray, fontSize = 13.sp)
                            }
                            SettingsSection {
                                SettingsItem("个人信息", Icons.Outlined.Person, divider = true) { go(ProfilePage.PERSONAL_INFO) }
                                SettingsItem("教务系统账户", Icons.Outlined.School) { go(ProfilePage.TEACHING_ACCOUNT) }
                            }
                            SettingsSection(danger = true) {
                                SettingsItem(
                                    "退出当前用户",
                                    Icons.AutoMirrored.Outlined.Logout,
                                    danger = true,
                                    enabled = !state.syncing && !state.backgroundSyncing,
                                    divider = true,
                                ) { confirm = "user" }
                                SettingsItem(
                                    title = if (community.deletingData) "正在删除社区数据…" else "删除社区与反馈数据",
                                    icon = Icons.Outlined.DeleteOutline,
                                    subtitle = "永久清除服务器上的留言、反馈、定向消息与活跃记录",
                                    danger = true,
                                    enabled = !community.deletingData,
                                ) { confirm = "community_erase" }
                            }
                            community.deleteNotice?.let { SettingsHint(it, error = community.deleteError) }
                            if (state.syncing || state.backgroundSyncing) SettingsHint("正在同步，完成后可退出当前用户")
                            SettingsHint("铁大通不代管学校或第三方平台账号；退出或删除社区数据不会注销你的学校或原平台账号。")
                        }
                        ProfilePage.PERSONAL_INFO -> {
                            SettingsSection {
                                SettingsValue("姓名", student?.name.orEmpty()); SettingsValue("学号", studentId)
                                SettingsValue("专业", student?.major.orEmpty()); SettingsValue("年级", student?.grade.orEmpty())
                                SettingsValue("学院", student?.department.orEmpty()); SettingsValue("班级", student?.className.orEmpty())
                            }
                            SettingsHint(if (student == null) "暂无学生信息，完成教务同步后会自动显示" else "个人信息来自教务系统，本页仅展示当前学生身份")
                        }
                        ProfilePage.TEACHING_ACCOUNT -> {
                            val channelLabel = when (s.loginChannel) {
                                "wechat" -> "微信扫码（SSO 会话）"
                                "webview" -> "网页 / WebVPN（SSO 会话）"
                                else -> "账号密码（统一身份认证）"
                            }
                            val credLabel = when {
                                s.passwordEnc.isNotBlank() && s.stduCookiesEnc.isNotBlank() -> "密码与 SSO Cookie 已加密保存"
                                s.passwordEnc.isNotBlank() -> "密码已加密保存"
                                s.stduCookiesEnc.isNotBlank() -> "SSO Cookie 已加密保存"
                                else -> "未保存，自动同步不可用"
                            }
                            SettingsSection {
                                SettingsValue("账号", maskAccount(s.account))
                                SettingsValue("登录方式", channelLabel)
                                SettingsValue("账户状态", if (state.loggedIn) "已绑定" else "未绑定")
                                SettingsValue("同步凭据", credLabel)
                            }
                            if (s.passwordEnc.isNotBlank()) {
                                SettingsSection(danger = true) {
                                    SettingsItem(
                                        title = "仅清除已保存密码（保留会话）",
                                        icon = Icons.Outlined.LockReset,
                                        subtitle = "删除本机加密密码，仅保留登录会话；会话过期后可用网页/扫码刷新",
                                        danger = true,
                                        enabled = !state.syncing && !state.backgroundSyncing,
                                    ) { confirm = "clear_password" }
                                }
                            }
                            SettingsSection("外网与全校 SSO 会话") {
                                SettingsItem(
                                    title = if (ssoBusy) "正在刷新全校 SSO 会话…" else "一键刷新全校 SSO 会话",
                                    icon = Icons.Outlined.Sync,
                                    subtitle = "自动种票：WebVPN · 正方教务 · 门户 · 学工 · 体育馆",
                                    enabled = !ssoBusy,
                                    divider = true,
                                ) {
                                    ssoBusy = true
                                    ssoStatus = null
                                    scope.launch {
                                        val res = viewModel.refreshSsoChain()
                                        ssoBusy = false
                                        ssoStatus = res.fold(
                                            onSuccess = { list -> "会话刷新成功：${list.joinToString(" · ")}" },
                                            onFailure = { err -> "刷新失败：${err.message ?: "请检查网络或改用下方网页/扫码刷新"}" },
                                        )
                                    }
                                }
                                SettingsItem(
                                    title = "微信扫码刷新会话",
                                    icon = Icons.Outlined.QrCode2,
                                    subtitle = "外网/流量直接微信扫码更新登录态",
                                    divider = true,
                                ) { showWeChatSso = true }
                                SettingsItem(
                                    title = "网页 / WebVPN 刷新会话",
                                    icon = Icons.Outlined.Language,
                                    subtitle = "外网触发人机校验或短信登录时使用",
                                ) { showWebSso = true }
                            }
                            ssoStatus?.let { SettingsHint(it, error = it.startsWith("刷新失败")) }
                            SettingsHint("更换当前用户请返回个人账户退出后重新登录；喝水账户独立保存。")
                        }
                        ProfilePage.SCHEDULE -> {
                            SettingsSection {
                                SettingsItem("学期设置", Icons.Outlined.CalendarMonth, weekText, divider = true) { go(ProfilePage.TERM) }
                                SettingsItem(
                                    "上课时间",
                                    Icons.Outlined.Schedule,
                                    value = s.activePeriodProfile().name,
                                    divider = true,
                                ) { go(ProfilePage.PERIODS) }
                                SettingsSwitchItem("显示周末", Icons.Outlined.DateRange, "在课程表中显示周六 / 周日", s.showWeekend, viewModel::setShowWeekend)
                            }
                            SettingsSection { SettingsItem("管理已添加课程", Icons.AutoMirrored.Outlined.List) { go(ProfilePage.COURSES) } }
                            SettingsSection("导出与同步") {
                                SettingsItem(
                                    title = "导出高清课表图",
                                    icon = Icons.Outlined.Image,
                                    subtitle = "保存高清长图、分享给家长或设为锁屏壁纸",
                                    divider = true,
                                ) { scheduleExportTab = ScheduleExportTab.IMAGE }
                                SettingsItem(
                                    title = "同步到系统日历 / .ics",
                                    icon = Icons.Outlined.EventAvailable,
                                    subtitle = "写入手机日历支持手表手环抬腕看下节课，或导出 .ics",
                                ) { scheduleExportTab = ScheduleExportTab.CALENDAR }
                            }
                        }
                        ProfilePage.TERM -> {
                            SettingsSection {
                                SettingsValue("当前学期", term.label)
                                SettingsItem("第一周第一天", Icons.Outlined.Event, value = start.toString(), divider = true) { editor = "date" }
                                SettingsItem("学期周数", Icons.Outlined.DateRange, value = "${s.termWeeks} 周") { editor = "weeks" }
                            }
                            SettingsHint(weekText)
                        }
                        ProfilePage.PERIODS -> {
                            val profiles = s.periodProfiles()
                            val active = s.activePeriodProfile()
                            SettingsSection("作息方案（按校区 / 学院切换）") {
                                profiles.forEach { profile ->
                                    val selected = profile.id == active.id
                                    SettingsItem(
                                        title = profile.name,
                                        icon = if (selected) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                                        value = "第1节 ${profile.firstStartText()} · ${profile.periods.size}节",
                                        divider = true,
                                    ) { viewModel.selectPeriodProfile(profile.id) }
                                }
                                SettingsItem("管理 / 新建作息方案", Icons.Outlined.Tune) { editor = "periods" }
                            }
                            SettingsSection(active.name) {
                                active.periods.forEach { SettingsValue("第 ${it.period} 节", "${it.startText()} – ${it.endText()}") }
                                SettingsItem("编辑当前作息时间", Icons.Outlined.Edit) { editor = "edit-active-period" }
                            }
                            SettingsHint("不同学院上课时间不同（如第一节 08:00 或 08:10），可随时切换预设方案或新建自定义学院作息。")
                        }
                        ProfilePage.COURSES -> CourseManagement(state, viewModel)
                        ProfilePage.SYNC -> {
                            SyncSummary(state, viewModel::refresh)
                            SettingsSection {
                                SettingsSwitchItem(
                                    "自动更新课程表",
                                    Icons.Outlined.Sync,
                                    "启动时自动同步，并每 ${SyncScheduler.PERIOD_HOURS} 小时后台更新",
                                    s.autoSync,
                                    viewModel::setAutoSync,
                                    divider = true,
                                )
                                SettingsItem("教务同步设置", Icons.Outlined.School, divider = true) { go(ProfilePage.TEACHING_SYNC) }
                                SettingsItem("课程表洞察", Icons.Outlined.Insights, "课程异动 · 课表统计") { go(ProfilePage.INSIGHTS) }
                            }
                        }
                        ProfilePage.TEACHING_SYNC -> {
                            SettingsSection {
                                SettingsValue("同步账号", maskAccount(s.account)); SettingsValue("数据来源", "石铁大教务系统（统一身份认证）")
                                SettingsItem("教务系统地址", Icons.Outlined.Language, value = hostOf(s.baseUrl)) { editor = "url" }
                            }
                            SettingsHint("同步使用已有教务账户和课表引擎，自动更新频率由现有后台任务管理。")
                            SettingsHint("当前学校适配引擎固定连接 jw.stdu.edu.cn（经统一身份认证登录）；地址设置保留原有保存行为，修改不会切换学校适配。")
                        }
                        ProfilePage.COMMUNITY -> {
                            SettingsSection {
                                SettingsItem(
                                    title = "定向消息",
                                    icon = Icons.Outlined.MailOutline,
                                    subtitle = if (community.unreadCount > 0) "收到开发者通知或反馈回复" else "开发者通知与反馈回复",
                                    value = if (community.unreadCount > 0) "${community.unreadCount} 条未读" else null,
                                    valueColor = if (community.unreadCount > 0) DangerFg else InkGray,
                                    divider = true,
                                ) { go(ProfilePage.DIRECT_MESSAGES) }
                                SettingsItem(
                                    title = "公开留言室",
                                    icon = Icons.Outlined.Forum,
                                    subtitle = "匿名或自定义昵称留言交流",
                                    divider = true,
                                ) { go(ProfilePage.GUESTBOOK) }
                                SettingsItem(
                                    title = "用户反馈",
                                    icon = Icons.Outlined.Feedback,
                                    subtitle = "问题反馈与功能建议",
                                ) { go(ProfilePage.FEEDBACK) }
                            }
                            SettingsSection("隐私与改进") {
                                SettingsSwitchItem(
                                    title = "用户体验改进计划",
                                    icon = Icons.Outlined.Tune,
                                    subtitle = if (s.uxImprovementEnabled) {
                                        "已加入：共享机型、系统版本与基础偏好设置用于改进适配"
                                    } else {
                                        "未加入：仍同步社区编号、校区和版本等基础信息"
                                    },
                                    checked = s.uxImprovementEnabled,
                                    onChange = communityModel::setUxImprovementConsent,
                                    divider = s.communitySyncPaused,
                                )
                                if (s.communitySyncPaused) {
                                    SettingsItem(
                                        title = "恢复社区消息同步",
                                        icon = Icons.Outlined.Sync,
                                        subtitle = "此前删除社区数据后已暂停后台心跳，点击重新启用",
                                    ) { communityModel.resumeCommunitySync() }
                                }
                            }
                            SettingsSection("数据管理", danger = true) {
                                SettingsItem(
                                    title = if (community.deletingData) "正在删除社区数据…" else "删除我的社区与反馈数据",
                                    icon = Icons.Outlined.DeleteOutline,
                                    subtitle = "永久删除服务器中的留言、反馈、定向消息与活跃记录并暂停同步",
                                    danger = true,
                                    enabled = !community.deletingData,
                                ) { confirm = "community_erase" }
                            }
                            community.deleteNotice?.let { SettingsHint(it, error = community.deleteError) }
                            SettingsHint("定向消息用于查收开发者通知与反馈回复；公开留言室支持举报与拉黑用户，用户反馈可选校区与选填联系方式。")
                        }
                        ProfilePage.DIRECT_MESSAGES -> DirectMessagesPage(communityModel)
                        ProfilePage.GUESTBOOK -> GuestbookPage(communityModel)
                        ProfilePage.FEEDBACK -> FeedbackPage(communityModel, defaultCampusId = currentCampus.id, uxOptIn = s.uxImprovementEnabled)
                        ProfilePage.SERVICES -> {
                            SettingsSection {
                                AccountItem("喝水账户", Icons.Outlined.WaterDrop, water.accountSummary, water.anyLoggedIn, water.busy, { go(ProfilePage.WATER) }, divider = true)
                                AccountItem("洗衣账户", Icons.Outlined.LocalLaundryService, laundry.accountSummary, laundry.loggedIn, laundry.busy, { go(ProfilePage.LAUNDRY) }, divider = true)
                                AccountItem("学习通账户", Icons.Outlined.Notifications, maskAccount(xuexitong.phone), xuexitong.loggedIn && !xuexitong.sessionExpired, xuexitong.busy, { go(ProfilePage.XUEXITONG) })
                            }
                            SettingsHint("分别管理校园喝水、洗衣与学习通通知账户")
                        }
                        ProfilePage.WATER -> WaterAccountPage(water, waterModel) { confirm = it }
                        ProfilePage.LAUNDRY -> LaundryAccountPage(laundry, laundryModel) { confirm = it }
                        ProfilePage.XUEXITONG -> XuexitongAccountPage(xuexitong, xuexitongModel)
                        ProfilePage.APP -> {
                            SettingsSection {
                                SettingsItem(
                                    title = "外观与主题",
                                    icon = Icons.Outlined.Palette,
                                    subtitle = "深浅模式 · 自定义主题调色板 · 动态取色",
                                    value = ThemePreference.summaryLabel(s.themeMode, s.themeColorArgb, s.useDynamicColor),
                                    divider = true,
                                ) { openThemePicker() }
                                SettingsItem(
                                    "欢迎与初次设置",
                                    Icons.Outlined.WavingHand,
                                    "账户连接、课表偏好",
                                    divider = true,
                                    onClick = viewModel::reopenWelcome,
                                )
                                SettingsItem("高级设置", Icons.Outlined.Settings) { go(ProfilePage.ADVANCED) }
                            }
                            GreetingSettingsSection(
                                showGreetingName = s.showGreetingName,
                                greetingName = s.greetingName,
                                fallbackName = student?.name.orEmpty(),
                                onToggleShow = viewModel::setShowGreetingName,
                                onEditName = { editor = "greeting-name" },
                            )
                            SettingsSection("杂项页") {
                                NewsReminderControls(
                                    settings = s,
                                    onEnabled = viewModel::setNewsRemindersEnabled,
                                    onChannel = viewModel::setNewsChannelReminder,
                                )
                                SettingsDivider()
                                SettingsSwitchItem(
                                    title = "精简紧凑布局",
                                    icon = Icons.Outlined.DensitySmall,
                                    subtitle = "隐藏各项描述文字，收紧行高与分组间距",
                                    checked = s.compactMiscLayout,
                                    onChange = viewModel::setCompactMiscLayout,
                                    divider = true,
                                )
                                val miscVisibleCount = remember(s.miscVisibilityOverrides, currentCampus.id) {
                                    MiscLayoutPolicy.visibleEntryCount(currentCampus.id, s.miscVisibilityOverrides)
                                }
                                val miscEligibleCount = remember(currentCampus.id) {
                                    MiscLayoutPolicy.eligibleEntryCount(currentCampus.id)
                                }
                                val miscCustomized = MiscLayoutPolicy.hasCustomization(
                                    s.miscSectionOrder,
                                    s.miscEntryOrder,
                                    s.miscVisibilityOverrides,
                                )
                                SettingsItem(
                                    title = "入口排序与隐藏",
                                    icon = Icons.Outlined.SwapVert,
                                    subtitle = "拖拽调整大分类与子入口顺序，按需显示或隐藏",
                                    value = "${if (miscCustomized) "已自定义" else "默认"} · $miscVisibleCount/$miscEligibleCount",
                                ) { go(ProfilePage.MISC_LAYOUT) }
                            }
                            SettingsSection("门禁身份码") {
                                SettingsSwitchItem(
                                    title = "防截屏保护",
                                    icon = Icons.Outlined.Security,
                                    subtitle = "展示门禁身份码时禁止截屏与录屏，防止卡号模板外泄；切后台或息屏时自动收起",
                                    checked = s.identityQrPreventScreenshot,
                                    onChange = viewModel::setIdentityQrPreventScreenshot,
                                )
                            }
                            LiveIslandSettingsSection(
                                enabled = s.courseLiveIslandEnabled,
                                onToggle = viewModel::setCourseLiveIslandEnabled,
                            )
                        }
                        ProfilePage.ADVANCED -> {
                            SettingsSection {
                                SettingsItem("教务连接设置", Icons.Outlined.Language, "地址与数据来源", divider = true) { go(ProfilePage.TEACHING_SYNC) }
                                SettingsSwitchItem("预测性返回手势", Icons.Outlined.Swipe, "返回时随手势预览上一页，可取消返回", s.predictiveBack, viewModel::setPredictiveBack)
                            }
                            SettingsHint("连接设置与同步与数据使用同一份配置")
                        }
                        ProfilePage.ABOUT -> AboutPage(
                            openChangelog = {
                                changelogSeenBefore = currentVersionCode
                                go(ProfilePage.CHANGELOG)
                            },
                            openLicenses = { go(ProfilePage.LICENSES) },
                            state = state,
                            onCheckUpdate = { viewModel.checkUpdate(manual = true) },
                            onOpenUpdate = { viewModel.showAppUpdateDialog(it) },
                            onCheckTmcampusUpdate = { viewModel.checkTmcampusUpdate(manual = true) },
                            onOpenTmcampusUpdate = { viewModel.openTmcampusUpdateDialog() },
                        )
                        ProfilePage.CHANGELOG -> ChangelogPage(infoModel, seenBeforeVersionCode = changelogSeenBefore)
                        ProfilePage.LICENSES -> LicensesPage(infoModel)
                        ProfilePage.MISC_LAYOUT, ProfilePage.INSIGHTS -> Unit
                    }
                }
            }
        }
    }

    SettingsTheme {
        if (useMasterDetail) {
            BackHandler(
                enabled = LocalPageActive.current && detailStack.size == 1 && !isAtMasterRoot,
                onBack = ::back,
            )
            BoxWithConstraints(
                Modifier
                    .fillMaxSize()
                    .background(appBackground()),
            ) {
                val masterWidth = (maxWidth * 0.36f).coerceIn(300.dp, 360.dp)
                Row(Modifier.fillMaxSize()) {
                    Box(Modifier.width(masterWidth).fillMaxHeight()) {
                        pageStateHolder.SaveableStateProvider(ProfilePage.HOME.name) {
                            ProfileHomePane(activeMaster = activeMasterSection, twoPane = true)
                        }
                    }
                    Box(Modifier.fillMaxHeight().width(1.dp).background(Hairline))
                    Box(Modifier.weight(1f).fillMaxHeight()) {
                        val activeRootKey = detailStack.first()
                        AnimatedContent(
                            targetState = activeRootKey,
                            transitionSpec = { fadeIn(tween(150)) togetherWith fadeOut(tween(120)) },
                            label = "profile-master-section",
                        ) { sectionKey ->
                            val sectionStack = if (detailStack.firstOrNull() == sectionKey) {
                                detailStack
                            } else {
                                listOf(sectionKey)
                            }
                            PageStack(sectionStack, ::back) { key ->
                                val page = runCatching { ProfilePage.valueOf(key) }.getOrDefault(ProfilePage.ACCOUNT)
                                ProfileDetailEntry(
                                    page = page,
                                    showBack = page != profileMasterSectionOf(page),
                                    constrainWidth = true,
                                )
                            }
                        }
                    }
                }
            }
        } else {
            PageStack(stack, ::back) { key ->
                val page = runCatching { ProfilePage.valueOf(key) }.getOrDefault(ProfilePage.HOME)
                if (page == ProfilePage.HOME) {
                    pageStateHolder.SaveableStateProvider(page.name) {
                        ProfileHomePane(activeMaster = null, twoPane = false)
                    }
                } else {
                    ProfileDetailEntry(page = page, showBack = true, constrainWidth = false)
                }
            }
        }
        ProfileEditors(editor, s, start, viewModel, currentCampus.id, student?.name.orEmpty()) { editor = null }
        scheduleExportTab?.let { tab ->
            val mergedCourses = remember(state.schedule, s.customCourses) {
                (state.schedule?.courses.orEmpty()) + s.customCourses.map { it.toCourseBlock() }
            }
            val palettes = remember(mergedCourses, s.courseMeta) {
                paletteMapForCourses(mergedCourses, colorOverridesFromMeta(s.courseMeta))
            }
            ScheduleExportSheet(
                initialTab = tab,
                courses = mergedCourses,
                hiddenCourses = s.hiddenCourses,
                paletteMap = palettes,
                term = term,
                termStart = start,
                termWeeks = s.termWeeks,
                week = state.week,
                periodTimes = s.periodTimes(),
                defaultShowWeekend = s.showWeekend,
                campusName = currentCampus.shortName,
                periodProfileName = s.activePeriodProfile().name,
                onDismiss = { scheduleExportTab = null },
            )
        }
        if (showWeChatSso) {
            WeChatQrLoginDialog(
                viewModel = viewModel,
                baseUrl = s.baseUrl,
                onDismiss = { showWeChatSso = false },
                onSuccess = { seeded -> ssoStatus = "微信扫码已同步：${seeded.joinToString(" · ")}" },
            )
        }
        if (showWebSso) {
            StduWebLoginDialog(
                onDismiss = { showWebSso = false },
                onConfirmCookies = { cookies ->
                    viewModel.completeWebViewLogin(cookies, s.baseUrl, syncAfter = false).onSuccess { seeded ->
                        ssoStatus = "网页会话已同步：${seeded.joinToString(" · ")}"
                    }
                },
            )
        }
        if (showUxConsentDialog) {
            AlertDialog(
                onDismissRequest = { showUxConsentDialog = false },
                title = { Text("用户体验改进计划", fontWeight = FontWeight.Bold) },
                text = {
                    Text(
                        "是否愿意加入「用户体验改进计划」？\n\n" +
                            "• 同意加入：额外收集设备机型、系统版本及基础偏好设置（外观、作息方案、自动同步等），用于机型适配与功能优化。\n" +
                            "• 暂不加入：仍同步社区编号、平台、版本、校区和开关状态，用于活跃统计和消息服务。关闭后，下次成功同步将清除附加的设备与偏好信息。\n\n" +
                            "社区同步不发送教务密码或课表。可随时在「互动与反馈」修改选项，在「关于」查看隐私政策。",
                        fontSize = 13.sp,
                        lineHeight = 20.sp,
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        communityModel.setUxImprovementConsent(true)
                        showUxConsentDialog = false
                        selectMaster(ProfilePage.COMMUNITY)
                    }) { Text("同意并加入", fontWeight = FontWeight.SemiBold) }
                },
                dismissButton = {
                    TextButton(onClick = {
                        communityModel.setUxImprovementConsent(false)
                        showUxConsentDialog = false
                        selectMaster(ProfilePage.COMMUNITY)
                    }) { Text("暂不加入", color = InkGray) }
                },
                containerColor = CardWhite,
            )
        }
        confirm?.let { action ->
            val user = action == "user"
            val clearPwd = action == "clear_password"
            val eraseCommunity = action == "community_erase"
            val isLaundry = action.startsWith("laundry")
            val relogin = action.endsWith("login")
            val service = if (isLaundry) "一合物联" else water.provider.label
            val busy = when {
                user || clearPwd -> state.syncing || state.backgroundSyncing
                eraseCommunity -> community.deletingData
                isLaundry -> laundry.busy
                else -> water.busy
            }
            AlertDialog(
                onDismissRequest = { confirm = null },
                title = {
                    Text(
                        when {
                            user -> "确认退出当前用户？"
                            clearPwd -> "清除已保存密码？"
                            eraseCommunity -> "删除全部社区与反馈数据？"
                            relogin -> "重新登录${service}账户？"
                            else -> "退出${service}账户？"
                        },
                    )
                },
                text = {
                    Text(
                        when {
                            user -> "将清除本机保存的教务账号密码与课表缓存，之后需要重新登录。喝水与洗衣账户不受影响。"
                            clearPwd -> "仅从本机加密存储中删除教务密码，保留当前登录会话与课表缓存。会话过期时可使用网页或扫码刷新。"
                            eraseCommunity -> "将永久删除服务器中与你当前社区编号关联的公开留言、反馈、个人定向消息、已读与活跃记录，清除本机拉黑与屏蔽记录（封禁防滥用标识除外），并暂停后台社区同步。不影响学校和第三方平台账号。"
                            isLaundry -> "仅移除一合物联登录凭据，保留常用洗衣机列表，其他账户不受影响。"
                            else -> "仅移除${service}服务的登录凭据，保留常用饮水机列表，其他账户不受影响。"
                        },
                    )
                },
                confirmButton = {
                    TextButton(enabled = !busy, onClick = {
                        haptics.reject()
                        confirm = null
                        when {
                            user -> viewModel.logout()
                            clearPwd -> viewModel.clearSavedPassword()
                            eraseCommunity -> communityModel.deleteMyCommunityData()
                            isLaundry -> laundryModel.logout()
                            else -> waterModel.logout()
                        }
                    }) {
                        Text(
                            when {
                                clearPwd -> "确认清除"
                                eraseCommunity -> "确认删除"
                                relogin -> "重新登录"
                                else -> "退出"
                            },
                            color = DangerFg,
                        )
                    }
                },
                dismissButton = { TextButton(onClick = { confirm = null }) { Text("取消") } },
                containerColor = CardWhite,
            )
        }
    }
}

private fun profileMasterSectionOf(page: ProfilePage): ProfilePage = when (page) {
    ProfilePage.HOME, ProfilePage.ACCOUNT, ProfilePage.PERSONAL_INFO, ProfilePage.TEACHING_ACCOUNT -> ProfilePage.ACCOUNT
    ProfilePage.SCHEDULE, ProfilePage.TERM, ProfilePage.PERIODS, ProfilePage.COURSES -> ProfilePage.SCHEDULE
    ProfilePage.SYNC, ProfilePage.TEACHING_SYNC, ProfilePage.INSIGHTS -> ProfilePage.SYNC
    ProfilePage.COMMUNITY, ProfilePage.DIRECT_MESSAGES, ProfilePage.GUESTBOOK, ProfilePage.FEEDBACK -> ProfilePage.COMMUNITY
    ProfilePage.SERVICES, ProfilePage.WATER, ProfilePage.LAUNDRY, ProfilePage.XUEXITONG -> ProfilePage.SERVICES
    ProfilePage.APP, ProfilePage.MISC_LAYOUT, ProfilePage.ADVANCED -> ProfilePage.APP
    ProfilePage.ABOUT, ProfilePage.CHANGELOG, ProfilePage.LICENSES -> ProfilePage.ABOUT
}

@Composable
private fun ProfileScrollPage(
    title: String,
    onBack: (() -> Unit)? = null,
    maxWidth: Dp? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val adaptive = LocalAdaptiveLayout.current
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val haptics = rememberAppHaptics()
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
    ) {
        val body: @Composable () -> Unit = {
            Column(
                Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = if (adaptive.isCompactHeight) 42.dp else 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (onBack != null) {
                        IconButton(onClick = { haptics.tap(); onBack() }) {
                            Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回", tint = InkDark, modifier = Modifier.size(24.dp))
                        }
                    }
                    Text(
                        title,
                        color = InkDark,
                        fontSize = when {
                            onBack != null -> if (adaptive.isCompactHeight) 20.sp else 22.sp
                            adaptive.isCompactHeight -> 24.sp
                            else -> 28.sp
                        },
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                }
                content()
            }
        }
        if (maxWidth != null) {
            AdaptiveCenteredContainer(maxWidth = maxWidth) { body() }
        } else {
            body()
        }
    }
}

@Composable
private fun ProfileMasterItem(
    title: String,
    icon: ImageVector,
    subtitle: String? = null,
    value: String? = null,
    valueColor: Color = InkGray,
    selected: Boolean = false,
    divider: Boolean = false,
    onClick: () -> Unit,
) {
    if (!selected) {
        SettingsItem(
            title = title,
            icon = icon,
            subtitle = subtitle,
            value = value,
            valueColor = valueColor,
            divider = divider,
            onClick = onClick,
        )
        return
    }
    val shownSubtitle = subtitle?.takeIf { it.isNotBlank() }
    val minHeight = if (shownSubtitle != null) 72.dp else 56.dp
    val maxValueWidth = if (shownSubtitle == null) 136.dp else 108.dp
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 2.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(BrandGreenSoft),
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
                .padding(start = 8.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier
                    .width(3.dp)
                    .height(22.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(BrandAccentText),
            )
            Icon(
                icon,
                null,
                tint = BrandAccentText,
                modifier = Modifier.size(24.dp),
            )
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = InkDark)
                if (shownSubtitle != null) {
                    Text(
                        shownSubtitle,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        color = InkGray,
                        modifier = Modifier.padding(top = 3.dp),
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (value != null) {
                    Text(
                        text = value,
                        color = if (valueColor == InkGray) BrandAccentText else valueColor,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.End,
                        modifier = Modifier.widthIn(max = maxValueWidth),
                    )
                }
                Icon(
                    Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                    null,
                    tint = BrandAccentText,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

private fun hostOf(url: String) = runCatching { java.net.URI(url).host ?: url }.getOrDefault(url)
