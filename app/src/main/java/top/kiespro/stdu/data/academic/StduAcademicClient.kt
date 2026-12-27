package top.kiespro.stdu.data.academic

import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import top.kiespro.stdu.data.model.*
import top.kiespro.stdu.data.network.SharedHttpClient
import java.io.IOException
import java.math.BigInteger
import java.security.KeyFactory
import java.security.spec.RSAPublicKeySpec
import java.util.*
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
    private val sessions = ConcurrentHashMap<String, SessionBundle>()

    /** 账号密码错误、触发验证码等认证拒绝：必须直接展示服务端原提示且禁止重复提交。 */
    class AuthenticationException(message: String) : IOException(message)

    /** 教务会话过期或被重定向回登录页：允许清理旧会话后自动重登一次。 */
    class SessionExpiredException(message: String) : IOException(message)

    private data class SessionBundle(
        val client: OkHttpClient,
        val jar: InMemoryCookieJar,
    )

    data class FetchResult(
        val schedule: CachedSchedule,
        val termStartText: String,
    )

    data class WeChatQrSession(
        val uuid: String,
        val qrImageBytes: ByteArray,
    )

    sealed interface WeChatPollResult {
        data object Waiting : WeChatPollResult
        data object Scanned : WeChatPollResult
        data class Confirmed(val code: String) : WeChatPollResult
        data object Expired : WeChatPollResult
        data object Cancelled : WeChatPollResult
        data class Error(val message: String) : WeChatPollResult
    }

    data class SsoLoginResult(
        val account: String,
        val cookiesJson: String,
        val seededServices: List<String>,
    )

    fun invalidateSession(account: String) {
        sessions.remove(account.trim())
    }

    /** 供门户/图书等共享同一套 CAS + SSO 会话 Cookie。 */
    fun sessionClientFor(account: String): OkHttpClient? =
        sessions[account.trim()]?.client

    fun exportCookiesJson(account: String): String =
        sessions[account.trim()]?.jar?.exportJson().orEmpty()

    /** 若当前内存无会话，则从本地持久化的加密 Cookie 恢复。 */
    fun restoreCookiesIfNeeded(account: String, cookiesJson: String) {
        val clean = account.trim()
        if (clean.isBlank() || cookiesJson.isBlank()) return
        if (sessions.containsKey(clean)) return
        val bundle = newSessionBundle()
        bundle.jar.importJson(cookiesJson)
        if (!bundle.jar.isEmpty()) {
            sessions[clean] = bundle
        }
    }

    /** 微信扫码第 1 步：向 open.weixin.qq.com 申请登录二维码 UUID 并下载二维码图片字节。 */
    fun fetchWeChatQr(): WeChatQrSession {
        val http = newSessionBundle().client
        val qrPage = httpGet(http, WECHAT_QRCONNECT_URL).body
        val uuid = extractWeChatUuid(qrPage)
            ?: throw IOException("未能获取微信登录二维码，请检查网络连接后重试")
        val imgReq = Request.Builder()
            .url("https://open.weixin.qq.com/connect/qrcode/$uuid")
            .header("User-Agent", BROWSER_UA)
            .header("Referer", "https://open.weixin.qq.com/")
            .get()
            .build()
        val imgBytes = http.newCall(imgReq).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("二维码图片加载失败（HTTP ${resp.code}）")
            resp.body?.bytes() ?: throw IOException("二维码图片为空")
        }
        return WeChatQrSession(uuid = uuid, qrImageBytes = imgBytes)
    }

    /** 微信扫码第 2 步：长轮询扫码状态（408 等待 / 404 已扫码 / 405 已确认并带 wx_code / 402 过期 / 403 取消）。 */
    fun pollWeChatQr(uuid: String, lastCode: Int = 0): WeChatPollResult {
        val pollClient = (clientBuilder?.invoke() ?: SharedHttpClient.newBuilder())
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(35, TimeUnit.SECONDS)
            .callTimeout(40, TimeUnit.SECONDS)
            .build()
        val ts = System.currentTimeMillis()
        val lastParam = if (lastCode > 0) "&last=$lastCode" else ""
        val req = Request.Builder()
            .url("https://long.open.weixin.qq.com/connect/l/qrconnect?uuid=$uuid$lastParam&_=$ts")
            .header("User-Agent", BROWSER_UA)
            .header("Referer", "https://open.weixin.qq.com/")
            .get()
            .build()
        return try {
            pollClient.newCall(req).execute().use { resp ->
                parseWeChatPollBody(resp.body?.string().orEmpty())
            }
        } catch (e: IOException) {
            WeChatPollResult.Error(e.message?.takeIf { it.isNotBlank() } ?: "网络波动，正在重连…")
        }
    }

    /** 微信扫码第 3 步：拿 wx_code 换取 CAS 会话，并一键打通 WebVPN / 正方 / 门户 / 学工 / 体育馆 Cookie。 */
    fun completeWeChatLogin(
        wxCode: String,
        baseUrl: String = defaultBaseUrl,
        accountHint: String = "",
    ): SsoLoginResult {
        val cleanCode = wxCode.trim()
        require(cleanCode.isNotEmpty()) { "微信授权码为空" }
        val base = normalizeBase(baseUrl)
        val bundle = newSessionBundle()

        val callbackUrl = "$CAS_LOGIN_URL?client_name=WeiXinClient&code=$cleanCode"
        val cbResp = httpGet(bundle.client, callbackUrl)
        if (cbResp.finalUrl.host.contains("cas.", ignoreCase = true) &&
            cbResp.body.contains("未绑定", ignoreCase = true)
        ) {
            throw IOException("当前微信尚未绑定学校统一身份认证账号，请先在微信绑定或改用账号密码登录")
        }

        val seed = seedSsoSessions(
            http = bundle.client,
            base = base,
            accountHint = accountHint,
            password = "",
        )
        val resolvedAccount = seed.discoveredAccount.ifBlank { accountHint.trim() }
        if (resolvedAccount.isBlank()) {
            throw IOException("微信认证已通过，但未能识别学号，请改用网页登录或密码登录")
        }
        sessions[resolvedAccount] = bundle
        return SsoLoginResult(
            account = resolvedAccount,
            cookiesJson = bundle.jar.exportJson(),
            seededServices = seed.seededServices,
        )
    }

    /** 网页 / WebVPN / 短信 WebView 登录完成：导入 CookieManager 会话并一键补全 SSO 换票链。 */
    fun completeWebViewLogin(
        domainCookies: Map<String, String>,
        baseUrl: String = defaultBaseUrl,
        accountHint: String = "",
    ): SsoLoginResult {
        val base = normalizeBase(baseUrl)
        val bundle = newSessionBundle()
        bundle.jar.importRawDomainCookies(domainCookies)
        if (bundle.jar.isEmpty()) {
            throw IOException("未读取到登录 Cookie，请确认已在网页中完成登录后再点击同步")
        }

        val seed = seedSsoSessions(
            http = bundle.client,
            base = base,
            accountHint = accountHint,
            password = "",
        )
        val resolvedAccount = seed.discoveredAccount.ifBlank { accountHint.trim() }
        if (resolvedAccount.isBlank()) {
            throw IOException("尚未完成教务认证（未识别到学号），请在网页完成登录后重试")
        }
        sessions[resolvedAccount] = bundle
        return SsoLoginResult(
            account = resolvedAccount,
            cookiesJson = bundle.jar.exportJson(),
            seededServices = seed.seededServices,
        )
    }

    /** 在已有会话基础上重新一键种全门户 / 正方 / 学工 / 体育馆 / WebVPN Cookie。 */
    fun refreshSsoChain(
        account: String,
        password: String = "",
        baseUrl: String = defaultBaseUrl,
    ): List<String> {
        val cleanAccount = account.trim()
        require(cleanAccount.isNotEmpty()) { "账号不能为空" }
        val base = normalizeBase(baseUrl)
        return withSession(cleanAccount, password, base) { http ->
            seedSsoSessions(http, base, cleanAccount, password).seededServices
        }
    }

    fun fetchSchedule(
        account: String,
        password: String = "",
        year: Int,
        term: Int,
        wantTermStart: Boolean = false,
        wantBirthday: Boolean = false,
        baseUrl: String = defaultBaseUrl,
    ): FetchResult {
        val cleanAccount = account.trim()
        require(cleanAccount.isNotEmpty()) { "账号不能为空" }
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
        password: String = "",
        year: Int? = null,
        term: Int? = null,
        baseUrl: String = defaultBaseUrl,
    ): List<GradeItem> {
        val cleanAccount = account.trim()
        require(cleanAccount.isNotEmpty()) { "账号不能为空" }
        val base = normalizeBase(baseUrl)

        return withSession(cleanAccount, password, base) { http ->
            val form = termQueryForm(year, term)
            val resp = httpPost(http, "$base/cjcx/cjcx_cxDgXscj.html?doType=query&gnmkdm=N305005", form, ajax = true)
            val trimmed = resp.body.trimStart()
            if (!trimmed.startsWith("{")) throw SessionExpiredException("教务会话已失效")
            parseGrades(JSONObject(trimmed))
        }
    }

    /** 查询指定学期的个人考试安排，包含各考试批次。 */
    fun fetchExams(
        account: String,
        password: String = "",
        year: Int,
        term: Int,
        baseUrl: String = defaultBaseUrl,
    ): List<ExamItem> {
        val cleanAccount = account.trim()
        require(cleanAccount.isNotEmpty()) { "账号不能为空" }
        val base = normalizeBase(baseUrl)

        return withSession(cleanAccount, password, base) { http ->
            val url = "$base/kwgl/kscx_cxXsksxxIndex.html?doType=query&gnmkdm=N358105"
            val resp = httpPost(http, url, termQueryForm(year, term), ajax = true)
            val trimmed = resp.body.trimStart()
            if (!trimmed.startsWith("{")) throw SessionExpiredException("教务会话已失效")
            try {
                parseExams(JSONObject(trimmed))
            } catch (e: JSONException) {
                throw IOException("教务系统返回的考试数据无法解析，请稍后重试", e)
            }
        }
    }

    private fun termQueryForm(year: Int?, term: Int?): FormBody =
        FormBody.Builder()
            .add("xnm", year?.toString().orEmpty())
            .add("xqm", term?.let(::termToXqm).orEmpty())
            .add("_search", "false")
            .add("nd", System.currentTimeMillis().toString())
            .add("queryModel.showCount", "500")
            .add("queryModel.currentPage", "1")
            .add("queryModel.sortName", "")
            .add("queryModel.sortOrder", "asc")
            .add("time", "1")
            .build()

    /** 查询校区对应的教学楼列表与节次上限 */
    fun fetchCampusClassroomMeta(
        account: String,
        password: String = "",
        campusId: String,
        year: Int,
        term: Int,
        baseUrl: String = defaultBaseUrl,
    ): CampusClassroomMeta {
        val cleanAccount = account.trim()
        require(cleanAccount.isNotEmpty()) { "账号不能为空" }
        val base = normalizeBase(baseUrl)

        return withSession(cleanAccount, password, base) { http ->
            val form = FormBody.Builder()
                .add("xqh_id", campusId)
                .add("xnm", year.toString())
                .add("xqm", termToXqm(term))
                .build()
            val resp = httpPost(http, "$base/cdjy/cdjy_cxXqjc.html?gnmkdm=N2155", form, ajax = true)
            val trimmed = resp.body.trimStart()
            if (!trimmed.startsWith("{")) throw SessionExpiredException("教务会话已失效")
            parseCampusClassroomMeta(campusId, JSONObject(trimmed))
        }
    }

    /** 按校区 / 周次 / 星期 / 节次 / 教学楼查询空闲教室 */
    fun fetchEmptyClassrooms(
        account: String,
        password: String = "",
        query: EmptyClassroomQuery,
        baseUrl: String = defaultBaseUrl,
    ): List<EmptyClassroom> {
        val cleanAccount = account.trim()
        require(cleanAccount.isNotEmpty()) { "账号不能为空" }
        require(query.periods.isNotEmpty()) { "请至少选择一个节次" }
        val base = normalizeBase(baseUrl)

        return withSession(cleanAccount, password, base) { http ->
            val collected = LinkedHashMap<String, EmptyClassroom>()
            var rawFetched = 0
            var page = 1
            while (page <= MAX_EMPTY_ROOM_PAGES) {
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
                    .add("queryModel.showCount", EMPTY_ROOM_PAGE_SIZE.toString())
                    .add("queryModel.currentPage", page.toString())
                    .add("queryModel.sortName", "cdbh")
                    .add("queryModel.sortOrder", "asc")
                    .add("time", "1")
                    .build()
                val resp = httpPost(http, "$base/cdjy/cdjy_cxKxcdlb.html?doType=query&gnmkdm=N2155", form, ajax = true)
                val trimmed = resp.body.trimStart()
                if (!trimmed.startsWith("{")) throw SessionExpiredException("教务会话已失效")
                val root = JSONObject(trimmed)
                val rawCount = root.optJSONArray("items")?.length() ?: 0
                rawFetched += rawCount
                for (room in parseEmptyClassrooms(root)) {
                    if (room.id !in collected) collected[room.id] = room
                }
                val totalResult = root.optString("totalResult").trim().toIntOrNull() ?: root.optInt("totalResult", 0)
                if (rawCount == 0 || totalResult <= rawFetched) break
                page++
            }
            collected.values.sortedWith(compareBy<EmptyClassroom> { it.building }.thenBy { it.name })
        }
    }

    private fun <T> withSession(
        account: String,
        password: String,
        base: String,
        block: (OkHttpClient) -> T,
    ): T {
        val existing = sessions[account]
        if (existing != null) {
            return try {
                block(existing.client)
            } catch (authErr: AuthenticationException) {
                throw authErr
            } catch (expired: SessionExpiredException) {
                invalidateSession(account)
                if (password.isBlank()) {
                    throw IOException("当前扫码/网页登录态已过期，请重新登录（${expired.message ?: "会话失效"}）")
                }
                val fresh = loginAndStore(account, password, base)
                block(fresh.client)
            }
        }
        if (password.isBlank()) {
            throw IOException("当前未保存密码且登录态已失效，请重新登录")
        }
        val fresh = loginAndStore(account, password, base)
        return block(fresh.client)
    }

    private fun loginAndStore(account: String, password: String, base: String): SessionBundle {
        val bundle = newSessionBundle()
        login(bundle.client, base, account, password)
        sessions[account] = bundle
        return bundle
    }

    private fun newSessionBundle(): SessionBundle {
        val jar = InMemoryCookieJar()
        val client = (clientBuilder?.invoke() ?: SharedHttpClient.newBuilder())
            .cookieJar(jar)
            .followRedirects(true)
            .followSslRedirects(true)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS)
            .build()
        return SessionBundle(client, jar)
    }

    private fun login(http: OkHttpClient, base: String, account: String, password: String) {
        // 针对默认石铁大域名：优先直连 HTTPS CAS + WebProxy 通道（外网流量 / 校园网双通），再回退直连教务入口
        if (isDefaultStduHost(base)) {
            val casEntryUrl = "$CAS_LOGIN_URL?service=https%3A%2F%2Fwebproxy.stdu.edu.cn%2Fwengine-auth%2Flogin%3Fcas_login%3Dtrue"
            val directCasError = try {
                val casResp = httpGet(http, casEntryUrl)
                if (isCasPage(casResp.finalUrl, casResp.body)) {
                    submitCasLogin(http, casResp.finalUrl, casResp.body, account, password)
                    seedSsoSessions(http, base, account, password)
                    return
                }
                null
            } catch (e: AuthenticationException) {
                // 账号密码错误 / 触发验证码等认证拒绝直接抛出，绝不回退二次提交
                throw e
            } catch (e: Throwable) {
                e
            }
            // 回退到 $base/xtgl/login_slogin.html（覆盖校园网内直出正方登录表单的场景）
            try {
                loginFromBaseEntry(http, base, account, password)
                return
            } catch (fallbackErr: Throwable) {
                throw fallbackErr.takeIf { !it.message.isNullOrBlank() } ?: (directCasError ?: fallbackErr)
            }
        }
        loginFromBaseEntry(http, base, account, password)
    }

    private fun loginFromBaseEntry(http: OkHttpClient, base: String, account: String, password: String) {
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
            throw IOException("当前网络受限，无法访问教务系统（可切换微信扫码或网页/WebVPN 登录）")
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
        submitCasLogin(http, casUrl, casHtml, account, password)
        seedSsoSessions(http, base, account, password)
    }

    private data class SsoSeedResult(
        val seededServices: List<String>,
        val discoveredAccount: String,
    )

    /**
     * 拿到 CAS 会话后，一键打通 WebProxy / 正方教务 / 门户 / 学工 / 体育馆 Cookie。
     * 其中正方教务为必选验证项，其余服务为尽力种票（外网偶发人机校验时自动跳过不阻塞登录）。
     */
    private fun seedSsoSessions(
        http: OkHttpClient,
        base: String,
        accountHint: String,
        password: String,
    ): SsoSeedResult {
        val seeded = mutableListOf<String>()
        val isStdu = isDefaultStduHost(base)

        // 1) WebProxy / WebVPN（外网打通所有校内反代入口的关键票据）
        if (isStdu) {
            try {
                val wpResp = httpGet(http, SSO_WEBPROXY_URL)
                if (!isCasPage(wpResp.finalUrl, wpResp.body) && !isHumanVerifyPage(wpResp.finalUrl, wpResp.body)) {
                    seeded += "WebVPN"
                }
            } catch (_: Exception) {
            }
        }

        // 2) 正方教务 SSO 换票（必选）
        val ssoResp = httpGet(http, "$base/sso/zfiotlogin")
        val ssoHtml = ssoResp.body
        val zfOk = ssoResp.finalUrl.encodedPath.contains("index_initMenu") ||
            (accountHint.isNotBlank() && ssoHtml.contains(accountHint)) ||
            ssoHtml.contains("退出") ||
            ssoHtml.contains("sessionUserKey")
        if (zfOk) {
            seeded += "正方教务"
        } else if (password.isNotBlank() &&
            (ssoHtml.contains("id=\"csrftoken\"", ignoreCase = true) ||
                ssoHtml.contains("name=\"csrftoken\"", ignoreCase = true))
        ) {
            loginViaZfsoftDirect(http, base, ssoHtml, accountHint, password)
            seeded += "正方教务"
        } else {
            throw IOException("教务系统单点登录未完成，请确认已完成统一身份认证后重试")
        }

        val discovered = accountHint.trim().ifBlank { discoverStudentId(http, base, ssoHtml) }

        // 3) 顺手种全门户 / 学工 / 体育馆 Cookie（短超时、尽力而为，不阻塞教务主流程）
        if (isStdu) {
            val quickHttp = http.newBuilder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(6, TimeUnit.SECONDS)
                .callTimeout(8, TimeUnit.SECONDS)
                .build()
            val extraTargets = listOf(
                "门户" to SSO_PORTAL_URL,
                "学工" to SSO_XGXT_URL,
                "体育馆" to SSO_GYM_URL,
            )
            for ((label, url) in extraTargets) {
                try {
                    val r = httpGet(quickHttp, url)
                    if (!isCasPage(r.finalUrl, r.body) && !isHumanVerifyPage(r.finalUrl, r.body)) {
                        seeded += label
                    }
                } catch (_: Exception) {
                }
            }
        }

        return SsoSeedResult(seededServices = seeded, discoveredAccount = discovered)
    }

    /** 微信扫码或网页登录后自动从正方首页/个人信息页/课表接口反查学号。 */
    private fun discoverStudentId(http: OkHttpClient, base: String, indexHtml: String): String {
        extractStudentIdFromHtml(indexHtml)?.let { return it }
        try {
            val infoHtml = httpGet(http, "$base/xsxxxggl/xsgrxxwh_cxXsgrxx.html?gnmkdm=N100801&layout=default").body
            extractStudentIdFromHtml(infoHtml)?.let { return it }
        } catch (_: Exception) {
        }
        try {
            val term = TermCalculator.autoTerm()
            val kb = postScheduleJson(http, base, term.xnm, term.term)
            val xh = kb.optJSONObject("xsxx")?.optString("XH").orEmpty().trim()
            if (xh.isNotBlank()) return xh
        } catch (_: Exception) {
        }
        return ""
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
        val tip = extractZfsoftError(html)
        if (tip.isNotBlank()) {
            throw AuthenticationException(tip)
        }
        val stillOnLoginPage = (resp.finalUrl.encodedPath.contains("login_slogin", ignoreCase = true) ||
            extractAttr(html, CSRF_REGEX) != null) &&
            html.contains("name=\"yhm\"", ignoreCase = true)
        if (stillOnLoginPage && !html.contains("index_initMenu") && !html.contains("退出")) {
            throw AuthenticationException("教务系统登录失败，请检查账号和密码")
        }
        if (html.contains("value=\"$account\"") || html.contains("index_initMenu") || html.contains("退出")) {
            return
        }
        throw AuthenticationException("教务系统登录失败，请检查账号和密码")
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
            throw SessionExpiredException("教务会话已失效")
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

    internal data class HttpResult(val finalUrl: HttpUrl, val code: Int, val body: String)

    private fun httpGet(http: OkHttpClient, url: String): HttpResult = Companion.httpGet(http, url)

    private fun httpPost(http: OkHttpClient, url: String, form: FormBody, ajax: Boolean = false): HttpResult =
        Companion.httpPost(http, url, form, ajax)

    private fun isCasPage(url: HttpUrl, html: String): Boolean = Companion.isCasPage(url, html)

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

    internal class InMemoryCookieJar : CookieJar {
        private val store = ArrayList<Cookie>()

        @Synchronized
        fun isEmpty(): Boolean = store.isEmpty()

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

        @Synchronized
        fun exportJson(): String {
            val now = System.currentTimeMillis()
            store.removeAll { it.expiresAt <= now }
            val arr = JSONArray()
            for (c in store) {
                arr.put(
                    JSONObject()
                        .put("name", c.name)
                        .put("value", c.value)
                        .put("domain", c.domain)
                        .put("path", c.path)
                        .put("expiresAt", c.expiresAt)
                        .put("secure", c.secure)
                        .put("httpOnly", c.httpOnly)
                        .put("hostOnly", c.hostOnly)
                )
            }
            return arr.toString()
        }

        @Synchronized
        fun importJson(raw: String) {
            if (raw.isBlank()) return
            val now = System.currentTimeMillis()
            val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val name = obj.optString("name")
                val value = obj.optString("value")
                val domain = obj.optString("domain")
                if (name.isBlank() || domain.isBlank()) continue
                val expiresAt = obj.optLong("expiresAt", now + 7L * 86_400_000L)
                if (expiresAt <= now) continue
                val builder = Cookie.Builder()
                    .name(name)
                    .value(value)
                    .path(obj.optString("path", "/").ifBlank { "/" })
                    .expiresAt(expiresAt)
                if (obj.optBoolean("hostOnly", false)) builder.hostOnlyDomain(domain) else builder.domain(domain)
                if (obj.optBoolean("secure", false)) builder.secure()
                if (obj.optBoolean("httpOnly", false)) builder.httpOnly()
                val cookie = runCatching { builder.build() }.getOrNull() ?: continue
                store.removeAll { it.name == cookie.name && it.domain == cookie.domain && it.path == cookie.path }
                store.add(cookie)
            }
        }

        @Synchronized
        fun importRawDomainCookies(domainCookies: Map<String, String>) {
            val expiresAt = System.currentTimeMillis() + 7L * 86_400_000L
            for ((urlStr, cookieHeader) in domainCookies) {
                val url = urlStr.toHttpUrlOrNull() ?: continue
                val host = url.host
                for (pair in cookieHeader.split(";")) {
                    val eq = pair.indexOf('=')
                    if (eq <= 0) continue
                    val name = pair.substring(0, eq).trim()
                    val value = pair.substring(eq + 1).trim()
                    if (name.isBlank()) continue
                    val cookie = runCatching {
                        Cookie.Builder()
                            .name(name)
                            .value(value)
                            .domain(host)
                            .path("/")
                            .expiresAt(expiresAt)
                            .build()
                    }.getOrNull() ?: continue
                    store.removeAll { it.name == cookie.name && it.domain == cookie.domain && it.path == cookie.path }
                    store.add(cookie)
                }
            }
        }
    }

    companion object {
        private const val EMPTY_ROOM_PAGE_SIZE = 500
        private const val MAX_EMPTY_ROOM_PAGES = 5

        const val DEFAULT_STDU_BASE = "https://jw.stdu.edu.cn"
        const val CAS_LOGIN_URL = "https://cas.stdu.edu.cn/cas/login"
        const val SSO_WEBPROXY_URL = "https://webproxy.stdu.edu.cn/wengine-auth/login?cas_login=true"
        const val SSO_WEBVPN_URL = "https://webvpn.stdu.edu.cn/login?cas_login=true"
        const val SSO_PORTAL_URL = "https://portal.stdu.edu.cn/application-center"
        const val SSO_JW_URL = "https://jw.stdu.edu.cn/sso/zfiotlogin"
        const val SSO_XGXT_URL = "https://xgxt.stdu.edu.cn/zftal-xgxt-web/teacher/xtgl/index/check.zf"
        const val SSO_GYM_URL = "https://order-tyb.stdu.edu.cn/wxh5"
        const val WECHAT_QRCONNECT_URL =
            "https://open.weixin.qq.com/connect/qrconnect?appid=wxf876ee107c773775&redirect_uri=https%3A%2F%2Fcas.stdu.edu.cn%2Fcas%2Flogin%3Fclient_name%3DWeiXinClient&response_type=code&scope=snsapi_login"

        internal fun isDefaultStduHost(base: String): Boolean {
            val host = base.toHttpUrlOrNull()?.host.orEmpty()
            return host.endsWith(".stdu.edu.cn", ignoreCase = true) || host.equals("stdu.edu.cn", ignoreCase = true)
        }

        internal fun isHumanVerifyPage(url: HttpUrl, body: String): Boolean =
            url.encodedPath.contains("human-verify", ignoreCase = true) ||
                body.contains("wengine-auth/human-verify", ignoreCase = true)

        internal fun extractWeChatUuid(html: String): String? =
            Regex("""qrcode/([A-Za-z0-9_-]{8,})""").find(html)?.groupValues?.getOrNull(1)

        internal fun parseWeChatPollBody(body: String): WeChatPollResult {
            val errCode = Regex("""wx_errcode\s*=\s*(\d+)""").find(body)?.groupValues?.getOrNull(1)?.toIntOrNull()
                ?: return WeChatPollResult.Waiting
            val wxCode = Regex("""wx_code\s*=\s*['"]([^'"]*)['"]""").find(body)?.groupValues?.getOrNull(1).orEmpty()
            return when (errCode) {
                405 -> if (wxCode.isNotBlank()) WeChatPollResult.Confirmed(wxCode) else WeChatPollResult.Error("微信未返回授权码")
                404 -> WeChatPollResult.Scanned
                408 -> WeChatPollResult.Waiting
                402 -> WeChatPollResult.Expired
                403 -> WeChatPollResult.Cancelled
                else -> WeChatPollResult.Error("微信扫码返回异常状态（$errCode）")
            }
        }

        internal fun extractStudentIdFromHtml(html: String): String? {
            if (html.isBlank()) return null
            val patterns = listOf(
                Regex("""id=["']sessionUserKey["'][^>]*value=["']([A-Za-z0-9]{6,16})["']""", RegexOption.IGNORE_CASE),
                Regex("""value=["']([A-Za-z0-9]{6,16})["'][^>]*id=["']sessionUserKey["']""", RegexOption.IGNORE_CASE),
                Regex("""id=["'](?:col_)?xh["'][^>]*>\s*([A-Za-z0-9]{6,16})\s*<""", RegexOption.IGNORE_CASE),
                Regex("""(?:id|name)=["']xh["'][^>]*value=["']([A-Za-z0-9]{6,16})["']""", RegexOption.IGNORE_CASE),
                Regex("""[?&]su=([A-Za-z0-9]{6,16})"""),
            )
            for (p in patterns) {
                p.find(html)?.groupValues?.getOrNull(1)?.takeIf { it.any(Char::isDigit) }?.let { return it }
            }
            return null
        }

        internal const val BROWSER_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

        internal fun isCasPage(url: HttpUrl, html: String): Boolean =
            url.host.contains("cas.", ignoreCase = true) ||
                html.contains("name=\"execution\"", ignoreCase = true) ||
                html.contains("id=\"fm1\"", ignoreCase = true)

        internal fun httpGet(http: OkHttpClient, url: String): HttpResult {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", BROWSER_UA)
                .header("Accept", "text/html,application/xhtml+xml,application/json;q=0.9,*/*;q=0.8")
                .get()
                .build()
            return execute(http, req)
        }

        internal fun httpPost(http: OkHttpClient, url: String, form: FormBody, ajax: Boolean = false): HttpResult {
            val builder = Request.Builder()
                .url(url)
                .header("User-Agent", BROWSER_UA)
                .header("Accept", if (ajax) "application/json, text/javascript, */*; q=0.01" else "text/html,application/xhtml+xml,application/json;q=0.9,*/*;q=0.8")
                .post(form)
            if (ajax) builder.header("X-Requested-With", "XMLHttpRequest")
            return execute(http, builder.build())
        }

        internal fun execute(http: OkHttpClient, req: Request): HttpResult {
            http.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (resp.code == 401) {
                    throw SessionExpiredException("教务会话已失效（HTTP 401）")
                }
                if (resp.code == 483 || resp.code == 403) {
                    if (body.contains("wengine-auth-failed", ignoreCase = true) || body.contains("访问策略禁止")) {
                        throw IOException("校园网关拒绝了当前 IP（403），请关闭影响校园域名的代理或切换至校园网后重试")
                    }
                }
                if (!resp.isSuccessful && resp.code !in 300..399) {
                    throw IOException("系统暂时不可用（HTTP ${resp.code}）")
                }
                return HttpResult(resp.request.url, resp.code, body)
            }
        }

        /** 提交 cas.stdu.edu.cn 统一身份认证登录表单，供教务 / 门户 / 图书馆 OPAC 共用。 */
        internal fun submitCasLogin(
            http: OkHttpClient,
            casUrl: HttpUrl,
            casHtml: String,
            account: String,
            password: String,
        ): HttpResult {
            val execution = extractAttr(casHtml, EXECUTION_REGEX)
                ?: throw IOException("统一身份认证页面缺少登录令牌，请稍后重试")

            val kaptchaUrl = casUrl.resolve("v2/getKaptchaStatus")
                ?: throw IOException("统一身份认证地址解析失败")
            val kaptchaStatus = httpGet(http, kaptchaUrl.toString()).body.trim().lowercase()
            if (kaptchaStatus == "true") {
                throw AuthenticationException("统一身份认证当前触发了验证码，请先在浏览器完成一次登录后重试")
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
                throw AuthenticationException(err.ifBlank { "统一身份认证登录失败，请检查学号或密码" })
            }
            return postResp
        }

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

        private fun cleanHtmlText(inner: String): String = inner
            .replace(Regex("<[^>]+>"), " ")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace(Regex("""\s+"""), " ")
            .trim()

        internal fun extractCasError(html: String): String {
            for (id in listOf("errormsg", "msg")) {
                val m = Regex(
                    """<([a-z0-9]+)\b[^>]*\bid\s*=\s*["']$id["'][^>]*>(.*?)</\1>""",
                    setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
                ).find(html) ?: continue
                val text = cleanHtmlText(m.groupValues[2])
                if (text.isNotBlank()) return text
            }
            return ""
        }

        internal fun extractZfsoftError(html: String): String {
            val m = Regex(
                """<([a-z0-9]+)\b[^>]*\bid\s*=\s*["']tips["'][^>]*>(.*?)</\1>""",
                setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
            ).find(html) ?: return ""
            return cleanHtmlText(m.groupValues[2])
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

        private fun flattenKbItems(array: JSONArray?, out: MutableList<JSONObject>) {
            if (array == null) return
            for (i in 0 until array.length()) {
                when (val item = array.opt(i)) {
                    is JSONObject -> out.add(item)
                    is JSONArray -> flattenKbItems(item, out)
                }
            }
        }

        internal fun parseSchedule(root: JSONObject, account: String, year: Int, term: Int): CachedSchedule {
            val xsxx = root.optJSONObject("xsxx") ?: JSONObject()
            val kbItems = ArrayList<JSONObject>()
            flattenKbItems(root.optJSONArray("kbList"), kbItems)

            val merged = LinkedHashMap<String, CourseBlock>(kbItems.size.coerceAtLeast(8))
            for (item in kbItems) {
                val name = item.optString("kcmc").trim()
                if (name.isBlank()) continue
                val day = item.optString("xqj").toIntOrNull() ?: item.optInt("xqj", -1)
                if (day !in 1..7) continue
                val weeksText = item.optString("zcd").trim()
                val weeks = parseWeeks(weeksText)
                if (weeks.isEmpty()) continue
                val rawSection = item.optString("jcs").trim().ifBlank { item.optString("jc").trim() }
                val sections = parseSections(rawSection)
                if (sections.isEmpty()) continue

                val place = item.optString("cdmc").trim()
                val teacher = item.optString("xm").trim()
                val campus = item.optString("xqmc").trim()
                val jxbmc = item.optString("jxbmc").trim()
                val cxbj = item.optString("cxbj").trim()
                val kcxz = item.optString("kcxzmc").trim().ifBlank { item.optString("kcxz").trim() }
                val isRetake = (cxbj == "1") || ("重修" in cxbj) || ("重修" in kcxz) || ("重修" in jxbmc)
                val className = if (isRetake && "重修" !in jxbmc) {
                    if (jxbmc.isNotEmpty()) "$jxbmc 重修" else "重修"
                } else {
                    jxbmc
                }

                for ((start, end) in sections) {
                    val b = CourseBlock(
                        name = name,
                        place = place,
                        teacher = teacher,
                        campus = campus,
                        dayOfWeek = day,
                        startPeriod = start,
                        endPeriod = end,
                        weeks = weeks,
                        weeksText = weeksText,
                        className = className,
                    )
                    // 同课程、同教学班、同时段条目合并周次与 weeksText；不同教学班或重修课保留独立条目
                    val key = "${b.name}|${b.dayOfWeek}|${b.startPeriod}|${b.endPeriod}|${b.place}|${b.teacher}|${b.className}"
                    val prev = merged[key]
                    merged[key] = if (prev == null) {
                        b
                    } else {
                        val combinedText = when {
                            prev.weeksText.isBlank() -> b.weeksText
                            b.weeksText.isBlank() || prev.weeksText == b.weeksText -> prev.weeksText
                            else -> "${prev.weeksText} ${b.weeksText}"
                        }
                        prev.copy(
                            weeks = (prev.weeks + b.weeks).distinct().sorted(),
                            weeksText = combinedText,
                        )
                    }
                }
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
                courses = merged.values.sortedWith(compareBy({ it.dayOfWeek }, { it.startPeriod }, { it.endPeriod }, { it.name })),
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

        internal fun parseExams(root: JSONObject): List<ExamItem> {
            fun JSONObject.field(vararg keys: String): String {
                for (key in keys) {
                    val raw = opt(key)
                    if (raw !is String && raw !is Number) continue
                    val text = cleanHtmlText(raw.toString())
                    if (text.isNotBlank() && !text.equals("null", ignoreCase = true)) return text
                }
                return ""
            }

            // 仅明确返回空列表时才清空本地安排，避免错误页、字段变更被显示为零场。
            val items = root.optJSONArray("items")
            if (items == null || !root.optBoolean("success", true) || root.optBoolean("error") ||
                root.optInt("totalResult") > items.length()
            ) {
                throw IOException("教务系统未返回完整的考试安排，请稍后重试")
            }
            val exams = ArrayList<ExamItem>(items.length())
            for (i in 0 until items.length()) {
                val item = items.optJSONObject(i) ?: continue
                val course = item.field("kcmc", "kskm")
                if (course.isBlank()) continue
                val time = item.field("kssj", "kssjd")
                val date = item.field("ksrq").let { extractNormalizedDate(it).ifBlank { it } }
                val includeDate = date.isNotBlank() && extractNormalizedDate(time).isBlank()
                exams += ExamItem(
                    courseName = course,
                    time = if (includeDate) "$date $time".trim() else time,
                    location = item.field("cdmc", "ksdd", "kscdmc"),
                    campus = item.field("cdxqmc", "xqmc"),
                    seat = item.field("zwh", "kszwh"),
                    examName = item.field("ksmc"),
                    method = item.field("ksfsmc", "ksfs", "khfsmc"),
                    note = item.field("bz", "ksbz"),
                )
            }
            if (items.length() != exams.size) {
                throw IOException("教务系统返回的考试数据无法解析，请稍后重试")
            }
            return exams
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

        /** "1-2" -> [(1,2)]；"3" -> [(3,3)]；"1-2,5-6" -> [(1,2), (5,6)]；"1-2-3" -> [(1,3)] */
        internal fun parseSections(section: String?): List<Pair<Int, Int>> {
            val text = section?.trim().orEmpty()
            if (text.isEmpty()) return emptyList()
            val numRegex = Regex("""\d+""")
            val out = ArrayList<Pair<Int, Int>>(2)
            for (part in text.split(',', '，', ';', '；', '、')) {
                val nums = numRegex.findAll(part).mapNotNull { it.value.toIntOrNull() }.filter { it > 0 }.toList()
                if (nums.isEmpty()) continue
                out.add(nums.min() to nums.max())
            }
            return out
        }
    }
}
