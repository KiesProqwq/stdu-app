package top.kiespro.stdu.notify

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.util.Log

/** 关键节点使用可唤醒闹钟。进度更新只在设备清醒时执行，不占用空闲模式的唤醒配额。 */
object LiveAlarms {
    fun reschedule(context: Context) {
        CourseLiveIsland.requestSync(context)
        EktaReminders.requestSyncIfLoggedIn(context)
    }

    fun canScheduleExact(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    fun isBatteryExempt(context: Context): Boolean =
        context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)

    fun openBatterySettings(context: Context) {
        val uri = Uri.fromParts("package", context.packageName, null)
        val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, uri)
        val battery = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        for (intent in listOf(details, battery)) {
            if (runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) return
        }
    }

    fun openSettings(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val uri = Uri.fromParts("package", context.packageName, null)
        for (action in listOf(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Settings.ACTION_APPLICATION_DETAILS_SETTINGS)) {
            if (runCatching { context.startActivity(Intent(action, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) return
        }
    }

    fun schedule(
        context: Context,
        operation: PendingIntent,
        at: Long?,
        wake: Boolean = true,
    ) {
        val manager = context.getSystemService(AlarmManager::class.java)
        if (at == null) {
            manager.cancel(operation)
            return
        }
        // 同一 PendingIntent 自动替换旧排程，不在读取课表或生成通知前先撤销闹钟。
        if (canScheduleExact(context)) {
            try {
                if (wake) manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, operation)
                else manager.setExact(AlarmManager.RTC, at, operation)
                return
            } catch (e: SecurityException) {
                Log.w("LiveAlarms", "Exact alarm unavailable, scheduling inexact alarm", e)
            }
        }
        if (wake) manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, operation)
        else manager.set(AlarmManager.RTC, at, operation)
    }
}
