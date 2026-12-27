package top.kiespro.stdu.data.gym

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

class GymBookingLogicTest {

    @Test
    fun continuousWindowIntersectionMatchesSameVenueAcrossHalfHourSlots() {
        val venues = listOf(
            venue(1, "羽毛球1号场", slots = listOf("18:30" to GymSlotStatus.FREE, "19:00" to GymSlotStatus.BOOKED)),
            venue(2, "羽毛球2号场", slots = listOf("18:30" to GymSlotStatus.FREE, "19:00" to GymSlotStatus.FREE)),
            venue(5, "羽毛球5号场", slots = listOf("18:30" to GymSlotStatus.BOOKED, "19:00" to GymSlotStatus.FREE)),
            venue(7, "羽毛球7号场", slots = listOf("18:30" to GymSlotStatus.FREE, "19:00" to GymSlotStatus.FREE)),
            venue(8, "羽毛球8号场", slots = listOf("18:30" to GymSlotStatus.FREE, "19:00" to GymSlotStatus.FREE)),
        )
        val availability = GymAvailability(
            date = "2026-12-28",
            sport = GymSportType.BADMINTON,
            openStart = "08:00",
            openEnd = "21:30",
            slots = listOf("18:30", "19:00"),
            venues = venues,
        )

        val options = GymBookingLogic.computeStartTimeOptions(
            availability = availability,
            durationSlots = 2,
            userIdentity = 1,
            today = LocalDate.of(2026, 12, 27),
            nowTime = LocalTime.of(10, 0),
        )

        assertEquals(1, options.size)
        val opt = options.single()
        assertEquals("18:30", opt.startTime)
        assertEquals("19:30", opt.endTime)
        assertEquals(listOf("18:30", "19:00"), opt.slotTimes)
        assertEquals(3, opt.availableCount)
        assertEquals(
            listOf(2, 7, 8),
            opt.venueEvaluations.filter { it.isAvailable }.map { it.venue.id },
        )
    }

    @Test
    fun priorityVenuesAllowAllTodayAndRestrictFutureByIdentity() {
        val staffVenue = venue(3, "羽毛球3号场", isPriority = 1, slots = listOf("18:00" to GymSlotStatus.FREE))
        val studentVenue = venue(6, "羽毛球6号场", isPriority = 2, slots = listOf("18:00" to GymSlotStatus.FREE))
        val today = LocalDate.of(2026, 12, 27)

        // 当天学生可约教职工优先场与学生优先场
        val todayOpts = GymBookingLogic.computeStartTimeOptions(
            availability = GymAvailability("2026-12-27", GymSportType.BADMINTON, "08:00", "21:30", listOf("18:00"), listOf(staffVenue, studentVenue)),
            durationSlots = 1,
            userIdentity = 1,
            today = today,
            nowTime = LocalTime.of(9, 0),
        )
        assertEquals(2, todayOpts.single().availableCount)

        // 次日学生不能约教职工优先场，但可约学生优先场
        val tomorrowStudent = GymBookingLogic.computeStartTimeOptions(
            availability = GymAvailability("2026-12-28", GymSportType.BADMINTON, "08:00", "21:30", listOf("18:00"), listOf(staffVenue, studentVenue)),
            durationSlots = 1,
            userIdentity = 1,
            today = today,
            nowTime = LocalTime.of(9, 0),
        ).single()
        assertEquals(1, tomorrowStudent.availableCount)
        assertEquals(GymVenueWindowState.PRIORITY_STAFF, tomorrowStudent.venueEvaluations[0].state)
        assertEquals(GymVenueWindowState.AVAILABLE, tomorrowStudent.venueEvaluations[1].state)

        // 次日教职工不能约学生优先场，但可约教职工优先场
        val tomorrowStaff = GymBookingLogic.computeStartTimeOptions(
            availability = GymAvailability("2026-12-28", GymSportType.BADMINTON, "08:00", "21:30", listOf("18:00"), listOf(staffVenue, studentVenue)),
            durationSlots = 1,
            userIdentity = 2,
            today = today,
            nowTime = LocalTime.of(9, 0),
        ).single()
        assertEquals(1, tomorrowStaff.availableCount)
        assertEquals(GymVenueWindowState.AVAILABLE, tomorrowStaff.venueEvaluations[0].state)
        assertEquals(GymVenueWindowState.PRIORITY_STUDENT, tomorrowStaff.venueEvaluations[1].state)
    }

    @Test
    fun companionExactLookupResolvesIdToNameAndNameToIdWithoutPreviewList() {
        val candidates = listOf(
            GymCompanion(id = 101, username = "20260001", name = "张伟", unitName = "信息学院"),
            GymCompanion(id = 102, username = "20260002", name = "张伟", unitName = "土木学院"),
            GymCompanion(id = 103, username = "20260003", name = "李明", unitName = "机械学院"),
            GymCompanion(id = 104, username = "20260004", name = "王芳", conflict = true, conflictVenue = "羽毛球2号场"),
        )

        // 输入学号反推姓名
        val byId = GymBookingLogic.resolveExactCompanion("20260001", candidates, emptyList(), limit = 3, selfUsername = "20269999")
        assertTrue(byId is GymCompanionLookupResult.Matched)
        assertEquals("张伟", (byId as GymCompanionLookupResult.Matched).companion.name)

        // 输入唯一完整姓名反推学号
        val byName = GymBookingLogic.resolveExactCompanion("李明", candidates, emptyList(), limit = 3, selfUsername = "20269999")
        assertTrue(byName is GymCompanionLookupResult.Matched)
        assertEquals("20260003", (byName as GymCompanionLookupResult.Matched).companion.username)

        // 姓名重名时绝不返回列表，直接要求输入完整学号
        val ambiguous = GymBookingLogic.resolveExactCompanion("张伟", candidates, emptyList(), limit = 3, selfUsername = "20269999")
        assertTrue(ambiguous is GymCompanionLookupResult.AmbiguousName)

        // 仅输入姓氏子串不匹配
        val partial = GymBookingLogic.resolveExactCompanion("李", candidates, emptyList(), limit = 3, selfUsername = "20269999")
        assertTrue(partial is GymCompanionLookupResult.NotFound)

        // 同段冲突拦截
        val conflict = GymBookingLogic.resolveExactCompanion("20260004", candidates, emptyList(), limit = 3, selfUsername = "20269999")
        assertTrue(conflict is GymCompanionLookupResult.Unavailable)

        // 不能添加自己
        val self = GymBookingLogic.resolveExactCompanion("20260003", candidates, emptyList(), limit = 3, selfUsername = "20260003")
        assertTrue(self is GymCompanionLookupResult.Unavailable)
    }

    @Test
    fun adjacentReservationsDoNotOverlapWhileIntersectingOnesDo() {
        val existing = listOf(
            GymReservation(
                id = 1,
                no = "YY001",
                venueName = "羽毛球8号场",
                venueType = 1,
                date = "2026-12-28",
                startTime = "18:30",
                endTime = "19:30",
                status = "booked",
            ),
        )
        assertNull(GymBookingLogic.findConflictingReservation("2026-12-28", "19:30", "20:30", existing))
        assertNull(GymBookingLogic.findConflictingReservation("2026-12-28", "17:30", "18:30", existing))
        assertNotNull(GymBookingLogic.findConflictingReservation("2026-12-28", "19:00", "20:00", existing))
    }

    @Test
    fun tableTennisLayoutAndSkippedIdsParseCorrectly() {
        val json = JSONObject(
            """
            {
              "open_start": "08:00",
              "open_end": "21:30",
              "slots": ["21:00"],
              "venues": [
                {"id": 33, "name": "乒乓球21号台", "is_priority": 0, "slots": [{"time": "21:00", "status": "free"}]},
                {"id": 34, "name": "乒乓球22号台", "is_priority": 0, "slots": [{"time": "21:00", "status": "locked"}]}
              ]
            }
            """.trimIndent(),
        )
        val avail = StduGymClient.parseAvailability("2026-12-28", GymSportType.TABLE_TENNIS, json)
        assertEquals(21, avail.venues[0].number)
        assertEquals(33, avail.venues[0].id)
        assertEquals(22, avail.venues[1].number)
        assertEquals(34, avail.venues[1].id)
        assertTrue(GymBookingLogic.describePosition(GymSportType.TABLE_TENNIS, 21).startsWith("第四排"))
        assertEquals(22, GymBookingLogic.TABLE_TENNIS_ROWS.flatten().size)
    }

    @Test
    fun casRedirectUrlExtractsTokenAndIdentity() {
        val url = "https://order-tyb.stdu.edu.cn/wxh5/login?cas_token=abc.sig&cas_user=%E5%BC%A0%E4%B8%89&cas_role=2&cas_identity=1&cas_unit_name=%E4%BF%A1%E6%81%AF%E5%AD%A6%E9%99%A2".toHttpUrl()
        val session = StduGymClient.extractSessionFromUrl(url, fallbackAccount = "20260001")
        assertNotNull(session)
        assertEquals("abc.sig", session!!.token)
        assertEquals("张三", session.profile.name)
        assertEquals(1, session.profile.identity)
        assertEquals("信息学院", session.profile.unitName)
    }

    private fun venue(
        id: Int,
        name: String,
        isPriority: Int = 0,
        slots: List<Pair<String, GymSlotStatus>>,
    ) = GymVenue(
        id = id,
        name = name,
        number = GymBookingLogic.parseVenueNumber(name),
        isPriority = isPriority,
        slots = slots.map { GymSlot(it.first, it.second) },
    )
}
