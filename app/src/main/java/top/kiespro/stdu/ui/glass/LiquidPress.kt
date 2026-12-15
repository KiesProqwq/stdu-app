package top.kiespro.stdu.ui.glass

import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset

/** 全应用统一的物理弹簧动效规范：跟手、利落、克制回弹。 */
object AppSprings {
    val Snappy: SpringSpec<Float> = spring(
        dampingRatio = 0.84f,
        stiffness = 620f,
    )

    val Fluid: SpringSpec<Float> = spring(
        dampingRatio = 0.85f,
        stiffness = 430f,
    )

    val FluidDp: SpringSpec<Dp> = spring(
        dampingRatio = 0.84f,
        stiffness = 440f,
    )

    val Sheet: SpringSpec<Float> = spring(
        dampingRatio = 0.88f,
        stiffness = 380f,
    )

    val SheetDp: SpringSpec<Dp> = spring(
        dampingRatio = 0.88f,
        stiffness = 380f,
    )

    val SheetIntOffset: SpringSpec<IntOffset> = spring(
        dampingRatio = 0.88f,
        stiffness = 380f,
    )

    val BouncePress: SpringSpec<Float> = spring(
        dampingRatio = 0.68f,
        stiffness = 780f,
    )
}

/**
 * 统一的液态弹性按压反馈：替代默认 Material 灰色水波纹，
 * 提供物理弹簧微缩、克制压暗与分级原生触感反馈。
 */
@Composable
fun Modifier.liquidPress(
    enabled: Boolean = true,
    pressedScale: Float = 0.965f,
    pressedAlpha: Float = 0.88f,
    haptic: HapticType = HapticType.TAP,
    role: Role? = null,
    onClick: () -> Unit,
): Modifier {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val haptics = rememberAppHaptics()

    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) pressedScale else 1f,
        animationSpec = AppSprings.BouncePress,
        label = "liquidPressScale",
    )
    val alpha by animateFloatAsState(
        targetValue = if (pressed && enabled) pressedAlpha else 1f,
        animationSpec = AppSprings.Snappy,
        label = "liquidPressAlpha",
    )

    return this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
            this.alpha = alpha
        }
        .clickable(
            interactionSource = interaction,
            indication = null,
            enabled = enabled,
            role = role,
            onClick = {
                haptics.perform(haptic)
                onClick()
            },
        )
}

/**
 * 硬件加速背景景深模糊（API 31+ 使用原生 RenderEffect，低版本平滑跳过不崩溃）。
 * 用于悬浮玻璃面板打开时柔化主界面背景。
 */
fun Modifier.backdropBlurIfSupported(blurRadiusPx: Float): Modifier {
    if (blurRadiusPx <= 0.5f || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
        return this
    }
    return this.graphicsLayer {
        renderEffect = RenderEffect
            .createBlurEffect(blurRadiusPx, blurRadiusPx, Shader.TileMode.CLAMP)
            .asComposeRenderEffect()
    }
}

/**
 * 延迟读取动画半径的景深模糊：仅在 graphicsLayer 阶段读值并按 0.5px 步进复用 RenderEffect，
 * 避免动画期间触发整棵主界面组合树每帧重组。
 */
fun Modifier.backdropBlurIfSupported(blurRadiusPxProvider: () -> Float): Modifier {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return this
    var lastQuantized = -1
    var cachedEffect: androidx.compose.ui.graphics.RenderEffect? = null
    return this.graphicsLayer {
        val raw = blurRadiusPxProvider()
        if (raw <= 0.5f) {
            renderEffect = null
            lastQuantized = 0
            cachedEffect = null
        } else {
            val q = (raw * 2f).toInt()
            if (q != lastQuantized || cachedEffect == null) {
                val radius = q / 2f
                cachedEffect = RenderEffect
                    .createBlurEffect(radius, radius, Shader.TileMode.CLAMP)
                    .asComposeRenderEffect()
                lastQuantized = q
            }
            renderEffect = cachedEffect
        }
    }
}
