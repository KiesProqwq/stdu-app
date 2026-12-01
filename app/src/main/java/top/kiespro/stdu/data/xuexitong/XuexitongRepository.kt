package top.kiespro.stdu.data.xuexitong

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException

sealed interface XuexitongRefresh {
    data class Success(
        val notices: List<XuexitongNotice>,
        val unreadCount: Int,
        val newUnread: List<XuexitongNotice>,
        /** 本次是首次抓取，只建立基线，不推系统通知。 */
        val firstBaseline: Boolean,
    ) : XuexitongRefresh

    data class NeedLogin(val message: String) : XuexitongRefresh
    data class Failure(val message: String) : XuexitongRefresh
    data object NotConfigured : XuexitongRefresh
}

sealed interface HomeworkRefresh {
    data class Success(
        val courses: List<XuexitongCourse>,
        val homeworks: List<XuexitongHomeworkItem>,
        val failures: List<String>,
    ) : HomeworkRefresh

    data class NeedLogin(val message: String) : HomeworkRefresh
    data class Failure(val message: String) : HomeworkRefresh
    data object NotConfigured : HomeworkRefresh
}

/**
 * 学习通通知仓库：登录态、通知拉取、本地已读与「新通知」判定。
 *
 * 已读状态只在本机维护：通知列表接口没有稳定的已读回写协议，直接改服务端状态
 * 反而可能影响官方 App。因此「全部已读」是本地覆盖，下一次抓取仍以服务端未读
 * 为准，但已被本地标记的通知不会再计入未读。
 */
class XuexitongRepository(context: Context) {

    private val store = XuexitongStore(context)
    private val cookieJar = XuexitongCookieJar(store.cookies()) { store.saveCookies(it) }
    private val api = XuexitongApi(cookieJar = cookieJar)
    private val mutex = Mutex()

    fun phone(): String = store.phone()

    fun isWebLogin(): Boolean = store.isWebLogin()

    fun hasSession(): Boolean =
        (store.phone().isNotBlank() && store.cookies().isNotBlank()) ||
            (store.isWebLogin() && cookieJar.hasAnyCookies())

    fun sessionExpired(): Boolean = store.sessionExpired()

    fun notices(): List<XuexitongNotice> = store.notices()

    fun courses(): List<XuexitongCourse> = store.courses()

    fun homeworks(): List<XuexitongHomeworkItem> = store.homeworks()

    fun homeworkFailures(): List<String> = store.homeworkFailures()

    fun lastHomeworkFetchAt(): Long = store.lastHomeworkFetchAt()

    fun allCookies(): List<Cookie> = cookieJar.allCookies()

    fun cookieHeaderFor(url: String): String =
        url.toHttpUrlOrNull()?.let { cookieJar.cookieHeaderFor(it) }.orEmpty()

    suspend fun fetchRawHtml(url: String): String = withContext(Dispatchers.IO) {
        api.fetchRawHtml(url)
    }

    fun localReadIds(): Set<String> = store.localReadIds()

    fun unreadCount(): Int {
        val read = store.localReadIds()
        val archived = store.archivedIds()
        return store.notices().count { it.serverUnread && it.id !in read && it.id !in archived }
    }

    fun lastFetchAt(): Long = store.lastFetchAt()

    fun notifyEnabled(): Boolean = store.notifyEnabled()

    fun setNotifyEnabled(value: Boolean) = store.setNotifyEnabled(value)

    fun markRead(id: String) {
        store.markLocallyRead(listOf(id))
    }

    fun markAllRead() {
        store.markLocallyRead(store.notices().map { it.id })
    }

    // ---------------------------------------------------------------- 归档 / 已完成

    fun archivedIds(): Set<String> = store.archivedIds()

    /** 归档一条通知：同时视为已读，否则未读角标会一直挂着一条看不见的通知。 */
    fun archive(id: String) {
        store.setArchived(store.archivedIds() + id)
        store.markLocallyRead(listOf(id))
    }

    fun unarchive(id: String) {
        store.setArchived(store.archivedIds() - id)
    }

    /** 归档「全部已读」：把当前所有未读一次性收进归档，列表立刻清爽。 */
    fun archiveAllRead() {
        val read = store.localReadIds()
        val targets = store.notices()
            .filter { !it.serverUnread || it.id in read }
            .map { it.id }
        if (targets.isEmpty()) return
        store.setArchived(store.archivedIds() + targets)
    }

    fun doneTaskKeys(): Set<String> = store.doneTaskKeys()

    fun setTaskDone(key: String, done: Boolean) {
        val keys = store.doneTaskKeys().toMutableSet()
        if (done) keys += key else keys -= key
        store.setDoneTaskKeys(keys)
    }

    suspend fun login(account: String, password: String): Result<Unit> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                val name = account.trim()
                if (name.isBlank() || password.isBlank()) {
                    throw IOException("请输入学习通账号和密码")
                }
                val switching = store.phone().isNotBlank() && store.phone() != name
                val previousCookies = cookieJar.dump()
                if (switching) cookieJar.clear()
                val result = api.login(name, password)
                if (!result.ok) {
                    // 换号失败时恢复旧账号的登录态，避免把原有会话一并清掉。
                    if (switching) {
                        cookieJar.load(previousCookies)
                        store.saveCookies(previousCookies)
                    }
                    throw IOException(result.message)
                }
                store.saveLogin(name, password, cookieJar.dump())
                store.setSessionExpired(false)
            }
        }
    }

    /**
     * 网页/扫码登录验收：把 WebView 分域采回来的 Cookie 装入临时罐，
     * 真实请求一次课程列表（或通知列表兜底）确认会话已生效后再落盘。
     */
    suspend fun loginWithWebCookies(perHostRaw: Map<String, String>): Result<Int> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                val tempJar = XuexitongCookieJar()
                tempJar.importWebCookies(perHostRaw)
                if (!tempJar.hasAnyCookies()) {
                    throw IOException("未获取到学习通 Cookie，请先在页面中完成登录")
                }
                val tempApi = XuexitongApi(cookieJar = tempJar)
                val courses = try {
                    tempApi.fetchCourses()
                } catch (_: XuexitongSessionExpired) {
                    throw IOException("还没登录成功：请先完成扫码或短信登录，看到学习通首页后再点击按钮")
                }
                if (courses.isEmpty()) {
                    // 课程为空时（如刚入学或已结课），再试一次通知接口验证登录态是否有效。
                    try {
                        tempApi.fetchNotices(maxPages = 1)
                    } catch (_: XuexitongSessionExpired) {
                        throw IOException("还没登录成功：请先在上方完成登录后再同步")
                    }
                }
                cookieJar.load(tempJar.dump())
                store.saveWebLogin(cookieJar.dump())
                if (courses.isNotEmpty()) {
                    store.saveCourses(courses)
                }
                courses.size
            }
        }
    }

    /** 并发抓取「我的课程」及全部课程作业列表，供待办聚合与课程作业页使用。 */
    suspend fun refreshHomework(): HomeworkRefresh = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (!hasSession()) return@withLock HomeworkRefresh.NotConfigured
            try {
                val fetched = fetchHomeworkWithRelogin()
                store.saveCourses(fetched.courses)
                store.saveHomeworks(fetched.items)
                store.saveHomeworkFailures(fetched.failures)
                store.setLastHomeworkFetchAt(System.currentTimeMillis())
                store.setSessionExpired(false)
                HomeworkRefresh.Success(
                    courses = fetched.courses,
                    homeworks = fetched.items,
                    failures = fetched.failures,
                )
            } catch (e: XuexitongSessionExpired) {
                store.setSessionExpired(true)
                HomeworkRefresh.NeedLogin(e.message ?: "学习通登录已失效，请重新登录")
            } catch (e: Exception) {
                HomeworkRefresh.Failure(e.message ?: "课程作业抓取失败")
            }
        }
    }

    private suspend fun fetchHomeworkWithRelogin(): HomeworkFetchResult {
        return try {
            api.fetchAllHomework()
        } catch (first: XuexitongSessionExpired) {
            val phone = store.phone()
            val password = store.password() ?: throw first
            val result = api.login(phone, password)
            if (!result.ok) throw XuexitongSessionExpired("学习通登录已失效，请重新登录")
            store.saveCookies(cookieJar.dump())
            api.fetchAllHomework()
        }
    }

    suspend fun refresh(): XuexitongRefresh = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (!hasSession()) return@withLock XuexitongRefresh.NotConfigured
            try {
                val first = !store.baselineDone()
                // 首次多取一页建立较完整的历史；日常轮询只取第一页，降低风控与流量。
                val fetched = fetchWithRelogin(if (first) 2 else 1)
                val old = store.notices()
                val read = store.localReadIds()
                val merged = mergeNotices(fetched, old, read, first)
                store.saveNotices(merged.notices)
                store.setLastFetchAt(System.currentTimeMillis())
                if (fetched.isNotEmpty()) store.setBaselineDone()
                store.setSessionExpired(false)
                XuexitongRefresh.Success(
                    notices = merged.notices,
                    unreadCount = merged.unreadCount,
                    newUnread = merged.newUnread,
                    firstBaseline = first,
                )
            } catch (e: XuexitongSessionExpired) {
                store.setSessionExpired(true)
                XuexitongRefresh.NeedLogin(e.message ?: "学习通登录已失效，请重新登录")
            } catch (e: Exception) {
                XuexitongRefresh.Failure(e.message ?: "学习通通知抓取失败")
            }
        }
    }

    private fun fetchWithRelogin(pages: Int): List<XuexitongNotice> {
        return try {
            api.fetchNotices(maxPages = pages)
        } catch (first: XuexitongSessionExpired) {
            val phone = store.phone()
            val password = store.password() ?: throw first
            val result = api.login(phone, password)
            if (!result.ok) throw XuexitongSessionExpired("学习通登录已失效，请重新登录")
            store.saveCookies(cookieJar.dump())
            api.fetchNotices(maxPages = pages)
        }
    }

    suspend fun logout() = withContext(Dispatchers.IO) {
        mutex.withLock {
            cookieJar.clear()
            store.clear()
        }
    }
}
