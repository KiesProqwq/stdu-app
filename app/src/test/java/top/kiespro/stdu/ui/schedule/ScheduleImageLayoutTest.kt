package top.kiespro.stdu.ui.schedule

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import top.kiespro.stdu.data.model.CourseBlock
import top.kiespro.stdu.data.model.benbuPeriodTimes
import top.kiespro.stdu.data.model.longshanPeriodTimes

class ScheduleImageLayoutTest {

    private fun block(
        name: String,
        day: Int = 1,
        start: Int = 1,
        end: Int = 2,
        weeks: List<Int> = listOf(1, 2, 3),
    ) = CourseBlock(
        name = name,
        place = "J101",
        teacher = "王老师",
        campus = "本部",
        dayOfWeek = day,
        startPeriod = start,
        endPeriod = end,
        weeks = weeks,
        weeksText = "",
    )

    @Test
    fun filterCoursesSeparatesWeeklyAndFullTermAndDropsHidden() {
        val w1 = block("高数", weeks = listOf(1, 2))
        val w9 = block("物理实验", weeks = listOf(9, 10))
        val hidden = block("隐藏课", weeks = listOf(1, 9))

        val week1 = ScheduleImageLayout.filterCourses(
            allCourses = listOf(w1, w9, hidden),
            hiddenCourseKeys = setOf(hidden.stableKey),
            scope = ScheduleImageScope.CURRENT_WEEK,
            week = 1,
            termWeeks = 16,
        )
        assertEquals(listOf("高数"), week1.map { it.name })

        val full = ScheduleImageLayout.filterCourses(
            allCourses = listOf(w1, w9, hidden),
            hiddenCourseKeys = setOf(hidden.stableKey),
            scope = ScheduleImageScope.FULL_TERM,
            week = 1,
            termWeeks = 16,
        )
        assertEquals(listOf("高数", "物理实验"), full.map { it.name })
    }

    @Test
    fun identicalTwoPeriodConflictSplitsVerticallyPreservingFullColumnWidth() {
        val firstHalf = block("大学物理", day = 1, start = 1, end = 2, weeks = (1..8).toList())
        val secondHalf = block("物理实验", day = 1, start = 1, end = 2, weeks = (9..16).toList())

        val placed = ScheduleImageLayout.layoutDayCourses(listOf(firstHalf, secondHalf))
        assertEquals(2, placed.size)
        // 纵向切分保留 100% 列宽，中文课名更易读
        assertEquals(0f, placed[0].colFractionStart, 0.001f)
        assertEquals(1f, placed[0].colFractionEnd, 0.001f)
        assertEquals(0f, placed[0].rowStart, 0.001f)
        assertEquals(1f, placed[0].rowEnd, 0.001f)

        assertEquals(0f, placed[1].colFractionStart, 0.001f)
        assertEquals(1f, placed[1].colFractionEnd, 0.001f)
        assertEquals(1f, placed[1].rowStart, 0.001f)
        assertEquals(2f, placed[1].rowEnd, 0.001f)
        assertTrue(placed[0].compact && placed[1].compact)
    }

    @Test
    fun staggeredOrTripleConflictsSplitIntoNonOverlappingLanes() {
        val a = block("课A", day = 2, start = 1, end = 3)
        val b = block("课B", day = 2, start = 2, end = 4)
        val c = block("课C", day = 2, start = 3, end = 5)
        val lone = block("晚课", day = 2, start = 11, end = 12)

        val placed = ScheduleImageLayout.layoutDayCourses(listOf(a, b, c, lone))
        assertEquals(4, placed.size)

        val loneCard = placed.first { it.course.name == "晚课" }
        assertEquals(0f, loneCard.colFractionStart, 0.001f)
        assertEquals(1f, loneCard.colFractionEnd, 0.001f)
        assertFalse(loneCard.compact)

        // 任意两张卡片矩形在二维空间互不重叠
        for (i in placed.indices) {
            for (j in i + 1 until placed.size) {
                val r1 = placed[i]
                val r2 = placed[j]
                val xOverlap = r1.colFractionStart < r2.colFractionEnd - 0.001f &&
                    r2.colFractionStart < r1.colFractionEnd - 0.001f
                val yOverlap = r1.rowStart < r2.rowEnd - 0.001f &&
                    r2.rowStart < r1.rowEnd - 0.001f
                assertFalse("${r1.course.name} 与 ${r2.course.name} 发生重叠", xOverlap && yOverlap)
            }
        }
    }

    @Test
    fun computeMetricsProducesFullHdLongImageAndLockscreenWallpaper() {
        val benbuLong = ScheduleImageLayout.computeMetrics(
            width = ScheduleImageLayout.FULL_HD_WIDTH,
            layoutMode = ScheduleImageLayoutMode.LONG_IMAGE,
            periodTimes = benbuPeriodTimes(),
            courses = emptyList(),
        )
        assertEquals(1440, benbuLong.width)
        assertEquals(13, benbuLong.maxPeriod)
        assertTrue(benbuLong.height > 2300)

        val longshanLong = ScheduleImageLayout.computeMetrics(
            width = ScheduleImageLayout.FULL_HD_WIDTH,
            layoutMode = ScheduleImageLayoutMode.LONG_IMAGE,
            periodTimes = longshanPeriodTimes(),
            courses = emptyList(),
        )
        assertEquals(11, longshanLong.maxPeriod)
        assertTrue(longshanLong.height < benbuLong.height)

        val wallpaper = ScheduleImageLayout.computeMetrics(
            width = ScheduleImageLayout.FULL_HD_WIDTH,
            layoutMode = ScheduleImageLayoutMode.WALLPAPER,
            periodTimes = benbuPeriodTimes(),
            courses = emptyList(),
        )
        assertEquals(1440, wallpaper.width)
        assertTrue("锁屏壁纸高度应达到 9:20 比例", wallpaper.height >= 3200)
        assertTrue("锁屏壁纸顶部应留出 >=20% 时钟安全区", wallpaper.topSafePadding / wallpaper.height >= 0.20f)
        val gridBottom = wallpaper.topSafePadding + wallpaper.headerHeight + wallpaper.dayHeaderHeight +
            wallpaper.rowHeight * wallpaper.maxPeriod + wallpaper.footerHeight
        assertTrue("锁屏底部应保留安全边距", gridBottom + wallpaper.bottomSafePadding <= wallpaper.height + 2f)

        val preview = ScheduleImageLayout.computeMetrics(
            width = ScheduleImageLayout.PREVIEW_WIDTH,
            layoutMode = ScheduleImageLayoutMode.WALLPAPER,
            periodTimes = benbuPeriodTimes(),
            courses = emptyList(),
        )
        assertEquals(720, preview.width)
        assertEquals(wallpaper.height / 2, preview.height)
    }
}
