package top.kiespro.stdu.data.outing

import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import top.kiespro.stdu.data.academic.StduAcademicClient
import top.kiespro.stdu.data.network.PortalHumanVerifyException
import top.kiespro.stdu.data.network.SharedHttpClient
import java.io.IOException
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * 龙山校区外出登记（wcdj）客户端：
 * 1. 门户办事目录：`GET https://portal.stdu.edu.cn/api/service/all`（匿名可访问，按 `fwid` / `fwmc` 定位「外出登记」入口）
 * 2. 学工 SSO 鉴权：`GET https://xgxt.stdu.edu.cn/zftal-xgxt-web/teacher/xtgl/index/check.zf`（换取 `JSESSIONID`）
 * 3. 拉取表单定义与自动预填信息：`GET /zftal-xgxt-web/dynamic/form/group/wcdj/default.zf?dataId=xsxx|&wcdj|&sj`
 * 4. 提交外出登记：`POST /zftal-xgxt-web/form-manage/add/wcdj.zf`（`application/x-www-form-urlencoded`）
 * 5. 查询外出登记结果：`GET /zftal-xgxt-web/form-manage/result/wcdj.zf`
 */
class StduOutingClient(
    private val portalBaseUrl: String = DEFAULT_PORTAL_BASE,
    private val xgxtBaseUrl: String = DEFAULT_XGXT_BASE,
    private val clientBuilder: (() -> OkHttpClient.Builder)? = null,
    private val sharedClientProvider: ((String) -> OkHttpClient?)? = null,
) {
    private val fallbackSessions = ConcurrentHashMap<String, OkHttpClient>()

    fun invalidateSessions(account: String) {
        fallbackSessions.remove(account.trim())
    }

    /** 从门户 `/api/service/all` 定位「外出登记」办事条目（支持匿名直连）。 */
    fun fetchOutingServiceEntry(account: String = ""): PortalServiceItem? {
        val http = account.trim().takeIf { it.isNotBlank() }?.let { sharedClientProvider?.invoke(it) }
            ?: fallbackSessions.getOrPut(ANONYMOUS_KEY) { newSessionClient() }
        val url = "${portalBaseUrl.trimEnd('/')}/api/service/all"
        val res = StduAcademicClient.httpGet(http, url)
        val trimmed = res.body.trimStart()
        if (!trimmed.startsWith("{")) return null
        val root = runCatching { JSONObject(trimmed) }.getOrNull() ?: return null
        if (root.optInt("error_code", -1) != 0) return null
        return findOutingService(root)
    }

    /** 拉取龙山外出登记表单定义与学生自动预填信息（`xsjbxx` + `xswcxx`）。 */
    fun fetchFormDraft(
        account: String,
        password: String = "",
        now: LocalDateTime = LocalDateTime.now(),
    ): OutingFormDraft {
        val cleanAccount = account.trim()
        require(cleanAccount.isNotEmpty()) { "请先登录统一身份认证账号" }
        val http = sessionClientFor(cleanAccount)

        val formUrl = buildFormDefUrl(xgxtBaseUrl, "wcdj")
        val root = executeAuthedJsonGet(http, cleanAccount, password, formUrl, "外出登记表单")
        val dataObj = root.optJSONObject("data")
            ?: throw IOException("外出登记表单定义为空，请稍后重试")

        // 若表单定义声明了 formDataUrl，则补充拉取接口动态填充值（与前端 FormComponent initForm 一致）
        val formDataUrl = dataObj.optString("formDataUrl").trim()
        val dataId = dataObj.optString("dataId").trim().ifBlank { DEFAULT_DATA_ID }
        val dynamicValues: Map<String, String> = if (formDataUrl.isNotBlank()) {
            val resolvedUrl = resolveXgxtApiUrl(xgxtBaseUrl, formDataUrl).toHttpUrl().newBuilder()
                .addQueryParameter("dataId", dataId)
                .build()
                .toString()
            runCatching {
                val resp = StduAcademicClient.httpGet(http, resolvedUrl)
                val trimmed = resp.body.trimStart()
                if (trimmed.startsWith("{")) {
                    val obj = JSONObject(trimmed)
                    if (obj.optInt("code", -1) == 0) {
                        extractFlatMap(obj.optJSONObject("data"))
                    } else emptyMap()
                } else emptyMap()
            }.getOrDefault(emptyMap())
        } else {
            emptyMap()
        }

        return parseFormDraft(root, dynamicValues, now)
    }

    /** 提交龙山外出登记（自动校验时间范围 `06:00:00–21:59:59` 与返回晚于外出）。 */
    fun submitOuting(
        account: String,
        password: String = "",
        draft: OutingFormDraft,
        departTime: String,
        returnTime: String,
        reason: String,
        destination: String,
        now: LocalDateTime = LocalDateTime.now(),
    ): String {
        val cleanAccount = account.trim()
        require(cleanAccount.isNotEmpty()) { "请先登录统一身份认证账号" }

        val validationError = validateInputs(departTime, returnTime, reason, destination)
        if (validationError != null) {
            throw IllegalArgumentException(validationError)
        }

        val http = sessionClientFor(cleanAccount)
        val payload = buildSubmitParams(
            draft = draft,
            departTime = departTime.trim(),
            returnTime = returnTime.trim(),
            reason = reason.trim(),
            destination = destination.trim(),
            now = now,
        )
        val submitUrl = resolveXgxtApiUrl(xgxtBaseUrl, draft.saveUrl.ifBlank { DEFAULT_SAVE_PATH })

        val first = postFormUrlEncoded(http, submitUrl, payload)
        checkNotHumanVerify(first.finalUrl, first.body)
        parseSubmitResponseOrNull(first.body)?.let { return it }

        if (isSessionExpiredResponse(first.finalUrl, first.body)) {
            if (password.isBlank()) {
                throw IOException("学工会话未就绪，请点击「学工校验」刷新登录后重试")
            }
            loginXgxtViaCas(http, cleanAccount, password)
            val second = postFormUrlEncoded(http, submitUrl, payload)
            checkNotHumanVerify(second.finalUrl, second.body)
            return parseSubmitResponseOrThrow(second.body)
        }

        return parseSubmitResponseOrThrow(first.body)
    }

    /** 查询个人历史外出登记记录（`/form-manage/result/wcdj.zf`）。 */
    fun fetchRecentRecords(
        account: String,
        password: String = "",
        currentPage: Int = 1,
        showCount: Int = 15,
    ): List<OutingRecord> {
        val cleanAccount = account.trim()
        require(cleanAccount.isNotEmpty()) { "请先登录统一身份认证账号" }
        val http = sessionClientFor(cleanAccount)
        val url = "${xgxtBaseUrl.trimEnd('/')}$XGXT_CONTEXT/form-manage/result/wcdj.zf".toHttpUrl().newBuilder()
            .addQueryParameter("currentPage", currentPage.coerceAtLeast(1).toString())
            .addQueryParameter("showCount", showCount.coerceIn(1, 50).toString())
            .build()
            .toString()
        val root = executeAuthedJsonGet(http, cleanAccount, password, url, "外出登记记录")
        return parseResultRecords(root)
    }

    private fun executeAuthedJsonGet(
        http: OkHttpClient,
        account: String,
        password: String,
        url: String,
        label: String,
    ): JSONObject {
        val first = StduAcademicClient.httpGet(http, url)
        checkNotHumanVerify(first.finalUrl, first.body)
        parseXgxtJsonOrNull(first.body)?.let { return it }

        if (isSessionExpiredResponse(first.finalUrl, first.body)) {
            if (password.isBlank()) {
                throw IOException("学工会话未就绪，请点击「学工校验」刷新登录后重试")
            }
            loginXgxtViaCas(http, account, password)
            val second = StduAcademicClient.httpGet(http, url)
            checkNotHumanVerify(second.finalUrl, second.body)
            return parseXgxtJsonOrThrow(second.body, label)
        }
        return parseXgxtJsonOrThrow(first.body, label)
    }

    private fun loginXgxtViaCas(http: OkHttpClient, account: String, password: String) {
        val entryUrl = "${xgxtBaseUrl.trimEnd('/')}$XGXT_CONTEXT/teacher/xtgl/index/check.zf"
        val entry = StduAcademicClient.httpGet(http, entryUrl)
        checkNotHumanVerify(entry.finalUrl, entry.body)
        if (StduAcademicClient.isCasPage(entry.finalUrl, entry.body)) {
            val afterCas = StduAcademicClient.submitCasLogin(http, entry.finalUrl, entry.body, account, password)
            checkNotHumanVerify(afterCas.finalUrl, afterCas.body)
        }
    }

    private fun postFormUrlEncoded(
        http: OkHttpClient,
        url: String,
        params: Map<String, String>,
    ): StduAcademicClient.HttpResult {
        val formBuilder = FormBody.Builder()
        params.forEach { (k, v) -> formBuilder.add(k, v) }
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", StduAcademicClient.BROWSER_UA)
            .header("Accept", "application/json, text/plain, */*")
            .header("X-Requested-With", "XMLHttpRequest")
            .header("Origin", xgxtBaseUrl.trimEnd('/'))
            .header("Referer", "${xgxtBaseUrl.trimEnd('/')}/information/1/wcdj")
            .post(formBuilder.build())
            .build()
        return StduAcademicClient.execute(http, req)
    }

    private fun sessionClientFor(account: String): OkHttpClient =
        sharedClientProvider?.invoke(account)
            ?: fallbackSessions.getOrPut(account) { newSessionClient() }

    private fun newSessionClient(): OkHttpClient =
        (clientBuilder?.invoke() ?: SharedHttpClient.newBuilder())
            .cookieJar(StduAcademicClient.InMemoryCookieJar())
            .followRedirects(true)
            .followSslRedirects(true)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS)
            .build()

    private fun checkNotHumanVerify(url: HttpUrl, body: String) {
        if (url.encodedPath.contains("human-verify", ignoreCase = true) ||
            body.contains("wengine-auth/human-verify", ignoreCase = true)
        ) {
            throw PortalHumanVerifyException("外网访问学工系统触发人机校验，请点击「学工校验」完成验证后重试")
        }
    }

    private fun isSessionExpiredResponse(url: HttpUrl, body: String): Boolean {
        if (StduAcademicClient.isCasPage(url, body)) return true
        val trimmed = body.trimStart()
        if (!trimmed.startsWith("{")) return true
        val obj = runCatching { JSONObject(trimmed) }.getOrNull() ?: return true
        val code = obj.optInt("code", Int.MIN_VALUE)
        val msg = obj.optString("msg").trim()
        return code == 401 || code == 403 || code == -4 || msg.contains("登录") || msg.contains("超时")
    }

    companion object {
        const val DEFAULT_PORTAL_BASE = "https://portal.stdu.edu.cn"
        const val DEFAULT_XGXT_BASE = "https://xgxt.stdu.edu.cn"
        const val XGXT_CONTEXT = "/zftal-xgxt-web"
        const val DEFAULT_SAVE_PATH = "/form-manage/add/wcdj.zf"
        const val DEFAULT_DATA_ID = "xsxx|&wcdj|&sj"
        const val OUTING_SERVICE_FWID = "d0c31488770a4f77acd5155e8fdff1a7"
        private const val ANONYMOUS_KEY = "__anonymous__"

        /** 实测表单硬校验正则：仅允许 06:00:00 至 21:59:59 */
        private val TIME_REGEX = Regex("""^(0[6-9]|1\d|2[0-1]):[0-5]\d:[0-5]\d$""")
        private val DATE_TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.US)
        private val TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.US)

        private val HIDDEN_OPTIONAL_KEYS = listOf("jtgj", "lxr", "lxdh", "fj")

        /** 校验外出登记 4 项必填用户输入（与服务端实测硬规则一致）。 */
        fun validateInputs(
            departTime: String,
            returnTime: String,
            reason: String,
            destination: String,
        ): String? {
            val d = departTime.trim()
            val r = returnTime.trim()
            if (!TIME_REGEX.matches(d)) {
                return "外出时间仅允许 06:00:00–21:59:59（超过 22:00 请走请假申请）"
            }
            if (!TIME_REGEX.matches(r)) {
                return "预计返回时间仅允许 06:00:00–21:59:59（超过 22:00 请走请假申请）"
            }
            val start = runCatching { LocalTime.parse(d, TIME_FORMATTER) }.getOrNull()
                ?: return "外出时间格式无效"
            val end = runCatching { LocalTime.parse(r, TIME_FORMATTER) }.getOrNull()
                ?: return "预计返回时间格式无效"
            if (!end.isAfter(start)) {
                return "预计返回时间必须晚于外出时间"
            }
            if (reason.trim().isEmpty()) {
                return "请输入外出事由"
            }
            if (destination.trim().isEmpty()) {
                return "请输入外出地点"
            }
            return null
        }

        internal fun buildFormDefUrl(baseUrl: String, bizCode: String): String =
            "${baseUrl.trimEnd('/')}$XGXT_CONTEXT/dynamic/form/group/$bizCode/default.zf".toHttpUrl().newBuilder()
                .addQueryParameter("dataId", "xsxx|&$bizCode|&sj")
                .build()
                .toString()

        internal fun resolveXgxtApiUrl(baseUrl: String, path: String): String {
            val clean = path.trim()
            if (clean.startsWith("http://") || clean.startsWith("https://")) return clean
            val root = baseUrl.trimEnd('/')
            return when {
                clean.startsWith("$XGXT_CONTEXT/") -> "$root$clean"
                clean.startsWith("/") -> "$root$XGXT_CONTEXT$clean"
                else -> "$root$XGXT_CONTEXT/$clean"
            }
        }

        /** 按 fwid 或 fwmc/fwdz 从门户 188 项办事 JSON 定位「外出登记」。 */
        internal fun findOutingService(root: JSONObject): PortalServiceItem? {
            val arr = root.optJSONArray("data") ?: return null
            var fallbackByName: PortalServiceItem? = null
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val fwid = obj.optString("fwid").trim()
                val fwmc = obj.optString("fwmc").trim()
                val fwdz = obj.optString("fwdz").trim()
                val item = PortalServiceItem(
                    fwid = fwid,
                    fwmc = fwmc,
                    fwmcyw = obj.optString("fwmcyw").trim(),
                    fwdz = fwdz,
                    fwlb = obj.optString("fwlbmcs").trim(),
                    slbm = obj.optString("slbmmcs").trim(),
                )
                if (fwid.equals(OUTING_SERVICE_FWID, ignoreCase = true) || fwdz.endsWith("/information/1/wcdj")) {
                    return item
                }
                if (fwmc == "外出登记") {
                    fallbackByName = item
                }
            }
            return fallbackByName
        }

        /** 解析 `/dynamic/form/group/wcdj/default.zf` 响应并合并 `formDataUrl` 动态值。 */
        internal fun parseFormDraft(
            root: JSONObject,
            dynamicValues: Map<String, String> = emptyMap(),
            now: LocalDateTime = LocalDateTime.now(),
        ): OutingFormDraft {
            val data = root.optJSONObject("data") ?: JSONObject()
            val formCode = data.optString("formCode").trim().ifBlank { "wcdj" }
            val formId = data.optString("formId").trim()
            val rawSaveUrl = data.optString("saveUrl").trim().ifBlank { DEFAULT_SAVE_PATH }
            val saveUrl = rawSaveUrl.replace("{bizCode}", formCode)

            val submitFields = LinkedHashMap<String, String>()
            val displayFields = LinkedHashMap<String, String>()
            val groups = data.optJSONArray("groupFields") ?: JSONArray()

            for (g in 0 until groups.length()) {
                val group = groups.optJSONObject(g) ?: continue
                val fields = group.optJSONArray("fields") ?: continue
                for (f in 0 until fields.length()) {
                    val field = fields.optJSONObject(f) ?: continue
                    val code = field.optString("fieldCode").trim()
                    if (code.isBlank()) continue
                    val showType = field.optString("showType").trim()
                    if (showType == "empty") continue

                    val editType = field.optString("editType").trim()
                    var value = dynamicValues[code] ?: jsonScalarToString(field.opt("defaultValue"))
                    if (value.equals("now", ignoreCase = true)) {
                        value = when (editType) {
                            "time" -> now.format(TIME_FORMATTER)
                            else -> now.format(DATE_TIME_FORMATTER)
                        }
                    }

                    // 读取可读展示名：优先 defaultLabel，其次 options 匹配，再次动态接口中的同名 label（如 bmdm -> bm）
                    val label = extractDefaultLabel(field)
                        ?: findOptionLabel(field.opt("options"), value)
                        ?: dynamicValues[code.removeSuffix("dm")]
                        ?: value

                    submitFields[code] = value
                    if (label.isNotBlank()) {
                        displayFields[code] = label
                    }
                }
            }

            // 补齐实测抓包中存在但可能未出现在 groupFields 的隐藏空字段
            for (k in HIDDEN_OPTIONAL_KEYS) {
                submitFields.putIfAbsent(k, "")
            }
            if (submitFields["sqsj"].isNullOrBlank()) {
                submitFields["sqsj"] = now.format(DATE_TIME_FORMATTER)
            }

            val warmTip = submitFields["wxts"].orEmpty().ifBlank {
                "龙山校区当日外出需要当天通过外出登记进行报备；如外出返回时间超过当天22时请使用请假申请。（报备之后自动获得龙山及校本部门禁权限）"
            }
            val leaveUrl = submitFields["qjsq"].orEmpty().ifBlank { OutingFormDraft.DEFAULT_LEAVE_APPLY_URL }

            return OutingFormDraft(
                formCode = formCode,
                formId = formId,
                saveUrl = saveUrl,
                submitFields = submitFields,
                displayFields = displayFields,
                warmTip = warmTip,
                leaveApplyUrl = leaveUrl,
                loadedAt = System.currentTimeMillis(),
            )
        }

        /** 组装提交 `POST /form-manage/add/wcdj.zf` 的全字段参数（与实测抓包完全一致）。 */
        internal fun buildSubmitParams(
            draft: OutingFormDraft,
            departTime: String,
            returnTime: String,
            reason: String,
            destination: String,
            now: LocalDateTime = LocalDateTime.now(),
        ): Map<String, String> {
            val params = LinkedHashMap<String, String>()
            params.putAll(draft.submitFields)
            if (params["sqsj"].isNullOrBlank()) {
                params["sqsj"] = now.format(DATE_TIME_FORMATTER)
            }
            params["wcsj"] = departTime
            params["fhsj"] = returnTime
            params["wcly"] = reason
            params["xxdz"] = destination
            for (k in HIDDEN_OPTIONAL_KEYS) {
                params.putIfAbsent(k, "")
            }
            return params
        }

        internal fun parseResultRecords(root: JSONObject): List<OutingRecord> {
            val data = root.optJSONObject("data")
            val arr = data?.optJSONArray("items")
                ?: data?.optJSONArray("list")
                ?: data?.optJSONArray("rows")
                ?: root.optJSONArray("data")
                ?: return emptyList()

            val out = ArrayList<OutingRecord>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = firstNonBlank(obj, "ID", "id", "dataId")
                val createTime = firstNonBlank(obj, "CREATE_TIME", "create_time", "cjsj", "sqsj")
                val applyTime = firstNonBlank(obj, "sqsj", "SQSJ", "CREATE_TIME")
                val departTime = firstNonBlank(obj, "wcsj", "WCSJ")
                val returnTime = firstNonBlank(obj, "fhsj", "FHSJ")
                val reason = firstNonBlank(obj, "wcly", "WCLY")
                val destination = firstNonBlank(obj, "xxdz", "XXDZ")
                if (departTime.isBlank() && reason.isBlank() && createTime.isBlank()) continue
                out += OutingRecord(
                    id = id,
                    createTime = createTime,
                    applyTime = applyTime,
                    departTime = departTime,
                    returnTime = returnTime,
                    reason = reason,
                    destination = destination,
                )
            }
            return out
        }

        private fun parseXgxtJsonOrNull(rawBody: String): JSONObject? {
            val trimmed = rawBody.trimStart()
            if (!trimmed.startsWith("{")) return null
            val obj = runCatching { JSONObject(trimmed) }.getOrNull() ?: return null
            return if (obj.optInt("code", Int.MIN_VALUE) == 0) obj else null
        }

        private fun parseXgxtJsonOrThrow(rawBody: String, label: String): JSONObject {
            val trimmed = rawBody.trimStart()
            if (!trimmed.startsWith("{")) {
                throw IOException("学工${label}接口返回异常，请点击「学工校验」刷新会话")
            }
            val obj = runCatching { JSONObject(trimmed) }.getOrNull()
                ?: throw IOException("学工${label}数据解析失败")
            val code = obj.optInt("code", -1)
            if (code != 0) {
                val msg = obj.optString("msg").trim()
                throw IOException(msg.ifBlank { "${label}获取失败（$code）" })
            }
            return obj
        }

        private fun parseSubmitResponseOrNull(rawBody: String): String? {
            val trimmed = rawBody.trimStart()
            if (!trimmed.startsWith("{")) return null
            val obj = runCatching { JSONObject(trimmed) }.getOrNull() ?: return null
            if (obj.optInt("code", Int.MIN_VALUE) != 0) return null
            return obj.optString("msg").trim().ifBlank { "操作成功" }
        }

        private fun parseSubmitResponseOrThrow(rawBody: String): String {
            val trimmed = rawBody.trimStart()
            if (!trimmed.startsWith("{")) {
                throw IOException("提交响应异常，请点击「学工校验」刷新登录后重试")
            }
            val obj = runCatching { JSONObject(trimmed) }.getOrNull()
                ?: throw IOException("提交响应解析失败")
            val code = obj.optInt("code", -1)
            val msg = obj.optString("msg").trim()
            if (code != 0) {
                throw IOException(msg.ifBlank { "外出登记提交失败（$code）" })
            }
            return msg.ifBlank { "操作成功" }
        }

        private fun extractFlatMap(obj: JSONObject?): Map<String, String> {
            if (obj == null) return emptyMap()
            val map = LinkedHashMap<String, String>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                map[k] = jsonScalarToString(obj.opt(k))
            }
            return map
        }

        private fun extractDefaultLabel(field: JSONObject): String? {
            val raw = field.opt("defaultLabel") ?: return null
            return when (raw) {
                is JSONArray -> (0 until raw.length())
                    .mapNotNull { i -> raw.optString(i)?.trim()?.takeIf { it.isNotEmpty() } }
                    .joinToString(" / ")
                    .takeIf { it.isNotBlank() }
                is String -> raw.trim().takeIf { it.isNotBlank() }
                else -> null
            }
        }

        private fun findOptionLabel(optionsRaw: Any?, value: String): String? {
            if (value.isBlank() || optionsRaw !is JSONArray) return null
            for (i in 0 until optionsRaw.length()) {
                val opt = optionsRaw.optJSONObject(i) ?: continue
                val v = jsonScalarToString(opt.opt("value"))
                if (v == value) {
                    return opt.optString("label").trim().takeIf { it.isNotBlank() }
                }
                val children = opt.optJSONArray("children")
                if (children != null) {
                    findOptionLabel(children, value)?.let { return it }
                }
            }
            return null
        }

        private fun jsonScalarToString(raw: Any?): String = when (raw) {
            null, JSONObject.NULL -> ""
            is String -> raw
            is JSONArray -> (0 until raw.length()).mapNotNull { idx ->
                val v = raw.opt(idx)
                if (v == null || v == JSONObject.NULL) null else v.toString()
            }.joinToString(",")
            else -> raw.toString()
        }

        private fun firstNonBlank(obj: JSONObject, vararg keys: String): String {
            for (k in keys) {
                val v = obj.optString(k).trim()
                if (v.isNotEmpty() && v != "null") return v
            }
            return ""
        }
    }
}
