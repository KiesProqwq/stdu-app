package top.kiespro.stdu.notify

import android.app.Notification
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import top.kiespro.stdu.MainActivity
import top.kiespro.stdu.data.ekta.EktaMyActivity
import top.kiespro.stdu.widget.WidgetClicks

/**
 * Debug 专用真机预览入口（不进入 release）：
 * adb shell am broadcast -n top.kiespro.stdu/.notify.LiveIslandDebugReceiver \
 *   -a top.kiespro.stdu.DEBUG_LIVE_ISLAND --es mode course|ekta_pre|ekta_in|ekta_out|clear [--ei mins 12] [--ei delaySeconds 45]
 */
class LiveIslandDebugReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        val mode = intent.getStringExtra("mode")?.lowercase()?.trim().orEmpty().ifBlank { "course" }
        val now = System.currentTimeMillis()
        val results = app.getSharedPreferences("debug_live_alarm", Context.MODE_PRIVATE)
        if (mode == "result") {
            report(results.getString("last", "no test").orEmpty())
            return
        }
        val delay = intent.getIntExtra("delaySeconds", 0).coerceIn(0, 300)
        if (delay > 0 || mode == "clear") {
            val due = now + delay * 1000L
            val alarm = PendingIntent.getBroadcast(
                app, 7598,
                Intent(app, LiveIslandDebugReceiver::class.java).setAction(ACTION_DEBUG)
                    .putExtra("mode", mode)
                    .putExtra("mins", intent.getIntExtra("mins", 12))
                    .putExtra("due", due),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            LiveAlarms.schedule(app, alarm, due.takeIf { delay > 0 })
            if (delay > 0) {
                val scheduled = "scheduled=$mode exact=${LiveAlarms.canScheduleExact(app)} due=$due"
                results.edit().putString("last", scheduled).apply()
                report(scheduled)
                return
            }
        }
        if (mode == "clear") {
            LiveUpdates.cancel(app, ID_COURSE)
            LiveUpdates.cancel(app, ID_EKTA)
            report("cleared")
            return
        }

        val delayMs = now - intent.getLongExtra("due", now)
        val canNotify = LiveUpdates.canPostNotifications(app)
        val canPromote = LiveUpdates.canPostPromotedLiveUpdates(app)
        if (!canNotify) {
            report("blocked: POST_NOTIFICATIONS not granted (sdk=${Build.VERSION.SDK_INT})")
            return
        }

        val (notifyId, payload) = when (mode) {
            "ekta_pre", "ekta_in", "ekta_out" -> {
                EktaReminders.ensureChannel(app)
                val mins = intent.getIntExtra("mins", -1)
                val minute = 60_000L
                val (start, end) = when (mode) {
                    "ekta_pre" -> {
                        val at = now + (if (mins < 0) 10 else mins.coerceIn(1, 15)) * minute
                        at to at + 120 * minute
                    }
                    "ekta_out" -> {
                        val at = now + (if (mins < 0) 6 else mins.coerceIn(1, 10)) * minute
                        at - 120 * minute to at
                    }
                    else -> now - 30 * minute to now + (if (mins < 0) 45 else mins.coerceIn(11, 180)) * minute
                }
                val activity = EktaMyActivity(
                    id = 1L, name = "校园志愿服务讲座", address = "大礼堂",
                    startTime = start, endTime = end, status = 6, applyStatus = 2,
                )
                ID_EKTA to ektaPayload(app, EktaReminderPlanner.resolveLiveIslands(listOf(activity), now).single())
            }
            else -> {
                CourseLiveIsland.ensureChannel(app)
                val mins = intent.getIntExtra("mins", 12).coerceIn(1, 20)
                val progress = (((20 - mins) * 100) / 20).coerceIn(0, 100)
                ID_COURSE to LiveUpdates.Payload(
                    channelId = CourseLiveIsland.CHANNEL_ID,
                    title = "高等数学 · 3教301",
                    body = "距上课还有 $mins 分钟（14:50–16:25）",
                    subText = "课前提醒",
                    shortChipText = "${mins}分后",
                    progress = progress,
                    track = LiveUpdates.Track.COURSE,
                    countdownTargetMs = now + mins * 60_000L,
                    category = Notification.CATEGORY_REMINDER,
                    priorityCompat = NotificationCompat.PRIORITY_HIGH,
                    silentUpdate = false,
                    contentIntent = WidgetClicks.openApp(app),
                    dismissIntent = clearIntent(app),
                    dismissLabel = "知道了",
                )
            }
        }

        val posted = LiveUpdates.post(app, notifyId, payload, now)
        val postedDelay = System.currentTimeMillis() - intent.getLongExtra("due", now)
        val result = "mode=$mode posted=$posted lateMs=$delayMs postedLateMs=$postedDelay canPromote=$canPromote"
        if (intent.hasExtra("due")) results.edit().putString("last", result).apply()
        report(result)
    }

    private fun ektaPayload(
        app: Context,
        live: EktaLiveIsland,
    ): LiveUpdates.Payload {
        val openEkta = PendingIntent.getActivity(
            app,
            7595,
            Intent(app, MainActivity::class.java).apply {
                action = EktaReminders.ACTION_OPEN_EKTA
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return LiveUpdates.Payload(
            channelId = EktaReminders.CHANNEL_ID,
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
            silentUpdate = false,
            contentIntent = openEkta,
            dismissIntent = clearIntent(app),
            dismissLabel = "关闭",
            actionLabel = "打开二课",
            actionIntent = openEkta,
        )
    }

    private fun clearIntent(app: Context): PendingIntent =
        PendingIntent.getBroadcast(
            app,
            7599,
            Intent(app, LiveIslandDebugReceiver::class.java)
                .setAction(ACTION_DEBUG)
                .putExtra("mode", "clear"),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun report(msg: String) {
        Log.i(TAG, msg)
        resultData = msg
    }

    companion object {
        const val ACTION_DEBUG = "top.kiespro.stdu.DEBUG_LIVE_ISLAND"
        private const val TAG = "LiveIslandDebug"
        private const val ID_COURSE = 7591
        private const val ID_EKTA = 7592
    }
}
