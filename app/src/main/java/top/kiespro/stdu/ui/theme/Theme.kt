package top.kiespro.stdu.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** 经典铁大通默认主色（#174B8E）。 */
const val DEFAULT_THEME_SEED_ARGB: Int = 0xFF174B8E.toInt()

private val SurfaceLight = Color(0xFFF5F5F7)
private val SurfaceCardLight = Color(0xFFFFFFFF)
private val SurfaceContainerLight = Color(0xFFF7F7FA)
private val SurfaceContainerHighLight = Color(0xFFEBEBF0)
private val OnSurfaceLight = Color(0xFF1D1D1F)
private val OnSurfaceVariantLight = Color(0xB83C3C43)
private val OutlineVariantLight = Color(0xFFD8DEE8)

private val SurfaceDark = Color(0xFF060608)
private val SurfaceCardDark = Color(0xFF1C1C20)
private val SurfaceContainerDark = Color(0xFF23242A)
private val SurfaceContainerHighDark = Color(0xFF2C2D35)
private val OnSurfaceDark = Color(0xF5FFFFFF)
private val OnSurfaceVariantDark = Color(0xBDEBEBF5)
private val OutlineVariantDark = Color(0xFF2E313B)

/** 将 ARGB 颜色格式化为 #RRGGBB 大写十六进制字符串。 */
fun formatHexColor(argb: Int): String = "#%06X".format(argb and 0x00FFFFFF)

/** 解析 #RRGGBB 或 RRGGBB 十六进制色值；非法输入返回 null。 */
fun parseHexColor(raw: String): Int? {
    val clean = raw.trim().removePrefix("#")
    if (clean.length != 6) return null
    val rgb = clean.toIntOrNull(16) ?: return null
    return (0xFF shl 24) or rgb
}

/** 纯 Kotlin RGB(0..255) → HSL(h: 0..360, s: 0..1, l: 0..1)，不依赖 Android Framework，便于单测。 */
internal fun argbToHsl(argb: Int): Triple<Float, Float, Float> {
    val r = ((argb ushr 16) and 0xFF) / 255f
    val g = ((argb ushr 8) and 0xFF) / 255f
    val b = (argb and 0xFF) / 255f
    val maxC = max(r, max(g, b))
    val minC = min(r, min(g, b))
    val delta = maxC - minC
    val l = (maxC + minC) / 2f
    val s = if (delta == 0f) 0f else delta / (1f - abs(2f * l - 1f))
    val h = when {
        delta == 0f -> 0f
        maxC == r -> 60f * (((g - b) / delta) % 6f)
        maxC == g -> 60f * (((b - r) / delta) + 2f)
        else -> 60f * (((r - g) / delta) + 4f)
    }.let { if (it < 0f) it + 360f else it }
    return Triple(h, s.coerceIn(0f, 1f), l.coerceIn(0f, 1f))
}

/** 纯 Kotlin RGB(0..255) → HSV(h: 0..360, s: 0..1, v: 0..1)，供调色板使用。 */
fun argbToHsv(argb: Int): Triple<Float, Float, Float> {
    val r = ((argb ushr 16) and 0xFF) / 255f
    val g = ((argb ushr 8) and 0xFF) / 255f
    val b = (argb and 0xFF) / 255f
    val maxC = max(r, max(g, b))
    val minC = min(r, min(g, b))
    val delta = maxC - minC
    val h = when {
        delta == 0f -> 0f
        maxC == r -> 60f * (((g - b) / delta) % 6f)
        maxC == g -> 60f * (((b - r) / delta) + 2f)
        else -> 60f * (((r - g) / delta) + 4f)
    }.let { if (it < 0f) it + 360f else it }
    val s = if (maxC == 0f) 0f else delta / maxC
    return Triple(h, s.coerceIn(0f, 1f), maxC.coerceIn(0f, 1f))
}

/** 纯 Kotlin HSV → ARGB Int。 */
fun hsvToArgb(hue: Float, sat: Float, value: Float): Int {
    val h = ((hue % 360f) + 360f) % 360f
    val s = sat.coerceIn(0f, 1f)
    val v = value.coerceIn(0f, 1f)
    val c = v * s
    val x = c * (1f - abs((h / 60f) % 2f - 1f))
    val m = v - c
    val (r1, g1, b1) = when {
        h < 60f -> Triple(c, x, 0f)
        h < 120f -> Triple(x, c, 0f)
        h < 180f -> Triple(0f, c, x)
        h < 240f -> Triple(0f, x, c)
        h < 300f -> Triple(x, 0f, c)
        else -> Triple(c, 0f, x)
    }
    val r = ((r1 + m) * 255f).toInt().coerceIn(0, 255)
    val g = ((g1 + m) * 255f).toInt().coerceIn(0, 255)
    val b = ((b1 + m) * 255f).toInt().coerceIn(0, 255)
    return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
}

private fun hslColor(hue: Float, sat: Float, light: Float): Color =
    Color.hsl(
        hue = ((hue % 360f) + 360f) % 360f,
        saturation = sat.coerceIn(0f, 1f),
        lightness = light.coerceIn(0f, 1f),
    )

/** 按 WCAG sRGB 相对亮度为任意实心主题色选择高对比前景色（深/中色配白字，浅色配同色系深字）。 */
fun contrastOnColor(background: Color, hueHint: Float = 0f, satHint: Float = 0f): Color {
    return if (background.luminance() > 0.36f) {
        if (satHint < 0.10f) Color(0xFF1C1C1E)
        else hslColor(hueHint, (satHint * 0.65f).coerceIn(0.24f, 0.72f), 0.16f)
    } else {
        Color.White
    }
}

/**
 * 从任意种子色自动派生浅/深色 ColorScheme 与语义强调色组：
 * - 忠实保留用户选定的真实颜色作为实心主色（浅樱花粉就是浅樱花粉，不再压暗成深玫红）
 * - 自动按相对亮度匹配高对比前景字（浅色配同色系深字，深色配白字）
 * - 落在白底/黑底上的小号强调字仅在对比度不足时温和调整明度，兼顾保真与可读性
 */
fun deriveThemeFromSeed(seedArgb: Int, dark: Boolean): Pair<ColorScheme, ThemeAccentColors> {
    val opaqueSeed = seedArgb or (0xFF shl 24)
    val (h, s, l) = argbToHsl(opaqueSeed)
    val neutral = s < 0.08f
    // 黄/绿/青区间（45°..175°）同等 HSL 亮度下人眼更亮，白底文字上限略收紧
    val brightHue = !neutral && h in 45f..175f

    val isDefault = opaqueSeed == DEFAULT_THEME_SEED_ARGB

    // 1) 实心按钮/控件主色与统一图标色：忠实还原所选颜色（仅对极贴纯白/纯黑做轻微可见度保底）
    val lightBrand = when {
        isDefault -> Color(0xFF174B8E)
        l > 0.88f -> hslColor(h, s, 0.88f)
        l < 0.10f -> hslColor(h, s, 0.12f)
        else -> Color(opaqueSeed)
    }
    val darkBrand = when {
        isDefault -> Color(0xFF1F5EAD)
        l < 0.18f -> hslColor(h, s, 0.22f)
        l > 0.94f -> hslColor(h, s, 0.92f)
        else -> Color(opaqueSeed)
    }

    val lightOnBrand = if (isDefault) Color.White else contrastOnColor(lightBrand, h, s)
    val darkOnBrand = if (isDefault) Color.White else contrastOnColor(darkBrand, h, s)

    // 2) 白底/黑底上的强调文字色：浅色尽量贴合用户所选色系，避免被压暗成割裂深色
    val maxLightTextL = if (brightHue) 0.48f else 0.62f
    val lightAccentText = when {
        isDefault -> Color(0xFF174B8E)
        neutral -> hslColor(h, s * 0.5f, l.coerceIn(0.18f, 0.46f))
        l <= maxLightTextL -> Color(opaqueSeed)
        else -> hslColor(h, s.coerceIn(0.55f, 0.90f), maxLightTextL)
    }
    val darkAccentText = when {
        isDefault -> Color(0xFF8BB8FF)
        neutral -> hslColor(h, s * 0.4f, l.coerceIn(0.76f, 0.90f))
        l >= 0.60f -> Color(opaqueSeed)
        else -> hslColor(h, s.coerceIn(0.45f, 0.90f), if (brightHue) 0.72f else 0.78f)
    }

    // 图标色：浅色下与按钮主色 100% 一致；深色下浅色原样保留，暗色自动提亮避免融进黑背景
    val lightIcon = lightBrand
    val darkIcon = when {
        isDefault -> Color(0xFF8BB8FF)
        l >= 0.54f -> darkBrand
        else -> darkAccentText
    }

    // 3) 柔和容器底色
    val lightSoft = when {
        isDefault -> Color(0xFFE8EDF4)
        neutral -> hslColor(h, 0.05f, 0.92f)
        else -> hslColor(h, (s * 0.62f).coerceIn(0.24f, 0.70f), if (l >= 0.78f) 0.95f else 0.93f)
    }
    val darkSoft = when {
        isDefault -> Color(0xFF132C4F)
        neutral -> hslColor(h, 0.08f, 0.22f)
        else -> hslColor(h, (s * 0.62f).coerceIn(0.28f, 0.66f), 0.21f)
    }

    // 4) 液态玻璃底栏折射染色（与全应用图标/按钮高度一致）
    val lightBarTint = when {
        isDefault -> Color(0xFF2B62D9)
        neutral -> hslColor(h, 0.06f, l.coerceIn(0.28f, 0.48f))
        l > 0.74f -> hslColor(h, s.coerceIn(0.58f, 0.92f), if (brightHue) 0.54f else 0.70f)
        else -> Color(opaqueSeed)
    }
    val darkBarTint = darkIcon

    val lightOnContainer = if (neutral) hslColor(h, 0.08f, 0.16f) else hslColor(h, s.coerceIn(0.45f, 0.85f), 0.20f)
    val darkOnContainer = if (neutral) hslColor(h, 0.08f, 0.90f) else hslColor(h, (s * 0.7f).coerceIn(0.30f, 0.80f), 0.90f)

    val secondaryHue = (h + 26f) % 360f
    return if (dark) {
        val scheme = darkColorScheme(
            primary = darkAccentText,
            onPrimary = contrastOnColor(darkAccentText, h, s),
            primaryContainer = darkSoft,
            onPrimaryContainer = darkOnContainer,
            secondary = hslColor(secondaryHue, if (neutral) 0.06f else 0.28f, 0.72f),
            onSecondary = hslColor(secondaryHue, if (neutral) 0.06f else 0.28f, 0.16f),
            secondaryContainer = hslColor(secondaryHue, if (neutral) 0.06f else 0.24f, 0.22f),
            onSecondaryContainer = hslColor(secondaryHue, if (neutral) 0.06f else 0.30f, 0.88f),
            error = Color(0xFFFF8A80),
            errorContainer = Color(0xFF3A1F21),
            onErrorContainer = Color(0xFFFFB4AB),
        ).withStduSurfaceHierarchy(dark = true)
        val accent = ThemeAccentColors(
            brand = darkBrand,
            onBrand = darkOnBrand,
            icon = darkIcon,
            soft = darkSoft,
            accentText = darkAccentText,
            barTint = darkBarTint,
        )
        scheme to accent
    } else {
        val scheme = lightColorScheme(
            primary = lightAccentText,
            onPrimary = contrastOnColor(lightAccentText, h, s),
            primaryContainer = lightSoft,
            onPrimaryContainer = lightOnContainer,
            secondary = hslColor(secondaryHue, if (neutral) 0.06f else 0.22f, 0.40f),
            onSecondary = Color.White,
            secondaryContainer = hslColor(secondaryHue, if (neutral) 0.06f else 0.30f, 0.92f),
            onSecondaryContainer = hslColor(secondaryHue, if (neutral) 0.06f else 0.30f, 0.20f),
            error = Color(0xFFC62828),
            errorContainer = Color(0xFFFDECEC),
            onErrorContainer = Color(0xFFB3261E),
        ).withStduSurfaceHierarchy(dark = false)
        val accent = ThemeAccentColors(
            brand = lightBrand,
            onBrand = lightOnBrand,
            icon = lightIcon,
            soft = lightSoft,
            accentText = lightAccentText,
            barTint = lightBarTint,
        )
        scheme to accent
    }
}

private fun ColorScheme.withStduSurfaceHierarchy(dark: Boolean): ColorScheme = if (dark) {
    copy(
        background = SurfaceDark,
        onBackground = OnSurfaceDark,
        surface = SurfaceCardDark,
        onSurface = OnSurfaceDark,
        surfaceVariant = SurfaceContainerDark,
        onSurfaceVariant = OnSurfaceVariantDark,
        surfaceContainerLow = SurfaceCardDark,
        surfaceContainer = SurfaceContainerDark,
        surfaceContainerHigh = SurfaceContainerHighDark,
        outlineVariant = OutlineVariantDark,
    )
} else {
    copy(
        background = SurfaceLight,
        onBackground = OnSurfaceLight,
        surface = SurfaceCardLight,
        onSurface = OnSurfaceLight,
        surfaceVariant = SurfaceContainerHighLight,
        onSurfaceVariant = OnSurfaceVariantLight,
        surfaceContainerLow = SurfaceCardLight,
        surfaceContainer = SurfaceContainerLight,
        surfaceContainerHigh = SurfaceContainerHighLight,
        outlineVariant = OutlineVariantLight,
    )
}

internal val AppTypography = Typography(
    titleLarge = TextStyle(fontWeight = FontWeight.Bold, fontSize = 22.sp, lineHeight = 28.sp),
    titleMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 22.sp),
    titleSmall = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 20.sp),
    // MaterialTheme 默认提供 bodyLarge。只覆盖字号的小字也应按自身字号计算行高。
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 1.42.em, letterSpacing = 0.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 17.sp),
    labelMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 17.sp),
    labelSmall = TextStyle(fontSize = 11.sp, lineHeight = 15.sp),
)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/** 外观模式：跟随系统 / 固定浅色 / 固定深色。 */
enum class ThemeMode(val stored: String, val label: String) {
    System("system", "跟随系统"),
    Light("light", "浅色"),
    Dark("dark", "深色");

    companion object {
        fun of(stored: String?): ThemeMode = entries.firstOrNull { it.stored == stored } ?: System
    }
}

val LocalIsDarkTheme = compositionLocalOf { false }

/** 当前外观偏好，由设置页与冷启动同步写入，TimetableTheme 读取。 */
object ThemePreference {
    var mode by mutableStateOf(ThemeMode.System)
    var seedColorArgb by mutableIntStateOf(DEFAULT_THEME_SEED_ARGB)
    var useDynamicColor by mutableStateOf(false)

    fun apply(themeMode: String?, themeColorArgb: Int, dynamicColor: Boolean) {
        mode = ThemeMode.of(themeMode)
        seedColorArgb = themeColorArgb or (0xFF shl 24)
        useDynamicColor = dynamicColor
    }

    fun summaryLabel(themeMode: String?, themeColorArgb: Int, dynamicColor: Boolean): String {
        val m = ThemeMode.of(themeMode).label
        val opaque = themeColorArgb or (0xFF shl 24)
        val colorLabel = when {
            dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> "动态取色"
            opaque == DEFAULT_THEME_SEED_ARGB -> "默认"
            else -> formatHexColor(opaque)
        }
        return "$m · $colorLabel"
    }
}

@Composable
fun TimetableTheme(content: @Composable () -> Unit) {
    val systemDark = isSystemInDarkTheme()
    val dark = when (ThemePreference.mode) {
        ThemeMode.Light -> false
        ThemeMode.Dark -> true
        ThemeMode.System -> systemDark
    }
    val seedArgb = ThemePreference.seedColorArgb
    val dynamicActive = ThemePreference.useDynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val view = LocalView.current
    val context = LocalContext.current

    val (colorScheme, accent) = if (dynamicActive) {
        val dynLight = dynamicLightColorScheme(context)
        val dynDark = dynamicDarkColorScheme(context)
        val scheme = (if (dark) dynDark else dynLight).withStduSurfaceHierarchy(dark)
        val dynAccent = if (dark) {
            ThemeAccentColors(
                brand = dynDark.primary,
                onBrand = dynDark.onPrimary,
                icon = dynDark.primary,
                soft = dynDark.primaryContainer,
                accentText = dynDark.primary,
                barTint = dynDark.primary,
            )
        } else {
            ThemeAccentColors(
                brand = dynLight.primary,
                onBrand = dynLight.onPrimary,
                icon = dynLight.primary,
                soft = dynLight.primaryContainer,
                accentText = dynLight.primary,
                barTint = dynLight.primary,
            )
        }
        scheme to dynAccent
    } else {
        deriveThemeFromSeed(seedArgb, dark)
    }

    SideEffect {
        updateThemeColors(dark, accent)
        if (!view.isInEditMode) {
            val window = (context as? Activity)?.window ?: return@SideEffect
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
    }

    CompositionLocalProvider(LocalIsDarkTheme provides dark) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = AppTypography,
            shapes = AppShapes,
            content = content,
        )
    }
}
