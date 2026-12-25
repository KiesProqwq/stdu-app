package top.kiespro.stdu.data.campusnet

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.time.YearMonth

internal data class PortalStats(
    val online: Boolean = false,
    val username: String = "",
    val ip: String = "",
    val startTime: String = "",
    val ucenterToken: String = "",
)

internal sealed interface PortalProbeOutcome {
    data class Online(val context: PortalContext, val stats: PortalStats) : PortalProbeOutcome
    data class CaptivePortal(val context: PortalContext, val stats: PortalStats? = null) : PortalProbeOutcome
    data object NotCampusWifi : PortalProbeOutcome
}

internal enum class PortalAuthEndpoint(val path: String) {
    LOGIN("/api/public/auth/login"),
    RADIUS_PROXY("/api/public/auth/radius_proxy"),
    PORTAL_ISP("/api/public/auth/portal_proxy"),
}

internal sealed interface PortalLoginStep {
    data class Success(val message: String) : PortalLoginStep
    data class NeedSelection(
        val type: CampusNetSelectionType,
        val options: List<CampusNetSelectionOption>,
    ) : PortalLoginStep

    data class LockedOut(
        val reason: String,
        val lockedUntilMillis: Long = 0L,
        val remainingAttempts: Int? = null,
    ) : PortalLoginStep

    data class Failure(val message: String) : PortalLoginStep
}

internal data class UcenterLoginEnv(
    val loginLockTimeSeconds: Long,
    val requiresCaptcha: Boolean,
    val loginNonce: String,
    val orgId: String,
)

internal sealed interface UcenterLoginOutcome {
    data class Success(val token: String) : UcenterLoginOutcome
    data class LockedOut(val reason: String, val lockedUntilMillis: Long = 0L) : UcenterLoginOutcome
    data class CaptchaRequired(val reason: String) : UcenterLoginOutcome
    data class Failure(val message: String) : UcenterLoginOutcome
}

internal sealed interface UcenterCallOutcome<out T> {
    data class Success<T>(val value: T) : UcenterCallOutcome<T>
    data object Unauthorized : UcenterCallOutcome<Nothing>
    data class Failure(val message: String) : UcenterCallOutcome<Nothing>
}

internal data class OnlineListResult(
    val total: Int,
    val devices: List<CampusNetOnlineDevice>,
)

internal data class TrafficSummary(
    val currentSessionBytes: Long,
    val monthBytes: Long,
    val last30DaysBytes: Long,
)

/**
 * 石家庄铁道大学 Panabit RAAS 校园网协议客户端：
 * - Captive Portal 探测（`connect.rom.miui.com/generate_204` + `/api/public/index/conf`）；
 * - Portal 认证/代理选线/下线（`/api/public/auth/`，AES-128-ECB ZeroPadding）；
 * - UCenter 在线设备、流量统计、代理账号与认证日志（`/api/ucenter/`，原始 `Authorization: <token>`，AES-128-CBC v2）。
 */
class RaasCampusNetClient(
    private val probeUrl: String = DEFAULT_PROBE_URL,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val json = Json { ignoreUnknownKeys = true }

    internal fun probe(
        probeClient: OkHttpClient,
        apiClient: OkHttpClient,
        fallbackGatewayUrl: String = DEFAULT_GATEWAY_URL,
    ): PortalProbeOutcome {
        val defaultGateway = normalizeGatewayUrl(fallbackGatewayUrl)
        val probeReq = Request.Builder()
            .url(probeUrl)
            .header("Cache-Control", "no-cache")
            .header("Connection", "close")
            .get()
            .build()

        val probeRedirectCtx = runCatching {
            probeClient.newCall(probeReq).execute().use { resp ->
                when (resp.code) {
                    in 300..399 -> {
                        val location = resp.header("Location").orEmpty()
                        extractPortalContextFromUrl(location, probeUrl, defaultGateway)
                    }
                    200 -> {
                        val body = resp.body?.string().orEmpty()
                        val redirectUrl = extractHtmlRedirectUrl(body)
                        if (redirectUrl != null) {
                            extractPortalContextFromUrl(redirectUrl, probeUrl, defaultGateway)
                        } else {
                            null
                        }
                    }
                    else -> null
                }
            }
        }.getOrNull()

        if (probeRedirectCtx != null) {
            return if (isTrustedGatewayHost(probeRedirectCtx.gatewayBaseUrl, defaultGateway)) {
                PortalProbeOutcome.CaptivePortal(probeRedirectCtx)
            } else {
                PortalProbeOutcome.NotCampusWifi
            }
        }

        // 204 或无重定向（含隔离内网 DNS 失败）时，探测网关 /api/public/index/conf 判定是否处于校园网及在线状态。
        val baseCtx = PortalContext(gatewayBaseUrl = defaultGateway)
        val confStats = fetchPortalConf(probeClient, baseCtx) ?: return PortalProbeOutcome.NotCampusWifi
        val resolvedCtx = baseCtx.copy(ip = confStats.ip.ifBlank { baseCtx.ip })
        return if (confStats.online) {
            PortalProbeOutcome.Online(resolvedCtx, confStats)
        } else {
            PortalProbeOutcome.CaptivePortal(resolvedCtx, confStats)
        }
    }

    internal fun fetchPortalConf(client: OkHttpClient, context: PortalContext): PortalStats? {
        val baseUrl = normalizeGatewayUrl(context.gatewayBaseUrl).toHttpUrlOrNull() ?: return null
        val url = baseUrl.newBuilder()
            .encodedPath("/api/public/index/conf")
            .addQueryParameter("ip", context.ip)
            .addQueryParameter("mac", context.mac)
            .addQueryParameter("vlan", context.vlan.ifBlank { "0.0" })
            .addQueryParameter("screenw", SCREEN_WIDTH)
            .addQueryParameter("screenh", SCREEN_HEIGHT)
            .addQueryParameter("hastouch", "1")
            .addQueryParameter("domain", context.domain)
            .build()

        val req = portalGetRequest(url)
        val root = executeJson(client, req) ?: return null
        if (root.intVal("code") != 0) return null
        val data = root.obj("data") ?: return PortalStats()
        val stats = data.obj("stats")
        return PortalStats(
            online = stats?.boolVal("online", false) ?: false,
            username = stats?.str("username").orEmpty(),
            ip = stats?.str("ip").orEmpty().ifBlank { data.str("ip").ifBlank { data.str("client_ip") } },
            startTime = stats?.str("start_time").orEmpty(),
            ucenterToken = stats?.str("ucenter_token").orEmpty(),
        )
    }

    internal fun portalLogin(
        client: OkHttpClient,
        context: PortalContext,
        endpoint: PortalAuthEndpoint,
        username: String,
        password: String,
        selectedOptionId: String = "",
    ): PortalLoginStep {
        val baseUrl = normalizeGatewayUrl(context.gatewayBaseUrl).toHttpUrlOrNull()
            ?: return PortalLoginStep.Failure("网关地址格式无效")
        val encUser = PanabitCrypto.encryptV1(username)
        val encPass = PanabitCrypto.encryptV1(password)

        val url = baseUrl.newBuilder()
            .encodedPath(endpoint.path)
            .addQueryParameter("vlan", context.vlan.ifBlank { "0.0" })
            .addQueryParameter("screenw", SCREEN_WIDTH)
            .addQueryParameter("screenh", SCREEN_HEIGHT)
            .addQueryParameter("username", encUser)
            .addQueryParameter("password", encPass)
            .addQueryParameter("id", selectedOptionId)
            .addQueryParameter("code", "")
            .addQueryParameter("ip", context.ip)
            .addQueryParameter("mac", context.mac)
            .addQueryParameter("domain", context.domain)
            .addQueryParameter("_", clock().toString())
            .build()

        val root = executeJson(client, portalGetRequest(url))
            ?: return PortalLoginStep.Failure("校园网网关无响应或返回数据异常")
        return parsePortalLoginResponse(root, clock())
    }

    internal fun portalLogout(client: OkHttpClient, context: PortalContext): Result<String> {
        val baseUrl = normalizeGatewayUrl(context.gatewayBaseUrl).toHttpUrlOrNull()
            ?: return Result.failure(IOException("网关地址格式无效"))
        val url = baseUrl.newBuilder()
            .encodedPath("/api/public/auth/logout")
            .build()
        val formBody = FormBody.Builder()
            .add("ip", context.ip)
            .add("mac", context.mac)
            .add("vlan", context.vlan.ifBlank { "0.0" })
            .build()
        val req = Request.Builder()
            .url(url)
            .header("Accept", PORTAL_ACCEPT)
            .header("X-Requested-With", "XMLHttpRequest")
            .header("Language", "zh-CN")
            .header("Cache-Control", "no-cache")
            .post(formBody)
            .build()
        val root = executeJson(client, req)
            ?: return Result.failure(IOException("下线请求无响应或返回异常"))
        val code = root.intVal("code") ?: -1
        val msg = root.str("msg")
        return if (code == 0) {
            Result.success(msg.ifBlank { "已断开校园网连接" })
        } else {
            Result.failure(IOException(msg.ifBlank { "下线失败（错误码：$code）" }))
        }
    }

    internal fun fetchUcenterLoginEnv(client: OkHttpClient, gatewayBaseUrl: String): UcenterLoginEnv? {
        val baseUrl = normalizeGatewayUrl(gatewayBaseUrl).toHttpUrlOrNull() ?: return null
        val url = baseUrl.newBuilder()
            .encodedPath("/api/ucenter/public/load_login_env")
            .build()
        val req = Request.Builder()
            .url(url)
            .header("Language", "ch")
            .header("Accept", UCENTER_ACCEPT)
            .header("Cache-Control", "no-cache")
            .get()
            .build()
        val root = executeJson(client, req) ?: return null
        if (root.intVal("code") != 0) return null
        val data = root.obj("data") ?: return null
        return UcenterLoginEnv(
            loginLockTimeSeconds = data.longVal("login_lock_time") ?: 0L,
            requiresCaptcha = data.boolVal("login_code", false),
            loginNonce = data.str("login_nonce"),
            orgId = data.str("org_id"),
        )
    }

    internal fun ucenterLocalLogin(
        client: OkHttpClient,
        gatewayBaseUrl: String,
        username: String,
        password: String,
    ): UcenterLoginOutcome {
        val env = fetchUcenterLoginEnv(client, gatewayBaseUrl)
            ?: return UcenterLoginOutcome.Failure("无法获取自助服务登录参数")
        val now = clock()
        if (env.loginLockTimeSeconds > 0L) {
            return UcenterLoginOutcome.LockedOut(
                reason = "自助服务登录已锁定，请稍后再试",
                lockedUntilMillis = now + env.loginLockTimeSeconds * 1000L,
            )
        }
        if (env.requiresCaptcha) {
            return UcenterLoginOutcome.CaptchaRequired("自助服务要求验证码，已跳过自动登录")
        }

        val baseUrl = normalizeGatewayUrl(gatewayBaseUrl).toHttpUrlOrNull()
            ?: return UcenterLoginOutcome.Failure("网关地址格式无效")
        val url = baseUrl.newBuilder()
            .encodedPath("/api/ucenter/public/local_login")
            .build()
        val body = FormBody.Builder()
            .add("username", PanabitCrypto.encryptV2(username))
            .add("password", PanabitCrypto.encryptV2(password))
            .add("login_code", "")
            .add("org_id", env.orgId)
            .add("login_nonce", env.loginNonce)
            .build()
        val req = Request.Builder()
            .url(url)
            .header("Language", "ch")
            .header("Accept", UCENTER_ACCEPT)
            .header("Cache-Control", "no-cache")
            .post(body)
            .build()

        val root = executeJson(client, req)
            ?: return UcenterLoginOutcome.Failure("自助服务登录无响应")
        val code = root.intVal("code") ?: -1
        val msg = root.str("msg")
        val data = root.obj("data")
        return when (code) {
            0 -> {
                val token = data?.str("token").orEmpty()
                if (token.isNotBlank()) {
                    UcenterLoginOutcome.Success(token)
                } else {
                    UcenterLoginOutcome.Failure("自助服务未返回有效令牌")
                }
            }
            1, 6 -> UcenterLoginOutcome.CaptchaRequired(msg.ifBlank { "自助服务需要验证码，已中止自动登录" })
            4 -> {
                val ttl = data?.longVal("ttl") ?: data?.longVal("login_lock_time") ?: 0L
                val until = if (ttl > 0L) clock() + ttl * 1000L else 0L
                UcenterLoginOutcome.LockedOut(msg.ifBlank { "自助服务账号已锁定" }, until)
            }
            5 -> UcenterLoginOutcome.LockedOut(msg.ifBlank { "自助服务账号或密码错误，已暂停自动登录" }, 0L)
            else -> {
                val reason = msg.ifBlank { "自助服务登录失败（错误码：$code）" }
                if (LOCKOUT_KEYWORDS.any { keyword -> reason.contains(keyword) }) {
                    UcenterLoginOutcome.LockedOut(reason, 0L)
                } else {
                    UcenterLoginOutcome.Failure(reason)
                }
            }
        }
    }

    internal fun fetchUcenterInfoOnlineCount(
        client: OkHttpClient,
        gatewayBaseUrl: String,
        token: String,
    ): UcenterCallOutcome<Int> {
        val baseUrl = normalizeGatewayUrl(gatewayBaseUrl).toHttpUrlOrNull()
            ?: return UcenterCallOutcome.Failure("网关地址格式无效")
        val url = baseUrl.newBuilder().encodedPath("/api/ucenter/info/get").build()
        return executeUcenterGet(client, url, token) { data ->
            data?.intVal("online") ?: if (data?.boolVal("online", false) == true) 1 else 0
        }
    }

    internal fun fetchOnlineDevices(
        client: OkHttpClient,
        gatewayBaseUrl: String,
        token: String,
    ): UcenterCallOutcome<OnlineListResult> {
        val baseUrl = normalizeGatewayUrl(gatewayBaseUrl).toHttpUrlOrNull()
            ?: return UcenterCallOutcome.Failure("网关地址格式无效")
        val url = baseUrl.newBuilder()
            .encodedPath("/api/ucenter/online/list")
            .addQueryParameter("keyword", "")
            .addQueryParameter("page", "1")
            .addQueryParameter("limit", "20")
            .build()
        return executeUcenterGet(client, url, token) { data ->
            val listArr = data?.arr("list") ?: JsonArray(emptyList())
            val devices = listArr.mapNotNull { elem ->
                val obj = elem as? JsonObject ?: return@mapNotNull null
                val totalBytes = (obj.longVal("total_traffic") ?: 0L).coerceAtLeast(0L)
                val txBytes = (obj.longVal("tx") ?: 0L).coerceAtLeast(0L)
                val rxBytes = (obj.longVal("rx") ?: 0L).coerceAtLeast(0L)
                CampusNetOnlineDevice(
                    sessionId = obj.str("session_id"),
                    userIp = obj.str("user_ip"),
                    mac = obj.str("mac"),
                    device = obj.str("device"),
                    devTypeText = obj.str("devtype_text"),
                    elapsed = obj.str("elapsed"),
                    startTime = obj.str("start_time"),
                    totalTrafficBytes = totalBytes,
                    totalTrafficText = obj.str("total_traffic_text").ifBlank { formatTrafficBytes(totalBytes) },
                    txBytes = txBytes,
                    rxBytes = rxBytes,
                    txText = obj.str("tx_text").ifBlank { formatTrafficBytes(txBytes) },
                    rxText = obj.str("rx_text").ifBlank { formatTrafficBytes(rxBytes) },
                    isCurrent = obj.boolVal("is_current", false),
                    proxyAccount = obj.str("pxy"),
                    ispId = obj.intVal("isp_id") ?: 0,
                )
            }
            val total = data?.intVal("total") ?: devices.size
            OnlineListResult(total = total, devices = devices)
        }
    }

    internal fun kickOnlineDevice(
        client: OkHttpClient,
        gatewayBaseUrl: String,
        token: String,
        sessionId: String,
    ): UcenterCallOutcome<String> {
        val baseUrl = normalizeGatewayUrl(gatewayBaseUrl).toHttpUrlOrNull()
            ?: return UcenterCallOutcome.Failure("网关地址格式无效")
        val url = baseUrl.newBuilder()
            .encodedPath("/api/ucenter/online/kick")
            .addQueryParameter("session_id", sessionId)
            .build()
        val req = ucenterGetRequest(url, token)
        val (httpCode, root) = executeJsonWithStatus(client, req)
            ?: return UcenterCallOutcome.Failure("踢下线请求无响应")
        if (httpCode == 401 || httpCode == 403) return UcenterCallOutcome.Unauthorized
        val code = root.intVal("code") ?: -1
        if (code == 403) return UcenterCallOutcome.Unauthorized
        val msg = root.str("msg")
        return if (code == 0) {
            UcenterCallOutcome.Success(msg.ifBlank { "已将设备踢下线" })
        } else {
            UcenterCallOutcome.Failure(msg.ifBlank { "踢下线失败（错误码：$code）" })
        }
    }

    internal fun fetchProxyAccounts(
        client: OkHttpClient,
        gatewayBaseUrl: String,
        token: String,
    ): UcenterCallOutcome<List<CampusNetProxyAccount>> {
        val baseUrl = normalizeGatewayUrl(gatewayBaseUrl).toHttpUrlOrNull()
            ?: return UcenterCallOutcome.Failure("网关地址格式无效")
        val url = baseUrl.newBuilder()
            .encodedPath("/api/ucenter/pxyacct/list")
            .addQueryParameter("keyword", "")
            .addQueryParameter("page", "1")
            .addQueryParameter("limit", "10")
            .build()
        return executeUcenterGet(client, url, token) { data ->
            val listArr = data?.arr("list") ?: JsonArray(emptyList())
            listArr.mapNotNull { elem ->
                val obj = elem as? JsonObject ?: return@mapNotNull null
                CampusNetProxyAccount(
                    id = obj.longVal("id") ?: 0L,
                    ispId = obj.intVal("isp_id") ?: 0,
                    ispName = obj.str("isp_name"),
                    account = obj.str("pxyacct").ifBlank { obj.str("account") },
                    enabled = obj.boolVal("enable", true),
                    successCount = obj.intVal("success_count") ?: 0,
                    failedCount = obj.intVal("failed_count") ?: 0,
                    totalCount = obj.intVal("total_count") ?: 0,
                )
            }
        }
    }

    internal fun fetchAuthLogs(
        client: OkHttpClient,
        gatewayBaseUrl: String,
        token: String,
    ): UcenterCallOutcome<List<CampusNetAuthLogItem>> {
        val baseUrl = normalizeGatewayUrl(gatewayBaseUrl).toHttpUrlOrNull()
            ?: return UcenterCallOutcome.Failure("网关地址格式无效")
        val url = baseUrl.newBuilder()
            .encodedPath("/api/ucenter/auth_log/list")
            .addQueryParameter("keyword", "")
            .addQueryParameter("days", "30")
            .addQueryParameter("page", "1")
            .addQueryParameter("limit", "50")
            .addQueryParameter("sort_by", "start_time")
            .addQueryParameter("sort_order", "desc")
            .build()
        return executeUcenterGet(client, url, token) { data ->
            val listArr = data?.arr("list") ?: JsonArray(emptyList())
            listArr.mapNotNull { elem ->
                val obj = elem as? JsonObject ?: return@mapNotNull null
                val totalBytes = (obj.longVal("total_traffic") ?: 0L).coerceAtLeast(0L)
                CampusNetAuthLogItem(
                    id = obj.longVal("id") ?: 0L,
                    sessionId = obj.str("sid").ifBlank { obj.str("session_id") },
                    ip = obj.str("ip").ifBlank { obj.str("user_ip") },
                    device = obj.str("device"),
                    ispName = obj.str("isp_name"),
                    startTime = obj.str("start_time_formatted").ifBlank { obj.str("start_time") },
                    endTime = obj.str("end_time_formatted").ifBlank { obj.str("end_time") },
                    sessionTimeSeconds = (obj.longVal("session_time") ?: 0L).coerceAtLeast(0L),
                    sessionTimeText = obj.str("session_time_formatted"),
                    totalTrafficBytes = totalBytes,
                    totalTrafficText = obj.str("total_traffic_formatted")
                        .ifBlank { obj.str("total_traffic_text") }
                        .ifBlank { formatTrafficBytes(totalBytes) },
                    termDisplay = obj.str("term_display"),
                )
            }
        }
    }

    private fun <T> executeUcenterGet(
        client: OkHttpClient,
        url: HttpUrl,
        token: String,
        parseData: (JsonObject?) -> T,
    ): UcenterCallOutcome<T> {
        val req = ucenterGetRequest(url, token)
        val (httpCode, root) = executeJsonWithStatus(client, req)
            ?: return UcenterCallOutcome.Failure("自助服务无响应")
        if (httpCode == 401 || httpCode == 403) return UcenterCallOutcome.Unauthorized
        val code = root.intVal("code") ?: -1
        if (code == 403) return UcenterCallOutcome.Unauthorized
        if (code != 0) {
            return UcenterCallOutcome.Failure(root.str("msg").ifBlank { "自助服务返回错误（$code）" })
        }
        return UcenterCallOutcome.Success(parseData(root.obj("data")))
    }

    private fun portalGetRequest(url: HttpUrl): Request = Request.Builder()
        .url(url)
        .header("Accept", PORTAL_ACCEPT)
        .header("X-Requested-With", "XMLHttpRequest")
        .header("Language", "zh-CN")
        .header("Cache-Control", "no-cache")
        .get()
        .build()

    private fun ucenterGetRequest(url: HttpUrl, token: String): Request = Request.Builder()
        .url(url)
        // Panabit UCenter 要求原始 token，不能加 Bearer 前缀。
        .header("Authorization", token)
        .header("Language", "ch")
        .header("Accept", UCENTER_ACCEPT)
        .header("Cache-Control", "no-cache")
        .get()
        .build()

    private fun executeJson(client: OkHttpClient, request: Request): JsonObject? =
        executeJsonWithStatus(client, request)?.second

    private fun executeJsonWithStatus(client: OkHttpClient, request: Request): Pair<Int, JsonObject>? =
        runCatching {
            client.newCall(request).execute().use { resp ->
                val body = resp.body?.string().orEmpty().trim()
                if (body.isEmpty()) {
                    return@use if (resp.code == 401 || resp.code == 403) {
                        resp.code to JsonObject(emptyMap())
                    } else {
                        null
                    }
                }
                val parsed = json.parseToJsonElement(body) as? JsonObject ?: return@use null
                resp.code to parsed
            }
        }.getOrNull()

    companion object {
        const val DEFAULT_PROBE_URL = "http://connect.rom.miui.com/generate_204"
        private const val SCREEN_WIDTH = "1080"
        private const val SCREEN_HEIGHT = "2400"
        private const val PORTAL_ACCEPT = "application/json, text/javascript, */*; q=0.01"
        private const val UCENTER_ACCEPT = "application/json, text/plain, */*"

        private val JS_LOCATION_REGEX = Regex(
            "(?:window\\.|top\\.|self\\.)?location(?:\\.href)?\\s*=\\s*['\"]([^'\"]+)['\"]",
            RegexOption.IGNORE_CASE,
        )
        private val META_REFRESH_REGEX = Regex(
            "<meta[^>]+http-equiv\\s*=\\s*['\"]?refresh['\"]?[^>]+content\\s*=\\s*['\"][^'\"]*url\\s*=\\s*([^'\";\\s>]+)",
            RegexOption.IGNORE_CASE,
        )
        private val YEAR_MONTH_PREFIX_REGEX = Regex("""^(\d{4})[-/](\d{2})""")
        private val LOCKOUT_KEYWORDS = listOf("密码", "账号", "锁定", "不存在", "超限", "停用", "冻结", "过期")
        private val BUILTIN_TRUSTED_HOSTS = setOf("192.168.252.210", "192.168.252.211")

        internal fun isTrustedGatewayHost(
            gatewayBaseUrl: String,
            configuredGatewayUrl: String = DEFAULT_GATEWAY_URL,
        ): Boolean {
            val candidateHost = gatewayBaseUrl.toHttpUrlOrNull()?.host?.lowercase() ?: return false
            if (candidateHost in BUILTIN_TRUSTED_HOSTS) return true
            if (candidateHost == "stdu.edu.cn" || candidateHost.endsWith(".stdu.edu.cn")) return true
            val configuredHost = normalizeGatewayUrl(configuredGatewayUrl).toHttpUrlOrNull()?.host?.lowercase()
            return configuredHost != null && candidateHost == configuredHost
        }

        internal fun extractHtmlRedirectUrl(html: String): String? {
            if (html.isBlank()) return null
            JS_LOCATION_REGEX.find(html)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }?.let {
                return it
            }
            META_REFRESH_REGEX.find(html)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }?.let {
                return it
            }
            return null
        }

        internal fun extractPortalContextFromUrl(
            location: String,
            baseProbeUrl: String = DEFAULT_PROBE_URL,
            fallbackGatewayUrl: String = DEFAULT_GATEWAY_URL,
        ): PortalContext? {
            val trimmed = location.trim()
            if (trimmed.isEmpty()) return null
            val resolved = trimmed.toHttpUrlOrNull()
                ?: baseProbeUrl.toHttpUrlOrNull()?.resolve(trimmed)
                ?: return null
            val defaultPort = HttpUrl.defaultPort(resolved.scheme)
            val origin = if (resolved.port == defaultPort) {
                "${resolved.scheme}://${resolved.host}"
            } else {
                "${resolved.scheme}://${resolved.host}:${resolved.port}"
            }
            val ip = resolved.queryParameter("wlanuserip").orEmpty()
                .ifBlank { resolved.queryParameter("clientip").orEmpty() }
                .ifBlank { resolved.queryParameter("userip").orEmpty() }
                .ifBlank { resolved.queryParameter("ip").orEmpty() }
            val mac = resolved.queryParameter("clientmac").orEmpty()
                .ifBlank { resolved.queryParameter("mac").orEmpty() }
                .ifBlank { resolved.queryParameter("wlanusermac").orEmpty() }
            val vlan = resolved.queryParameter("vlan").orEmpty().ifBlank { "0.0" }
            val domain = resolved.queryParameter("domain").orEmpty()
            val acName = resolved.queryParameter("wlanacname").orEmpty()
                .ifBlank { resolved.queryParameter("acname").orEmpty() }
            return PortalContext(
                gatewayBaseUrl = origin.ifBlank { normalizeGatewayUrl(fallbackGatewayUrl) },
                ip = ip,
                mac = mac,
                vlan = vlan,
                domain = domain,
                acName = acName,
            )
        }

        internal fun parsePortalLoginResponse(root: JsonObject, nowMillis: Long): PortalLoginStep {
            val code = root.intVal("code") ?: -1
            val msg = root.str("msg")
            val dataElem = root["data"]
            val dataObj = dataElem as? JsonObject

            return when (code) {
                0 -> PortalLoginStep.Success(msg.ifBlank { "校园网认证成功" })
                2 -> {
                    val items = extractDataArray(dataElem)
                    val parsed = items.mapNotNull { elem ->
                        val obj = elem as? JsonObject ?: return@mapNotNull null
                        val id = obj.str("id")
                        if (id.isBlank()) return@mapNotNull null
                        val acct = obj.str("pxyacct").ifBlank { obj.str("account") }
                        val ispName = obj.str("isp_name").ifBlank { obj.str("ispName") }
                        val enabled = obj.boolVal("enable", true)
                        val label = when {
                            ispName.isNotBlank() && acct.isNotBlank() -> "$ispName · $acct"
                            acct.isNotBlank() -> acct
                            ispName.isNotBlank() -> ispName
                            else -> "代理账号 $id"
                        }
                        enabled to CampusNetSelectionOption(
                            id = id,
                            label = label,
                            ispName = ispName,
                            isCurrent = obj.boolVal("is_current", false),
                        )
                    }
                    val enabledOnly = parsed.filter { it.first }.map { it.second }
                    val options = enabledOnly.ifEmpty { parsed.map { it.second } }
                    PortalLoginStep.NeedSelection(CampusNetSelectionType.RADIUS_PROXY, options)
                }
                7 -> {
                    val items = extractDataArray(dataElem)
                    val options = items.mapNotNull { elem ->
                        val obj = elem as? JsonObject ?: return@mapNotNull null
                        val id = obj.str("id")
                        if (id.isBlank()) return@mapNotNull null
                        val name = obj.str("name").ifBlank { obj.str("text") }
                        CampusNetSelectionOption(
                            id = id,
                            label = name.ifBlank { "运营商 $id" },
                            ispName = name,
                            isCurrent = obj.boolVal("is_current", false),
                        )
                    }
                    PortalLoginStep.NeedSelection(CampusNetSelectionType.PORTAL_ISP, options)
                }
                3 -> PortalLoginStep.LockedOut(
                    reason = msg.ifBlank { "校园网要求修改密码，请先修改后再登录" },
                )
                4 -> {
                    val ttlSec = dataObj?.longVal("ttl") ?: 0L
                    val lockedUntil = if (ttlSec > 0L) nowMillis + ttlSec * 1000L else 0L
                    PortalLoginStep.LockedOut(
                        reason = msg.ifBlank { "账号已暂时锁定，请稍后再试" },
                        lockedUntilMillis = lockedUntil,
                        remainingAttempts = 0,
                    )
                }
                5 -> {
                    val remaining = dataObj?.intVal("remaining_attempts")
                    val lockMinutes = dataObj?.intVal("lock_time_minutes")
                    val baseReason = msg.ifBlank { "账号或密码错误" }
                    val detail = buildString {
                        append(baseReason)
                        if (remaining != null && !baseReason.contains(remaining.toString())) {
                            append("（剩余尝试次数：")
                            append(remaining)
                            if (lockMinutes != null && lockMinutes > 0) {
                                append("，超限将锁定 ")
                                append(lockMinutes)
                                append(" 分钟")
                            }
                            append("）")
                        }
                    }
                    PortalLoginStep.LockedOut(
                        reason = detail,
                        lockedUntilMillis = 0L,
                        remainingAttempts = remaining,
                    )
                }
                8 -> PortalLoginStep.Failure(msg.ifBlank { "当前账号未开通校园网服务或套餐" })
                else -> {
                    val reason = msg.ifBlank { "认证失败（错误码：$code）" }
                    if (LOCKOUT_KEYWORDS.any { keyword -> reason.contains(keyword) }) {
                        PortalLoginStep.LockedOut(reason = reason)
                    } else {
                        PortalLoginStep.Failure(reason)
                    }
                }
            }
        }

        internal fun aggregateTraffic(
            onlineDevices: List<CampusNetOnlineDevice>,
            logs: List<CampusNetAuthLogItem>,
            currentMonth: YearMonth,
        ): TrafficSummary {
            val currentDevices = onlineDevices.filter { it.isCurrent }
            val currentSessionBytes = when {
                currentDevices.isNotEmpty() -> currentDevices.sumOf { it.totalTrafficBytes.coerceAtLeast(0L) }
                onlineDevices.isNotEmpty() -> onlineDevices.sumOf { it.totalTrafficBytes.coerceAtLeast(0L) }
                else -> 0L
            }

            val allSessions = HashMap<String, Long>()
            var anonAll = 0L
            val monthSessions = HashMap<String, Long>()
            var anonMonth = 0L
            val targetMonth = currentMonth.toString() // YYYY-MM

            for (log in logs) {
                val bytes = log.totalTrafficBytes.coerceAtLeast(0L)
                val sid = log.sessionId.trim()
                if (sid.isNotEmpty()) {
                    allSessions[sid] = maxOf(allSessions[sid] ?: 0L, bytes)
                } else {
                    anonAll += bytes
                }
                if (matchesYearMonth(log.startTime, targetMonth, assumeCurrentWhenNoDate = false)) {
                    if (sid.isNotEmpty()) {
                        monthSessions[sid] = maxOf(monthSessions[sid] ?: 0L, bytes)
                    } else {
                        anonMonth += bytes
                    }
                }
            }

            for (dev in onlineDevices) {
                val bytes = dev.totalTrafficBytes.coerceAtLeast(0L)
                val sid = dev.sessionId.trim()
                if (sid.isNotEmpty()) {
                    allSessions[sid] = maxOf(allSessions[sid] ?: 0L, bytes)
                } else {
                    anonAll += bytes
                }
                if (matchesYearMonth(dev.startTime, targetMonth, assumeCurrentWhenNoDate = true)) {
                    if (sid.isNotEmpty()) {
                        monthSessions[sid] = maxOf(monthSessions[sid] ?: 0L, bytes)
                    } else {
                        anonMonth += bytes
                    }
                }
            }

            return TrafficSummary(
                currentSessionBytes = currentSessionBytes,
                monthBytes = monthSessions.values.sum() + anonMonth,
                last30DaysBytes = allSessions.values.sum() + anonAll,
            )
        }

        private fun matchesYearMonth(
            startTime: String,
            targetYearMonth: String,
            assumeCurrentWhenNoDate: Boolean,
        ): Boolean {
            val match = YEAR_MONTH_PREFIX_REGEX.find(startTime.trim())
                ?: return assumeCurrentWhenNoDate
            val ym = "${match.groupValues[1]}-${match.groupValues[2]}"
            return ym == targetYearMonth
        }

        private fun extractDataArray(dataElem: JsonElement?): JsonArray = when (dataElem) {
            is JsonArray -> dataElem
            is JsonObject -> dataElem.arr("list") ?: JsonArray(emptyList())
            else -> JsonArray(emptyList())
        }
    }
}

private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

private fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray

private fun JsonObject.str(key: String): String {
    val prim = this[key] as? JsonPrimitive ?: return ""
    if (prim is JsonNull) return ""
    return prim.content
}

private fun JsonObject.intVal(key: String): Int? {
    val prim = this[key] as? JsonPrimitive ?: return null
    if (prim is JsonNull) return null
    prim.intOrNull?.let { return it }
    prim.doubleOrNull?.takeIf { it.isFinite() }?.let { return it.toInt() }
    return prim.content.trim().toIntOrNull()
}

private fun JsonObject.longVal(key: String): Long? {
    val prim = this[key] as? JsonPrimitive ?: return null
    if (prim is JsonNull) return null
    prim.longOrNull?.let { return it }
    prim.doubleOrNull?.takeIf { it.isFinite() }?.let { return it.toLong() }
    return prim.content.trim().toLongOrNull()
}

private fun JsonObject.boolVal(key: String, default: Boolean): Boolean {
    val prim = this[key] as? JsonPrimitive ?: return default
    if (prim is JsonNull) return default
    prim.booleanOrNull?.let { return it }
    prim.intOrNull?.let { return it != 0 }
    return when (prim.content.trim().lowercase()) {
        "true", "1", "yes" -> true
        "false", "0", "no" -> false
        else -> default
    }
}
