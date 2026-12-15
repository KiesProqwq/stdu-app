package top.kiespro.stdu.ui.xuexitong

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import top.kiespro.stdu.TimetableApp
import top.kiespro.stdu.data.xuexitong.*

data class XuexitongUiState(
    val initialized: Boolean = false,
    val phone: String = "",
    val webLogin: Boolean = false,
    val loggedIn: Boolean = false,
    val sessionExpired: Boolean = false,
    val busy: Boolean = false,
    val homeworkBusy: Boolean = false,
    val message: String? = null,
    val error: Boolean = false,
    val notices: List<XuexitongNotice> = emptyList(),
    /** 学习通「我的课程」进行中列表。 */
    val courses: List<XuexitongCourse> = emptyList(),
    /** 并发抓取的全部课程作业清单。 */
    val homeworks: List<XuexitongHomeworkItem> = emptyList(),
    /** 单门课作业抓取失败说明（不阻断整体展示）。 */
    val homeworkFailures: List<String> = emptyList(),
    /** 由通知 + 课程作业聚合出的统一待办。 */
    val tasks: List<TaskItem> = emptyList(),
    /** 从课程公告里抽出的课表异动。 */
    val changes: List<ScheduleChange> = emptyList(),
    val locallyReadIds: Set<String> = emptySet(),
    /** 已归档的通知：默认不出现在列表里，可在「归档」筛选里还原。 */
    val archivedIds: Set<String> = emptySet(),
    /** 已手动标记完成的待办（合并后的 key）。 */
    val doneTaskKeys: Set<String> = emptySet(),
    val unreadCount: Int = 0,
    val lastFetchAt: Long = 0L,
    val lastHomeworkFetchAt: Long = 0L,
    val notifyEnabled: Boolean = true,
    val loginAccount: String = "",
    val loginPassword: String = "",
) {
    /** 首页卡正面要显示的「最近一件要交的事」；长期考试、已截止、已提交或已手动完成的都不算。 */
    val nextTask: TaskItem?
        get() = tasks.firstOrNull {
            !it.longWindow && it.key !in doneTaskKeys &&
                it.homeworkStatus?.isCompleted != true &&
                it.homeworkStatus != HomeworkStatus.EXPIRED &&
                (it.status == TaskStatus.URGENT || it.status == TaskStatus.OPEN)
        }
}

/** 学习通账户与通知的共享状态（首页卡片、通知抽屉、设置页、初次设置共用）。 */
class XuexitongViewModel(application: Application) : AndroidViewModel(application) {

    private val repository get() = (getApplication<Application>() as TimetableApp).container.xuexitong
    private val _state = MutableStateFlow(XuexitongUiState())
    val state = _state.asStateFlow()

    private var lastAutoRefreshAt = 0L

    private val hydrateJob: Job = viewModelScope.launch {
        val loaded = withContext(Dispatchers.IO) { snapshot() }
        _state.update { old ->
            loaded.copy(
                busy = old.busy,
                homeworkBusy = old.homeworkBusy,
                loginAccount = old.loginAccount.ifBlank { loaded.loginAccount },
                loginPassword = old.loginPassword,
            )
        }
        if (loaded.loggedIn && loaded.notifyEnabled) {
            XuexitongNoticeScheduler.ensure(application)
        }
    }

    private fun snapshot(message: String? = null, error: Boolean = false): XuexitongUiState {
        val read = repository.localReadIds()
        val notices = repository.notices()
        val courses = repository.courses()
        val homeworks = repository.homeworks()
        val noticeTasks = NoticeExtract.buildTasks(notices)
        return XuexitongUiState(
            initialized = true,
            phone = repository.phone(),
            webLogin = repository.isWebLogin(),
            loggedIn = repository.hasSession(),
            sessionExpired = repository.sessionExpired(),
            notices = notices,
            courses = courses,
            homeworks = homeworks,
            homeworkFailures = repository.homeworkFailures(),
            tasks = NoticeExtract.mergeCourseHomeworks(noticeTasks, homeworks),
            changes = NoticeExtract.buildChanges(notices),
            locallyReadIds = read,
            archivedIds = repository.archivedIds(),
            doneTaskKeys = repository.doneTaskKeys(),
            unreadCount = repository.unreadCount(),
            lastFetchAt = repository.lastFetchAt(),
            lastHomeworkFetchAt = repository.lastHomeworkFetchAt(),
            notifyEnabled = repository.notifyEnabled(),
            loginAccount = repository.phone(),
            message = message,
            error = error,
        )
    }

    private suspend fun syncState(message: String? = null, error: Boolean = false) {
        val snap = withContext(Dispatchers.IO) { snapshot(message, error) }
        _state.update { old ->
            snap.copy(
                busy = old.busy,
                homeworkBusy = old.homeworkBusy,
                loginAccount = old.loginAccount,
                loginPassword = old.loginPassword,
            )
        }
    }

    fun account(value: String) {
        _state.update { it.copy(loginAccount = value.trim(), message = null, error = false) }
    }

    fun password(value: String) {
        _state.update { it.copy(loginPassword = value, message = null, error = false) }
    }

    fun clearMessage() {
        _state.update { it.copy(message = null, error = false) }
    }

    /** 进入首页时调用：缓存够新就不打网络，避免每次启动都登录/抓取。 */
    fun enter() {
        viewModelScope.launch {
            hydrateJob.join()
            val hasSession = withContext(Dispatchers.IO) { repository.hasSession() }
            if (!hasSession || _state.value.busy) return@launch
            // 后台 Worker 可能已经抓取过；先回读本地缓存，再决定是否需要联网。
            syncState()
            val now = System.currentTimeMillis()
            val lastFetch = withContext(Dispatchers.IO) { repository.lastFetchAt() }
            val stale = now - lastFetch > 10 * 60_000L
            if (stale && now - lastAutoRefreshAt > 60_000L) {
                lastAutoRefreshAt = now
                refresh(silent = true)
            }
        }
    }

    fun login() {
        val current = _state.value
        if (current.busy) return
        if (current.loginAccount.isBlank() || current.loginPassword.isBlank()) {
            _state.update { it.copy(message = "请输入学习通账号和密码", error = true) }
            return
        }
        _state.update { it.copy(busy = true, message = null, error = false) }
        viewModelScope.launch {
            try {
                repository.login(current.loginAccount, current.loginPassword).getOrThrow()
                XuexitongNoticeScheduler.ensure(getApplication())
                val result = repository.refresh()
                val message = when (result) {
                    is XuexitongRefresh.Success -> "学习通已连接"
                    is XuexitongRefresh.NeedLogin -> result.message
                    is XuexitongRefresh.Failure -> "已连接，通知暂未取到：${result.message}"
                    XuexitongRefresh.NotConfigured -> "学习通已连接"
                }
                syncState(message = message, error = result is XuexitongRefresh.NeedLogin)
                if (result !is XuexitongRefresh.NeedLogin) {
                    refreshHomework(silent = true)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(message = e.message ?: "学习通登录失败，请重试", error = true) }
            } finally {
                _state.update { it.copy(busy = false, loginPassword = "") }
            }
        }
    }

    /** 双通道登录 · 网页/扫码/短信通道：验收 WebView 采回的分域 Cookie，并触发通知与课程作业抓取。 */
    suspend fun loginWithWebCookies(perHostRaw: Map<String, String>): Result<Int> {
        val verified = repository.loginWithWebCookies(perHostRaw)
        verified.onSuccess { courseCount ->
            XuexitongNoticeScheduler.ensure(getApplication())
            val tip = if (courseCount > 0) "学习通已通过网页登录（已识别 $courseCount 门课程）" else "学习通已通过网页登录"
            syncState(message = tip, error = false)
            refresh(silent = true)
            refreshHomework(silent = true)
        }
        return verified
    }

    fun refresh(silent: Boolean = false) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = !silent, message = if (silent) it.message else null, error = false) }
        viewModelScope.launch {
            try {
                when (val result = repository.refresh()) {
                    is XuexitongRefresh.Success -> {
                        if (!result.firstBaseline && result.newUnread.isNotEmpty()) {
                            XuexitongNotifier.notifyNew(getApplication(), result.newUnread)
                        }
                        syncState(if (silent) null else "已刷新")
                    }
                    is XuexitongRefresh.NeedLogin -> syncState(result.message, error = true)
                    is XuexitongRefresh.Failure -> syncState(result.message, error = true)
                    XuexitongRefresh.NotConfigured -> syncState("请先登录学习通", error = true)
                }
                val now = System.currentTimeMillis()
                val homeworkStale = repository.lastHomeworkFetchAt() == 0L ||
                    now - repository.lastHomeworkFetchAt() > 15 * 60_000L
                if (!silent || homeworkStale) {
                    refreshHomework(silent = true)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                syncState(e.message ?: "学习通通知抓取失败", error = true)
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    /** 并发抓取「我的课程」与全部课程作业清单，同步聚合到待办。 */
    fun refreshHomework(silent: Boolean = false) {
        if (_state.value.homeworkBusy || !repository.hasSession()) return
        _state.update { it.copy(homeworkBusy = true) }
        viewModelScope.launch {
            try {
                when (val result = repository.refreshHomework()) {
                    is HomeworkRefresh.Success -> {
                        val tip = if (silent) null else "已同步 ${result.courses.size} 门课程 · ${result.homeworks.size} 项作业"
                        syncState(message = tip, error = false)
                    }
                    is HomeworkRefresh.NeedLogin -> {
                        if (!silent) syncState(result.message, error = true) else syncState()
                    }
                    is HomeworkRefresh.Failure -> {
                        if (!silent) syncState(result.message, error = true) else syncState()
                    }
                    HomeworkRefresh.NotConfigured -> Unit
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!silent) syncState(e.message ?: "课程作业抓取失败", error = true)
            } finally {
                _state.update { it.copy(homeworkBusy = false) }
            }
        }
    }

    fun cookiesForWebView(): List<Cookie> = repository.allCookies()

    fun cookieHeaderFor(url: String): String = repository.cookieHeaderFor(url)

    suspend fun fetchRawHtml(url: String): String = repository.fetchRawHtml(url)

    fun markRead(id: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { repository.markRead(id) }
            syncState()
        }
    }

    fun markAllRead() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { repository.markAllRead() }
            syncState("已全部标记为已读")
        }
    }

    fun archive(id: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { repository.archive(id) }
            syncState()
        }
    }

    fun unarchive(id: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { repository.unarchive(id) }
            syncState()
        }
    }

    /**
     * 「归档已读」：把已经读过的一批一次性收起来，留下真正待看的。
     * 这是用户最常用的那个动作——已读的留着只会把新通知顶下去。
     */
    fun archiveRead() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { repository.archiveAllRead() }
            syncState()
        }
    }

    fun setTaskDone(key: String, done: Boolean) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { repository.setTaskDone(key, done) }
            syncState()
        }
    }

    fun setNotifyEnabled(value: Boolean) {
        viewModelScope.launch {
            val hasSession = withContext(Dispatchers.IO) {
                repository.setNotifyEnabled(value)
                repository.hasSession()
            }
            if (value && hasSession) {
                XuexitongNoticeScheduler.ensure(getApplication())
            } else {
                XuexitongNoticeScheduler.cancel(getApplication())
            }
            syncState()
        }
    }

    fun notifyPermissionDenied() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { repository.setNotifyEnabled(false) }
            XuexitongNoticeScheduler.cancel(getApplication())
            syncState("未授予通知权限，已关闭后台提醒；可在系统设置中开启", error = true)
        }
    }

    fun logout() {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, message = null, error = false) }
        viewModelScope.launch {
            try {
                repository.logout()
                XuexitongWebCookies.clearWebViewCookies()
                XuexitongNoticeScheduler.cancel(getApplication())
                _state.update {
                    it.copy(
                        busy = false,
                        homeworkBusy = false,
                        phone = "",
                        webLogin = false,
                        loggedIn = false,
                        sessionExpired = false,
                        notices = emptyList(),
                        courses = emptyList(),
                        homeworks = emptyList(),
                        homeworkFailures = emptyList(),
                        tasks = emptyList(),
                        changes = emptyList(),
                        locallyReadIds = emptySet(),
                        archivedIds = emptySet(),
                        doneTaskKeys = emptySet(),
                        unreadCount = 0,
                        lastFetchAt = 0L,
                        lastHomeworkFetchAt = 0L,
                        loginAccount = "",
                        loginPassword = "",
                        notifyEnabled = repository.notifyEnabled(),
                        message = "已退出学习通账户",
                        error = false,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(busy = false, message = e.message ?: "退出失败", error = true) }
            }
        }
    }
}
