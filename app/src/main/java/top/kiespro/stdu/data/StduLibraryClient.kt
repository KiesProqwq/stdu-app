package top.kiespro.stdu.data

import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import top.kiespro.stdu.data.model.ALL_BENBU_LOCATION_CODES
import top.kiespro.stdu.data.model.ALL_LONGSHAN_LOCATION_CODES
import top.kiespro.stdu.data.model.LibraryBookItem
import top.kiespro.stdu.data.model.LibraryBorrowStats
import top.kiespro.stdu.data.model.LibraryCampusScope
import top.kiespro.stdu.data.model.LibraryDocType
import top.kiespro.stdu.data.model.LibraryHoldingItem
import top.kiespro.stdu.data.model.LibraryLocationFacet
import top.kiespro.stdu.data.model.LibrarySearchField
import top.kiespro.stdu.data.model.LibrarySearchResult
import top.kiespro.stdu.data.model.LibrarySortField
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** 门户在外网环境下触发 wengine-auth/human-verify 人机校验时抛出的专用异常。 */
class PortalHumanVerifyException(message: String) : IOException(message)

/**
 * 石家庄铁道大学图书系统客户端：
 * 1. 门户借阅统计：`https://portal.stdu.edu.cn/api/tsg/library/info`（校园网直连 CAS 单点登录；外网触发人机校验时明确报错以便回退缓存）；
 * 2. OPAC 馆藏检索：`http://opac.lib.stdu.edu.cn/opac/ajax_search_adv.php` 与 `ajax_item.php`（校园网免登录直连；外网自动经 `webproxy.stdu.edu.cn` + `cas.stdu.edu.cn` 完成认证后查询）。
 */
class StduLibraryClient(
    private val portalBaseUrl: String = DEFAULT_PORTAL_BASE,
    private val opacBaseUrl: String = DEFAULT_OPAC_BASE,
    private val clientBuilder: (() -> OkHttpClient.Builder)? = null,
    private val sharedClientProvider: ((String) -> OkHttpClient?)? = null,
) {
    private val portalSessions = ConcurrentHashMap<String, OkHttpClient>()
    private val opacSessions = ConcurrentHashMap<String, OkHttpClient>()

    fun invalidateSessions(account: String) {
        val key = account.trim()
        portalSessions.remove(key)
        opacSessions.remove(key)
    }

    /** 拉取门户图书馆个人借阅统计 */
    fun fetchBorrowStats(
        account: String,
        password: String = "",
    ): LibraryBorrowStats {
        val cleanAccount = account.trim()
        require(cleanAccount.isNotEmpty()) { "请先登录统一身份认证账号" }

        val http = sharedClientProvider?.invoke(cleanAccount)
            ?: portalSessions.getOrPut(cleanAccount) { newSessionClient() }
        val infoUrl = "${portalBaseUrl.trimEnd('/')}/api/tsg/library/info"

        val first = StduAcademicClient.httpGet(http, infoUrl)
        checkNotHumanVerify(first.finalUrl, first.body)
        parseBorrowStatsOrNull(first.body, cleanAccount)?.let { return it }

        if (password.isBlank()) {
            throw IOException("门户借阅会话未就绪，请通过「网页登录 → 门户校验」刷新会话或使用密码登录")
        }
        // 未登录或会话过期：访问门户入口触发 CAS 单点登录后重试
        loginPortalViaCas(http, cleanAccount, password)
        val second = StduAcademicClient.httpGet(http, infoUrl)
        checkNotHumanVerify(second.finalUrl, second.body)
        return parseBorrowStats(second.body, cleanAccount)
    }

    /** OPAC 馆藏书目检索（校园网免登录；外网自动复用 CAS 登录态通过 webproxy） */
    fun searchBooks(
        keyword: String,
        field: LibrarySearchField = LibrarySearchField.ANY,
        campusScope: LibraryCampusScope = LibraryCampusScope.LONGSHAN,
        selectedLocationCode: String = "",
        docType: LibraryDocType = LibraryDocType.ALL,
        sortField: LibrarySortField = LibrarySortField.RELEVANCE,
        page: Int = 1,
        pageSize: Int = 20,
        account: String = "",
        password: String = "",
    ): LibrarySearchResult {
        val cleanKeyword = keyword.trim()
        require(cleanKeyword.isNotEmpty()) { "请输入检索关键词" }

        val sessionKey = account.trim().ifBlank { ANONYMOUS_KEY }
        val http = account.trim().takeIf { it.isNotBlank() }?.let { sharedClientProvider?.invoke(it) }
            ?: opacSessions.getOrPut(sessionKey) { newSessionClient() }
        val searchUrl = "${opacBaseUrl.trimEnd('/')}/opac/ajax_search_adv.php"
        val payload = buildSearchPayload(
            keyword = cleanKeyword,
            field = field,
            campusScope = campusScope,
            selectedLocationCode = selectedLocationCode,
            docType = docType,
            sortField = sortField,
            page = page,
            pageSize = pageSize,
        ).toString()

        val first = postOpacJson(http, searchUrl, payload)
        if (first.body.trimStart().startsWith("{")) {
            return parseSearchResult(JSONObject(first.body.trimStart()), page, pageSize)
        }

        // 外网 302 到 webproxy -> cas.stdu.edu.cn
        ensureOpacWebproxySession(http, first.finalUrl, first.body, account.trim(), password)
        val second = postOpacJson(http, searchUrl, payload)
        val trimmed = second.body.trimStart()
        if (!trimmed.startsWith("{")) {
            checkNotHumanVerify(second.finalUrl, second.body)
            throw IOException("图书馆检索会话异常，请稍后重试")
        }
        return parseSearchResult(JSONObject(trimmed), page, pageSize)
    }

    /** 查询单本书的馆藏明细（索书号、条码号、楼层书库、在馆/借出状态） */
    fun fetchHoldings(
        marcRecNo: String,
        account: String = "",
        password: String = "",
    ): List<LibraryHoldingItem> {
        val cleanMarc = marcRecNo.trim()
        require(cleanMarc.isNotEmpty()) { "缺少书目编号" }

        val sessionKey = account.trim().ifBlank { ANONYMOUS_KEY }
        val http = account.trim().takeIf { it.isNotBlank() }?.let { sharedClientProvider?.invoke(it) }
            ?: opacSessions.getOrPut(sessionKey) { newSessionClient() }
        val encodedMarc = URLEncoder.encode(cleanMarc, "UTF-8")
        val itemUrl = "${opacBaseUrl.trimEnd('/')}/opac/ajax_item.php?marc_no=$encodedMarc"

        val first = StduAcademicClient.httpGet(http, itemUrl)
        if (isHoldingsResponse(first.finalUrl, first.body)) {
            return parseHoldingsHtml(first.body)
        }

        ensureOpacWebproxySession(http, first.finalUrl, first.body, account.trim(), password)
        val second = StduAcademicClient.httpGet(http, itemUrl)
        if (!isHoldingsResponse(second.finalUrl, second.body)) {
            checkNotHumanVerify(second.finalUrl, second.body)
            throw IOException("馆藏明细获取失败，请稍后重试")
        }
        return parseHoldingsHtml(second.body)
    }

    private fun loginPortalViaCas(http: OkHttpClient, account: String, password: String) {
        val rootResp = StduAcademicClient.httpGet(http, "${portalBaseUrl.trimEnd('/')}/")
        checkNotHumanVerify(rootResp.finalUrl, rootResp.body)
        if (StduAcademicClient.isCasPage(rootResp.finalUrl, rootResp.body)) {
            val afterCas = StduAcademicClient.submitCasLogin(http, rootResp.finalUrl, rootResp.body, account, password)
            checkNotHumanVerify(afterCas.finalUrl, afterCas.body)
        }
    }

    private fun ensureOpacWebproxySession(
        http: OkHttpClient,
        currentUrl: HttpUrl,
        currentBody: String,
        account: String,
        password: String,
    ) {
        checkNotHumanVerify(currentUrl, currentBody)
        if (account.isBlank() || password.isBlank()) {
            throw IOException("外网检索馆藏需先登录统一身份认证账号（校园网下可免登录）")
        }

        val (casUrl, casHtml) = if (StduAcademicClient.isCasPage(currentUrl, currentBody)) {
            currentUrl to currentBody
        } else {
            val entry = StduAcademicClient.httpGet(http, "${opacBaseUrl.trimEnd('/')}/opac/search.php")
            checkNotHumanVerify(entry.finalUrl, entry.body)
            if (!StduAcademicClient.isCasPage(entry.finalUrl, entry.body)) {
                return
            }
            entry.finalUrl to entry.body
        }

        val afterCas = StduAcademicClient.submitCasLogin(http, casUrl, casHtml, account, password)
        checkNotHumanVerify(afterCas.finalUrl, afterCas.body)
    }

    private fun postOpacJson(http: OkHttpClient, url: String, jsonBody: String): StduAcademicClient.HttpResult {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", StduAcademicClient.BROWSER_UA)
            .header("Accept", "application/json, text/javascript, */*; q=0.01")
            .header("X-Requested-With", "XMLHttpRequest")
            .post(jsonBody.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        return StduAcademicClient.execute(http, req)
    }

    private fun newSessionClient(): OkHttpClient =
        (clientBuilder?.invoke() ?: OkHttpClient.Builder())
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
            throw PortalHumanVerifyException("外网访问门户触发人机校验，请连接校园网后刷新借阅统计")
        }
    }

    private fun isHoldingsResponse(url: HttpUrl, body: String): Boolean =
        !StduAcademicClient.isCasPage(url, body) &&
            !url.host.contains("webproxy.", ignoreCase = true) &&
            (body.contains("id=\"item\"", ignoreCase = true) || body.contains("<table", ignoreCase = true))

    companion object {
        const val DEFAULT_PORTAL_BASE = "https://portal.stdu.edu.cn"
        const val DEFAULT_OPAC_BASE = "http://opac.lib.stdu.edu.cn"
        private const val ANONYMOUS_KEY = "__anonymous__"
        private val JSON_MEDIA_TYPE = "application/json; charset=UTF-8".toMediaType()

        private val TR_REGEX = Regex("""<tr\b[^>]*>(.*?)</tr>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        private val TD_REGEX = Regex("""<td\b[^>]*>(.*?)</td>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        private val TAG_REGEX = Regex("""<[^>]+>""")
        private val WHITESPACE_REGEX = Regex("""\s+""")

        internal fun parseBorrowStatsOrNull(rawBody: String, fallbackAccount: String): LibraryBorrowStats? {
            val trimmed = rawBody.trimStart()
            if (!trimmed.startsWith("{")) return null
            val root = runCatching { JSONObject(trimmed) }.getOrNull() ?: return null
            if (root.optInt("error_code", Int.MIN_VALUE) != 0) return null
            return extractBorrowStats(root, fallbackAccount)
        }

        internal fun parseBorrowStats(rawBody: String, fallbackAccount: String): LibraryBorrowStats {
            val trimmed = rawBody.trimStart()
            if (!trimmed.startsWith("{")) {
                throw IOException("门户借阅接口返回异常，请连接校园网后重试")
            }
            val root = runCatching { JSONObject(trimmed) }.getOrNull()
                ?: throw IOException("门户借阅数据解析失败")
            val code = root.optInt("error_code", -1)
            if (code != 0) {
                val msg = root.optString("message").trim()
                throw IOException(msg.ifBlank { "门户借阅统计获取失败（$code）" })
            }
            return extractBorrowStats(root, fallbackAccount)
        }

        private fun extractBorrowStats(root: JSONObject, fallbackAccount: String): LibraryBorrowStats {
            val arr = root.optJSONArray("data")
            val first = arr?.optJSONObject(0)
            return LibraryBorrowStats(
                studentId = first?.optString("zh")?.trim().orEmpty().ifBlank { fallbackAccount },
                borrowCount = first?.optInt("borrowBooksNumber", 0) ?: 0,
                expiringCount = first?.optInt("extendedNumber", 0) ?: 0,
                expiredCount = first?.optInt("expiredNumber", 0) ?: 0,
                historyCount = first?.optInt("historyBooksNumber", 0) ?: 0,
                fetchedAt = System.currentTimeMillis(),
            )
        }

        /** 构造汇文 OPAC 5.x `ajax_search_adv.php` 的检索请求 JSON。 */
        internal fun buildSearchPayload(
            keyword: String,
            field: LibrarySearchField,
            campusScope: LibraryCampusScope,
            selectedLocationCode: String = "",
            docType: LibraryDocType = LibraryDocType.ALL,
            sortField: LibrarySortField = LibrarySortField.RELEVANCE,
            page: Int = 1,
            pageSize: Int = 20,
        ): JSONObject {
            val normalizedKeyword = if (field == LibrarySearchField.CALL_NO) {
                keyword.trim().uppercase()
            } else {
                keyword.trim()
            }

            val fieldItem = JSONObject()
                .put("fieldCode", field.code)
                .put("fieldValue", normalizedKeyword)
            val searchWords = JSONArray().put(
                JSONObject().put("fieldList", JSONArray().put(fieldItem))
            )

            val filters = JSONArray()
            if (docType != LibraryDocType.ALL) {
                filters.put(
                    JSONObject()
                        .put("fieldName", "docTypeFacet")
                        .put("values", JSONArray().put(docType.code))
                )
            }

            val unionFilters = JSONArray()
            val locationCodes = when {
                selectedLocationCode.isNotEmpty() -> listOf(selectedLocationCode)
                campusScope == LibraryCampusScope.LONGSHAN -> ALL_LONGSHAN_LOCATION_CODES
                campusScope == LibraryCampusScope.BENBU -> ALL_BENBU_LOCATION_CODES
                else -> emptyList()
            }
            if (locationCodes.isNotEmpty()) {
                val valuesArr = JSONArray()
                locationCodes.forEach { valuesArr.put(it) }
                unionFilters.put(
                    JSONObject()
                        .put("fieldName", "locationUnionFacet")
                        .put("values", valuesArr)
                )
            }

            return JSONObject()
                .put("searchWords", searchWords)
                .put("filters", filters)
                .put("unionFilters", unionFilters)
                .put("limiter", JSONArray())
                .put("sortField", sortField.code)
                .put("sortType", "desc")
                .put("pageSize", pageSize.coerceIn(1, 50))
                .put("pageCount", page.coerceAtLeast(1))
                .put("locale", "zh_CN")
                .put("first", page <= 1)
        }

        internal fun parseSearchResult(root: JSONObject, page: Int, pageSize: Int): LibrarySearchResult {
            if (root.optBoolean("err", false)) {
                val msg = root.optString("errMsg").trim()
                throw IOException(msg.ifBlank { "馆藏检索失败" })
            }
            val total = root.optInt("total", 0)
            val content = root.optJSONArray("content") ?: JSONArray()
            val items = ArrayList<LibraryBookItem>(content.length())
            for (i in 0 until content.length()) {
                val obj = content.optJSONObject(i) ?: continue
                val title = cleanText(obj.optString("title"))
                if (title.isBlank()) continue
                items += LibraryBookItem(
                    marcRecNo = obj.optString("marcRecNo").trim(),
                    sourceMarcRecNo = obj.optString("sourceMarcRecNo").trim(),
                    title = title,
                    author = cleanText(obj.optString("author")),
                    publisher = cleanText(obj.optString("publisher")),
                    pubYear = obj.optString("pubYear").trim(),
                    callNo = obj.optString("callNo").trim(),
                    isbn = obj.optString("isbn").trim(),
                    docTypeName = obj.optString("docTypeName").trim(),
                )
            }

            val locationFacets = ArrayList<LibraryLocationFacet>()
            val facetsList = root.optJSONArray("facetsList") ?: JSONArray()
            for (i in 0 until facetsList.length()) {
                val group = facetsList.optJSONObject(i) ?: continue
                if (group.optString("id") != "locationFacet") continue
                val list = group.optJSONArray("facetList") ?: continue
                for (j in 0 until list.length()) {
                    val f = list.optJSONObject(j) ?: continue
                    val code = f.optString("code")
                    val name = f.optString("name").trim()
                    val count = f.optInt("count", 0)
                    if (code.isNotEmpty() && name.isNotBlank() && count > 0) {
                        locationFacets += LibraryLocationFacet(code = code, name = name, count = count)
                    }
                }
            }

            return LibrarySearchResult(
                total = total,
                page = page,
                pageSize = pageSize,
                items = items,
                locationFacets = locationFacets,
            )
        }

        internal fun parseHoldingsHtml(html: String): List<LibraryHoldingItem> {
            val out = ArrayList<LibraryHoldingItem>()
            for (rowMatch in TR_REGEX.findAll(html)) {
                val rowHtml = rowMatch.groupValues[1]
                val cells = TD_REGEX.findAll(rowHtml)
                    .map { cleanText(it.groupValues[1]) }
                    .toList()
                if (cells.size < 5) continue
                // 跳过表头行
                if (cells[0] == "索书号" && cells[1] == "条码号") continue
                val callNo = cells[0]
                val barcode = cells[1]
                val volume = cells[2]
                val location = cells[3]
                val status = cells[4]
                if (callNo.isBlank() && barcode.isBlank() && location.isBlank()) continue
                out += LibraryHoldingItem(
                    callNo = callNo,
                    barcode = barcode,
                    volume = volume,
                    location = location,
                    status = status,
                )
            }
            return out
        }

        private fun cleanText(raw: String): String = raw
            .replace(TAG_REGEX, " ")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace(WHITESPACE_REGEX, " ")
            .trim()
    }
}
