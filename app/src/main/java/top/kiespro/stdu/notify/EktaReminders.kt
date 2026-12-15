package top.kiespro.stdu.notify

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import top.kiespro.stdu.MainActivity
import top.kiespro.stdu.R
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
) {
    val title: String
        get() = when (kind) {
            EktaReminderKind.PRE_SIGN_IN -> "第二课堂 15 分钟后开始 · 准备签到"
            EktaReminderKind.SIGN_IN_NOW -> "【防违约】第二课堂已开始 · 请立即签到！"
            EktaReminderKind.SIGN_OUT_SOON -> "【防违约】活动即将结束 · 别忘扫码签退！"
        }

    val body: String
        get() {
            val loc = if (address.isNotBlank()) "（$address）" else ""
            val fmt = SimpleDateFormat("HH:mm", Locale.CHINA)
            val timeRange = if (startTime > 0L && endTime > 0L) {
                "${fmt.format(Date(startTime))}–${fmt.format(Date(endTime))}"
            } else ""
            return when (kind) {
                EktaReminderKind.PRE_SIGN_IN ->
                    "「$activityName」$loc 将于 $timeRange 举行，请提前到场并打开铁大通扫码签到，未签到不计学时且会扣诚信分。"
                EktaReminderKind.SIGN_IN_NOW ->
                    "「$activityName」$loc 现已开始！请立即打开铁大通「第二课堂 → 扫码签到」，漏签将记违约并扣除诚信值。"
                EktaReminderKind.SIGN_OUT_SOON ->
                    "「$activityName」$loc 距结束不足 10 分钟！若活动要求签退，请立即扫码签退，漏签退同样会记违约且不算学时。"
            }
        }
}

/** 纯计算：为已通过报名的活动生成「签到前 15 分钟 / 开始时签到 / 结束前 10 分钟签退」三级强提醒节点 */
object EktaReminderPlanner {
    const val PRE_SIGN_IN_LEAD_MS = 15 * 60_000L
    const val SIGN_OUT_LEAD_MS = 10 * 60_000L
    const val DUE_WINDOW_MS = 90_000L
    /** 持续超过 24 小时的长周期/线上活动仅在临近开始或临近结束时提醒，避免持续整周误报 */
    const val LONG_ACTIVITY_THRESHOLD_MS = 24 * 3_600_000L
    const val URGENT_BANNER_WINDOW_MS = 2 * 3_600_000L

    fun buildTriggers(
        activities: List<EktaMyActivity>,
        ignoredIds: Set<Long> = emptySet(),
    ): List<EktaReminderTrigger> {
        val out = ArrayList<EktaReminderTrigger>()
        activities.forEach { act ->
            if (act.id in ignoredIds) return@forEach
            if (act.applyStatus != 2 || act.status !in setOf(5, 6, 7)) return@forEach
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

    fun dueTriggers(
        activities: List<EktaMyActivity>,
        nowMs: Long,
        firedKeys: Set<String> = emptySet(),
        ignoredIds: Set<Long> = emptySet(),
    ): List<EktaReminderTrigger> = buildTriggers(activities, ignoredIds).filter {
        it.key !in firedKeys &&
            it.triggerAt <= nowMs + DUE_WINDOW_MS &&
            it.triggerAt >= nowMs - 20 * 60_000L &&
            (it.endTime <= 0L || it.endTime >= nowMs - 5 * 60_000L)
    }
}

/**
 * 第二课堂签到 / 签退防违约强提醒闹钟：
 * - 使用 AlarmManager 精确闹钟 + IMPORTANCE_HIGH 强提醒通知渠道（长震动 + 提示音 + 锁屏可见）
 * - 每次拉取已报名活动、报名成功或取消报名后自动整批重排
 */
object EktaReminders {
    const val CHANNEL_ID = "ekta_signin_urgent"
    const val ACTION_OPEN_EKTA = "top.kiespro.stdu.OPEN_EKTA"

    private const val RC_ALARM = 7401
    private const val RC_NOTIFY = 7402
    private const val NOTIFY_BASE_ID = 7410

    fun reschedule(context: Context, activities: List<EktaMyActivity>? = null) {
        val app = context.applicationContext
        val am = app.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pi = alarmIntent(app)
        am.cancel(pi)

        val store = EktaStore(app)
        if (!store.isLoggedIn() || !store.reminderEnabled()) return
        val list = activities ?: store.loadMyActivities()
        val now = System.currentTimeMillis()
        val next = EktaReminderPlanner.nextTrigger(
            list,
            now,
            store.firedReminderKeys(),
            store.ignoredReminderIds(),
        ) ?: return
        runCatching {
            val exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
            if (exact) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.triggerAt, pi)
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.triggerAt, pi)
            }
        }
    }

    fun cancel(context: Context) {
        val app = context.applicationContext
        val am = app.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        am.cancel(alarmIntent(app))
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
            description = "已报名第二课堂活动开始前与结束前的防违约强提醒（响铃、长震动、横幅弹出）"
            enableVibration(true)
            vibrationPattern = longArrayOf(0L, 500L, 180L, 500L, 180L, 700L)
            enableLights(true)
            setSound(soundUri, attrs)
            lockscreenVisibility = NotificationCompat.VISIBILITY_PUBLIC
            setShowBadge(true)
        }
        manager.createNotificationChannel(channel)
    }

    fun canNotify(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    fun notifyTriggers(context: Context, due: List<EktaReminderTrigger>) {
        if (due.isEmpty() || !canNotify(context)) return
        ensureChannel(context)
        val openIntent = Intent(context, MainActivity::class.java).apply {
            action = ACTION_OPEN_EKTA
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pending = PendingIntent.getActivity(
            context,
            RC_NOTIFY,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        due.forEachIndexed { idx, trigger ->
            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_notice)
                .setContentTitle(trigger.title)
                .setContentText(trigger.body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(trigger.body))
                .setContentIntent(pending)
                .setAutoCancel(true)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setDefaults(NotificationCompat.DEFAULT_LIGHTS)
                .setVibrate(longArrayOf(0L, 500L, 180L, 500L, 180L, 700L))
                .build()
            val notifyId = NOTIFY_BASE_ID + ((trigger.activityId.toInt() and 0xFF) * 3) + idx
            runCatching { NotificationManagerCompat.from(context).notify(notifyId, notification) }
        }
    }

    private fun alarmIntent(context: Context): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            RC_ALARM,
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
        val store = EktaStore(app)
        if (!store.isLoggedIn() || !store.reminderEnabled()) return
        val activities = store.loadMyActivities()
        if (intent.action != ACTION_TICK) {
            EktaReminders.reschedule(app, activities)
            return
        }
        val now = System.currentTimeMillis()
        val due = EktaReminderPlanner.dueTriggers(
            activities,
            now,
            store.firedReminderKeys(),
            store.ignoredReminderIds(),
        )
        if (due.isNotEmpty()) {
            EktaReminders.notifyTriggers(app, due)
            store.markRemindersFired(due.map { it.key })
        }
        EktaReminders.reschedule(app, activities)
    }
}
