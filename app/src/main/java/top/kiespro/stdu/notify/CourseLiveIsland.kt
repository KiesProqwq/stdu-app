package top.kiespro.stdu.notify

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import top.kiespro.stdu.data.academic.ScheduleCache
import top.kiespro.stdu.data.academic.TermCalculator
import top.kiespro.stdu.data.academic.TermSpec
import top.kiespro.stdu.data.local.SettingsStore
import top.kiespro.stdu.data.model.CourseBlock
import top.kiespro.stdu.data.model.PeriodTime
import top.kiespro.stdu.widget.WidgetClicks
import top.kiespro.stdu.widget.WidgetText
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class ActiveCourseIsland(
    val occurrenceKey: String,
    val courseKey: String,
    val displayName: String,
    val place: String,
    val startText: String,
    val endText: String,
    val startMs: Long,
    val endMs: Long,
    val minutesLeft: Int,
    /** 0..100，随课前 20 分钟流逝线性递增 */
    val progress: Int,
    val shortChipText: String,
)

data class CourseLivePlan(
    val active: ActiveCourseIsland?,
    val nextAlarmAtMs: Long?,
    val wakeAtMs: Long? = nextAlarmAtMs,
    val nextReminderAtMs: Long? = null,
)

/**
 * 纯计算：定位当前是否处于某门课的「上课前 20 分钟」窗口，并计算下一次唤醒时刻。
 * 窗口外零轮询，直接对齐下一门课的 T-20min；窗口内按整分钟推进进度，到点自动收起。
 */
object CourseLiveIslandPlanner {

    const val LEAD_MS = 20 * 60_000L
    private const val LOOKAHEAD_DAYS = 7L

    fun resolve(
        courses: List<CourseBlock>,
        periodTimes: List<PeriodTime>,
        termStart: LocalDate,
        termWeeks: Int,
        nameOverrides: Map<String, String> = emptyMap(),
        nowMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        dismissedKeys: Set<String> = emptySet(),
    ): CourseLivePlan {
        if (courses.isEmpty() || periodTimes.isEmpty() || termWeeks <= 0) {
            return CourseLivePlan(active = null, nextAlarmAtMs = null)
        }

        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        val byPeriod = periodTimes.associateBy { it.period }

        val activeCandidates = ArrayList<ActiveCourseIsland>()
        var upcoming: Long? = null

        for (offset in 0L..LOOKAHEAD_DAYS) {
            val date = today.plusDays(offset)
            if (date.isBefore(termStart)) continue
            val week = TermCalculator.weekOf(termStart, date)
            if (week !in 1..termWeeks) continue

            val dow = date.dayOfWeek.value
            for (course in courses) {
                if (course.dayOfWeek != dow || week !in course.weeks) continue
                val st = byPeriod[course.startPeriod] ?: periodTimes.getOrNull(course.startPeriod - 1) ?: continue
                val en = byPeriod[course.endPeriod] ?: periodTimes.getOrNull(course.endPeriod - 1) ?: continue

                val startMs = date.atTime(st.startHour, st.startMinute).atZone(zone).toInstant().toEpochMilli()
                val endMs = date.atTime(en.endHour, en.endMinute).atZone(zone).toInstant().toEpochMilli()
                val occurrenceKey = "$date|${course.stableKey}|$startMs"
                if (occurrenceKey in dismissedKeys) continue

                val windowStartMs = startMs - LEAD_MS
                if (nowMs in windowStartMs until startMs) {
                    val remainingMs = (startMs - nowMs).coerceAtLeast(1L)
                    val minutesLeft = ((remainingMs + 59_999L) / 60_000L).toInt().coerceIn(1, 20)
                    val elapsedMs = (LEAD_MS - remainingMs).coerceIn(0L, LEAD_MS)
                    val progress = ((elapsedMs * 100L) / LEAD_MS).toInt().coerceIn(0, 100)
                    val cleaned = WidgetText.cleanName(course.name)
                    activeCandidates += ActiveCourseIsland(
                        occurrenceKey = occurrenceKey,
                        courseKey = course.stableKey,
                        displayName = WidgetText.shortName(cleaned, nameOverrides),
                        place = WidgetText.abbrRoom(course.place),
                        startText = st.startText(),
                        endText = en.endText(),
                        startMs = startMs,
                        endMs = endMs,
                        minutesLeft = minutesLeft,
                        progress = progress,
                        shortChipText = "${minutesLeft}分后",
                    )
                } else if (windowStartMs > nowMs) {
                    if (upcoming == null || windowStartMs < upcoming) {
                        upcoming = windowStartMs
                    }
                }
            }
        }

        val active = activeCandidates.minWithOrNull(compareBy({ it.startMs }, { it.displayName }))
        val nextAlarmAtMs = if (active != null) {
            val nextMinute = (nowMs / 60_000L + 1L) * 60_000L + 1_000L
            minOf(nextMinute, active.startMs + 1_000L)
        } else {
            upcoming ?: nextDailyCheckIfTermNotEnded(today, termStart, termWeeks, zone)
        }
        val wakeAt = if (active == null) nextAlarmAtMs else {
            val warning = active.startMs - 5 * 60_000L
            val boundary = if (warning > nowMs) warning else active.startMs + 1_000L
            minOf(boundary, upcoming ?: boundary)
        }
        // 同一时间仅展示一门课。若窗口重叠，等前一门开课后再切换，不为静默更新设置闹钟。
        val reminder = upcoming?.takeIf { active == null || it >= active.startMs }
        return CourseLivePlan(active, nextAlarmAtMs, wakeAt, reminder)
    }

    private fun nextDailyCheckIfTermNotEnded(
        today: LocalDate,
        termStart: LocalDate,
        termWeeks: Int,
        zone: ZoneId,
    ): Long? {
        val termEndExclusive = termStart.plusWeeks(termWeeks.toLong())
        if (!today.isBefore(termEndExclusive)) return null
        return today.plusDays(1).atTime(0, 5).atZone(zone).toInstant().toEpochMilli()
    }
}

private class CourseLiveStateStore(context: Context) {
    private val prefs = context.getSharedPreferences("course_live_island", Context.MODE_PRIVATE)

    fun lastAlertedKey(): String = prefs.getString(KEY_LAST_ALERTED, "").orEmpty()

    fun setLastAlertedKey(key: String) {
        prefs.edit().putString(KEY_LAST_ALERTED, key).apply()
    }

    fun dismissedKeys(): Set<String> =
        prefs.getStringSet(KEY_DISMISSED, emptySet()).orEmpty().toSet()

    fun markDismissed(key: String) {
        if (key.isBlank()) return
        val merged = (dismissedKeys() + key).toList().takeLast(24).toSet()
        prefs.edit().putStringSet(KEY_DISMISSED, merged).apply()
    }

    fun clear() {
        prefs.edit().clear().apply()
    }

    private companion object {
        const val KEY_LAST_ALERTED = "last_alerted_key"
        const val KEY_DISMISSED = "dismissed_keys"
    }
}

/**
 * 上课前 20 分钟灵动岛调度器：
 * - Android 16+：原生 Live Updates（状态栏胶囊 + ProgressStyle 进度 + 锁屏倒计时）；
 * - Android 15 及以下：降级为常驻 Ongoing 进度通知；
 * - 窗口外仅排下一次 T-20min 精确闹钟，窗口内按分钟静音刷新进度，开课即自动撤回。
 */
object CourseLiveIsland {

    const val CHANNEL_ID = "course_live_island"
    const val ACTION_TICK = "top.kiespro.stdu.COURSE_LIVE_TICK"
    const val ACTION_DISMISS = "top.kiespro.stdu.COURSE_LIVE_DISMISS"
    const val EXTRA_OCCURRENCE_KEY = "top.kiespro.stdu.EXTRA_COURSE_OCCURRENCE_KEY"

    private const val NOTIFY_ID = 7501
    private const val RC_ALARM = 7502
    private const val RC_DISMISS = 7503
    private const val RC_BOUNDARY = 7504
    private const val RC_REFRESH = 7512

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun requestSync(context: Context) {
        val app = context.applicationContext
        scope.launch {
            try {
                syncNow(app)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    fun launchForReceiver(
        context: Context,
        intent: Intent,
        pendingResult: BroadcastReceiver.PendingResult,
    ) {
        val app = context.applicationContext
        scope.launch {
            try {
                try {
                    if (intent.action == ACTION_DISMISS) {
                        val key = intent.getStringExtra(EXTRA_OCCURRENCE_KEY).orEmpty()
                        dismissNow(app, key)
                    } else {
                        syncNow(app)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "课前 20 分钟灵动岛",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "上课前 20 分钟在灵动岛或常驻进度通知中显示课程倒计时与教室"
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private val syncMutex = Mutex()

    suspend fun syncNow(context: Context) = syncMutex.withLock { syncLocked(context) }

    private suspend fun syncLocked(context: Context) {
        val app = context.applicationContext
        val settings = runCatching { SettingsStore(app).first() }.getOrNull() ?: return
        if (!settings.courseLiveIslandEnabled) {
            cancel(app)
            return
        }
        val schedule = ScheduleCache(app).load()
        val allCourses = (schedule?.courses.orEmpty() + settings.customCourses.map { it.toCourseBlock() })
            .filter { it.stableKey !in settings.hiddenCourses }
        if (allCourses.isEmpty()) {
            cancel(app)
            return
        }

        val term = schedule?.let { TermSpec(it.xnm, it.term) } ?: TermCalculator.autoTerm()
        val termStart = settings.termStartFor(term)
        val now = System.currentTimeMillis()
        val stateStore = CourseLiveStateStore(app)
        val plan = CourseLiveIslandPlanner.resolve(
            courses = allCourses,
            periodTimes = settings.periodTimes(),
            termStart = termStart,
            termWeeks = settings.termWeeks,
            nameOverrides = settings.nameOverrides,
            nowMs = now,
            dismissedKeys = stateStore.dismissedKeys(),
        )

        val active = plan.active
        val canNotify = LiveUpdates.canPostNotifications(app)
        if (!canNotify) {
            cancel(app)
            return
        }
        if (active != null) {
            ensureChannel(app)
            val silent = stateStore.lastAlertedKey() == active.occurrenceKey
            val title = if (active.place.isNotBlank()) {
                "${active.displayName} · ${active.place}"
            } else {
                active.displayName
            }
            val body = "距上课还有 ${active.minutesLeft} 分钟（${active.startText}–${active.endText}）"
            val payload = LiveUpdates.Payload(
                channelId = CHANNEL_ID,
                title = title,
                body = body,
                subText = "课前提醒",
                shortChipText = active.shortChipText,
                progress = active.progress,
                track = LiveUpdates.Track.COURSE,
                countdownTargetMs = active.startMs,
                category = Notification.CATEGORY_REMINDER,
                priorityCompat = NotificationCompat.PRIORITY_HIGH,
                silentUpdate = silent,
                contentIntent = WidgetClicks.openCourse(app, active.courseKey),
                dismissIntent = dismissIntent(app, active.occurrenceKey),
                dismissLabel = "知道了",
            )
            if (LiveUpdates.post(app, NOTIFY_ID, payload, now) && !silent) {
                stateStore.setLastAlertedKey(active.occurrenceKey)
            }
        } else {
            LiveUpdates.cancel(app, NOTIFY_ID)
        }

        // 下一门课的提醒独立排程，即使本节的撤回广播延迟，也不影响下节课。
        LiveAlarms.schedule(app, alarmIntent(app), plan.nextReminderAtMs)
        val maintenance = plan.wakeAtMs?.takeUnless { it == plan.nextReminderAtMs }
        LiveAlarms.schedule(app, alarmIntent(app, RC_BOUNDARY), maintenance)
        val refresh = plan.nextAlarmAtMs?.takeIf { plan.wakeAtMs != null && it < plan.wakeAtMs }
        LiveAlarms.schedule(app, alarmIntent(app, RC_REFRESH), refresh, wake = false)
    }

    suspend fun dismissNow(context: Context, occurrenceKey: String) {
        val app = context.applicationContext
        if (occurrenceKey.isNotBlank()) {
            CourseLiveStateStore(app).markDismissed(occurrenceKey)
        }
        LiveUpdates.cancel(app, NOTIFY_ID)
        syncNow(app)
    }

    fun cancel(context: Context) {
        val app = context.applicationContext
        LiveAlarms.schedule(app, alarmIntent(app), null)
        LiveAlarms.schedule(app, alarmIntent(app, RC_BOUNDARY), null)
        LiveAlarms.schedule(app, alarmIntent(app, RC_REFRESH), null)
        LiveUpdates.cancel(app, NOTIFY_ID)
    }

    fun clearAndCancel(context: Context) {
        val app = context.applicationContext
        CourseLiveStateStore(app).clear()
        cancel(app)
    }

    private fun alarmIntent(context: Context, requestCode: Int = RC_ALARM): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            requestCode,
            Intent(context, CourseLiveIslandReceiver::class.java).setAction(ACTION_TICK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    private fun dismissIntent(context: Context, occurrenceKey: String): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            RC_DISMISS,
            Intent(context, CourseLiveIslandReceiver::class.java)
                .setAction(ACTION_DISMISS)
                .setData(android.net.Uri.fromParts("course", occurrenceKey, null))
                .putExtra(EXTRA_OCCURRENCE_KEY, occurrenceKey),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
}

class CourseLiveIslandReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val result = goAsync()
        CourseLiveIsland.launchForReceiver(context.applicationContext, intent, result)
    }
}
