package top.kiespro.stdu.data

import top.kiespro.stdu.data.model.BuildingOption
import top.kiespro.stdu.data.model.CachedSchedule
import top.kiespro.stdu.data.model.CampusClassroomMeta
import top.kiespro.stdu.data.model.CourseBlock
import top.kiespro.stdu.data.model.EmptyClassroom
import top.kiespro.stdu.data.model.EmptyClassroomQuery
import top.kiespro.stdu.data.model.GradeItem
import top.kiespro.stdu.data.model.StudentInfo
import top.kiespro.stdu.data.model.defaultBuildingsForCampus
import top.kiespro.stdu.data.model.defaultMaxPeriodForCampus
import top.kiespro.stdu.data.model.periodsBitmask
import top.kiespro.stdu.data.model.weekBitmask
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.math.BigInteger
import java.security.KeyFactory
import java.security.spec.RSAPublicKeySpec
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher

/**
 * 石家庄铁道大学教务系统纯 Kotlin 客户端（基于 OkHttp）。
 *
 * 同时兼容两条认证链路：
 * 1. `jw.stdu.edu.cn` 经 `webproxy.stdu.edu.cn` 跳转至 `cas.stdu.edu.cn` 统一身份认证，
 *    登录成功后通过 `/sso/zfiotlogin` 免二次登录进入新正方教务；
 * 2. 校园网内直出新正方原生登录页（`csrftoken` + `yhm`/`mm`）时自动走正方 RSA 登录。
 */
class StduAcademicClient(
    private val defaultBaseUrl: String = DEFAULT_STDU_BASE,
    private val clientBuilder: (() -> OkHttpClient.Builder)? = null,
) {
    private val sessions = ConcurrentHashMap<String, OkHttpClient>()

    data class FetchResult(
        val schedule: CachedSchedule,
        val termStartText: String,
    )

    fun invalidateSession(account: String) {
        sessions.remove(account.trim())
    }

    fun fetchSchedule(
        account: String,
        password: String,
        year: Int,
        term: Int,
        wantTermStart: Boolean = false,
        wantBirthday: Boolean = false,
        baseUrl: String = defaultBaseUrl,
    ): FetchResult {
        val cleanAccount = account.trim()
        require(cleanAccount.isNotEmpty() && password.isNotEmpty()) { "账号和密码不能为空" }
        val base = normalizeBase(baseUrl)

        return withSession(cleanAccount, password, base) { http ->
            val kbJson = postScheduleJson(http, base, year, term)
            val parsed = parseSchedule(kbJson, cleanAccount, year, term)
            val birthday = if (wantBirthday) fetchBirthday(http, base) else ""
            val schedule = if (birthday.isNotBlank()) {
                parsed.copy(student = parsed.student.copy(birthday = birthday))
            } else parsed
            val termStartText = if (wantTermStart) fetchTermStart(http, base, year, term) else ""
            FetchResult(schedule = schedule, termStartText = termStartText)
        }
    }

    /** 查询个人成绩（year / term 为空时拉取全部学期成绩） */
    fun fetchGrades(
        account: String,
        password: String,
        year: Int? = null,
        term: Int? = null,
        baseUrl: String = defaultBaseUrl,
    ): List<GradeItem> {
        val cleanAccount = account.trim()
        require(cleanAccount.isNotEmpty() && password.isNotEmpty()) { "账号和密码不能为空" }
        val base = normalizeBase(baseUrl)

        return withSession(cleanAccount, password, base) { http ->
            val now = System.currentTimeMillis().toString()
            val form = FormBody.Builder()
                .add("xnm", year?.toString().orEmpty())
                .add("xqm", term?.let(::termToXqm).orEmpty())
                .add("_search", "false")
                .add("nd", now)
                .add("queryModel.showCount", "500")
                .add("queryModel.currentPage", "1")
                .add("queryModel.sortName", "")
                .add("queryModel.sortOrder", "asc")
                .add("time", "1")
                .build()
            val resp = httpPost(http, "$base/cjcx/cjcx_cxDgXscj.html?doType=query&gnmkdm=N305005", form, ajax = true)
            val trimmed = resp.body.trimStart()
            if (!trimmed.startsWith("{")) throw IOException("教务会话已失效")
            parseGrades(JSONObject(trimmed))
        }
    }

    /** 查询校区对应的教学楼列表与节次上限 */
    fun fetchCampusClassroomMeta(
        account: String,
        password: String,
        campusId: String,
        year: Int,
        term: Int,
        baseUrl: String = defaultBaseUrl,
    ): CampusClassroomMeta {
        val cleanAccount = account.trim()
        require(cleanAccount.isNotEmpty() && password.isNotEmpty()) { "账号和密码不能为空" }
        val base = normalizeBase(baseUrl)

        return withSession(cleanAccount, password, base) { http ->
            val form = FormBody.Builder()
                .add("xqh_id", campusId)
                .add("xnm", year.toString())
                .add("xqm", termToXqm(term))
                .build()
            val resp = httpPost(http, "$base/cdjy/cdjy_cxXqjc.html?gnmkdm=N2155", form, ajax = true)
            val trimmed = resp.body.trimStart()
            if (!trimmed.startsWith("{")) throw IOException("教务会话已失效")
            parseCampusClassroomMeta(campusId, JSONObject(trimmed))
        }
    }

    /** 按校区 / 周次 / 星期 / 节次 / 教学楼查询空闲教室 */
    fun fetchEmptyClassrooms(
        account: String,
        password: String,
        query: EmptyClassroomQuery,
        baseUrl: String = defaultBaseUrl,
    ): List<EmptyClassroom> {
        val cleanAccount = account.trim()
        require(cleanAccount.isNotEmpty() && password.isNotEmpty()) { "账号和密码不能为空" }
        require(query.periods.isNotEmpty()) { "请至少选择一个节次" }
        val base = normalizeBase(baseUrl)

        return withSession(cleanAccount, password, base) { http ->
            val now = System.currentTimeMillis().toString()
            val form = FormBody.Builder()
                .add("fwzt", "cx")
                .add("xqh_id", query.campusId)
                .add("xnm", query.xnm.toString())
                .add("xqm", termToXqm(query.term))
                .add("cdlb_id", query.roomTypeId)
                .add("cdejlb_id", "")
                .add("qszws", "")
                .add("jszws", "")
                .add("cdmc", "")
                .add("lh", query.buildingId)
                .add("jyfs", "0")
                .add("cdjylx", "")
                .add("sfbhkc", "")
                .add("zcd", weekBitmask(query.week).toString())
                .add("xqj", query.dayOfWeek.coerceIn(1, 7).toString())
                .add("jcd", periodsBitmask(query.periods).toString())
                .add("_search", "false")
                .add("nd", now)
                .add("queryModel.showCount", "300")
                .add("queryModel.currentPage", "1")
                .add("queryModel.sortName", "cdbh")
                .add("queryModel.sortOrder", "asc")
                .add("time", "1")
                .build()
            val resp = httpPost(http, "$base/cdjy/cdjy_cxKxcdlb.html?doType=query&gnmkdm=N2155", form, ajax = true)
            val trimmed = resp.body.trimStart()
            if (!trimmed.startsWith("{")) throw IOException("教务会话已失效")
            parseEmptyClassrooms(JSONObject(trimmed))
        }
    }

    private fun <T> withSession(
        account: String,
        password: String,
        base: String,
        block: (OkHttpClient) -> T,
    ): T {
        val http = getOrLogin(account, password, base)
        return try {
            block(http)
        } catch (firstErr: Throwable) {
            invalidateSession(account)
            val freshHttp = getOrLogin(account, password, base)
            block(freshHttp)
        }
    }

    private fun getOrLogin(account: String, password: String, base: String): OkHttpClient {
        sessions[account]?.let { return it }
        val http = newSessionClient()
        login(http, base, account, password)
        sessions[account] = http
        return http
    }

    private fun newSessionClient(): OkHttpClient =
        (clientBuilder?.invoke() ?: OkHttpClient.Builder())
            .cookieJar(InMemoryCookieJar())
            .followRedirects(true)
            .followSslRedirects(true)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS)
            .build()

    private fun login(http: OkHttpClient, base: String, account: String, password: String) {
        val loginEntry = "$base/xtgl/login_slogin.html"
        val firstResp = httpGet(http, loginEntry)
        val entryUrl = firstResp.finalUrl
        val entryHtml = firstResp.body

        if (isCasPage(entryUrl, entryHtml)) {
            loginViaCasAndSso(http, base, entryUrl, entryHtml, account, password)
            return
        }

        if (entryHtml.contains("id=\"csrftoken\"", ignoreCase = true) ||
            entryHtml.contains("name=\"csrftoken\"", ignoreCase = true)
        ) {
            loginViaZfsoftDirect(http, base, entryHtml, account, password)
            return
        }

        if (entryHtml.contains("wengine-auth-failed", ignoreCase = true) ||
            entryHtml.contains("访问策略禁止", ignoreCase = true)
        ) {
            throw IOException("当前网络受限，无法访问教务系统（请确认未开启拦截校园域名的代理，或连接校园网/学校VPN）")
        }

        throw IOException("未能识别教务系统登录页面，请检查网络后重试")
    }

    private fun loginViaCasAndSso(
        http: OkHttpClient,
        base: String,
        casUrl: HttpUrl,
        casHtml: String,
        account: String,
        password: String,
    ) {
        val execution = extractAttr(casHtml, EXECUTION_REGEX)
            ?: throw IOException("统一身份认证页面缺少登录令牌，请稍后重试")

        val kaptchaUrl = casUrl.resolve("v2/getKaptchaStatus")
            ?: throw IOException("统一身份认证地址解析失败")
        val kaptchaStatus = httpGet(http, kaptchaUrl.toString()).body.trim().lowercase()
        if (kaptchaStatus == "true") {
            throw IOException("统一身份认证当前触发了验证码，请先在浏览器完成一次登录后重试")
        }

        val pubKeyUrl = casUrl.resolve("v2/getPubKey")
            ?: throw IOException("统一身份认证公钥地址解析失败")
        val pkBody = httpGet(http, pubKeyUrl.toString()).body
        val pkJson = runCatching { JSONObject(pkBody) }.getOrNull()
            ?: throw IOException("获取统一身份认证公钥失败")
        val modulus = pkJson.optString("modulus")
        val exponent = pkJson.optString("exponent")
        if (modulus.isBlank() || exponent.isBlank()) {
            throw IOException("统一身份认证公钥格式异常")
        }

        val encryptedPwd = rsaEncryptShapiro(exponent, modulus, password.reversed())
        val rawAction = extractAttr(casHtml, CAS_ACTION_REGEX)?.trim().orEmpty().ifBlank { "login" }
        val postUrl = casUrl.resolve(rawAction)?.toString()
            ?: throw IOException("统一身份认证提交地址无效")

        val form = FormBody.Builder()
            .add("username", account)
            .add("password", encryptedPwd)
            .add("execution", execution)
            .add("_eventId", "submit")
            .add("geolocation", "")
            .build()
        val postResp = httpPost(http, postUrl, form)

        if (postResp.finalUrl.host.contains("cas.", ignoreCase = true) &&
            postResp.finalUrl.encodedPath.contains("/cas/login")
        ) {
            val err = extractCasError(postResp.body)
            throw IOException(err.ifBlank { "统一身份认证登录失败，请检查学号或密码" })
        }

        val ssoResp = httpGet(http, "$base/sso/zfiotlogin")
        val ssoHtml = ssoResp.body
        if (ssoResp.finalUrl.encodedPath.contains("index_initMenu") ||
            ssoHtml.contains(account) ||
            ssoHtml.contains("退出")
        ) {
            return
        }

        if (ssoHtml.contains("id=\"csrftoken\"", ignoreCase = true) ||
            ssoHtml.contains("name=\"csrftoken\"", ignoreCase = true)
        ) {
            loginViaZfsoftDirect(http, base, ssoHtml, account, password)
            return
        }

        throw IOException("教务系统单点登录未完成，请稍后重试")
    }

    private fun loginViaZfsoftDirect(
        http: OkHttpClient,
        base: String,
        loginHtml: String,
        account: String,
        password: String,
    ) {
        val csrf = extractAttr(loginHtml, CSRF_REGEX)
            ?: throw IOException("教务登录页缺少 CSRF 令牌")
        val now = System.currentTimeMillis().toString()
        val pkJson = JSONObject(httpGet(http, "$base/xtgl/login_getPublicKey.html?time=$now&_=$now").body)
        val modulus = pkJson.optString("modulus")
        val exponent = pkJson.optString("exponent")
        if (modulus.isBlank() || exponent.isBlank()) {
            throw IOException("获取教务系统公钥失败")
        }
        val encrypted = rsaEncryptZfsoft(exponent, modulus, password)
        val form = FormBody.Builder()
            .add("csrftoken", csrf)
            .add("language", "zh_CN")
            .add("yhm", account)
            .add("mm", encrypted)
            .build()
        val resp = httpPost(http, "$base/xtgl/login_slogin.html?time=$now", form)
        val html = resp.body
        if (html.contains("value=\"$account\"") || html.contains("index_initMenu") || html.contains("退出")) {
            return
        }
        val tip = extractZfsoftError(html)
        throw IOException(tip.ifBlank { "教务系统登录失败，请检查账号和密码" })
    }

    private fun postScheduleJson(http: OkHttpClient, base: String, year: Int, term: Int): JSONObject {
        val xqm = termToXqm(term)
        val form = FormBody.Builder()
            .add("xnm", year.toString())
            .add("xqm", xqm)
            .add("kzlx", "ck")
            .build()
        val resp = httpPost(http, "$base/kbcx/xskbcx_cxXsKb.html?gnmkdm=N2151", form, ajax = true)
        val trimmed = resp.body.trimStart()
        if (!trimmed.startsWith("{")) {
            throw IOException("教务会话已失效")
        }
        return JSONObject(trimmed)
    }

    private fun fetchTermStart(http: OkHttpClient, base: String, year: Int, term: Int): String {
        val paths = listOf(
            "$base/xtgl/index_cxAreaFive.html",
            "$base/xtgl/index_cxAreaFive.html?localeKey=zh_CN",
        )
        for (url in paths) {
            val text = runCatching { httpGet(http, url).body }.getOrNull().orEmpty()
            val found = parseTermStart(text, year, term)
            if (found.isNotBlank()) return found
        }
        return ""
    }

    private fun fetchBirthday(http: OkHttpClient, base: String): String {
        val url = "$base/xsxxxggl/xsgrxxwh_cxXsgrxx.html?gnmkdm=N100801&layout=default"
        val html = runCatching { httpGet(http, url).body }.getOrNull().orEmpty()
        return parseBirthday(html)
    }

    private data class HttpResult(val finalUrl: HttpUrl, val code: Int, val body: String)

    private fun httpGet(http: OkHttpClient, url: String): HttpResult {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", BROWSER_UA)
            .header("Accept", "text/html,application/xhtml+xml,application/json;q=0.9,*/*;q=0.8")
            .get()
            .build()
        return execute(http, req)
    }

    private fun httpPost(http: OkHttpClient, url: String, form: FormBody, ajax: Boolean = false): HttpResult {
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", BROWSER_UA)
            .header("Accept", if (ajax) "application/json, text/javascript, */*; q=0.01" else "text/html,application/xhtml+xml,application/json;q=0.9,*/*;q=0.8")
            .post(form)
        if (ajax) builder.header("X-Requested-With", "XMLHttpRequest")
        return execute(http, builder.build())
    }

    private fun execute(http: OkHttpClient, req: Request): HttpResult {
        http.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (resp.code == 483 || resp.code == 403) {
                if (body.contains("wengine-auth-failed", ignoreCase = true) || body.contains("访问策略禁止")) {
                    throw IOException("教务网关拒绝了当前 IP（403），请关闭影响校园域名的代理或切换至校园网后重试")
                }
            }
            if (!resp.isSuccessful && resp.code !in 300..399) {
                throw IOException("教务系统暂时不可用（HTTP ${resp.code}）")
            }
            return HttpResult(resp.request.url, resp.code, body)
        }
    }

    private fun isCasPage(url: HttpUrl, html: String): Boolean =
        url.host.contains("cas.", ignoreCase = true) ||
            html.contains("name=\"execution\"", ignoreCase = true) ||
            html.contains("id=\"fm1\"", ignoreCase = true)

    private fun normalizeBase(raw: String): String {
        val trimmed = raw.trim().removeSuffix("/")
        if (trimmed.isBlank()) return defaultBaseUrl
        val withScheme = if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) trimmed else "https://$trimmed"
        val parsed = withScheme.toHttpUrlOrNull() ?: return defaultBaseUrl
        // 即使旧设置里带了 /jwglxt 或旧地址，当前适配仅提取 scheme://host(:port) 根路径或回退默认地址
        val host = parsed.host
        if (host.contains("gxuwz", ignoreCase = true)) return defaultBaseUrl
        val portSuffix = if ((parsed.scheme == "https" && parsed.port != 443) || (parsed.scheme == "http" && parsed.port != 80)) {
            ":${parsed.port}"
        } else ""
        return "${parsed.scheme}://$host$portSuffix"
    }

    private class InMemoryCookieJar : CookieJar {
        private val store = ArrayList<Cookie>()

        @Synchronized
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            val now = System.currentTimeMillis()
            for (incoming in cookies) {
                store.removeAll { existing ->
                    existing.name == incoming.name &&
                        existing.domain == incoming.domain &&
                        existing.path == incoming.path
                }
                if (incoming.expiresAt > now) {
                    store.add(incoming)
                }
            }
        }

        @Synchronized
        override fun loadForRequest(url: HttpUrl): List<Cookie> {
            val now = System.currentTimeMillis()
            store.removeAll { it.expiresAt <= now }
            return store.filter { it.matches(url) }
        }
    }

    companion object {
        const val DEFAULT_STDU_BASE = "https://jw.stdu.edu.cn"

        private const val BROWSER_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

        private val EXECUTION_REGEX = Regex("""name=["']execution["'][^>]*value=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        private val CSRF_REGEX = Regex("""(?:id|name)=["']csrftoken["'][^>]*value=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        private val CAS_ACTION_REGEX = Regex("""<form[^>]*id=["']fm1["'][^>]*action=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        private val CAL_REGEX = Regex(
            """(\d{4})-(\d{4})学年\s*(?:(\d+)|([秋春夏]))\s*学期\s*[（(]\s*(\d{4}-\d{1,2}-\d{1,2})\s*至"""
        )
        private val BIRTHDAY_COL_REGEX = Regex(
            """<(div|p|span|td)\b[^>]*\bid=["'](?:col_)?csrq["'][^>]*>(.*?)</\1>""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
        )
        private val BIRTHDAY_INPUT_REGEX = Regex(
            """<input\b[^>]*\b(?:id|name)=["']csrq["'][^>]*>""",
            RegexOption.IGNORE_CASE,
        )
        private val INPUT_VALUE_REGEX = Regex(
            """\bvalue=["']([^"']+)["']""",
            RegexOption.IGNORE_CASE,
        )
        private val BIRTHDAY_TABLE_REGEX = Regex(
            """<t[hd]\b[^>]*>\s*出生日期\s*[：:]?\s*</t[hd]>\s*<td\b[^>]*>(.*?)</td>""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
        )
        private val BIRTHDAY_LABEL_REGEX = Regex(
            """出生日期\s*[：:]?(.*?)(?=<label\b|class=["'][^"']*form-group|</tr>|<th\b|$)""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
        )
        private val BIRTHDAY_JSON_REGEX = Regex(
            """["']csrq["']\s*:\s*["']([^"']+)["']""",
            RegexOption.IGNORE_CASE,
        )
        private val SEP_DATE_REGEX = Regex(
            """\b((?:19|20)\d{2})\s*[-/.年]\s*(\d{1,2})\s*[-/.月]\s*(\d{1,2})\s*日?"""
        )
        private val COMPACT_DATE_REGEX = Regex("""\b((?:19|20)\d{2})(\d{2})(\d{2})\b""")

        private fun extractAttr(html: String, regex: Regex): String? =
            regex.find(html)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }

        private fun extractCasError(html: String): String {
            for (id in listOf("errormsg", "msg")) {
                val m = Regex("""id=["']$id["'][^>]*>(.*?)</(?:p|span|div)>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
                    .find(html) ?: continue
                val text = m.groupValues[1].replace(Regex("<[^>]+>"), " ").replace(Regex("""\s+"""), " ").trim()
                if (text.isNotBlank()) return text
            }
            return ""
        }

        private fun extractZfsoftError(html: String): String {
            val m = Regex("""id=["']tips["'][^>]*>(.*?)</""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)).find(html)
                ?: return ""
            return m.groupValues[1].replace(Regex("<[^>]+>"), " ").replace(Regex("""\s+"""), " ").trim()
        }

        internal fun parseTermStart(html: String, year: Int, term: Int): String {
            val m = CAL_REGEX.find(html) ?: return ""
            val calYear = m.groupValues[1].toIntOrNull() ?: return ""
            val calTerm = m.groupValues[3].toIntOrNull() ?: when (m.groupValues[4]) {
                "秋" -> 1
                "春" -> 2
                "夏" -> 3
                else -> 0
            }
            return if (calYear == year && calTerm == term) m.groupValues[5] else ""
        }

        internal fun parseBirthday(html: String): String {
            if (html.isBlank()) return ""
            BIRTHDAY_COL_REGEX.find(html)?.let { m ->
                extractDateFromHtmlFragment(m.groupValues[2]).takeIf { it.isNotBlank() }?.let { return it }
            }
            BIRTHDAY_INPUT_REGEX.find(html)?.let { m ->
                INPUT_VALUE_REGEX.find(m.value)?.groupValues?.getOrNull(1)
                    ?.let(::extractNormalizedDate)
                    ?.takeIf { it.isNotBlank() }
                    ?.let { return it }
            }
            BIRTHDAY_TABLE_REGEX.find(html)?.let { m ->
                extractDateFromHtmlFragment(m.groupValues[1]).takeIf { it.isNotBlank() }?.let { return it }
            }
            BIRTHDAY_LABEL_REGEX.find(html)?.let { m ->
                extractDateFromHtmlFragment(m.groupValues[1]).takeIf { it.isNotBlank() }?.let { return it }
            }
            BIRTHDAY_JSON_REGEX.find(html)?.let { m ->
                extractNormalizedDate(m.groupValues[1]).takeIf { it.isNotBlank() }?.let { return it }
            }
            return ""
        }

        private fun extractDateFromHtmlFragment(fragment: String): String {
            INPUT_VALUE_REGEX.findAll(fragment).forEach { m ->
                extractNormalizedDate(m.groupValues[1]).takeIf { it.isNotBlank() }?.let { return it }
            }
            val plain = fragment.replace(Regex("<[^>]+>"), " ")
            return extractNormalizedDate(plain)
        }

        private fun extractNormalizedDate(text: String): String {
            SEP_DATE_REGEX.find(text)?.let { m ->
                validIsoDate(m.groupValues[1], m.groupValues[2], m.groupValues[3])?.let { return it }
            }
            COMPACT_DATE_REGEX.find(text)?.let { m ->
                validIsoDate(m.groupValues[1], m.groupValues[2], m.groupValues[3])?.let { return it }
            }
            return ""
        }

        private fun validIsoDate(y: String, m: String, d: String): String? {
            val year = y.toIntOrNull() ?: return null
            val month = m.toIntOrNull() ?: return null
            val day = d.toIntOrNull() ?: return null
            return runCatching { java.time.LocalDate.of(year, month, day).toString() }.getOrNull()
        }

        /** 兼容 CAS security.js（David Shapiro RSAUtils.encryptedString）的分段 Hex RSA 加密。 */
        internal fun rsaEncryptShapiro(expHex: String, modHex: String, plain: String): String {
            val m = BigInteger(modHex.trim(), 16)
            val e = BigInteger(expHex.trim(), 16)
            val nDigits = (m.bitLength() + 15) / 16
            val chunkSize = maxOf(2, 2 * (nDigits - 1))
            val codes = ArrayList<Int>(plain.length + chunkSize)
            for (ch in plain) codes.add(ch.code)
            while (codes.size % chunkSize != 0) codes.add(0)

            val parts = ArrayList<String>()
            var i = 0
            while (i < codes.size) {
                var block = BigInteger.ZERO
                var j = 0
                var k = i
                while (k < i + chunkSize) {
                    val digit = (codes[k] + (codes[k + 1] shl 8)).toLong()
                    block = block.add(BigInteger.valueOf(digit).shiftLeft(16 * j))
                    j++
                    k += 2
                }
                val crypt = block.modPow(e, m)
                val words = ArrayList<Int>()
                var tmp = crypt
                val mask = BigInteger.valueOf(0xFFFFL)
                while (tmp > BigInteger.ZERO) {
                    words.add(tmp.and(mask).toInt())
                    tmp = tmp.shiftRight(16)
                }
                if (words.isEmpty()) words.add(0)
                parts.add(words.asReversed().joinToString("") { "%04x".format(it) })
                i += chunkSize
            }
            return parts.joinToString(" ")
        }

        internal fun rsaEncryptZfsoft(expBase64: String, modBase64: String, plain: String): String {
            val decoder = Base64.getDecoder()
            val modBytes = decoder.decode(modBase64.trim())
            val expBytes = decoder.decode(expBase64.trim())
            val spec = RSAPublicKeySpec(BigInteger(1, modBytes), BigInteger(1, expBytes))
            val key = KeyFactory.getInstance("RSA").generatePublic(spec)
            val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding")
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val encrypted = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
            return Base64.getEncoder().encodeToString(encrypted)
        }

        internal fun parseSchedule(root: JSONObject, account: String, year: Int, term: Int): CachedSchedule {
            val xsxx = root.optJSONObject("xsxx") ?: JSONObject()
            val kbList = root.optJSONArray("kbList") ?: JSONArray()

            val rawBlocks = buildList {
                for (i in 0 until kbList.length()) {
                    val item = kbList.optJSONObject(i) ?: continue
                    val name = item.optString("kcmc").trim()
                    if (name.isBlank()) continue
                    val day = item.optString("xqj").toIntOrNull() ?: item.optInt("xqj", -1)
                    if (day !in 1..7) continue
                    val weeksText = item.optString("zcd")
                    val weeks = parseWeeks(weeksText)
                    if (weeks.isEmpty()) continue
                    val (start, end) = parseSection(item.optString("jcs").ifBlank { item.optString("jc") }.ifBlank { "1" })
                    add(
                        CourseBlock(
                            name = name,
                            place = item.optString("cdmc"),
                            teacher = item.optString("xm"),
                            campus = item.optString("xqmc"),
                            dayOfWeek = day,
                            startPeriod = start,
                            endPeriod = end,
                            weeks = weeks,
                            weeksText = weeksText,
                        )
                    )
                }
            }

            // 同课程同时段条目合并周次
            val merged = LinkedHashMap<String, CourseBlock>()
            for (b in rawBlocks) {
                val key = "${b.name}|${b.dayOfWeek}|${b.startPeriod}|${b.endPeriod}|${b.place}|${b.teacher}"
                val prev = merged[key]
                merged[key] = if (prev == null) b else prev.copy(
                    weeks = (prev.weeks + b.weeks).distinct().sorted(),
                )
            }

            val student = StudentInfo(
                name = xsxx.optString("XM"),
                studentId = account,
                className = xsxx.optString("BJMC"),
                department = xsxx.optString("JGMC"),
                major = xsxx.optString("ZYMC"),
                grade = xsxx.optString("NJDM_ID"),
            )
            return CachedSchedule(
                xnm = year,
                term = term,
                fetchedAt = System.currentTimeMillis(),
                student = student,
                courses = merged.values.sortedWith(compareBy({ it.dayOfWeek }, { it.startPeriod })),
            )
        }

        internal fun parseWeeks(weeksText: String): List<Int> {
            if (weeksText.isBlank()) return emptyList()
            val out = LinkedHashSet<Int>()
            val numRegex = Regex("""\d+""")
            for (segment in weeksText.split(",", "，")) {
                val clean = segment.trim()
                if (clean.isBlank()) continue
                val step = if ("单" in clean || "双" in clean) 2 else 1
                val nums = numRegex.findAll(clean).mapNotNull { it.value.toIntOrNull() }.toList()
                when {
                    nums.isEmpty() -> continue
                    nums.size == 1 -> if (nums[0] > 0) out += nums[0]
                    else -> {
                        val start = minOf(nums[0], nums[1]).coerceAtLeast(1)
                        val end = maxOf(nums[0], nums[1])
                        var w = start
                        // 单双周标注时，若起点奇偶不匹配则顺延一周对齐（如 "1-16周(双)" 从第2周开始）
                        if (step == 2) {
                            val wantOdd = "单" in clean
                            if (wantOdd && w % 2 == 0) w++
                            if (!wantOdd && w % 2 == 1) w++
                        }
                        while (w <= end) {
                            out += w
                            w += step
                        }
                    }
                }
            }
            return out.sorted()
        }

        internal fun termToXqm(term: Int): String = when (term) {
            1 -> "3"
            2 -> "12"
            3 -> "16"
            else -> "3"
        }

        internal fun xqmToTerm(xqm: String, xqmmc: String = ""): Int = when (xqm.trim()) {
            "3" -> 1
            "12" -> 2
            "16" -> 3
            else -> when {
                "秋" in xqmmc || "1" in xqmmc || "一" in xqmmc -> 1
                "春" in xqmmc || "2" in xqmmc || "二" in xqmmc -> 2
                "夏" in xqmmc || "3" in xqmmc || "三" in xqmmc -> 3
                else -> 1
            }
        }

        internal fun parseGrades(root: JSONObject): List<GradeItem> {
            val arr = root.optJSONArray("items") ?: JSONArray()
            val out = ArrayList<GradeItem>(arr.length())
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val name = item.optString("kcmc").trim()
                if (name.isBlank()) continue
                val xnm = item.optString("xnm").trim().toIntOrNull()
                    ?: item.optString("xnmmc").substringBefore("-").trim().toIntOrNull()
                    ?: 0
                val xqmRaw = item.optString("xqm")
                val xqmmc = item.optString("xqmmc").trim()
                val term = xqmToTerm(xqmRaw, xqmmc)
                val xnmmc = item.optString("xnmmc").trim().ifBlank {
                    if (xnm > 0) "$xnm-${xnm + 1}" else ""
                }
                val season = when (term) {
                    1 -> "第1学期"
                    2 -> "第2学期"
                    3 -> "第3学期"
                    else -> xqmmc
                }
                val termLabel = listOf(xnmmc, season).filter { it.isNotBlank() }.joinToString(" ")
                val scoreText = item.optString("cj").trim()
                val bfzcj = item.optString("bfzcj").trim().toDoubleOrNull() ?: scoreText.toDoubleOrNull()
                val jd = item.optString("jd").trim().toDoubleOrNull()
                val credit = item.optString("xf").trim().toDoubleOrNull() ?: 0.0
                out += GradeItem(
                    courseName = name,
                    courseCode = item.optString("kch").trim(),
                    courseNature = item.optString("kcxzmc").trim(),
                    credit = credit,
                    scoreText = scoreText.ifBlank { bfzcj?.toString().orEmpty() },
                    numericScore = bfzcj,
                    gpa = jd,
                    teacher = item.optString("jsxm").trim(),
                    examMethod = item.optString("khfsmc").trim(),
                    examNature = item.optString("ksxz").trim(),
                    department = item.optString("kkbmmc").trim(),
                    xnm = xnm,
                    term = term,
                    termLabel = termLabel,
                    submittedAt = item.optString("tjsj").trim(),
                )
            }
            return out.sortedWith(compareByDescending<GradeItem> { it.xnm }.thenByDescending { it.term }.thenBy { it.courseName })
        }

        internal fun parseCampusClassroomMeta(campusId: String, root: JSONObject): CampusClassroomMeta {
            val lhArr = root.optJSONArray("lhList") ?: JSONArray()
            val buildings = ArrayList<BuildingOption>(lhArr.length() + 1)
            buildings += BuildingOption("", "全部教学楼")
            for (i in 0 until lhArr.length()) {
                val obj = lhArr.optJSONObject(i) ?: continue
                val id = obj.optString("JXLDM").trim()
                val name = obj.optString("JXLMC").trim()
                if (id.isBlank() || name.isBlank()) continue
                if (id == "0102" || id == "wlh" || "虚拟" in name) continue
                buildings += BuildingOption(id, name)
            }
            val jcArr = root.optJSONArray("jcList")
            val maxPeriod = (jcArr?.length() ?: 0).takeIf { it in 8..16 } ?: defaultMaxPeriodForCampus(campusId)
            return CampusClassroomMeta(
                campusId = campusId,
                buildings = if (buildings.size > 1) buildings else defaultBuildingsForCampus(campusId),
                maxPeriod = maxPeriod,
            )
        }

        internal fun parseEmptyClassrooms(root: JSONObject): List<EmptyClassroom> {
            val arr = root.optJSONArray("items") ?: JSONArray()
            val out = ArrayList<EmptyClassroom>(arr.length())
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val name = item.optString("cdmc").trim()
                if (name.isBlank()) continue
                val building = item.optString("jxlmc").trim()
                val remark = item.optString("bz").trim()
                if ("虚拟" in building || "虚拟" in remark || "虚拟" in name) continue
                out += EmptyClassroom(
                    id = item.optString("cd_id").ifBlank { name },
                    name = name,
                    building = building.ifBlank { "其他楼宇" },
                    floor = item.optString("lch").trim(),
                    campus = item.optString("xqmc").trim(),
                    roomType = item.optString("cdlbmc").trim().ifBlank { "教室" },
                    seats = item.optString("zws").trim().toIntOrNull() ?: 0,
                    examSeats = item.optString("kszws1").trim().toIntOrNull() ?: 0,
                    department = item.optString("jgmc").trim(),
                )
            }
            return out.sortedWith(compareBy<EmptyClassroom> { it.building }.thenBy { it.name })
        }

        internal fun parseSection(section: String): Pair<Int, Int> {
            val first = section.split(",", "，").firstOrNull { it.isNotBlank() } ?: "1"
            val nums = Regex("""\d+""").findAll(first).mapNotNull { it.value.toIntOrNull() }.toList()
            return when {
                nums.isEmpty() -> 1 to 1
                nums.size == 1 -> nums[0] to nums[0]
                else -> minOf(nums[0], nums[1]) to maxOf(nums[0], nums[1])
            }
        }
    }
}
