package top.kiespro.stdu.ui.schedule

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import top.kiespro.stdu.data.model.CourseBlock
import top.kiespro.stdu.data.model.CourseMeta
import top.kiespro.stdu.data.model.CourseType
import top.kiespro.stdu.ui.theme.CoursePalettes
import top.kiespro.stdu.ui.theme.CourseVisualStyleMap
import top.kiespro.stdu.ui.theme.colorOverridesFromMeta
import top.kiespro.stdu.ui.theme.paletteMapForCourses

class CourseStyleOverrideTest {

    private fun course(name: String, weeks: List<Int> = listOf(1, 2, 3)) = CourseBlock(
        name = name,
        place = "J101",
        teacher = "老师",
        campus = "本部",
        dayOfWeek = 1,
        startPeriod = 1,
        endPeriod = 2,
        weeks = weeks,
        weeksText = "",
    )

    @Test
    fun manualColorOverrideIsLockedAndAutoAssignedNeighborsAvoidIt() {
        val a = course("A课程", weeks = listOf(1, 2))
        val b = course("B课程", weeks = listOf(1, 2))
        val c = course("C课程", weeks = listOf(1, 2))

        // 把排在后面的 C课程手动锁定到 0 号色卡，A课程与 B课程在同周应自动避开 0 号色卡
        val map = paletteMapForCourses(
            courses = listOf(a, b, c),
            colorOverrides = mapOf("C课程" to 0),
        )
        assertEquals(CoursePalettes[0], map["C课程"])
        assertNotEquals(CoursePalettes[0], map["A课程"])
        assertNotEquals(CoursePalettes[0], map["B课程"])
        assertNotEquals(map["A课程"], map["B课程"])
    }

    @Test
    fun colorOverridesFromMetaIgnoresNullAndOutOfBoundsIndices() {
        val meta = mapOf(
            "高数" to CourseMeta(colorIndex = 5),
            "英语" to CourseMeta(colorIndex = null),
            "越界负" to CourseMeta(colorIndex = -1),
            "越界大" to CourseMeta(colorIndex = 99),
        )
        val overrides = colorOverridesFromMeta(meta)
        assertEquals(mapOf("高数" to 5), overrides)
    }

    @Test
    fun courseVisualStyleMapPrefersManualColorThenPaletteMap() {
        val baseMap = mapOf("高数" to CoursePalettes[1])
        val metaMap = mapOf(
            "高数" to CourseMeta(colorIndex = 7, iconKey = "code"),
            "物理" to CourseMeta(colorIndex = null, iconKey = CourseIcons.ICON_MONOGRAM),
        )
        val visuals = CourseVisualStyleMap(paletteMap = baseMap, metaMap = metaMap)
        assertEquals(CoursePalettes[7], visuals.paletteFor("高数"))
        assertEquals("code", visuals.iconKeyFor("高数"))
        assertEquals(CourseIcons.ICON_MONOGRAM, visuals.iconKeyFor("物理"))
    }

    @Test
    fun courseIconsResolveAutoManualAndForcedMonogram() {
        // 自动匹配：高等数学命中数学图标
        val autoMath = CourseIcons.resolveIcon("高等数学（上）", null)
        assertNotNull(autoMath)

        // 手动指定图标覆盖自动匹配
        val forcedCode = CourseIcons.resolveIcon("高等数学（上）", "code")
        assertNotNull(forcedCode)
        assertEquals(CourseIcons.presetByKey("code")!!.icon, forcedCode)
        assertNotEquals(autoMath, forcedCode)

        // 强制显示首字：返回 null 让 CourseMonogram 退回首字渲染
        assertNull(CourseIcons.resolveIcon("高等数学（上）", CourseIcons.ICON_MONOGRAM))

        // 未知图标键安全回退到自动匹配
        assertEquals(autoMath, CourseIcons.resolveIcon("高等数学（上）", "non_existent_icon_key"))

        // 预设键唯一性校验
        val keys = CourseIcons.presets.map { it.key }
        assertEquals(keys.size, keys.distinct().size)
        assertTrue(CourseIcons.presetCategories.isNotEmpty())
    }

    @Test
    fun courseMetaSerializationRemainsBackwardsCompatibleWithLegacyJson() {
        val json = Json { ignoreUnknownKeys = true }
        val legacyJson = """{"type":"pub","credits":2.5,"isHard":true}"""
        val decoded = json.decodeFromString(CourseMeta.serializer(), legacyJson)
        assertEquals(CourseType.PUB, decoded.type)
        assertEquals(2.5, decoded.credits, 0.0001)
        assertTrue(decoded.isHard)
        assertNull(decoded.colorIndex)
        assertNull(decoded.iconKey)

        val updated = decoded.copy(colorIndex = 4, iconKey = "music")
        val roundTrip = json.decodeFromString(CourseMeta.serializer(), json.encodeToString(CourseMeta.serializer(), updated))
        assertEquals(updated, roundTrip)
    }
}
