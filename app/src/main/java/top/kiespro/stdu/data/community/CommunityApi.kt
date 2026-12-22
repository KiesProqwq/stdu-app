package top.kiespro.stdu.data.community

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import top.kiespro.stdu.data.network.SharedHttpClient
import top.kiespro.stdu.data.update.UpdateChecker
import java.io.IOException
import java.util.concurrent.TimeUnit

data class DirectMessageItem(
    val id: Long,
    val title: String,
    val content: String,
    val isBroadcast: Boolean,
    val isRead: Boolean,
    val createdAt: String,
)

data class PingResult(
    val unreadCount: Int,
    val latestUnread: DirectMessageItem?,
    val legacyMerged: Boolean = false,
)

data class DirectMessagesResult(
    val items: List<DirectMessageItem>,
    val unreadCount: Int,
)

data class FeedbackItem(
    val id: Long,
    val campus: String,
    val category: String,
    val content: String,
    val contact: String,
    val status: String,
    val adminReply: String?,
    val repliedAt: String?,
    val createdAt: String,
)

data class GuestbookPost(
    val id: Long,
    val nickname: String,
    val content: String,
    val isPinned: Boolean,
    val isAdmin: Boolean,
    val isMine: Boolean,
    val createdAt: String,
    val authorKey: String = "",
)

data class DeletedCommunityData(
    val posts: Int = 0,
    val feedbacks: Int = 0,
    val messages: Int = 0,
    val reads: Int = 0,
    val daily: Int = 0,
    val profile: Boolean = false,
    val banRetained: Boolean = false,
)

data class GuestbookPage(
    val items: List<GuestbookPost>,
    val page: Int,
    val hasMore: Boolean,
    val total: Int,
)

/** 轻量级社区与消息接口客户端（定向消息、用户反馈、公开留言室与后台匿名活跃统计）。 */
class CommunityApi(
    private val baseUrl: String = DEFAULT_BASE_URL,
    private val http: OkHttpClient = defaultClient,
) {

    suspend fun ping(
        userId: String,
        appVersion: String = "",
        deviceModel: String = "",
        campus: String = "longshan",
        uxOptIn: Boolean = false,
        uxSettings: String = "",
        legacyUserId: String = "",
    ): Result<PingResult> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = JSONObject()
                .put("user_id", userId)
                .put("campus", campus)
                .put("ux_opt_in", uxOptIn)
                .put("app_version", appVersion)
                .put("device_model", if (uxOptIn) deviceModel else "")
                .put("ux_settings", if (uxOptIn) uxSettings else "")
            if (legacyUserId.isNotBlank() && legacyUserId != userId) {
                payload.put("legacy_user_id", legacyUserId)
            }
            val json = postJson("ping", payload)
            val latest = json.optJSONObject("latest_unread")?.let(::parseMessage)
            PingResult(
                unreadCount = json.optInt("unread_count", 0).coerceAtLeast(0),
                latestUnread = latest,
                legacyMerged = json.optBoolean("legacy_merged", false),
            )
        }
    }

    suspend fun fetchMessages(userId: String, limit: Int = 50): Result<DirectMessagesResult> =
        withContext(Dispatchers.IO) {
            runCatching {
                val json = getJson(
                    "messages",
                    mapOf("user_id" to userId, "limit" to limit.coerceIn(1, 100).toString()),
                )
                val items = parseArray(json.optJSONArray("items"), ::parseMessage)
                DirectMessagesResult(
                    items = items,
                    unreadCount = json.optInt("unread_count", items.count { !it.isRead }).coerceAtLeast(0),
                )
            }
        }

    /** messageId <= 0 时标记全部消息已读。 */
    suspend fun markMessagesRead(userId: String, messageId: Long = 0L): Result<Int> =
        withContext(Dispatchers.IO) {
            runCatching {
                val payload = JSONObject()
                    .put("user_id", userId)
                    .put("message_id", messageId)
                val json = postJson("messages_read", payload)
                json.optInt("unread_count", 0).coerceAtLeast(0)
            }
        }

    suspend fun submitFeedback(
        userId: String,
        campus: String,
        category: String,
        content: String,
        contact: String,
        appVersion: String,
        deviceInfo: String,
    ): Result<Long> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = JSONObject()
                .put("user_id", userId)
                .put("campus", campus)
                .put("category", category)
                .put("content", content)
                .put("contact", contact)
                .put("app_version", appVersion)
                .put("device_info", deviceInfo)
            val json = postJson("feedback_submit", payload)
            json.optLong("id", 0L)
        }
    }

    suspend fun fetchMyFeedbacks(userId: String): Result<List<FeedbackItem>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val json = getJson("feedback_list", mapOf("user_id" to userId))
                parseArray(json.optJSONArray("items"), ::parseFeedback)
            }
        }

    suspend fun fetchGuestbook(
        userId: String,
        page: Int = 1,
        limit: Int = 30,
    ): Result<GuestbookPage> = withContext(Dispatchers.IO) {
        runCatching {
            val json = getJson(
                "guestbook_list",
                mapOf(
                    "user_id" to userId,
                    "page" to page.coerceAtLeast(1).toString(),
                    "limit" to limit.coerceIn(1, 50).toString(),
                ),
            )
            GuestbookPage(
                items = parseArray(json.optJSONArray("items"), ::parseGuestbookPost),
                page = json.optInt("page", page),
                hasMore = json.optBoolean("has_more", false),
                total = json.optInt("total", 0),
            )
        }
    }

    suspend fun postGuestbook(
        userId: String,
        nickname: String,
        content: String,
        appVersion: String,
        deviceModel: String,
    ): Result<GuestbookPost> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = JSONObject()
                .put("user_id", userId)
                .put("nickname", nickname)
                .put("content", content)
                .put("app_version", appVersion)
                .put("device_model", deviceModel)
            val json = postJson("guestbook_post", payload)
            val itemObj = json.optJSONObject("item") ?: throw IOException("服务端响应格式异常")
            parseGuestbookPost(itemObj)
        }
    }

    suspend fun deleteMyGuestbookPost(userId: String, postId: Long): Result<Boolean> =
        withContext(Dispatchers.IO) {
            runCatching {
                val payload = JSONObject()
                    .put("user_id", userId)
                    .put("post_id", postId)
                val json = postJson("guestbook_delete_mine", payload)
                json.optBoolean("deleted", false)
            }
        }

    suspend fun deleteMyData(userId: String): Result<DeletedCommunityData> =
        withContext(Dispatchers.IO) {
            runCatching {
                val payload = JSONObject().put("user_id", userId)
                val json = postJson("delete_my_data", payload)
                val d = json.optJSONObject("deleted")
                DeletedCommunityData(
                    posts = d?.optInt("posts", 0) ?: 0,
                    feedbacks = d?.optInt("feedbacks", 0) ?: 0,
                    messages = d?.optInt("messages", 0) ?: 0,
                    reads = d?.optInt("reads", 0) ?: 0,
                    daily = d?.optInt("daily", 0) ?: 0,
                    profile = d?.optBoolean("profile", false) ?: false,
                    banRetained = d?.optBoolean("ban_retained", false) ?: false,
                )
            }
        }

    private fun endpointUrl(action: String, query: Map<String, String> = emptyMap()): String {
        val normalized = UpdateChecker.toAsciiUrl(baseUrl.trim().trimEnd('/'))
        val builder = "$normalized/index.php".toHttpUrl().newBuilder()
            .addQueryParameter("action", action)
        query.forEach { (k, v) -> if (v.isNotEmpty()) builder.addQueryParameter(k, v) }
        return builder.build().toString()
    }

    private fun getJson(action: String, query: Map<String, String> = emptyMap()): JSONObject {
        val request = Request.Builder()
            .url(endpointUrl(action, query))
            .header("Accept", "application/json")
            .header("Cache-Control", "no-cache")
            .get()
            .build()
        return executeJson(request)
    }

    private fun postJson(action: String, body: JSONObject): JSONObject {
        val request = Request.Builder()
            .url(endpointUrl(action))
            .header("Accept", "application/json")
            .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
        return executeJson(request)
    }

    private fun executeJson(request: Request): JSONObject {
        try {
            http.newCall(request).execute().use { response ->
                val raw = response.body?.string().orEmpty()
                val json = runCatching { JSONObject(raw) }.getOrNull()
                if (!response.isSuccessful) {
                    val serverMsg = json?.optString("error")?.takeIf { it.isNotBlank() }
                    throw IOException(serverMsg ?: "服务器响应异常 (${response.code})")
                }
                if (json == null) throw IOException("响应解析失败")
                if (!json.optBoolean("ok", false)) {
                    throw IOException(json.optString("error").ifBlank { "请求失败" })
                }
                return json
            }
        } catch (e: IOException) {
            throw e
        } catch (e: Exception) {
            throw IOException("网络连接失败，请稍后重试", e)
        }
    }

    private fun parseMessage(o: JSONObject) = DirectMessageItem(
        id = o.optLong("id", 0L),
        title = o.optString("title").ifBlank { "通知" },
        content = o.optString("content"),
        isBroadcast = o.optBoolean("is_broadcast", false),
        isRead = o.optBoolean("is_read", false),
        createdAt = o.optString("created_at"),
    )

    private fun parseFeedback(o: JSONObject) = FeedbackItem(
        id = o.optLong("id", 0L),
        campus = o.optString("campus").ifBlank { "longshan" },
        category = o.optString("category", "suggestion"),
        content = o.optString("content"),
        contact = o.optString("contact"),
        status = o.optString("status", "open"),
        adminReply = if (o.isNull("admin_reply")) null else o.optString("admin_reply").takeIf { it.isNotBlank() },
        repliedAt = if (o.isNull("replied_at")) null else o.optString("replied_at").takeIf { it.isNotBlank() },
        createdAt = o.optString("created_at"),
    )

    private fun parseGuestbookPost(o: JSONObject) = GuestbookPost(
        id = o.optLong("id", 0L),
        nickname = o.optString("nickname").ifBlank { "匿名同学" },
        content = o.optString("content"),
        isPinned = o.optBoolean("is_pinned", false),
        isAdmin = o.optBoolean("is_admin", false),
        isMine = o.optBoolean("is_mine", false),
        createdAt = o.optString("created_at"),
        authorKey = o.optString("author_key"),
    )

    private fun <T> parseArray(arr: JSONArray?, mapper: (JSONObject) -> T): List<T> {
        if (arr == null) return emptyList()
        return buildList(arr.length()) {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                add(mapper(obj))
            }
        }
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://奶龙铁道大学.icu/update/api"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        private val defaultClient: OkHttpClient by lazy {
            SharedHttpClient.newBuilder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .writeTimeout(15, TimeUnit.SECONDS)
                .retryOnConnectionFailure(true)
                .build()
        }
    }
}
