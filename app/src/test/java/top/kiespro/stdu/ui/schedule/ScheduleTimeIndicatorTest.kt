package top.kiespro.stdu.ui.schedule

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import top.kiespro.stdu.data.model.PeriodTime
import top.kiespro.stdu.data.model.benbuPeriodTimes
import top.kiespro.stdu.data.model.longshanPeriodTimes
import java.time.LocalDate
import java.time.LocalTime

class ScheduleTimeIndicatorTest {

    private val benbu = benbuPeriodTimes()
    private val longshan = longshanPeriodTimes()

    @Test
    fun beforeFirstAndAfterLastClampToScheduleEdges() {
        val before = calculateCurrentTimeIndicator(LocalTime.of(7, 45), benbu, benbu.size)
        assertNotNull(before)
        assertEquals(TimeIndicatorZone.BEFORE_FIRST, before!!.zone)
        assertEquals(0f, before.rowPosition, 0.0001f)
        assertNull(before.activePeriod)

        val exactEnd = calculateCurrentTimeIndicator(LocalTime.of(21, 25), benbu, benbu.size)
        assertNotNull(exactEnd)
        assertEquals(TimeIndicatorZone.AFTER_LAST, exactEnd!!.zone)
        assertEquals(13f, exactEnd.rowPosition, 0.0001f)
        assertNull(exactEnd.activePeriod)

        val lateLongshan = calculateCurrentTimeIndicator(LocalTime.of(22, 30), longshan, maxPeriod = 12)
        assertNotNull(lateLongshan)
        assertEquals(TimeIndicatorZone.AFTER_LAST, lateLongshan!!.zone)
        // 龙山作息共 11 节，即使网格因特殊课延到 12 行，末节后仍停靠在第 11 节底缘
        assertEquals(11f, lateLongshan.rowPosition, 0.0001f)
        assertNull(lateLongshan.activePeriod)
    }

    @Test
    fun inPeriodInterpolatesLinearlyAndMarksActivePeriod() {
        // 校本部第 1 节 08:00 - 08:45
        val start = calculateCurrentTimeIndicator(LocalTime.of(8, 0, 0), benbu, benbu.size)!!
        assertEquals(TimeIndicatorZone.IN_PERIOD, start.zone)
        assertEquals(0f, start.rowPosition, 0.0001f)
        assertEquals(1, start.activePeriod)

        val mid = calculateCurrentTimeIndicator(LocalTime.of(8, 22, 30), benbu, benbu.size)!!
        assertEquals(TimeIndicatorZone.IN_PERIOD, mid.zone)
        assertEquals(0.5f, mid.rowPosition, 0.0001f)
        assertEquals(1, mid.activePeriod)

        // 校本部第 6 节 14:00 - 14:45，14:15 应为 5 + 1/3
        val afternoon = calculateCurrentTimeIndicator(LocalTime.of(14, 15, 0), benbu, benbu.size)!!
        assertEquals(TimeIndicatorZone.IN_PERIOD, afternoon.zone)
        assertEquals(5f + 1f / 3f, afternoon.rowPosition, 0.0001f)
        assertEquals(6, afternoon.activePeriod)

        // 龙山第 1 节 08:10 - 08:55，08:05 仍为开课前，08:32:30 为第 1 节中点
        val lsBefore = calculateCurrentTimeIndicator(LocalTime.of(8, 5), longshan, longshan.size)!!
        assertEquals(TimeIndicatorZone.BEFORE_FIRST, lsBefore.zone)
        assertEquals(0f, lsBefore.rowPosition, 0.0001f)

        val lsMid = calculateCurrentTimeIndicator(LocalTime.of(8, 32, 30), longshan, longshan.size)!!
        assertEquals(TimeIndicatorZone.IN_PERIOD, lsMid.zone)
        assertEquals(0.5f, lsMid.rowPosition, 0.0001f)
        assertEquals(1, lsMid.activePeriod)
    }

    @Test
    fun breaksAndLunchRestOnPeriodBoundaryWithoutActivePeriod() {
        // 小课间 08:45 - 08:50（第 1 节与第 2 节之间）
        val atBell = calculateCurrentTimeIndicator(LocalTime.of(8, 45), benbu, benbu.size)!!
        assertEquals(TimeIndicatorZone.IN_BREAK, atBell.zone)
        assertEquals(1f, atBell.rowPosition, 0.0001f)
        assertNull(atBell.activePeriod)

        // 大课间 09:35 - 09:50（第 2 节与第 3 节之间）
        val longBreak = calculateCurrentTimeIndicator(LocalTime.of(9, 42), benbu, benbu.size)!!
        assertEquals(TimeIndicatorZone.IN_BREAK, longBreak.zone)
        assertEquals(2f, longBreak.rowPosition, 0.0001f)
        assertNull(longBreak.activePeriod)

        // 校本部午休 12:15 - 14:00（第 5 节与第 6 节之间）
        val benbuLunch = calculateCurrentTimeIndicator(LocalTime.of(13, 0), benbu, benbu.size)!!
        assertEquals(TimeIndicatorZone.IN_BREAK, benbuLunch.zone)
        assertEquals(5f, benbuLunch.rowPosition, 0.0001f)
        assertNull(benbuLunch.activePeriod)

        // 龙山午休 11:35 - 14:00（第 4 节与第 5 节之间）
        val lsLunch = calculateCurrentTimeIndicator(LocalTime.of(12, 30), longshan, longshan.size)!!
        assertEquals(TimeIndicatorZone.IN_BREAK, lsLunch.zone)
        assertEquals(4f, lsLunch.rowPosition, 0.0001f)
        assertNull(lsLunch.activePeriod)
    }

    @Test
    fun positionIsMonotonicallyNonDecreasingAcrossFullDay() {
        var prev = -1f
        for (minute in 0 until 24 * 60) {
            val pos = calculateCurrentTimeIndicator(
                now = LocalTime.of(minute / 60, minute % 60),
                periodTimes = benbu,
                maxPeriod = benbu.size,
            )!!
            assertTrue("minute=$minute: ${pos.rowPosition} < $prev", pos.rowPosition >= prev)
            assertTrue("minute=$minute out of range", pos.rowPosition in 0f..benbu.size.toFloat())
            prev = pos.rowPosition
        }
    }

    @Test
    fun handlesBackToBackAndMalformedCustomSchedules() {
        val backToBack = listOf(
            PeriodTime(1, 8, 0, 8, 45),
            PeriodTime(2, 8, 45, 9, 30),
        )
        val seam = calculateCurrentTimeIndicator(LocalTime.of(8, 45), backToBack, 2)!!
        assertEquals(TimeIndicatorZone.IN_PERIOD, seam.zone)
        assertEquals(1f, seam.rowPosition, 0.0001f)
        assertEquals(2, seam.activePeriod)

        val malformed = listOf(
            PeriodTime(1, 9, 0, 8, 0), // end <= start
        )
        assertNull(calculateCurrentTimeIndicator(LocalTime.of(8, 30), malformed, 8))
        assertNull(calculateCurrentTimeIndicator(LocalTime.of(8, 30), emptyList(), 8))
        assertNull(calculateCurrentTimeIndicator(LocalTime.of(8, 30), benbu, 0))
    }

    @Test
    fun resolveTodayColumnIndexRespectsWeekAndWeekendVisibility() {
        val weekStart = LocalDate.of(2026, 9, 7) // 周一
        assertEquals(0, resolveTodayColumnIndex(1..7, weekStart, LocalDate.of(2026, 9, 7)))
        assertEquals(2, resolveTodayColumnIndex(1..7, weekStart, LocalDate.of(2026, 9, 9)))
        assertEquals(5, resolveTodayColumnIndex(1..7, weekStart, LocalDate.of(2026, 9, 12))) // 周六
        // 隐藏周末时，周六/周日不显示红线
        assertNull(resolveTodayColumnIndex(1..5, weekStart, LocalDate.of(2026, 9, 12)))
        assertNull(resolveTodayColumnIndex(1..5, weekStart, LocalDate.of(2026, 9, 13)))
        // 非本周（today == null 或日期不在本周）不显示红线
        assertNull(resolveTodayColumnIndex(1..7, weekStart, null))
        assertNull(resolveTodayColumnIndex(1..7, weekStart, LocalDate.of(2026, 9, 14)))
    }
}
