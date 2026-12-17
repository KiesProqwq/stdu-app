package top.kiespro.stdu.data.water

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.ConnectException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException

enum class PullFailureStage {
    CONNECT_REFUSED,
    READ_TIMEOUT,
    SOCKET_ERROR,
    EMPTY_OR_NULL,
    TOKEN_REJECTED,
    INVALID_PAYLOAD,
    MISSING_COOKIE2,
}

sealed class CookiePullResult {
    data class Success(
        val cookies: Map<String, String>,
        val keyNames: List<String>,
        val elapsedMs: Long,
    ) : CookiePullResult()

    data class Failed(
        val stage: PullFailureStage,
        val summary: String,
        val detail: String,
        val guide: String,
    ) : CookiePullResult() {
        val portReachable: Boolean
            get() = stage != PullFailureStage.CONNECT_REFUSED && stage != PullFailureStage.SOCKET_ERROR
    }
}

/** Pulls cookies from the patched Tmall Campus process over loopback socket. */
object CookiePuller {
    const val PORT = 42741
    private const val TOKEN = "fktm-cookie-pull-v1"
    private const val CONNECT_TIMEOUT_MS = 2_500
    private const val READ_TIMEOUT_MS = 5_000
    private const val MAX_RESPONSE_BYTES = 256 * 1024

    suspend fun pull(): Map<String, String>? = (pullDetailed() as? CookiePullResult.Success)?.cookies

    /**
     * Connects to `127.0.0.1:42741` and returns structured diagnostics for each failure stage.
     * Retries once on transient read timeout or empty response (patched WebView cold init can take >2s).
     */
    suspend fun pullDetailed(
        host: String = "127.0.0.1",
        port: Int = PORT,
        retryOnTimeout: Boolean = true,
    ): CookiePullResult {
        val first = withContext(Dispatchers.IO) { pullOnce(host, port) }
        if (!retryOnTimeout) return first
        val shouldRetry = first is CookiePullResult.Failed &&
            (first.stage == PullFailureStage.READ_TIMEOUT || first.stage == PullFailureStage.EMPTY_OR_NULL)
        if (!shouldRetry) return first
        delay(400)
        return withContext(Dispatchers.IO) { pullOnce(host, port) }
    }

    private fun pullOnce(host: String, port: Int): CookiePullResult {
        val started = System.currentTimeMillis()
        val rawText = try {
            Socket().use { s ->
                s.connect(InetSocketAddress(InetAddress.getByName(host), port), CONNECT_TIMEOUT_MS)
                s.soTimeout = READ_TIMEOUT_MS
                val out = s.getOutputStream()
                out.write((TOKEN + "\n").toByteArray(Charsets.UTF_8))
                out.flush()
                readBounded(s.getInputStream())
            }
        } catch (e: ConnectException) {
            return CookiePullResult.Failed(
                stage = PullFailureStage.CONNECT_REFUSED,
                summary = "本地同步端口 $host:$port 未开启",
                detail = "ConnectException: ${e.message ?: "Connection refused"}",
                guide = "请确认已安装「天猫校园饮水配套版」（非应用商店官方版），且先打开天猫校园保持在后台（不要划掉或被省电策略冻结），再切回铁大通点同步。",
            )
        } catch (e: SocketTimeoutException) {
            return CookiePullResult.Failed(
                stage = PullFailureStage.READ_TIMEOUT,
                summary = "连接同步端口超时（>${READ_TIMEOUT_MS / 1000}s）",
                detail = "SocketTimeoutException: ${e.message ?: "timed out"}",
                guide = "配套版天猫校园可能刚冷启动或正在初始化内置浏览器，请先在天猫校园里点开一次饮水页面等加载完成后，再切回铁大通重试。",
            )
        } catch (e: Throwable) {
            return CookiePullResult.Failed(
                stage = PullFailureStage.SOCKET_ERROR,
                summary = "本地回环通信异常",
                detail = "${e.javaClass.simpleName}: ${e.message ?: "unknown"}",
                guide = "请确认系统未限制应用本地网络访问，重新打开配套版天猫校园后再试。",
            )
        }

        val text = rawText.trim()
        if (text.isEmpty() || text.equals("null", ignoreCase = true)) {
            return CookiePullResult.Failed(
                stage = PullFailureStage.EMPTY_OR_NULL,
                summary = "同步服务已连通，但未读到天猫校园登录态（返回 $text）",
                detail = "端口 $port 响应为空或 null（配套版未在 WebView Cookie 中读到 unb/munb）",
                guide = "配套版已正常运行。请切回天猫校园确认已登录账号，并点开一次「饮水 / 宿舍」页面等待加载完毕，再切回铁大通重试。",
            )
        }
        if (text.equals("no token", ignoreCase = true)) {
            return CookiePullResult.Failed(
                stage = PullFailureStage.TOKEN_REJECTED,
                summary = "同步握手口令被拒绝（no token）",
                detail = "服务端返回 no token，配套版模块版本可能与当前铁大通不匹配",
                guide = "请更新至最新版「天猫校园饮水配套版」后重试。",
            )
        }
        if (!text.startsWith("{")) {
            return CookiePullResult.Failed(
                stage = PullFailureStage.INVALID_PAYLOAD,
                summary = "同步报文格式异常（非 JSON）",
                detail = "长度=${text.length}，前缀=${text.take(24)}",
                guide = "同步端口返回了非预期内容（可能有其他程序占用 42741 端口），请重启配套版天猫校园后重试。",
            )
        }
        val cookies = WaterSessionImport.parseCookieJson(text)
        if (cookies == null) {
            return CookiePullResult.Failed(
                stage = PullFailureStage.INVALID_PAYLOAD,
                summary = "同步 JSON 中未解析到有效 Cookie",
                detail = "JSON 长度=${text.length}，cookies 对象为空或格式不符",
                guide = "请先在配套版天猫校园登录并点开一次饮水页面，再切回重试。",
            )
        }
        val keys = cookies.keys.sorted()
        if (cookies["cookie2"].isNullOrBlank()) {
            return CookiePullResult.Failed(
                stage = PullFailureStage.MISSING_COOKIE2,
                summary = "已收到部分 Cookie，但缺少关键字段 cookie2",
                detail = "已读取键(${keys.size})=${keys.take(12).joinToString(",")}",
                guide = "请切回配套版天猫校园，点开「校园服务 / 饮水 / 宿舍」任意 H5 页面触发校园会话写入后，再切回重试。",
            )
        }
        return CookiePullResult.Success(
            cookies = cookies,
            keyNames = keys,
            elapsedMs = (System.currentTimeMillis() - started).coerceAtLeast(0L),
        )
    }

    private fun readBounded(input: java.io.InputStream): String {
        val buf = ByteArray(4096)
        val out = ByteArrayOutputStream()
        var total = 0
        while (total < MAX_RESPONSE_BYTES) {
            val n = input.read(buf, 0, minOf(buf.size, MAX_RESPONSE_BYTES - total))
            if (n <= 0) break
            out.write(buf, 0, n)
            total += n
        }
        return out.toString("UTF-8")
    }
}

/** Parses and formats Tmall Campus `.confong.cn` session cookies (loopback sync or manual paste). */
object WaterSessionImport {

    fun accountId(jar: Map<String, String>): String =
        jar["munb"]?.takeIf { it.isNotBlank() }
            ?: jar["unb"]?.takeIf { it.isNotBlank() }
            ?: jar["cookie2"]?.takeIf { it.isNotBlank() }?.let { "tmxy_${it.take(8)}" }
            ?: ""

    fun maskAccount(id: String): String = when {
        id.isBlank() -> ""
        id.length <= 6 -> id
        else -> id.take(4) + "***" + id.takeLast(3)
    }

    /** Parse both `{"cookies":{...}}` envelope and flat `{"cookie2":"..."}` JSON. */
    fun parseCookieJson(raw: String): Map<String, String>? {
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        val cookieObj = obj.optJSONObject("cookies") ?: obj
        val cookies = LinkedHashMap<String, String>()
        cookieObj.keys().forEach { k ->
            val v = runCatching { cookieObj.optString(k) }.getOrNull().orEmpty()
            if (k.isNotBlank() && v.isNotBlank() && !v.startsWith("[") && !v.startsWith("{")) {
                cookies[k] = v
            }
        }
        return cookies.takeIf { it.isNotEmpty() }
    }

    /**
     * Parse manually pasted session text:
     * 1. JSON (`{"cookies":{...}}` or `{"cookie2":"..."}`)
     * 2. Cookie header (`cookie2=xxx; unb=yyy`)
     * 3. Bare `cookie2` token string
     */
    fun parseManualCookies(raw: String): Map<String, String>? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        if (text.startsWith("{")) {
            val jar = parseCookieJson(text) ?: return null
            return jar.takeIf { !it["cookie2"].isNullOrBlank() }
        }
        if (text.contains('=')) {
            val jar = LinkedHashMap<String, String>()
            text.removePrefix("Cookie:").removePrefix("cookie:").split(';').forEach { part ->
                val p = part.trim()
                val eq = p.indexOf('=')
                if (eq > 0) {
                    val k = p.substring(0, eq).trim()
                    val v = p.substring(eq + 1).trim()
                    if (k.isNotBlank() && v.isNotBlank()) jar[k] = v
                }
            }
            return jar.takeIf { !it["cookie2"].isNullOrBlank() }
        }
        return if (text.length >= 16 && !text.any(Char::isWhitespace)) {
            linkedMapOf("cookie2" to text)
        } else null
    }
}
