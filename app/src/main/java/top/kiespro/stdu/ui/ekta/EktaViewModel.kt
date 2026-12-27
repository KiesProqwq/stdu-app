package top.kiespro.stdu.ui.ekta

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import top.kiespro.stdu.TimetableApp
import top.kiespro.stdu.data.ekta.*
import top.kiespro.stdu.notify.EktaReminderPlanner
import top.kiespro.stdu.notify.EktaReminders
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

enum class EktaTab(val label: String) {
    OVERVIEW("总览"),
    ACTIVITIES("找活动"),
    MY_ACTIVITIES("已报名"),
    REWARDS("申报"),
}

enum class EktaRegistrationFilter(
    val label: String,
    val applyStatus: String = "",
    val status: String = EktaApi.ALL_ACTIVITY_STATUSES,
    val excludeCancelled: Boolean = false,
    val parent: EktaRegistrationFilter? = null,
) {
    UNATTENDED("未参加", applyStatus = "2", status = "5,6,7", excludeCancelled = true),
    PENDING("待审核", applyStatus = "1"),
    ONGOING("进行中", applyStatus = "2", status = "7", excludeCancelled = true, parent = UNATTENDED),
    UPCOMING("待开始", applyStatus = "2", status = "5,6", excludeCancelled = true, parent = UNATTENDED),
    ENDED("已结束", status = "8,9,10,11,12"),
    ALL("全部");

    fun displayLabel(summary: EktaRegistrationSummary?): String {
        val count = when (this) {
            UNATTENDED -> summary?.unattendedCount
            PENDING -> summary?.pendingCount
            ONGOING -> summary?.ongoingCount
            UPCOMING -> summary?.upcomingCount
            ENDED, ALL -> null
        }
        return if (count == null || count == 0) label else "$label $count"
    }
}

internal val EktaRegistrationSummary.shortcutFilter: EktaRegistrationFilter?
    get() = when {
        unattendedCount > 0 -> EktaRegistrationFilter.UNATTENDED
        pendingCount > 0 -> EktaRegistrationFilter.PENDING
        else -> null
    }

/** 已报名活动查询按筛选条件与关键词分页，默认展示当前「未参加」的活动。 */
data class EktaRegistrationState(
    val search: String = "",
    val filter: EktaRegistrationFilter = EktaRegistrationFilter.UNATTENDED,
    val items: List<EktaMyActivity> = emptyList(),
    val total: Int = 0,
    val nextPage: Int? = null,
    val loading: Boolean = false,
    val appending: Boolean = false,
    val loaded: Boolean = false,
    val error: String? = null,
) {
    fun withPage(page: EktaPage<EktaMyActivity>): EktaRegistrationState {
        val incoming = if (filter.excludeCancelled) {
            page.list.filter { it.cancelStatus != 2 }
        } else {
            page.list
        }
        val merged = (if (appending) items + incoming else incoming)
            .associateBy { it.id }
            .values
            .let { deduped ->
                if (!appending && !page.hasMore && filter == EktaRegistrationFilter.UNATTENDED) {
                    deduped.sortedWith(compareBy<EktaMyActivity> { if (it.status == 7) 0 else 1 }.thenBy { it.startTime })
                } else {
                    deduped.toList()
                }
            }
        val adjustedTotal = if (filter.excludeCancelled && !page.hasMore) merged.size else page.total
        return copy(
            items = merged,
            total = adjustedTotal,
            nextPage = if (page.hasMore) page.pageNum + 1 else null,
            loading = false,
            appending = false,
            loaded = true,
            error = null,
        )
    }
}

enum class EktaRewardSubTab(val label: String) {
    MY_RECORDS("我的申报"),
    ONLINE_APPLY("在线申报"),
}

data class EktaUiState(
    val hydrated: Boolean = false,
    val loggedIn: Boolean = false,
    val account: String = "",
    val loginAccount: String = "",
    val loginPassword: String = "",
    val loginBusy: Boolean = false,
    val loginError: String? = null,

    val selectedTab: EktaTab = EktaTab.OVERVIEW,

    // 全局强提醒（已报名待签到/签退活动）与扫码反馈
    val myActivities: List<EktaMyActivity> = emptyList(),
    val reminderEnabled: Boolean = true,
    val ignoredReminderIds: Set<Long> = emptySet(),
    val qrSubmitting: Boolean = false,
    val globalBannerMessage: String? = null,
    val globalBannerIsError: Boolean = false,

    // 未读二课通知（点开一次即关闭全部红点）
    val serverUnreadNotices: Int = 0,
    val showNoticeRedDot: Boolean = false,
    val noticesSheetVisible: Boolean = false,
    val notices: List<EktaNoticeItem> = emptyList(),
    val noticeTotal: Int = 0,
    val noticePage: Int = 1,
    val noticesLoading: Boolean = false,
    val noticesLoadingMore: Boolean = false,
    val noticesError: String? = null,

    // 1) 成绩单与五育学时
    val profile: EktaProfile? = null,
    val classifies: List<EktaClassifyHours> = emptyList(),
    val transcriptFetchedAt: Long = 0L,
    val transcriptLoading: Boolean = false,
    val transcriptLoaded: Boolean = false,
    val transcriptError: String? = null,

    // 2) 活动广场与已报名活动
    val registrations: EktaRegistrationState = EktaRegistrationState(),
    val onlyEnrollable: Boolean = false,
    val activityStatusFilter: String = "5",
    val activityClassifyId: Int = 0,
    val activitySortType: Int = 1,
    val activitySearch: String = "",
    val sortOptions: List<EktaFilterOption> = DEFAULT_ACTIVITY_SORTS,
    val classifyOptions: List<EktaFilterOption> = DEFAULT_CLASSIFY_OPTIONS,
    val activities: List<EktaActivityItem> = emptyList(),
    val activityTotal: Int = 0,
    val activityPage: Int = 1,
    val activityHasMorePages: Boolean = false,
    val activitiesLoading: Boolean = false,
    val activitiesLoadingMore: Boolean = false,
    val activitiesLoaded: Boolean = false,
    val activitiesError: String? = null,
    val selectedActivityItem: EktaActivityItem? = null,
    val selectedActivityDetail: EktaActivityDetail? = null,
    val activityDetailLoading: Boolean = false,
    val activityDetailError: String? = null,
    val enrollBusy: Boolean = false,
    val enrollVerification: EktaEnrollVerification? = null,
    val materialInputs: Map<Long, String> = emptyMap(),
    val cancelDialogVisible: Boolean = false,
    val cancelReasonInput: String = "",

    // 3) 诚信分与违约申诉
    val creditSummary: EktaCreditSummary? = null,
    val creditRecordType: Int = 3,
    val creditRecords: List<EktaCreditRecord> = emptyList(),
    val creditTotal: Int = 0,
    val creditPage: Int = 1,
    val creditLoading: Boolean = false,
    val creditLoadingMore: Boolean = false,
    val creditLoaded: Boolean = false,
    val creditError: String? = null,
    val appealTarget: EktaCreditRecord? = null,
    val appealInput: String = "",
    val appealSubmitting: Boolean = false,
    val appealFeedback: String? = null,
    val appealFeedbackIsError: Boolean = false,

    // 4) 奖励申报记录 & 在线申报
    val rewardSubTab: EktaRewardSubTab = EktaRewardSubTab.MY_RECORDS,
    val rewardStatusFilter: String = "0,1,2,3",
    val rewards: List<EktaRewardRecord> = emptyList(),
    val rewardTotal: Int = 0,
    val rewardPage: Int = 1,
    val rewardsLoading: Boolean = false,
    val rewardsLoadingMore: Boolean = false,
    val rewardsLoaded: Boolean = false,
    val rewardsError: String? = null,

    val projectSearch: String = "",
    val projectClassifyId: Int = 0,
    val projects: List<EktaDeclarableProject> = emptyList(),
    val projectTotal: Int = 0,
    val projectPage: Int = 1,
    val projectsLoading: Boolean = false,
    val projectsLoadingMore: Boolean = false,
    val projectsLoaded: Boolean = false,
    val projectsError: String? = null,

    val applyProjectTarget: EktaDeclarableProject? = null,
    val applyProjectDetail: EktaProjectDetail? = null,
    val applyDetailLoading: Boolean = false,
    val applyDetailError: String? = null,
    val applyTermStartDate: String = "",
    val applySelectedOptionId: Long = 0L,
    val applyStartDate: String = LocalDate.now().toString(),
    val applyEndDate: String = LocalDate.now().toString(),
    val applyReport: String = "",
    val applyProofs: List<EktaUploadedProof> = emptyList(),
    val applyUploading: Boolean = false,
    val applySubmitting: Boolean = false,
    val applyError: String? = null,
) {
    val showingRegistrations: Boolean
        get() = selectedTab == EktaTab.MY_ACTIVITIES

    val registrationSummary: EktaRegistrationSummary
        get() = EktaRegistrationSummary.from(myActivities)

    // 总览与诚信管理独立刷新，以较新的诚信更新时间为准，分数和等级保持一致。
    val currentCreditSummary: EktaCreditSummary?
        get() {
            val summary = creditSummary ?: return null
            val user = profile ?: return summary
            return if (user.faithUpdateTime > summary.faithUpdateTime) {
                summary.copy(credit = user.credit, faithUpdateTime = user.faithUpdateTime)
            } else summary
        }

    val creditScore: Double?
        get() = currentCreditSummary?.credit ?: profile?.credit

    val activeTabBusy: Boolean
        get() = when (selectedTab) {
            EktaTab.OVERVIEW -> transcriptLoading
            EktaTab.ACTIVITIES -> activitiesLoading
            EktaTab.MY_ACTIVITIES -> registrations.loading
            EktaTab.REWARDS -> if (rewardSubTab == EktaRewardSubTab.MY_RECORDS) rewardsLoading else projectsLoading
        }
}

private val DEFAULT_ACTIVITY_SORTS = listOf(
    EktaFilterOption(1, "最热"),
    EktaFilterOption(2, "最新"),
    EktaFilterOption(3, "最快开始"),
    EktaFilterOption(4, "最高学时"),
)

private val DEFAULT_CLASSIFY_OPTIONS = listOf(
    EktaFilterOption(0, "全部"),
    EktaFilterOption(32, "德育"),
    EktaFilterOption(33, "智育"),
    EktaFilterOption(34, "体育"),
    EktaFilterOption(35, "美育"),
    EktaFilterOption(36, "劳育"),
)

class EktaViewModel(app: Application) : AndroidViewModel(app) {

    private val appContext get() = getApplication<Application>().applicationContext
    private val container get() = (getApplication() as TimetableApp).container
    private val api get() = container.ektaApi
    private val store get() = container.ektaStore

    private val _state = MutableStateFlow(EktaUiState())
    val state: StateFlow<EktaUiState> = _state.asStateFlow()

    private val reloginMutex = Mutex()
    private var activitiesJob: Job? = null
    private var registrationsJob: Job? = null
    private var detailJob: Job? = null
    private var creditJob: Job? = null
    private var rewardsJob: Job? = null
    private var projectsJob: Job? = null
    private var noticesJob: Job? = null
    private var choiceSortLoaded = false

    fun enter() {
        if (_state.value.hydrated) {
            if (_state.value.loggedIn) {
                if (!_state.value.transcriptLoaded && !_state.value.transcriptLoading) refreshTranscript()
                refreshUnreadAndReminders()
                if (_state.value.showingRegistrations) ensureTabLoaded(EktaTab.MY_ACTIVITIES)
            }
            return
        }
        viewModelScope.launch {
            val savedAccount = withContext(Dispatchers.IO) { store.account() }
            val loggedIn = withContext(Dispatchers.IO) { store.isLoggedIn() }
            val cached = if (loggedIn) withContext(Dispatchers.IO) { store.loadTranscriptCache() } else null
            val cachedMyActs = if (loggedIn) withContext(Dispatchers.IO) { store.loadMyActivities() } else emptyList()
            val reminderEnabled = withContext(Dispatchers.IO) { store.reminderEnabled() }
            val ignoredIds = if (loggedIn) withContext(Dispatchers.IO) { store.ignoredReminderIds() } else emptySet()
            _state.update {
                it.copy(
                    hydrated = true,
                    loggedIn = loggedIn,
                    account = if (loggedIn) savedAccount else "",
                    profile = cached?.profile,
                    classifies = cached?.classifies.orEmpty(),
                    transcriptFetchedAt = cached?.fetchedAt ?: 0L,
                    myActivities = cachedMyActs,
                    reminderEnabled = reminderEnabled,
                    ignoredReminderIds = ignoredIds,
                )
            }
            if (loggedIn) {
                refreshTranscript()
                refreshUnreadAndReminders()
            }
        }
    }

    /** 轻量化刷新杂项页入口红点（仅在已登录时调用） */
    fun refreshEntryMetaIfLoggedIn() {
        viewModelScope.launch {
            val loggedIn = withContext(Dispatchers.IO) { store.isLoggedIn() }
            if (!loggedIn) return@launch
            if (!_state.value.hydrated) {
                enter()
            } else {
                refreshUnreadAndReminders()
            }
        }
    }

    fun setLoginAccount(value: String) {
        _state.update { it.copy(loginAccount = value, loginError = null) }
    }

    fun setLoginPassword(value: String) {
        _state.update { it.copy(loginPassword = value, loginError = null) }
    }

    fun login() {
        val snap = _state.value
        val account = snap.loginAccount.trim()
        val password = snap.loginPassword
        if (snap.loginBusy) return
        if (account.isEmpty()) {
            _state.update { it.copy(loginError = "请输入第二课堂学号") }
            return
        }
        if (password.isEmpty()) {
            _state.update { it.copy(loginError = "请输入第二课堂密码") }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(loginBusy = true, loginError = null) }
            try {
                val token = api.login(account = account, password = password)
                withContext(Dispatchers.IO) {
                    store.saveLogin(account = account, password = password, token = token)
                }
                choiceSortLoaded = false
                val reminderEnabled = withContext(Dispatchers.IO) { store.reminderEnabled() }
                _state.update {
                    EktaUiState(
                        hydrated = true,
                        loggedIn = true,
                        account = account,
                        selectedTab = it.selectedTab,
                        reminderEnabled = reminderEnabled,
                    )
                }
                refreshTranscript()
                refreshUnreadAndReminders()
                ensureTabLoaded(_state.value.selectedTab)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update {
                    it.copy(
                        loginBusy = false,
                        loginError = e.message?.takeIf { m -> m.isNotBlank() } ?: "登录失败，请核对学号与第二课堂密码",
                    )
                }
            }
        }
    }

    fun logout() {
        activitiesJob?.cancel()
        registrationsJob?.cancel()
        detailJob?.cancel()
        creditJob?.cancel()
        rewardsJob?.cancel()
        projectsJob?.cancel()
        noticesJob?.cancel()
        choiceSortLoaded = false
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                EktaReminders.cancel(appContext)
                store.clear()
            }
            _state.value = EktaUiState(hydrated = true, loggedIn = false)
        }
    }

    fun selectTab(tab: EktaTab) {
        if (_state.value.selectedTab == tab) return
        _state.update { it.copy(selectedTab = tab) }
        ensureTabLoaded(tab)
    }

    fun openMyActivitiesTab(filter: EktaRegistrationFilter = EktaRegistrationFilter.UNATTENDED) {
        val current = _state.value.registrations
        val needReload = !current.loaded || current.filter != filter || current.search.isNotBlank()
        _state.update { it.copy(selectedTab = EktaTab.MY_ACTIVITIES) }
        if (needReload) {
            queryRegistrations(search = "", filter = filter)
        }
    }

    fun refreshCurrentTab() {
        if (!_state.value.loggedIn) return
        refreshUnreadAndReminders()
        when (_state.value.selectedTab) {
            EktaTab.OVERVIEW -> refreshTranscript()
            EktaTab.ACTIVITIES -> loadActivities(page = 1, append = false)
            EktaTab.MY_ACTIVITIES -> loadRegistrations()
            EktaTab.REWARDS -> {
                if (_state.value.rewardSubTab == EktaRewardSubTab.MY_RECORDS) {
                    loadRewards(page = 1, append = false)
                } else {
                    loadDeclarableProjects(page = 1, append = false)
                }
            }
        }
    }

    fun clearGlobalBanner() {
        _state.update { it.copy(globalBannerMessage = null) }
    }

    fun setReminderEnabled(enabled: Boolean) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                store.setReminderEnabled(enabled)
                if (enabled) {
                    EktaReminders.ensureChannel(appContext)
                    EktaReminders.reschedule(appContext, _state.value.myActivities)
                } else {
                    EktaReminders.cancel(appContext)
                }
            }
            _state.update { it.copy(reminderEnabled = enabled) }
        }
    }

    fun ignoreReminderActivity(activityId: Long) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                store.ignoreReminderActivity(activityId)
                EktaReminders.reschedule(appContext, _state.value.myActivities)
            }
            _state.update { it.copy(ignoredReminderIds = it.ignoredReminderIds + activityId) }
        }
    }

    fun restoreIgnoredReminders() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                store.clearIgnoredReminders()
                EktaReminders.reschedule(appContext, _state.value.myActivities)
            }
            _state.update { it.copy(ignoredReminderIds = emptySet()) }
        }
    }

    private fun ensureTabLoaded(tab: EktaTab) {
        val snap = _state.value
        if (!snap.loggedIn) return
        when (tab) {
            EktaTab.OVERVIEW -> if (!snap.transcriptLoaded && !snap.transcriptLoading) refreshTranscript()
            EktaTab.ACTIVITIES -> if (!snap.activitiesLoaded && !snap.activitiesLoading) {
                loadActivities(page = 1, append = false)
            }
            EktaTab.MY_ACTIVITIES -> if (!snap.registrations.loaded && !snap.registrations.loading) {
                loadRegistrations()
            }
            EktaTab.REWARDS -> {
                if (snap.rewardSubTab == EktaRewardSubTab.MY_RECORDS) {
                    if (!snap.rewardsLoaded && !snap.rewardsLoading) loadRewards(page = 1, append = false)
                } else {
                    if (!snap.projectsLoaded && !snap.projectsLoading) loadDeclarableProjects(page = 1, append = false)
                }
            }
        }
    }

    // ---------------- 防违约提醒同步 & 未读通知红点 ----------------

    fun refreshUnreadAndReminders() {
        if (!_state.value.loggedIn) return
        viewModelScope.launch {
            runCatching {
                withValidToken { token ->
                    coroutineScope {
                        val unreadDeferred = async { runCatching { api.fetchUnreadNoticeCount(token) }.getOrDefault(-1) }
                        val myDeferred = async {
                            runCatching {
                                api.fetchMyActivities(
                                    token = token,
                                    pageNum = 1,
                                    pageSize = 50,
                                    applyStatus = "",
                                    status = "5,6,7",
                                ).list
                            }.getOrNull()
                        }
                        val signDeferred = async { runCatching { api.fetchMySignInOutActivities(token, pageNum = 1, pageSize = 30).list }.getOrNull() }
                        Triple(unreadDeferred.await(), myDeferred.await(), signDeferred.await())
                    }
                }
            }.onSuccess { (unread, myList, signList) ->
                if (unread >= 0) {
                    val showDot = withContext(Dispatchers.IO) {
                        if (unread == 0) {
                            store.syncServerUnreadZero()
                            false
                        } else {
                            store.hasNoticeRedDot(unread)
                        }
                    }
                    _state.update { it.copy(serverUnreadNotices = unread, showNoticeRedDot = showDot) }
                }
                if (myList != null || signList != null) {
                    val merged = LinkedHashMap<Long, EktaMyActivity>()
                    signList.orEmpty().forEach { merged[it.id] = it }
                    myList.orEmpty().forEach { merged.putIfAbsent(it.id, it) }
                    val finalList = merged.values.sortedBy { it.startTime }
                    withContext(Dispatchers.IO) {
                        store.saveMyActivities(finalList)
                        EktaReminders.reschedule(appContext, finalList)
                    }
                    _state.update { it.copy(myActivities = finalList) }
                }
            }
        }
    }

    /** 点开通知中心：立即一次性关闭全部红点，同时后台调用服务端一键已读 */
    fun openNotices() {
        if (!_state.value.loggedIn) return
        val currentUnread = _state.value.serverUnreadNotices
        _state.update {
            it.copy(
                noticesSheetVisible = true,
                showNoticeRedDot = false,
                serverUnreadNotices = 0,
            )
        }
        viewModelScope.launch {
            withContext(Dispatchers.IO) { store.markNoticeBadgeDismissed(currentUnread) }
            runCatching {
                withValidToken { token -> api.markAllNoticesRead(token) }
            }.onSuccess {
                withContext(Dispatchers.IO) { store.syncServerUnreadZero() }
            }
        }
        loadNotices(page = 1, append = false)
    }

    fun dismissNotices() {
        noticesJob?.cancel()
        _state.update { it.copy(noticesSheetVisible = false) }
    }

    fun loadMoreNotices() {
        val snap = _state.value
        if (snap.noticesLoading || snap.noticesLoadingMore) return
        if (snap.notices.size >= snap.noticeTotal) return
        loadNotices(page = snap.noticePage + 1, append = true)
    }

    private fun loadNotices(page: Int, append: Boolean) {
        noticesJob?.cancel()
        noticesJob = viewModelScope.launch {
            _state.update {
                if (append) it.copy(noticesLoadingMore = true, noticesError = null)
                else it.copy(noticesLoading = true, noticesLoadingMore = false, noticesError = null)
            }
            try {
                val res = withValidToken { token -> api.fetchNoticeList(token, pageNum = page) }
                _state.update { cur ->
                    val merged = if (append) {
                        val seen = cur.notices.mapTo(HashSet()) { it.id }
                        cur.notices + res.list.filter { seen.add(it.id) }
                    } else res.list
                    cur.copy(
                        notices = merged,
                        noticeTotal = res.total,
                        noticePage = res.pageNum,
                        noticesLoading = false,
                        noticesLoadingMore = false,
                        noticesError = null,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: EktaTokenExpiredException) {
                handleExpired(e.message)
            } catch (e: Throwable) {
                _state.update {
                    it.copy(
                        noticesLoading = false,
                        noticesLoadingMore = false,
                        noticesError = e.message?.takeIf { m -> m.isNotBlank() } ?: "通知列表加载失败",
                    )
                }
            }
        }
    }

    // ---------------- 原生扫码签到 / 签退 ----------------

    fun handleQrScanResult(rawText: String) {
        if (!_state.value.loggedIn || _state.value.qrSubmitting) return
        when (val parsed = EktaQrParser.parse(rawText)) {
            is EktaQrParseResult.Invalid -> {
                _state.update {
                    it.copy(globalBannerMessage = parsed.reason, globalBannerIsError = true)
                }
            }
            is EktaQrParseResult.ActivityShare -> {
                openActivityDetail(EktaActivityItem(id = parsed.activityId, name = "活动 #${parsed.activityId}"))
            }
            is EktaQrParseResult.SignInOut -> {
                viewModelScope.launch {
                    _state.update {
                        it.copy(
                            qrSubmitting = true,
                            globalBannerMessage = "正在提交${parsed.payload.actionLabel}…",
                            globalBannerIsError = false,
                        )
                    }
                    try {
                        val msg = withValidToken { token ->
                            api.submitQrSignInOut(token, parsed.payload)
                        }
                        _state.update {
                            it.copy(
                                qrSubmitting = false,
                                globalBannerMessage = "$msg（活动 #${parsed.payload.activityId}）",
                                globalBannerIsError = false,
                            )
                        }
                        refreshUnreadAndReminders()
                        if (_state.value.creditLoaded) refreshCreditAll()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: EktaTokenExpiredException) {
                        handleExpired(e.message)
                    } catch (e: Throwable) {
                        _state.update {
                            it.copy(
                                qrSubmitting = false,
                                globalBannerMessage = e.message?.takeIf { m -> m.isNotBlank() } ?: "${parsed.payload.actionLabel}失败，请重试",
                                globalBannerIsError = true,
                            )
                        }
                    }
                }
            }
        }
    }

    // ---------------- 1) 成绩单与五育学时 ----------------

    fun refreshTranscript() {
        if (!_state.value.loggedIn || _state.value.transcriptLoading) return
        viewModelScope.launch {
            _state.update { it.copy(transcriptLoading = true, transcriptError = null) }
            try {
                val (profile, classifies) = withValidToken { token ->
                    coroutineScope {
                        val profileDeferred = async { api.fetchMineInfo(token) }
                        val classifyDeferred = async { api.fetchClassifyAchievement(token) }
                        profileDeferred.await() to classifyDeferred.await()
                    }
                }
                val now = System.currentTimeMillis()
                withContext(Dispatchers.IO) {
                    store.saveTranscriptCache(
                        EktaCachedTranscript(
                            account = _state.value.account,
                            fetchedAt = now,
                            profile = profile,
                            classifies = classifies,
                        )
                    )
                }
                _state.update {
                    it.copy(
                        profile = profile,
                        classifies = classifies,
                        transcriptFetchedAt = now,
                        transcriptLoading = false,
                        transcriptLoaded = true,
                        transcriptError = null,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: EktaTokenExpiredException) {
                handleExpired(e.message)
            } catch (e: Throwable) {
                _state.update {
                    it.copy(
                        transcriptLoading = false,
                        transcriptLoaded = true,
                        transcriptError = e.message?.takeIf { m -> m.isNotBlank() } ?: "成绩单拉取失败，请稍后重试",
                    )
                }
            }
        }
    }

    // ---------------- 2) 活动广场与已报名活动 ----------------

    fun queryRegistrations(search: String, filter: EktaRegistrationFilter) {
        val query = search.trim()
        val current = _state.value.registrations
        val sameQuery = current.search == query && current.filter == filter
        loadRegistrations(if (sameQuery) current else EktaRegistrationState(search = query, filter = filter))
    }

    fun loadMoreRegistrations() {
        val current = _state.value.registrations
        if (current.loading) return
        loadRegistrations(current, page = current.nextPage ?: return)
    }

    private fun loadRegistrations(
        current: EktaRegistrationState = _state.value.registrations,
        page: Int = 1,
    ) {
        if (!_state.value.loggedIn) return
        registrationsJob?.cancel()
        val request = current.copy(loading = true, appending = page > 1, error = null)
        _state.update { it.copy(registrations = request) }
        registrationsJob = viewModelScope.launch {
            try {
                val result = withValidToken { token ->
                    api.fetchMyActivities(
                        token = token,
                        pageNum = page,
                        applyStatus = request.filter.applyStatus,
                        status = request.filter.status,
                        search = request.search,
                    )
                }
                _state.update { it.copy(registrations = request.withPage(result)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: EktaTokenExpiredException) {
                handleExpired(e.message)
            } catch (e: Throwable) {
                val message = e.message?.takeIf { it.isNotBlank() } ?: "报名记录加载失败，请重试"
                _state.update { it.copy(registrations = request.copy(loading = false, error = message)) }
            }
        }
    }

    fun toggleOnlyEnrollable() {
        val next = !_state.value.onlyEnrollable
        _state.update {
            it.copy(
                onlyEnrollable = next,
                // 开启「仅看我能报」时自动切回报名中，避免在已结束列表里白筛
                activityStatusFilter = if (next && it.activityStatusFilter in setOf("4", "6", "7", "8")) "5" else it.activityStatusFilter,
            )
        }
        loadActivities(page = 1, append = false)
    }

    fun setActivitySearch(keyword: String) {
        _state.update { it.copy(activitySearch = keyword) }
    }

    fun searchActivities() {
        loadActivities(page = 1, append = false)
    }

    fun selectActivityStatus(status: String) {
        if (_state.value.activityStatusFilter == status) return
        _state.update {
            it.copy(
                activityStatusFilter = status,
                onlyEnrollable = if (status in setOf("4", "6", "7", "8")) false else it.onlyEnrollable,
            )
        }
        loadActivities(page = 1, append = false)
    }

    fun selectActivityClassify(classifyId: Int) {
        if (_state.value.activityClassifyId == classifyId) return
        _state.update { it.copy(activityClassifyId = classifyId) }
        loadActivities(page = 1, append = false)
    }

    fun selectActivitySort(sortType: Int) {
        if (_state.value.activitySortType == sortType) return
        _state.update { it.copy(activitySortType = sortType) }
        loadActivities(page = 1, append = false)
    }

    fun loadMoreActivities() {
        val snap = _state.value
        if (snap.activitiesLoading || snap.activitiesLoadingMore || !snap.activityHasMorePages) return
        loadActivities(page = snap.activityPage + 1, append = true)
    }

    private fun loadActivities(page: Int, append: Boolean) {
        if (!_state.value.loggedIn) return
        activitiesJob?.cancel()
        activitiesJob = viewModelScope.launch {
            val snap = _state.value
            _state.update {
                if (append) it.copy(activitiesLoadingMore = true, activitiesError = null)
                else it.copy(activitiesLoading = true, activitiesLoadingMore = false, activitiesError = null)
            }
            try {
                if (!choiceSortLoaded) {
                    runCatching {
                        withValidToken { token -> api.fetchActivityChoiceSort(token) }
                    }.onSuccess { (sorts, filters) ->
                        choiceSortLoaded = true
                        _state.update { cur ->
                            cur.copy(
                                sortOptions = sorts.ifEmpty { cur.sortOptions },
                                classifyOptions = filters.ifEmpty { cur.classifyOptions },
                            )
                        }
                    }
                }
                val todayStartMs = if (snap.activityStatusFilter == "4,5,6,7") {
                    LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
                } else null

                val pageSize = if (snap.onlyEnrollable) 30 else EktaApi.DEFAULT_PAGE_SIZE
                val maxScanPages = if (snap.onlyEnrollable) 5 else 1
                var userClassName = _state.value.profile?.className.orEmpty()
                if (snap.onlyEnrollable && userClassName.isBlank()) {
                    runCatching { withValidToken { token -> api.fetchMineInfo(token) } }.onSuccess { p ->
                        userClassName = p.className
                        _state.update { cur -> if (cur.profile == null) cur.copy(profile = p) else cur }
                    }
                }
                var curPage = page
                var lastTotal = 0
                var hasMore = false
                val collected = ArrayList<EktaActivityItem>()
                val seenIds = if (append) snap.activities.mapTo(HashSet()) { it.id } else HashSet()

                for (step in 0 until maxScanPages) {
                    val res = withValidToken { token ->
                        api.fetchActivities(
                            token = token,
                            pageNum = curPage,
                            pageSize = pageSize,
                            sortType = snap.activitySortType,
                            status = snap.activityStatusFilter,
                            classifyId = snap.activityClassifyId,
                            search = snap.activitySearch,
                            activityTimeMs = todayStartMs,
                        )
                    }
                    lastTotal = res.total
                    hasMore = curPage * pageSize < res.total && res.list.isNotEmpty()
                    val filtered = if (snap.onlyEnrollable) {
                        res.list.filter { EktaActivityFilterRules.isTrulyEnrollable(it, userClassName) }
                    } else res.list
                    filtered.forEach { if (seenIds.add(it.id)) collected += it }
                    if (!snap.onlyEnrollable || collected.size >= 10 || !hasMore) break
                    curPage++
                }

                _state.update { cur ->
                    val merged = if (append) cur.activities + collected else collected
                    cur.copy(
                        activities = merged,
                        activityTotal = if (cur.onlyEnrollable) merged.size else lastTotal,
                        activityPage = curPage,
                        activityHasMorePages = hasMore,
                        activitiesLoading = false,
                        activitiesLoadingMore = false,
                        activitiesLoaded = true,
                        activitiesError = null,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: EktaTokenExpiredException) {
                handleExpired(e.message)
            } catch (e: Throwable) {
                _state.update {
                    it.copy(
                        activitiesLoading = false,
                        activitiesLoadingMore = false,
                        activitiesLoaded = true,
                        activitiesError = e.message?.takeIf { m -> m.isNotBlank() } ?: "活动列表加载失败，请重试",
                    )
                }
            }
        }
    }

    fun openActivityDetail(item: EktaActivityItem) {
        detailJob?.cancel()
        _state.update {
            it.copy(
                selectedActivityItem = item,
                selectedActivityDetail = null,
                activityDetailLoading = true,
                activityDetailError = null,
                enrollBusy = false,
                enrollVerification = null,
                materialInputs = emptyMap(),
                cancelDialogVisible = false,
                cancelReasonInput = "",
            )
        }
        detailJob = viewModelScope.launch {
            try {
                val detail = withValidToken { token -> api.fetchActivityDetail(token, item.id) }
                _state.update { cur ->
                    if (cur.selectedActivityItem?.id != item.id) cur
                    else cur.copy(
                        selectedActivityDetail = detail,
                        activityDetailLoading = false,
                        activityDetailError = null,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: EktaTokenExpiredException) {
                handleExpired(e.message)
            } catch (e: Throwable) {
                _state.update { cur ->
                    if (cur.selectedActivityItem?.id != item.id) cur
                    else cur.copy(
                        activityDetailLoading = false,
                        activityDetailError = e.message?.takeIf { m -> m.isNotBlank() } ?: "活动详情加载失败",
                    )
                }
            }
        }
    }

    fun dismissActivityDetail() {
        if (_state.value.enrollBusy) return
        detailJob?.cancel()
        _state.update {
            it.copy(
                selectedActivityItem = null,
                selectedActivityDetail = null,
                activityDetailLoading = false,
                activityDetailError = null,
                enrollVerification = null,
                cancelDialogVisible = false,
                cancelReasonInput = "",
            )
        }
    }

    fun setMaterialInput(fieldId: Long, value: String) {
        _state.update { cur -> cur.copy(materialInputs = cur.materialInputs + (fieldId to value)) }
    }

    /** 报名并强制向服务端二次回查核验，杜绝仅本地显示成功 */
    fun enrollCurrentActivity() {
        val snap = _state.value
        val detail = snap.selectedActivityDetail ?: return
        if (snap.enrollBusy) return
        val filledMaterials = detail.materials.filter { it.isTeam == 0 }.map { f ->
            val v = snap.materialInputs[f.fieldId]?.trim().orEmpty().ifBlank { f.value }
            f.copy(value = v, valueTitle = v)
        }
        val missing = filledMaterials.firstOrNull { it.value.isBlank() }
        if (missing != null) {
            _state.update {
                it.copy(
                    enrollVerification = EktaEnrollVerification(
                        enrolled = false,
                        verifiedByServer = false,
                        message = "请先填写报名所需材料：${missing.fieldName}",
                    )
                )
            }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(enrollBusy = true, enrollVerification = null) }
            try {
                val verification = withValidToken { token ->
                    api.enrollActivityAndVerify(
                        token = token,
                        activityId = detail.id,
                        materials = filledMaterials,
                    )
                }
                // 重新拉取最新活动详情，确保界面状态完全来自服务端真实数据
                val refreshedDetail = runCatching {
                    withValidToken { token -> api.fetchActivityDetail(token, detail.id) }
                }.getOrNull()

                _state.update { cur ->
                    cur.copy(
                        enrollBusy = false,
                        enrollVerification = verification,
                        selectedActivityDetail = refreshedDetail ?: cur.selectedActivityDetail,
                    )
                }
                refreshUnreadAndReminders()
                if (_state.value.registrations.loaded || _state.value.showingRegistrations) loadRegistrations()
                if (verification.verifiedByServer && verification.enrolled) {
                    loadActivities(page = 1, append = false)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: EktaTokenExpiredException) {
                handleExpired(e.message)
            } catch (e: Throwable) {
                _state.update {
                    it.copy(
                        enrollBusy = false,
                        enrollVerification = EktaEnrollVerification(
                            enrolled = false,
                            verifiedByServer = false,
                            message = e.message?.takeIf { m -> m.isNotBlank() } ?: "报名失败，请稍后重试",
                        ),
                    )
                }
            }
        }
    }

    fun openCancelEnrollDialog() {
        _state.update { it.copy(cancelDialogVisible = true, cancelReasonInput = "") }
    }

    fun setCancelReason(reason: String) {
        _state.update { it.copy(cancelReasonInput = reason) }
    }

    fun dismissCancelEnrollDialog() {
        if (_state.value.enrollBusy) return
        _state.update { it.copy(cancelDialogVisible = false, cancelReasonInput = "") }
    }

    fun confirmCancelEnroll() {
        val snap = _state.value
        val detail = snap.selectedActivityDetail ?: return
        if (snap.enrollBusy) return
        val wasApproved = detail.applyStatus == 2
        val reason = snap.cancelReasonInput.trim()
        if (wasApproved && reason.isEmpty()) {
            _state.update {
                it.copy(
                    enrollVerification = EktaEnrollVerification(
                        enrolled = true,
                        verifiedByServer = false,
                        message = "已通过报名的活动取消时必须填写取消理由",
                    )
                )
            }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(enrollBusy = true, enrollVerification = null) }
            try {
                val verification = withValidToken { token ->
                    api.cancelEnrollAndVerify(
                        token = token,
                        activityId = detail.id,
                        applyInfo = reason,
                        wasApproved = wasApproved,
                    )
                }
                val refreshedDetail = runCatching {
                    withValidToken { token -> api.fetchActivityDetail(token, detail.id) }
                }.getOrNull()
                _state.update { cur ->
                    cur.copy(
                        enrollBusy = false,
                        cancelDialogVisible = false,
                        cancelReasonInput = "",
                        enrollVerification = verification,
                        selectedActivityDetail = refreshedDetail ?: cur.selectedActivityDetail,
                    )
                }
                refreshUnreadAndReminders()
                if (_state.value.registrations.loaded || _state.value.showingRegistrations) loadRegistrations()
            } catch (e: CancellationException) {
                throw e
            } catch (e: EktaTokenExpiredException) {
                handleExpired(e.message)
            } catch (e: Throwable) {
                _state.update {
                    it.copy(
                        enrollBusy = false,
                        enrollVerification = EktaEnrollVerification(
                            enrolled = true,
                            verifiedByServer = false,
                            message = e.message?.takeIf { m -> m.isNotBlank() } ?: "取消报名失败",
                        ),
                    )
                }
            }
        }
    }

    // ---------------- 3) 诚信分与违约申诉 ----------------

    fun selectCreditRecordType(type: Int) {
        if (_state.value.creditRecordType == type) return
        _state.update { it.copy(creditRecordType = type) }
        loadCreditRecords(page = 1, append = false, alsoRefreshSummary = false)
    }

    fun refreshCreditAll() {
        loadCreditRecords(page = 1, append = false, alsoRefreshSummary = true)
    }

    fun loadMoreCreditRecords() {
        val snap = _state.value
        if (snap.creditLoading || snap.creditLoadingMore) return
        if (snap.creditRecords.size >= snap.creditTotal) return
        loadCreditRecords(page = snap.creditPage + 1, append = true, alsoRefreshSummary = false)
    }

    private fun loadCreditRecords(page: Int, append: Boolean, alsoRefreshSummary: Boolean) {
        if (!_state.value.loggedIn) return
        creditJob?.cancel()
        creditJob = viewModelScope.launch {
            val type = _state.value.creditRecordType
            _state.update {
                if (append) it.copy(creditLoadingMore = true, creditError = null)
                else it.copy(creditLoading = true, creditLoadingMore = false, creditError = null)
            }
            try {
                val (summary, pageData) = withValidToken { token ->
                    coroutineScope {
                        val summaryDeferred = if (alsoRefreshSummary || _state.value.creditSummary == null) {
                            async { api.fetchCreditSummary(token) }
                        } else null
                        val recordsDeferred = async { api.fetchCreditRecords(token, type = type, pageNum = page) }
                        summaryDeferred?.await() to recordsDeferred.await()
                    }
                }
                _state.update { cur ->
                    val merged = if (append) cur.creditRecords + pageData.list else pageData.list
                    cur.copy(
                        creditSummary = summary ?: cur.creditSummary,
                        creditRecords = merged,
                        creditTotal = pageData.total,
                        creditPage = pageData.pageNum,
                        creditLoading = false,
                        creditLoadingMore = false,
                        creditLoaded = true,
                        creditError = null,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: EktaTokenExpiredException) {
                handleExpired(e.message)
            } catch (e: Throwable) {
                _state.update {
                    it.copy(
                        creditLoading = false,
                        creditLoadingMore = false,
                        creditLoaded = true,
                        creditError = e.message?.takeIf { m -> m.isNotBlank() } ?: "诚信记录加载失败，请重试",
                    )
                }
            }
        }
    }

    fun openAppealDialog(record: EktaCreditRecord) {
        _state.update {
            it.copy(
                appealTarget = record,
                appealInput = "",
                appealSubmitting = false,
                appealFeedback = null,
                appealFeedbackIsError = false,
            )
        }
    }

    fun setAppealInput(text: String) {
        _state.update { it.copy(appealInput = text) }
    }

    fun dismissAppealDialog() {
        if (_state.value.appealSubmitting) return
        _state.update { it.copy(appealTarget = null, appealInput = "") }
    }

    fun clearAppealFeedback() {
        _state.update { it.copy(appealFeedback = null) }
    }

    fun submitAppeal() {
        val snap = _state.value
        val target = snap.appealTarget ?: return
        val reason = snap.appealInput.trim()
        if (snap.appealSubmitting) return
        if (reason.isEmpty()) {
            _state.update { it.copy(appealFeedback = "请填写申诉原因", appealFeedbackIsError = true) }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(appealSubmitting = true, appealFeedback = null) }
            try {
                withValidToken { token ->
                    api.submitCreditAppeal(
                        token = token,
                        relationId = target.relationId,
                        sourceType = target.sourceType,
                        applyInfo = reason,
                    )
                }
                _state.update {
                    it.copy(
                        appealTarget = null,
                        appealInput = "",
                        appealSubmitting = false,
                        appealFeedback = "申诉已提交，请等待审核",
                        appealFeedbackIsError = false,
                    )
                }
                refreshCreditAll()
            } catch (e: CancellationException) {
                throw e
            } catch (e: EktaTokenExpiredException) {
                handleExpired(e.message)
            } catch (e: Throwable) {
                _state.update {
                    it.copy(
                        appealSubmitting = false,
                        appealFeedback = e.message?.takeIf { m -> m.isNotBlank() } ?: "申诉提交失败，请重试",
                        appealFeedbackIsError = true,
                    )
                }
            }
        }
    }

    // ---------------- 4) 奖励申报记录 & 在线申报 ----------------

    fun selectRewardSubTab(sub: EktaRewardSubTab) {
        if (_state.value.rewardSubTab == sub) return
        _state.update { it.copy(rewardSubTab = sub) }
        if (sub == EktaRewardSubTab.MY_RECORDS) {
            if (!_state.value.rewardsLoaded && !_state.value.rewardsLoading) loadRewards(page = 1, append = false)
        } else {
            if (!_state.value.projectsLoaded && !_state.value.projectsLoading) loadDeclarableProjects(page = 1, append = false)
        }
    }

    fun selectRewardStatus(status: String) {
        if (_state.value.rewardStatusFilter == status) return
        _state.update { it.copy(rewardStatusFilter = status) }
        loadRewards(page = 1, append = false)
    }

    fun loadMoreRewards() {
        val snap = _state.value
        if (snap.rewardsLoading || snap.rewardsLoadingMore) return
        if (snap.rewards.size >= snap.rewardTotal) return
        loadRewards(page = snap.rewardPage + 1, append = true)
    }

    private fun loadRewards(page: Int, append: Boolean) {
        if (!_state.value.loggedIn) return
        rewardsJob?.cancel()
        rewardsJob = viewModelScope.launch {
            val status = _state.value.rewardStatusFilter
            _state.update {
                if (append) it.copy(rewardsLoadingMore = true, rewardsError = null)
                else it.copy(rewardsLoading = true, rewardsLoadingMore = false, rewardsError = null)
            }
            try {
                val res = withValidToken { token ->
                    api.fetchRewardRecords(token = token, status = status, pageNum = page)
                }
                _state.update { cur ->
                    val merged = if (append) {
                        val seen = cur.rewards.mapTo(HashSet()) { it.id }
                        cur.rewards + res.list.filter { seen.add(it.id) }
                    } else res.list
                    cur.copy(
                        rewards = merged,
                        rewardTotal = res.total,
                        rewardPage = res.pageNum,
                        rewardsLoading = false,
                        rewardsLoadingMore = false,
                        rewardsLoaded = true,
                        rewardsError = null,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: EktaTokenExpiredException) {
                handleExpired(e.message)
            } catch (e: Throwable) {
                _state.update {
                    it.copy(
                        rewardsLoading = false,
                        rewardsLoadingMore = false,
                        rewardsLoaded = true,
                        rewardsError = e.message?.takeIf { m -> m.isNotBlank() } ?: "奖励申报记录加载失败，请重试",
                    )
                }
            }
        }
    }

    fun setProjectSearch(keyword: String) {
        _state.update { it.copy(projectSearch = keyword) }
    }

    fun searchDeclarableProjects() {
        loadDeclarableProjects(page = 1, append = false)
    }

    fun selectProjectClassify(classifyId: Int) {
        if (_state.value.projectClassifyId == classifyId) return
        _state.update { it.copy(projectClassifyId = classifyId) }
        loadDeclarableProjects(page = 1, append = false)
    }

    fun loadMoreDeclarableProjects() {
        val snap = _state.value
        if (snap.projectsLoading || snap.projectsLoadingMore) return
        if (snap.projects.size >= snap.projectTotal) return
        loadDeclarableProjects(page = snap.projectPage + 1, append = true)
    }

    private fun loadDeclarableProjects(page: Int, append: Boolean) {
        if (!_state.value.loggedIn) return
        projectsJob?.cancel()
        projectsJob = viewModelScope.launch {
            val snap = _state.value
            _state.update {
                if (append) it.copy(projectsLoadingMore = true, projectsError = null)
                else it.copy(projectsLoading = true, projectsLoadingMore = false, projectsError = null)
            }
            try {
                val res = withValidToken { token ->
                    api.fetchDeclarableProjects(
                        token = token,
                        pageNum = page,
                        search = snap.projectSearch,
                        classifyId = snap.projectClassifyId,
                    )
                }
                _state.update { cur ->
                    val merged = if (append) {
                        val seen = cur.projects.mapTo(HashSet()) { it.id }
                        cur.projects + res.list.filter { seen.add(it.id) }
                    } else res.list
                    cur.copy(
                        projects = merged,
                        projectTotal = res.total,
                        projectPage = res.pageNum,
                        projectsLoading = false,
                        projectsLoadingMore = false,
                        projectsLoaded = true,
                        projectsError = null,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: EktaTokenExpiredException) {
                handleExpired(e.message)
            } catch (e: Throwable) {
                _state.update {
                    it.copy(
                        projectsLoading = false,
                        projectsLoadingMore = false,
                        projectsLoaded = true,
                        projectsError = e.message?.takeIf { m -> m.isNotBlank() } ?: "可申报项目加载失败",
                    )
                }
            }
        }
    }

    fun openApplySheet(project: EktaDeclarableProject) {
        val today = LocalDate.now().toString()
        _state.update {
            it.copy(
                applyProjectTarget = project,
                applyProjectDetail = null,
                applyDetailLoading = true,
                applyDetailError = null,
                applySelectedOptionId = 0L,
                applyStartDate = today,
                applyEndDate = today,
                applyReport = "",
                applyProofs = emptyList(),
                applyUploading = false,
                applySubmitting = false,
                applyError = null,
            )
        }
        viewModelScope.launch {
            try {
                val (detail, termStart) = withValidToken { token ->
                    coroutineScope {
                        val d = async { api.fetchProjectDetail(token, project.id) }
                        val t = async { runCatching { api.fetchTermStartDate(token) }.getOrDefault("") }
                        d.await() to t.await()
                    }
                }
                val firstSelectable = detail.options.firstOrNull { !it.exhausted }?.id ?: 0L
                _state.update { cur ->
                    if (cur.applyProjectTarget?.id != project.id) cur
                    else cur.copy(
                        applyProjectDetail = detail,
                        applyTermStartDate = normalizeDatePrefix(termStart),
                        applySelectedOptionId = firstSelectable,
                        applyDetailLoading = false,
                        applyDetailError = null,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: EktaTokenExpiredException) {
                handleExpired(e.message)
            } catch (e: Throwable) {
                _state.update { cur ->
                    if (cur.applyProjectTarget?.id != project.id) cur
                    else cur.copy(
                        applyDetailLoading = false,
                        applyDetailError = e.message?.takeIf { m -> m.isNotBlank() } ?: "项目奖项加载失败",
                    )
                }
            }
        }
    }

    fun dismissApplySheet() {
        if (_state.value.applySubmitting || _state.value.applyUploading) return
        _state.update { it.copy(applyProjectTarget = null, applyProjectDetail = null, applyError = null) }
    }

    fun selectApplyOption(optionId: Long) {
        _state.update { it.copy(applySelectedOptionId = optionId, applyError = null) }
    }

    fun setApplyStartDate(date: String) {
        _state.update { it.copy(applyStartDate = date, applyError = null) }
    }

    fun setApplyEndDate(date: String) {
        _state.update { it.copy(applyEndDate = date, applyError = null) }
    }

    fun setApplyReport(text: String) {
        _state.update { it.copy(applyReport = text, applyError = null) }
    }

    fun removeApplyProof(url: String) {
        _state.update { cur -> cur.copy(applyProofs = cur.applyProofs.filterNot { it.url == url }) }
    }

    fun uploadApplyProofUri(uri: Uri) {
        if (_state.value.applyUploading || _state.value.applySubmitting) return
        viewModelScope.launch {
            _state.update { it.copy(applyUploading = true, applyError = null) }
            try {
                val (name, mime, bytes) = withContext(Dispatchers.IO) { readAndPrepareUpload(uri) }
                val uploaded = withValidToken { token ->
                    api.uploadProofFile(token = token, fileName = name, mimeType = mime, bytes = bytes)
                }
                _state.update { cur ->
                    cur.copy(
                        applyUploading = false,
                        applyProofs = cur.applyProofs + uploaded,
                        applyError = null,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: EktaTokenExpiredException) {
                handleExpired(e.message)
            } catch (e: Throwable) {
                _state.update {
                    it.copy(
                        applyUploading = false,
                        applyError = e.message?.takeIf { m -> m.isNotBlank() } ?: "证明材料上传失败，请重试",
                    )
                }
            }
        }
    }

    fun submitRewardApplication() {
        val snap = _state.value
        val target = snap.applyProjectTarget ?: return
        if (snap.applySubmitting || snap.applyUploading) return
        if (snap.applySelectedOptionId <= 0L) {
            _state.update { it.copy(applyError = "请选择奖项等级") }
            return
        }
        val startDate = parseIsoDate(snap.applyStartDate)
        val endDate = parseIsoDate(snap.applyEndDate)
        if (startDate == null || endDate == null) {
            _state.update { it.copy(applyError = "日期格式需为 YYYY-MM-DD") }
            return
        }
        val termMin = parseIsoDate(snap.applyTermStartDate)
        if (termMin != null && startDate.isBefore(termMin)) {
            _state.update { it.copy(applyError = "项目开始日期不能早于本学期开始日期（$termMin）") }
            return
        }
        if (endDate.isBefore(startDate)) {
            _state.update { it.copy(applyError = "结束日期不能早于开始日期") }
            return
        }
        if (snap.applyProofs.isEmpty()) {
            _state.update { it.copy(applyError = "请至少上传 1 份证明材料（图片或 PDF/文档）") }
            return
        }
        val zone = ZoneId.systemDefault()
        val startMs = startDate.atStartOfDay(zone).toInstant().toEpochMilli()
        val endMs = endDate.atStartOfDay(zone).toInstant().toEpochMilli()

        viewModelScope.launch {
            _state.update { it.copy(applySubmitting = true, applyError = null) }
            try {
                withValidToken { token ->
                    api.submitRewardApply(
                        token = token,
                        projectId = target.id,
                        optionId = snap.applySelectedOptionId,
                        startTimeMs = startMs,
                        endTimeMs = endMs,
                        report = snap.applyReport,
                        proofs = snap.applyProofs,
                    )
                }
                _state.update {
                    it.copy(
                        applyProjectTarget = null,
                        applyProjectDetail = null,
                        applySubmitting = false,
                        applyError = null,
                        rewardSubTab = EktaRewardSubTab.MY_RECORDS,
                        rewardStatusFilter = "0,1,2,3",
                        globalBannerMessage = "奖励申报已提交服务端，正在刷新申报记录",
                        globalBannerIsError = false,
                    )
                }
                loadRewards(page = 1, append = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: EktaTokenExpiredException) {
                handleExpired(e.message)
            } catch (e: Throwable) {
                _state.update {
                    it.copy(
                        applySubmitting = false,
                        applyError = e.message?.takeIf { m -> m.isNotBlank() } ?: "奖励申报提交失败，请重试",
                    )
                }
            }
        }
    }

    private fun readAndPrepareUpload(uri: Uri): Triple<String, String, ByteArray> {
        val resolver = appContext.contentResolver
        val mime = resolver.getType(uri).orEmpty().ifBlank { "image/jpeg" }
        var name = "proof_${System.currentTimeMillis()}"
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) cursor.getString(idx)?.takeIf { it.isNotBlank() }?.let { name = it }
            }
        }
        val raw = resolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IllegalStateException("无法读取所选文件")
        if (mime.startsWith("image/") && raw.size > 1_800_000) {
            val bmp = BitmapFactory.decodeByteArray(raw, 0, raw.size)
            if (bmp != null) {
                try {
                    val out = ByteArrayOutputStream()
                    var quality = 82
                    do {
                        out.reset()
                        bmp.compress(Bitmap.CompressFormat.JPEG, quality, out)
                        quality -= 12
                    } while (out.size() > 1_800_000 && quality >= 30)
                    val jpgName = if (name.contains('.')) name.substringBeforeLast('.') + ".jpg" else "$name.jpg"
                    return Triple(jpgName, "image/jpeg", out.toByteArray())
                } finally {
                    bmp.recycle()
                }
            }
        }
        return Triple(name, mime, raw)
    }

    // ---------------- Token 自动续期 ----------------

    private suspend fun <T> withValidToken(block: suspend (String) -> T): T {
        val currentToken = withContext(Dispatchers.IO) { store.token() }
        if (currentToken.isBlank()) {
            val refreshed = trySilentRelogin(expiredToken = "")
            return block(refreshed)
        }
        return try {
            block(currentToken)
        } catch (_: EktaTokenExpiredException) {
            val refreshed = trySilentRelogin(expiredToken = currentToken)
            block(refreshed)
        }
    }

    private suspend fun trySilentRelogin(expiredToken: String): String = reloginMutex.withLock {
        val latest = withContext(Dispatchers.IO) { store.token() }
        if (latest.isNotBlank() && latest != expiredToken) return@withLock latest
        val account = withContext(Dispatchers.IO) { store.account() }
        val password = withContext(Dispatchers.IO) { store.password() }
        if (account.isBlank() || password.isNullOrBlank()) {
            throw EktaTokenExpiredException("第二课堂登录已过期，请重新登录")
        }
        val freshToken = api.login(account = account, password = password)
        withContext(Dispatchers.IO) { store.updateToken(freshToken) }
        freshToken
    }

    private fun handleExpired(message: String?) {
        registrationsJob?.cancel()
        viewModelScope.launch {
            withContext(Dispatchers.IO) { store.updateToken("") }
            _state.update { cur ->
                EktaUiState(
                    hydrated = true,
                    loggedIn = false,
                    loginAccount = cur.account,
                    loginError = message?.takeIf { it.isNotBlank() } ?: "第二课堂登录已过期，请重新登录",
                    selectedTab = cur.selectedTab,
                )
            }
        }
    }

    private fun normalizeDatePrefix(raw: String): String {
        val clean = raw.trim().replace("/", "-")
        return if (clean.length >= 10) clean.substring(0, 10) else ""
    }

    private fun parseIsoDate(raw: String): LocalDate? = runCatching {
        LocalDate.parse(raw.trim(), DateTimeFormatter.ISO_LOCAL_DATE)
    }.getOrNull()

    fun upcomingReminderCount(): Int {
        val now = System.currentTimeMillis()
        return EktaReminderPlanner.buildTriggers(_state.value.myActivities, _state.value.ignoredReminderIds)
            .count { it.triggerAt > now }
    }
}
