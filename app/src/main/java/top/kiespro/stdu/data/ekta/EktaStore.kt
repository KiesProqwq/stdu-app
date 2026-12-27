package top.kiespro.stdu.data.ekta

import android.content.Context
import android.content.SharedPreferences
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import top.kiespro.stdu.data.local.Crypto

/**
 * 第二课堂独立账号凭据、成绩单缓存、已报名活动缓存（防违约提醒闹钟用）及通知一次性消红点状态。
 * 与教务 / 学工系统的账号密码完全隔离，不做凭据复用。
 */
class EktaStore internal constructor(
    private val prefs: SharedPreferences,
    private val encryptSecret: (String) -> String = Crypto::encrypt,
    private val decryptSecret: (String) -> String = Crypto::decrypt,
) {
    constructor(context: Context) : this(
        prefs = context.getSharedPreferences("ekta_account", Context.MODE_PRIVATE),
    )

    private val json = Json { ignoreUnknownKeys = true }

    fun account(): String = prefs.getString(KEY_ACCOUNT, "").orEmpty()

    fun password(): String? = prefs.getString(KEY_PASSWORD_ENC, null)
        ?.takeIf { it.isNotBlank() }
        ?.let { runCatching { decryptSecret(it) }.getOrNull() }
        ?.takeIf { it.isNotBlank() }

    fun token(): String = prefs.getString(KEY_TOKEN_ENC, null)
        ?.takeIf { it.isNotBlank() }
        ?.let { runCatching { decryptSecret(it) }.getOrNull() }
        .orEmpty()

    fun isLoggedIn(): Boolean = account().isNotBlank() && token().isNotBlank()

    fun saveLogin(account: String, password: String, token: String) {
        val passwordEnc = encryptRequired(password, "第二课堂密码加密失败，请重试")
        val tokenEnc = encryptRequired(token, "第二课堂登录态加密失败，请重试")
        val changed = account() != account
        val editor = prefs.edit()
            .putString(KEY_ACCOUNT, account)
            .putString(KEY_PASSWORD_ENC, passwordEnc)
            .putString(KEY_TOKEN_ENC, tokenEnc)
        if (changed) {
            editor.remove(KEY_CACHED_TRANSCRIPT)
                .remove(KEY_MY_ACTIVITIES)
                .remove(KEY_NOTICE_DISMISSED_AT_COUNT)
                .remove(KEY_NOTICE_BADGE_DISMISSED)
                .remove(KEY_FIRED_REMINDERS)
                .remove(KEY_IGNORED_REMINDERS)
                .remove(KEY_DISMISSED_LIVE_STAGES)
                .remove(KEY_ACTIVE_LIVE_IDS)
        }
        check(editor.commit()) { "第二课堂登录信息保存失败，请重试" }
    }

    fun updateToken(token: String) {
        if (token.isBlank()) {
            prefs.edit().remove(KEY_TOKEN_ENC).apply()
            return
        }
        val tokenEnc = encryptRequired(token, "第二课堂登录态加密失败，请重试")
        prefs.edit()
            .putString(KEY_TOKEN_ENC, tokenEnc)
            .apply()
    }

    private fun encryptRequired(plain: String, failureMessage: String): String {
        val ciphertext = try {
            encryptSecret(plain)
        } catch (e: Exception) {
            throw IllegalStateException(failureMessage, e)
        }
        check(ciphertext.isNotBlank()) { failureMessage }
        return ciphertext
    }

    fun loadTranscriptCache(): EktaCachedTranscript? {
        val raw = prefs.getString(KEY_CACHED_TRANSCRIPT, null)?.takeIf { it.isNotBlank() } ?: return null
        return runCatching { json.decodeFromString(EktaCachedTranscript.serializer(), raw) }.getOrNull()
    }

    fun saveTranscriptCache(cache: EktaCachedTranscript) {
        val encoded = runCatching { json.encodeToString(EktaCachedTranscript.serializer(), cache) }.getOrNull() ?: return
        prefs.edit().putString(KEY_CACHED_TRANSCRIPT, encoded).apply()
    }

    /** 保存我已报名的活动列表，供防违约提醒闹钟与重启重排读取 */
    fun loadMyActivities(): List<EktaMyActivity> {
        val raw = prefs.getString(KEY_MY_ACTIVITIES, null)?.takeIf { it.isNotBlank() } ?: return emptyList()
        return runCatching {
            json.decodeFromString(ListSerializer(EktaMyActivity.serializer()), raw)
        }.getOrDefault(emptyList())
    }

    fun saveMyActivities(items: List<EktaMyActivity>) {
        val encoded = runCatching {
            json.encodeToString(ListSerializer(EktaMyActivity.serializer()), items.take(80))
        }.getOrNull() ?: return
        prefs.edit().putString(KEY_MY_ACTIVITIES, encoded).apply()
    }

    fun reminderEnabled(): Boolean = prefs.getBoolean(KEY_REMINDER_ENABLED, true)

    fun setReminderEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_REMINDER_ENABLED, enabled).apply()
    }

    fun firedReminderKeys(): Set<String> =
        prefs.getStringSet(KEY_FIRED_REMINDERS, emptySet()).orEmpty().toSet()

    fun markRemindersFired(keys: Collection<String>) {
        if (keys.isEmpty()) return
        val merged = (firedReminderKeys() + keys).toList().takeLast(200).toSet()
        prefs.edit().putStringSet(KEY_FIRED_REMINDERS, merged).apply()
    }

    /** 用户手动忽略防违约提醒的活动 ID 集合（同时屏蔽页内横幅与系统闹钟） */
    fun ignoredReminderIds(): Set<Long> =
        prefs.getStringSet(KEY_IGNORED_REMINDERS, emptySet())
            .orEmpty()
            .mapNotNull { it.toLongOrNull() }
            .toSet()

    fun ignoreReminderActivity(activityId: Long) {
        val next = (ignoredReminderIds() + activityId).map { it.toString() }.toSet()
        prefs.edit().putStringSet(KEY_IGNORED_REMINDERS, next).apply()
    }

    fun clearIgnoredReminders() {
        prefs.edit().remove(KEY_IGNORED_REMINDERS).apply()
    }

    /** 用户在灵动岛/常驻通知上点击「关闭」的阶段标识（仅静默当前阶段，不影响后续签到/签退阶段提醒） */
    fun dismissedLiveStageKeys(): Set<String> =
        prefs.getStringSet(KEY_DISMISSED_LIVE_STAGES, emptySet()).orEmpty().toSet()

    fun markLiveStageDismissed(stageKey: String) {
        if (stageKey.isBlank()) return
        val merged = (dismissedLiveStageKeys() + stageKey).toList().takeLast(60).toSet()
        prefs.edit().putStringSet(KEY_DISMISSED_LIVE_STAGES, merged).apply()
    }

    /** 当前正在通知栏/灵动岛展示的二课活动 ID 集合，用于活动结束、忽略或关闭提醒时精确撤回 */
    fun activeLiveActivityIds(): Set<Long> =
        prefs.getStringSet(KEY_ACTIVE_LIVE_IDS, emptySet())
            .orEmpty()
            .mapNotNull { it.toLongOrNull() }
            .toSet()

    fun setActiveLiveActivityIds(ids: Set<Long>) {
        if (ids.isEmpty()) {
            prefs.edit().remove(KEY_ACTIVE_LIVE_IDS).apply()
        } else {
            prefs.edit().putStringSet(KEY_ACTIVE_LIVE_IDS, ids.map { it.toString() }.toSet()).apply()
        }
    }

    /**
     * 通知红点一次性关闭策略：
     * - 用户只要点开一次通知中心，即记下 dismissed=true 与当时的服务端未读数；
     * - 之后所有红点立即消失，仅当服务端未读数再次高于上次点开时的基线（真正来了新通知）才重新亮起。
     */
    fun markNoticeBadgeDismissed(serverUnreadCount: Int) {
        prefs.edit()
            .putBoolean(KEY_NOTICE_BADGE_DISMISSED, true)
            .putInt(KEY_NOTICE_DISMISSED_AT_COUNT, serverUnreadCount.coerceAtLeast(0))
            .apply()
    }

    fun hasNoticeRedDot(serverUnreadCount: Int): Boolean {
        if (serverUnreadCount <= 0) return false
        val dismissed = prefs.getBoolean(KEY_NOTICE_BADGE_DISMISSED, false)
        if (!dismissed) return true
        val dismissedAt = prefs.getInt(KEY_NOTICE_DISMISSED_AT_COUNT, 0)
        // 若此前一次性清空后服务端归零，再次出现 >0 也会自动重新亮起
        if (serverUnreadCount > dismissedAt) {
            prefs.edit().putBoolean(KEY_NOTICE_BADGE_DISMISSED, false).apply()
            return true
        }
        return false
    }

    fun syncServerUnreadZero() {
        prefs.edit()
            .putBoolean(KEY_NOTICE_BADGE_DISMISSED, false)
            .putInt(KEY_NOTICE_DISMISSED_AT_COUNT, 0)
            .apply()
    }

    fun clear() {
        prefs.edit().clear().apply()
    }

    private companion object {
        const val KEY_ACCOUNT = "account"
        const val KEY_PASSWORD_ENC = "password_enc"
        const val KEY_TOKEN_ENC = "token_enc"
        const val KEY_CACHED_TRANSCRIPT = "cached_transcript_json"
        const val KEY_MY_ACTIVITIES = "my_activities_json"
        const val KEY_REMINDER_ENABLED = "reminder_enabled"
        const val KEY_FIRED_REMINDERS = "fired_reminder_keys"
        const val KEY_IGNORED_REMINDERS = "ignored_reminder_ids"
        const val KEY_DISMISSED_LIVE_STAGES = "dismissed_live_stage_keys"
        const val KEY_ACTIVE_LIVE_IDS = "active_live_activity_ids"
        const val KEY_NOTICE_BADGE_DISMISSED = "notice_badge_dismissed"
        const val KEY_NOTICE_DISMISSED_AT_COUNT = "notice_dismissed_at_count"
    }
}
