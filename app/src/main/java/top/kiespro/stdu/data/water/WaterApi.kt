package top.kiespro.stdu.data.water

import org.json.JSONObject
import java.net.URLDecoder

enum class WaterProvider(val id: String, val label: String) {
    TMALL("tmall", "天猫校园"),
    LIFE798("life798", "慧生活798");

    companion object {
        fun fromId(id: String?): WaterProvider = entries.firstOrNull { it.id == id } ?: TMALL
    }
}

data class WaterDevice(
    val id: String,
    val name: String,
    val address: String = "",
    val provider: WaterProvider = WaterProvider.TMALL,
) {
    /** Widget binding id keeps bare id for life-798 backwards-compatibility and prefixes `tmall:` for Tmall. */
    val widgetDeviceId: String
        get() = if (provider == WaterProvider.TMALL) "tmall:$id" else id

    companion object {
        fun parseWidgetDeviceId(raw: String): Pair<WaterProvider, String> =
            if (raw.startsWith("tmall:")) WaterProvider.TMALL to raw.removePrefix("tmall:")
            else WaterProvider.LIFE798 to raw
    }
}

data class ScannedDevice(
    val raw: String,
    val code: String,
) {
    val valid: Boolean get() = code.isNotBlank()
}

data class WaterDeviceInfo(
    val query: String,
    val resNo: String,
    val deviceId: String,
    val name: String,
    val address: String,
    val building: String,
    val campus: String,
    val online: Boolean,
    val canUse: Boolean,
    val inBusinessTime: Boolean,
    val runningStatus: String,
    val faultText: String,
    val campusAreaId: Long = 0L,
    val deviceType: String = "DRINKING_MACHINE",
    val isv: String = TmallWaterApi.ISV,
    val maxOutWaterAmount: Int = 200,
) {
    val unlockable: Boolean get() = canUse && online && inBusinessTime && faultText.isBlank()
    fun toSaved(): WaterDevice = WaterDevice(
        id = resNo,
        name = name.ifBlank { "饮水机 $resNo" },
        address = listOf(building, address).filter { it.isNotBlank() }.distinct().joinToString(" · "),
        provider = WaterProvider.TMALL,
    )
}

data class StartResult(
    val isvOrderId: String,
    val serviceInfoId: String,
    val raw: String,
)

data class WaterCoupon(
    val instanceId: String,
    val name: String,
    val isExchange: Boolean,
    val promotionDetail: Map<String, Any?>,
)

sealed class CampusProbeResult {
    data class Ok(val tokenPresent: Boolean) : CampusProbeResult()
    data class Failed(
        val code: String,
        val detail: String,
        val tokenPresent: Boolean,
        val setCookieCount: Int,
        val guide: String,
    ) : CampusProbeResult()
}

/** Protocol adapted from lmc2007/TMallKey (MIT); see THIRD_PARTY_NOTICES.md. */
class TmallWaterApi(private val client: MtopClient) {

    fun deviceInfo(query: String): WaterDeviceInfo {
        val inner = WaterJson.stringify(
            mapOf(
                "isv" to ISV,
                "businessType" to BUSINESS_TYPE,
                "resNo" to query,
                "paymentChannel" to PAYMENT_CHANNEL,
            ),
        )
        val body = client.call(
            API_DEVICE_INFO,
            mapOf("requestType" to "DEVICE_INFO_GET", "requestJson" to inner),
        )
        val data = JSONObject(body).optJSONObject("data")?.optJSONObject("data")
            ?: throw MtopError(listOf("EMPTY::设备信息为空"))
        val d = data.optJSONObject("deviceResponse")
            ?: throw MtopError(listOf("EMPTY::设备信息结构异常"))
        val biz = data.optJSONObject("bizTimeConfig")
        val bizAttr = data.optJSONObject("deviceBusinessAttributeDTO")
        val maxWithholdYuan = d.optDouble("maxWithholdAmountYuan", Double.NaN)
        val maxAmountFen = if (!maxWithholdYuan.isNaN() && maxWithholdYuan > 0.0) {
            Math.round(maxWithholdYuan * 100.0).toInt()
        } else {
            DEFAULT_MAX_OUT_WATER_AMOUNT
        }

        return WaterDeviceInfo(
            query = query,
            resNo = d.optString("deviceCode").ifBlank { query },
            deviceId = d.optString("deviceId"),
            name = d.optString("deviceName").ifBlank { "饮水机" },
            address = d.optString("address"),
            building = d.optString("buildingName"),
            campus = d.optString("campusAreaName"),
            online = d.optString("onlineStatus").uppercase() != "OFFLINE",
            canUse = d.optBoolean("deviceCanUse", true),
            inBusinessTime = biz?.optBoolean("isInBusinessTime", true) ?: true,
            runningStatus = d.optString("runningStatus"),
            faultText = d.optString("faultInfo").ifBlank {
                if (d.optString("faultStatus") == "WELL_FUNCTIONING") "" else d.optString("errorMsg")
            },
            campusAreaId = d.optLong("campusAreaId", d.optString("campusAreaId").toLongOrNull() ?: 0L),
            deviceType = d.optString("deviceType").ifBlank { DEVICE_DRINKING },
            isv = bizAttr?.optString("isv")?.takeIf { it.isNotBlank() } ?: ISV,
            maxOutWaterAmount = maxAmountFen,
        )
    }

    /**
     * Fetches usable water coupons for this machine via `mtop.tmall.campus.share.water.coupon.list.get`
     * and converts each item into the exact `promotionDetailDTOListStr` entry used by official H5 `en(e)`.
     */
    fun fetchUsableCoupons(info: WaterDeviceInfo): List<WaterCoupon> {
        val inner = linkedMapOf<String, Any?>(
            "businessType" to BUSINESS_TYPE,
            "orderTypeCode" to "SERVICE_ORDER",
            "resNo" to info.resNo,
            "deviceId" to info.deviceId.ifBlank { info.resNo },
            "paymentChannel" to PAYMENT_CHANNEL,
            "deviceType" to info.deviceType.ifBlank { DEVICE_DRINKING },
            "isv" to info.isv.ifBlank { ISV },
            "maxOutWaterAmount" to info.maxOutWaterAmount,
        )
        if (info.campusAreaId > 0L) inner["campusAreaCode"] = info.campusAreaId
        val body = client.call(
            API_WATER_COUPON_LIST,
            mapOf(
                "requestType" to "WATER_COUPON_INSTANCE_LIST",
                "requestJson" to WaterJson.stringify(inner),
            ),
        )
        val rootData = JSONObject(body).optJSONObject("data")
        val innerData = rootData?.optJSONObject("data")
        val canUse = innerData?.optJSONObject("response")?.optJSONArray("canUseList")
            ?: rootData?.optJSONObject("response")?.optJSONArray("canUseList")
            ?: innerData?.optJSONArray("canUseList")
            ?: rootData?.optJSONArray("canUseList")
            ?: return emptyList()

        return buildList {
            for (i in 0 until canUse.length()) {
                val item = canUse.optJSONObject(i) ?: continue
                add(parseCoupon(item))
            }
        }
    }

    fun start(
        resNo: String,
        source: String = "FAST_START",
        smartSelectCoupon: Boolean = false,
        promotionDetail: Map<String, Any?>? = null,
    ): StartResult {
        val payload = linkedMapOf<String, Any?>(
            "deviceId" to resNo,
            "paymentChannel" to PAYMENT_CHANNEL,
        )
        when {
            promotionDetail != null && promotionDetail.isNotEmpty() ->
                payload["promotionDetailDTOListStr"] = WaterJson.stringify(listOf(promotionDetail))
            smartSelectCoupon ->
                payload["smartSelectCoupon"] = true
        }
        if (source.isNotBlank()) payload["deviceConsumeSourceStr"] = source
        val body = client.call(API_WATER_START, payload)
        val data = JSONObject(body).optJSONObject("data")
        return StartResult(
            isvOrderId = data?.optString("isvOrderId").orEmpty(),
            serviceInfoId = data?.optString("shareServiceInfoId").orEmpty(),
            raw = body,
        )
    }

    private fun parseCoupon(e: JSONObject): WaterCoupon {
        val reverseType = optNonNull(e, "activityCouponReverseType") as? String
        val isExchange = reverseType == "EXCHANGE_COUPON"
        val detail = linkedMapOf<String, Any?>()
        fun putIfPresent(dstKey: String, value: Any?) {
            if (value != null && value !== JSONObject.NULL) detail[dstKey] = value
        }
        putIfPresent("activitySourceType", optNonNull(e, "activitySourceType"))
        putIfPresent("outActivityInstanceId", optNonNull(e, "outActivityInstanceId"))
        putIfPresent("promotionActivityId", optNonNull(e, "activityId"))
        putIfPresent("promotionBizCode", optNonNull(e, "activityBizCode"))
        putIfPresent("promotionFee", if (isExchange) calcExchangePromotionFeeFen(e) else optNonNull(e, "couponStartFee"))
        putIfPresent("promotionInstanceId", optNonNull(e, "activityInstanceId"))
        putIfPresent("promotionName", optNonNull(e, "activityName"))
        putIfPresent("promotionTool", optNonNull(e, "toolCode"))
        if (isExchange) {
            putIfPresent("couponReverseType", reverseType)
            putIfPresent("exchangeType", optNonNull(e, "exchangeType"))
            putIfPresent("userPayAmount", optNonNull(e, "userPayAmount"))
            putIfPresent("userPayAmountYuan", optNonNull(e, "userPayAmountYuan"))
            putIfPresent("singleDiscountMoney", optNonNull(e, "singleDiscountMoney"))
            putIfPresent("singleDiscountMoneyYuan", optNonNull(e, "singleDiscountMoneyYuan"))
        }
        return WaterCoupon(
            instanceId = e.optString("activityInstanceId"),
            name = e.optString("activityName").ifBlank { "饮水券" },
            isExchange = isExchange,
            promotionDetail = detail,
        )
    }

    private fun optNonNull(obj: JSONObject, key: String): Any? =
        if (!obj.has(key) || obj.isNull(key)) null else obj.opt(key)

    /** Port of module 80357 `bl(e)` for EXCHANGE_COUPON promotionFee (in fen). */
    private fun calcExchangePromotionFeeFen(e: JSONObject): Long {
        if (e.optString("exchangeType") == "ALL_FREE") return 0L
        fun yuanToFen(key: String): Long? {
            val raw = optNonNull(e, key)?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val v = raw.toDoubleOrNull()?.takeIf { it.isFinite() } ?: return null
            return Math.round(v * 100.0)
        }
        fun rawFen(key: String): Long? {
            val raw = optNonNull(e, key)?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val v = raw.toDoubleOrNull()?.takeIf { it.isFinite() } ?: return null
            return Math.round(v)
        }
        return yuanToFen("userPayAmountYuan")
            ?: rawFen("userPayAmount")
            ?: yuanToFen("displayStartFee")
            ?: yuanToFen("couponStartFeeYuan")
            ?: rawFen("couponStartFee")
            ?: 1L
    }

    /** Stops active drinking session (`mtop.tmall.campus.share.applet.device.water.stop`, official payload `{"deviceId": resNo}`). */
    fun stop(resNo: String): String =
        client.call(API_WATER_STOP, mapOf("deviceId" to resNo))

    fun probeCampusSession(): CampusProbeResult = try {
        client.call(API_CAMPUS_USER, emptyMap())
        CampusProbeResult.Ok(tokenPresent = client.token().isNotBlank())
    } catch (e: MtopError) {
        val guide = when (e.code) {
            "NETWORK_ERROR" ->
                "网络请求失败（${e.detail.ifBlank { "请检查网络或关闭代理/VPN" }}），请确认联网正常后重试。"
            "FAIL_SYS_TOKEN_EMPTY", "FAIL_SYS_TOKEN_EXOIRED", "FAIL_SYS_TOKEN_EXPIRED" ->
                "mtop 令牌握手失败（_m_h5_tk 未成功下发，收到 Set-Cookie=${client.lastSetCookieCount} 条），请关闭代理或稍后重试。"
            "CM_FAIL_BIZ_USER_NOT_LOG_IN", "GET_CAMPUS_USER_ERROR" ->
                "已读到淘宝登录态，但缺少 .confong.cn 校园身份 cookie2。请在配套版天猫校园里点开一次「饮水」或「宿舍」页面等待加载完成，再切回铁大通点击同步。"
            "FAIL_SYS_SESSION_EXPIRED" ->
                "天猫校园登录态已过期，请切回配套版天猫校园重新登录并点开饮水页后再同步。"
            else ->
                "校园接口返回 ${e.code}（${e.human()}），请在配套版天猫校园重新进入饮水页后再试。"
        }
        CampusProbeResult.Failed(
            code = e.code,
            detail = e.detail.ifBlank { e.human() },
            tokenPresent = client.token().isNotBlank(),
            setCookieCount = client.lastSetCookieCount,
            guide = guide,
        )
    } catch (e: Throwable) {
        CampusProbeResult.Failed(
            code = e.javaClass.simpleName,
            detail = e.message.orEmpty(),
            tokenPresent = client.token().isNotBlank(),
            setCookieCount = client.lastSetCookieCount,
            guide = "校园身份校验发生异常，请稍后重试。",
        )
    }

    fun campusProbeOk(): Boolean = probeCampusSession() is CampusProbeResult.Ok

    companion object {
        const val ISV = "CAMPUS"
        const val BUSINESS_TYPE = "WASH_AND_CARE"
        const val PAYMENT_CHANNEL = "TMXY_APP"
        const val DEVICE_DRINKING = "DRINKING_MACHINE"
        private const val DEFAULT_MAX_OUT_WATER_AMOUNT = 200

        const val API_DEVICE_INFO = "mtop.tmall.campus.share.applet.general.device.info"
        const val API_WATER_COUPON_LIST = "mtop.tmall.campus.share.water.coupon.list.get"
        const val API_WATER_START = "mtop.tmall.campus.share.applet.device.water.start"
        const val API_WATER_STOP = "mtop.tmall.campus.share.applet.device.water.stop"
        const val API_CAMPUS_USER = "mtop.tmall.campus.member.app.user.get"
    }
}

/** QR parser for Tmall Campus drinking machines (`https://share.confong.cn/xh?id=tmxy...`, URL-encoded, or bare resNo). */
object QrCodec {
    private val RE_TMXY = Regex("""tmxy(\d{8,24})""", RegexOption.IGNORE_CASE)
    private val RE_BARE = Regex("""^\s*(\d{6,24})\s*$""")
    private val URL_KEYS = setOf("id", "devicecode", "resno", "deviceid")

    fun parse(text: String): ScannedDevice? {
        val raw = runCatching { URLDecoder.decode(text.trim(), "UTF-8") }.getOrDefault(text.trim())
        if (raw.isEmpty()) return null

        val fromUrl = runCatching {
            val q = raw.substringAfter('?', "").substringBefore('#')
            if (q.isEmpty()) "" else q.split('&').firstNotNullOfOrNull { pair ->
                val k = pair.substringBefore('=').lowercase()
                if (k in URL_KEYS) pair.substringAfter('=', "").trim() else null
            } ?: ""
        }.getOrDefault("")

        val code = when {
            fromUrl.isNotBlank() -> fromUrl
            RE_TMXY.containsMatchIn(raw) -> "tmxy" + RE_TMXY.find(raw)!!.groupValues[1]
            RE_BARE.matches(raw) -> RE_BARE.find(raw)!!.groupValues[1]
            else -> return null
        }
        return ScannedDevice(raw = text.trim(), code = code)
    }
}
