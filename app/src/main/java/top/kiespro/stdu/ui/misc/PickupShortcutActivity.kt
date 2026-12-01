package top.kiespro.stdu.ui.misc

import android.app.Activity
import android.os.Bundle

/** 桌面快捷方式透明中转页：点击后直达对应取件身份码并立即结束自身 */
class PickupShortcutActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent?.action == ACTION_OPEN_PICKUP) {
            val destination = PickupDestination.fromKey(intent.getStringExtra(EXTRA_DESTINATION))
            if (destination != null) {
                PickupLauncher.open(this, destination)
            }
        }
        finish()
    }

    companion object {
        const val ACTION_OPEN_PICKUP = "top.kiespro.stdu.action.OPEN_PICKUP"
        const val EXTRA_DESTINATION = "destination"
    }
}
