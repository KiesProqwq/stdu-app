package top.kiespro.stdu.data.gym

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import top.kiespro.stdu.data.academic.StduAcademicClient
import top.kiespro.stdu.data.network.PortalHumanVerifyException
import top.kiespro.stdu.data.network.SharedHttpClient
import java.io.IOException
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * 校本部体育馆预约系统客户端（`https://order-tyb.stdu.edu.cn`）：
 * 1. 认证链路：复用 `StduAcademicClient` 的统一身份认证 Cookie（含外网 `webproxy.stdu.edu.cn` 门禁 `wengine_new_ticket`），
 *    请求 `GET /api/cas/login` 静默获取 `cas_token` 与用户身份（`role`/`identity`/`unit_name`）；
 * 2. 业务请求均携带 `Authorization: Bearer <cas_token>`；
 * 3. 支持开放规则、羽毛球/乒乓球逐场逐段余位、同行人精确查询、幂等预约提交、我的预约与取消、变更日志及通知。
 */
class StduGymClient(
    private val baseUrl: String = DEFAULT_GYM_BASE,
    private val clientBuilder: (() -> OkHttpClient.Builder)? = null,
    private val sharedClientProvider: ((String) -> OkHttpClient?)? = null,
) {
    internal data class CachedSession(
        val token: String,
        val profile: GymUserProfile,
    )

    private val fallbackClients = ConcurrentHashMap<String, OkHttpClient>()
    private val sessions = ConcurrentHashMap<String, CachedSession>()

    fun invalidateSession(account: String) {
        val clean = account.trim()
        sessions.remove(clean)
        fallbackClients.remove(clean)
    }

    fun cachedProfile(account: String): GymUserProfile? = sessions[account.trim()]?.profile

    /** 确保当前账号具备有效的体育馆 Bearer Token，并返回用户身份信息。 */
    fun ensureSession(
        account: String,
        password: String = "",
        forceRefresh: Boolean = false,
    ): GymUserProfile {
        val clean = account.trim()
        require(clean.isNotEmpty()) { "请先登录统一身份认证账号" }
        if (!forceRefresh) {
            sessions[clean]?.let { return it.profile }
        }
        val http = httpClientFor(clean)
        val session = authenticateViaCas(http, clean, password)
        sessions[clean] = session
        return session.profile
    }

    fun fetchOpeningRules(account: String, password: String = ""): GymOpeningRules {
        val data = authedJsonRequest(account, password, method = "GET", path = "/api/rules/opening")
        return parseOpeningRules(data as? JSONObject ?: JSONObject())
    }

    fun fetchAvailability(
        account: String,
        password: String = "",
        date: String,
        sport: GymSportType,
    ): GymAvailability {
        val qDate = URLEncoder.encode(date.trim(), "UTF-8")
        val data = authedJsonRequest(
            account = account,
            password = password,
            method = "GET",
            path = "/api/venues/availability?date=$qDate&type=${sport.typeId}",
        )
        return parseAvailability(date.trim(), sport, data as? JSONObject ?: JSONObject())
    }

    fun fetchActiveNotices(account: String, password: String = ""): List<GymNotice> {
        val data = authedJsonRequest(account, password, method = "GET", path = "/api/notice/active")
        return parseNotices(data as? JSONArray ?: JSONArray())
    }

    /** 探测当前场馆允许携带的随行人数上限（`keyword=""` 不返回用户列表）。 */
    fun fetchCompanionLimit(
        account: String,
        password: String = "",
        venueId: Int,
        date: String,
        startTime: String,
        endTime: String,
    ): Int {
        val (_, limit) = queryCompanionsInternal(account, password, venueId, date, startTime, endTime, "")
        return limit
    }

    /** 按学号或完整姓名查询后端并在客户端做严格精确匹配，绝不向 UI 返回候选列表。 */
    fun lookupExactCompanion(
        account: String,
        password: String = "",
        venueId: Int,
        date: String,
        startTime: String,
        endTime: String,
        rawInput: String,
        selected: List<GymCompanion>,
        fallbackLimit: Int,
    ): Pair<GymCompanionLookupResult, Int> {
        val cleanInput = rawInput.trim()
        if (cleanInput.isEmpty()) {
            return GymCompanionLookupResult.NotFound("请输入完整学号或姓名") to fallbackLimit
        }
        val (candidates, serverLimit) = queryCompanionsInternal(
            account = account,
            password = password,
            venueId = venueId,
            date = date,
            startTime = startTime,
            endTime = endTime,
            keyword = cleanInput,
        )
        val effectiveLimit = if (serverLimit > 0) serverLimit else fallbackLimit
        val result = GymBookingLogic.resolveExactCompanion(
            rawInput = cleanInput,
            candidates = candidates,
            selected = selected,
            limit = effectiveLimit,
            selfUsername = account.trim(),
        )
        return result to effectiveLimit
    }

    /**
     * 原生提交预约（`POST /api/reservations`）。
     * 必带 `Idempotency-Key: <UUIDv4>`；不自动对网络超时做盲重试，避免重复预约。
     */
    fun createReservation(
        account: String,
        password: String = "",
        venueId: Int,
        date: String,
        startTime: String,
        durationSlots: Int,
        slotTimes: List<String>,
        companionIds: List<Int> = emptyList(),
        idempotencyKey: String = UUID.randomUUID().toString(),
    ): GymReservation {
        val body = JSONObject().apply {
            put("venue_id", venueId)
            put("date", date.trim())
            put("start_time", startTime.trim())
            put("duration_slots", durationSlots)
            put("slot_times", JSONArray(slotTimes))
            put("people", 1)
            put("companion_ids", JSONArray(companionIds))
        }.toString()
        val data = authedJsonRequest(
            account = account,
            password = password,
            method = "POST",
            path = "/api/reservations",
            jsonBody = body,
            extraHeaders = mapOf("Idempotency-Key" to idempotencyKey),
            allowRetryOn401 = false,
        )
        return parseReservation(data as? JSONObject ?: JSONObject())
    }

    fun fetchMyReservations(
        account: String,
        password: String = "",
        tab: GymReservationTab? = null,
    ): List<GymReservation> {
        val path = if (tab != null) "/api/reservations/my?status=${tab.wire}" else "/api/reservations/my"
        val data = authedJsonRequest(account, password, method = "GET", path = path)
        val arr = data as? JSONArray ?: return emptyList()
        return List(arr.length()) { idx -> parseReservation(arr.optJSONObject(idx) ?: JSONObject()) }
            .filter { it.id > 0 }
    }

    fun fetchReservationDetail(account: String, password: String = "", reservationId: Int): GymReservation {
        val data = authedJsonRequest(account, password, method = "GET", path = "/api/reservations/$reservationId")
        return parseReservation(data as? JSONObject ?: JSONObject())
    }

    fun fetchReservationLogs(account: String, password: String = "", reservationId: Int): List<GymReservationLog> {
        val data = authedJsonRequest(account, password, method = "GET", path = "/api/reservations/$reservationId/logs")
        val arr = data as? JSONArray ?: return emptyList()
        return List(arr.length()) { idx ->
            val o = arr.optJSONObject(idx) ?: JSONObject()
            GymReservationLog(
                id = o.optInt("id"),
                action = o.optString("action").trim(),
                createdAt = o.optString("created_at").trim(),
                operator = o.optString("operator").trim(),
                operatorType = o.optInt("operator_type"),
                operatorTypeText = o.optString("operator_type_text").trim(),
                detail = o.optString("detail").trim(),
            )
        }
    }

    fun cancelReservation(account: String, password: String = "", reservationId: Int) {
        authedJsonRequest(
            account = account,
            password = password,
            method = "DELETE",
            path = "/api/reservations/$reservationId",
            allowRetryOn401 = false,
        )
    }

    fun fetchUnreadNotificationCount(account: String, password: String = ""): Int {
        val data = authedJsonRequest(account, password, method = "GET", path = "/api/notifications/unread-count")
        return (data as? JSONObject)?.optInt("unread", 0) ?: 0
    }

    fun fetchNotifications(account: String, password: String = ""): List<GymNotification> {
        val data = authedJsonRequest(
            account = account,
            password = password,
            method = "GET",
            path = "/api/notifications/my?only_unread=false",
        )
        val arr = data as? JSONArray ?: return emptyList()
        return List(arr.length()) { idx ->
            val o = arr.optJSONObject(idx) ?: JSONObject()
            GymNotification(
                id = o.optInt("id"),
                type = o.optString("type").trim(),
                title = o.optString("title").trim(),
                content = o.optString("content").trim(),
                isRead = o.optInt("is_read", 0) != 0,
                relatedId = if (o.isNull("related_id")) null else o.optInt("related_id").takeIf { it > 0 },
                relatedNo = o.optString("related_no").trim(),
                createdAt = o.optString("created_at").trim(),
            )
        }.filter { it.id > 0 }
    }

    fun markNotificationRead(account: String, password: String = "", notificationId: Int) {
        authedJsonRequest(account, password, method = "POST", path = "/api/notifications/$notificationId/read", jsonBody = "{}")
    }

    fun markAllNotificationsRead(account: String, password: String = "") {
        authedJsonRequest(account, password, method = "POST", path = "/api/notifications/read-all", jsonBody = "{}")
    }

    private fun queryCompanionsInternal(
        account: String,
        password: String,
        venueId: Int,
        date: String,
        startTime: String,
        endTime: String,
        keyword: String,
    ): Pair<List<GymCompanion>, Int> {
        val qDate = URLEncoder.encode(date.trim(), "UTF-8")
        val qStart = URLEncoder.encode(startTime.trim(), "UTF-8")
        val qEnd = URLEncoder.encode(endTime.trim(), "UTF-8")
        val qKey = URLEncoder.encode(keyword.trim(), "UTF-8")
        val path = "/api/companions/search?venue_id=$venueId&date=$qDate&start_time=$qStart&end_time=$qEnd&keyword=$qKey"
        val data = authedJsonRequest(account, password, method = "GET", path = path) as? JSONObject ?: JSONObject()
        val limit = data.optInt("limit", 0)
        val arr = data.optJSONArray("list") ?: JSONArray()
        val list = List(arr.length()) { idx ->
            val o = arr.optJSONObject(idx) ?: JSONObject()
            GymCompanion(
                id = o.optInt("id"),
                username = o.optString("username").trim(),
                name = o.optString("name").trim(),
                identity = o.optInt("identity", 1),
                unitName = o.optString("unit_name").trim(),
                conflict = o.optBoolean("conflict", false),
                conflictVenue = o.optString("conflict_venue").trim(),
                banned = o.optBoolean("banned", false),
                quotaFull = o.optBoolean("quota_full", false),
            )
        }.filter { it.id > 0 && it.username.isNotBlank() }
        return list to limit
    }

    private fun authedJsonRequest(
        account: String,
        password: String,
        method: String,
        path: String,
        jsonBody: String? = null,
        extraHeaders: Map<String, String> = emptyMap(),
        allowRetryOn401: Boolean = true,
    ): Any? {
        val clean = account.trim()
        require(clean.isNotEmpty()) { "请先登录统一身份认证账号" }
        val http = httpClientFor(clean)
        var session = sessions[clean] ?: authenticateViaCas(http, clean, password).also { sessions[clean] = it }

        val first = executeApiCall(http, session.token, method, path, jsonBody, extraHeaders)
        if (!first.needsReauth) {
            return unwrapApiResponse(first.body)
        }
        // Token 过期或网关重定向：清除缓存重新走 CAS 换票
        sessions.remove(clean)
        if (!allowRetryOn401) {
            throw GymSessionExpiredException("体育馆登录状态已过期，请刷新重试")
        }
        session = authenticateViaCas(http, clean, password).also { sessions[clean] = it }
        val second = executeApiCall(http, session.token, method, path, jsonBody, extraHeaders)
        if (second.needsReauth) {
            sessions.remove(clean)
            throw GymSessionExpiredException("体育馆登录状态已失效，请重新完成认证")
        }
        return unwrapApiResponse(second.body)
    }

    private data class RawApiResult(
        val body: String,
        val needsReauth: Boolean,
    )

    private fun executeApiCall(
        http: OkHttpClient,
        token: String,
        method: String,
        path: String,
        jsonBody: String?,
        extraHeaders: Map<String, String>,
    ): RawApiResult {
        val url = "${baseUrl.trimEnd('/')}$path"
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", StduAcademicClient.BROWSER_UA)
            .header("Accept", "application/json, text/plain, */*")
            .header("Authorization", "Bearer $token")
            .header("Referer", "${baseUrl.trimEnd('/')}/wxh5/book")
        extraHeaders.forEach { (k, v) -> builder.header(k, v) }
        when (method.uppercase()) {
            "GET" -> builder.get()
            "DELETE" -> builder.delete()
            "POST" -> builder.post((jsonBody ?: "{}").toRequestBody(JSON_MEDIA_TYPE))
            else -> throw IllegalArgumentException("Unsupported method: $method")
        }

        http.newCall(builder.build()).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            val finalUrl = resp.request.url
            checkNotHumanVerify(finalUrl, body)
            if (resp.code == 401) {
                return RawApiResult(body = body, needsReauth = true)
            }
            if (resp.code == 483 || resp.code == 403) {
                if (body.contains("wengine-auth-failed", ignoreCase = true) || body.contains("访问策略禁止")) {
                    throw IOException("校园网关拒绝了当前 IP（403），请关闭影响校园域名的代理或切换至校园网后重试")
                }
            }
            if (StduAcademicClient.isCasPage(finalUrl, body) ||
                finalUrl.host.contains("webproxy.", ignoreCase = true)
            ) {
                return RawApiResult(body = body, needsReauth = true)
            }
            val trimmed = body.trimStart()
            if (!trimmed.startsWith("{")) {
                if (!resp.isSuccessful) {
                    throw IOException("体育馆服务暂时不可用（HTTP ${resp.code}）")
                }
                return RawApiResult(body = body, needsReauth = true)
            }
            val obj = runCatching { JSONObject(trimmed) }.getOrNull()
            if (obj != null && obj.optInt("code", 0) == 401) {
                return RawApiResult(body = trimmed, needsReauth = true)
            }
            if (!resp.isSuccessful && obj == null) {
                throw IOException("体育馆服务暂时不可用（HTTP ${resp.code}）")
            }
            return RawApiResult(body = trimmed, needsReauth = false)
        }
    }

    private fun unwrapApiResponse(rawJson: String): Any? {
        val trimmed = rawJson.trimStart()
        if (!trimmed.startsWith("{")) {
            throw IOException("体育馆接口返回异常，请稍后重试")
        }
        val root = JSONObject(trimmed)
        if (!root.has("code")) return root
        val code = root.optInt("code", -1)
        val message = root.optString("message").trim()
        return when (code) {
            0 -> if (root.isNull("data")) null else root.opt("data")
            1001 -> {
                val until = root.optJSONObject("data")?.optString("ban_until").orEmpty().trim()
                throw GymBannedException(
                    banUntil = until,
                    message = message.ifBlank { "您的账号当前处于禁约期，暂不可预约" },
                )
            }
            401 -> throw GymSessionExpiredException(message.ifBlank { "体育馆登录已过期，请重新认证" })
            else -> throw IOException(message.ifBlank { "操作失败（错误码 $code）" })
        }
    }

    /**
     * 双层静默认证：
     * 1) `GET /api/cas/login`：外网先过 `webproxy.stdu.edu.cn` 种 `wengine_new_ticket`，
     *    再由 `/api/cas/login` 307 跳 CAS 回调 `/api/cas/callback` 签发 `cas_token`；
     * 2) 落地 `/wxh5/login?cas_token=...&cas_user=...&cas_role=...&cas_identity=...&cas_unit_name=...`。
     */
    private fun authenticateViaCas(
        http: OkHttpClient,
        account: String,
        password: String,
    ): CachedSession {
        val casEntryUrl = "${baseUrl.trimEnd('/')}/api/cas/login"
        var step = StduAcademicClient.httpGet(http, casEntryUrl)
        checkNotHumanVerify(step.finalUrl, step.body)

        // 若首次落到 CAS 登录表单且持有密码，自动完成表单认证
        if (StduAcademicClient.isCasPage(step.finalUrl, step.body)) {
            if (password.isBlank()) {
                throw GymSessionExpiredException("体育馆登录态未就绪，请点击「网页认证」完成统一身份认证")
            }
            step = StduAcademicClient.submitCasLogin(http, step.finalUrl, step.body, account, password)
            checkNotHumanVerify(step.finalUrl, step.body)
        }

        extractSessionFromUrl(step.finalUrl, account)?.let { return it }

        // 首次可能刚完成 webproxy 门禁并回跳至 /wxh5，补请求一次 /api/cas/login 即可拿到 cas_token
        val second = StduAcademicClient.httpGet(http, casEntryUrl)
        checkNotHumanVerify(second.finalUrl, second.body)
        extractSessionFromUrl(second.finalUrl, account)?.let { return it }

        if (StduAcademicClient.isCasPage(second.finalUrl, second.body)) {
            if (password.isBlank()) {
                throw GymSessionExpiredException("体育馆登录态未就绪，请点击「网页认证」完成统一身份认证")
            }
            val third = StduAcademicClient.submitCasLogin(http, second.finalUrl, second.body, account, password)
            checkNotHumanVerify(third.finalUrl, third.body)
            extractSessionFromUrl(third.finalUrl, account)?.let { return it }
        }

        throw GymSessionExpiredException("未能获取体育馆登录凭证，请点击「网页认证」后重试")
    }

    private fun httpClientFor(account: String): OkHttpClient =
        sharedClientProvider?.invoke(account)
            ?: fallbackClients.getOrPut(account) { newSessionClient() }

    private fun newSessionClient(): OkHttpClient {
        val builder = clientBuilder?.invoke() ?: SharedHttpClient.newBuilder()
        return builder
            .cookieJar(StduAcademicClient.InMemoryCookieJar())
            .followRedirects(true)
            .followSslRedirects(true)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    private fun checkNotHumanVerify(url: HttpUrl, body: String) {
        if (StduAcademicClient.isHumanVerifyPage(url, body)) {
            throw PortalHumanVerifyException(
                "外网访问体育馆系统触发了校园网关人机校验，请点击「网页认证」完成验证后重试",
            )
        }
    }

    companion object {
        const val DEFAULT_GYM_BASE = "https://order-tyb.stdu.edu.cn"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        /** 从 `/wxh5/login?cas_token=...` 重定向目标提取 Bearer Token 与用户身份。 */
        internal fun extractSessionFromUrl(url: HttpUrl, fallbackAccount: String = ""): CachedSession? {
            val token = url.queryParameter("cas_token")?.trim().orEmpty()
            if (token.isBlank()) return null
            val profile = GymUserProfile(
                name = url.queryParameter("cas_user")?.trim().orEmpty(),
                username = fallbackAccount.trim(),
                role = url.queryParameter("cas_role")?.toIntOrNull() ?: 2,
                identity = url.queryParameter("cas_identity")?.toIntOrNull() ?: 0,
                unitName = url.queryParameter("cas_unit_name")?.trim().orEmpty(),
            )
            return CachedSession(token = token, profile = profile)
        }

        internal fun parseOpeningRules(o: JSONObject): GymOpeningRules {
            val datesArr = o.optJSONArray("bookable_dates")
            val dates = if (datesArr != null) {
                List(datesArr.length()) { idx -> datesArr.optString(idx).trim() }.filter { it.isNotBlank() }
            } else {
                emptyList()
            }
            return GymOpeningRules(
                bookingDays = o.optInt("booking_days", 3).coerceIn(1, 7),
                openTime = o.optString("open_time", "07:00").trim().ifBlank { "07:00" },
                openStart = o.optString("open_start", "08:00").trim().ifBlank { "08:00" },
                openEnd = o.optString("open_end", "21:30").trim().ifBlank { "21:30" },
                season = o.optString("season", "winter").trim().ifBlank { "winter" },
                summerMonths = o.optString("summer_months", "5,6,7,8,9").trim().ifBlank { "5,6,7,8,9" },
                summerOpen = o.optString("summer_open", "08:00").trim().ifBlank { "08:00" },
                summerClose = o.optString("summer_close", "22:00").trim().ifBlank { "22:00" },
                winterOpen = o.optString("winter_open", "08:00").trim().ifBlank { "08:00" },
                winterClose = o.optString("winter_close", "21:30").trim().ifBlank { "21:30" },
                bookableDates = dates,
                maxSlotsPerBooking = o.optInt("max_slots_per_booking", 4).coerceIn(1, 8),
                maxPerWeek = o.optInt("max_per_week", 3).coerceAtLeast(1),
                cancelBeforeHours = o.optInt("cancel_before_hours", 1).coerceAtLeast(0),
                banDays = o.optInt("ban_days", 15).coerceAtLeast(1),
                entryAdvanceMinutes = o.optInt("entry_advance_minutes", 30).coerceAtLeast(0),
            )
        }

        internal fun parseAvailability(date: String, sport: GymSportType, o: JSONObject): GymAvailability {
            val slotsArr = o.optJSONArray("slots") ?: JSONArray()
            val slotTimes = List(slotsArr.length()) { idx -> slotsArr.optString(idx).trim() }
                .filter { it.isNotBlank() }

            val venuesArr = o.optJSONArray("venues") ?: JSONArray()
            val venues = List(venuesArr.length()) { idx ->
                val v = venuesArr.optJSONObject(idx) ?: JSONObject()
                val name = v.optString("name").trim()
                val vSlotsArr = v.optJSONArray("slots") ?: JSONArray()
                val vSlots = List(vSlotsArr.length()) { sIdx ->
                    val s = vSlotsArr.optJSONObject(sIdx) ?: JSONObject()
                    GymSlot(
                        time = s.optString("time").trim(),
                        status = GymSlotStatus.fromWire(s.optString("status")),
                    )
                }.filter { it.time.isNotBlank() }
                GymVenue(
                    id = v.optInt("id"),
                    name = name,
                    number = GymBookingLogic.parseVenueNumber(name),
                    isPriority = v.optInt("is_priority", 0),
                    slots = vSlots,
                )
            }.filter { it.id > 0 }

            return GymAvailability(
                date = date,
                sport = sport,
                openStart = o.optString("open_start", "08:00").trim().ifBlank { "08:00" },
                openEnd = o.optString("open_end", "21:30").trim().ifBlank { "21:30" },
                slots = slotTimes,
                venues = venues,
            )
        }

        internal fun parseNotices(arr: JSONArray): List<GymNotice> =
            List(arr.length()) { idx ->
                val o = arr.optJSONObject(idx) ?: JSONObject()
                GymNotice(
                    title = o.optString("title").trim(),
                    content = o.optString("content").trim(),
                )
            }.filter { it.title.isNotBlank() || it.content.isNotBlank() }

        internal fun parseReservation(o: JSONObject): GymReservation {
            val booker = o.optJSONObject("booker")
            val compArr = o.optJSONArray("companions")
            val companions = if (compArr != null) {
                List(compArr.length()) { idx ->
                    val c = compArr.optJSONObject(idx) ?: JSONObject()
                    GymCompanionBrief(
                        id = c.optInt("id"),
                        username = c.optString("username").trim(),
                        name = c.optString("name").trim(),
                        unitName = c.optString("unit_name").trim(),
                    )
                }.filter { it.name.isNotBlank() || it.username.isNotBlank() }
            } else {
                emptyList()
            }
            return GymReservation(
                id = o.optInt("id"),
                no = o.optString("no").trim(),
                venueName = o.optString("venue_name").trim(),
                venueType = o.optInt("venue_type"),
                date = o.optString("date").trim(),
                startTime = o.optString("start_time").trim(),
                endTime = o.optString("end_time").trim(),
                status = o.optString("status").trim(),
                people = o.optInt("people", 1),
                cancellable = o.optBoolean("cancellable", false),
                isCompanion = o.optBoolean("is_companion", false),
                bookerName = booker?.optString("name").orEmpty().trim(),
                bookerUsername = booker?.optString("username").orEmpty().trim(),
                bookerUnit = booker?.optString("unit_name").orEmpty().trim(),
                createdAt = o.optString("created_at").trim(),
                companionCount = o.optInt("companion_count", companions.size),
                companions = companions,
            )
        }
    }
}
