package top.kiespro.stdu.data

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import top.kiespro.stdu.data.model.CampusCardConsumerPage
import top.kiespro.stdu.data.model.CampusCardInfo
import top.kiespro.stdu.data.model.CampusCardMonthlySpend
import top.kiespro.stdu.data.model.CampusCardTransaction
import java.io.IOException
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * 石家庄铁道大学校园一卡通门户客户端（走 `portal.stdu.edu.cn` 公网 JSON 接口，避开外网 403 的 `ecard.stdu.edu.cn`）：
 * 1. 余额：`GET /api/yikat/info`
 * 2. 消费流水：`GET /api/yikat/consumerList?currentPage=&pageSize=&kssj=&jssj=&jylx=`
 * 3. 近 N 月消费趋势：`GET /api/yikat/yikat/oneCardConsumptionInfoList?mnum=6`
 * 4. 消费类型字典：`GET /api/yikat/yikat/transactionType`
 */
class StduCardClient(
    private val portalBaseUrl: String = DEFAULT_PORTAL_BASE,
    private val clientBuilder: (() -> OkHttpClient.Builder)? = null,
    private val sharedClientProvider: ((String) -> OkHttpClient?)? = null,
) {
    private val portalSessions = ConcurrentHashMap<String, OkHttpClient>()

    fun invalidateSessions(account: String) {
        portalSessions.remove(account.trim())
    }

    /** 查询一卡通余额与卡号 */
    fun fetchCardInfo(
        account: String,
        password: String = "",
    ): CampusCardInfo {
        val cleanAccount = account.trim()
        require(cleanAccount.isNotEmpty()) { "请先登录统一身份认证账号" }
        val url = "${portalBaseUrl.trimEnd('/')}/api/yikat/info"
        val root = getPortalJson(cleanAccount, password, url, "一卡通余额")
        return parseCardInfo(root, cleanAccount)
    }

    /** 查询消费流水（分页 + 日期区间 + 交易类型筛选） */
    fun fetchConsumerList(
        account: String,
        password: String = "",
        currentPage: Int = 1,
        pageSize: Int = 20,
        startDate: String,
        endDate: String,
        transactionType: String = "",
    ): CampusCardConsumerPage {
        val cleanAccount = account.trim()
        require(cleanAccount.isNotEmpty()) { "请先登录统一身份认证账号" }
        val url = "${portalBaseUrl.trimEnd('/')}/api/yikat/consumerList".toHttpUrl().newBuilder()
            .addQueryParameter("currentPage", currentPage.coerceAtLeast(1).toString())
            .addQueryParameter("pageSize", pageSize.coerceIn(1, 100).toString())
            .addQueryParameter("kssj", startDate)
            .addQueryParameter("jssj", endDate)
            .addQueryParameter("jylx", transactionType)
            .build()
            .toString()
        val root = getPortalJson(cleanAccount, password, url, "消费流水")
        return parseConsumerList(root, currentPage.coerceAtLeast(1), pageSize.coerceIn(1, 100))
    }

    /** 查询近 N 个月消费趋势（默认 6 个月，按时间正序补全空月份） */
    fun fetchMonthlyTrend(
        account: String,
        password: String = "",
        months: Int = 6,
        anchorMonth: YearMonth = YearMonth.now(),
    ): List<CampusCardMonthlySpend> {
        val cleanAccount = account.trim()
        require(cleanAccount.isNotEmpty()) { "请先登录统一身份认证账号" }
        val count = months.coerceIn(1, 24)
        val url = "${portalBaseUrl.trimEnd('/')}/api/yikat/yikat/oneCardConsumptionInfoList".toHttpUrl().newBuilder()
            .addQueryParameter("mnum", count.toString())
            .build()
            .toString()
        val root = getPortalJson(cleanAccount, password, url, "消费趋势")
        return parseMonthlyTrend(root, count, anchorMonth)
    }

    /** 查询消费类型筛选列表（可选，不阻塞主流程） */
    fun fetchTransactionTypes(
        account: String,
        password: String = "",
    ): List<String> {
        val cleanAccount = account.trim()
        require(cleanAccount.isNotEmpty()) { "请先登录统一身份认证账号" }
        val url = "${portalBaseUrl.trimEnd('/')}/api/yikat/yikat/transactionType"
        val root = getPortalJson(cleanAccount, password, url, "消费类型")
        return parseTransactionTypes(root)
    }

    private fun getPortalJson(
        account: String,
        password: String,
        url: String,
        label: String,
    ): JSONObject {
        val http = sharedClientProvider?.invoke(account)
            ?: portalSessions.getOrPut(account) { newSessionClient() }

        val first = StduAcademicClient.httpGet(http, url)
        checkNotHumanVerify(first.finalUrl, first.body)
        parseSuccessJsonOrNull(first.body)?.let { return it }

        val firstErr = extractBusinessErrorIfAuthenticated(first.body, label)
        if (firstErr != null) throw IOException(firstErr)

        if (password.isBlank()) {
            throw IOException("门户一卡通会话未就绪，请点击「门户校验」刷新会话后重试")
        }

        loginPortalViaCas(http, account, password)
        val second = StduAcademicClient.httpGet(http, url)
        checkNotHumanVerify(second.finalUrl, second.body)
        return parsePortalJsonOrThrow(second.body, label)
    }

    private fun loginPortalViaCas(http: OkHttpClient, account: String, password: String) {
        val entry = StduAcademicClient.httpGet(http, "${portalBaseUrl.trimEnd('/')}/application-center")
        checkNotHumanVerify(entry.finalUrl, entry.body)
        if (StduAcademicClient.isCasPage(entry.finalUrl, entry.body)) {
            val afterCas = StduAcademicClient.submitCasLogin(http, entry.finalUrl, entry.body, account, password)
            checkNotHumanVerify(afterCas.finalUrl, afterCas.body)
        }
    }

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
            throw PortalHumanVerifyException("外网访问门户触发人机校验，请点击「门户校验」完成验证或连接校园网后刷新")
        }
    }

    companion object {
        const val DEFAULT_PORTAL_BASE = "https://portal.stdu.edu.cn"
        private val MONTH_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM", Locale.US)

        internal fun parseSuccessJsonOrNull(rawBody: String): JSONObject? {
            val trimmed = rawBody.trimStart()
            if (!trimmed.startsWith("{")) return null
            val root = runCatching { JSONObject(trimmed) }.getOrNull() ?: return null
            if (root.optInt("error_code", Int.MIN_VALUE) != 0) return null
            return root
        }

        /** 已登录但接口自身报业务错（非 -4 登录异常）时直接返回提示，避免无意义重登。 */
        private fun extractBusinessErrorIfAuthenticated(rawBody: String, label: String): String? {
            val trimmed = rawBody.trimStart()
            if (!trimmed.startsWith("{")) return null
            val root = runCatching { JSONObject(trimmed) }.getOrNull() ?: return null
            val code = root.optInt("error_code", Int.MIN_VALUE)
            if (code == Int.MIN_VALUE || code == 0 || code == -4) return null
            val msg = root.optString("message").trim()
            return msg.ifBlank { "${label}获取失败（$code）" }
        }

        internal fun parsePortalJsonOrThrow(rawBody: String, label: String): JSONObject {
            val trimmed = rawBody.trimStart()
            if (!trimmed.startsWith("{")) {
                throw IOException("门户${label}接口返回异常，请完成门户校验或稍后重试")
            }
            val root = runCatching { JSONObject(trimmed) }.getOrNull()
                ?: throw IOException("门户${label}数据解析失败")
            val code = root.optInt("error_code", -1)
            if (code != 0) {
                val msg = root.optString("message").trim()
                throw IOException(msg.ifBlank { "${label}获取失败（$code）" })
            }
            return root
        }

        internal fun parseCardInfo(root: JSONObject, fallbackAccount: String): CampusCardInfo {
            val arr = root.optJSONArray("data")
            val first = arr?.optJSONObject(0) ?: root.optJSONObject("data")
            val cardNo = first?.optString("kh")?.trim().orEmpty().ifBlank { fallbackAccount }
            val balance = readDouble(first, "totalCount")
                ?: readDouble(first, "yw")
                ?: readDouble(first, "balance")
                ?: 0.0
            return CampusCardInfo(
                cardNo = cardNo,
                balance = balance,
                fetchedAt = System.currentTimeMillis(),
            )
        }

        internal fun parseConsumerList(
            root: JSONObject,
            currentPage: Int,
            pageSize: Int,
        ): CampusCardConsumerPage {
            val data = root.optJSONObject("data")
            val total = data?.optInt("totalCount", 0) ?: 0
            val arr = data?.optJSONArray("items") ?: root.optJSONArray("data") ?: JSONArray()
            val items = ArrayList<CampusCardTransaction>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val type = obj.optString("xflx").trim()
                val time = obj.optString("xfsj").trim()
                val location = obj.optString("xfdd").trim()
                val amount = formatAmountField(obj.opt("xfe"))
                if (type.isBlank() && time.isBlank() && location.isBlank() && amount.isBlank()) continue
                items += CampusCardTransaction(
                    type = type,
                    time = time,
                    location = location,
                    amount = amount,
                )
            }
            return CampusCardConsumerPage(
                totalCount = total.coerceAtLeast(items.size),
                currentPage = currentPage,
                pageSize = pageSize,
                items = items,
            )
        }

        internal fun parseMonthlyTrend(
            root: JSONObject,
            months: Int = 6,
            anchorMonth: YearMonth = YearMonth.now(),
        ): List<CampusCardMonthlySpend> {
            val arr = root.optJSONArray("data") ?: JSONArray()
            val byMonth = LinkedHashMap<String, Double>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val month = obj.optString("month").trim()
                if (month.isBlank()) continue
                val amount = readDouble(obj, "consumption") ?: 0.0
                byMonth[month] = amount
            }

            val count = months.coerceIn(1, 24)
            val result = ArrayList<CampusCardMonthlySpend>(count)
            for (offset in (count - 1) downTo 0) {
                val key = anchorMonth.minusMonths(offset.toLong()).format(MONTH_FORMATTER)
                result += CampusCardMonthlySpend(
                    month = key,
                    consumption = byMonth[key] ?: 0.0,
                )
            }
            return result
        }

        internal fun parseTransactionTypes(root: JSONObject): List<String> {
            val arr = root.optJSONArray("data") ?: return emptyList()
            val out = LinkedHashSet<String>()
            for (i in 0 until arr.length()) {
                val item = arr.opt(i)
                val name = when (item) {
                    is JSONObject -> item.optString("jylx").trim()
                    is String -> item.trim()
                    else -> ""
                }
                if (name.isNotBlank()) out += name
            }
            return out.toList()
        }

        private fun readDouble(obj: JSONObject?, key: String): Double? {
            if (obj == null || !obj.has(key) || obj.isNull(key)) return null
            val raw = obj.opt(key) ?: return null
            return when (raw) {
                is Number -> raw.toDouble().takeIf { !it.isNaN() && !it.isInfinite() }
                is String -> raw.trim().toDoubleOrNull()
                else -> null
            }
        }

        private fun formatAmountField(raw: Any?): String = when (raw) {
            null, JSONObject.NULL -> ""
            is Number -> String.format(Locale.US, "%.2f", raw.toDouble())
            is String -> {
                val s = raw.trim()
                val parsed = s.toDoubleOrNull()
                if (parsed != null) {
                    val sign = if (s.startsWith("+")) "+" else ""
                    sign + String.format(Locale.US, "%.2f", parsed)
                } else {
                    s
                }
            }
            else -> raw.toString().trim()
        }
    }
}
