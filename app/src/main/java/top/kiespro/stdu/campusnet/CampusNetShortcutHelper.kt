package top.kiespro.stdu.campusnet

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context

/** 桌面 1×1「校园网认证」小组件固定工具（零 Activity 广播直连，无闪屏）。 */
object CampusNetShortcutHelper {

    fun canPinWidget(context: Context): Boolean =
        context.getSystemService(AppWidgetManager::class.java)?.isRequestPinAppWidgetSupported == true

    fun requestPinCampusNetWidget(context: Context): Boolean {
        val manager = context.getSystemService(AppWidgetManager::class.java) ?: return false
        if (!manager.isRequestPinAppWidgetSupported) return false
        return runCatching {
            manager.requestPinAppWidget(
                ComponentName(context, CampusNetWidgetProvider::class.java),
                null,
                null,
            )
        }.getOrDefault(false)
    }

    /** 兼容旧调用名，直接固定 1×1 校园网认证桌面小组件。 */
    fun canPinShortcut(context: Context): Boolean = canPinWidget(context)

    /** 兼容旧调用名，直接固定 1×1 校园网认证桌面小组件。 */
    fun requestPinOneTapAuthShortcut(context: Context): Boolean = requestPinCampusNetWidget(context)
}
