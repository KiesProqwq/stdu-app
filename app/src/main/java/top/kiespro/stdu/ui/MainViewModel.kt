package top.kiespro.stdu.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.WorkInfo
import androidx.work.WorkManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.kiespro.stdu.SyncScheduler
import top.kiespro.stdu.TimetableApp
import top.kiespro.stdu.data.academic.ScheduleRepository
import top.kiespro.stdu.data.academic.TermCalculator
import top.kiespro.stdu.data.academic.TermSpec
import top.kiespro.stdu.data.local.AppSettings
import top.kiespro.stdu.data.model.CachedSchedule
import top.kiespro.stdu.data.model.CourseChange
import top.kiespro.stdu.data.model.PeriodTime
import top.kiespro.stdu.data.news.JwcChannel
import top.kiespro.stdu.widget.WidgetUpdater
import java.time.LocalDate

data class MainUiState(
    val bootstrapped: Boolean = false,
    val loggedIn: Boolean = false,
    val selectedTab: Int = 0,
    val settings: AppSettings = AppSettings(),
    /** 当前展示的学期 */
    val term: TermSpec? = null,
    /** 当前展示的周次 */
    val week: Int = 1,
    /** 当前学期的课表缓存 */
    val schedule: CachedSchedule? = null,
    val syncing: Boolean = false,
    val backgroundSyncing: Boolean = false,
    val backgroundSyncError: String? = null,
    val courseChanges: List<CourseChange> = emptyList(),
    val courseChangesLoaded: Boolean = false,
    /** 课程笔记（作业 / 笔记 / 考点），全量常驻：一门课几十条，没必要按需查盘 */
    val courseNotes: List<top.kiespro.stdu.data.model.CourseNote> = emptyList(),
    val courseNotesLoaded: Boolean = false,
    val syncMessage: String? = null,
    val loginBusy: Boolean = false,
    val loginError: String? = null,
    /** 登录后的首次课表获取：进行中（获取完才进入主界面） */
    val firstFetchActive: Boolean = false,
    /** 首次获取失败（停留进度页，可重试/跳过） */
    val firstFetchFailed: Boolean = false,
    /** 获取过程日志（进度页展示） */
    val fetchLogs: List<String> = emptyList(),
    /** 来自桌面 Widget 深链的课程 stableKey，打开详情后即消费置空 */
    val widgetCourseKey: String? = null,
    /** 点击学习通通知 → 首页自动打开通知中心抽屉 */
    val openNoticesRequested: Boolean = false,
    /** 点击笔记提醒 → 打开对应课程详情（值为课程名） */
    val noteCourseRequested: String? = null,
    val welcomeSaving: Boolean = false,
    val welcomeError: String? = null,
    /** 正在检查更新 */
    val updateChecking: Boolean = false,
    /** 查到新版本且用户没选「不再提示」时才非空：驱动首页弹窗 */
    val updateAvailable: top.kiespro.stdu.data.update.UpdateInfo? = null,
    /** 手动检查更新的一次性提示（已是最新 / 检查失败），显示在关于页 */
    val updateHint: String? = null,
    /** 一次性提示是否为错误色 */
    val updateHintError: Boolean = false,
    /** 正在检查天猫校园配套版更新 */
    val tmcampusChecking: Boolean = false,
    /** 本机已安装的天猫校园版本号（通过 PackageManager 读取） */
    val tmcampusInstalledVersion: String? = null,
    /** 天猫校园配套版远端比对结果 */
    val tmcampusUpdate: top.kiespro.stdu.data.update.TmcampusUpdateInfo? = null,
    /** 是否展示天猫校园配套版下载弹窗 */
    val tmcampusDialogVisible: Boolean = false,
    /** 天猫校园检查更新一次性提示（显示在关于页） */
    val tmcampusHint: String? = null,
    val tmcampusHintError: Boolean = false,
)

class MainViewModel(app: Application) : AndroidViewModel(app) {

    private val container get() = (getApplication() as TimetableApp).container

    private val _state = MutableStateFlow(MainUiState())
    val state: StateFlow<MainUiState> = _state.asStateFlow()

    val apkDownloadState: StateFlow<top.kiespro.stdu.data.update.ApkDownloadState>
        get() = container.apkDownloader.state

    /** 动态读取当日日期，避免应用跨午夜常驻内存时日期/周次停留在昨天 */
    private val today: LocalDate get() = TermCalculator.today()
    private var manualTermSelection = false
    /** 不记住密码登录时仅在当前会话内存中保留密码，供首次同步与重试使用 */
    private var sessionPassword: String? = null

    init {
        bootstrap()
        observeStoredSettings()
        refreshInstalledTmcampus()
        viewModelScope.launch {
            container.backgroundSyncError.collect { error ->
                _state.update { it.copy(backgroundSyncError = error) }
            }
        }
        viewModelScope.launch {
            WorkManager.getInstance(app).getWorkInfosForUniqueWorkFlow(SyncScheduler.WORK_NAME).collect { work ->
                _state.update { it.copy(backgroundSyncing = work.any { item -> item.state == WorkInfo.State.RUNNING } && it.settings.autoSync && it.loggedIn) }
            }
        }
    }

    /** 观察原有设置与后台同步结果，不创建新的同步任务。 */
    private fun observeStoredSettings() = viewModelScope.launch {
        state.filter { it.bootstrapped }.first()
        container.settings.flow.collect { settings ->
            top.kiespro.stdu.ui.theme.ThemePreference.apply(
                themeMode = settings.themeMode,
                themeColorArgb = settings.themeColorArgb,
                dynamicColor = settings.useDynamicColor,
            )
            val previous = _state.value.settings
            val fresh = if (settings.lastSyncAt > 0 && settings.lastSyncAt != previous.lastSyncAt && settings.account == previous.account) {
                withContext(Dispatchers.IO) { container.cache.load() }
            } else null
            _state.update {
                val selectedTerm = it.term
                val freshTerm = fresh?.let { schedule -> TermSpec(schedule.xnm, schedule.term) }
                val adopt = freshTerm != null && (selectedTerm == freshTerm ||
                    (!manualTermSelection && (selectedTerm == null || freshTerm.rank > selectedTerm.rank)))
                val shownTerm = if (adopt) freshTerm else selectedTerm
                it.copy(settings = settings, term = shownTerm,
                    week = freshTerm?.takeIf { adopt }?.let { term ->
                        TermCalculator.weekOf(termStartOf(settings, term), today).coerceIn(1, settings.termWeeks)
                    } ?: it.week,
                    schedule = if (adopt) fresh else it.schedule,
                    syncMessage = if (adopt) null else it.syncMessage)
            }
        }
    }

    fun loadCourseChanges() = viewModelScope.launch {
        val changes = withContext(Dispatchers.IO) { container.changes.load() }
        _state.update { it.copy(courseChanges = changes, courseChangesLoaded = true) }
    }

    fun loadCourseNotes() = viewModelScope.launch {
        val notes = withContext(Dispatchers.IO) { container.notes.all() }
        _state.update { it.copy(courseNotes = notes, courseNotesLoaded = true) }
    }

    /** 新增或覆盖一条课程笔记。 */
    fun saveCourseNote(note: top.kiespro.stdu.data.model.CourseNote) = viewModelScope.launch {
        withContext(Dispatchers.IO) {
            container.notes.upsert(note)
            // 提醒落库后立刻重排闹钟，否则设了提醒也不会响
            top.kiespro.stdu.notify.NoteReminders.reschedule(getApplication())
        }
        loadCourseNotes()
    }

    fun deleteCourseNote(id: String) = viewModelScope.launch {
        withContext(Dispatchers.IO) {
            container.notes.delete(id)
            top.kiespro.stdu.notify.NoteReminders.reschedule(getApplication())
        }
        loadCourseNotes()
    }

    fun setCourseNoteDone(id: String, done: Boolean) = viewModelScope.launch {
        withContext(Dispatchers.IO) {
            container.notes.setDone(id, done)
            // 已完成的提醒要撤掉，未完成的要重新排队
            top.kiespro.stdu.notify.NoteReminders.reschedule(getApplication())
        }
        loadCourseNotes()
    }

    /** 把相册选中的图片复制进私有目录，返回落盘后的绝对路径。 */
    suspend fun importNoteImage(bytes: ByteArray): String? =
        withContext(Dispatchers.IO) { container.notes.addImageBytes(bytes) }

    private fun bootstrap() = viewModelScope.launch {
        val (purgedCredentials, initialSettings, cached) = coroutineScope {
            val cacheJob = async(Dispatchers.IO) { container.cache.load() }
            val purged = withContext(Dispatchers.IO) {
                runCatching { container.settings.purgeUndecryptableCredentials() }.getOrDefault(false)
            }
            val loadedSettings = container.settings.first()
            Triple(purged, loadedSettings, cacheJob.await())
        }
        var s = initialSettings
        top.kiespro.stdu.ui.theme.ThemePreference.apply(
            themeMode = s.themeMode,
            themeColorArgb = s.themeColorArgb,
            dynamicColor = s.useDynamicColor,
        )
        if (!s.welcomeInitialized) {
            container.settings.initializeWelcome(
                hasExistingProfile = s.account.isNotBlank() || cached != null,
                currentVersionCode = top.kiespro.stdu.BuildConfig.VERSION_CODE,
            )
            s = container.settings.first()
        }
        val calendarTerm = TermCalculator.autoTerm(today)
        val currentCache = if (cached != null && TermSpec(cached.xnm, cached.term) == calendarTerm) {
            cached
        } else {
            withContext(Dispatchers.IO) { container.cache.load(calendarTerm) }
        }
        // Keep showing the last good semester until the new one has actual courses.
        val schedule = listOfNotNull(currentCache?.takeIf { it.courses.isNotEmpty() }, cached)
            .maxWithOrNull(compareBy { schedule: CachedSchedule -> TermSpec(schedule.xnm, schedule.term).rank })
        val term = schedule?.let { TermSpec(it.xnm, it.term) } ?: calendarTerm
        val staleCredsNotice = if (purgedCredentials && s.account.isNotBlank() && !s.hasAuthCredential) {
            "本地安全凭据已失效，请重新登录以恢复同步"
        } else null
        _state.update {
            it.copy(
                bootstrapped = true,
                loggedIn = s.account.isNotBlank(),
                settings = s,
                term = term,
                week = TermCalculator.weekOf(termStartOf(s, term), today).coerceIn(1, s.termWeeks),
                schedule = schedule,
                syncMessage = staleCredsNotice ?: it.syncMessage,
            )
        }
        if (s.account.isNotBlank()) {
            SyncScheduler.ensure(getApplication())
            if (s.autoSync && (!purgedCredentials || s.hasAuthCredential)) sync()
        }
        refreshWidgets()
    }

    /** 课表/设置变化后同步桌面 Widget 显示与课前灵动岛排程 */
    private fun refreshWidgets() {
        val app = getApplication<Application>()
        WidgetUpdater.requestUpdateAll(app)
        top.kiespro.stdu.notify.CourseLiveIsland.requestSync(app)
    }

    fun setWelcomeStep(step: Int) = viewModelScope.launch {
        try {
            container.settings.setWelcomeStep(step)
            _state.update { it.copy(welcomeError = null) }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: Exception) { _state.update { it.copy(welcomeError = "引导进度保存失败，请重试") } }
    }

    fun finishWelcome() {
        if (_state.value.welcomeSaving) return
        _state.update { it.copy(welcomeSaving = true, welcomeError = null) }
        viewModelScope.launch {
            try {
                container.settings.completeWelcome()
                val settings = container.settings.first()
                _state.update { it.copy(settings = settings, selectedTab = 0) }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { _state.update { it.copy(welcomeError = "设置完成状态保存失败，请重试") } }
            finally { _state.update { it.copy(welcomeSaving = false) } }
        }
    }

    fun reopenWelcome() = viewModelScope.launch {
        container.settings.restartWelcome()
        val settings = container.settings.first()
        _state.update { it.copy(settings = settings, welcomeError = null) }
    }

    fun acceptLegal() = viewModelScope.launch {
        container.settings.setLegalAccepted(true)
        val settings = container.settings.first()
        _state.update { it.copy(settings = settings) }
    }

    fun clearSavedPassword() = viewModelScope.launch {
        sessionPassword = ""
        container.settings.clearSavedPassword()
        val settings = container.settings.first()
        _state.update { it.copy(settings = settings) }
    }

    fun termStartOf(s: AppSettings, term: TermSpec): LocalDate =
        s.termStartFor(term)

    // ------------------------------------------------------------ 登录/登出

    fun login(account: String, password: String, baseUrl: String, remember: Boolean) {
        if (_state.value.loginBusy || _state.value.firstFetchActive || _state.value.syncing) return
        if (account.isBlank() || password.isBlank()) {
            _state.update { it.copy(loginError = "请输入学号和密码") }
            return
        }
        _state.update { it.copy(loginBusy = true, loginError = null) }
        viewModelScope.launch {
            sessionPassword = password
            container.settings.saveCredentials(account, password.takeIf { remember }, baseUrl, remember)
            withContext(Dispatchers.IO) { container.cache.clear() }
            val s = container.settings.first()
            val term = TermCalculator.autoTerm(today)
            _state.update {
                it.copy(
                    loggedIn = true, loginBusy = false,
                    settings = s, term = term,
                    week = TermCalculator.weekOf(termStartOf(s, term), today),
                    firstFetchActive = true, firstFetchFailed = false, fetchLogs = emptyList(),
                )
            }
            SyncScheduler.ensure(getApplication())
            logTo("连接教务系统，登录账号…")
            // 自动模式（requested=null）：仓库内部按时间定位学期、逐候选回退，并附带校历抓取
            val outcome = doSync(null, passwordOverride = password) { msg -> logTo(msg) }
            if (outcome is ScheduleRepository.SyncOutcome.Failure) {
                logTo("获取失败：${outcome.message}")
                _state.update { it.copy(firstFetchActive = false, firstFetchFailed = true) }
            } else {
                // 校历开学日期可能在本次同步中自动填入，重算当前周
                reloadSettings()
                jumpToday()
                _state.update { it.copy(firstFetchActive = false, firstFetchFailed = false) }
            }
            refreshWidgets()
        }
    }

    /** 微信扫码第 1 步：获取微信开放平台二维码。 */
    suspend fun fetchWeChatQr(): Result<top.kiespro.stdu.data.academic.StduAcademicClient.WeChatQrSession> =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { container.academicClient.fetchWeChatQr() }
        }

    /** 微信扫码第 2 步：长轮询扫码确认状态。 */
    suspend fun pollWeChatQr(uuid: String, lastCode: Int = 0): top.kiespro.stdu.data.academic.StduAcademicClient.WeChatPollResult =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            container.academicClient.pollWeChatQr(uuid, lastCode)
        }

    /** 微信扫码第 3 步：拿到 wx_code 换取 CAS + 全校 SSO Cookie 并进入同步流程。 */
    suspend fun completeWeChatLogin(wxCode: String, baseUrl: String = _state.value.settings.baseUrl): Result<List<String>> =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val res = container.academicClient.completeWeChatLogin(
                    wxCode = wxCode,
                    baseUrl = baseUrl,
                    accountHint = _state.value.settings.account,
                )
                applySsoLoginSuccess(res, channel = "wechat", baseUrl = baseUrl)
                res.seededServices
            }
        }

    /** 网页 / 短信 / WebVPN 登录完成：导入 WebView Cookie 并一键补全 SSO 换票链。 */
    suspend fun completeWebViewLogin(
        domainCookies: Map<String, String>,
        baseUrl: String = _state.value.settings.baseUrl,
        syncAfter: Boolean = true,
    ): Result<List<String>> =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val res = container.academicClient.completeWebViewLogin(
                    domainCookies = domainCookies,
                    baseUrl = baseUrl,
                    accountHint = _state.value.settings.account,
                )
                applySsoLoginSuccess(res, channel = "webview", baseUrl = baseUrl, syncAfter = syncAfter)
                res.seededServices
            }
        }

    /** 个人中心手动触发「一键刷新全校 SSO 会话（门户 / 正方 / 学工 / 体育馆 / WebVPN）」。 */
    suspend fun refreshSsoChain(): Result<List<String>> =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val s = container.settings.first()
                if (s.account.isBlank()) throw IllegalStateException("请先登录统一身份认证账号")
                val password = runCatching { top.kiespro.stdu.data.local.Crypto.decrypt(s.passwordEnc) }.getOrNull().orEmpty()
                val savedCookies = runCatching { top.kiespro.stdu.data.local.Crypto.decrypt(s.stduCookiesEnc) }.getOrNull().orEmpty()
                if (savedCookies.isNotBlank()) container.academicClient.restoreCookiesIfNeeded(s.account, savedCookies)
                val seeded = container.academicClient.refreshSsoChain(s.account, password, s.baseUrl)
                val latestCookies = container.academicClient.exportCookiesJson(s.account)
                if (latestCookies.isNotBlank()) {
                    container.settings.saveSessionCookies(s.account, latestCookies)
                }
                seeded
            }
        }

    private suspend fun applySsoLoginSuccess(
        res: top.kiespro.stdu.data.academic.StduAcademicClient.SsoLoginResult,
        channel: String,
        baseUrl: String,
        syncAfter: Boolean = true,
    ) {
        val cleanBase = baseUrl.trim().ifBlank { _state.value.settings.baseUrl }
        val wasLoggedIn = _state.value.loggedIn && _state.value.settings.account == res.account
        container.settings.saveSessionCookies(
            account = res.account,
            cookiesJson = res.cookiesJson,
            channel = channel,
            baseUrl = cleanBase,
        )
        if (!wasLoggedIn) {
            container.cache.clear()
        }
        val s = container.settings.first()
        val term = _state.value.term ?: TermCalculator.autoTerm(today)
        if (!syncAfter && wasLoggedIn) {
            _state.update { it.copy(settings = s, loginError = null) }
            return
        }
        _state.update {
            it.copy(
                loggedIn = true, loginBusy = false, loginError = null,
                settings = s, term = term,
                week = TermCalculator.weekOf(termStartOf(s, term), today),
                firstFetchActive = !wasLoggedIn, firstFetchFailed = false,
                fetchLogs = listOf("认证成功，正在同步课表…"),
            )
        }
        SyncScheduler.ensure(getApplication())
        viewModelScope.launch {
            if (!wasLoggedIn) {
                logTo("正在同步最新课表…")
                val outcome = doSync(null) { msg -> logTo(msg) }
                if (outcome is ScheduleRepository.SyncOutcome.Failure) {
                    logTo("获取失败：${outcome.message}")
                    _state.update { it.copy(firstFetchActive = false, firstFetchFailed = true) }
                } else {
                    reloadSettings()
                    jumpToday()
                    _state.update { it.copy(firstFetchActive = false, firstFetchFailed = false) }
                }
                refreshWidgets()
            } else {
                refresh()
            }
        }
    }

    /** 首次获取失败后重试 */
    fun retryFirstFetch() {
        if (_state.value.firstFetchActive) return
        viewModelScope.launch {
            _state.update { it.copy(firstFetchActive = true, firstFetchFailed = false, fetchLogs = emptyList()) }
            logTo("连接教务系统，登录账号…")
            // 自动模式：附带校历抓取（同首次登录）
            val outcome = doSync(null, passwordOverride = sessionPassword) { msg -> logTo(msg) }
            if (outcome is ScheduleRepository.SyncOutcome.Failure) {
                logTo("获取失败：${outcome.message}")
                _state.update { it.copy(firstFetchActive = false, firstFetchFailed = true) }
            } else {
                // 校历开学日期可能在本次同步中自动填入，重算当前周
                reloadSettings()
                jumpToday()
                _state.update { it.copy(firstFetchActive = false, firstFetchFailed = false) }
            }
            refreshWidgets()
        }
    }

    /** 首次获取失败后跳过（使用本地缓存/空数据进入应用） */
    fun skipFirstFetch() = _state.update { it.copy(firstFetchActive = false, firstFetchFailed = false) }

    private fun logTo(msg: String) =
        _state.update { s -> s.copy(fetchLogs = (s.fetchLogs + msg).takeLast(10)) }

    fun logout() {
        viewModelScope.launch {
            sessionPassword = null
            container.backgroundSyncError.value = null
            val prevAccount = _state.value.settings.account
            container.settings.logout()
            withContext(Dispatchers.IO) {
                container.cache.clear()
                container.gradesCache.clear()
                container.examCache.clear()
                container.libraryStatsCache.clear()
                container.changes.clear()
                container.campusCardStore.clearCache()
                container.campusCardStore.clearIdentity()
                container.outingStore.clearRecords()
            }
            if (prevAccount.isNotBlank()) {
                container.academicClient.invalidateSession(prevAccount)
                container.libraryClient.invalidateSessions(prevAccount)
                container.cardClient.invalidateSessions(prevAccount)
                container.outingClient.invalidateSessions(prevAccount)
            }
            _state.update {
                MainUiState(
                    bootstrapped = true,
                    loggedIn = false,
                    settings = it.settings.copy(
                        account = "",
                        passwordEnc = "",
                        stduCookiesEnc = "",
                        loginChannel = "password",
                        lastXnm = 0,
                        lastTerm = 0,
                        lastSyncAt = 0L,
                    ),
                )
            }
            top.kiespro.stdu.notify.CourseLiveIsland.clearAndCancel(getApplication())
            refreshWidgets()
        }
    }

    // ------------------------------------------------------------ 同步

    /** 刷新当前展示的学期课表 */
    fun refresh() {
        sync(_state.value.term)
    }

    fun selectTerm(term: TermSpec) {
        if (term == _state.value.term) return
        manualTermSelection = true
        viewModelScope.launch {
            val s = _state.value.settings
            val cached = withContext(Dispatchers.IO) { container.cache.load(term) }
            if (cached == null) {
                // Do not blank a working timetable while an uncached term is loading.
                doSync(term)
                return@launch
            }
            _state.update {
                val keptBirthday = cached.student.birthday.ifBlank {
                    it.schedule?.student
                        ?.takeIf { prev -> prev.studentId == cached.student.studentId }
                        ?.birthday.orEmpty()
                }
                val displayCached = if (keptBirthday != cached.student.birthday) {
                    cached.copy(student = cached.student.copy(birthday = keptBirthday))
                } else cached
                it.copy(
                    term = term,
                    week = TermCalculator.weekOf(termStartOf(s, term), today),
                    schedule = displayCached,
                    syncMessage = null,
                )
            }
            doSync(term)
        }
    }

    /** 后台静默同步（定期/手动刷新），无进度页 */
    fun sync(term: TermSpec? = null) = viewModelScope.launch { doSync(term) }

    /** 可等待的同步：供登录后的首次获取 await 使用；onLog 输出阶段日志 */
    private suspend fun doSync(
        term: TermSpec? = null,
        passwordOverride: String? = sessionPassword,
        onLog: (String) -> Unit = {},
    ): ScheduleRepository.SyncOutcome {
        if (_state.value.syncing) {
            return ScheduleRepository.SyncOutcome.Failure("已有同步任务在进行")
        }
        _state.update { it.copy(syncing = true, syncMessage = null) }
        val outcome = container.repository.sync(term, passwordOverride = passwordOverride, onLog = onLog)
        when (outcome) {
            is ScheduleRepository.SyncOutcome.Success -> {
                container.backgroundSyncError.value = null
                val s = container.settings.first()
                val fresh = outcome.schedule
                _state.update {
                    val freshTerm = TermSpec(fresh.xnm, fresh.term)
                    val adopt = term != null || (!manualTermSelection && (it.term == null || freshTerm.rank >= it.term.rank))
                    val show = if (adopt) fresh else it.schedule
                    val shownTerm = if (adopt) freshTerm else it.term
                    it.copy(syncing = false, settings = s, term = shownTerm,
                        week = if (adopt) TermCalculator.weekOf(termStartOf(s, freshTerm), today).coerceIn(1, s.termWeeks) else it.week,
                        schedule = show, syncMessage = null)
                }
                refreshWidgets()
            }
            is ScheduleRepository.SyncOutcome.Failure ->
                _state.update { it.copy(syncing = false, syncMessage = outcome.message) }
        }
        return outcome
    }

    // ------------------------------------------------------------ UI 状态操作

    fun setTab(index: Int) = _state.update { it.copy(selectedTab = index.coerceIn(0, 3)) }

    /** 桌面 Widget 点击课程 → 打开详情 */
    fun openCourseFromWidget(key: String) =
        _state.update { it.copy(widgetCourseKey = key) }

    fun consumeWidgetCourseKey() =
        _state.update { it.copy(widgetCourseKey = null) }

    /** 系统通知点击 → 首页打开学习通通知中心 */
    fun requestOpenNotices() = _state.update { it.copy(selectedTab = 0, openNoticesRequested = true) }

    fun consumeOpenNotices() = _state.update { it.copy(openNoticesRequested = false) }

    /** 笔记提醒通知点击 → 首页打开该课程详情 */
    fun openNotesForCourse(course: String) =
        _state.update { it.copy(selectedTab = 0, noteCourseRequested = course) }

    fun consumeNoteCourseRequest() =
        _state.update { it.copy(noteCourseRequested = null) }

    fun selectWeek(week: Int) =
        _state.update { it.copy(week = week.coerceIn(1, it.settings.termWeeks), syncMessage = null) }

    fun changeWeek(delta: Int) = selectWeek(_state.value.week + delta)

    fun jumpToday() {
        val s = _state.value.settings
        val term = _state.value.term ?: return
        _state.update {
            it.copy(week = TermCalculator.weekOf(termStartOf(s, term), today).coerceIn(1, s.termWeeks))
        }
    }

    fun setAutoSync(value: Boolean) {
        viewModelScope.launch {
            container.settings.setAutoSync(value)
            reloadSettings()
        }
    }

    fun setPredictiveBack(value: Boolean) = viewModelScope.launch {
        container.settings.setPredictiveBack(value)
    }

    fun setCompactMiscLayout(value: Boolean) = viewModelScope.launch {
        container.settings.setCompactMiscLayout(value)
    }

    fun setNewsRemindersEnabled(value: Boolean) = viewModelScope.launch {
        container.settings.setNewsRemindersEnabled(value)
    }

    fun setNewsChannelReminder(channel: JwcChannel, enabled: Boolean) = viewModelScope.launch {
        container.settings.setNewsChannelReminder(channel, enabled)
    }

    fun setIdentityQrPreventScreenshot(value: Boolean) = viewModelScope.launch {
        container.settings.setIdentityQrPreventScreenshot(value)
    }

    fun setMiscSectionOrder(sections: List<top.kiespro.stdu.data.model.MiscEntrySection>) = viewModelScope.launch {
        container.settings.setMiscSectionOrder(top.kiespro.stdu.data.model.MiscLayoutPolicy.encodeSectionOrder(sections))
    }

    fun setMiscEntryOrder(entriesBySection: Map<top.kiespro.stdu.data.model.MiscEntrySection, List<top.kiespro.stdu.data.model.MiscEntryId>>) =
        viewModelScope.launch {
            container.settings.setMiscEntryOrder(top.kiespro.stdu.data.model.MiscLayoutPolicy.encodeEntryOrder(entriesBySection))
        }

    fun setMiscEntryVisible(
        entry: top.kiespro.stdu.data.model.MiscEntryId,
        visible: Boolean,
        campusId: String,
    ) = viewModelScope.launch {
        container.settings.setMiscEntryVisible(entry, visible, campusId)
    }

    fun resetMiscLayout() = viewModelScope.launch {
        container.settings.resetMiscLayout()
    }

    fun setThemeMode(mode: top.kiespro.stdu.ui.theme.ThemeMode) {
        // 先落内存偏好，界面立即切换；随后写入设置供冷启动读取。
        top.kiespro.stdu.ui.theme.ThemePreference.mode = mode
        viewModelScope.launch { container.settings.setThemeMode(mode.stored) }
    }

    fun previewThemeColor(argb: Int) {
        val opaque = argb or (0xFF shl 24)
        if (top.kiespro.stdu.ui.theme.ThemePreference.useDynamicColor) {
            top.kiespro.stdu.ui.theme.ThemePreference.useDynamicColor = false
        }
        top.kiespro.stdu.ui.theme.ThemePreference.seedColorArgb = opaque
    }

    fun setThemeColor(argb: Int) {
        val opaque = argb or (0xFF shl 24)
        top.kiespro.stdu.ui.theme.ThemePreference.seedColorArgb = opaque
        top.kiespro.stdu.ui.theme.ThemePreference.useDynamicColor = false
        viewModelScope.launch {
            container.settings.setThemeColorArgb(opaque)
            container.settings.setUseDynamicColor(false)
        }
    }

    fun setUseDynamicColor(enabled: Boolean) {
        top.kiespro.stdu.ui.theme.ThemePreference.useDynamicColor = enabled
        viewModelScope.launch { container.settings.setUseDynamicColor(enabled) }
    }

    fun setCampusId(campusId: String) {
        viewModelScope.launch {
            container.settings.setCampusId(campusId)
            reloadSettings()
            refreshWidgets()
        }
    }

    fun setShowGreetingName(value: Boolean) {
        viewModelScope.launch {
            container.settings.setShowGreetingName(value)
            reloadSettings()
        }
    }

    fun setGreetingName(name: String, enableShowIfNonBlank: Boolean = false) {
        viewModelScope.launch {
            container.settings.setGreetingName(name, enableShowIfNonBlank)
            reloadSettings()
        }
    }

    fun setBaseUrl(value: String) {
        viewModelScope.launch {
            container.settings.setBaseUrl(value.trim())
            reloadSettings()
        }
    }

    fun setTermStartEpochDay(value: Long) {
        viewModelScope.launch {
            val term = _state.value.term ?: TermCalculator.autoTerm()
            container.settings.setTermStartEpochDay(value, term)
            reloadSettings()
            jumpToday()
            refreshWidgets()
        }
    }

    fun setPeriodTimes(list: List<PeriodTime>) {
        viewModelScope.launch {
            container.settings.setPeriodTimes(list)
            reloadSettings()
            refreshWidgets()
        }
    }

    fun selectPeriodProfile(id: String) {
        viewModelScope.launch {
            container.settings.selectPeriodProfile(id)
            reloadSettings()
            refreshWidgets()
        }
    }

    fun savePeriodProfile(profile: top.kiespro.stdu.data.model.PeriodProfile) {
        viewModelScope.launch {
            container.settings.savePeriodProfile(profile)
            reloadSettings()
            refreshWidgets()
        }
    }

    fun deletePeriodProfile(id: String) {
        viewModelScope.launch {
            container.settings.deletePeriodProfile(id)
            reloadSettings()
            refreshWidgets()
        }
    }

    /** 学期周数（4..30），调整后回到“当前周” */
    fun setTermWeeks(weeks: Int) {
        viewModelScope.launch {
            container.settings.setTermWeeks(weeks)
            reloadSettings()
            jumpToday()
            refreshWidgets()
        }
    }

    /** 是否在课表中显示周六周日 */
    fun setShowWeekend(value: Boolean) {
        viewModelScope.launch {
            container.settings.setShowWeekend(value)
            reloadSettings()
        }
    }

    /** 是否启用上课前 20 分钟灵动岛（Android 16+ 原生 Live Updates / 低版本常驻进度通知） */
    fun setCourseLiveIslandEnabled(value: Boolean) {
        viewModelScope.launch {
            container.settings.setCourseLiveIslandEnabled(value)
            reloadSettings()
            val app = getApplication<Application>()
            if (value) {
                top.kiespro.stdu.notify.CourseLiveIsland.ensureChannel(app)
                top.kiespro.stdu.notify.CourseLiveIsland.requestSync(app)
            } else {
                top.kiespro.stdu.notify.CourseLiveIsland.cancel(app)
            }
        }
    }

    /** 隐藏/恢复一门课（仅本地显示，不影响同步） */
    fun toggleCourseHidden(key: String) {
        viewModelScope.launch {
            val s = container.settings.first()
            val next = if (key in s.hiddenCourses) s.hiddenCourses - key else s.hiddenCourses + key
            container.settings.setHiddenCourses(next)
            reloadSettings()
            refreshWidgets()
        }
    }

    /** 统计页：设置课程标签（类型/学分/硬核） */
    fun setCourseMeta(fullName: String, meta: top.kiespro.stdu.data.model.CourseMeta) = viewModelScope.launch {
        container.settings.setCourseMeta(fullName, meta)
        reloadSettings()
    }

    /** 课表详情：手动覆盖单门课程的色卡与学科图标（传 null 恢复自动分配/匹配） */
    fun setCourseStyle(fullName: String, colorIndex: Int?, iconKey: String?) = viewModelScope.launch {
        container.settings.setCourseStyle(fullName, colorIndex, iconKey)
        reloadSettings()
    }

    /** 统计页：设置总学费（元） */
    fun setTuitionFee(fee: Int) = viewModelScope.launch {
        container.settings.setTuitionFee(fee)
        reloadSettings()
    }

    /** 添加用户手动课程（本地存储，与教务课表合并显示） */
    fun addCustomCourse(c: top.kiespro.stdu.data.model.CustomCourse) = viewModelScope.launch {
        container.settings.addCustomCourse(c)
        reloadSettings()
        refreshWidgets()
    }

    /** 删除用户手动课程 */
    fun removeCustomCourse(c: top.kiespro.stdu.data.model.CustomCourse) = viewModelScope.launch {
        container.settings.removeCustomCourse(c)
        reloadSettings()
        refreshWidgets()
    }

    /** 恢复全部被隐藏的课程 */
    fun restoreAllCourses() {
        viewModelScope.launch {
            container.settings.setHiddenCourses(emptySet())
            reloadSettings()
            refreshWidgets()
        }
    }

    /** 统计页「空闲时间块分析」：添加每周重复的事务占用 */
    fun addBusyBlock(title: String, dayOfWeek: Int, startMin: Int, endMin: Int) {
        if (title.isBlank() || endMin <= startMin) return
        viewModelScope.launch {
            val s = container.settings.first()
            val nextId = (s.busyBlocks.maxOfOrNull { it.id } ?: 0L) + 1
            val block = top.kiespro.stdu.data.model.BusyBlock(
                id = nextId,
                title = title.trim(),
                dayOfWeek = dayOfWeek.coerceIn(1, 7),
                startMin = startMin.coerceIn(0, 24 * 60),
                endMin = endMin.coerceIn(0, 24 * 60),
            )
            container.settings.setBusyBlocks(s.busyBlocks + block)
            reloadSettings()
        }
    }

    /** 统计页「空闲时间块分析」：删除事务占用 */
    fun removeBusyBlock(id: Long) {
        viewModelScope.launch {
            val s = container.settings.first()
            container.settings.setBusyBlocks(s.busyBlocks.filterNot { it.id == id })
            reloadSettings()
        }
    }

    private suspend fun reloadSettings() {
        val s = container.settings.first()
        _state.update { it.copy(settings = s) }
        refreshWidgets()
    }

    // ---------------- 检查更新 ----------------

    /**
     * 检查 GitHub 上是否有更新的 Release。
     *
     * @param manual 手动点「检查更新」：结果要回显（已是最新 / 失败）；
     * 自动检查只在后台默默失败（断网、被墙、GitHub 抽风时弹错误框只会吓人）。
     */
    fun checkUpdate(manual: Boolean = false) {
        if (_state.value.updateChecking) return
        _state.update { it.copy(updateChecking = true, updateHint = if (manual) null else it.updateHint) }
        viewModelScope.launch {
            val current = top.kiespro.stdu.BuildConfig.VERSION_NAME
            val checker = top.kiespro.stdu.data.update.UpdateChecker(
                currentVersion = current,
                currentVersionCode = top.kiespro.stdu.BuildConfig.VERSION_CODE,
            )
            val result = checker.check()
            val settings = container.settings.first()
            val now = System.currentTimeMillis()
            try {
                container.settings.setLastUpdateCheckAt(now)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
            }
            val found = result.getOrNull()
            _state.update { st ->
                when {
                    found == null -> st.copy(
                        updateChecking = false,
                        updateHint = if (manual) "检查更新失败，请检查网络后重试" else null,
                        updateHintError = manual,
                    )
                    !found.newer -> st.copy(
                        updateChecking = false,
                        updateHint = if (manual) "已是最新版本 ${current}" else null,
                        updateHintError = false,
                        updateAvailable = null,
                    )
                    // 自动检查在 12 小时推迟期内静默跳过；手动点「检查更新」始终弹窗
                    !manual && now < settings.updateSnoozeUntilAt -> st.copy(
                        updateChecking = false,
                        updateHint = null,
                        updateHintError = false,
                        updateAvailable = null,
                    )
                    else -> st.copy(updateChecking = false, updateHint = null, updateAvailable = found)
                }
            }
        }
    }

    /** 关掉更新弹窗（「以后再说」），不记住任何东西，下次打开仍会提示 */
    fun dismissUpdatePrompt() {
        _state.update { it.copy(updateAvailable = null) }
        container.apkDownloader.resetIfFinished()
    }

    /** 用户选择「推迟 12 小时」：12 小时内不再自动弹窗，手动点「检查更新」仍会弹出 */
    fun snoozeUpdate12Hours() {
        _state.update { it.copy(updateAvailable = null) }
        container.apkDownloader.resetIfFinished()
        val until = System.currentTimeMillis() + UPDATE_SNOOZE_MS
        viewModelScope.launch {
            try {
                container.settings.setUpdateSnoozeUntil(until)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    /** 重新打开已发现的新版本弹窗（关于页点击「更新」时使用） */
    fun showAppUpdateDialog(info: top.kiespro.stdu.data.update.UpdateInfo) {
        _state.update { it.copy(updateAvailable = info) }
    }

    /** 应用内下载铁大通主程序安装包 */
    fun startAppApkDownload(info: top.kiespro.stdu.data.update.UpdateInfo, url: String) {
        container.apkDownloader.startDownload(
            targetId = top.kiespro.stdu.data.update.AppApkDownloader.TARGET_APP,
            label = "铁大通 ${info.version}",
            url = url,
            fileName = info.apkFileName,
            expectedSha256 = info.sha256,
        )
    }

    /** 应用内下载天猫校园配套版安装包 */
    fun startTmcampusApkDownload(info: top.kiespro.stdu.data.update.TmcampusUpdateInfo, url: String) {
        container.apkDownloader.startDownload(
            targetId = top.kiespro.stdu.data.update.AppApkDownloader.TARGET_TMCAMPUS,
            label = "${info.name} ${info.remoteVersion}",
            url = url,
            fileName = info.fileName,
            expectedSha256 = null,
        )
    }

    fun cancelApkDownload() = container.apkDownloader.cancel()

    fun installDownloadedApk(context: android.content.Context) {
        container.apkDownloader.triggerInstall(context)
    }

    fun resumePendingInstall(context: android.content.Context) {
        container.apkDownloader.resumePendingInstallIfPermitted(context)
    }

    /** 刷新本机已安装的天猫校园版本号（例如用户刚安装完返回前台时立即同步状态） */
    fun refreshInstalledTmcampus() {
        val installed = top.kiespro.stdu.data.update.TmcampusUpdateChecker.readInstalled(getApplication())
        _state.update { st ->
            val updatedInfo = st.tmcampusUpdate?.let { old ->
                val installedVer = installed.versionName?.let(top.kiespro.stdu.data.update.UpdateChecker::normalizeVersion)
                    ?.takeIf { it.isNotBlank() }
                val newStatus = when {
                    !installed.installed || installedVer == null ->
                        top.kiespro.stdu.data.update.TmcampusUpdateStatus.NOT_INSTALLED
                    top.kiespro.stdu.data.update.UpdateChecker.isNewer(old.remoteVersion, installedVer) ->
                        top.kiespro.stdu.data.update.TmcampusUpdateStatus.OUTDATED
                    else ->
                        top.kiespro.stdu.data.update.TmcampusUpdateStatus.UP_TO_DATE
                }
                old.copy(installedVersion = installed.versionName, status = newStatus)
            }
            st.copy(
                tmcampusInstalledVersion = installed.versionName,
                tmcampusUpdate = updatedInfo,
            )
        }
    }

    /** 检查天猫校园饮水配套版更新，并与本机已安装的 com.tmall.campus.and 版本比对 */
    fun checkTmcampusUpdate(manual: Boolean = false) {
        if (_state.value.tmcampusChecking) return
        _state.update { it.copy(tmcampusChecking = true, tmcampusHint = if (manual) null else it.tmcampusHint) }
        viewModelScope.launch {
            val checker = top.kiespro.stdu.data.update.TmcampusUpdateChecker()
            val result = checker.check(getApplication())
            val info = result.getOrNull()
            _state.update { st ->
                if (info == null) {
                    st.copy(
                        tmcampusChecking = false,
                        tmcampusHint = if (manual) "检查天猫校园更新失败，请检查网络后重试" else st.tmcampusHint,
                        tmcampusHintError = manual,
                    )
                } else {
                    val hint = when {
                        !manual -> st.tmcampusHint
                        info.status == top.kiespro.stdu.data.update.TmcampusUpdateStatus.UP_TO_DATE ->
                            "本机已装 ${info.installedVersion ?: info.remoteVersion}，已是最新配套版"
                        else -> null
                    }
                    st.copy(
                        tmcampusChecking = false,
                        tmcampusInstalledVersion = info.installedVersion,
                        tmcampusUpdate = info,
                        tmcampusDialogVisible = manual && info.status != top.kiespro.stdu.data.update.TmcampusUpdateStatus.UP_TO_DATE,
                        tmcampusHint = hint,
                        tmcampusHintError = false,
                    )
                }
            }
        }
    }

    fun openTmcampusUpdateDialog() {
        if (_state.value.tmcampusUpdate != null) {
            _state.update { it.copy(tmcampusDialogVisible = true) }
        } else {
            checkTmcampusUpdate(manual = true)
        }
    }

    fun dismissTmcampusDialog() {
        _state.update { it.copy(tmcampusDialogVisible = false) }
        container.apkDownloader.resetIfFinished()
    }

    /** 标记当前版本更新日志提示已查看或关闭，下次升级到更高版本前不再在「我的」页展示 */
    fun markChangelogSeen(versionCode: Int = top.kiespro.stdu.BuildConfig.VERSION_CODE) {
        val currentSeen = _state.value.settings.lastSeenChangelogVersionCode
        if (versionCode <= currentSeen) return
        _state.update { it.copy(settings = it.settings.copy(lastSeenChangelogVersionCode = versionCode)) }
        viewModelScope.launch {
            try {
                container.settings.setLastSeenChangelogVersionCode(versionCode)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    /** 每次打开应用进入前台时自动检查更新（仅在「推迟 12 小时」有效期内跳过） */
    fun autoCheckUpdate() {
        viewModelScope.launch {
            val s = container.settings.first()
            if (System.currentTimeMillis() < s.updateSnoozeUntilAt) return@launch
            checkUpdate(manual = false)
        }
    }

    companion object {
        private const val UPDATE_SNOOZE_MS = 12L * 60L * 60L * 1000L
    }
}
