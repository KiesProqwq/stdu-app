package top.kiespro.stdu.ui.glass

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView

/** 全应用统一的语义化触感分级。 */
enum class HapticType {
    NONE,
    TICK,
    TAP,
    CONFIRM,
    REJECT,
}

@Immutable
class AppHaptics(private val view: View) {

    /** 轻脆刻度感：底栏 Tab、周次切换、分段控制器、配色项点选。 */
    fun tick() {
        val constant = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            HapticFeedbackConstants.TEXT_HANDLE_MOVE
        } else {
            HapticFeedbackConstants.CLOCK_TICK
        }
        view.performHapticFeedback(constant)
    }

    /** 轻按反馈：普通按钮、卡片、列表项、关闭抽屉。 */
    fun tap() {
        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    }

    /** 确认脉冲：保存、开关切换、扫码/刷新成功、关键入口。 */
    fun confirm() {
        val constant = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.CONFIRM
        } else {
            HapticFeedbackConstants.VIRTUAL_KEY
        }
        view.performHapticFeedback(constant)
    }

    /** 拒绝/警示脉冲：删除、退出登录、破坏性操作。 */
    fun reject() {
        val constant = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.REJECT
        } else {
            HapticFeedbackConstants.LONG_PRESS
        }
        view.performHapticFeedback(constant)
    }

    fun perform(type: HapticType) {
        when (type) {
            HapticType.NONE -> Unit
            HapticType.TICK -> tick()
            HapticType.TAP -> tap()
            HapticType.CONFIRM -> confirm()
            HapticType.REJECT -> reject()
        }
    }
}

@Composable
fun rememberAppHaptics(): AppHaptics {
    val view = LocalView.current
    return remember(view) { AppHaptics(view) }
}
