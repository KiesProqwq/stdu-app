package top.kiespro.stdu.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import top.kiespro.stdu.R
import top.kiespro.stdu.data.water.WaterStore
import top.kiespro.stdu.widget.service.ServiceWidgetStore
import top.kiespro.stdu.widget.service.WidgetOperation
import top.kiespro.stdu.widget.service.WidgetService

abstract class ServiceWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) =
        ids.forEach { ServiceWidgetUpdater.update(context, it) }
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) =
        ServiceWidgetUpdater.update(context, id)
    override fun onDeleted(context: Context, ids: IntArray) = ids.forEach { ServiceWidgetStore(context).delete(it) }
    override fun onRestored(context: Context, oldIds: IntArray, newIds: IntArray) {
        oldIds.forEach { ServiceWidgetStore(context).delete(it) }
        newIds.forEach { ServiceWidgetStore(context).delete(it); ServiceWidgetUpdater.update(context, it) }
    }
}

class WaterControlWidgetProvider : ServiceWidgetProvider()

data class ServiceWidgetVisual(
    val service: WidgetService,
    val deviceName: String?,
    val accountLabel: String = "",
    val action: String = "绑定设备",
    val status: String = "点击选择组件使用的设备",
)

object ServiceWidgetUpdater {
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

    fun service(context: Context, id: Int): WidgetService? {
        val cls = AppWidgetManager.getInstance(context).getAppWidgetInfo(id)?.provider?.className
        return if (cls == WaterControlWidgetProvider::class.java.name) WidgetService.WATER else null
    }

    fun updateAll(context: Context) {
        val manager = AppWidgetManager.getInstance(context) ?: return
        val ids = manager.getAppWidgetIds(ComponentName(context, WaterControlWidgetProvider::class.java))
        if (ids.isEmpty()) return
        ids.forEach { update(context, it) }
    }

    fun update(context: Context, id: Int) {
        val service = service(context, id) ?: return
        val store = ServiceWidgetStore(context)
        val binding = store.binding(id)?.takeIf { it.service == service }
        val water = WaterStore(context)
        val waterTarget = binding?.let { water.resolveWidgetTarget(it.deviceId, it.accountPhone) }
        val valid = binding != null && waterTarget != null
        val visual = ServiceWidgetVisual(
            service = service,
            deviceName = waterTarget?.name?.takeIf { valid },
            accountLabel = "",
            action = if (valid) "启动饮水" else "绑定设备",
            status = if (valid) store.status(id) else if (binding != null) "绑定已失效，点击重新选择" else "点击选择组件使用的设备",
        )
        val views = render(context, visual)
        val click = pending(context, id, !valid, WidgetOperation.START)
        views.setOnClickPendingIntent(R.id.service_widget_action, click)
        views.setOnClickPendingIntent(R.id.service_widget_target, pending(context, id, true, WidgetOperation.START))
        views.setOnClickPendingIntent(R.id.service_widget_settings, pending(context, id, true, WidgetOperation.START))
        AppWidgetManager.getInstance(context).updateAppWidget(id, views)
    }

    fun render(context: Context, visual: ServiceWidgetVisual): RemoteViews {
        val ink = Color.parseColor("#174B8E")
        return RemoteViews(context.packageName, R.layout.widget_service_control).apply {
            setInt(R.id.service_widget_root, "setBackgroundResource", R.drawable.widget_water_background)
            setImageViewResource(R.id.service_widget_icon, R.drawable.ic_widget_water)
            setTextViewText(R.id.service_widget_title, "喝水")
            setTextColor(R.id.service_widget_title, ink)
            setTextViewText(R.id.service_widget_target, visual.deviceName ?: "尚未绑定设备")
            setContentDescription(R.id.service_widget_target, visual.deviceName ?: "尚未绑定设备")
            setTextViewText(R.id.service_widget_account, visual.accountLabel)
            setViewVisibility(R.id.service_widget_account, if (visual.accountLabel.isBlank()) View.GONE else View.VISIBLE)
            setTextViewText(R.id.service_widget_status, visual.status)
            setViewVisibility(R.id.service_widget_status, if (visual.status.isBlank() || visual.accountLabel.isNotBlank()) View.GONE else View.VISIBLE)
            setInt(R.id.service_widget_action, "setBackgroundResource", R.drawable.widget_water_action)
            setTextViewText(R.id.service_widget_action, visual.action)
            setContentDescription(R.id.service_widget_action, listOf(visual.action, visual.status).filter(String::isNotBlank).joinToString("，"))
            setContentDescription(R.id.service_widget_settings, "重新绑定组件设备")
        }
    }

    private fun pending(context: Context, id: Int, bind: Boolean, operation: WidgetOperation): PendingIntent =
        PendingIntent.getActivity(
            context,
            id,
            Intent(context, ServiceWidgetActivity::class.java)
                .setData(Uri.parse("stdu-widget://$id/${if (bind) "bind" else "control"}/${operation.name}"))
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                .putExtra("bind", bind)
                .putExtra("operation", operation.name)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
}
