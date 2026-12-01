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
        )
    }

    fun start(resNo: String, source: String = "FAST_START"): StartResult {
        val body = client.call(
            API_WATER_START,
            mapOf(
                "deviceId" to resNo,
                "paymentChannel" to PAYMENT_CHANNEL,
                "deviceConsumeSourceStr" to source,
            ),
        )
        val data = JSONObject(body).optJSONObject("data")
        return StartResult(
            isvOrderId = data?.optString("isvOrderId").orEmpty(),
            serviceInfoId = data?.optString("shareServiceInfoId").orEmpty(),
            raw = body,
        )
    }

    fun stop(resNo: String, isvOrderId: String = ""): String {
        val data = mutableMapOf<String, Any?>(
            "deviceId" to resNo,
            "paymentChannel" to PAYMENT_CHANNEL,
        )
        if (isvOrderId.isNotBlank()) data["isvOrderId"] = isvOrderId
        return client.call(API_WATER_STOP, data)
    }

    fun campusProbeOk(): Boolean = runCatching {
        client.call(API_CAMPUS_USER, emptyMap())
        true
    }.getOrDefault(false)

    companion object {
        const val ISV = "CAMPUS"
        const val BUSINESS_TYPE = "WASH_AND_CARE"
        const val PAYMENT_CHANNEL = "TMXY_APP"

        const val API_DEVICE_INFO = "mtop.tmall.campus.share.applet.general.device.info"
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
