package top.kiespro.stdu.notify

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import top.kiespro.stdu.MainActivity
import top.kiespro.stdu.data.ekta.EktaMyActivity
import top.kiespro.stdu.data.ekta.EktaStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class EktaReminderKind(val tag: String) {
    PRE_SIGN_IN("pre_in"),
    SIGN_IN_NOW("in_now"),
    SIGN_OUT_SOON("out_soon"),
}

data class EktaReminderTrigger(
    val key: String,
    val activityId: Long,
    val activityName: String,
    val address: String,
    val kind: EktaReminderKind,
    val triggerAt: Long,
    val startTime: Long,
    val endTime: Long,
)

/** 第二课堂强提醒的灵动岛 / 常驻进度通知实时快照 */
data class EktaLiveIsland(
    val activityId: Long,
    val activityName: String,
    val address: String,
    val kind: EktaReminderKind,
    /** 当前阶段唯一键（用户点「关闭」仅跳过本阶段，不屏蔽后续签到/签退阶段） */
    val stageKey: String,
    /** 对应强提醒触发键（与 [EktaReminderTrigger.key] 对齐，决定首次进入阶段是否响铃震动） */
    val milestoneTriggerKey: String,
    val startTime: Long,
    val endTime: Long,
    val stageEndMs: Long,
    val countdownTargetMs: Long,
    /** 0..100，映射至 3 段 ProgressStyle：[25 准备签到, 55 进行中, 20 临近签退] */
    val progress: Int,
    val shortChipText: String,
    val title: String,
    val body: String,
)

/** 纯计算：为已通过报名的活动生成「签到前 15 分钟 / 开始时签到 / 结束前 10 分钟签退」三级强提醒节点与灵动岛实时状态 */
object EktaReminderPlanner {
    const val PRE_SIGN_IN_LEAD_MS = 15 * 60_000L
    const val SIGN_OUT_LEAD_MS = 10 * 60_000L
    /** 持续超过 24 小时的长周期/线上活动仅在临近开始或临近结束时提醒，避免持续整周误报 */
    const val LONG_ACTIVITY_THRESHOLD_MS = 24 * 3_600_000L
    const val URGENT_BANNER_WINDOW_MS = 2 * 3_600_000L
    /** 长周期/无结束时间活动在开场后的灵动岛停留上限（30 分钟），避免常驻整周 */
    const val LONG_LIVE_START_WINDOW_MS = 30 * 60_000L
    const val IN_PROGRESS_REFRESH_MS = 5 * 60_000L

    fun buildTriggers(
        activities: List<EktaMyActivity>,
        ignoredIds: Set<Long> = emptySet(),
    ): List<EktaReminderTrigger> {
        val out = ArrayList<EktaReminderTrigger>()
        activities.forEach { act ->
            if (act.id in ignoredIds) return@forEach
            if (!act.eligibleForSignReminder) return@forEach
            if (act.startTime > 0L) {
                val preAt = act.startTime - PRE_SIGN_IN_LEAD_MS
                if (preAt > 0L) {
                    out += EktaReminderTrigger(
                        key = "${act.id}:${EktaReminderKind.PRE_SIGN_IN.tag}:${preAt}",
                        activityId = act.id,
                        activityName = act.name,
                        address = act.address,
                        kind = EktaReminderKind.PRE_SIGN_IN,
                        triggerAt = preAt,
                        startTime = act.startTime,
                        endTime = act.endTime,
                    )
                }
                out += EktaReminderTrigger(
                    key = "${act.id}:${EktaReminderKind.SIGN_IN_NOW.tag}:${act.startTime}",
                    activityId = act.id,
                    activityName = act.name,
                    address = act.address,
                    kind = EktaReminderKind.SIGN_IN_NOW,
                    triggerAt = act.startTime,
                    startTime = act.startTime,
                    endTime = act.endTime,
                )
            }
            if (act.endTime > act.startTime + SIGN_OUT_LEAD_MS && act.endTime > 0L) {
                val outAt = act.endTime - SIGN_OUT_LEAD_MS
                out += EktaReminderTrigger(
                    key = "${act.id}:${EktaReminderKind.SIGN_OUT_SOON.tag}:${outAt}",
                    activityId = act.id,
                    activityName = act.name,
                    address = act.address,
                    kind = EktaReminderKind.SIGN_OUT_SOON,
                    triggerAt = outAt,
                    startTime = act.startTime,
                    endTime = act.endTime,
                )
            }
        }
        return out.sortedBy { it.triggerAt }
    }

    /**
     * 页内强提醒横幅筛选（防长周期线上活动误报）：
     * - 忽略已被用户手动忽略的活动；
     * - 常规活动（时长 ≤ 24h）：开始前 24 小时内或进行中均提醒；
     * - 长周期/多日活动（时长 > 24h，如线上答题、长期志愿）：仅在开始前 2 小时内、刚开场 2 小时内、或距结束 2 小时内提醒。
     */
    fun urgentBannerActivities(
        activities: List<EktaMyActivity>,
        nowMs: Long,
        ignoredIds: Set<Long> = emptySet(),
    ): List<EktaMyActivity> = activities.filter { act ->
        if (act.id in ignoredIds) return@filter false
        if (!act.needsSignReminder(nowMs)) return@filter false
        val duration = (act.endTime - act.startTime).coerceAtLeast(0L)
        if (duration <= LONG_ACTIVITY_THRESHOLD_MS) {
            act.startTime <= nowMs + LONG_ACTIVITY_THRESHOLD_MS
        } else {
            val nearStart = nowMs in (act.startTime - URGENT_BANNER_WINDOW_MS)..(act.startTime + URGENT_BANNER_WINDOW_MS)
            val nearEnd = nowMs in (act.endTime - URGENT_BANNER_WINDOW_MS)..act.endTime
            nearStart || nearEnd
        }
    }.sortedBy { it.startTime }

    fun nextTrigger(
        activities: List<EktaMyActivity>,
        nowMs: Long,
        firedKeys: Set<String> = emptySet(),
        ignoredIds: Set<Long> = emptySet(),
    ): EktaReminderTrigger? = buildTriggers(activities, ignoredIds)
        .firstOrNull { it.triggerAt > nowMs && it.key !in firedKeys }

    /** 计算当前处于强提醒灵动岛窗口内的二课活动实时状态（自动过滤已忽略活动、已关闭阶段及长周期中段）。 */
    fun resolveLiveIslands(
        activities: List<EktaMyActivity>,
        nowMs: Long,
        ignoredIds: Set<Long> = emptySet(),
        dismissedStageKeys: Set<String> = emptySet(),
    ): List<EktaLiveIsland> {
        val out = ArrayList<EktaLiveIsland>()
        val fmt = SimpleDateFormat("HH:mm", Locale.CHINA)

        for (act in activities) {
            if (act.id in ignoredIds) continue
            if (!act.eligibleForSignReminder) continue
            if (act.startTime <= 0L) continue

            val hasValidEnd = act.endTime > act.startTime
            val duration = (act.endTime - act.startTime).coerceAtLeast(0L)
            val isLong = duration > LONG_ACTIVITY_THRESHOLD_MS
            val timeRange = if (hasValidEnd) {
                "${fmt.format(Date(act.startTime))}–${fmt.format(Date(act.endTime))}"
            } else ""

            val details = listOf(act.name, act.address, timeRange).filter { it.isNotBlank() }.joinToString(" · ")
            val live: EktaLiveIsland? = when {
                // 3) 结束前 10 分钟：签退冲刺阶段（80..100）
                hasValidEnd && act.endTime > act.startTime + SIGN_OUT_LEAD_MS &&
                    nowMs in (act.endTime - SIGN_OUT_LEAD_MS) until act.endTime -> {
                    val outAt = act.endTime - SIGN_OUT_LEAD_MS
                    val remainingMs = (act.endTime - nowMs).coerceAtLeast(1L)
                    val minsLeft = ((remainingMs + 59_999L) / 60_000L).toInt().coerceIn(1, 10)
                    val elapsed = (SIGN_OUT_LEAD_MS - remainingMs).coerceIn(0L, SIGN_OUT_LEAD_MS)
                    val progress = (80 + ((elapsed * 20L) / SIGN_OUT_LEAD_MS).toInt()).coerceIn(80, 100)
                    EktaLiveIsland(
                        activityId = act.id,
                        activityName = act.name,
                        address = act.address,
                        kind = EktaReminderKind.SIGN_OUT_SOON,
                        stageKey = "${act.id}:${EktaReminderKind.SIGN_OUT_SOON.tag}:${act.endTime}",
                        milestoneTriggerKey = "${act.id}:${EktaReminderKind.SIGN_OUT_SOON.tag}:$outAt",
                        startTime = act.startTime,
                        endTime = act.endTime,
                        stageEndMs = act.endTime,
                        countdownTargetMs = act.endTime,
                        progress = progress,
                        shortChipText = "${minsLeft}分签退",
                        title = "请确认签退 · 距结束 ${minsLeft} 分钟",
                        body = details,
                    )
                }

                // 1) 开始前 15 分钟：准备签到阶段（0..25）
                nowMs in (act.startTime - PRE_SIGN_IN_LEAD_MS) until act.startTime -> {
                    val preAt = act.startTime - PRE_SIGN_IN_LEAD_MS
                    val remainingMs = (act.startTime - nowMs).coerceAtLeast(1L)
                    val minsLeft = ((remainingMs + 59_999L) / 60_000L).toInt().coerceIn(1, 15)
                    val elapsed = (PRE_SIGN_IN_LEAD_MS - remainingMs).coerceIn(0L, PRE_SIGN_IN_LEAD_MS)
                    val progress = ((elapsed * 25L) / PRE_SIGN_IN_LEAD_MS).toInt().coerceIn(0, 25)
                    EktaLiveIsland(
                        activityId = act.id,
                        activityName = act.name,
                        address = act.address,
                        kind = EktaReminderKind.PRE_SIGN_IN,
                        stageKey = "${act.id}:${EktaReminderKind.PRE_SIGN_IN.tag}:${act.startTime}",
                        milestoneTriggerKey = "${act.id}:${EktaReminderKind.PRE_SIGN_IN.tag}:$preAt",
                        startTime = act.startTime,
                        endTime = act.endTime,
                        stageEndMs = act.startTime,
                        countdownTargetMs = act.startTime,
                        progress = progress,
                        shortChipText = "二课${minsLeft}分",
                        title = "准备签到 · ${minsLeft} 分钟后开始",
                        body = details,
                    )
                }

                // 2) 已开场 / 进行中：立即签到阶段（25..80；长周期活动仅开场 30 分钟内展示）
                else -> {
                    val signInWindowEnd = when {
                        isLong -> act.startTime + LONG_LIVE_START_WINDOW_MS
                        hasValidEnd && act.endTime > act.startTime + SIGN_OUT_LEAD_MS -> act.endTime - SIGN_OUT_LEAD_MS
                        hasValidEnd -> act.endTime
                        else -> act.startTime + LONG_LIVE_START_WINDOW_MS
                    }
                    if (nowMs in act.startTime until signInWindowEnd) {
                        val span = (signInWindowEnd - act.startTime).coerceAtLeast(1L)
                        val elapsed = (nowMs - act.startTime).coerceIn(0L, span)
                        val progress = (25 + ((elapsed * 55L) / span).toInt()).coerceIn(25, 80)
                        EktaLiveIsland(
                            activityId = act.id,
                            activityName = act.name,
                            address = act.address,
                            kind = EktaReminderKind.SIGN_IN_NOW,
                            stageKey = "${act.id}:${EktaReminderKind.SIGN_IN_NOW.tag}:${act.startTime}",
                            milestoneTriggerKey = "${act.id}:${EktaReminderKind.SIGN_IN_NOW.tag}:${act.startTime}",
                            startTime = act.startTime,
                            endTime = act.endTime,
                            stageEndMs = signInWindowEnd,
                            countdownTargetMs = if (!isLong && hasValidEnd) act.endTime else 0L,
                            progress = progress,
                            shortChipText = "二课签到",
                            title = "请立即签到 · 活动已开始",
                            body = details,
                        )
                    } else {
                        null
                    }
                }
            }

            if (live != null && live.stageKey !in dismissedStageKeys) {
                out += live
            }
        }
        return out.sortedBy { it.startTime }
    }

    /** 统一计算下一次精确闹钟时刻：在「未来提醒里程碑」与「活跃灵动岛进度刷新/结束撤回」间取最早时刻。 */
    fun nextScheduleAt(
        activities: List<EktaMyActivity>,
        nowMs: Long,
        firedKeys: Set<String> = emptySet(),
        ignoredIds: Set<Long> = emptySet(),
        dismissedStageKeys: Set<String> = emptySet(),
    ): Long? {
        val candidates = ArrayList<Long>()
        nextTrigger(activities, nowMs, firedKeys, ignoredIds)?.triggerAt?.let { candidates += it }

        val activeLives = resolveLiveIslands(activities, nowMs, ignoredIds, dismissedStageKeys)
        for (live in activeLives) {
            val nextTick = when (live.kind) {
                EktaReminderKind.PRE_SIGN_IN, EktaReminderKind.SIGN_OUT_SOON -> {
                    val nextMinute = (nowMs / 60_000L + 1L) * 60_000L + 1_000L
                    minOf(nextMinute, live.stageEndMs + 1_000L)
                }
                EktaReminderKind.SIGN_IN_NOW -> {
                    minOf(nowMs + IN_PROGRESS_REFRESH_MS, live.stageEndMs + 1_000L)
                }
            }
            if (nextTick > nowMs) candidates += nextTick
        }
        return candidates.minOrNull()
    }
}

/**
 * 第二课堂签到 / 签退防违约强提醒闹钟与灵动岛：
 * - 使用 AlarmManager 精确闹钟 + IMPORTANCE_HIGH 强提醒通知渠道（长震动 + 提示音 + 锁屏可见）
 * - Android 16+ 通过原生 Live Updates 展示三阶段灵动岛进度胶囊，低版本自动降级为常驻 Ongoing 进度通知
 * - 每次拉取已报名活动、报名成功、取消报名、忽略活动或应用回到前台时自动同步并重排
 */
object EktaReminders {
    const val CHANNEL_ID = "ekta_signin_urgent"
    const val ACTION_OPEN_EKTA = "top.kiespro.stdu.OPEN_EKTA"
    const val ACTION_DISMISS_LIVE = "top.kiespro.stdu.EKTA_LIVE_DISMISS"
    const val EXTRA_ACTIVITY_ID = "top.kiespro.stdu.EXTRA_EKTA_ACTIVITY_ID"
    const val EXTRA_STAGE_KEY = "top.kiespro.stdu.EXTRA_EKTA_STAGE_KEY"

    private const val RC_ALARM = 7401
    private const val RC_NOTIFY = 7402
    private const val RC_DISMISS_BASE = 7450
    private const val NOTIFY_BASE_ID = 7410
    private val VIBRATE_PATTERN = longArrayOf(0L, 500L, 180L, 500L, 180L, 700L)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun liveTag(activityId: Long) = "ekta:$activityId"

    fun reschedule(context: Context, activities: List<EktaMyActivity>? = null) {
        syncAndReschedule(context, activities, allowAlert = false)
    }

    fun requestSyncIfLoggedIn(context: Context) {
        val app = context.applicationContext
        scope.launch {
            try {
                syncIfLoggedIn(app)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    fun syncIfLoggedIn(context: Context) {
        val app = context.applicationContext
        val store = EktaStore(app)
        if (!store.isLoggedIn()) return
        syncAndReschedule(app, activities = null, allowAlert = false)
    }

    @Synchronized
    internal fun syncAndReschedule(
        context: Context,
        activities: List<EktaMyActivity>? = null,
        allowAlert: Boolean,
    ) {
        val app = context.applicationContext
        val store = EktaStore(app)
        if (!store.isLoggedIn() || !store.reminderEnabled()) {
            cancel(app)
            return
        }

        val list = activities ?: store.loadMyActivities()
        val now = System.currentTimeMillis()
        val firedKeys = store.firedReminderKeys()
        val ignoredIds = store.ignoredReminderIds()
        val dismissedStages = store.dismissedLiveStageKeys()

        val activeLives = EktaReminderPlanner.resolveLiveIslands(list, now, ignoredIds, dismissedStages)
        val activeIds = activeLives.mapTo(HashSet()) { it.activityId }

        // 撤回已结束、已被忽略或已被用户关闭阶段的旧灵动岛
        val prevIds = store.activeLiveActivityIds()
        for (staleId in prevIds) {
            if (staleId !in activeIds) {
                LiveUpdates.cancel(app, NOTIFY_BASE_ID, liveTag(staleId))
            }
        }

        val newlyFired = ArrayList<String>()
        val notifyAllowed = canNotify(app)
        if (activeLives.isNotEmpty() && notifyAllowed) {
            ensureChannel(app)
            for (live in activeLives) {
                val alreadyFired = live.milestoneTriggerKey in firedKeys
                val silent = alreadyFired || !allowAlert
                val posted = postLiveIsland(app, live, silentUpdate = silent, nowMs = now)
                if (posted && !alreadyFired) {
                    newlyFired += live.milestoneTriggerKey
                }
            }
            store.setActiveLiveActivityIds(activeIds)
        } else {
            cancelActiveLiveNotifications(app, store)
        }

        if (newlyFired.isNotEmpty()) {
            store.markRemindersFired(newlyFired)
        }

        // 始终单独保留最近一次签到或签退节点，分钟刷新延误不会覆盖它。
        val fired = firedKeys + newlyFired
        val milestone = EktaReminderPlanner.nextTrigger(list, now, fired, ignoredIds)?.triggerAt
        LiveAlarms.schedule(app, alarmIntent(app), milestone)
        val refresh = if (notifyAllowed && activeLives.isNotEmpty()) {
            EktaReminderPlanner.nextScheduleAt(list, now, fired, ignoredIds, dismissedStages)
                ?.takeIf { milestone == null || it < milestone }
        } else null
        LiveAlarms.schedule(app, alarmIntent(app, refresh = true), refresh, wake = false)
    }

    fun dismissStage(context: Context, activityId: Long, stageKey: String) {
        val app = context.applicationContext
        val store = EktaStore(app)
        // 超时撤回或延迟到达的旧按钮不能关闭下一阶段的同一条通知。
        val current = EktaReminderPlanner.resolveLiveIslands(store.loadMyActivities(), System.currentTimeMillis())
        if (current.none { it.activityId == activityId && it.stageKey == stageKey }) return
        if (stageKey.isNotBlank()) {
            store.markLiveStageDismissed(stageKey)
        }
        if (activityId > 0L) {
            LiveUpdates.cancel(app, NOTIFY_BASE_ID, liveTag(activityId))
            store.setActiveLiveActivityIds(store.activeLiveActivityIds() - activityId)
        }
        syncAndReschedule(app, activities = null, allowAlert = false)
    }

    fun cancel(context: Context) {
        val app = context.applicationContext
        LiveAlarms.schedule(app, alarmIntent(app), null)
        LiveAlarms.schedule(app, alarmIntent(app, refresh = true), null)
        cancelActiveLiveNotifications(app, EktaStore(app))
    }

    private fun cancelActiveLiveNotifications(context: Context, store: EktaStore) {
        val activeIds = store.activeLiveActivityIds()
        for (id in activeIds) {
            LiveUpdates.cancel(context, NOTIFY_BASE_ID, liveTag(id))
        }
        if (activeIds.isNotEmpty()) {
            store.setActiveLiveActivityIds(emptySet())
        }
    }

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val soundUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val channel = NotificationChannel(
            CHANNEL_ID,
            "第二课堂签到/签退强提醒",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "已报名第二课堂活动开始前与结束前的防违约强提醒（响铃、长震动、横幅弹出、灵动岛进度）"
            enableVibration(true)
            vibrationPattern = VIBRATE_PATTERN
            enableLights(true)
            setSound(soundUri, attrs)
            lockscreenVisibility = NotificationCompat.VISIBILITY_PUBLIC
            setShowBadge(true)
        }
        manager.createNotificationChannel(channel)
    }

    fun canNotify(context: Context): Boolean = LiveUpdates.canPostNotifications(context)

    private fun postLiveIsland(
        context: Context,
        live: EktaLiveIsland,
        silentUpdate: Boolean,
        nowMs: Long,
    ): Boolean {
        val payload = LiveUpdates.Payload(
            channelId = CHANNEL_ID,
            title = live.title,
            body = live.body,
            subText = "第二课堂 · 防违约",
            shortChipText = live.shortChipText,
            progress = live.progress,
            track = LiveUpdates.Track.EKTA,
            countdownTargetMs = live.countdownTargetMs,
            expiresAtMs = live.stageEndMs,
            category = Notification.CATEGORY_ALARM,
            priorityCompat = NotificationCompat.PRIORITY_MAX,
            vibratePattern = VIBRATE_PATTERN,
            silentUpdate = silentUpdate,
            contentIntent = openEktaIntent(context),
            dismissIntent = dismissLiveIntent(context, live.activityId, live.stageKey),
            dismissLabel = "关闭",
            actionLabel = "打开二课",
            actionIntent = openEktaIntent(context),
        )
        return LiveUpdates.post(context, NOTIFY_BASE_ID, payload, nowMs, liveTag(live.activityId))
    }

    private fun openEktaIntent(context: Context): PendingIntent {
        val openIntent = Intent(context, MainActivity::class.java).apply {
            action = ACTION_OPEN_EKTA
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        return PendingIntent.getActivity(
            context,
            RC_NOTIFY,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun dismissLiveIntent(
        context: Context,
        activityId: Long,
        stageKey: String,
    ): PendingIntent = PendingIntent.getBroadcast(
        context,
        RC_DISMISS_BASE,
        Intent(context, EktaReminderReceiver::class.java)
            .setAction(ACTION_DISMISS_LIVE)
            .setData(android.net.Uri.fromParts("ekta", stageKey, null))
            .putExtra(EXTRA_ACTIVITY_ID, activityId)
            .putExtra(EXTRA_STAGE_KEY, stageKey),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun alarmIntent(context: Context, refresh: Boolean = false): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            if (refresh) RC_ALARM + 10 else RC_ALARM,
            Intent(context, EktaReminderReceiver::class.java)
                .setAction(EktaReminderReceiver.ACTION_TICK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
}

class EktaReminderReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_TICK = "top.kiespro.stdu.EKTA_REMINDER_TICK"
    }

    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        if (intent.action == EktaReminders.ACTION_DISMISS_LIVE) {
            val activityId = intent.getLongExtra(EktaReminders.EXTRA_ACTIVITY_ID, 0L)
            val stageKey = intent.getStringExtra(EktaReminders.EXTRA_STAGE_KEY).orEmpty()
            EktaReminders.dismissStage(app, activityId, stageKey)
            return
        }
        val store = EktaStore(app)
        if (!store.isLoggedIn() || !store.reminderEnabled()) {
            EktaReminders.cancel(app)
            return
        }
        val activities = store.loadMyActivities()
        val allowAlert = intent.action == ACTION_TICK
        EktaReminders.syncAndReschedule(app, activities, allowAlert = allowAlert)
    }
}
