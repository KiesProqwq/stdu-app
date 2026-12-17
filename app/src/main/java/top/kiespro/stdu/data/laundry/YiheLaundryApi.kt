package top.kiespro.stdu.data.laundry

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import top.kiespro.stdu.data.network.SharedHttpClient
import java.io.IOException
import java.net.URLEncoder
import java.security.MessageDigest
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

class YiheApiException(message: String) : IOException(message)

data class YiheAccount(
    val phone: String,
    val accId: Int,
    val ispId: Int,
    val balanceLi: Int,
    val giftBalanceLi: Int = 0,
    val accName: String = "",
    val accStatusId: Int = 1,
) {
    /** Total spendable balance in li (1/1000 yuan). */
    val totalBalanceLi: Int get() = balanceLi + giftBalanceLi
}

data class YiheMode(
    val chooseIdx: Int,
    val label: String,
    val priceLi: Int,
)

data class YiheDevice(
    val devMac: String,
    val devId: Int,
    val ispId: Int,
    val ispName: String,
    val areaName: String,
    val devName: String,
    val txTypeId: Int,
    val devPicId: Int,
    val modeId: Int,
    val modes: List<YiheMode>,
) {
    /** txtypeid == 2 means pure 4G IoT (no BLE required). */
    val is4G: Boolean get() = txTypeId == 2

    /** Official UI displays modes from highest tier down while preserving 1-based chooseIdx. */
    val displayModes: List<YiheMode> get() = modes.reversed()
}

data class YiheDeviceStatus(
    val devId: String,
    val devMac: String,
    val isUse: Boolean,
    val online: Boolean,
    val useId: Int,
    val useDesc: String,
    val errId: Int,
    val errDesc: String,
    val onLineDt: String,
    val lastXfDt: String,
    val lastAccId: String,
) {
    val isIdle: Boolean get() = isUse && online && useId == 0 && errId == 0
    val isInUse: Boolean get() = isUse && online && useId == 1
    val isFault: Boolean get() = !isUse || useId == 2 || errId != 0
}

data class YiheOrderResult(
    val orderId: String,
)

class YiheLaundryApi(
    private val baseUrl: String = DEFAULT_BASE_URL,
    private val client: OkHttpClient = defaultClient(),
) {
    suspend fun getDevParaByMac(devMac: String, accTel: String = "0", ispId: Int = 0): YiheDevice {
        val tel = accTel.ifBlank { "0" }
        val payload = JSONObject()
            .put("accTel", tel.toLongOrNull() ?: 0L)
            .put("ispId", ispId)
            .put("devMac", devMac)
        val data = postJson("/getDevParaByMac", payload, tel)
        val resolvedMac = data.optString("devMac").ifBlank { devMac }.uppercase(Locale.ROOT)
        val modes = parseModes(data.optString("listmoney"), data.optString("descript"))
        val devId = data.optString("devid").toIntOrNull() ?: data.optInt("devid", 0)
        val resolvedIspId = data.optString("ispid").toIntOrNull() ?: data.optInt("ispid", 0)
        if (devId <= 0) throw YiheApiException("未找到设备 $resolvedMac 的参数信息")
        return YiheDevice(
            devMac = resolvedMac,
            devId = devId,
            ispId = resolvedIspId,
            ispName = data.optString("ispname"),
            areaName = data.optString("areaname"),
            devName = data.optString("devname").ifBlank { resolvedMac },
            txTypeId = data.optString("txtypeid").toIntOrNull() ?: data.optInt("txtypeid", 0),
            devPicId = data.optString("devpicid").toIntOrNull() ?: data.optInt("devpicid", 0),
            modeId = data.optString("modeid").toIntOrNull() ?: data.optInt("modeid", 0),
            modes = modes,
        )
    }

    suspend fun getDeviceStatus(ispId: Int, devMac: String, accTel: String = "0"): YiheDeviceStatus {
        val tel = accTel.ifBlank { "0" }
        val payload = JSONObject()
            .put("accTel", tel.toLongOrNull() ?: 0L)
            .put("ispId", ispId)
            .put("devMac", devMac)
        val data = postJson("/getDeviceStatus", payload, tel)
        return YiheDeviceStatus(
            devId = data.optString("devId"),
            devMac = data.optString("devMac").ifBlank { devMac },
            isUse = data.optString("isUse", "1").trim() != "0",
            online = data.optString("statusId", "0").trim() == "1",
            useId = data.optString("useId", "0").trim().toIntOrNull() ?: 0,
            useDesc = data.optString("useDesc"),
            errId = data.optString("errId", "0").trim().toIntOrNull() ?: 0,
            errDesc = data.optString("errDesc"),
            onLineDt = data.optString("onLineDt"),
            lastXfDt = data.optString("lastXfDt"),
            lastAccId = data.optString("lastAccId"),
        )
    }

    suspend fun sendSmsCode(phone: String) {
        val tel = phone.trim()
        val payload = JSONObject().put("accTel", tel.toLong())
        postJson("/aliMsgSend", payload, tel)
    }

    suspend fun loginBySms(phone: String, code: String): YiheAccount {
        val tel = phone.trim()
        val payload = JSONObject()
            .put("accTel", tel.toLong())
            .put("msgCode", code.trim())
        val data = postJson("/appMsgLogin", payload, tel)
        return parseAccount(data, tel, allowRetCodeOne = true)
    }

    suspend fun loginByPassword(phone: String, password: String): YiheAccount {
        val tel = phone.trim()
        val payload = JSONObject()
            .put("accTel", tel.toLong())
            .put("accPwd", encryptPassword(password))
        val data = postJson("/appTelLogin", payload, tel)
        return parseAccount(data, tel, allowRetCodeOne = false)
    }

    suspend fun queryAccountInfo(phone: String, ispId: Int, accId: Int): YiheAccount {
        val tel = phone.trim()
        val payload = JSONObject()
            .put("accTel", tel.toLong())
            .put("ispId", ispId)
            .put("accId", accId)
        val data = postJson("/appQryTelInfo", payload, tel)
        return parseAccount(data, tel, allowRetCodeOne = false)
    }

    suspend fun bindIsp(phone: String, ispId: Int, accId: Int): YiheAccount {
        val tel = phone.trim()
        val payload = JSONObject()
            .put("accTel", tel.toLong())
            .put("ispId", ispId)
            .put("accId", accId)
        val data = postJson("/appBindIsp", payload, tel)
        return parseAccount(data, tel, allowRetCodeOne = false, defaultIspId = ispId, defaultAccId = accId)
    }

    suspend fun createOrder(
        phone: String,
        devMac: String,
        ispId: Int,
        accId: Int,
        devId: Int,
        chooseIdx: Int,
    ): YiheOrderResult {
        val payload = JSONObject()
            .put("devMac", devMac)
            .put("ispId", ispId)
            .put("accId", accId)
            .put("devId", devId)
            .put("chooseIdx", chooseIdx)
        val data = postJson("/createXfOrder", payload, phone.trim())
        val orderId = data.optString("orderId").ifBlank { data.optString("xfOrderId") }
        if (orderId.isBlank() || orderId.equals("null", ignoreCase = true)) {
            throw YiheApiException("下单成功但未返回订单号")
        }
        return YiheOrderResult(orderId = orderId)
    }

    suspend fun downQueryCmd(phone: String, ispId: Int, devId: Int, devMac: String) {
        val payload = JSONObject()
            .put("ispId", ispId)
            .put("devId", devId)
            .put("devMac", devMac)
        postJson("/downQueryCmd", payload, phone.trim())
    }

    suspend fun cancelOrder(phone: String, devMac: String, ispId: Int, devId: Int, orderId: String) {
        val tel = phone.trim()
        val payload = JSONObject()
            .put("accTel", tel.toLong())
            .put("devMac", devMac)
            .put("ispId", ispId)
            .put("devId", devId)
            .put("orderId", orderId.toIntOrNull() ?: orderId)
        postJson("/cancelXfOrder", payload, tel)
    }

    suspend fun stopOrder(phone: String, devMac: String, ispId: Int, devId: Int, orderId: String) {
        val tel = phone.trim()
        val payload = JSONObject()
            .put("accTel", tel.toLong())
            .put("devMac", devMac)
            .put("ispId", ispId)
            .put("devId", devId)
            .put("orderId", orderId.toIntOrNull() ?: orderId)
        postJson("/stopXfOrder", payload, tel)
    }

    private suspend fun postJson(path: String, body: JSONObject, accTel: String): JSONObject =
        withContext(Dispatchers.IO) {
            val url = baseUrl.trimEnd('/') + path
            val req = Request.Builder()
                .url(url)
                .header("Authorization", buildAuthHeader(accTel))
                .post(body.toString().toRequestBody(JSON_MEDIA))
                .build()
            client.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw YiheApiException("网络请求失败 (HTTP ${resp.code})")
                }
                if (raw.isBlank()) throw YiheApiException("服务器返回空响应")
                val root = runCatching { JSONObject(raw) }
                    .getOrElse { throw YiheApiException("服务器返回格式异常") }
                val code = root.optInt("code", -1)
                if (code != 0) {
                    val msg = root.optString("msg").ifBlank { root.optString("error") }
                        .ifBlank { "操作失败 (code=$code)" }
                    throw YiheApiException(msg)
                }
                val dataAny = root.opt("data")
                when (dataAny) {
                    is JSONObject -> dataAny
                    is String -> {
                        val trimmed = dataAny.trim()
                        if (trimmed.isBlank() || trimmed == "[]" || trimmed.equals("null", ignoreCase = true)) {
                            JSONObject()
                        } else {
                            runCatching { JSONObject(trimmed) }.getOrDefault(JSONObject())
                        }
                    }
                    else -> JSONObject()
                }
            }
        }

    private fun parseAccount(
        data: JSONObject,
        fallbackPhone: String,
        allowRetCodeOne: Boolean,
        defaultIspId: Int = 0,
        defaultAccId: Int = 0,
    ): YiheAccount {
        val retCode = data.optInt("retCode", 0)
        val ok = retCode == 0 || (allowRetCodeOne && retCode == 1)
        if (!ok) {
            val msg = data.optString("retMsg").ifBlank { "账号校验失败 ($retCode)" }
            throw YiheApiException(msg)
        }
        val statusId = data.optInt("accStatusId", 1)
        if (statusId == 2) throw YiheApiException("该一合物联账户已销户")
        val phone = data.optString("accTel").ifBlank { fallbackPhone }
        val accId = data.optInt("accId", defaultAccId)
        val ispId = data.optInt("ispId", defaultIspId)
        if (accId <= 0) throw YiheApiException("未获取到有效账户 ID")
        return YiheAccount(
            phone = phone,
            accId = accId,
            ispId = ispId,
            balanceLi = data.optInt("accMr", 0),
            giftBalanceLi = data.optInt("accMg", 0),
            accName = data.optString("accName"),
            accStatusId = statusId,
        )
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://www.szyhznkj.net/xcxInterface/app"
        const val DEFAULT_STDU_ISP_ID = 1999
        const val ALIPAY_APP_ID = "2018121762556958"
        const val YIHE_PACKAGE = "com.yhwl.myapplication"
        const val ALIPAY_PACKAGE = "com.eg.android.AlipayGphone"

        private const val SIGN_KEY = "appYhznkjyxgs2505"
        private const val AES_KEY = "P12appYhznkjyxgs"
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
        private val ZONE_GMT8: ZoneId = ZoneId.of("Asia/Shanghai")
        private val AUTH_TS_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMddHHmmss", Locale.CHINA)
        private val SQL_TS_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.CHINA)

        private val DEV_MAC_REGEX = Regex("(?i)(?:^|[?&]name=|\\b)(YH[A-Z0-9]{6,20})(?:$|[&#\\s])")
        private val PHONE_REGEX = Regex("^1[3-9]\\d{9}$")

        fun defaultClient(): OkHttpClient = SharedHttpClient.newBuilder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()

        fun isValidPhone(phone: String): Boolean = PHONE_REGEX.matches(phone.trim())

        fun nowAuthTimestamp(): String = LocalDateTime.now(ZONE_GMT8).format(AUTH_TS_FMT)

        fun nowSqlTimestamp(): String = LocalDateTime.now(ZONE_GMT8).format(SQL_TS_FMT)

        fun buildAuthHeader(accTel: String, timestamp: String = nowAuthTimestamp()): String {
            val tel = accTel.ifBlank { "0" }
            val raw = "accTel=$tel&timeStamp=$timestamp&key=$SIGN_KEY"
            val sign = md5Upper(raw)
            return "accTel=$tel&timeStamp=$timestamp&sign=$sign"
        }

        fun md5Upper(input: String): String {
            val bytes = MessageDigest.getInstance("MD5").digest(input.toByteArray(Charsets.UTF_8))
            val sb = StringBuilder(bytes.size * 2)
            for (b in bytes) {
                val hex = Integer.toHexString(b.toInt() and 0xFF)
                if (hex.length == 1) sb.append('0')
                sb.append(hex)
            }
            return sb.toString().uppercase(Locale.ROOT)
        }

        fun encryptPassword(plain: String): String {
            if (plain.isEmpty()) return ""
            val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(AES_KEY.toByteArray(Charsets.UTF_8), "AES"))
            val encrypted = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
            return Base64.getEncoder().encodeToString(encrypted)
        }

        fun parseDevMac(raw: String): String? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            val match = DEV_MAC_REGEX.find(trimmed) ?: return null
            return match.groupValues[1].uppercase(Locale.ROOT)
        }

        fun parseModes(listMoney: String, descript: String): List<YiheMode> {
            val prices = listMoney.split(",").mapNotNull { it.trim().toIntOrNull() }
            if (prices.isEmpty()) return emptyList()
            val labels = descript.split(",").map { it.trim() }
            return prices.mapIndexed { idx, li ->
                val label = labels.getOrNull(idx).orEmpty().ifBlank { "档位 ${idx + 1}" }
                YiheMode(chooseIdx = idx + 1, label = label, priceLi = li)
            }
        }

        /** Formats li (1/1000 yuan) as compact price string, e.g. 3600 -> "3.6", 500 -> "0.5", 2000 -> "2". */
        fun formatCompactPrice(li: Int): String {
            val yuan = li / 1000.0
            val formatted = String.format(Locale.US, "%.2f", yuan)
            return formatted.trimEnd('0').trimEnd('.')
        }

        /** Formats li (1/1000 yuan) as exact 2-decimal balance string, e.g. 2600 -> "2.60". */
        fun formatBalance(li: Int): String = String.format(Locale.US, "%.2f", li / 1000.0)

        /**
         * Exact match of official u0.r.b(newOnLineDt, oldOnLineDt):
         * returns true when device heartbeat did NOT advance (new <= old), meaning command timed out.
         */
        fun isHeartbeatNotAdvanced(newOnLineDt: String, oldOnLineDt: String): Boolean {
            val newTrim = newOnLineDt.trim()
            val oldTrim = oldOnLineDt.trim()
            if (newTrim.isEmpty() || oldTrim.isEmpty()) return false
            if (newTrim == oldTrim) return true
            return runCatching {
                val n = LocalDateTime.parse(newTrim, SQL_TS_FMT)
                val o = LocalDateTime.parse(oldTrim, SQL_TS_FMT)
                n.isBefore(o)
            }.getOrDefault(false)
        }

        /**
         * Builds the official Alipay MiniProgram deep link from yhVer.js (getAliUrl / getUriAli),
         * prefilled with devMac so users can pay directly without re-scanning.
         */
        fun buildAlipayMiniProgramSchemes(
            devMac: String?,
            timestampMs: Long = System.currentTimeMillis(),
        ): Pair<String, String> {
            val targetMac = devMac?.takeIf { it.isNotBlank() } ?: "YH2436000903"
            val innerQuery = "ver=h5App&qrCode=" + encodeUriComponent("https://www.szyhznkj.net/minapp?name=$targetMac")
            val queryEncode = "query=" + encodeUriComponent(innerQuery) + "&_t=$timestampMs"
            val directScheme =
                "alipays://platformapi/startapp?appId=$ALIPAY_APP_ID&page=pages/index/index&clearTop=true&query=$queryEncode"
            val webFallback = "https://ds.alipay.com/?scheme=" + encodeUriComponent(directScheme)
            return directScheme to webFallback
        }

        private fun encodeUriComponent(value: String): String =
            URLEncoder.encode(value, "UTF-8")
                .replace("+", "%20")
                .replace("%21", "!")
                .replace("%27", "'")
                .replace("%28", "(")
                .replace("%29", ")")
                .replace("%7E", "~")
    }
}
