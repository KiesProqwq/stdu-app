package top.kiespro.stdu.data.xuexitong

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeout
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

data class XuexitongLoginResult(
    val ok: Boolean,
    val message: String,
    val redirectUrl: String = "",
)

class XuexitongSessionExpired(message: String = "学习通登录已失效，请重新登录") : IOException(message)

/**
 * 学习通（超星）只读接口：
 * 1. 手机号/账号 + 密码登录（`passport2.chaoxing.com/fanyalogin`）；
 * 2. 通知中心列表（`notice.chaoxing.com/pc/notice/getNoticeList`）；
 * 3. 我的课程列表（`mooc1.chaoxing.com/mooc-ans/visit/courselistdata`）；
 * 4. 课程隐藏域与作业列表（`mooc1.chaoxing.com/mooc2/work/list`）。
 */
class XuexitongApi(
    private val passportBase: String = "https://passport2.chaoxing.com",
    private val noticeBase: String = "https://notice.chaoxing.com",
    private val cookieJar: XuexitongCookieJar,
    client: OkHttpClient? = null,
    private val moocBase: String = "https://mooc1.chaoxing.com",
) {

    private val http: OkHttpClient = (client ?: OkHttpClient())
        .newBuilder()
        .cookieJar(cookieJar)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    /** 手动跟踪 3xx 重定向，方便识别跳转登录页以及跨跳补全会话 Cookie。 */
    private val noRedirectHttp: OkHttpClient = http.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    fun login(account: String, password: String): XuexitongLoginResult {
        val form = FormBody.Builder()
            .add("fid", "-1")
            .add("uname", XuexitongCrypto.encrypt(account))
            .add("password", XuexitongCrypto.encrypt(password))
            .add("refer", "https%3A%2F%2Fi.chaoxing.com")
            .add("t", "true")
            .add("forbidotherlogin", "0")
            .add("validate", "")
            .add("doubleFactorLogin", "0")
            .add("independentId", "0")
            .build()
        val request = Request.Builder()
            .url(passportBase.trimEnd('/') + "/fanyalogin")
            .header("User-Agent", USER_AGENT)
            .post(form)
            .build()
        http.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                return XuexitongLoginResult(false, "登录服务暂时不可用（${response.code}）")
            }
            val json = runCatching { JSONObject(body) }.getOrNull()
                ?: return XuexitongLoginResult(
                    false,
                    if (body.trimStart().startsWith("<")) "学习通触发了安全验证，请稍后重试或先在官方 App 登录一次"
                    else "登录响应异常，请检查网络",
                )
            val ok = json.optBoolean("status", false)
            val message = json.optString("msg2").ifBlank {
                if (ok) "登录成功" else "账号或密码错误"
            }
            val rawRedirect = json.optString("url").trim()
            val redirectUrl = safeDecodeUrl(rawRedirect)
            if (ok && redirectUrl.startsWith("http", ignoreCase = true)) {
                // 跟一次登录落地地址，把 i.chaoxing.com / mooc1 所需的会话 Cookie 补全。
                runCatching { getFollowing(redirectUrl, maxHops = 3) }
            }
            return XuexitongLoginResult(ok, message, redirectUrl)
        }
    }

    /**
     * 拉取「我的课程」列表。
     *
     * 先打 `POST /mooc-ans/visit/courselistdata (courseType=1)` 拿进行中课程；
     * 若为空，再兜底请求老接口 `GET /mooc-ans/visit/stuendcourselist`。
     */
    fun fetchCourses(): List<XuexitongCourse> {
        val form = FormBody.Builder()
            .add("courseType", "1")
            .add("courseFolderId", "0")
            .add("baseEducation", "0")
            .add("superstarClass", "")
            .add("courseFolderSize", "0")
            .build()
        val request = Request.Builder()
            .url(moocBase.trimEnd('/') + "/mooc-ans/visit/courselistdata")
            .header("User-Agent", DESKTOP_USER_AGENT)
            .header("Referer", moocBase.trimEnd('/') + "/mooc-ans/visit/interaction")
            .post(form)
            .build()
        val primary = executeFollowing(request)
        if (XuexitongHtmlParser.looksLikeLoginPage(primary.html, primary.finalHost)) {
            throw XuexitongSessionExpired()
        }
        if (primary.statusCode != 200) {
            throw XuexitongDeniedException("课程列表返回 HTTP ${primary.statusCode}")
        }
        val courses = XuexitongHtmlParser.parseCourseList(primary.html, moocBase)
        if (courses.isNotEmpty()) return courses

        val fallback = getFollowing(
            moocBase.trimEnd('/') + "/mooc-ans/visit/stuendcourselist",
            referer = moocBase.trimEnd('/') + "/mooc-ans/visit/interaction",
        )
        if (XuexitongHtmlParser.looksLikeLoginPage(fallback.html, fallback.finalHost)) {
            throw XuexitongSessionExpired()
        }
        if (fallback.statusCode != 200) {
            throw XuexitongDeniedException("课程列表返回 HTTP ${fallback.statusCode}")
        }
        return XuexitongHtmlParser.parseCourseList(fallback.html, moocBase)
    }

    /**
     * 拉取单门课的作业列表：
     * 1. 去掉 `ismooc2=1` 请求老版课程页（手动跟 3xx）；
     * 2. 提取隐藏域 `#workEnc`、`#enc`、`#t`；
     * 3. 拼装 `/mooc2/work/list` 并解析作业条目。
     */
    fun fetchCourseHomework(course: XuexitongCourse): List<XuexitongHomeworkItem> {
        val canonical = canonicalCourseUrl(course)
        val candidates = buildList {
            if (course.pageUrl.isNotBlank()) {
                add(XuexitongHtmlParser.normalizeCoursePageUrl(course.pageUrl))
            }
            if (canonical !in this) add(canonical)
        }

        var ctx: CourseContext? = null
        var lastPage: FetchedPage? = null
        for (candidate in candidates) {
            val page = getFollowing(candidate, referer = moocBase.trimEnd('/') + "/mooc-ans/visit/interaction")
            lastPage = page
            if (XuexitongHtmlParser.looksLikeLoginPage(page.html, page.finalHost)) {
                throw XuexitongSessionExpired()
            }
            ctx = XuexitongHtmlParser.parseCourseContext(page.html)
            if (ctx != null) break
        }
        if (ctx == null) {
            val code = lastPage?.statusCode ?: 0
            val label = course.name.ifBlank { course.courseId }
            throw XuexitongDeniedException("$label：课程页未找到作业签名参数（HTTP $code）")
        }

        val workListUrl = XuexitongHtmlParser.buildWorkListUrl(
            ctx = ctx,
            baseUrl = moocBase.trimEnd('/') + "/mooc2/work/list",
        )
        val workPage = getFollowing(workListUrl, referer = lastPage?.finalUrl)
        if (XuexitongHtmlParser.looksLikeLoginPage(workPage.html, workPage.finalHost)) {
            throw XuexitongSessionExpired()
        }
        if (workPage.statusCode != 200) {
            val label = course.name.ifBlank { course.courseId }
            throw XuexitongDeniedException("$label：作业列表返回 HTTP ${workPage.statusCode}")
        }
        return XuexitongHtmlParser.parseWorkList(workPage.html, course, moocBase)
    }

    /**
     * 并发抓取全部课程的作业清单。
     *
     * 单门课超时或失败不会拖垮整批结果，会记录在 [HomeworkFetchResult.failures]；
     * 若所有课程都失败，则把登录过期或首个异常抛给调用方。
     */
    suspend fun fetchAllHomework(
        concurrency: Int = 3,
        perCourseTimeoutMs: Long = 12_000L,
    ): HomeworkFetchResult = coroutineScope {
        val courses = fetchCourses()
        val usable = courses.filter { it.isUsable }
        if (usable.isEmpty()) {
            return@coroutineScope HomeworkFetchResult(courses = courses)
        }

        val semaphore = Semaphore(concurrency.coerceIn(1, 5))
        data class CourseOutcome(
            val items: List<XuexitongHomeworkItem> = emptyList(),
            val failure: String? = null,
            val error: Throwable? = null,
        )

        val outcomes = usable.map { course ->
            async(Dispatchers.IO) {
                semaphore.withPermit {
                    val label = course.name.ifBlank { course.courseId }
                    try {
                        val items = withTimeout(perCourseTimeoutMs) {
                            fetchCourseHomework(course)
                        }
                        CourseOutcome(items = items)
                    } catch (e: TimeoutCancellationException) {
                        CourseOutcome(
                            failure = "$label：超过 ${perCourseTimeoutMs / 1000} 秒未响应",
                            error = e,
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        CourseOutcome(
                            failure = "$label：${e.message ?: "抓取失败"}",
                            error = e,
                        )
                    }
                }
            }
        }.awaitAll()

        val succeeded = outcomes.count { it.failure == null }
        if (succeeded == 0) {
            val sessionErr = outcomes.firstNotNullOfOrNull { it.error as? XuexitongSessionExpired }
            if (sessionErr != null) throw sessionErr
            val firstErr = outcomes.firstNotNullOfOrNull { it.error }
            if (firstErr != null) throw firstErr
        }

        val merged = outcomes.flatMap { it.items }
            .sortedWith(
                compareBy<XuexitongHomeworkItem>(
                    { if (it.isPending) 0 else 1 },
                    { it.deadlineMillis ?: Long.MAX_VALUE },
                )
            )
        val failures = outcomes.mapNotNull { it.failure }
        HomeworkFetchResult(courses = courses, items = merged, failures = failures)
    }

    /** 用 OkHttp 已认证会话拉取页面 HTML，供 WebView 遇到「禁用 cookie」提示页时兜底渲染。 */
    fun fetchRawHtml(url: String): String {
        val parsed = url.toHttpUrlOrNull()
        val referer = parsed?.let { "${it.scheme}://${it.host}/" }
        return getFollowing(url, referer = referer).html
    }

    private fun canonicalCourseUrl(course: XuexitongCourse): String {
        val builder = (moocBase.trimEnd('/') + "/mooc-ans/visit/stucoursemiddle")
            .toHttpUrlOrNull()!!.newBuilder()
            .addQueryParameter("courseid", course.courseId)
            .addQueryParameter("clazzid", course.clazzId)
            .addQueryParameter("vc", "1")
        if (course.cpi.isNotBlank()) builder.addQueryParameter("cpi", course.cpi)
        return builder.build().toString()
    }

    private data class FetchedPage(
        val finalUrl: String,
        val finalHost: String,
        val statusCode: Int,
        val html: String,
    )

    private fun getFollowing(url: String, referer: String? = null, maxHops: Int = 5): FetchedPage {
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", DESKTOP_USER_AGENT)
            .get()
        if (!referer.isNullOrBlank()) builder.header("Referer", referer)
        return executeFollowing(builder.build(), maxHops = maxHops)
    }

    private fun executeFollowing(initialRequest: Request, maxHops: Int = 5): FetchedPage {
        var currentReq = initialRequest
        var hops = 0
        while (true) {
            noRedirectHttp.newCall(currentReq).execute().use { response ->
                val code = response.code
                val location = response.header("Location")
                if (code in setOf(301, 302, 303, 307, 308) && !location.isNullOrBlank() && hops < maxHops) {
                    val nextUrl = currentReq.url.resolve(location)
                    if (nextUrl != null) {
                        currentReq = Request.Builder()
                            .url(nextUrl)
                            .header("User-Agent", DESKTOP_USER_AGENT)
                            .get()
                            .build()
                        hops++
                        return@use
                    }
                }
                val bytes = response.body?.bytes() ?: ByteArray(0)
                val charset = response.body?.contentType()?.charset()?.name()
                val html = XuexitongHtmlParser.decodeHtmlBytes(bytes, charset)
                return FetchedPage(
                    finalUrl = currentReq.url.toString(),
                    finalHost = currentReq.url.host,
                    statusCode = code,
                    html = html,
                )
            }
        }
    }

    private fun safeDecodeUrl(raw: String): String {
        if (raw.isBlank()) return ""
        if (!raw.contains("%3A", ignoreCase = true) && !raw.contains("%2F", ignoreCase = true)) {
            return raw
        }
        return runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw)
    }

    /** 读取最近的通知（默认最多两页），列表已按服务端顺序倒序返回。 */
    fun fetchNotices(maxPages: Int = 2): List<XuexitongNotice> {
        val result = mutableListOf<XuexitongNotice>()
        var lastId = ""
        var page = 0
        while (page < maxPages.coerceAtLeast(1)) {
            val form = FormBody.Builder()
                .add("type", "0")
                .add("notice_type", "0")
                .add("lastValue", lastId)
                .add("sort", "0")
                .add("folderUUID", "")
                .add("kw", "")
                .add("startTime", "")
                .add("endTime", "")
                .add("gKw", "")
                .add("gName", "")
                .add("year", "")
                .add("tag", "")
                .add("fidsCode", "")
                .add("filterSenderPuids", "")
                .add("filterTags", "")
                .build()
            val request = Request.Builder()
                .url(noticeBase.trimEnd('/') + "/pc/notice/getNoticeList")
                .header("User-Agent", USER_AGENT)
                .header("Referer", "https://notice.chaoxing.com/pc/notice/myNotice")
                .post(form)
                .build()
            http.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (response.request.url.host.contains("passport") ||
                    body.trimStart().startsWith("<")
                ) {
                    throw XuexitongSessionExpired()
                }
                if (!response.isSuccessful) throw IOException("通知服务暂时不可用（${response.code}）")
                val json = runCatching { JSONObject(body) }.getOrNull()
                    ?: throw IOException("通知接口返回异常")
                if (!json.optBoolean("status", false)) {
                    val message = json.optString("msg")
                    if (message.contains("登录") || message.contains("失效") || message.contains("未授权")) {
                        throw XuexitongSessionExpired()
                    }
                    throw IOException(message.ifBlank { "通知接口返回失败" })
                }
                val notices = json.optJSONObject("notices") ?: JSONObject()
                val list = notices.optJSONArray("list") ?: JSONArray()
                for (i in 0 until list.length()) {
                    list.optJSONObject(i)?.let { result += parseNotice(it) }
                }
                val next = notices.optString("lastGetId")
                val lastPage = notices.optBoolean("lastPage", false)
                page++
                if (lastPage || next.isBlank() || next == lastId || list.length() == 0) {
                    lastId = ""
                    page = maxPages
                } else {
                    lastId = next
                }
            }
        }
        return result.distinctBy { it.id }
    }

    private fun parseNotice(item: JSONObject): XuexitongNotice {
        val title = NoticeFormat.stripHtml(text(item, "title"))
        val content = NoticeFormat.stripHtml(text(item, "content"))
        val sender = NoticeFormat.stripHtml(text(item, "createrName"))
        val timeText = text(item, "completeTime")
        val id = listOf("idCode", "uuid", "id", "noticeId", "noticeid", "notice_id", "noticeID")
            .map { text(item, it) }
            .firstOrNull { it.isNotBlank() }
            ?: hashOf("$title|$timeText|$sender")
        val attachment = parseAttachment(text(item, "attachment"))
        return XuexitongNotice(
            id = id,
            title = title,
            content = content,
            sender = sender,
            timeText = timeText,
            timeMillis = NoticeFormat.parseTime(timeText),
            serverUnread = isUnread(item),
            category = NoticeFormat.classify(title, content),
            deadline = NoticeFormat.extractDeadline(title, content),
            attachmentName = attachment?.name.orEmpty(),
            attachmentUrl = attachment?.url.orEmpty(),
            attachmentKind = attachment?.kind.orEmpty(),
            attachmentSize = attachment?.size.orEmpty(),
        )
    }

    private data class Attachment(
        val name: String,
        val url: String,
        val kind: String,
        val size: String,
    )

    private fun parseAttachment(raw: String): Attachment? {
        if (raw.isBlank() || raw == "[]" || raw == "null") return null
        val first = runCatching {
            when {
                raw.trimStart().startsWith("[") -> JSONArray(raw).optJSONObject(0)
                else -> JSONObject(raw)
            }
        }.getOrNull() ?: return null
        val web = first.optJSONObject("att_web")
        val disk = first.optJSONObject("att_clouddisk")
        return when {
            web != null -> Attachment(
                name = web.optString("title").ifBlank { web.optString("atypeName") },
                url = web.optString("url"),
                kind = web.optString("examOrWork").ifBlank { "work" },
                size = "",
            )
            disk != null -> Attachment(
                name = disk.optString("name"),
                url = disk.optString("downPath"),
                kind = "file",
                size = disk.optString("fileSize"),
            )
            else -> null
        }
    }

    private fun isUnread(item: JSONObject): Boolean {
        val value = item.opt("isread") ?: return true
        if (value == JSONObject.NULL) return true
        return when (value) {
            is Boolean -> !value
            is Number -> value.toInt() == 0
            is String -> value == "0" || value.equals("false", ignoreCase = true)
            else -> true
        }
    }

    private fun text(item: JSONObject, key: String): String {
        val value = item.opt(key) ?: return ""
        return if (value == JSONObject.NULL) "" else value.toString()
    }

    private fun hashOf(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
        return digest.joinToString("") { "%02x".format(it) }.take(32)
    }

    private companion object {
        const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/118.0.0.0 Mobile Safari/537.36"
        const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/131.0.0.0 Safari/537.36"
    }
}
