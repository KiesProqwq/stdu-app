package top.kiespro.stdu.data.academic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import top.kiespro.stdu.data.model.CourseBlock
import top.kiespro.stdu.data.model.benbuPeriodTimes
import top.kiespro.stdu.data.model.longshanPeriodTimes
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime

class ScheduleCalendarExportTest {

    private val term = TermSpec(2026, 1)
    private val termStart = LocalDate.of(2026, 8, 31) // 周一
    private val benbu = benbuPeriodTimes()
    private val longshan = longshanPeriodTimes()

    private fun sampleCourse(
        name: String = "高等数学",
        place: String = "基础教学楼J204",
        teacher: String = "张老师",
        campus: String = "本部校区",
        dayOfWeek: Int = 1,
        startPeriod: Int = 1,
        endPeriod: Int = 2,
        weeks: List<Int> = listOf(1, 2, 3),
        weeksText: String = "1-3周",
        isCustom: Boolean = false,
    ) = CourseBlock(
        name = name,
        place = place,
        teacher = teacher,
        campus = campus,
        dayOfWeek = dayOfWeek,
        startPeriod = startPeriod,
        endPeriod = endPeriod,
        weeks = weeks,
        weeksText = weeksText,
        isCustom = isCustom,
    )

    @Test
    fun buildSessionsRespectsScopesHiddenCoursesAndPeriodTimes() {
        val math = sampleCourse(name = "高等数学", dayOfWeek = 1, startPeriod = 1, endPeriod = 2, weeks = listOf(1, 2, 3, 4))
        val hidden = sampleCourse(name = "已隐藏课程", dayOfWeek = 2, startPeriod = 3, endPeriod = 4, weeks = listOf(1, 2))
        val custom = sampleCourse(
            name = "晚自习",
            place = "图书馆三层",
            teacher = "",
            dayOfWeek = 3,
            startPeriod = 11,
            endPeriod = 12,
            weeks = listOf(2, 3, 20), // 20 超出 termWeeks=16 应忽略
            weeksText = "",
            isCustom = true,
        )

        val full = ScheduleCalendarBuilder.buildSessions(
            courses = listOf(math, hidden, custom),
            hiddenCourseKeys = setOf(hidden.stableKey),
            term = term,
            termStart = termStart,
            termWeeks = 16,
            currentWeek = 2,
            periodTimes = benbu,
            scope = CalendarExportScope.FULL_TERM,
        )
        assertEquals(6, full.size)
        assertTrue(full.none { it.courseName == "已隐藏课程" })
        // 校验第 1 周周一 1-2 节（校本部 08:00 - 09:35）
        val first = full.first()
        assertEquals("高等数学", first.courseName)
        assertEquals(LocalDateTime.of(2026, 8, 31, 8, 0), first.startDateTime)
        assertEquals(LocalDateTime.of(2026, 8, 31, 9, 35), first.endDateTime)

        // 校验第 2 周周三 11-12 节（校本部 19:00 - 20:35）
        val studyW2 = full.first { it.courseName == "晚自习" && it.week == 2 }
        assertEquals(LocalDateTime.of(2026, 9, 9, 19, 0), studyW2.startDateTime)
        assertEquals(LocalDateTime.of(2026, 9, 9, 20, 35), studyW2.endDateTime)

        val fromCurrent = ScheduleCalendarBuilder.buildSessions(
            courses = listOf(math, hidden, custom),
            hiddenCourseKeys = setOf(hidden.stableKey),
            term = term,
            termStart = termStart,
            termWeeks = 16,
            currentWeek = 3,
            periodTimes = benbu,
            scope = CalendarExportScope.FROM_CURRENT_WEEK,
        )
        assertTrue(fromCurrent.all { it.week >= 3 })
        assertEquals(3, fromCurrent.size)

        val onlyCurrent = ScheduleCalendarBuilder.buildSessions(
            courses = listOf(math, hidden, custom),
            hiddenCourseKeys = setOf(hidden.stableKey),
            term = term,
            termStart = termStart,
            termWeeks = 16,
            currentWeek = 2,
            periodTimes = benbu,
            scope = CalendarExportScope.CURRENT_WEEK,
        )
        assertTrue(onlyCurrent.all { it.week == 2 })
        assertEquals(2, onlyCurrent.size)
    }

    @Test
    fun buildSessionsSupportsLongshanScheduleAndDistinctConflictUids() {
        val a = sampleCourse(name = "大学英语", place = "龙山A101", dayOfWeek = 1, startPeriod = 1, endPeriod = 2, weeks = listOf(1))
        val b = sampleCourse(name = "体育选项", place = "龙山操场", dayOfWeek = 1, startPeriod = 1, endPeriod = 2, weeks = listOf(1))

        val sessions = ScheduleCalendarBuilder.buildSessions(
            courses = listOf(a, b),
            hiddenCourseKeys = emptySet(),
            term = term,
            termStart = termStart,
            termWeeks = 16,
            currentWeek = 1,
            periodTimes = longshan,
            scope = CalendarExportScope.CURRENT_WEEK,
        )
        assertEquals(2, sessions.size)
        // 龙山作息 1-2 节：08:10 - 09:45
        assertEquals(LocalDateTime.of(2026, 8, 31, 8, 10), sessions[0].startDateTime)
        assertEquals(LocalDateTime.of(2026, 8, 31, 9, 45), sessions[0].endDateTime)
        assertNotEquals(sessions[0].uid, sessions[1].uid)
        assertNotEquals(sessions[0].customUri, sessions[1].customUri)
    }

    @Test
    fun buildIcsFollowsRfc5545EscapingLineFoldingTimezoneAndAlarms() {
        val trickyCourse = sampleCourse(
            name = "毛泽东思想和中国特色社会主义理论体系概论（实践）,A;B\\C",
            place = "基础教学楼J204,东区;1层",
            teacher = "李四",
            dayOfWeek = 2,
            startPeriod = 3,
            endPeriod = 4,
            weeks = listOf(1),
            weeksText = "1周",
        )
        val sessions = ScheduleCalendarBuilder.buildSessions(
            courses = listOf(trickyCourse),
            hiddenCourseKeys = emptySet(),
            term = term,
            termStart = termStart,
            termWeeks = 16,
            currentWeek = 1,
            periodTimes = benbu,
            scope = CalendarExportScope.CURRENT_WEEK,
        )
        val generated = Instant.parse("2026-08-30T10:00:00Z")
        val ics = ScheduleCalendarBuilder.buildIcs(
            sessions = sessions,
            termLabel = term.label,
            reminderMinutes = 15,
            generatedAtUtc = generated,
        )

        // 严格 CRLF 行尾：去掉所有 \r\n 后不应残留孤立 \r 或 \n
        val stripped = ics.replace("\r\n", "")
        assertFalse("存在孤立 LF", '\n' in stripped)
        assertFalse("存在孤立 CR", '\r' in stripped)
        assertTrue(ics.endsWith("END:VCALENDAR\r\n"))

        // RFC 5545 折行约束：每条物理行 <= 75 UTF-8 字节，且不包含 UTF-8 破损替换符
        val physicalLines = ics.split("\r\n").dropLast(1)
        for (line in physicalLines) {
            val bytes = line.toByteArray(Charsets.UTF_8).size
            assertTrue("行字节超限 ($bytes > 75): $line", bytes <= 75)
            assertFalse("出现乱码替换符: $line", '\uFFFD' in line)
        }

        // 反折行后校验关键字段与转义
        val unfolded = ics.replace("\r\n ", "")
        assertTrue(unfolded.contains("BEGIN:VTIMEZONE\r\nTZID:Asia/Shanghai\r\n"))
        assertTrue(unfolded.contains("DTSTAMP:20260830T100000Z\r\n"))
        assertTrue(unfolded.contains("DTSTART;TZID=Asia/Shanghai:20260901T095000\r\n"))
        assertTrue(unfolded.contains("DTEND;TZID=Asia/Shanghai:20260901T112500\r\n"))
        assertTrue(unfolded.contains("SUMMARY:毛泽东思想和中国特色社会主义理论体系概论（实践）\\,A\\;B\\\\C\r\n"))
        assertTrue(unfolded.contains("LOCATION:基础教学楼J204\\,东区\\;1层\r\n"))
        assertTrue(unfolded.contains("BEGIN:VALARM\r\nACTION:DISPLAY\r\nTRIGGER:-PT15M\r\n"))

        // 关闭提醒时不应生成 VALARM
        val noAlarmIcs = ScheduleCalendarBuilder.buildIcs(
            sessions = sessions,
            termLabel = term.label,
            reminderMinutes = 0,
            generatedAtUtc = generated,
        )
        assertFalse(noAlarmIcs.contains("BEGIN:VALARM"))
    }

    @Test
    fun formatWeeksCompactAndSanitizeFileNameWorkProperly() {
        assertEquals("1-3、5、7-9周", ScheduleCalendarBuilder.formatWeeksCompact(listOf(3, 1, 2, 5, 7, 8, 9, 2)))
        assertEquals("", ScheduleCalendarBuilder.formatWeeksCompact(emptyList()))
        assertEquals("铁大通课表_2026-2027_第1学期_整学期.ics", ScheduleCalendarBuilder.buildExportFileName(term, CalendarExportScope.FULL_TERM, 3))
        assertEquals("a_b_c.ics", SystemCalendarSync.sanitizeFileName("a/b:c", ".ics"))
    }
}
