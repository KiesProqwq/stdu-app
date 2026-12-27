package top.kiespro.stdu.data.water

import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest

/** Protocol adapted from lmc2007/TMallKey (MIT); see THIRD_PARTY_NOTICES.md. */
class MtopError(
    val ret: List<String>,
    val payload: String = "",
) : IOException(ret.firstOrNull() ?: "UNKNOWN") {

    val code: String = ret.firstOrNull()?.substringBefore("::") ?: "UNKNOWN"
    val detail: String = ret.firstOrNull()?.substringAfter("::", "") ?: ""
    val retryable: Boolean get() = code in MtopClient.RETRY_CODES
    val isSessionExpired: Boolean get() = code in MtopClient.SESSION_EXPIRED_CODES

    fun human(): String = MtopClient.CODES[code] ?: detail.ifBlank { code }
}

/** Compact JSON serializer shared between mtop signature and request payload. */
object WaterJson {

    fun stringify(value: Any?): String = StringBuilder().also { write(it, value) }.toString()

    private fun write(sb: StringBuilder, v: Any?) {
        when (v) {
            null -> sb.append("null")
            is String -> quote(sb, v)
            is Boolean -> sb.append(if (v) "true" else "false")
            is Int, is Long, is Short, is Byte -> sb.append(v.toString())
            is Double -> sb.append(if (v == Math.rint(v) && !v.isInfinite()) v.toLong().toString() else v.toString())
            is Float -> write(sb, v.toDouble())
            is Map<*, *> -> {
                sb.append('{')
                var first = true
                for ((k, item) in v) {
                    if (!first) sb.append(',')
                    first = false
                    quote(sb, k.toString())
                    sb.append(':')
                    write(sb, item)
                }
                sb.append('}')
            }
            is Iterable<*> -> {
                sb.append('[')
                var first = true
                for (item in v) {
                    if (!first) sb.append(',')
                    first = false
                    write(sb, item)
                }
                sb.append(']')
            }
            is Array<*> -> write(sb, v.toList())
            else -> quote(sb, v.toString())
        }
    }

    private fun quote(sb: StringBuilder, s: String) {
        sb.append('"')
        for (c in s) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (c < ' ') sb.append(String.format("\\u%04x", c.code)) else sb.append(c)
            }
        }
        sb.append('"')
    }
}

class MtopClient(
    private val cookies: MutableMap<String, String> = linkedMapOf(),
    private val appKey: String = APP_KEY,
    private val timeoutMs: Int = 15_000,
    private val gatewayPrefix: String = GATEWAY_PREFIX,
) {
    @Volatile
    var lastSetCookieCount: Int = 0
        private set

    fun token(): String = parseToken(cookies[TOKEN_COOKIE])
    fun export(): Map<String, String> = LinkedHashMap(cookies)

    fun call(
        api: String,
        data: Map<String, Any?> = emptyMap(),
        version: String = "1.0",
        maxRetry: Int = 2,
    ): String {
        var last: MtopError? = null
        for (attempt in 0..maxRetry) {
            val payload = WaterJson.stringify(data)
            val t = System.currentTimeMillis().toString()
            val url = buildUrl(api, version, t, payload)
            val (body, setCookies) = httpGet(url)
            absorb(setCookies)

            val ret = parseRet(body)
            if (ret.isNotEmpty() && ret[0].startsWith("SUCCESS")) return body

            val err = MtopError(ret, body)
            last = err
            if (attempt < maxRetry && err.retryable) continue
            throw err
        }
        throw last ?: MtopError(listOf("FAIL_SYS_UNKNOWN::未知失败"))
    }

    private fun buildUrl(api: String, version: String, t: String, payload: String): String {
        val q = listOf(
            "jsv" to "2.7.2",
            "appKey" to appKey,
            "t" to t,
            "sign" to sign(token(), t, appKey, payload),
            "api" to api,
            "v" to version,
            "type" to "originaljson",
            "dataType" to "json",
            "data" to payload,
        ).joinToString("&") { (k, v) -> "$k=${URLEncoder.encode(v, "UTF-8")}" }
        return "${gatewayPrefix.trimEnd('/')}/$api/$version/?$q"
    }

    private fun httpGet(url: String): Pair<String, List<String>> {
        val conn = try {
            (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Referer", "https://share.confong.cn/")
                setRequestProperty("Accept", "application/json")
                setRequestProperty("front-app-ver", FRONT_APP_VER)
                if (cookies.isNotEmpty()) setRequestProperty("Cookie", cookieHeader())
            }
        } catch (e: Throwable) {
            throw MtopError(listOf("NETWORK_ERROR::${e.message ?: e.javaClass.simpleName}"))
        }

        return try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() } ?: ""
            // Case-insensitive lookup: HTTP/2 responses on Android often expose lowercase "set-cookie".
            val setCookies = extractSetCookies(conn.headerFields)
            lastSetCookieCount = setCookies.size
            if (body.isBlank()) throw MtopError(listOf("NETWORK_ERROR::HTTP $code 空响应"))
            body to setCookies
        } catch (e: MtopError) {
            throw e
        } catch (e: Throwable) {
            throw MtopError(listOf("NETWORK_ERROR::${e.message ?: e.javaClass.simpleName}"))
        } finally {
            try {
                conn.disconnect()
            } catch (_: Exception) {
            }
        }
    }

    /**
     * Only allow .confong.cn Set-Cookie to overwrite an existing cookie2;
     * .taobao.com cookie2 responses must not clobber the campus session.
     */
    internal fun absorb(setCookies: List<String>) {
        for (raw in setCookies) {
            val first = raw.substringBefore(';')
            val name = first.substringBefore('=', "").trim()
            if (name.isEmpty() || !first.contains('=')) continue
            val value = first.substringAfter('=', "").trim()
            if (name == "cookie2" && !cookies["cookie2"].isNullOrBlank() && (value.isEmpty() || !isConfongScoped(raw))) continue
            cookies[name] = value
        }
    }

    private fun isConfongScoped(setCookie: String): Boolean {
        val low = setCookie.lowercase()
        val idx = low.indexOf("domain=")
        if (idx < 0) return false
        val rest = low.substring(idx + "domain=".length).substringBefore(';').trim()
        return rest.trimStart('.') == CONFONG_DOMAIN
    }

    private fun cookieHeader(): String =
        cookies.entries.joinToString("; ") { "${it.key}=${it.value}" }

    companion object {
        const val APP_KEY = "12574478"
        const val CONFONG_DOMAIN = "confong.cn"
        const val FRONT_APP_VER = "1.1.0"
        private const val GATEWAY_PREFIX = "https://h5api.m.taobao.com/h5/"
        private const val TOKEN_COOKIE = "_m_h5_tk"
        const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 16) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/120.0 Mobile Safari/537.36"

        val RETRY_CODES = setOf(
            "FAIL_SYS_TOKEN_EMPTY",
            "FAIL_SYS_TOKEN_EXOIRED",
            "FAIL_SYS_TOKEN_EXPIRED",
            "FAIL_SYS_ILLEGAL_ACCESS",
        )

        val SESSION_EXPIRED_CODES = setOf(
            "FAIL_SYS_SESSION_EXPIRED",
            "CM_FAIL_BIZ_USER_NOT_LOG_IN",
            "GET_CAMPUS_USER_ERROR",
        )

        val CODES: Map<String, String> = mapOf(
            "1048" to "订单未找到",
            "1018" to "业务类型不合法",
            "1077" to "ISV 参数不合法",
            "1106" to "缺少设备编号",
            "UNKNOWN_DEVICE" to "未知设备，请确认是否为本校天猫校园饮水机",
            "999" to "服务暂时异常，请稍后再试",
            "FAIL_SYS_BIZPARAM_MISSED" to "请求参数缺失",
            "FAIL_SYS_UNAUTHORIZED_ENTRANCE" to "接口未授权",
            "FAIL_SYS_TOKEN_EMPTY" to "令牌初始化中，请重试",
            "FAIL_SYS_SESSION_EXPIRED" to "登录态已过期，请重新同步天猫校园登录态",
            "CM_FAIL_BIZ_USER_NOT_LOG_IN" to "未检测到校园登录态，请重新导入",
            "GET_CAMPUS_USER_ERROR" to "当前登录态未绑定校园身份，请在天猫校园重新登录后同步",
        )

        fun sign(token: String, t: String, appKey: String, data: String): String {
            val raw = "$token&$t&$appKey&$data"
            val bytes = MessageDigest.getInstance("MD5").digest(raw.toByteArray(Charsets.UTF_8))
            return bytes.joinToString("") { "%02x".format(it) }
        }

        fun parseToken(cookieValue: String?): String =
            cookieValue?.substringBefore('_')?.trim() ?: ""

        fun parseRet(body: String): List<String> = runCatching {
            val arr = JSONObject(body).optJSONArray("ret") ?: return emptyList()
            (0 until arr.length()).map { arr.optString(it) }
        }.getOrDefault(emptyList())

        internal fun extractSetCookies(headerFields: Map<String?, List<String>>): List<String> =
            headerFields.entries
                .filter { it.key.equals("set-cookie", ignoreCase = true) }
                .flatMap { it.value }
    }
}
