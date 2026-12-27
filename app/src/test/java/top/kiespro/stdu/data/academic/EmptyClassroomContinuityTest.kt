package top.kiespro.stdu.data.academic

import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.KeyPairGenerator
import java.security.spec.RSAPublicKeySpec
import java.util.Base64
import top.kiespro.stdu.data.model.CAMPUS_BENBU
import top.kiespro.stdu.data.model.CAMPUS_LONGSHAN
import top.kiespro.stdu.data.model.PROFILE_SHIFT_810
import top.kiespro.stdu.data.model.PeriodProfile
import top.kiespro.stdu.data.model.PeriodTime
import top.kiespro.stdu.data.model.benbuPeriodTimes
import top.kiespro.stdu.data.model.builtinPeriodProfiles
import top.kiespro.stdu.data.model.longshanPeriodTimes

class EmptyClassroomContinuityTest {

    private fun room(id: String, name: String = id) = EmptyClassroom(
        id = id,
        name = name,
        building = "新教A",
        floor = "2",
        campus = "龙山校区",
        roomType = "多媒体",
        seats = 90,
        examSeats = 45,
    )

    @Test
    fun periodsToProbeCoversRemainingAndGapsOnly() {
        assertEquals(listOf(5, 6, 7, 8, 9, 10, 11), periodsToProbeForContinuity(setOf(3, 4), 11))
        assertEquals(emptyList<Int>(), periodsToProbeForContinuity((1..11).toSet(), 11))
        assertEquals(emptyList<Int>(), periodsToProbeForContinuity(setOf(11), 11))
        assertEquals(listOf(3, 4, 7, 8), periodsToProbeForContinuity(setOf(1, 2, 5, 6), 8))
        assertEquals(emptyList<Int>(), periodsToProbeForContinuity(emptySet(), 11))
    }

    @Test
    fun computeSpansHandlesDayEndBusyNextAndLaterFreeOnLongshan() {
        val rooms = listOf(room("rAll"), room("rMid"), room("rShort"))
        val spans = computeContinuousFreeSpans(
            rooms = rooms,
            selectedPeriods = setOf(3, 4),
            maxPeriod = 11,
            probedFreeRoomIds = mapOf(
                5 to setOf("rAll", "rMid"),
                6 to setOf("rAll", "rMid"),
                7 to setOf("rAll"),
                8 to setOf("rAll"),
                9 to setOf("rAll", "rMid"),
                10 to setOf("rAll", "rMid"),
                11 to setOf("rAll"),
            ),
            periodTimes = longshanPeriodTimes(),
        )

        val all = spans.getValue("rAll")
        assertEquals(3, all.startPeriod)
        assertEquals(11, all.endPeriod)
        assertEquals(9, all.periodCount)
        assertEquals("21:25", all.endTimeText)
        assertTrue(all.untilDayEnd)
        assertTrue(all.exact)
        assertNull(all.nextBusyPeriod)
        assertEquals("空至 21:25", all.compactUntilLabel())
        assertEquals("共9节", all.compactCountLabel())
        assertEquals("连续空至 21:25（共 9 节）", all.fullSummaryLabel())
        assertEquals("第 3-11 节 · 今日后续无课", all.detailSubtitle())

        val mid = spans.getValue("rMid")
        assertEquals(6, mid.endPeriod)
        assertEquals(4, mid.periodCount)
        assertEquals("15:35", mid.endTimeText)
        assertEquals(7, mid.nextBusyPeriod)
        assertEquals("15:50", mid.nextBusyStartText)
        assertFalse(mid.untilDayEnd)
        assertTrue(mid.exact)
        assertEquals(setOf(3, 4, 5, 6, 9, 10), mid.freePeriodsInRest)
        assertEquals("第 3-6 节 · 第 7 节 15:50 起有课", mid.detailSubtitle())

        val short = spans.getValue("rShort")
        assertEquals(4, short.endPeriod)
        assertEquals(2, short.periodCount)
        assertEquals("11:35", short.endTimeText)
        assertEquals(5, short.nextBusyPeriod)
        assertEquals("14:00", short.nextBusyStartText)
        assertTrue(short.exact)
    }

    @Test
    fun computeSpansDoesNotMisclassifyFailedProbeAsBusy() {
        val rooms = listOf(room("rBusy5"), room("rFree5"))
        // Period 6 probe failed (absent from map), while period 5 and 7 succeeded.
        val spans = computeContinuousFreeSpans(
            rooms = rooms,
            selectedPeriods = setOf(3, 4),
            maxPeriod = 7,
            probedFreeRoomIds = mapOf(
                5 to setOf("rFree5"),
                7 to setOf("rFree5"),
            ),
            periodTimes = longshanPeriodTimes(),
        )

        val busy5 = spans.getValue("rBusy5")
        assertTrue(busy5.exact)
        assertEquals(4, busy5.endPeriod)
        assertEquals(5, busy5.nextBusyPeriod)

        val free5 = spans.getValue("rFree5")
        assertFalse(free5.exact)
        assertFalse(free5.untilDayEnd)
        assertNull(free5.nextBusyPeriod)
        assertEquals(5, free5.endPeriod)
        assertEquals(3, free5.periodCount)
        assertEquals("至少至 14:45", free5.compactUntilLabel())
        assertEquals("≥3节", free5.compactCountLabel())
        assertEquals("至少连续空至 14:45（至少 3 节）", free5.fullSummaryLabel())
        assertEquals(setOf(6), free5.unknownPeriodsInRest)
    }

    @Test
    fun computeSpansSupportsBenbu13PeriodsNonContiguousSelectionAndFallbackLabel() {
        val benbuSpans = computeContinuousFreeSpans(
            rooms = listOf(room("b1")),
            selectedPeriods = setOf(4),
            maxPeriod = 13,
            probedFreeRoomIds = mapOf(
                5 to setOf("b1"),
                6 to emptySet(),
            ),
            periodTimes = benbuPeriodTimes(),
        )
        val b1 = benbuSpans.getValue("b1")
        assertEquals(5, b1.endPeriod)
        assertEquals("12:15", b1.endTimeText)
        assertEquals(6, b1.nextBusyPeriod)
        assertEquals("14:00", b1.nextBusyStartText)

        val nonContig = computeContinuousFreeSpans(
            rooms = listOf(room("gap"), room("bridge")),
            selectedPeriods = setOf(1, 2, 5, 6),
            maxPeriod = 7,
            probedFreeRoomIds = mapOf(
                3 to setOf("bridge"),
                4 to setOf("bridge"),
                7 to emptySet(),
            ),
            periodTimes = emptyList(),
        )
        assertEquals(2, nonContig.getValue("gap").endPeriod)
        assertEquals("空至第2节", nonContig.getValue("gap").compactUntilLabel())
        assertEquals(setOf(1, 2, 5, 6), nonContig.getValue("gap").freePeriodsInRest)
        assertEquals(6, nonContig.getValue("bridge").endPeriod)
        assertEquals(6, nonContig.getValue("bridge").periodCount)
        assertEquals(7, nonContig.getValue("bridge").nextBusyPeriod)
    }

    @Test
    fun resolveEmptyRoomPeriodTimesMatchesCampusAndRespectsCustomEdits() {
        val customLongshan = longshanPeriodTimes().map { pt ->
            if (pt.period == 4) PeriodTime(4, 10, 55, 11, 40) else pt
        }
        val profiles = builtinPeriodProfiles().map { profile ->
            if (profile.id == PROFILE_SHIFT_810) PeriodProfile(profile.id, profile.name, customLongshan, builtin = true)
            else profile
        }

        val longshanTimes = resolveEmptyRoomPeriodTimes(CAMPUS_LONGSHAN, profiles, maxPeriod = 11)
        assertEquals("11:40", longshanTimes.first { it.period == 4 }.endText())
        assertEquals("14:45", longshanTimes.first { it.period == 5 }.endText())

        val benbuTimes = resolveEmptyRoomPeriodTimes(CAMPUS_BENBU, profiles, maxPeriod = 13)
        assertEquals("12:15", benbuTimes.first { it.period == 5 }.endText())
        assertEquals("21:25", benbuTimes.first { it.period == 13 }.endText())
    }

    @Test
    fun fetchEmptyClassroomsPaginatesWhenTotalExceedsSinglePage() {
        val kpg = KeyPairGenerator.getInstance("RSA").apply { initialize(1024) }
        val pair = kpg.generateKeyPair()
        val pubSpec = java.security.KeyFactory.getInstance("RSA")
            .getKeySpec(pair.public, RSAPublicKeySpec::class.java)
        val modB64 = Base64.getEncoder().encodeToString(pubSpec.modulus.toByteArray())
        val expB64 = Base64.getEncoder().encodeToString(pubSpec.publicExponent.toByteArray())

        val seenPages = mutableListOf<String>()
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.startsWith("/xtgl/login_slogin.html") && request.method == "GET" -> MockResponse()
                        .setBody("""<input id="csrftoken" name="csrftoken" value="csrf-p"/>""")
                    path.startsWith("/xtgl/login_getPublicKey.html") -> MockResponse()
                        .setBody("""{"modulus":"$modB64","exponent":"$expB64"}""")
                    path.startsWith("/xtgl/login_slogin.html") && request.method == "POST" -> MockResponse()
                        .addHeader("Set-Cookie", "JSESSIONID=sp; Path=/")
                        .setBody("""<html>value="20264043"</html>""")
                    path.startsWith("/cdjy/cdjy_cxKxcdlb.html") -> {
                        val form = request.body.readUtf8()
                        val page = Regex("""queryModel\.currentPage=(\d+)""").find(form)?.groupValues?.get(1) ?: "1"
                        seenPages += page
                        if (page == "1") {
                            MockResponse().setBody("""{"totalResult":2,"items":[{"cd_id":"101","cdmc":"一教101","jxlmc":"第一教学楼","lch":"1","xqmc":"本部","cdlbmc":"普通教室","zws":"60"}]}""")
                        } else {
                            MockResponse().setBody("""{"totalResult":2,"items":[{"cd_id":"102","cdmc":"一教102","jxlmc":"第一教学楼","lch":"1","xqmc":"本部","cdlbmc":"普通教室","zws":"80"}]}""")
                        }
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            val base = server.url("/").toString().removeSuffix("/")
            val client = StduAcademicClient(defaultBaseUrl = base)
            val rooms = client.fetchEmptyClassrooms(
                "20264043",
                "pass123",
                EmptyClassroomQuery(campusId = "1", xnm = 2026, term = 1, week = 5, dayOfWeek = 2, periods = setOf(3)),
                baseUrl = base,
            )
            assertEquals(listOf("1", "2"), seenPages)
            assertEquals(listOf("一教101", "一教102"), rooms.map { it.name })
        } finally {
            server.shutdown()
        }
    }
}
