package top.kiespro.stdu.widget

import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.os.PowerManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Widget 刷新入口：先确认桌面存在已绑定组件 → 读数据 → 渲染推送 → 调度非唤醒 RTC 闹钟 → 亮屏时补刷天气。
 * 任意线程可安全调用 [requestUpdateAll]。
 */
object WidgetUpdater {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun requestUpdateAll(context: Context) {
        val app = context.applicationContext
        scope.launch {
            try {
                updateAll(app)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    fun launchForReceiver(
        context: Context,
        fromAlarm: Boolean,
        pendingResult: BroadcastReceiver.PendingResult,
    ) {
        val app = context.applicationContext
        scope.launch {
            try {
                try {
                    updateAll(app, fromAlarm = fromAlarm)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    suspend fun updateAll(context: Context, fromAlarm: Boolean = false) {
        val app = context.applicationContext
        // 桌面未添加任何小组件时，立即清除遗留闹钟并退出，避免无意义唤醒与后台流量
        if (!BaseWidgetProvider.anyBound(app)) {
            WidgetAlarm.cancel(app)
            return
        }
        val mgr = AppWidgetManager.getInstance(app) ?: return
        val interactive = isScreenInteractive(app)
        val snap = WidgetData.load(app)
        // 息屏状态下由后台闹钟触发时，不重绘 RemoteViews、不拉天气，仅维持下次非唤醒调度
        if (fromAlarm && !interactive) {
            WidgetAlarm.scheduleNext(app, snap)
            return
        }
        val campusId = snap.campusId
        val weather = WidgetWeather.cached(app, campusId)
        pushAll(app, mgr, snap, weather)
        WidgetAlarm.scheduleNext(app, snap)

        // 天气只在亮屏且缓存过期时在当前协程内补拉一次（受 goAsync 监管、并发去重）
        if (interactive && !WidgetWeather.isFresh(app, campusId)) {
            val fresh = WidgetWeather.refresh(app, campusId)
            if (fresh != null) {
                try {
                    AppWidgetManager.getInstance(app)?.let { pushAll(app, it, snap, fresh) }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun isScreenInteractive(context: Context): Boolean =
        runCatching {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            pm?.isInteractive ?: true
        }.getOrDefault(true)

    private fun pushAll(
        context: Context,
        mgr: AppWidgetManager,
        snap: WidgetSnapshot,
        weather: WidgetWeather.Info?,
    ) {
        for ((cls, defaultMedium) in listOf(
            Widget2x2Provider::class.java to false,
            Widget4x2Provider::class.java to true,
        )) {
            val ids = mgr.getAppWidgetIds(ComponentName(context, cls)) ?: continue
            for (id in ids) {
                val opts = mgr.getAppWidgetOptions(id)
                val minWidth = opts?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH) ?: 0
                val maxWidth = opts?.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH) ?: 0
                val size = WidgetSizing.resolve(minWidth, maxWidth,
                    opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT),
                    opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT),
                    context.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE,
                    defaultMedium)
                mgr.updateAppWidget(id, WidgetRenderer.render(context, size.medium, snap, weather, size.width, size.height))
            }
        }
    }
}
