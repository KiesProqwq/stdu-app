package top.kiespro.stdu.data.water

import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

class VoucherSessionExpired(message: String = "淘宝闪购登录态已过期，请重新登录") : IOException(message)

data class VoucherInfo(
    val hidden: Boolean,
    val claimed: Boolean,
    val title: String,
    val subtitle: String,
)

data class VoucherDrawResult(
    val success: Boolean,
    val alreadyClaimed: Boolean,
    val code: String,
    val message: String,
)

sealed class VoucherOutcome {
    data class Claimed(val title: String, val subtitle: String, val freshlyClaimed: Boolean) : VoucherOutcome()
    data class Unavailable(val reason: String) : VoucherOutcome()
    data class Failed(val reason: String) : VoucherOutcome()
}

/**
 * Taobao Flash-Buy (Ele.me ALSC) client for the Tmall Campus 0.1 CNY daily drinking water voucher.
 *
 * Flow derived from `et-union/home` (`@ali/ad-weex-mod-student-combined-rights`):
 * 1. `mtop.alibaba.alsc.guide.delivery.pageinfo.query` -> resolve `tmWaterCoupon.deliveryPlanId` (fallback `60003951`)
 * 2. `mtop.alibaba.o2o.alsc.play.delivery.et` -> check `isHide` & `hasDrawCoupon`
 * 3. `mtop.alibaba.o2o.alsc.play.draw.v2` (`action=draw`) -> claim voucher (`code` 200/201)
 */
class WaterVoucherApi(
    private val cookies: MutableMap<String, String> = linkedMapOf(),
    private val gatewayPrefix: String = DEFAULT_GATEWAY_PREFIX,
    private val appKey: String = MtopClient.APP_KEY,
    private val timeoutMs: Int = 15_000,
) {
    fun token(): String = MtopClient.parseToken(cookies[TOKEN_COOKIE])
    fun exportCookies(): Map<String, String> = LinkedHashMap(cookies)

    /** Returns Ele.me localId/havanaId when session is valid, or null when not logged in. */
    fun checkSession(): String? {
        val body = call(API_SESSION_CHECK, emptyMap(), requireSuccess = false)
        val root = JSONObject(body)
        val data = root.optJSONObject("data") ?: return null
        if (data.optString("errorCode") == "000502") return null
        val value = data.optJSONObject("value") ?: return null
        val localId = value.optString("localId").takeIf { it.isNotBlank() && it != "0" }
        val havanaId = value.optString("havanaId").takeIf { it.isNotBlank() && it != "0" }
        return localId ?: havanaId
    }

    /** Dynamically resolves current `tmWaterCoupon.deliveryPlanId` from the campus venue page schema. */
    fun fetchPlanId(): String = runCatching {
        val data = linkedMapOf<String, Any?>(
            "scene" to SCENE_SHORT_CODE,
            "extend" to WaterJson.stringify(
                linkedMapOf(
                    "referer" to PAGE_REFERER_URL,
                    "contentFormat" to "json",
                ),
            ),
            "experimentInfo" to "{}",
            "latitude" to DEFAULT_LATITUDE,
            "longitude" to DEFAULT_LONGITUDE,
        )
        val body = call(API_PAGE_INFO, data)
        val content = JSONObject(body)
            .optJSONObject("data")
            ?.optJSONObject("result")
            ?.opt("content")
        val contentObj = when (content) {
            is JSONObject -> content
            is String -> if (content.isNotBlank()) JSONObject(content) else null
            else -> null
        } ?: return@runCatching DEFAULT_PLAN_ID

        val components = contentObj.optJSONArray("components") ?: return@runCatching DEFAULT_PLAN_ID
        for (i in 0 until components.length()) {
            val comp = components.optJSONObject(i) ?: continue
            if (comp.optString("name") != STUDENT_RIGHTS_COMPONENT) continue
            val coupon = comp.optJSONObject("data")?.optJSONObject("tmWaterCoupon") ?: continue
            val planId = coupon.optString("deliveryPlanId").trim()
            if (planId.isNotBlank()) return@runCatching planId
        }
        DEFAULT_PLAN_ID
    }.getOrDefault(DEFAULT_PLAN_ID)

    fun queryVoucher(planId: String, userId: String = ""): VoucherInfo {
        val payload = linkedMapOf<String, Any?>(
            "identityId" to userId,
            "longitude" to DEFAULT_LONGITUDE,
            "latitude" to DEFAULT_LATITUDE,
            "shortCode" to SCENE_SHORT_CODE,
            "spm" to "$SPM_AB.tm-water-coupon",
            "planId" to planId,
            "extend" to WaterJson.stringify(linkedMapOf("referer" to PAGE_REFERER_URL)),
            "experimentInfo" to "{}",
        )
        val body = call(API_PLAY_DELIVERY_ET, payload, extraHeaders = mapOf("asac" to DEFAULT_ASAC))
        val inner = JSONObject(body)
            .optJSONObject("data")
            ?.optJSONObject("result")
            ?.optJSONObject("result")
            ?: return VoucherInfo(hidden = true, claimed = false, title = DEFAULT_TITLE, subtitle = "")

        return VoucherInfo(
            hidden = inner.optBoolean("isHide", true),
            claimed = inner.optBoolean("hasDrawCoupon", false),
            title = inner.optString("mainHeadline").ifBlank { DEFAULT_TITLE },
            subtitle = inner.optString("subHeadline"),
        )
    }

    fun drawVoucher(planId: String, userId: String = ""): VoucherDrawResult {
        val payload = linkedMapOf<String, Any?>(
            "identityId" to userId,
            "latitude" to DEFAULT_LATITUDE,
            "longitude" to DEFAULT_LONGITUDE,
            "shortCode" to SCENE_SHORT_CODE,
            "spm" to SPM_AB,
            "experimentInfo" to "{}",
            "planId" to planId,
            "action" to "draw",
            "extend" to WaterJson.stringify(linkedMapOf("referer" to PAGE_REFERER_URL)),
        )
        val body = call(API_PLAY_DRAW_V2, payload, extraHeaders = mapOf("asac" to DEFAULT_ASAC))
        val inner = JSONObject(body)
            .optJSONObject("data")
            ?.optJSONObject("result")
            ?.optJSONObject("result")
            ?: return VoucherDrawResult(success = false, alreadyClaimed = false, code = "", message = "领券响应为空")

        val code = inner.optString("code")
        val msg = inner.optString("msg")
        val success = code in DRAW_SUCCESS_CODES
        val already = !success && (msg.contains("已领") || msg.contains("上限") || msg.contains("重复"))
        return VoucherDrawResult(
            success = success,
            alreadyClaimed = already,
            code = code,
            message = msg,
        )
    }

    /** Full daily check-and-claim workflow. Throws [VoucherSessionExpired] when `.ele.me` session expired. */
    fun checkAndClaim(userId: String = ""): VoucherOutcome {
        val planId = fetchPlanId()
        val info = queryVoucher(planId, userId)
        if (info.claimed) {
            return VoucherOutcome.Claimed(
                title = info.title,
                subtitle = info.subtitle.ifBlank { DEFAULT_CLAIMED_SUBTITLE },
                freshlyClaimed = false,
            )
        }
        if (info.hidden) {
            return VoucherOutcome.Unavailable("今日饮水券活动暂未开放")
        }
        val draw = drawVoucher(planId, userId)
        if (draw.success || draw.alreadyClaimed) {
            val refreshed = runCatching { queryVoucher(planId, userId) }.getOrNull()
            return VoucherOutcome.Claimed(
                title = refreshed?.title?.ifBlank { info.title } ?: info.title,
                subtitle = refreshed?.subtitle?.ifBlank { DEFAULT_CLAIMED_SUBTITLE } ?: DEFAULT_CLAIMED_SUBTITLE,
                freshlyClaimed = draw.success,
            )
        }
        return VoucherOutcome.Failed(draw.message.ifBlank { "领取失败（${draw.code.ifBlank { "未知状态" }}）" })
    }

    internal fun call(
        api: String,
        data: Map<String, Any?>,
        version: String = "1.0",
        extraHeaders: Map<String, String> = emptyMap(),
        requireSuccess: Boolean = true,
        maxRetry: Int = 2,
    ): String {
        var lastErr: MtopError? = null
        for (attempt in 0..maxRetry) {
            val payload = WaterJson.stringify(data)
            val t = System.currentTimeMillis().toString()
            val url = buildUrl(api, version, t, payload)
            val (body, setCookies) = httpPost(url, payload, extraHeaders)
            absorb(setCookies)

            val ret = MtopClient.parseRet(body)
            val first = ret.firstOrNull().orEmpty()
            if (first.startsWith("SUCCESS")) return body

            val err = MtopError(ret, body)
            lastErr = err
            if (attempt < maxRetry && err.retryable) continue
            if (isElemeSessionExpired(err, body)) {
                if (!requireSuccess) return body
                throw VoucherSessionExpired()
            }
            if (!requireSuccess) return body
            throw err
        }
        throw lastErr ?: MtopError(listOf("FAIL_SYS_UNKNOWN::未知失败"))
    }

    private fun isElemeSessionExpired(err: MtopError, body: String): Boolean {
        if (err.code in SESSION_EXPIRED_CODES) return true
        val errCode = runCatching { JSONObject(body).optJSONObject("data")?.optString("errorCode") }.getOrNull()
        return errCode == "000502"
    }

    private fun buildUrl(api: String, version: String, t: String, payload: String): String {
        val q = listOf(
            "jsv" to "2.7.3",
            "appKey" to appKey,
            "t" to t,
            "sign" to MtopClient.sign(token(), t, appKey, payload),
            "api" to api,
            "v" to version,
            "type" to "originaljson",
            "dataType" to "json",
            "ttid" to TTID,
        ).joinToString("&") { (k, v) -> "$k=${URLEncoder.encode(v, "UTF-8")}" }
        val base = gatewayPrefix.trimEnd('/')
        return "$base/$api/$version/?$q"
    }

    private fun httpPost(
        url: String,
        payload: String,
        extraHeaders: Map<String, String>,
    ): Pair<String, List<String>> {
        val formBytes = ("data=" + URLEncoder.encode(payload, "UTF-8")).toByteArray(Charsets.UTF_8)
        val conn = try {
            (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Referer", "https://tb.ele.me/")
                setRequestProperty("Origin", "https://tb.ele.me")
                setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                setRequestProperty("Accept", "application/json")
                setRequestProperty("x-ele-ua", X_ELE_UA)
                setRequestProperty("x-decode-ua", "false")
                extraHeaders.forEach { (k, v) -> setRequestProperty(k, v) }
                if (cookies.isNotEmpty()) setRequestProperty("Cookie", cookieHeader())
            }
        } catch (e: Throwable) {
            throw MtopError(listOf("NETWORK_ERROR::${e.message ?: e.javaClass.simpleName}"))
        }

        return try {
            conn.outputStream.use { it.write(formBytes) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() } ?: ""
            val setCookies = MtopClient.extractSetCookies(conn.headerFields)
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

    internal fun absorb(setCookies: List<String>) {
        for (raw in setCookies) {
            val first = raw.substringBefore(';')
            val name = first.substringBefore('=', "").trim()
            if (name.isEmpty() || !first.contains('=')) continue
            val value = first.substringAfter('=', "").trim()
            if (value.isEmpty() && name in PROTECTED_SESSION_COOKIES) continue
            cookies[name] = value
        }
    }

    private fun cookieHeader(): String =
        cookies.entries.joinToString("; ") { "${it.key}=${it.value}" }

    companion object {
        const val DEFAULT_GATEWAY_PREFIX = "https://waimai-guide.ele.me/h5"
        const val LOGIN_URL = "https://h5.ele.me/login/#/?from=https%3A%2F%2Ftb.ele.me%2F"
        const val FALLBACK_LOGIN_URL = "https://tb.ele.me/wow/msite/act/login"
        const val SCENE_SHORT_CODE = "e4b4863348aa4b01bb05c3f768bec414"
        const val DEFAULT_PLAN_ID = "60003951"
        const val DEFAULT_ASAC = "2A20B259IKRJS99WQ6SC3Q"
        const val SPM_AB = "a2f6g.33780595"
        const val STUDENT_RIGHTS_COMPONENT = "@ali/ad-weex-mod-student-combined-rights"

        const val API_SESSION_CHECK = "mtop.alsc.user.session.ele.check"
        const val API_PAGE_INFO = "mtop.alibaba.alsc.guide.delivery.pageinfo.query"
        const val API_PLAY_DELIVERY_ET = "mtop.alibaba.o2o.alsc.play.delivery.et"
        const val API_PLAY_DRAW_V2 = "mtop.alibaba.o2o.alsc.play.draw.v2"

        const val DEFAULT_TITLE = "天猫校园专享饮水券"
        const val DEFAULT_CLAIMED_SUBTITLE = "今日饮水券已领取，接水自动抵扣"

        private const val TOKEN_COOKIE = "_m_h5_tk"
        private const val TTID = "H5@Web_android_11.25.6"
        private const val DEFAULT_LATITUDE = "38.0816"
        private const val DEFAULT_LONGITUDE = "114.5152"
        private const val PAGE_REFERER_URL =
            "https://tb.ele.me/wow/z/uniapp/1100497/ad-miniapp/et-union/home" +
                "?afcflow=com.tmall.campus.and" +
                "&channelInfo=%7B%22subSubChannel%22%3A%22miniapp.taobao.etpure%22%7D" +
                "&alsc_exsrc=ES0008401044" +
                "&scene=$SCENE_SHORT_CODE" +
                "&page_name=union-brand" +
                "&packageName=com.tmall.campus.and"

        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/120.0 Mobile Safari/537.36 AliApp(TB/10.30.0)"

        private const val X_ELE_UA =
            "RenderWay/H5 H5Version/11.25.6 AppName/tb Taobao/10.30.0 " +
                "channel/mini_app subChannel/miniapp.taobao subSubChannel/miniapp.taobao.etpure " +
                "Latitude/$DEFAULT_LATITUDE Longitude/$DEFAULT_LONGITUDE AliApp(TB/10.30.0)"

        private val DRAW_SUCCESS_CODES = setOf("200", "201")
        private val SESSION_EXPIRED_CODES = setOf("FAIL_SYS_SESSION_EXPIRED", "FAIL_SYS_ILLEGAL_ACCESS")
        private val PROTECTED_SESSION_COOKIES = setOf("SID", "USERID", "cookie2", "unb", "munb")
    }
}
