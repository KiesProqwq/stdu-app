package top.kiespro.stdu.ui.misc

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.net.Uri
import android.widget.Toast
import androidx.annotation.DrawableRes
import top.kiespro.stdu.R

enum class PickupDestination(
    val key: String,
    val title: String,
    val packageName: String,
    val appUris: List<String>,
    val webUri: String,
    @DrawableRes val shortcutIconRes: Int? = null,
) {
    PINDUODUO_ID_CODE(
        key = "pinduoduo_id_code",
        title = "拼多多身份码",
        packageName = "com.xunmeng.pinduoduo",
        appUris = listOf(
            "pinduoduo://com.xunmeng.pinduoduo/mdkd/package?tab=ID_CODE&entry_source=11&refer_page_name=login&refer_page_sn=10169",
            "pinduoduo://com.xunmeng.pinduoduo/mdkd/package?tab=ID_CODE&entry_source=11",
            "pinduoduo://com.xunmeng.pinduoduo/mdkd/package",
        ),
        webUri = "https://m.pinduoduo.net/mdkd/package?entry_source=18&extra_params=from_wx_jump%3D1&p_channel=0",
        shortcutIconRes = R.drawable.ic_shortcut_pinduoduo,
    ),
    PINDUODUO_PENDING(
        key = "pinduoduo_pending",
        title = "拼多多待取快递",
        packageName = "com.xunmeng.pinduoduo",
        appUris = listOf(
            "pinduoduo://com.xunmeng.pinduoduo/mdkd/package",
        ),
        webUri = "https://m.pinduoduo.net/mdkd/package?entry_source=18&extra_params=from_wx_jump%3D1&p_channel=0",
    ),
    TAOBAO_ID_CODE(
        key = "taobao_id_code",
        title = "淘宝身份码",
        packageName = "com.taobao.taobao",
        appUris = listOf(
            "taobao://m.taobao.com/tbopen/index.html?h5Url=https%3A%2F%2Fpages-fast.m.taobao.com%2Fwow%2Fz%2Funiapp%2F1011717%2Flast-mile-fe%2Fend-collect-platform%2Fidentity-code%3Fx-ssr%3Dtrue",
            "tbopen://m.taobao.com/tbopen/index.html?h5Url=https%3A%2F%2Fpages-fast.m.taobao.com%2Fwow%2Fz%2Funiapp%2F1011717%2Flast-mile-fe%2Fend-collect-platform%2Fidentity-code%3Fx-ssr%3Dtrue",
        ),
        webUri = "https://pages-fast.m.taobao.com/wow/z/uniapp/1011717/last-mile-fe/end-collect-platform/identity-code?x-ssr=true",
        shortcutIconRes = R.drawable.ic_shortcut_taobao,
    );

    companion object {
        fun fromKey(key: String?): PickupDestination? = entries.firstOrNull { it.key == key }
    }
}

object PickupLauncher {
    fun open(context: Context, destination: PickupDestination) {
        for (uri in destination.appUris) {
            if (tryOpen(context, uri, destination.packageName)) return
        }
        if (tryOpen(context, destination.webUri, destination.packageName)) return
        if (tryOpen(context, destination.webUri, null)) return
        Toast.makeText(context, "暂时无法打开${destination.title}", Toast.LENGTH_SHORT).show()
    }

    fun pinShortcut(context: Context, destination: PickupDestination) {
        val iconRes = destination.shortcutIconRes ?: return
        val manager = context.getSystemService(ShortcutManager::class.java)
        if (manager == null || !manager.isRequestPinShortcutSupported) {
            Toast.makeText(context, "当前桌面不支持固定快捷方式", Toast.LENGTH_SHORT).show()
            return
        }

        val launchIntent = Intent(context, PickupShortcutActivity::class.java)
            .setAction(PickupShortcutActivity.ACTION_OPEN_PICKUP)
            .putExtra(PickupShortcutActivity.EXTRA_DESTINATION, destination.key)

        val shortcut = ShortcutInfo.Builder(context, "pinned_${destination.key}")
            .setShortLabel(destination.title)
            .setLongLabel("打开${destination.title}")
            .setIcon(Icon.createWithResource(context, iconRes))
            .setIntent(launchIntent)
            .build()

        manager.requestPinShortcut(shortcut, null)
    }

    private fun tryOpen(context: Context, uri: String, packageName: String?): Boolean {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uri)).apply {
            if (packageName != null) setPackage(packageName)
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            if (intent.resolveActivity(context.packageManager) == null) return false
            context.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        } catch (_: IllegalArgumentException) {
            false
        }
    }
}
