package top.kiespro.stdu.notify

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import top.kiespro.stdu.data.ekta.EktaMyActivity
import top.kiespro.stdu.data.model.CourseBlock
import top.kiespro.stdu.data.model.benbuPeriodTimes
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class LiveIslandPlannerTest {

    private val zone = ZoneId.of("Asia/Shanghai")
    private val termStart = LocalDate.of(2026, 9, 7) // 周一，第 1 周
    private val periods = benbuPeriodTimes()

    private fun millis(year: Int, month: Int, day: Int, hour: Int, min: Int, sec: Int = 0): Long =
        ZonedDateTime.of(year, month, day, hour, min, sec, 0, zone).toInstant().toEpochMilli()

    private fun course(
        name: String,
        place: String,
        dayOfWeek: Int,
        startPeriod: Int,
        endPeriod: Int,
        weeks: List<Int> = (1..16).toList(),
    ) = CourseBlock(
        name = name,
        place = place,
        teacher = "张老师",
        campus = "校本部",
        dayOfWeek = dayOfWeek,
        startPeriod = startPeriod,
        endPeriod = endPeriod,
        weeks = weeks,
        weeksText = "1-16周",
    )

    @Test
    fun courseIslandDormantBeforeWindowAndTargetsExactLeadTime() {
        val math = course("高等数学（A班）", "第3教学楼301", dayOfWeek = 1, startPeriod = 1, endPeriod = 2)
        // 周一 07:30（距离 08:00 上课 30 分钟，未进入 20 分钟窗口）
        val now = millis(2026, 9, 7, 7, 30)
        val plan = CourseLiveIslandPlanner.resolve(
            courses = listOf(math),
            periodTimes = periods,
            termStart = termStart,
            termWeeks = 16,
            nowMs = now,
            zone = zone,
        )
        assertNull(plan.active)
        assertEquals(millis(2026, 9, 7, 7, 40), plan.nextAlarmAtMs)
        assertEquals(millis(2026, 9, 7, 7, 40), plan.nextReminderAtMs)
    }

    @Test
    fun courseIslandActiveAcross20MinuteCountdownAndCappedAtClassStart() {
        val math = course("高等数学（A班）", "第3教学楼301", dayOfWeek = 1, startPeriod = 1, endPeriod = 2)
        val startMs = millis(2026, 9, 7, 8, 0)

        // 07:40:00（刚好 T-20 分钟）
        val atStart = CourseLiveIslandPlanner.resolve(
            courses = listOf(math),
            periodTimes = periods,
            termStart = termStart,
            termWeeks = 16,
            nameOverrides = mapOf("高等数学" to "高数"),
            nowMs = millis(2026, 9, 7, 7, 40),
            zone = zone,
        )
        val active0 = atStart.active
        assertNotNull(active0)
        assertEquals("高数", active0!!.displayName)
        assertEquals("3教301", active0.place)
        assertEquals(20, active0.minutesLeft)
        assertEquals(0, active0.progress)
        assertEquals("20分后", active0.shortChipText)
        assertEquals(millis(2026, 9, 7, 7, 41, 1), atStart.nextAlarmAtMs)

        // 07:50:00（T-10 分钟）
        val atMid = CourseLiveIslandPlanner.resolve(
            courses = listOf(math),
            periodTimes = periods,
            termStart = termStart,
            termWeeks = 16,
            nowMs = millis(2026, 9, 7, 7, 50),
            zone = zone,
        )
        assertEquals(millis(2026, 9, 7, 7, 55), atMid.wakeAtMs)
        assertEquals(millis(2026, 9, 14, 7, 40), atMid.nextReminderAtMs)
        val midActive = atMid.active!!
        assertEquals(10, midActive.minutesLeft)
        assertEquals(50, midActive.progress)
        assertEquals("10分后", midActive.shortChipText)

        // 07:59:30（最后 30 秒：下次唤醒对齐开课 +1s 撤回灵动岛）
        val atEnd = CourseLiveIslandPlanner.resolve(
            courses = listOf(math),
            periodTimes = periods,
            termStart = termStart,
            termWeeks = 16,
            nowMs = millis(2026, 9, 7, 7, 59, 30),
            zone = zone,
        )
        assertEquals(startMs + 1_000L, atEnd.wakeAtMs)
        assertEquals(atMid.nextReminderAtMs, atEnd.nextReminderAtMs)
        val endActive = atEnd.active!!
        assertEquals(1, endActive.minutesLeft)
        assertTrue(endActive.progress >= 95)
        assertEquals(startMs + 1_000L, atEnd.nextAlarmAtMs)

        // 08:00:00（已上课：自动收起，排到下周一 07:40）
        val started = CourseLiveIslandPlanner.resolve(
            courses = listOf(math),
            periodTimes = periods,
            termStart = termStart,
            termWeeks = 16,
            nowMs = startMs,
            zone = zone,
        )
        assertNull(started.active)
        assertEquals(millis(2026, 9, 14, 7, 40), started.nextAlarmAtMs)
    }

    @Test
    fun midnightCheckAndFinalClassCleanupAreNotCourseReminders() {
        val only = course("数学", "A101", 1, 1, 2, weeks = listOf(1))
        fun plan(now: Long) = CourseLiveIslandPlanner.resolve(
            listOf(only), periods, termStart, 16, nowMs = now, zone = zone,
        )
        val active = plan(millis(2026, 9, 7, 7, 59))
        assertNotNull(active.wakeAtMs)
        assertNull(active.nextReminderAtMs)
        val after = plan(millis(2026, 9, 7, 8, 5))
        assertEquals(millis(2026, 9, 8, 0, 5), after.wakeAtMs)
        assertNull(after.nextReminderAtMs)
    }

    @Test
    fun ektaReminderTracksTheNextUnfiredMilestoneNotTheProgressTick() {
        val start = millis(2026, 9, 8, 14, 0)
        val end = start + 3_600_000L
        val list = listOf(EktaMyActivity(id = 7L, name = "讲座", startTime = start, endTime = end,
            status = 6, applyStatus = 2))
        val now = start - 600_000L
        val next = EktaReminderPlanner.nextTrigger(list, now)!!
        assertEquals(start, next.triggerAt)
        assertTrue(EktaReminderPlanner.nextScheduleAt(list, now)!! < next.triggerAt)
        val last = EktaReminderPlanner.nextTrigger(list, now, firedKeys = setOf(next.key))!!
        assertEquals(end - 600_000L, last.triggerAt)
        assertNull(EktaReminderPlanner.nextTrigger(list, now, ignoredIds = setOf(7L)))
    }

    @Test
    fun courseIslandDismissedSkipsCurrentAndSchedulesNextClass() {
        val c1 = course("高等数学", "明科楼1309", dayOfWeek = 1, startPeriod = 1, endPeriod = 2)
        val c2 = course("大学英语", "明理楼S-205", dayOfWeek = 1, startPeriod = 3, endPeriod = 4) // 09:50
        val now = millis(2026, 9, 7, 7, 45)
        val first = CourseLiveIslandPlanner.resolve(
            courses = listOf(c1, c2),
            periodTimes = periods,
            termStart = termStart,
            termWeeks = 16,
            nowMs = now,
            zone = zone,
        )
        val dismissedKey = first.active!!.occurrenceKey

        val afterDismiss = CourseLiveIslandPlanner.resolve(
            courses = listOf(c1, c2),
            periodTimes = periods,
            termStart = termStart,
            termWeeks = 16,
            nowMs = now,
            zone = zone,
            dismissedKeys = setOf(dismissedKey),
        )
        assertNull(afterDismiss.active)
        // 下一节 09:50 -> 09:30 唤醒
        assertEquals(millis(2026, 9, 7, 9, 30), afterDismiss.nextAlarmAtMs)
        assertEquals(first.nextReminderAtMs, afterDismiss.nextReminderAtMs)
        assertEquals(millis(2026, 9, 7, 9, 30), first.nextReminderAtMs)
    }

    @Test
    fun courseIslandIgnoresDatesBeforeTermStartOrAfterTermEnd() {
        val math = course("高等数学", "3教301", dayOfWeek = 1, startPeriod = 1, endPeriod = 2)
        // 开学前一周的周一 07:45：不应误触发第 1 周课程
        val beforeTerm = CourseLiveIslandPlanner.resolve(
            courses = listOf(math),
            periodTimes = periods,
            termStart = termStart,
            termWeeks = 16,
            nowMs = millis(2026, 8, 31, 7, 45),
            zone = zone,
        )
        assertNull(beforeTerm.active)
        assertEquals(millis(2026, 9, 7, 7, 40), beforeTerm.nextAlarmAtMs)

        // 第 17 周周一 07:45（超过 termWeeks=16）：不触发且不再排唤醒
        val afterTerm = CourseLiveIslandPlanner.resolve(
            courses = listOf(math),
            periodTimes = periods,
            termStart = termStart,
            termWeeks = 16,
            nowMs = millis(2026, 12, 28, 7, 45),
            zone = zone,
        )
        assertNull(afterTerm.active)
        assertNull(afterTerm.nextAlarmAtMs)
    }

    @Test
    fun ektaLiveIslandTransitionsAcrossThreeStagesAndAutoClearsAtEnd() {
        val start = millis(2026, 9, 8, 14, 0)
        val end = millis(2026, 9, 8, 16, 0)
        val act = EktaMyActivity(
            id = 42L,
            name = "校园志愿服务讲座",
            address = "大礼堂",
            startTime = start,
            endTime = end,
            status = 6,
            applyStatus = 2,
        )

        // 13:45（开前 15 分）：PRE_SIGN_IN
        val pre = EktaReminderPlanner.resolveLiveIslands(listOf(act), millis(2026, 9, 8, 13, 45))
        assertEquals(1, pre.size)
        assertEquals(EktaReminderKind.PRE_SIGN_IN, pre[0].kind)
        assertEquals("二课15分", pre[0].shortChipText)
        assertEquals(start, pre[0].countdownTargetMs)
        assertEquals(0, pre[0].progress)

        // 14:00（开场）：SIGN_IN_NOW
        val started = EktaReminderPlanner.resolveLiveIslands(listOf(act), start)
        assertEquals(1, started.size)
        assertEquals(EktaReminderKind.SIGN_IN_NOW, started[0].kind)
        assertEquals("二课签到", started[0].shortChipText)
        assertEquals(end, started[0].countdownTargetMs)
        assertEquals(25, started[0].progress)

        // 15:52（距结束 8 分钟）：SIGN_OUT_SOON
        val signOut = EktaReminderPlanner.resolveLiveIslands(listOf(act), millis(2026, 9, 8, 15, 52))
        assertEquals(1, signOut.size)
        assertEquals(EktaReminderKind.SIGN_OUT_SOON, signOut[0].kind)
        assertEquals("8分签退", signOut[0].shortChipText)
        assertEquals(end, signOut[0].countdownTargetMs)
        assertTrue(signOut[0].progress in 80..100)

        // 16:00（结束）：自动收起
        val ended = EktaReminderPlanner.resolveLiveIslands(listOf(act), end)
        assertTrue(ended.isEmpty())
    }

    @Test
    fun ektaLiveIslandStageDismissDoesNotSuppressLaterStages() {
        val start = millis(2026, 9, 8, 14, 0)
        val end = millis(2026, 9, 8, 16, 0)
        val act = EktaMyActivity(
            id = 99L,
            name = "学术沙龙",
            startTime = start,
            endTime = end,
            status = 6,
            applyStatus = 2,
        )
        val pre = EktaReminderPlanner.resolveLiveIslands(listOf(act), millis(2026, 9, 8, 13, 50)).single()
        val dismissed = setOf(pre.stageKey)

        // 当前 PRE_SIGN_IN 阶段已被关闭
        assertTrue(
            EktaReminderPlanner.resolveLiveIslands(listOf(act), millis(2026, 9, 8, 13, 55), dismissedStageKeys = dismissed).isEmpty(),
        )
        // 到开场 SIGN_IN_NOW 仍会重新拉起灵动岛提醒签到
        val nextStage = EktaReminderPlanner.resolveLiveIslands(listOf(act), start, dismissedStageKeys = dismissed)
        assertEquals(1, nextStage.size)
        assertEquals(EktaReminderKind.SIGN_IN_NOW, nextStage[0].kind)
        // 若手动忽略整场活动，所有阶段都被屏蔽
        assertTrue(EktaReminderPlanner.resolveLiveIslands(listOf(act), start, ignoredIds = setOf(99L)).isEmpty())
    }

    @Test
    fun ektaLongActivityOnlyShowsLiveIslandNearStartAndEnd() {
        val start = millis(2026, 9, 8, 8, 0)
        val end = millis(2026, 9, 12, 20, 0) // 超过 24 小时
        val longAct = EktaMyActivity(
            id = 77L,
            name = "线上知识竞赛",
            startTime = start,
            endTime = end,
            status = 7,
            applyStatus = 2,
        )
        // 开场 10 分钟仍在窗口内
        assertEquals(1, EktaReminderPlanner.resolveLiveIslands(listOf(longAct), millis(2026, 9, 8, 8, 10)).size)
        // 开场 2 小时后（中间漫长周期）不常驻占岛
        assertTrue(EktaReminderPlanner.resolveLiveIslands(listOf(longAct), millis(2026, 9, 8, 10, 0)).isEmpty())
        // 结束前 5 分钟重新拉起签退提醒
        val nearEnd = EktaReminderPlanner.resolveLiveIslands(listOf(longAct), millis(2026, 9, 12, 19, 55))
        assertEquals(1, nearEnd.size)
        assertEquals(EktaReminderKind.SIGN_OUT_SOON, nearEnd[0].kind)
    }

    @Test
    fun ektaNextSchedulePrefersSoonestRefreshOrMilestone() {
        val start = millis(2026, 9, 8, 14, 0)
        val end = millis(2026, 9, 8, 16, 0)
        val act = EktaMyActivity(id = 5L, name = "讲座", startTime = start, endTime = end, status = 6, applyStatus = 2)

        // 13:00（未进入窗口）-> 对齐 13:45 里程碑
        assertEquals(
            millis(2026, 9, 8, 13, 45),
            EktaReminderPlanner.nextScheduleAt(listOf(act), millis(2026, 9, 8, 13, 0)),
        )
        // 13:50:20（活跃 PRE_SIGN_IN，pre_in 已触发）-> 对齐下一整分钟 13:51:01
        val preKey = "5:pre_in:${start - EktaReminderPlanner.PRE_SIGN_IN_LEAD_MS}"
        assertEquals(
            millis(2026, 9, 8, 13, 51, 1),
            EktaReminderPlanner.nextScheduleAt(listOf(act), millis(2026, 9, 8, 13, 50, 20), firedKeys = setOf(preKey)),
        )
    }

    @Test
    fun trackColorChangesAtTheExactStageBoundary() {
        val course = LiveUpdates.Track.COURSE
        val ekta = LiveUpdates.Track.EKTA
        assertEquals(0xFF174B8E.toInt(), course.segments(74).single().color)
        assertEquals(0xFFE67E22.toInt(), course.segments(75).single().color)
        assertEquals(0xFFE67E22.toInt(), course.segments(99).single().color)
        assertEquals(0xFF174B8E.toInt(), course.accent(74))
        assertEquals(0xFFE67E22.toInt(), course.accent(75))
        assertEquals(0xFFE67E22.toInt(), ekta.accent(24))
        assertEquals(0xFFD9483B.toInt(), ekta.accent(25))
        assertEquals(0xFFD9483B.toInt(), ekta.accent(80))
        assertEquals(listOf(0, 25, 80), ekta.stages.map { it.start })
    }

    @Test
    fun delayedWakeShowsOnlyCurrentStageAndExpiresAtEnd() {
        val start = millis(2026, 9, 8, 14, 0)
        val end = start + 60 * 60_000L
        val act = EktaMyActivity(id = 1L, name = "讲座", address = "礼堂", startTime = start,
            endTime = end, status = 6, applyStatus = 2)
        val list = listOf(act, act.copy(id = 257L))
        val live = EktaReminderPlanner.resolveLiveIslands(list, end - 600_000L)
        assertEquals(2, live.size)
        assertTrue(live.all { it.progress == 80 && it.stageEndMs == end && it.title.startsWith("请确认签退") })
        assertTrue(live.first().body.startsWith("讲座 · 礼堂"))
        val remaining = EktaReminderPlanner.resolveLiveIslands(list, end - 1,
            dismissedStageKeys = setOf(live.first().stageKey))
        assertEquals(257L, remaining.single().activityId)
        assertTrue(EktaReminderPlanner.resolveLiveIslands(list, end).isEmpty())
    }

    @Test
    fun liveUpdatesSanitizeChipTextRespectsLengthLimit() {
        assertEquals("20分后", LiveUpdates.sanitizeChipText("  20分后  "))
        assertEquals("1234567", LiveUpdates.sanitizeChipText("1234567890"))
    }
}
