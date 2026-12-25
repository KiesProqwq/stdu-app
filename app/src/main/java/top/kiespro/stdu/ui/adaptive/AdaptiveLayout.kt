package top.kiespro.stdu.ui.adaptive

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** 窗口宽度分级（遵循 Material 3 断点：Compact < 600dp / Medium 600..839dp / Expanded >= 840dp）。 */
enum class WindowWidthClass { Compact, Medium, Expanded }

/** 窗口高度分级（遵循 Material 3 断点：Compact < 480dp / Medium 480..899dp / Expanded >= 900dp）。 */
enum class WindowHeightClass { Compact, Medium, Expanded }

/**
 * 当前窗口自适应布局快照。
 * 由根容器 [ProvideAdaptiveLayout] 根据实际可用窗口尺寸实时计算，兼容旋转、分屏、折叠屏与自由窗口。
 */
@Immutable
data class AdaptiveLayoutInfo(
    val widthDp: Int,
    val heightDp: Int,
    val widthClass: WindowWidthClass,
    val heightClass: WindowHeightClass,
    val isLandscape: Boolean,
    val useNavigationRail: Boolean,    // widthDp >= 600
    val useScheduleTwoPane: Boolean,   // widthDp >= 680
    val useMasterDetail: Boolean,      // widthDp >= 720
    val useTwoColumnCards: Boolean,    // widthDp >= 680
    val isCompactHeight: Boolean,      // heightDp < 500
    val bottomBarInset: Dp,            // 16.dp if useNavigationRail else 96.dp
) {
    companion object {
        val Default = fromSize(411, 915)

        fun fromSize(widthDp: Int, heightDp: Int): AdaptiveLayoutInfo {
            val safeWidth = widthDp.coerceAtLeast(0)
            val safeHeight = heightDp.coerceAtLeast(0)
            val widthClass = when {
                safeWidth >= 840 -> WindowWidthClass.Expanded
                safeWidth >= 600 -> WindowWidthClass.Medium
                else -> WindowWidthClass.Compact
            }
            val heightClass = when {
                safeHeight >= 900 -> WindowHeightClass.Expanded
                safeHeight >= 480 -> WindowHeightClass.Medium
                else -> WindowHeightClass.Compact
            }
            val useNavigationRail = safeWidth >= 600
            return AdaptiveLayoutInfo(
                widthDp = safeWidth,
                heightDp = safeHeight,
                widthClass = widthClass,
                heightClass = heightClass,
                isLandscape = safeWidth > safeHeight,
                useNavigationRail = useNavigationRail,
                useScheduleTwoPane = safeWidth >= 680,
                useMasterDetail = safeWidth >= 720,
                useTwoColumnCards = safeWidth >= 680,
                isCompactHeight = safeHeight < 500,
                bottomBarInset = if (useNavigationRail) 16.dp else 96.dp,
            )
        }
    }
}

/** 全局当前窗口自适应布局信息。 */
val LocalAdaptiveLayout = staticCompositionLocalOf { AdaptiveLayoutInfo.Default }

/** 在窗口根部测量实际宽高并提供 [LocalAdaptiveLayout]。 */
@Composable
fun ProvideAdaptiveLayout(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val widthDp = if (maxWidth.value.isFinite()) {
            maxWidth.value.roundToInt()
        } else {
            AdaptiveLayoutInfo.Default.widthDp
        }
        val heightDp = if (maxHeight.value.isFinite()) {
            maxHeight.value.roundToInt()
        } else {
            AdaptiveLayoutInfo.Default.heightDp
        }
        val info = remember(widthDp, heightDp) {
            AdaptiveLayoutInfo.fromSize(widthDp, heightDp)
        }
        CompositionLocalProvider(LocalAdaptiveLayout provides info) {
            content()
        }
    }
}

/** 宽屏居中限宽容器，避免表单或单列内容在平板/横屏下过度拉伸。 */
@Composable
fun AdaptiveCenteredContainer(
    maxWidth: Dp = 760.dp,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = maxWidth)
                .fillMaxWidth(),
        ) {
            content()
        }
    }
}
