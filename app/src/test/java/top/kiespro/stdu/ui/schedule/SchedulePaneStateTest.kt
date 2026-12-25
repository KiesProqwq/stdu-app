package top.kiespro.stdu.ui.schedule

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import top.kiespro.stdu.data.model.CourseBlock
import top.kiespro.stdu.data.model.CourseNote
import top.kiespro.stdu.data.model.NoteKind
import top.kiespro.stdu.data.model.benbuPeriodTimes
import top.kiespro.stdu.data.xuexitong.ChangeKind
import top.kiespro.stdu.data.xuexitong.HomeworkStatus
import top.kiespro.stdu.data.xuexitong.NoticeCategory
import top.kiespro.stdu.data.xuexitong.ScheduleChange
import top.kiespro.stdu.data.xuexitong.SubmitState
import top.kiespro.stdu.data.xuexitong.TaskItem
import top.kiespro.stdu.data.xuexitong.TaskKind
import top.kiespro.stdu.data.xuexitong.TaskStatus
import top.kiespro.stdu.data.xuexitong.XuexitongNotice
import java.time.LocalDate
import java.time.LocalTime

class SchedulePaneStateTest {

    private val termStart = LocalDate.of(2026, 9, 7) // 周一，第 1 周
    private val periods = benbuPeriodTimes()

    private fun course(
        name: String,
        dayOfWeek: Int = 1,
        startPeriod: Int = 1,
        endPeriod: Int = 2,
        weeks: List<Int> = (1..16).toList(),
        teacher: String = "张老师",
        place: String = "明科楼713",
        isCustom: Boolean = false,
    ) = CourseBlock(
        name = name,
        place = place,
        teacher = teacher,
        campus = "校本部",
        dayOfWeek = dayOfWeek,
        startPeriod = startPeriod,
        endPeriod = endPeriod,
        weeks = weeks,
        weeksText = "",
        isCustom = isCustom,
    )

    private fun note(
        id: String,
        course: String,
        kind: NoteKind = NoteKind.NOTE,
        done: Boolean = false,
        remindAt: Long? = null,
        updatedAt: Long = 100L,
    ) = CourseNote(
        id = id,
        course = course,
        kind = kind,
        content = "内容-$id",
        remindAt = remindAt,
        done = done,
        createdAt = updatedAt,
        updatedAt = updatedAt,
    )

    private fun dummyNotice(id: String, title: String = "作业通知", content: String = "") =
        XuexitongNotice(
            id = id,
            title = title,
            content = content,
            category = NoticeCategory.HOMEWORK,
        )

    private fun task(
        key: String,
        courseName: String,
        title: String = "第一次作业",
        status: TaskStatus = TaskStatus.OPEN,
        deadlineMillis: Long? = 10_000L,
        homeworkStatus: HomeworkStatus? = null,
        content: String = "",
    ) = TaskItem(
        key = key,
        kind = TaskKind.HOMEWORK,
        courseName = courseName,
        title = title,
        deadlineMillis = deadlineMillis,
        deadlineEstimated = false,
        status = status,
        submitState = SubmitState.UNKNOWN,
        reminderCount = 1,
        latest = dummyNotice(key, title, content),
        longWindow = false,
        homeworkStatus = homeworkStatus,
    )

    @Test
    fun courseSelectionKeyMatchesStableKeyAndResolvesVisibleOnly() {
        val math = course("高等数学", dayOfWeek = 1, startPeriod = 1, endPeriod = 2)
        val key = courseSelectionKey(math)
        assertEquals(math.stableKey, key)

        assertEquals(math, resolveSelectedCourse(listOf(math), emptySet(), key))
        assertNull(resolveSelectedCourse(listOf(math), setOf(key), key))
        assertNull(resolveSelectedCourse(listOf(math), emptySet(), null))
    }

    @Test
    fun resolveDefaultCoursePrefersOngoingThenUpcomingThenLaterInWeek() {
        val c1 = course("高等数学", dayOfWeek = 1, startPeriod = 1, endPeriod = 2) // 08:00 - 09:35
        val c2 = course("数据结构", dayOfWeek = 1, startPeriod = 3, endPeriod = 4) // 09:50 - 11:25
        val c3 = course("操作系统", dayOfWeek = 3, startPeriod = 1, endPeriod = 2)
        val all = listOf(c1, c2, c3)

        // 正在上第 1-2 节
        val ongoing = resolveDefaultCourse(
            courses = all,
            hiddenCourses = emptySet(),
            week = 1,
            today = LocalDate.of(2026, 9, 7),
            now = LocalTime.of(8, 30),
            termStart = termStart,
            termWeeks = 16,
            periodTimes = periods,
        )
        assertEquals("高等数学", ongoing?.name)

        // 第 1-2 节刚下课，选今日下一节
        val nextToday = resolveDefaultCourse(
            courses = all,
            hiddenCourses = emptySet(),
            week = 1,
            today = LocalDate.of(2026, 9, 7),
            now = LocalTime.of(9, 40),
            termStart = termStart,
            termWeeks = 16,
            periodTimes = periods,
        )
        assertEquals("数据结构", nextToday?.name)

        // 周一晚上下课后，优先本周后续天（周三）
        val laterInWeek = resolveDefaultCourse(
            courses = all,
            hiddenCourses = emptySet(),
            week = 1,
            today = LocalDate.of(2026, 9, 7),
            now = LocalTime.of(20, 0),
            termStart = termStart,
            termWeeks = 16,
            periodTimes = periods,
        )
        assertEquals("操作系统", laterInWeek?.name)

        // 切换到没有课的第 18 周时返回 null
        val emptyWeek = resolveDefaultCourse(
            courses = all,
            hiddenCourses = emptySet(),
            week = 18,
            today = LocalDate.of(2026, 9, 7),
            now = LocalTime.of(8, 30),
            termStart = termStart,
            termWeeks = 16,
            periodTimes = periods,
        )
        assertNull(emptyWeek)
    }

    @Test
    fun nextTabOnCourseTapKeepsNotesAndSwitchesTodoOrDetailToDetail() {
        assertEquals(ScheduleSideTab.DETAIL, nextTabOnCourseTap(ScheduleSideTab.DETAIL))
        assertEquals(ScheduleSideTab.DETAIL, nextTabOnCourseTap(ScheduleSideTab.TODO))
        assertEquals(ScheduleSideTab.NOTES, nextTabOnCourseTap(ScheduleSideTab.NOTES))
    }

    @Test
    fun findConflictGroupForCourseReturnsOverlappingGroupOnly() {
        val a = course("软件工程", dayOfWeek = 2, startPeriod = 3, endPeriod = 4)
        val b = course("实验加课", dayOfWeek = 2, startPeriod = 4, endPeriod = 5, isCustom = true)
        val solo = course("大学英语", dayOfWeek = 4, startPeriod = 1, endPeriod = 2)

        val conflict = findConflictGroupForCourse(listOf(a, b, solo), emptySet(), week = 1, selected = b)
        assertNotNull(conflict)
        assertTrue(conflict!!.hasConflict)
        assertEquals(2, conflict.courses.size)

        assertNull(findConflictGroupForCourse(listOf(a, b, solo), emptySet(), week = 1, selected = solo))
        // 隐藏冲突项后不再视为冲突
        assertNull(findConflictGroupForCourse(listOf(a, b, solo), setOf(a.stableKey), week = 1, selected = b))
    }

    @Test
    fun preferredWeekForCourseNavigatesSmartlyAcrossWeeks() {
        val oddCourse = course("计算机网络", weeks = listOf(1, 3, 5, 7))
        // 当前周已有该课 -> 无需切周
        assertNull(preferredWeekForCourse(oddCourse, currentWeek = 3, realWeek = 3, termWeeks = 16))
        // 当前在第 2 周、真实在第 5 周 -> 优先切到真实周 5
        assertEquals(5, preferredWeekForCourse(oddCourse, currentWeek = 2, realWeek = 5, termWeeks = 16))
        // 真实周没有课 -> 优先当前周之后的最近一周
        assertEquals(3, preferredWeekForCourse(oddCourse, currentWeek = 2, realWeek = 2, termWeeks = 16))
        // 当前周晚于所有排课周 -> 回退到距离最近的周 7
        assertEquals(7, preferredWeekForCourse(oddCourse, currentWeek = 12, realWeek = 12, termWeeks = 16))
    }

    @Test
    fun courseNameMatchingHandlesSuffixesAndLinksToCurrentWeek() {
        assertTrue(courseNameMatches("WEB应用开发技术", "WEB应用开发技术（2026春）"))
        assertTrue(courseNameMatches("软件工程（卓越班）", "软件工程"))
        assertFalse(courseNameMatches("高等数学", "大学物理"))
        assertFalse(courseNameMatches("A", "AB"))

        val w1 = course("软件工程", dayOfWeek = 1, startPeriod = 1, endPeriod = 2, weeks = listOf(1, 2))
        val w5 = course("软件工程", dayOfWeek = 4, startPeriod = 6, endPeriod = 7, weeks = listOf(5, 6))
        val matched = matchCourseNameForLink("软件工程（2026春）", listOf(w1, w5), preferredWeek = 5)
        assertEquals(w5, matched)
    }

    @Test
    fun filterNotesForPaneAppliesScopeUndoneAndOrdering() {
        val n1 = note("1", "软件工程", NoteKind.NOTE, done = true, updatedAt = 500L)
        val n2 = note("2", "软件工程", NoteKind.HOMEWORK, done = false, remindAt = 3000L, updatedAt = 200L)
        val n3 = note("3", "软件工程", NoteKind.POINT, done = false, remindAt = 1000L, updatedAt = 100L)
        val n4 = note("4", "操作系统", NoteKind.HOMEWORK, done = false, remindAt = 500L, updatedAt = 600L)

        val currentCourseAll = filterNotesForPane(
            notes = listOf(n1, n2, n3, n4),
            scope = NotesScopeFilter.CURRENT_COURSE,
            selectedCourseName = "软件工程",
            undoneOnly = false,
        )
        // 未完成按提醒时间升序，已完成沉底
        assertEquals(listOf("3", "2", "1"), currentCourseAll.map { it.id })

        val allUndone = filterNotesForPane(
            notes = listOf(n1, n2, n3, n4),
            scope = NotesScopeFilter.ALL_COURSES,
            selectedCourseName = "软件工程",
            undoneOnly = true,
        )
        assertEquals(listOf("4", "3", "2"), allUndone.map { it.id })
    }

    @Test
    fun filterTodoNotesPrioritizesHomeworkThenRemindThenPoint() {
        val hw = note("hw", "软件工程", NoteKind.HOMEWORK, done = false, updatedAt = 100L)
        val rem = note("rem", "软件工程", NoteKind.NOTE, done = false, remindAt = 2000L, updatedAt = 50L)
        val point = note("pt", "软件工程", NoteKind.POINT, done = false, updatedAt = 300L)
        val plain = note("plain", "软件工程", NoteKind.NOTE, done = false, updatedAt = 900L)
        val doneHw = note("done", "软件工程", NoteKind.HOMEWORK, done = true, updatedAt = 999L)

        val result = filterTodoNotes(
            notes = listOf(plain, point, doneHw, rem, hw),
            scope = TodoScopeFilter.ALL,
            selectedCourseName = null,
        )
        assertEquals(listOf("hw", "rem", "pt", "plain"), result.map { it.id })
    }

    @Test
    fun filterTasksAndChangesForCourseAndPendingTodoCount() {
        val t1 = task("t1", "软件工程（2026春）", status = TaskStatus.URGENT, deadlineMillis = 5000L)
        val t2 = task("t2", "操作系统", status = TaskStatus.OPEN, deadlineMillis = 3000L)
        val t3 = task("t3", "软件工程", status = TaskStatus.OPEN, homeworkStatus = HomeworkStatus.SUBMITTED)
        val t4 = task("t4", "软件工程", status = TaskStatus.CLOSED)

        val filtered = filterTasksForCourse(
            tasks = listOf(t3, t2, t1),
            scope = TodoScopeFilter.CURRENT_COURSE,
            selectedCourseName = "软件工程",
        )
        assertEquals(listOf("t1", "t3"), filtered.map { it.key })

        val ch1 = ScheduleChange(
            noticeId = "c1",
            courseName = "软件工程（1班）",
            kind = ChangeKind.MOVE,
            toDate = LocalDate.of(2026, 9, 10),
            toStartPeriod = 3,
            toEndPeriod = 4,
            fromStartPeriod = 1,
            fromEndPeriod = 2,
            place = "K708",
            excerpt = "调课到周四3-4节",
            notice = dummyNotice("c1", "调课通知"),
        )
        val ch2 = ch1.copy(noticeId = "c2", courseName = "计算机网络")
        assertEquals(
            listOf("c1"),
            filterChangesForCourse(listOf(ch1, ch2), TodoScopeFilter.CURRENT_COURSE, "软件工程").map { it.noticeId },
        )

        val notes = listOf(
            note("n1", "软件工程", done = false),
            note("n2", "软件工程", done = true),
        )
        // n1 未完成(1) + t1(1) + t2(1); t3 已提交(0), t4 已关闭(0)
        assertEquals(3, countPendingTodos(notes, listOf(t1, t2, t3, t4), emptySet()))
        // 手动标记 t1 完成后减少 1
        assertEquals(2, countPendingTodos(notes, listOf(t1, t2, t3, t4), setOf("t1")))
    }

    @Test
    fun formatWeeksSummaryCompressesConsecutiveRanges() {
        assertEquals("1-4、6、8-10周", formatWeeksSummary(listOf(8, 1, 2, 3, 4, 6, 9, 10, 2)))
        assertEquals("—", formatWeeksSummary(emptyList()))
    }
}
