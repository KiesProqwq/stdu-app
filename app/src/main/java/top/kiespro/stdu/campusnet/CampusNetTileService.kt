package top.kiespro.stdu.campusnet

import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import top.kiespro.stdu.R
import top.kiespro.stdu.TimetableApp
import top.kiespro.stdu.data.campusnet.CampusNetAuthResult
import top.kiespro.stdu.data.campusnet.CampusNetConnectionStatus
import java.util.concurrent.atomic.AtomicBoolean

/** 通知栏快捷设置磁贴：展示校园网状态并支持一键认证（严格遵守防锁号熔断策略）。 */
class CampusNetTileService : TileService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val busy = AtomicBoolean(false)

    override fun onStartListening() {
        super.onStartListening()
        if (!busy.get()) {
            renderQuickStatus()
        }
    }

    override fun onClick() {
        super.onClick()
        val repo = (applicationContext as? TimetableApp)?.container?.campusNetRepository ?: return
        if (!busy.compareAndSet(false, true)) {
            showToast("正在处理校园网认证，请稍候")
            return
        }

        if (!repo.hasActiveWifi()) {
            updateTile(Tile.STATE_UNAVAILABLE, "未连 Wi-Fi")
            showToast("未连接 Wi-Fi")
            busy.set(false)
            return
        }

        val quickCaptive = repo.isWifiCaptivePortalQuick()
        updateTile(Tile.STATE_INACTIVE, if (quickCaptive) "认证中…" else "检测中…")

        serviceScope.launch {
            try {
                if (!quickCaptive) {
                    val probed = repo.probeAndRefresh(fetchUcenter = false)
                    when (probed.status) {
                        CampusNetConnectionStatus.ONLINE -> {
                            val subtitle = onlineSubtitle(probed.currentIp)
                            updateTile(Tile.STATE_ACTIVE, subtitle)
                            showToast(
                                if (probed.currentIp.isNotBlank()) "校园网已在线 · ${probed.currentIp}"
                                else "校园网已在线"
                            )
                            return@launch
                        }
                        CampusNetConnectionStatus.NOT_CAMPUS_WIFI -> {
                            updateTile(Tile.STATE_INACTIVE, "未连校园网")
                            showToast("当前 Wi-Fi 非校园网")
                            return@launch
                        }
                        CampusNetConnectionStatus.NO_WIFI -> {
                            updateTile(Tile.STATE_UNAVAILABLE, "未连 Wi-Fi")
                            showToast("未连接 Wi-Fi")
                            return@launch
                        }
                        CampusNetConnectionStatus.CAPTIVE_PORTAL,
                        CampusNetConnectionStatus.UNKNOWN,
                        -> updateTile(Tile.STATE_INACTIVE, "认证中…")
                    }
                }

                when (val result = repo.login(userConfirmedUnlock = false)) {
                    is CampusNetAuthResult.Success -> {
                        val ip = result.snapshot.currentIp
                        updateTile(Tile.STATE_ACTIVE, onlineSubtitle(ip))
                        showToast(if (ip.isNotBlank()) "校园网认证成功 · $ip" else "校园网认证成功")
                    }
                    is CampusNetAuthResult.LockedOut -> {
                        updateTile(Tile.STATE_INACTIVE, "凭据待确认")
                        val reason = result.reason.ifBlank { "认证已暂停" }
                        showToast("${reason}，请打开铁大通 → 校园网认证确认")
                    }
                    is CampusNetAuthResult.NeedCredentials -> {
                        updateTile(Tile.STATE_INACTIVE, "需配置账号")
                        val reason = result.reason.ifBlank { "尚未配置校园网账号密码" }
                        showToast("${reason}，请打开铁大通 → 校园网认证设置")
                    }
                    is CampusNetAuthResult.NeedSelection -> {
                        updateTile(Tile.STATE_INACTIVE, "需选择线路")
                        showToast("需选择认证线路，请打开铁大通 → 校园网认证完成登录")
                    }
                    is CampusNetAuthResult.Failure -> {
                        updateTile(Tile.STATE_INACTIVE, "认证失败")
                        showToast(result.message.ifBlank { "校园网认证失败" })
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                updateTile(Tile.STATE_INACTIVE, "认证异常")
                showToast(t.message?.takeIf { it.isNotBlank() } ?: "校园网认证失败")
            } finally {
                busy.set(false)
                CampusNetWidgetUpdater.requestUpdateAll(applicationContext)
            }
        }
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun renderQuickStatus() {
        val repo = (applicationContext as? TimetableApp)?.container?.campusNetRepository ?: return
        val hasWifi = repo.hasActiveWifi()
        if (!hasWifi) {
            applyTile(Tile.STATE_UNAVAILABLE, "未连 Wi-Fi")
            return
        }

        val config = repo.configFlow.value
        val locked = config.needsCredentialConfirm ||
            config.lockedUntilMillis > System.currentTimeMillis()
        if (repo.isWifiCaptivePortalQuick()) {
            applyTile(
                Tile.STATE_INACTIVE,
                if (locked) "凭据待确认" else "待认证 · 点此登录",
            )
            return
        }

        val snapshot = repo.snapshotFlow.value
        when (snapshot?.status) {
            CampusNetConnectionStatus.ONLINE ->
                applyTile(Tile.STATE_ACTIVE, onlineSubtitle(snapshot.currentIp))
            CampusNetConnectionStatus.CAPTIVE_PORTAL ->
                applyTile(
                    Tile.STATE_INACTIVE,
                    if (locked) "凭据待确认" else "待认证 · 点此登录",
                )
            CampusNetConnectionStatus.NOT_CAMPUS_WIFI ->
                applyTile(Tile.STATE_INACTIVE, "未连校园网")
            CampusNetConnectionStatus.NO_WIFI,
            CampusNetConnectionStatus.UNKNOWN,
            null,
            -> applyTile(
                Tile.STATE_INACTIVE,
                if (locked) "凭据待确认" else "点此检测认证",
            )
        }
    }

    private fun onlineSubtitle(ip: String): String =
        if (ip.isNotBlank()) "已在线 · $ip" else "已在线"

    private fun updateTile(state: Int, subtitle: CharSequence?) {
        mainHandler.post { applyTile(state, subtitle) }
    }

    private fun applyTile(state: Int, subtitle: CharSequence?) {
        val tile = qsTile ?: return
        tile.label = getString(R.string.campus_net_tile_label)
        tile.state = state
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = subtitle
        }
        try {
            tile.updateTile()
        } catch (_: Exception) {
        }
    }

    private fun showToast(message: String) {
        val appContext = applicationContext
        mainHandler.post {
            Toast.makeText(appContext, message, Toast.LENGTH_SHORT).show()
        }
    }
}
