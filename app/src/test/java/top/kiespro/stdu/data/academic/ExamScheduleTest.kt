package top.kiespro.stdu.data.academic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDateTime

class ExamScheduleTest {
    @get:Rule val folder = TemporaryFolder()

    private val now = LocalDateTime.of(2027, 1, 5, 9, 0)
    private val math = ExamItem("高等数学", time = "2027-01-05(09:00-11:00)", seat = "009")

    @Test
    fun countChangesAtEndAndNextExamIsFirst() {
        val physics = ExamItem("物理", time = "2027年1月6日（星期三） 9：00～11：00")
        val english = ExamItem("英语", time = "2027/1/5 14:00:00-16:00:00")
        val previous = ExamItem("数据结构", time = "2026-12-31 10:00-12:00")
        val all = listOf(physics, previous, english, math)
        assertEquals(ExamStatus.UPCOMING, math.slot?.statusAt(now.minusMinutes(1)))
        assertEquals(ExamStatus.IN_PROGRESS, math.slot?.statusAt(now))
        assertEquals(ExamStatus.ENDED, math.slot?.statusAt(now.plusHours(2)))
        val started = summarizeExams(all, now)
        assertEquals("剩 3 场", started.entryText)
        assertEquals(listOf(math, english, physics), started.remaining)
        val finished = summarizeExams(all, now.plusHours(2))
        assertEquals("剩 2 场", finished.entryText)
        assertEquals(listOf(math, previous), finished.ended)
        assertEquals("全部结束", summarizeExams(all, now.plusDays(2)).entryText)
        assertEquals("暂无安排", summarizeExams(emptyList(), now).entryText)
    }

    @Test
    fun undatedAndIncompleteExamsStayVisibleWithoutClaimingAllFinished() {
        val tbd = ExamItem("体育", time = "另行通知")
        val invalid = ExamItem("制图", time = "2027-02-30 10:00-12:00")
        val dateOnly = ExamItem("实习", time = "2027-01-05")
        val startOnly = ExamItem("实验", time = "2027-01-05 08:00")
        val summary = summarizeExams(listOf(tbd, invalid, dateOnly, startOnly, math), now.plusHours(3))
        assertEquals(listOf(tbd, invalid, dateOnly, startOnly), summary.pending)
        assertEquals(listOf(math), summary.ended)
        assertEquals("共 5 场", summary.entryText)
        assertEquals(ExamStatus.ENDED, dateOnly.slot?.statusAt(now.plusDays(1)))
    }

    @Test
    fun cacheSeparatesTermsAndAccountsAndRetainsSuccessfulEmptyResponses() {
        val cache = ExamCache(folder.root)
        val autumn = TermSpec(2026, 1)
        val spring = TermSpec(2026, 2)
        val result = CachedExams("a", 123L, listOf(math))
        cache.save(autumn, result)
        cache.save(spring, result.copy(items = emptyList()))
        val reopened = ExamCache(folder.root)
        assertEquals(result, reopened.load("a", autumn))
        assertEquals(ExamStatus.IN_PROGRESS, reopened.load("a", autumn)?.items?.single()?.slot?.statusAt(now))
        assertEquals(emptyList<ExamItem>(), reopened.load("a", spring)?.items)
        assertNull(reopened.load("b", autumn))
        assertNull(reopened.load("", autumn))
        assertNull(reopened.load("a", TermSpec(2025, 1)))
        reopened.clear()
        assertNull(cache.load("a", autumn))
        assertNull(cache.load("a", spring))
    }
}
