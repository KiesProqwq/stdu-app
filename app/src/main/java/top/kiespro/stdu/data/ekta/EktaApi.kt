package top.kiespro.stdu.data.ekta

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import top.kiespro.stdu.data.network.SharedHttpClient
import java.io.IOException
import java.net.URLDecoder
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/**
 * 石家庄铁道大学「第二课堂」传输加解密（与前端 app.*.js 模块 aNLv / 6Y3k / 3pLw 逐字节一致）：
 * - 算法：AES-128-ECB + PKCS5Padding（128-bit 块长下等价 PKCS7）+ Base64
 * - 主密钥：stdux#Client2212（API 通信 & 签到签退二维码）
 * - 次密钥：BjwlX#Client2022（活动分享二维码）
 * - 参数编码：Base64 仅将首个 `+` 替换为 `%2B`，再交由 OkHttp 做标准 URL / 表单编码
 */
object EktaCrypto {
    private val KEY = "stdux#Client2212".toByteArray(Charsets.UTF_8)
    private val SHARE_KEY = "BjwlX#Client2022".toByteArray(Charsets.UTF_8)
    private const val TRANSFORMATION = "AES/ECB/PKCS5Padding"

    fun encrypt(plainText: String): String = encryptWith(plainText, KEY)

    fun decrypt(cipherBase64: String): String = decryptWith(cipherBase64, KEY)

    fun encryptShareCode(plainText: String): String = encryptWith(plainText, SHARE_KEY)

    fun decryptShareCode(cipherBase64: String): String = decryptWith(cipherBase64, SHARE_KEY)

    private fun encryptWith(plainText: String, key: ByteArray): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"))
        val encrypted = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        return Base64.getEncoder().encodeToString(encrypted)
    }

    private fun decryptWith(cipherBase64: String, key: ByteArray): String {
        val cleaned = cipherBase64.trim().removeSurrounding("\"")
        val raw = Base64.getDecoder().decode(cleaned)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"))
        return String(cipher.doFinal(raw), Charsets.UTF_8)
    }

    /** 与 Web 拦截器 `encodeURI(Encrypt(JSON.stringify(obj))).replace("+", "%2B")` 对齐 */
    fun encodeParamsValue(jsonText: String): String =
        encrypt(jsonText).replaceFirst("+", "%2B")

    fun buildAuthorization(
        token: String,
        timestampMs: Long = System.currentTimeMillis(),
    ): String {
        val payload = JSONObject()
            .put("token", token)
            .put("platform", 3)
            .put("version", "2.0.5")
            .put("device", DEVICE_ID)
            .put("timestamp", timestampMs)
            .toString()
        return encrypt(payload)
    }

    private const val DEVICE_ID = "FAAE6E21-013F-42D1-B722-599DE3DC340F"
}

/**
 * 解析第二课堂签到/签退二维码及活动分享二维码（与前端 29.js / 33.js / 0.js 完全一致）。
 */
object EktaQrParser {

    fun parse(rawInput: String): EktaQrParseResult {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return EktaQrParseResult.Invalid("未识别到二维码内容")

        // 1) 活动分享码：?sourceName=<Encrypts>&activityid=<Encrypts>
        if (trimmed.contains("sourceName=") && trimmed.contains("activityid=")) {
            val query = trimmed.substringAfter("?", "")
            val params = parseQuery(query)
            val encId = params["activityid"].orEmpty().replace(" ", "+")
            val id = runCatching { EktaCrypto.decryptShareCode(encId).trim().toLong() }.getOrNull()
            if (id != null && id > 0L) {
                return EktaQrParseResult.ActivityShare(id)
            }
        }

        // 2) 签到/签退二维码：先去掉 ?yiban=yiban_scan_result，再用主密钥 AES-ECB 解密
        val stripped = trimmed.replace("?yiban=yiban_scan_result", "")
        val decoded = runCatching { EktaCrypto.decrypt(stripped) }.getOrNull()
            ?: runCatching { EktaCrypto.decrypt(stripped.replace(" ", "+")) }.getOrNull()
            ?: stripped

        if (!decoded.contains("activityId")) {
            return EktaQrParseResult.Invalid("不是有效的第二课堂签到/签退二维码")
        }

        val queryPart = if ("?" in decoded) decoded.substringAfter("?") else decoded
        val params = parseQuery(queryPart)
        val activityId = params["activityId"].orEmpty().trim()
        val userId = params["userId"].orEmpty().trim()
        val sp = params["sp"].orEmpty().trim()
        if (activityId.isEmpty()) {
            return EktaQrParseResult.Invalid("二维码缺少活动编号")
        }

        // 与前端严格区分大小写：含 "sign" 为签退(2)，含 "waitSign" 为签到(1)
        val type = when {
            decoded.contains("sign") -> 2
            decoded.contains("waitSign") -> 1
            else -> 1
        }
        return EktaQrParseResult.SignInOut(
            EktaQrSignPayload(
                activityId = activityId,
                userId = userId,
                type = type,
                sp = sp,
            )
        )
    }

    private fun parseQuery(query: String): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        query.split("&").forEach { pair ->
            if (pair.isBlank()) return@forEach
            val idx = pair.indexOf('=')
            val key = if (idx >= 0) pair.substring(0, idx) else pair
            val rawVal = if (idx >= 0) pair.substring(idx + 1) else ""
            val cleanKey = runCatching { URLDecoder.decode(key, "UTF-8") }.getOrDefault(key)
            val cleanVal = runCatching { URLDecoder.decode(rawVal, "UTF-8") }.getOrDefault(rawVal)
            map[cleanKey] = cleanVal
        }
        return map
    }
}

class EktaTokenExpiredException(message: String = "第二课堂登录已过期，请重新登录") : IOException(message)

class EktaApiException(val code: Int, message: String) : IOException(message)

/**
 * 石家庄铁道大学「第二课堂」（ekta-tuanwei.stdu.edu.cn）原生客户端。
 */
class EktaApi(
    private val baseUrl: String = DEFAULT_BASE_URL,
    private val client: OkHttpClient = defaultClient(),
    private val clock: () -> Long = System::currentTimeMillis,
) {

    suspend fun login(
        account: String,
        password: String,
        schoolCode: Int = STDU_SCHOOL_CODE,
    ): String = withContext(Dispatchers.IO) {
        val params = JSONObject()
            .put("schoolCode", schoolCode)
            .put("code", account.trim())
            .put("password", password)
        val root = getJson("token", token = "", params = params)
        val data = root.optJSONObject("data")
        val token = data?.optString("access_token").orEmpty().trim()
        if (token.isEmpty()) {
            throw IOException("登录未返回有效令牌，请核对学号与密码")
        }
        token
    }

    suspend fun fetchMineInfo(token: String): EktaProfile = withContext(Dispatchers.IO) {
        val root = getJson("student/user/my/info/mine", token = token)
        parseProfile(root.optJSONObject("data") ?: JSONObject())
    }

    suspend fun fetchClassifyAchievement(token: String): List<EktaClassifyHours> = withContext(Dispatchers.IO) {
        val root = getJson("student/achievement/by-classify-list", token = token)
        parseClassifyList(root.optJSONArray("data") ?: JSONArray())
    }

    suspend fun fetchActivityChoiceSort(token: String): Pair<List<EktaFilterOption>, List<EktaFilterOption>> =
        withContext(Dispatchers.IO) {
            val root = getJson(
                "dict/activity/choice-sort",
                token = token,
                params = JSONObject().put("moduleId", "1"),
            )
            parseChoiceSort(root.optJSONObject("data") ?: JSONObject())
        }

    suspend fun fetchActivities(
        token: String,
        pageNum: Int = 1,
        pageSize: Int = DEFAULT_PAGE_SIZE,
        sortType: Int = 1,
        status: String = "5",
        classifyId: Int = 0,
        search: String = "",
        activityTimeMs: Long? = null,
    ): EktaPage<EktaActivityItem> = withContext(Dispatchers.IO) {
        val params = JSONObject()
            .put("search", search.trim())
            .put("pageNum", pageNum)
            .put("pageSize", pageSize)
            .put("sortType", sortType)
            .put("classifyId", classifyId)
            .put("status", status)
            .put("level", 0)
            .put("organizationName", "")
        if (activityTimeMs != null && activityTimeMs > 0L) {
            params.put("activityTime", activityTimeMs)
        }
        val root = getJson("page/activity/list", token = token, params = params)
        parseActivityPage(root.optJSONObject("data") ?: JSONObject())
    }

    suspend fun fetchMemberIdentity(token: String, activityId: Long): Int = withContext(Dispatchers.IO) {
        val root = getJson(
            "activity/member/identity",
            token = token,
            params = JSONObject().put("activityId", activityId),
        )
        optIntFlex(root.optJSONObject("data") ?: JSONObject(), "identity", 0)
    }

    suspend fun fetchMyActivities(
        token: String,
        pageNum: Int = 1,
        pageSize: Int = 30,
        applyStatus: String = "",
        status: String = ALL_ACTIVITY_STATUSES,
        search: String = "",
    ): EktaPage<EktaMyActivity> = withContext(Dispatchers.IO) {
        val params = JSONObject()
            .put("pageNum", pageNum)
            .put("pageSize", pageSize)
            .put("applyStatus", applyStatus)
            .put("status", status)
        if (search.isNotBlank()) params.put("search", search.trim())
        val root = getJson("activity/my-list", token = token, params = params)
        val data = root.optJSONObject("data") ?: throw IOException("未收到报名记录，请重试")
        parseMyActivityPage(data, pageNum, pageSize)
    }

    suspend fun fetchMySignInOutActivities(
        token: String,
        pageNum: Int = 1,
        pageSize: Int = 30,
    ): EktaPage<EktaMyActivity> = withContext(Dispatchers.IO) {
        val params = JSONObject()
            .put("pageNum", pageNum)
            .put("pageSize", pageSize)
            .put("name", "")
        val root = getJson("activity/my-sign-in-out-list", token = token, params = params)
        parseMyActivityPage(root.optJSONObject("data") ?: JSONObject())
    }

    suspend fun fetchActivityMaterials(
        token: String,
        activityId: Long,
    ): List<EktaMaterialField> = withContext(Dispatchers.IO) {
        val root = getJson(
            "activity/material/list",
            token = token,
            params = JSONObject()
                .put("activityId", activityId)
                .put("collectStage", 1)
                .put("isTeam", 0),
        )
        parseMaterials(root.optJSONArray("data") ?: JSONArray())
    }

    suspend fun fetchActivityDetail(
        token: String,
        activityId: Long,
    ): EktaActivityDetail = withContext(Dispatchers.IO) {
        val identity = runCatching { fetchMemberIdentity(token, activityId) }.getOrDefault(0)
        val detailPath = if (identity >= 1) "activity/detail/participant" else "activity/detail/non-member"
        val detailRoot = runCatching {
            getJson(detailPath, token = token, params = JSONObject().put("id", activityId))
        }.getOrElse {
            if (detailPath != "activity/detail/non-member") {
                getJson("activity/detail/non-member", token = token, params = JSONObject().put("id", activityId))
            } else throw it
        }
        val notices = runCatching {
            val noticeRoot = getJson(
                "activity/noticeListNew",
                token = token,
                params = JSONObject()
                    .put("pageNum", 1)
                    .put("pageSize", 20)
                    .put("activityId", activityId),
            )
            parseActivityNotices(noticeRoot.optJSONObject("data")?.optJSONArray("list") ?: JSONArray())
        }.getOrDefault(emptyList())
        val materials = if (identity == 0) {
            runCatching { fetchActivityMaterials(token, activityId) }.getOrDefault(emptyList())
        } else emptyList()
        parseActivityDetail(
            o = detailRoot.optJSONObject("data") ?: JSONObject(),
            notices = notices,
            memberIdentity = identity,
            materials = materials,
        )
    }

    /**
     * 活动报名 + 强制服务端二次核验（绝不依赖本地乐观状态）：
     * 1) POST /activity/enroll/person 提交报名
     * 2) 立即回查 /activity/member/identity 与 /activity/my-list（若队列延迟则短暂等待后复查 1 次）
     * 3) 仅当服务端明确返回成员身份或命中我的活动列表时，才标记 verifiedByServer = true
     */
    suspend fun enrollActivityAndVerify(
        token: String,
        activityId: Long,
        materials: List<EktaMaterialField> = emptyList(),
        retryDelayMs: Long = 1_200L,
    ): EktaEnrollVerification = withContext(Dispatchers.IO) {
        val matArr = JSONArray()
        materials.filter { it.isTeam == 0 }.forEach { f ->
            matArr.put(
                JSONObject()
                    .put("key", f.fieldId)
                    .put("value", f.value)
                    .put("filedValueTitle", f.valueTitle)
            )
        }
        val body = JSONObject()
            .put("id", activityId)
            .put("personMaterial", matArr)
        postJson("activity/enroll/person", token = token, body = body)

        // 服务端二次核验（最多查 2 次，兼容服务端异步入队）
        repeat(2) { attempt ->
            if (attempt > 0 && retryDelayMs > 0L) delay(retryDelayMs)
            val identity = runCatching { fetchMemberIdentity(token, activityId) }.getOrDefault(0)
            val myMatch = runCatching {
                fetchMyActivities(token, pageNum = 1, pageSize = 50).list.firstOrNull { it.id == activityId }
            }.getOrNull()
            val detailApplyStatus = if (identity >= 1 && myMatch == null) {
                runCatching {
                    val d = getJson("activity/detail/participant", token = token, params = JSONObject().put("id", activityId))
                    optIntFlex(d.optJSONObject("data") ?: JSONObject(), "applyStatus", 0)
                }.getOrDefault(0)
            } else {
                myMatch?.applyStatus ?: 0
            }
            if (identity >= 1 || myMatch != null) {
                val statusHint = when (detailApplyStatus) {
                    1 -> "待主办方审核"
                    2 -> "已通过报名"
                    else -> "已在服务端生效"
                }
                return@withContext EktaEnrollVerification(
                    enrolled = true,
                    verifiedByServer = true,
                    identity = identity.coerceAtLeast(1),
                    applyStatus = detailApplyStatus,
                    message = "服务端已二次核验：报名成功（$statusHint）",
                )
            }
        }
        EktaEnrollVerification(
            enrolled = false,
            verifiedByServer = false,
            message = "报名请求已送达，但服务端暂未查到你的报名记录，请稍后刷新活动页复核",
        )
    }

    /** 取消报名 + 服务端二次核验 */
    suspend fun cancelEnrollAndVerify(
        token: String,
        activityId: Long,
        applyInfo: String,
        wasApproved: Boolean,
        retryDelayMs: Long = 800L,
    ): EktaEnrollVerification = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("id", activityId)
            .put("applyInfo", applyInfo.trim())
        postJson("activity/enroll/cancel/person", token = token, body = body)

        if (wasApproved) {
            return@withContext EktaEnrollVerification(
                enrolled = true,
                verifiedByServer = true,
                applyStatus = 2,
                message = "取消报名申请已提交服务端，等待审核",
            )
        }
        repeat(2) { attempt ->
            if (attempt > 0 && retryDelayMs > 0L) delay(retryDelayMs)
            val identity = runCatching { fetchMemberIdentity(token, activityId) }.getOrDefault(-1)
            val stillInList = runCatching {
                fetchMyActivities(token, pageNum = 1, pageSize = 50).list.any { it.id == activityId }
            }.getOrNull()
            if (identity == 0 || stillInList == false) {
                return@withContext EktaEnrollVerification(
                    enrolled = false,
                    verifiedByServer = true,
                    identity = 0,
                    applyStatus = 0,
                    message = "服务端已二次核验：已取消报名",
                )
            }
        }
        EktaEnrollVerification(
            enrolled = true,
            verifiedByServer = false,
            message = "取消请求已提交，但服务端暂未更新状态，请稍后刷新复核",
        )
    }

    /** 原生扫码签到 / 签退 */
    suspend fun submitQrSignInOut(
        token: String,
        payload: EktaQrSignPayload,
    ): String = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("id", payload.activityId)
            .put("userId", payload.userId)
            .put("type", payload.type)
            .put("sp", payload.sp)
        val root = postJson("activity/sign/in-out", token = token, body = body)
        val msg = optStringClean(root, "msg")
        if (msg.isNotBlank() && !msg.equals("ok", ignoreCase = true)) msg
        else "${payload.actionLabel}成功"
    }

    // ---------------- 通知 ----------------

    suspend fun fetchUnreadNoticeCount(token: String): Int = withContext(Dispatchers.IO) {
        val root = getJson("message/notice/un-read-count", token = token)
        optIntFlex(root.optJSONObject("data") ?: JSONObject(), "unReadCount", 0)
    }

    suspend fun fetchNoticeList(
        token: String,
        pageNum: Int = 1,
        pageSize: Int = 20,
    ): EktaPage<EktaNoticeItem> = withContext(Dispatchers.IO) {
        val params = JSONObject()
            .put("pageNum", pageNum)
            .put("pageSize", pageSize)
        val root = getJson("message/notice/list", token = token, params = params)
        parseNoticePage(root.optJSONObject("data") ?: JSONObject())
    }

    suspend fun markAllNoticesRead(token: String) = withContext(Dispatchers.IO) {
        postJson("message/notice/read-all", token = token, body = JSONObject().put("id", 0))
    }

    // ---------------- 诚信分与申诉 ----------------

    suspend fun fetchCreditSummary(token: String): EktaCreditSummary = withContext(Dispatchers.IO) {
        val detailRoot = getJson("credit/user/detail", token = token)
        val tiers = runCatching {
            val tierRoot = getJson("dict/school/system-para/credit/list", token = token)
            parseCreditTiers(tierRoot.optJSONArray("data") ?: JSONArray())
        }.getOrDefault(emptyList())
        val blacklistParams = runCatching {
            val blRoot = getJson(
                "dict/school/system-para/list",
                token = token,
                params = JSONObject().put("fieldType", "blackList"),
            )
            blRoot.optJSONArray("data") ?: JSONArray()
        }.getOrNull()
        parseCreditSummary(detailRoot.optJSONObject("data") ?: JSONObject(), tiers, blacklistParams)
    }

    suspend fun fetchCreditRecords(
        token: String,
        type: Int,
        pageNum: Int = 1,
        pageSize: Int = DEFAULT_PAGE_SIZE,
        searchName: String = "",
    ): EktaPage<EktaCreditRecord> = withContext(Dispatchers.IO) {
        val params = JSONObject()
            .put("searchName", searchName.trim())
            .put("type", type)
            .put("pageSize", pageSize)
            .put("pageNum", pageNum)
        val root = getJson("credit/user/list", token = token, params = params)
        parseCreditRecordPage(root.optJSONObject("data") ?: JSONObject())
    }

    suspend fun submitCreditAppeal(
        token: String,
        relationId: Long,
        sourceType: Int,
        applyInfo: String,
    ) = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("relationId", relationId)
            .put("sourceType", sourceType)
            .put("applyInfo", applyInfo.trim())
            .put("attachUrl", JSONArray())
            .put("isAdd", 1)
        postJson("credit/user/appeal/submit", token = token, body = body)
    }

    // ---------------- 奖励申报记录 & 在线申报 ----------------

    suspend fun fetchRewardRecords(
        token: String,
        status: String = "0,1,2,3",
        pageNum: Int = 1,
        pageSize: Int = DEFAULT_PAGE_SIZE,
        search: String = "",
        classifyId: Int = 0,
    ): EktaPage<EktaRewardRecord> = withContext(Dispatchers.IO) {
        val params = JSONObject()
            .put("search", search.trim())
            .put("pageNum", pageNum)
            .put("pageSize", pageSize)
            .put("status", status)
            .put("classifyId", classifyId)
        val root = getJson("project/request/list1", token = token, params = params)
        parseRewardPage(root.optJSONObject("data") ?: JSONObject())
    }

    suspend fun fetchDeclarableProjects(
        token: String,
        pageNum: Int = 1,
        pageSize: Int = 20,
        search: String = "",
        classifyId: Int = 0,
        sortType: Int = 0,
    ): EktaPage<EktaDeclarableProject> = withContext(Dispatchers.IO) {
        val params = JSONObject()
            .put("search", search.trim())
            .put("pageNum", pageNum)
            .put("pageSize", pageSize)
            .put("sortType", sortType)
            .put("classifyId", classifyId)
            .put("category", "")
        val root = getJson("project/home/page/list", token = token, params = params)
        parseDeclarableProjects(root.optJSONObject("data") ?: JSONObject())
    }

    suspend fun fetchProjectDetail(
        token: String,
        projectId: Long,
    ): EktaProjectDetail = withContext(Dispatchers.IO) {
        val root = getJson("project/detail/info", token = token, params = JSONObject().put("id", projectId))
        parseProjectDetail(root.optJSONObject("data") ?: JSONObject())
    }

    suspend fun fetchTermStartDate(token: String): String = withContext(Dispatchers.IO) {
        val root = getJson("dict/term/startTime", token = token)
        optStringClean(root.optJSONObject("data") ?: JSONObject(), "startDate")
    }

    /**
     * 上传申报证明材料（石家庄铁道大学 10107 使用校内本地 FastDFS 接口 `import/upload/image`）。
     */
    suspend fun uploadProofFile(
        token: String,
        fileName: String,
        mimeType: String,
        bytes: ByteArray,
    ): EktaUploadedProof = withContext(Dispatchers.IO) {
        val safeName = fileName.trim().ifBlank { "proof.jpg" }
        val lowerName = safeName.lowercase()
        if (FORBIDDEN_UPLOAD_EXTS.any { lowerName.endsWith(it) }) {
            throw IOException("不支持上传此类型文件")
        }
        if (bytes.size > MAX_UPLOAD_BYTES) {
            throw IOException("单个文件大小不能超过 3MB")
        }
        val mediaType = runCatching { mimeType.toMediaType() }.getOrDefault("application/octet-stream".toMediaType())
        val multipart = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("file", safeName, bytes.toRequestBody(mediaType))
            .addFormDataPart("params", EktaCrypto.encrypt(JSONObject().put("type", 4).toString()))
            .build()
        val req = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/import/upload/image")
            .header("Authorization", EktaCrypto.buildAuthorization(token, clock()))
            .header("User-Agent", USER_AGENT)
            .post(multipart)
            .build()
        val root = executeAndDecrypt(req)
        val rawData = root.opt("data")
        val uploadedUrl = when (rawData) {
            null -> ""
            is JSONArray -> (0 until rawData.length()).mapNotNull { rawData.optString(it).takeIf(String::isNotBlank) }.joinToString(",")
            is String -> rawData.trim()
            else -> ""
        }
        if (uploadedUrl.isBlank() || uploadedUrl.contains("/null")) {
            throw IOException("证明材料上传失败，请重试")
        }
        EktaUploadedProof(
            url = uploadedUrl,
            name = safeName,
            size = bytes.size.toLong(),
            type = uploadTypeForMime(mimeType, safeName),
        )
    }

    suspend fun submitRewardApply(
        token: String,
        projectId: Long,
        optionId: Long,
        startTimeMs: Long,
        endTimeMs: Long,
        report: String,
        proofs: List<EktaUploadedProof>,
        joinNumber: Int = 1,
    ): Long = withContext(Dispatchers.IO) {
        val urlsArr = JSONArray()
        proofs.forEachIndexed { idx, p ->
            urlsArr.put(
                JSONObject()
                    .put("id", 0)
                    .put("url", p.url)
                    .put("name", "${idx + 1}${p.name}")
                    .put("size", p.size)
                    .put("type", p.type)
            )
        }
        val body = JSONObject()
            .put("projectId", projectId)
            .put("optionId", optionId)
            .put("startTime", startTimeMs)
            .put("endTime", endTimeMs)
            .put("relateActivityId", JSONObject.NULL)
            .put("relateActivityName", "")
            .put("report", report.trim())
            .put("joinNumber", joinNumber.coerceAtLeast(1))
            .put("urls", urlsArr)
        val root = postJson("project/apply/add_3_0_1", token = token, body = body)
        root.optJSONObject("data")?.optLong("id", 0L) ?: 0L
    }

    // ---------------- 底层请求 ----------------

    private fun getJson(path: String, token: String, params: JSONObject? = null): JSONObject {
        val cleanPath = path.trimStart('/')
        val urlBuilder = "${baseUrl.trimEnd('/')}/$cleanPath".toHttpUrl().newBuilder()
        if (params != null) {
            urlBuilder.addQueryParameter("params", EktaCrypto.encodeParamsValue(params.toString()))
        }
        val req = Request.Builder()
            .url(urlBuilder.build())
            .header("Content-Type", FORM_CONTENT_TYPE)
            .header("Authorization", EktaCrypto.buildAuthorization(token, clock()))
            .header("User-Agent", USER_AGENT)
            .get()
            .build()
        return executeAndDecrypt(req)
    }

    private fun postJson(path: String, token: String, body: JSONObject): JSONObject {
        val cleanPath = path.trimStart('/')
        val form = FormBody.Builder()
            .add("params", EktaCrypto.encodeParamsValue(body.toString()))
            .build()
        val req = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/$cleanPath")
            .header("Content-Type", FORM_CONTENT_TYPE)
            .header("Authorization", EktaCrypto.buildAuthorization(token, clock()))
            .header("User-Agent", USER_AGENT)
            .post(form)
            .build()
        return executeAndDecrypt(req)
    }

    private fun executeAndDecrypt(req: Request): JSONObject {
        client.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty().trim()
            if (!resp.isSuccessful) {
                throw IOException("第二课堂服务响应异常 (HTTP ${resp.code})")
            }
            if (raw.isEmpty()) {
                throw IOException("第二课堂返回空响应")
            }
            return unwrapResponse(raw)
        }
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://ekta-tuanwei.stdu.edu.cn/api/app/client/v1"
        const val STDU_SCHOOL_CODE = 10107
        const val DEFAULT_PAGE_SIZE = 15
        const val ALL_ACTIVITY_STATUSES = "1,2,3,4,5,6,7,8,9,10,11,12"
        private const val MAX_UPLOAD_BYTES = 3 * 1024 * 1024
        private val FORBIDDEN_UPLOAD_EXTS = listOf(".php", ".html", ".py", ".js", ".ts", ".apk")
        private const val FORM_CONTENT_TYPE = "application/x-www-form-urlencoded"
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

        fun defaultClient(): OkHttpClient = SharedHttpClient.newBuilder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(25, TimeUnit.SECONDS)
            .build()

        internal fun uploadTypeForMime(mimeType: String, fileName: String): Int {
            val m = mimeType.lowercase()
            val n = fileName.lowercase()
            return when {
                m.startsWith("image/") || n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".png") || n.endsWith(".gif") -> 1
                m == "application/msword" || m.contains("wordprocessingml") || n.endsWith(".doc") || n.endsWith(".docx") -> 3
                m.contains("spreadsheetml") || m == "application/vnd.ms-excel" || n.endsWith(".xls") || n.endsWith(".xlsx") -> 4
                m == "application/pdf" || n.endsWith(".pdf") -> 5
                else -> 6
            }
        }

        internal fun unwrapResponse(raw: String): JSONObject {
            val trimmed = raw.trim()
            val root = if (trimmed.startsWith("{")) {
                runCatching { JSONObject(trimmed) }
                    .getOrElse { throw IOException("第二课堂响应解析失败") }
            } else {
                val plain = runCatching { EktaCrypto.decrypt(trimmed) }
                    .getOrElse { throw IOException("第二课堂响应解密失败") }
                runCatching { JSONObject(plain) }
                    .getOrElse { throw IOException("第二课堂明文格式异常") }
            }
            val code = root.optInt("code", -1)
            val msg = root.optString("msg").trim()
            if (code == 10001) {
                throw EktaTokenExpiredException(msg.ifBlank { "Token已过期或无效" })
            }
            if (code != 0) {
                throw EktaApiException(code, msg.ifBlank { "请求失败 (code=$code)" })
            }
            return root
        }

        internal fun parseProfile(obj: JSONObject): EktaProfile {
            val rawUnit = obj.opt("hourUnit")
            val unitText = if (rawUnit is String) rawUnit.trim().ifBlank { "学时" } else "学时"
            return EktaProfile(
                id = obj.optLong("id", 0L),
                code = obj.optString("code").trim(),
                name = obj.optString("name").trim(),
                collegeName = obj.optString("collegeName").trim(),
                majorName = obj.optString("majorName").trim(),
                className = obj.optString("className").trim(),
                grade = optIntFlex(obj, "grade", 0),
                schoolName = obj.optString("schoolName").trim(),
                hours = optDoubleFlex(obj, "hours", 0.0),
                score = optDoubleFlex(obj, "score", 0.0),
                credit = optDoubleFlex(obj, "credit", 100.0),
                noFaithNum = optIntFlex(obj, "noFaithNum", 0),
                faithUpdateTime = obj.optLong("faithUpdateTime", 0L),
                waysConvert = optIntFlex(obj, "waysConvert", 1),
                hourUnit = unitText,
            )
        }

        internal fun parseClassifyList(arr: JSONArray): List<EktaClassifyHours> {
            val result = ArrayList<EktaClassifyHours>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val recArr = o.optJSONArray("hoursRecordList") ?: JSONArray()
                val records = ArrayList<EktaHoursRecord>(recArr.length())
                for (j in 0 until recArr.length()) {
                    val r = recArr.optJSONObject(j) ?: continue
                    records += EktaHoursRecord(
                        relationId = r.optLong("relationId", 0L),
                        name = r.optString("name").trim(),
                        hours = optDoubleFlex(r, "hours", 0.0),
                        amount = optDoubleFlex(r, "amount", 0.0),
                        sourceType = optIntFlex(r, "sourceType", 0),
                        classifyId = r.optString("classifyId").trim(),
                        time = r.optLong("time", 0L),
                    )
                }
                result += EktaClassifyHours(
                    classifyId = optIntFlex(o, "classifyId", i),
                    classifyName = o.optString("classifyName").trim(),
                    classifyHours = optDoubleFlex(o, "classifyHours", 0.0),
                    classifyScore = optDoubleFlex(o, "classifyScore", 0.0),
                    minHours = optDoubleFlex(o, "minHours", 32.0),
                    minScore = optDoubleFlex(o, "minScore", 2.0),
                    termMinHours = optDoubleFlex(o, "termMinHours", 4.0),
                    termMinScore = optDoubleFlex(o, "termMinScore", 0.25),
                    records = records.sortedByDescending { it.time },
                )
            }
            return result
        }

        internal fun parseChoiceSort(obj: JSONObject): Pair<List<EktaFilterOption>, List<EktaFilterOption>> {
            fun readOptions(arr: JSONArray?): List<EktaFilterOption> {
                if (arr == null) return emptyList()
                val list = ArrayList<EktaFilterOption>(arr.length())
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val name = o.optString("name").trim()
                    if (name.isEmpty()) continue
                    list += EktaFilterOption(id = optIntFlex(o, "id", 0), name = name)
                }
                return list
            }
            return readOptions(obj.optJSONArray("sortArray")) to readOptions(obj.optJSONArray("filterArray"))
        }

        internal fun parseActivityPage(obj: JSONObject): EktaPage<EktaActivityItem> {
            val arr = obj.optJSONArray("list") ?: JSONArray()
            val items = ArrayList<EktaActivityItem>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optLong("id", 0L)
                if (id <= 0L) continue
                items += EktaActivityItem(
                    id = id,
                    name = o.optString("name").trim(),
                    classifyName = o.optString("classifyName").trim(),
                    hours = optDoubleFlex(o, "hours", 0.0),
                    activityStatus = optIntFlex(o, "activityStatus", 0),
                    enrollStartTime = o.optLong("enrollStartTime", 0L),
                    enrollEndTime = o.optLong("enrollEndTime", 0L),
                    startTime = o.optLong("startTime", 0L),
                    endTime = o.optLong("endTime", 0L),
                    enrollCount = optIntFlex(o, "enrollCount", 0),
                    peopleLimit = optIntFlex(o, "peopleLimit", 0),
                    isAbleEnroll = optIntFlex(o, "isAbleEnroll", 0),
                    address = o.optString("address").trim(),
                    organizationName = o.optString("organizationName").trim(),
                    organizationStatus = optIntFlex(o, "organizationStatus", 0),
                    limitTypeName = o.optJSONObject("activityLimitType")?.optString("name").orEmpty().trim(),
                    gradeLimit = o.optString("gradeLimit").trim().takeIf { it != "0" }.orEmpty(),
                    honestLimit = optStringClean(o, "honestLimit"),
                )
            }
            return EktaPage(
                total = optIntFlex(obj, "total", items.size),
                pageNum = optIntFlex(obj, "pageNum", 1),
                pageSize = optIntFlex(obj, "pageSize", DEFAULT_PAGE_SIZE),
                list = items,
            )
        }

        internal fun parseMyActivityPage(
            obj: JSONObject,
            requestedPage: Int = 1,
            requestedSize: Int = 30,
        ): EktaPage<EktaMyActivity> {
            val arr = obj.optJSONArray("list") ?: JSONArray()
            val items = ArrayList<EktaMyActivity>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optLong("id", 0L)
                if (id <= 0L) continue
                items += EktaMyActivity(
                    id = id,
                    name = optStringClean(o, "name"),
                    classifyName = optStringClean(o, "classifyName"),
                    address = optStringClean(o, "address"),
                    organizationName = optStringClean(o, "organizationName"),
                    hours = optDoubleFlex(o, "hours", 0.0),
                    startTime = o.optLong("startTime", 0L),
                    endTime = o.optLong("endTime", 0L),
                    status = optIntFlex(o, "status", optIntFlex(o, "activityStatus", 0)),
                    applyStatus = optIntFlex(o, "applyStatus", 0),
                    cancelStatus = optIntFlex(o, "cancelStatus", 0),
                    grantHours = optStringClean(o, "grantHours").toDoubleOrNull(),
                    signType = optIntFlex(o, "signType", 0),
                    signWay = optStringClean(o, "signWay"),
                    signSwitch = optIntFlex(o, "signSwitch", 0),
                    attendanceType = optIntFlex(o, "attendanceType", 0),
                )
            }
            return EktaPage(
                total = optIntFlex(obj, "total", items.size),
                pageNum = optIntFlex(obj, "pageNum", requestedPage).takeIf { it > 0 } ?: requestedPage,
                pageSize = optIntFlex(obj, "pageSize", requestedSize).takeIf { it > 0 } ?: requestedSize,
                list = items,
            )
        }

        internal fun parseMaterials(arr: JSONArray): List<EktaMaterialField> {
            val list = ArrayList<EktaMaterialField>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val fieldId = o.optLong("filedId", o.optLong("fieldId", 0L))
                val name = optStringClean(o, "filedName").ifBlank { optStringClean(o, "fieldName") }
                if (fieldId <= 0L && name.isBlank()) continue
                list += EktaMaterialField(
                    fieldId = fieldId,
                    fieldName = name,
                    fieldType = optIntFlex(o, "filedType", optIntFlex(o, "fieldType", 1)),
                    isTeam = optIntFlex(o, "isTeam", 0),
                    value = optStringClean(o, "filedValue"),
                    valueTitle = optStringClean(o, "filedValueTitle"),
                )
            }
            return list
        }

        internal fun parseActivityNotices(arr: JSONArray): List<EktaActivityNotice> {
            val list = ArrayList<EktaActivityNotice>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val title = optStringClean(o, "title").ifBlank { optStringClean(o, "noticeTitle") }
                val content = optStringClean(o, "content").ifBlank { optStringClean(o, "noticeContent") }
                if (title.isBlank() && content.isBlank()) continue
                list += EktaActivityNotice(
                    id = o.optLong("id", i.toLong()),
                    title = title,
                    content = content,
                    time = o.optLong("ctime", o.optLong("createTime", 0L)),
                )
            }
            return list
        }

        internal fun parseActivityDetail(
            o: JSONObject,
            notices: List<EktaActivityNotice> = emptyList(),
            memberIdentity: Int = 0,
            materials: List<EktaMaterialField> = emptyList(),
        ): EktaActivityDetail {
            fun readNames(arr: JSONArray?): List<String> {
                if (arr == null) return emptyList()
                val out = ArrayList<String>(arr.length())
                for (i in 0 until arr.length()) {
                    val name = arr.optJSONObject(i)?.optString("name").orEmpty().trim()
                    if (name.isNotEmpty()) out += name
                }
                return out
            }
            val attArr = o.optJSONArray("attachment") ?: JSONArray()
            val attachments = ArrayList<EktaAttachment>(attArr.length())
            for (i in 0 until attArr.length()) {
                val a = attArr.optJSONObject(i) ?: continue
                val url = optStringClean(a, "url")
                val name = optStringClean(a, "name")
                if (url.isNotBlank() && name.isNotBlank()) {
                    attachments += EktaAttachment(
                        id = a.optLong("id", i.toLong()),
                        name = name,
                        size = a.optLong("size", 0L),
                        url = url,
                    )
                }
            }
            val honestVal = when (val honestRaw = o.opt("honestLimit")) {
                null -> null
                is Number -> honestRaw.toInt()
                is String -> honestRaw.trim().toIntOrNull()
                else -> null
            }
            return EktaActivityDetail(
                id = o.optLong("id", 0L),
                name = optStringClean(o, "name"),
                classifyName = optStringClean(o, "classifyName"),
                hours = optDoubleFlex(o, "hours", 0.0),
                activityStatus = optIntFlex(o, "activityStatus", optIntFlex(o, "status", 0)),
                enrollStartTime = o.optLong("enrollStartTime", 0L),
                enrollEndTime = o.optLong("enrollEndTime", 0L),
                startTime = o.optLong("startTime", 0L),
                endTime = o.optLong("endTime", 0L),
                joinMemberCount = optIntFlex(o, "joinMemberCount", optIntFlex(o, "enrollCount", 0)),
                peopleLimit = optIntFlex(o, "peopleLimit", 0),
                address = optStringClean(o, "address"),
                organizationName = optStringClean(o, "organizationName"),
                organizer = optStringClean(o, "organizer"),
                managerName = o.optJSONObject("manager")?.let { optStringClean(it, "name") }.orEmpty(),
                contact = optStringClean(o, "contact"),
                introduce = optStringClean(o, "introduce"),
                limitTypeName = o.optJSONObject("activityLimitType")?.let { optStringClean(it, "name") }.orEmpty(),
                signWay = optStringClean(o, "signWay"),
                signAudit = optIntFlex(o, "signAudit", 0),
                attendanceType = optIntFlex(o, "attendanceType", 0),
                isLeave = optIntFlex(o, "isLeave", 0),
                isSubmitWork = optIntFlex(o, "isSubmitWork", 0),
                honestLimit = honestVal,
                memberIdentity = memberIdentity,
                applyStatus = optIntFlex(o, "applyStatus", 0),
                cancelStatus = optIntFlex(o, "cancelStatus", 0),
                collegeNames = readNames(o.optJSONArray("collegeList")),
                organizationNames = readNames(o.optJSONArray("organizationList")),
                attachments = attachments,
                notices = notices,
                materials = materials,
            )
        }

        internal fun parseNoticePage(obj: JSONObject): EktaPage<EktaNoticeItem> {
            val arr = obj.optJSONArray("list") ?: JSONArray()
            val list = ArrayList<EktaNoticeItem>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optLong("id", i.toLong())
                list += EktaNoticeItem(
                    id = id,
                    subTypeName = optStringClean(o, "subTypeName").ifBlank { optStringClean(o, "title").ifBlank { "二课通知" } },
                    content = optStringClean(o, "content"),
                    ctime = o.optLong("ctime", 0L),
                    isRead = optIntFlex(o, "isRead", 0) != 0,
                )
            }
            return EktaPage(
                total = optIntFlex(obj, "total", list.size),
                pageNum = optIntFlex(obj, "pageNum", 1),
                pageSize = optIntFlex(obj, "pageSize", 20),
                list = list,
            )
        }

        internal fun parseCreditTiers(arr: JSONArray): List<EktaCreditTier> {
            val out = ArrayList<EktaCreditTier>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val grade = optStringClean(o, "grade")
                if (grade.isEmpty()) continue
                val maxV = o.opt("maxViolateNumber").let { if (it is Number) it.toInt() else null }
                out += EktaCreditTier(
                    grade = grade,
                    minScore = optIntFlex(o, "minScore", 0),
                    maxScore = optIntFlex(o, "maxScore", 100),
                    minViolateNumber = optIntFlex(o, "minViolateNumber", 0),
                    maxViolateNumber = maxV,
                )
            }
            return out
        }

        internal fun parseCreditSummary(
            detail: JSONObject,
            tiers: List<EktaCreditTier>,
            blacklistArr: JSONArray?,
        ): EktaCreditSummary {
            var days = 10
            var num = 5
            if (blacklistArr != null) {
                for (i in 0 until blacklistArr.length()) {
                    val o = blacklistArr.optJSONObject(i) ?: continue
                    when (optStringClean(o, "id")) {
                        "day" -> optStringClean(o, "name").toIntOrNull()?.let { days = it }
                        "num" -> optStringClean(o, "name").toIntOrNull()?.let { num = it }
                    }
                }
            }
            val blObj = detail.optJSONObject("blacklist")
            val blActive = blObj != null && blObj.optLong("id", 0L) > 0L
            return EktaCreditSummary(
                credit = optDoubleFlex(detail, "credit", 100.0),
                faithUpdateTime = detail.optLong("faithUpdateTime", 0L),
                blacklistActive = blActive,
                blacklistDays = days,
                blacklistThreshold = num,
                tiers = tiers,
            )
        }

        internal fun parseCreditRecordPage(obj: JSONObject): EktaPage<EktaCreditRecord> {
            val arr = obj.optJSONArray("list") ?: JSONArray()
            val items = ArrayList<EktaCreditRecord>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                items += EktaCreditRecord(
                    relationId = o.optLong("relationId", 0L),
                    relationName = optStringClean(o, "relationName"),
                    classifyName = optStringClean(o, "classifyName"),
                    sourceType = optIntFlex(o, "sourceType", 2),
                    amount = optDoubleFlex(o, "amount", 0.0),
                    operator = optStringClean(o, "operator"),
                    startTime = o.optLong("startTime", 0L),
                    endTime = o.optLong("endTime", 0L),
                    ctime = o.optLong("ctime", 0L),
                    status = optIntFlex(o, "status", 0),
                    attendanceType = optIntFlex(o, "attendanceType", 0),
                    appealId = optStringClean(o, "appealId"),
                    appealStatus = optIntFlex(o, "appealStatus", 0),
                    comment = optStringClean(o, "comment"),
                )
            }
            return EktaPage(
                total = optIntFlex(obj, "total", items.size),
                pageNum = optIntFlex(obj, "pageNum", 1),
                pageSize = optIntFlex(obj, "pageSize", DEFAULT_PAGE_SIZE),
                list = items,
            )
        }

        internal fun parseRewardPage(obj: JSONObject): EktaPage<EktaRewardRecord> {
            val arr = obj.optJSONArray("list") ?: JSONArray()
            val items = ArrayList<EktaRewardRecord>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optLong("id", 0L)
                if (id <= 0L) continue
                items += EktaRewardRecord(
                    id = id,
                    projectName = optStringClean(o, "projectName"),
                    optionName = optStringClean(o, "optionName"),
                    classifyName = optStringClean(o, "classifyName"),
                    hours = optDoubleFlex(o, "hours", 0.0),
                    optionHours = optDoubleFlex(o, "optionHours", 0.0),
                    status = optIntFlex(o, "status", 0),
                    startTime = o.optLong("startTime", 0L),
                    endTime = o.optLong("endTime", 0L),
                    ltime = o.optLong("ltime", 0L),
                    remark = optStringClean(o, "remark"),
                    limitTypeName = o.optJSONObject("projectLimitType")?.let { optStringClean(it, "name") }.orEmpty(),
                )
            }
            return EktaPage(
                total = optIntFlex(obj, "total", items.size),
                pageNum = optIntFlex(obj, "pageNum", 1),
                pageSize = optIntFlex(obj, "pageSize", DEFAULT_PAGE_SIZE),
                list = items,
            )
        }

        internal fun parseDeclarableProjects(obj: JSONObject): EktaPage<EktaDeclarableProject> {
            val arr = obj.optJSONArray("list") ?: JSONArray()
            val items = ArrayList<EktaDeclarableProject>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optLong("id", 0L)
                if (id <= 0L) continue
                items += EktaDeclarableProject(
                    id = id,
                    name = optStringClean(o, "name"),
                    classifyName = optStringClean(o, "classifyName"),
                    applyMembers = optIntFlex(o, "applyMembers", 0),
                    optionsCount = optIntFlex(o, "optionsCount", 0),
                    status = optIntFlex(o, "status", 1),
                    limitTypeName = o.optJSONObject("projectLimitType")?.let { optStringClean(it, "name") }.orEmpty(),
                    closeApplyRemark = optStringClean(o, "closeApplyRemark"),
                )
            }
            return EktaPage(
                total = optIntFlex(obj, "total", items.size),
                pageNum = optIntFlex(obj, "pageNum", 1),
                pageSize = optIntFlex(obj, "pageSize", 20),
                list = items,
            )
        }

        internal fun parseProjectDetail(o: JSONObject): EktaProjectDetail {
            val arr = o.optJSONArray("optionList") ?: JSONArray()
            val options = ArrayList<EktaProjectOption>(arr.length())
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val id = item.optLong("id", 0L)
                val name = optStringClean(item, "name")
                if (id <= 0L || name.isBlank()) continue
                options += EktaProjectOption(
                    id = id,
                    name = name,
                    hours = optDoubleFlex(item, "hours", 0.0),
                    awardsValid = optIntFlex(item, "awardsValid", 1),
                    applyNumber = optIntFlex(item, "applyNumber", 0),
                    applyCount = optIntFlex(item, "applyCount", 0),
                )
            }
            return EktaProjectDetail(
                id = o.optLong("id", 0L),
                name = optStringClean(o, "name"),
                explains = optStringClean(o, "explains"),
                options = options,
            )
        }

        private fun optStringClean(obj: JSONObject, key: String): String {
            if (obj.isNull(key)) return ""
            val v = obj.opt(key) ?: return ""
            return v.toString().trim().takeUnless { it == "null" }.orEmpty()
        }

        private fun optIntFlex(obj: JSONObject, key: String, fallback: Int): Int {
            if (obj.isNull(key)) return fallback
            return when (val v = obj.opt(key)) {
                null -> fallback
                is Number -> v.toInt()
                is String -> v.trim().toIntOrNull() ?: v.trim().toDoubleOrNull()?.toInt() ?: fallback
                else -> fallback
            }
        }

        private fun optDoubleFlex(obj: JSONObject, key: String, fallback: Double): Double {
            if (obj.isNull(key)) return fallback
            return when (val v = obj.opt(key)) {
                null -> fallback
                is Number -> v.toDouble()
                is String -> v.trim().toDoubleOrNull() ?: fallback
                else -> fallback
            }
        }
    }
}
