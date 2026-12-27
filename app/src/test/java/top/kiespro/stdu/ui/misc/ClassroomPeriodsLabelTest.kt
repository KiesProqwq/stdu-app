package top.kiespro.stdu.ui.misc

import org.junit.Assert.assertEquals
import org.junit.Test

class ClassroomPeriodsLabelTest {
    @Test
    fun singleRangeAndAllDayRespectCampusPeriodCount() {
        assertEquals("第9节", classroomPeriodsLabel(setOf(9), 13))
        assertEquals("4-13节", classroomPeriodsLabel((4..13).toSet(), 13))
        assertEquals("3-13节", classroomPeriodsLabel((3..13).toSet(), 13))
        assertEquals("全天", classroomPeriodsLabel((1..11).toSet(), 11))
        assertEquals("1-11节", classroomPeriodsLabel((1..11).toSet(), 13))
    }

    @Test
    fun disjointRangesRetainGapsAndSortByPeriod() {
        assertEquals("1、3-5、9、11-13节", classroomPeriodsLabel(setOf(13, 3, 12, 5, 1, 11, 9, 4), 13))
    }
}
