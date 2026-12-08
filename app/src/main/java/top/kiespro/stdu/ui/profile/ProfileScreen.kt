package top.kiespro.stdu.ui.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import top.kiespro.stdu.SyncScheduler
import top.kiespro.stdu.data.TermCalculator
import top.kiespro.stdu.data.model.campusById
import top.kiespro.stdu.ui.MainViewModel
import top.kiespro.stdu.ui.discover.DiscoverScreen
import top.kiespro.stdu.ui.login.StduWebLoginDialog
import top.kiespro.stdu.ui.login.WeChatQrLoginDialog
import top.kiespro.stdu.ui.navigation.PageStack
import top.kiespro.stdu.ui.theme.CardWhite
import top.kiespro.stdu.ui.theme.InkDark
import top.kiespro.stdu.ui.theme.InkGray
import top.kiespro.stdu.ui.theme.ThemeMode
import top.kiespro.stdu.ui.water.WaterViewModel
import top.kiespro.stdu.ui.xuexitong.XuexitongAccountPage
import top.kiespro.stdu.ui.xuexitong.XuexitongViewModel
import androidx.lifecycle.viewmodel.compose.viewModel as composeViewModel

@Composable
fun ProfileScreen(
    viewModel: MainViewModel,
    waterModel: WaterViewModel,
    xuexitongModel: XuexitongViewModel,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val water by waterModel.state.collectAsStateWithLifecycle()
    val xuexitong by xuexitongModel.state.collectAsStateWithLifecycle()
    val infoModel: ProfileInfoViewModel = composeViewModel()
    val context = LocalContext.current
    val pageStateHolder = rememberSaveableStateHolder()
    var stack by rememberSaveable { mutableStateOf(listOf(ProfilePage.HOME.name)) }
    fun go(next: ProfilePage) { stack = pushProfilePage(stack, next) }
    fun back() { stack = popProfilePage(stack) }
    var editor by rememberSaveable { mutableStateOf<String?>(null) }
    var confirm by rememberSaveable { mutableStateOf<String?>(null) }
    var showWeChatSso by rememberSaveable { mutableStateOf(false) }
    var showWebSso by rememberSaveable { mutableStateOf(false) }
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
    SettingsTheme {
        PageStack(stack, ::back) { key ->
        val page = ProfilePage.valueOf(key)
        if (page == ProfilePage.INSIGHTS) DiscoverScreen(viewModel, onBack = ::back)
        else pageStateHolder.SaveableStateProvider(page.name) {
        SettingsPage(page.title, if (page == ProfilePage.HOME) null else ::back) {
            when (page) {
                ProfilePage.HOME -> {
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(CardWhite)
                        .clickable { go(ProfilePage.ACCOUNT) }.padding(16.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        StudentAvatar(name)
                        Column(Modifier.weight(1f)) {
                            Text(name, color = InkDark, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Text("学号 ${studentId.ifBlank { "暂无信息" }}", color = InkGray, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
                        }
                        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = InkGray)
                    }
                    SettingsSection("课程与同步") {
                        SettingsItem("所在校区", Icons.Outlined.LocationOn, "空教室等校园功能默认使用此校区", value = currentCampus.shortName, divider = true) { editor = "campus" }
                        SettingsItem("课程表设置", Icons.Outlined.CalendarMonth, "学期、上课时间、显示设置", divider = true) { go(ProfilePage.SCHEDULE) }
                        SettingsItem("同步与数据", Icons.Outlined.Sync, "教务同步、自动更新") { go(ProfilePage.SYNC) }
                    }
                    SettingsSection("校园服务") { SettingsItem("校园服务账户", Icons.Outlined.WaterDrop, "喝水 · 学习通") { go(ProfilePage.SERVICES) } }
                    SettingsSection("其他") {
                        SettingsItem("应用设置", Icons.Outlined.Settings, divider = true) { go(ProfilePage.APP) }
                        SettingsItem("关于", Icons.Outlined.Info) { go(ProfilePage.ABOUT) }
                    }
                }
                ProfilePage.ACCOUNT -> {
                    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        StudentAvatar(name, large = true)
                        Text(name, fontSize = 21.sp, fontWeight = FontWeight.Bold, color = InkDark)
                        Text("学号 ${studentId.ifBlank { "暂无信息" }}", color = InkGray, fontSize = 13.sp)
                    }
                    SettingsSection {
                        SettingsItem("个人信息", Icons.Outlined.Person, divider = true) { go(ProfilePage.PERSONAL_INFO) }
                        SettingsItem("教务系统账户", Icons.Outlined.School) { go(ProfilePage.TEACHING_ACCOUNT) }
                    }
                    SettingsSection(danger = true) {
                        SettingsItem("退出当前用户", Icons.AutoMirrored.Outlined.Logout, danger = true,
                            enabled = !state.syncing && !state.backgroundSyncing) { confirm = "user" }
                    }
                    if (state.syncing || state.backgroundSyncing) SettingsHint("正在同步，完成后可退出当前用户")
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
                        SettingsItem("上课时间", Icons.Outlined.Schedule,
                            value = s.activePeriodProfile().name, divider = true) { go(ProfilePage.PERIODS) }
                        SettingsSwitchItem("显示周末", Icons.Outlined.DateRange, "在课程表中显示周六 / 周日", s.showWeekend, viewModel::setShowWeekend)
                    }
                    SettingsSection { SettingsItem("管理已添加课程", Icons.AutoMirrored.Outlined.List) { go(ProfilePage.COURSES) } }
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
                    SettingsSection("作息方案（按学院切换）") {
                        profiles.forEach { profile ->
                            val selected = profile.id == active.id
                            SettingsItem(
                                title = profile.name,
                                icon = if (selected) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                                value = "第1节 ${profile.firstStartText()}",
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
                        SettingsSwitchItem("自动更新课程表", Icons.Outlined.Sync,
                            "启动时自动同步，并每 ${SyncScheduler.PERIOD_HOURS} 小时后台更新", s.autoSync, viewModel::setAutoSync, divider = true)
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
                ProfilePage.SERVICES -> {
                    SettingsSection {
                        AccountItem("喝水账户", Icons.Outlined.WaterDrop, water.accountSummary, water.anyLoggedIn, water.busy, { go(ProfilePage.WATER) }, divider = true)
                        AccountItem("学习通账户", Icons.Outlined.Notifications, maskAccount(xuexitong.phone), xuexitong.loggedIn && !xuexitong.sessionExpired, xuexitong.busy, { go(ProfilePage.XUEXITONG) })
                    }
                    SettingsHint("分别管理校园喝水与学习通通知账户")
                }
                ProfilePage.WATER -> WaterAccountPage(water, waterModel) { confirm = it }
                ProfilePage.XUEXITONG -> XuexitongAccountPage(xuexitong, xuexitongModel)
                ProfilePage.APP -> {
                    SettingsSection {
                        SettingsItem("外观", Icons.Outlined.DarkMode, value = ThemeMode.of(s.themeMode).label,
                            divider = true) { editor = "theme" }
                        SettingsItem("欢迎与初次设置", Icons.Outlined.WavingHand,
                            "账户连接、课表偏好", divider = true, onClick = viewModel::reopenWelcome)
                        SettingsItem("高级设置", Icons.Outlined.Settings) { go(ProfilePage.ADVANCED) }
                    }
                }
                ProfilePage.ADVANCED -> {
                    SettingsSection {
                        SettingsItem("教务连接设置", Icons.Outlined.Language, "地址与数据来源", divider = true) { go(ProfilePage.TEACHING_SYNC) }
                        SettingsSwitchItem("预测性返回手势", Icons.Outlined.Swipe, "返回时随手势预览上一页，可取消返回", s.predictiveBack, viewModel::setPredictiveBack)
                    }
                    SettingsHint("连接设置与同步与数据使用同一份配置")
                }
                ProfilePage.ABOUT -> AboutPage(
                    openLicenses = { go(ProfilePage.LICENSES) },
                    state = state,
                    onCheckUpdate = { viewModel.checkUpdate(manual = true) },
                    onOpenUpdate = { viewModel.showAppUpdateDialog(it) },
                    onCheckTmcampusUpdate = { viewModel.checkTmcampusUpdate(manual = true) },
                    onOpenTmcampusUpdate = { viewModel.openTmcampusUpdateDialog() },
                )
                ProfilePage.LICENSES -> LicensesPage(infoModel)
                ProfilePage.INSIGHTS -> Unit
            }
        }
        }
        }
        ProfileEditors(editor, s, start, viewModel, currentCampus.id) { editor = null }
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
        confirm?.let { action ->
            val user = action == "user"
            val relogin = action.endsWith("login")
            val service = water.provider.label
            val busy = if (user) state.syncing || state.backgroundSyncing else water.busy
            AlertDialog(onDismissRequest = { confirm = null }, title = { Text(if (user) "确认退出当前用户？" else if (relogin) "重新登录${service}账户？" else "退出${service}账户？") },
                text = { Text(if (user) "将清除本机保存的教务账号密码与课表缓存，之后需要重新登录。喝水账户不受影响。"
                    else "仅移除${service}服务的登录凭据，保留常用饮水机列表，其他账户不受影响。") },
                confirmButton = { TextButton(enabled = !busy, onClick = {
                    confirm = null
                    if (user) viewModel.logout() else waterModel.logout()
                }) { Text(if (relogin) "重新登录" else "退出", color = DangerFg) } },
                dismissButton = { TextButton(onClick = { confirm = null }) { Text("取消") } }, containerColor = CardWhite)
        }
    }
}

private fun hostOf(url: String) = runCatching { java.net.URI(url).host ?: url }.getOrDefault(url)
