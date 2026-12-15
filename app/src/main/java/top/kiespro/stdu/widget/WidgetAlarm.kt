package top.kiespro.stdu.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import java.time.Instant
import java.time.ZoneId

/**
 * 桌面 Widget 刷新调度：
 * - 统一采用非唤醒 [AlarmManager.RTC]，绝不在息屏/Doze 休眠期强拉 CPU；
 * - 上课中/临近上课 → 对齐到下一个整分钟；
 * - 其余活跃倒计时/课间 → 按建议间隔（5/15 分钟）；
 * - 当天结束/今天无课/假期/无数据 → 仅对齐次日 00:00:30 翻转，避免夜间周期唤醒。
 */
object WidgetAlarm {

    const val ACTION_TICK = "top.kiespro.stdu.widget.ALARM_TICK"
    private const val RC_TICK = 42

    fun scheduleNext(context: Context, snap: WidgetSnapshot) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pi = pendingIntent(context)
        am.cancel(pi)

        val target = computeNextTriggerAt(System.currentTimeMillis(), snap.status)
        try {
            val exactAllowed = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
            if (exactAllowed) {
                am.setExact(AlarmManager.RTC, target, pi)
            } else {
                am.set(AlarmManager.RTC, target, pi)
            }
        } catch (_: SecurityException) {
            am.set(AlarmManager.RTC, target, pi)
        }
    }

    internal fun computeNextTriggerAt(
        nowMillis: Long,
        status: WidgetStatus,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Long {
        val isStatic = status.kind == WidgetStatus.Kind.DAY_OVER ||
            status.kind == WidgetStatus.Kind.NO_TODAY ||
            status.kind == WidgetStatus.Kind.VACATION ||
            status.kind == WidgetStatus.Kind.NO_DATA
        if (isStatic) {
            val nextMidnight = Instant.ofEpochMilli(nowMillis)
                .atZone(zone)
                .toLocalDate()
                .plusDays(1)
                .atStartOfDay(zone)
                .toInstant()
                .toEpochMilli()
            return nextMidnight + 30_000L
        }
        val minutes = status.refreshMinutes.coerceIn(1, 30)
        if (minutes == 1) {
            // 对齐到下一个整分钟 + 1 秒，确保倒计时按真实分钟切换且不过早触发
            return (nowMillis / 60_000L + 1L) * 60_000L + 1_000L
        }
        return nowMillis + minutes * 60_000L
    }

    fun cancel(context: Context) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        am.cancel(pendingIntent(context))
    }

    private fun pendingIntent(context: Context): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            RC_TICK,
            Intent(context, Widget2x2Provider::class.java).setAction(ACTION_TICK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
}
