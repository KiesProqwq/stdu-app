package top.kiespro.stdu.ui.theme

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemePaletteTest {

    @Test
    fun hexParseAndFormatRoundTrips() {
        assertEquals("#174B8E", formatHexColor(DEFAULT_THEME_SEED_ARGB))
        assertEquals(0xFFFF5500.toInt(), parseHexColor("#FF5500"))
        assertEquals(0xFF0F6B75.toInt(), parseHexColor("0f6b75"))
        assertNull(parseHexColor("#12345"))
        assertNull(parseHexColor("ZZZZZZ"))
    }

    @Test
    fun hsvRoundTripPreservesTypicalColors() {
        val samples = listOf(
            DEFAULT_THEME_SEED_ARGB,
            0xFF0F6B75.toInt(),
            0xFFE53935.toInt(),
            0xFFF5A623.toInt(),
            0xFF2E7D32.toInt(),
            0xFF8E24AA.toInt(),
        )
        samples.forEach { argb ->
            val (h, s, v) = argbToHsv(argb)
            val rebuilt = hsvToArgb(h, s, v)
            val dr = kotlin.math.abs(((argb ushr 16) and 0xFF) - ((rebuilt ushr 16) and 0xFF))
            val dg = kotlin.math.abs(((argb ushr 8) and 0xFF) - ((rebuilt ushr 8) and 0xFF))
            val db = kotlin.math.abs((argb and 0xFF) - (rebuilt and 0xFF))
            assertTrue("HSV roundtrip diff too large for ${formatHexColor(argb)}", dr <= 2 && dg <= 2 && db <= 2)
        }
    }

    @Test
    fun deriveThemeHandlesExtremeLightDarkAndNeutralSeedsSafely() {
        val seeds = listOf(
            DEFAULT_THEME_SEED_ARGB,
            0xFFFFFF00.toInt(), // 极亮纯黄
            0xFF00FFFF.toInt(), // 极亮青色
            0xFFFFFFFF.toInt(), // 纯白
            0xFF000000.toInt(), // 纯黑
            0xFFFF69B4.toInt(), // 亮粉
        )
        seeds.forEach { seed ->
            val (lightScheme, lightAccent) = deriveThemeFromSeed(seed, dark = false)
            val (darkScheme, darkAccent) = deriveThemeFromSeed(seed, dark = true)
            assertNotEquals(lightScheme.background, darkScheme.background)
            assertNotEquals(lightAccent.soft, darkAccent.soft)
            // 浅色实心主色绝不会是纯白，深色高亮文字绝不会是纯黑
            assertNotEquals(Color.White, lightAccent.brand)
            assertNotEquals(Color.Black, darkAccent.accentText)
        }
    }

    @Test
    fun pastelSakuraPinkPreservesTrueColorWithDarkForeground() {
        val sakura = 0xFFFFB7D5.toInt()
        val (_, lightAccent) = deriveThemeFromSeed(sakura, dark = false)
        val (_, darkAccent) = deriveThemeFromSeed(sakura, dark = true)
        // 浅樱花粉作为实心主色与图标色应忠实保留原色且完全统一，不被压暗成深玫红
        assertEquals(Color(sakura), lightAccent.brand)
        assertEquals(Color(sakura), lightAccent.icon)
        assertEquals(Color(sakura), darkAccent.brand)
        assertEquals(Color(sakura), darkAccent.icon)
        // 浅色按钮自动配深色前景文字，而非纯白
        assertNotEquals(Color.White, lightAccent.onBrand)
        assertNotEquals(Color.White, darkAccent.onBrand)
        // 默认深蓝仍配纯白文字
        val (_, defaultLight) = deriveThemeFromSeed(DEFAULT_THEME_SEED_ARGB, dark = false)
        assertEquals(Color.White, defaultLight.onBrand)
    }

    @Test
    fun summaryLabelReflectsDefaultAndCustomHex() {
        assertEquals(
            "跟随系统 · 默认",
            ThemePreference.summaryLabel(null, DEFAULT_THEME_SEED_ARGB, dynamicColor = false),
        )
        assertEquals(
            "浅色 · #0F6B75",
            ThemePreference.summaryLabel(ThemeMode.Light.stored, 0xFF0F6B75.toInt(), dynamicColor = false),
        )
    }
}
