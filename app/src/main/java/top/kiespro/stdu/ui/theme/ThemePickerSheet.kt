package top.kiespro.stdu.ui.theme

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.kiespro.stdu.ui.adaptive.AdaptivePair
import top.kiespro.stdu.ui.glass.AppSprings
import top.kiespro.stdu.ui.glass.HapticType
import top.kiespro.stdu.ui.glass.liquidPress
import top.kiespro.stdu.ui.glass.rememberAppHaptics
import kotlin.math.abs
import kotlin.math.roundToInt

/** 全应用共享的精选预设主题色（用于初次引导与外观调色板面板）。 */
internal val PresetThemeSwatches: List<Pair<Int, String>> = listOf(
    DEFAULT_THEME_SEED_ARGB to "经典铁大蓝",
    0xFF0F6B75.toInt() to "碧海青",
    0xFF2E7D32.toInt() to "松柏绿",
    0xFFD96B27.toInt() to "落日橙",
    0xFFEC7FA9.toInt() to "樱花粉",
    0xFF6D4CBB.toInt() to "暮山紫",
)

private fun isCloseColorArgb(a: Int, b: Int, tolerance: Int = 2): Boolean {
    val dr = abs(((a ushr 16) and 0xFF) - ((b ushr 16) and 0xFF))
    val dg = abs(((a ushr 8) and 0xFF) - ((b ushr 8) and 0xFF))
    val db = abs((a and 0xFF) - (b and 0xFF))
    return dr <= tolerance && dg <= tolerance && db <= tolerance
}

private val HueSpectrumColors = listOf(
    Color(0xFFFF0000),
    Color(0xFFFFFF00),
    Color(0xFF00FF00),
    Color(0xFF00FFFF),
    Color(0xFF0000FF),
    Color(0xFFFF00FF),
    Color(0xFFFF0000),
)

/**
 * 悬浮玻璃主题外观面板：
 * - 外观模式三段弹簧切换（跟随系统 / 浅色 / 深色）
 * - 二维 SV 调色板 + 色相光谱条 + Hex 色值实时输入，自由定义主题色
 * - Android 12+ Material You 壁纸动态取色
 * - 顶部手柄支持下拉关闭，配合主界面的景深缩放与 RenderEffect 模糊
 */
@Composable
fun ThemePickerSheet(
    visible: Boolean,
    currentColorArgb: Int,
    currentMode: ThemeMode,
    useDynamicColor: Boolean,
    onPreviewColor: (Int) -> Unit,
    onCommitColor: (Int) -> Unit,
    onSelectMode: (ThemeMode) -> Unit,
    onToggleDynamicColor: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val isDark = LocalIsDarkTheme.current
    val haptics = rememberAppHaptics()
    val density = LocalDensity.current
    val focusManager = LocalFocusManager.current

    BackHandler(enabled = visible) {
        haptics.tap()
        onDismiss()
    }

    var rawDragOffsetPx by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(visible) {
        if (!visible) {
            rawDragOffsetPx = 0f
            focusManager.clearFocus(force = true)
        }
    }
    val animatedDragOffsetPx by animateFloatAsState(
        targetValue = rawDragOffsetPx,
        animationSpec = AppSprings.Sheet,
        label = "themeSheetDragOffset",
    )
    val dismissThresholdPx = with(density) { 104.dp.toPx() }

    // 调色板内部 HSV 状态（拖动时保持纯色相不因拖到黑白边缘归零）
    val initialHsv = remember { argbToHsv(currentColorArgb) }
    var hue by remember { mutableFloatStateOf(initialHsv.first) }
    var sat by remember { mutableFloatStateOf(initialHsv.second) }
    var value by remember { mutableFloatStateOf(initialHsv.third) }
    var hexInput by remember { mutableStateOf(formatHexColor(currentColorArgb).removePrefix("#")) }

    // 仅在面板重新打开或外部色值与当前 HSV 不一致时同步（避免拖动黑白边缘丢失 hue）
    LaunchedEffect(visible, currentColorArgb) {
        val currentFromHsv = hsvToArgb(hue, sat, value)
        val incomingOpaque = currentColorArgb or (0xFF shl 24)
        if (currentFromHsv != incomingOpaque) {
            val (h, s, v) = argbToHsv(incomingOpaque)
            if (s > 0.01f && v > 0.01f) hue = h
            sat = s
            value = v
            hexInput = formatHexColor(incomingOpaque).removePrefix("#")
        }
    }

    val pickedArgb = hsvToArgb(hue, sat, value)
    val isDefaultBlue = !useDynamicColor && isCloseColorArgb(pickedArgb, DEFAULT_THEME_SEED_ARGB)

    val groupedCardColor = if (isDark) {
        MaterialTheme.colorScheme.surfaceContainerHigh
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow
    }

    val sheetShape = RoundedCornerShape(28.dp)
    val primary = MaterialTheme.colorScheme.primary
    val topTint = if (isDark) Color(0xFF2B2B32).copy(alpha = 0.88f) else Color.White.copy(alpha = 0.90f)
    val bottomTint = if (isDark) Color(0xFF1A1A20).copy(alpha = 0.84f) else Color(0xFFF4F5FA).copy(alpha = 0.85f)
    val sheenColor = if (isDark) Color.White.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.50f)
    val rimStart = if (isDark) Color.White.copy(alpha = 0.32f) else Color.White.copy(alpha = 0.88f)
    val rimMid = if (isDark) Color.White.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.22f)
    val rimEnd = primary.copy(alpha = if (isDark) 0.24f else 0.18f)

    Box(modifier = Modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(animationSpec = tween(220)),
            exit = fadeOut(animationSpec = tween(170)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = if (isDark) 0.52f else 0.28f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {
                            haptics.tap()
                            onDismiss()
                        },
                    ),
            )
        }

        AnimatedVisibility(
            visible = visible,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically(
                animationSpec = AppSprings.SheetIntOffset,
                initialOffsetY = { it },
            ) + fadeIn(animationSpec = tween(190)),
            exit = slideOutVertically(
                animationSpec = AppSprings.SheetIntOffset,
                targetOffsetY = { it },
            ) + fadeOut(animationSpec = tween(160)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(horizontal = 12.dp, vertical = 10.dp)
                    .offset { IntOffset(0, animatedDragOffsetPx.roundToInt().coerceAtLeast(0)) }
                    .shadow(
                        elevation = 24.dp,
                        shape = sheetShape,
                        clip = false,
                        ambientColor = Color.Black.copy(alpha = if (isDark) 0.48f else 0.16f),
                        spotColor = Color.Black.copy(alpha = if (isDark) 0.48f else 0.16f),
                    )
                    .clip(sheetShape)
                    .background(Brush.verticalGradient(listOf(topTint, bottomTint)), sheetShape)
                    .drawWithContent {
                        drawRect(
                            Brush.verticalGradient(
                                colorStops = arrayOf(
                                    0.0f to sheenColor,
                                    0.42f to Color.Transparent,
                                ),
                            ),
                        )
                        drawContent()
                        val outline = sheetShape.createOutline(size, layoutDirection, this)
                        drawOutline(
                            outline = outline,
                            brush = Brush.linearGradient(
                                colorStops = arrayOf(
                                    0.0f to rimStart,
                                    0.48f to rimMid,
                                    1.0f to rimEnd,
                                ),
                                start = Offset.Zero,
                                end = Offset(size.width, size.height),
                            ),
                            style = Stroke(width = 1.7.dp.toPx()),
                        )
                    }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { focusManager.clearFocus() },
                    ),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 18.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    // 顶部下拉手柄与标题栏
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .draggable(
                                orientation = Orientation.Vertical,
                                state = rememberDraggableState { delta ->
                                    rawDragOffsetPx = (rawDragOffsetPx + delta).coerceAtLeast(0f)
                                },
                                onDragStopped = { velocity ->
                                    if (rawDragOffsetPx > dismissThresholdPx || velocity > 1400f) {
                                        haptics.tap()
                                        rawDragOffsetPx = 0f
                                        onDismiss()
                                    } else {
                                        rawDragOffsetPx = 0f
                                    }
                                },
                            ),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            modifier = Modifier.fillMaxWidth(),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(38.dp)
                                    .height(4.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.34f)),
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "个性主题外观",
                                    style = MaterialTheme.typography.titleLarge,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = "拖动调色板或输入色号，自由定制你的专属主题色",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .background(groupedCardColor)
                                    .liquidPress(
                                        pressedScale = 0.92f,
                                        haptic = HapticType.TAP,
                                        onClick = onDismiss,
                                    ),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "关闭主题选择",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }

                    // 1) 外观模式三段分段器
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "外观模式",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                        ThemeModeSegmentedControl(
                            currentMode = currentMode,
                            onSelectMode = onSelectMode,
                        )
                    }

                    // 2) 自定义主题调色板
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        AdaptivePair(
                            modifier = Modifier.padding(horizontal = 4.dp),
                            leading = {
                                Text(
                                    text = "自定义主题色",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            },
                        ) {
                            if (useDynamicColor) {
                                Text(
                                    text = "拖动调色板将切换为自定义色",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                                )
                            }
                        }

                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = groupedCardColor,
                            tonalElevation = 0.dp,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                // 精选预设主题色
                                FlowRow(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    itemVerticalAlignment = Alignment.CenterVertically,
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    PresetThemeSwatches.forEach { (swatchArgb, label) ->
                                        val isSwatchSelected = !useDynamicColor && isCloseColorArgb(pickedArgb, swatchArgb)
                                        ThemeColorSwatchDot(
                                            color = Color(swatchArgb),
                                            label = label,
                                            selected = isSwatchSelected,
                                            onClick = {
                                                focusManager.clearFocus()
                                                val (h, s, v) = argbToHsv(swatchArgb)
                                                if (s > 0.01f && v > 0.01f) hue = h
                                                sat = s
                                                value = v
                                                hexInput = formatHexColor(swatchArgb).removePrefix("#")
                                                onCommitColor(swatchArgb)
                                            },
                                        )
                                    }
                                }

                                // 实时颜色预览 + Hex 色号输入 + 恢复默认按钮
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(34.dp)
                                            .clip(CircleShape)
                                            .background(Color(pickedArgb))
                                            .border(
                                                width = 1.5.dp,
                                                color = Color.White.copy(alpha = if (isDark) 0.45f else 0.90f),
                                                shape = CircleShape,
                                            ),
                                    )

                                    // 紧凑 Hex 色号输入胶囊
                                    val hexBg = if (isDark) {
                                        Color.Black.copy(alpha = 0.30f)
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.80f)
                                    }
                                    Row(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(36.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(hexBg)
                                            .padding(horizontal = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = "#",
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 14.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        Spacer(Modifier.width(2.dp))
                                        BasicTextField(
                                            value = hexInput,
                                            onValueChange = { raw ->
                                                val filtered = raw.uppercase()
                                                    .filter { it in '0'..'9' || it in 'A'..'F' }
                                                    .take(6)
                                                hexInput = filtered
                                                parseHexColor(filtered)?.let { parsed ->
                                                    val (h, s, v) = argbToHsv(parsed)
                                                    if (s > 0.01f && v > 0.01f) hue = h
                                                    sat = s
                                                    value = v
                                                    onCommitColor(parsed)
                                                }
                                            },
                                            singleLine = true,
                                            textStyle = TextStyle(
                                                fontFamily = FontFamily.Monospace,
                                                fontWeight = FontWeight.SemiBold,
                                                fontSize = 14.sp,
                                                letterSpacing = 0.8.sp,
                                                color = MaterialTheme.colorScheme.onSurface,
                                            ),
                                            cursorBrush = SolidColor(BrandAccentText),
                                            keyboardOptions = KeyboardOptions(
                                                capitalization = KeyboardCapitalization.Characters,
                                                imeAction = ImeAction.Done,
                                            ),
                                            keyboardActions = KeyboardActions(
                                                onDone = { focusManager.clearFocus() },
                                            ),
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                    }

                                    // 恢复默认颜色按钮
                                    Row(
                                        modifier = Modifier
                                            .height(36.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(
                                                if (isDefaultBlue) {
                                                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)
                                                } else {
                                                    BrandGreenSoft
                                                },
                                            )
                                            .liquidPress(
                                                enabled = !isDefaultBlue,
                                                pressedScale = 0.94f,
                                                haptic = HapticType.TICK,
                                                onClick = {
                                                    focusManager.clearFocus()
                                                    val (h, s, v) = argbToHsv(DEFAULT_THEME_SEED_ARGB)
                                                    hue = h
                                                    sat = s
                                                    value = v
                                                    hexInput = formatHexColor(DEFAULT_THEME_SEED_ARGB).removePrefix("#")
                                                    onCommitColor(DEFAULT_THEME_SEED_ARGB)
                                                },
                                            )
                                            .padding(horizontal = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Icon(
                                            Icons.Rounded.RestartAlt,
                                            contentDescription = "恢复默认",
                                            modifier = Modifier.size(15.dp),
                                            tint = if (isDefaultBlue) {
                                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                                            } else {
                                                BrandAccentText
                                            },
                                        )
                                        Text(
                                            text = "恢复默认",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (isDefaultBlue) {
                                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                                            } else {
                                                BrandAccentText
                                            },
                                        )
                                    }
                                }

                                // 二维饱和度/明度调色板
                                SaturationValueBoard(
                                    hue = hue,
                                    sat = sat,
                                    value = value,
                                    onPreview = { s, v ->
                                        sat = s
                                        value = v
                                        val argb = hsvToArgb(hue, s, v)
                                        hexInput = formatHexColor(argb).removePrefix("#")
                                        onPreviewColor(argb)
                                    },
                                    onCommit = { s, v ->
                                        sat = s
                                        value = v
                                        val argb = hsvToArgb(hue, s, v)
                                        hexInput = formatHexColor(argb).removePrefix("#")
                                        onCommitColor(argb)
                                    },
                                )

                                // 横向色相光谱滑条
                                HueSliderBar(
                                    hue = hue,
                                    onPreview = { nextHue ->
                                        hue = nextHue
                                        val argb = hsvToArgb(nextHue, sat, value)
                                        hexInput = formatHexColor(argb).removePrefix("#")
                                        onPreviewColor(argb)
                                    },
                                    onCommit = { nextHue ->
                                        hue = nextHue
                                        val argb = hsvToArgb(nextHue, sat, value)
                                        hexInput = formatHexColor(argb).removePrefix("#")
                                        onCommitColor(argb)
                                    },
                                )
                            }
                        }
                    }

                    // 3) Android 12+ Material You 动态取色
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = groupedCardColor,
                            tonalElevation = 0.dp,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .liquidPress(
                                        pressedScale = 0.985f,
                                        pressedAlpha = 0.92f,
                                        haptic = HapticType.CONFIRM,
                                        role = Role.Switch,
                                        onClick = { onToggleDynamicColor(!useDynamicColor) },
                                    )
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "跟随壁纸动态取色 (Material You)",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Text(
                                        text = "开启后自动提取手机桌面壁纸主色",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Spacer(Modifier.width(12.dp))
                                Switch(
                                    checked = useDynamicColor,
                                    onCheckedChange = { enabled ->
                                        haptics.confirm()
                                        onToggleDynamicColor(enabled)
                                    },
                                    colors = SwitchDefaults.colors(
                                        checkedTrackColor = BrandGreen,
                                        checkedThumbColor = BrandOnColor,
                                    ),
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(4.dp))
                }
            }
        }
    }
}

@Composable
private fun SaturationValueBoard(
    hue: Float,
    sat: Float,
    value: Float,
    onPreview: (Float, Float) -> Unit,
    onCommit: (Float, Float) -> Unit,
) {
    val haptics = rememberAppHaptics()
    val latestPreview by rememberUpdatedState(onPreview)
    val latestCommit by rememberUpdatedState(onCommit)
    var dragging by remember { mutableStateOf(false) }
    val thumbRadius by animateDpAsState(
        targetValue = if (dragging) 13.dp else 10.dp,
        animationSpec = AppSprings.FluidDp,
        label = "svThumbRadius",
    )
    val shape = RoundedCornerShape(16.dp)
    val pureHueColor = Color(hsvToArgb(hue, 1f, 1f))
    val selectedColor = Color(hsvToArgb(hue, sat, value))

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(152.dp)
            .clip(shape)
            .border(0.75.dp, Hairline, shape)
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    dragging = true
                    haptics.tick()
                    var lastS = (down.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    var lastV = (1f - down.position.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                    latestPreview(lastS, lastV)
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            change.consume()
                            break
                        }
                        change.consume()
                        lastS = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        lastV = (1f - change.position.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                        latestPreview(lastS, lastV)
                    }
                    dragging = false
                    latestCommit(lastS, lastV)
                }
            },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawRect(brush = Brush.horizontalGradient(listOf(Color.White, pureHueColor)))
            drawRect(brush = Brush.verticalGradient(listOf(Color.Transparent, Color.Black)))

            val cx = (sat * size.width).coerceIn(0f, size.width)
            val cy = ((1f - value) * size.height).coerceIn(0f, size.height)
            val r = thumbRadius.toPx()

            drawCircle(
                color = Color.Black.copy(alpha = 0.30f),
                radius = r + 2.dp.toPx(),
                center = Offset(cx, cy),
            )
            drawCircle(
                color = selectedColor,
                radius = r,
                center = Offset(cx, cy),
            )
            drawCircle(
                color = Color.White,
                radius = r,
                center = Offset(cx, cy),
                style = Stroke(width = 2.6.dp.toPx()),
            )
        }
    }
}

@Composable
private fun HueSliderBar(
    hue: Float,
    onPreview: (Float) -> Unit,
    onCommit: (Float) -> Unit,
) {
    val haptics = rememberAppHaptics()
    val latestPreview by rememberUpdatedState(onPreview)
    val latestCommit by rememberUpdatedState(onCommit)
    var dragging by remember { mutableStateOf(false) }
    val thumbRadius by animateDpAsState(
        targetValue = if (dragging) 13.dp else 11.dp,
        animationSpec = AppSprings.FluidDp,
        label = "hueThumbRadius",
    )
    val pureHueColor = Color(hsvToArgb(hue, 1f, 1f))

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(30.dp)
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    dragging = true
                    val pad = 12.dp.toPx()
                    val usableWidth = (size.width - pad * 2f).coerceAtLeast(1f)
                    fun xToHue(x: Float): Float = (((x - pad) / usableWidth).coerceIn(0f, 1f) * 359.5f)
                    var lastHue = xToHue(down.position.x)
                    var lastBucket = (lastHue / 30f).toInt()
                    haptics.tick()
                    latestPreview(lastHue)
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            change.consume()
                            break
                        }
                        change.consume()
                        lastHue = xToHue(change.position.x)
                        val bucket = (lastHue / 30f).toInt()
                        if (bucket != lastBucket) {
                            lastBucket = bucket
                            haptics.tick()
                        }
                        latestPreview(lastHue)
                    }
                    dragging = false
                    latestCommit(lastHue)
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(16.dp)
                .clip(CircleShape)
                .background(Brush.horizontalGradient(HueSpectrumColors))
                .border(0.6.dp, Hairline, CircleShape),
        )
        Canvas(modifier = Modifier.fillMaxSize()) {
            val r = thumbRadius.toPx()
            val pad = r + 1.dp.toPx()
            val usable = (size.width - pad * 2f).coerceAtLeast(1f)
            val cx = pad + (hue.coerceIn(0f, 360f) / 360f) * usable
            val cy = size.height / 2f

            drawCircle(
                color = Color.Black.copy(alpha = 0.28f),
                radius = r + 1.8.dp.toPx(),
                center = Offset(cx, cy),
            )
            drawCircle(
                color = pureHueColor,
                radius = r,
                center = Offset(cx, cy),
            )
            drawCircle(
                color = Color.White,
                radius = r,
                center = Offset(cx, cy),
                style = Stroke(width = 2.6.dp.toPx()),
            )
        }
    }
}

@Composable
internal fun ThemeModeSegmentedControl(
    currentMode: ThemeMode,
    onSelectMode: (ThemeMode) -> Unit,
) {
    val isDark = LocalIsDarkTheme.current
    val entries = ThemeMode.entries
    val selectedIdx = entries.indexOf(currentMode).coerceAtLeast(0)

    val trackColor = if (isDark) {
        Color.Black.copy(alpha = 0.36f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.85f)
    }
    val thumbColor = if (isDark) {
        MaterialTheme.colorScheme.surfaceContainerHigh
    } else {
        Color.White
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .height(40.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(trackColor)
            .padding(3.dp),
    ) {
        val slotWidth = maxWidth / entries.size
        val thumbOffset by animateDpAsState(
            targetValue = slotWidth * selectedIdx,
            animationSpec = AppSprings.FluidDp,
            label = "themeModeThumbOffset",
        )

        Box(
            modifier = Modifier
                .offset(x = thumbOffset)
                .width(slotWidth)
                .fillMaxHeight()
                .clip(RoundedCornerShape(11.dp))
                .background(thumbColor)
                .border(
                    width = 0.5.dp,
                    color = if (isDark) Color.White.copy(alpha = 0.12f) else Color.Black.copy(alpha = 0.06f),
                    shape = RoundedCornerShape(11.dp),
                ),
        )

        Row(modifier = Modifier.fillMaxSize()) {
            entries.forEach { mode ->
                val isSelected = mode == currentMode
                val labelColor by animateColorAsState(
                    targetValue = if (isSelected) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    animationSpec = tween(160),
                    label = "modeSegmentColor",
                )

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(11.dp))
                        .semantics { selected = isSelected }
                        .liquidPress(
                            pressedScale = 0.96f,
                            haptic = HapticType.TICK,
                            role = Role.RadioButton,
                            onClick = { onSelectMode(mode) },
                        ),
                ) {
                    Text(
                        text = mode.label,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        color = labelColor,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
internal fun ThemeColorSwatchDot(
    color: Color,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val isDark = LocalIsDarkTheme.current
    val ringWidth by animateDpAsState(
        targetValue = if (selected) 2.2.dp else 0.dp,
        animationSpec = AppSprings.FluidDp,
        label = "swatchRing",
    )
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .semantics {
                this.selected = selected
                contentDescription = label
            }
            .liquidPress(
                pressedScale = 0.88f,
                haptic = HapticType.TICK,
                role = Role.RadioButton,
                onClick = onClick,
            )
            .then(
                if (ringWidth > 0.2.dp) {
                    Modifier.border(ringWidth, color, CircleShape)
                } else {
                    Modifier
                },
            )
            .padding(4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(CircleShape)
                .background(color)
                .border(
                    width = 0.6.dp,
                    color = if (isDark) Color.White.copy(alpha = 0.20f) else Color.Black.copy(alpha = 0.10f),
                    shape = CircleShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = null,
                    tint = contrastOnColor(color),
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}
