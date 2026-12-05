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
     * Checks whether the user currently holds any usable water coupon for this machine
     * via `mtop.tmall.campus.share.water.coupon.list.get` (same check as official H5 page).
     */
    fun availableCouponCount(info: WaterDeviceInfo): Int {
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
        val response = rootData?.optJSONObject("data")?.optJSONObject("response")
            ?: rootData?.optJSONObject("response")
        return response?.optJSONArray("canUseList")?.length() ?: 0
    }

    fun start(
        resNo: String,
        source: String = "FAST_START",
        smartSelectCoupon: Boolean = false,
    ): StartResult {
        val payload = linkedMapOf<String, Any?>(
            "deviceId" to resNo,
            "paymentChannel" to PAYMENT_CHANNEL,
        )
        if (smartSelectCoupon) payload["smartSelectCoupon"] = true
        if (source.isNotBlank()) payload["deviceConsumeSourceStr"] = source
        val body = client.call(API_WATER_START, payload)
        val data = JSONObject(body).optJSONObject("data")
        return StartResult(
            isvOrderId = data?.optString("isvOrderId").orEmpty(),
            serviceInfoId = data?.optString("shareServiceInfoId").orEmpty(),
            raw = body,
        )
    }

    /** Stops active drinking session (`mtop.tmall.campus.share.applet.device.water.stop`, official payload `{"deviceId": resNo}`). */
    fun stop(resNo: String): String =
        client.call(API_WATER_STOP, mapOf("deviceId" to resNo))

    fun campusProbeOk(): Boolean = runCatching {
        client.call(API_CAMPUS_USER, emptyMap())
        true
    }.getOrDefault(false)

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
