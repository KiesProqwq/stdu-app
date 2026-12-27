package top.kiespro.stdu.campusnet

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.RemoteViews
import android.widget.Toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import top.kiespro.stdu.R
import top.kiespro.stdu.TimetableApp
import top.kiespro.stdu.data.campusnet.CampusNetAuthResult
import top.kiespro.stdu.data.campusnet.CampusNetConnectionStatus
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 1×1 校园网一键认证桌面小组件：
 * 点击仅发送显式 Broadcast（不启动任何 Activity，零闪屏/零切入动效），
 * 在后台 Wi-Fi 绑定链路执行认证并实时更新组件上的「已在线 / 待认证」状态。
 */
class CampusNetWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        val app = context.applicationContext
        CampusNetWidgetUpdater.renderQuickStatus(app, appWidgetManager, appWidgetIds)
        val pending = goAsync()
        CampusNetWidgetUpdater.refreshStatusInBackground(app, pending)
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: android.os.Bundle,
    ) {
        CampusNetWidgetUpdater.renderQuickStatus(context.applicationContext, appWidgetManager, intArrayOf(appWidgetId))
    }

    override fun onEnabled(context: Context) {
        val app = context.applicationContext
        CampusNetWidgetUpdater.requestUpdateAll(app)
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_WIDGET_TAP) {
            val pending = goAsync()
            CampusNetWidgetUpdater.handleWidgetTap(context.applicationContext, pending)
        } else {
            super.onReceive(context, intent)
        }
    }

    companion object {
        const val ACTION_WIDGET_TAP = "top.kiespro.stdu.action.CAMPUS_NET_WIDGET_TAP"
    }
}

private enum class WidgetVisualState(
    val haloRes: Int,
    val accentColor: Int,
    val dotRes: Int?,
) {
    ONLINE(
        haloRes = R.drawable.bg_widget_campus_net_online,
        accentColor = 0xFF10B981.toInt(),
        dotRes = R.drawable.dot_widget_campus_net_online,
    ),
    CAPTIVE(
        haloRes = R.drawable.bg_widget_campus_net_captive,
        accentColor = 0xFFF59E0B.toInt(),
        dotRes = R.drawable.dot_widget_campus_net_captive,
    ),
    IDLE(
        haloRes = R.drawable.bg_widget_campus_net_idle,
        accentColor = 0xFF2563EB.toInt(),
        dotRes = null,
    ),
    ERROR(
        haloRes = R.drawable.bg_widget_campus_net_error,
        accentColor = 0xFFEF4444.toInt(),
        dotRes = R.drawable.dot_widget_campus_net_error,
    ),
    OFFLINE(
        haloRes = R.drawable.bg_widget_campus_net_offline,
        accentColor = 0xFF94A3B8.toInt(),
        dotRes = null,
    ),
}

object CampusNetWidgetUpdater {

    private const val REQUEST_CODE_TAP = 4201

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val inFlight = AtomicBoolean(false)

    fun anyBound(context: Context): Boolean {
        val mgr = AppWidgetManager.getInstance(context) ?: return false
        return mgr.getAppWidgetIds(ComponentName(context, CampusNetWidgetProvider::class.java)).isNotEmpty()
    }

    /** 根据当前内存/本地状态立即刷新全部已添加的 1×1 校园网小组件（零网络请求）。 */
    fun requestUpdateAll(context: Context) {
        val app = context.applicationContext
        val mgr = AppWidgetManager.getInstance(app) ?: return
        val ids = mgr.getAppWidgetIds(ComponentName(app, CampusNetWidgetProvider::class.java))
        if (ids.isEmpty()) return
        renderQuickStatus(app, mgr, ids)
    }

    internal fun renderQuickStatus(
        appContext: Context,
        manager: AppWidgetManager,
        ids: IntArray,
    ) {
        if (ids.isEmpty()) return
        val repo = (appContext as? TimetableApp)?.container?.campusNetRepository
        if (repo == null) {
            pushVisual(appContext, manager, ids, "校园网", WidgetVisualState.IDLE)
            return
        }
        val (label, visual) = resolveQuickVisual(repo)
        pushVisual(appContext, manager, ids, label, visual)
    }

    internal fun refreshStatusInBackground(
        appContext: Context,
        pendingResult: android.content.BroadcastReceiver.PendingResult,
    ) {
        scope.launch {
            try {
                withTimeout(6_000L) {
                    val repo = (appContext as? TimetableApp)?.container?.campusNetRepository ?: return@withTimeout
                    if (!anyBound(appContext)) return@withTimeout
                    if (!repo.hasActiveWifi()) {
                        pushAll(appContext, "未连Wi-Fi", WidgetVisualState.OFFLINE)
                        return@withTimeout
                    }
                    if (repo.isWifiCaptivePortalQuick()) {
                        val cfg = repo.configFlow.value
                        val locked = cfg.needsCredentialConfirm || cfg.lockedUntilMillis > System.currentTimeMillis()
                        if (locked) {
                            pushAll(appContext, "待确认", WidgetVisualState.ERROR)
                        } else {
                            pushAll(appContext, "待认证", WidgetVisualState.CAPTIVE)
                        }
                        return@withTimeout
                    }
                    val probed = runCatching { repo.probeAndRefresh(fetchUcenter = false) }.getOrNull()
                    if (probed != null) {
                        applySnapshotVisual(appContext, probed.status, repo.configFlow.value)
                    } else {
                        requestUpdateAll(appContext)
                    }
                }
            } catch (_: TimeoutCancellationException) {
                requestUpdateAll(appContext)
            } finally {
                pendingResult.finish()
            }
        }
    }

    internal fun handleWidgetTap(
        appContext: Context,
        pendingResult: android.content.BroadcastReceiver.PendingResult,
    ) {
        val repo = (appContext as? TimetableApp)?.container?.campusNetRepository
        if (repo == null) {
            pendingResult.finish()
            return
        }
        if (!inFlight.compareAndSet(false, true)) {
            showToast(appContext, "校园网正在认证中，请稍候")
            pendingResult.finish()
            return
        }

        scope.launch {
            try {
                // 严格控制在 8.5s 内结束，低于 Android 前台 BroadcastReceiver 10s ANR 阈值
                withTimeout(8_500L) {
                    if (!repo.hasActiveWifi()) {
                        pushAll(appContext, "未连Wi-Fi", WidgetVisualState.OFFLINE)
                        showToast(appContext, "未连接 Wi-Fi")
                        return@withTimeout
                    }

                    val quickCaptive = repo.isWifiCaptivePortalQuick()
                    pushAll(appContext, if (quickCaptive) "认证中…" else "检测中…", WidgetVisualState.IDLE)

                    if (!quickCaptive) {
                        val probed = repo.probeAndRefresh(fetchUcenter = false)
                        when (probed.status) {
                            CampusNetConnectionStatus.ONLINE -> {
                                pushAll(appContext, "已在线", WidgetVisualState.ONLINE)
                                val tip = if (probed.currentIp.isNotBlank()) {
                                    "校园网已在线 · ${probed.currentIp}"
                                } else {
                                    "校园网已在线"
                                }
                                showToast(appContext, tip)
                                return@withTimeout
                            }
                            CampusNetConnectionStatus.NOT_CAMPUS_WIFI -> {
                                pushAll(appContext, "非校网", WidgetVisualState.OFFLINE)
                                showToast(appContext, "当前 Wi-Fi 非校园网")
                                return@withTimeout
                            }
                            CampusNetConnectionStatus.NO_WIFI -> {
                                pushAll(appContext, "未连Wi-Fi", WidgetVisualState.OFFLINE)
                                showToast(appContext, "未连接 Wi-Fi")
                                return@withTimeout
                            }
                            CampusNetConnectionStatus.CAPTIVE_PORTAL,
                            CampusNetConnectionStatus.UNKNOWN,
                            -> pushAll(appContext, "认证中…", WidgetVisualState.IDLE)
                        }
                    }

                    when (val result = repo.login(userConfirmedUnlock = false)) {
                        is CampusNetAuthResult.Success -> {
                            pushAll(appContext, "已在线", WidgetVisualState.ONLINE)
                            val ip = result.snapshot.currentIp
                            val tip = if (ip.isNotBlank()) "校园网认证成功 · $ip" else "校园网认证成功"
                            showToast(appContext, tip)
                        }
                        is CampusNetAuthResult.LockedOut -> {
                            pushAll(appContext, "待确认", WidgetVisualState.ERROR)
                            val reason = result.reason.ifBlank { "认证已暂停" }
                            showToast(appContext, "${reason}，请打开铁大通 → 校园网认证确认")
                        }
                        is CampusNetAuthResult.NeedCredentials -> {
                            pushAll(appContext, "待配置", WidgetVisualState.IDLE)
                            showToast(appContext, "请先打开铁大通 → 校园网认证设置账号密码")
                        }
                        is CampusNetAuthResult.NeedSelection -> {
                            pushAll(appContext, "需选线", WidgetVisualState.CAPTIVE)
                            showToast(appContext, "需选择认证线路，请打开铁大通 → 校园网认证完成登录")
                        }
                        is CampusNetAuthResult.Failure -> {
                            pushAll(appContext, "认证失败", WidgetVisualState.ERROR)
                            showToast(appContext, result.message.ifBlank { "校园网认证失败" })
                        }
                    }
                }
            } catch (_: TimeoutCancellationException) {
                pushAll(appContext, "连接超时", WidgetVisualState.ERROR)
                showToast(appContext, "连接校园网网关超时，请重试")
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                pushAll(appContext, "认证失败", WidgetVisualState.ERROR)
                showToast(appContext, t.message?.takeIf { it.isNotBlank() } ?: "校园网认证失败")
            } finally {
                inFlight.set(false)
                pendingResult.finish()
            }
        }
    }

    private fun resolveQuickVisual(
        repo: top.kiespro.stdu.data.campusnet.CampusNetRepository,
    ): Pair<String, WidgetVisualState> {
        if (!repo.hasActiveWifi()) return "未连Wi-Fi" to WidgetVisualState.OFFLINE
        val cfg = repo.configFlow.value
        val locked = cfg.needsCredentialConfirm || cfg.lockedUntilMillis > System.currentTimeMillis()
        if (repo.isWifiCaptivePortalQuick()) {
            return if (locked) "待确认" to WidgetVisualState.ERROR else "待认证" to WidgetVisualState.CAPTIVE
        }
        val snap = repo.snapshotFlow.value
        return when (snap?.status) {
            CampusNetConnectionStatus.ONLINE -> "已在线" to WidgetVisualState.ONLINE
            CampusNetConnectionStatus.CAPTIVE_PORTAL ->
                if (locked) "待确认" to WidgetVisualState.ERROR else "待认证" to WidgetVisualState.CAPTIVE
            CampusNetConnectionStatus.NOT_CAMPUS_WIFI -> "非校网" to WidgetVisualState.OFFLINE
            CampusNetConnectionStatus.NO_WIFI -> "未连Wi-Fi" to WidgetVisualState.OFFLINE
            CampusNetConnectionStatus.UNKNOWN, null -> when {
                locked -> "待确认" to WidgetVisualState.ERROR
                cfg.customAccount.isBlank() || !cfg.hasCustomPassword -> "待配置" to WidgetVisualState.IDLE
                else -> "点此认证" to WidgetVisualState.IDLE
            }
        }
    }

    private fun applySnapshotVisual(
        appContext: Context,
        status: CampusNetConnectionStatus,
        cfg: top.kiespro.stdu.data.campusnet.CampusNetConfig,
    ) {
        val locked = cfg.needsCredentialConfirm || cfg.lockedUntilMillis > System.currentTimeMillis()
        val (label, state) = when (status) {
            CampusNetConnectionStatus.ONLINE -> "已在线" to WidgetVisualState.ONLINE
            CampusNetConnectionStatus.CAPTIVE_PORTAL ->
                if (locked) "待确认" to WidgetVisualState.ERROR else "待认证" to WidgetVisualState.CAPTIVE
            CampusNetConnectionStatus.NOT_CAMPUS_WIFI -> "非校网" to WidgetVisualState.OFFLINE
            CampusNetConnectionStatus.NO_WIFI -> "未连Wi-Fi" to WidgetVisualState.OFFLINE
            CampusNetConnectionStatus.UNKNOWN ->
                if (locked) "待确认" to WidgetVisualState.ERROR else "点此认证" to WidgetVisualState.IDLE
        }
        pushAll(appContext, label, state)
    }

    private fun pushAll(appContext: Context, statusLabel: String, visual: WidgetVisualState) {
        val mgr = AppWidgetManager.getInstance(appContext) ?: return
        val ids = mgr.getAppWidgetIds(ComponentName(appContext, CampusNetWidgetProvider::class.java))
        if (ids.isEmpty()) return
        pushVisual(appContext, mgr, ids, statusLabel, visual)
    }

    private fun pushVisual(
        appContext: Context,
        manager: AppWidgetManager,
        ids: IntArray,
        statusLabel: String,
        visual: WidgetVisualState,
    ) {
        val tapIntent = Intent(appContext, CampusNetWidgetProvider::class.java).apply {
            action = CampusNetWidgetProvider.ACTION_WIDGET_TAP
        }
        val tapPending = PendingIntent.getBroadcast(
            appContext,
            REQUEST_CODE_TAP,
            tapIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val views = RemoteViews(appContext.packageName, R.layout.widget_campus_net_1x1).apply {
            setImageViewResource(R.id.campus_net_widget_halo, visual.haloRes)
            setInt(R.id.campus_net_widget_icon, "setColorFilter", visual.accentColor)
            if (visual.dotRes != null) {
                setViewVisibility(R.id.campus_net_widget_dot, View.VISIBLE)
                setImageViewResource(R.id.campus_net_widget_dot, visual.dotRes)
            } else {
                setViewVisibility(R.id.campus_net_widget_dot, View.GONE)
            }
            setTextViewText(R.id.campus_net_widget_status, statusLabel)
            setContentDescription(R.id.campus_net_widget_root, "校园网认证，$statusLabel，点击一键认证")
            setOnClickPendingIntent(R.id.campus_net_widget_root, tapPending)
        }
        for (id in ids) {
            try {
                manager.updateAppWidget(id, views)
            } catch (_: Exception) {
            }
        }
    }

    private fun showToast(appContext: Context, message: String) {
        mainHandler.post {
            Toast.makeText(appContext, message, Toast.LENGTH_SHORT).show()
        }
    }
}
