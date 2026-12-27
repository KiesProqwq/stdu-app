package top.kiespro.stdu.data.campusmap

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test
import top.kiespro.stdu.data.local.AppSettings
import top.kiespro.stdu.data.model.CAMPUS_BENBU
import top.kiespro.stdu.data.model.CAMPUS_LONGSHAN
import java.io.File

class DualCampusTest {
    private fun offline(campus: MapCampus) = CampusRouter.parse(File("src/main/assets", campus.asset).readText())
    private val ls = offline(MapCampus.LONGSHAN)

    @Test fun webToPlanKeepsOnlyValidatedCampusData() {
        val url = "https://${CampusMapRepository.HOST}/map/?campus=longshan&building=T&floor=4" +
            "&mode=step_free&from=T-F5-C501&to=T-F5-D501&shell=app&native2d=1&accent=123456&embed=1"
        val chosen = checkNotNull(ls.readMapLink(url, MapCampus.LONGSHAN))
        assertEquals("T-F4", chosen.floor)
        assertEquals("T-F5-C501", chosen.from)
        assertEquals("T-F5-D501", chosen.to)
        assertEquals(RouteMode.STEP_FREE, chosen.mode)
        assertFalse(chosen.signs)
        assertEquals(setOf("campus", "building", "floor", "mode", "from", "to"),
            checkNotNull(CampusMapRepository.shareLink(url)).toHttpUrl().queryParameterNames)
        assertNull(ls.readMapLink(url.replace("longshan", "main"), MapCampus.LONGSHAN))
        assertNull(CampusMapRepository.shareLink(url.replace("https:", "http:")))
        assertNull(CampusMapRepository.shareLink(url.replace("/map/", "/other/")))
        val safe = checkNotNull(ls.readMapLink(url.replace("floor=4", "floor=99").replace("T-F5-C501", "C-F1-R01"),
            MapCampus.LONGSHAN))
        assertNull(safe.from)
        assertEquals("T-F5", safe.floor)
    }

    @Test fun explicitCampusWinsOverSchedule() {
        val main = AppSettings(campusId = CAMPUS_BENBU)
        val longshan = AppSettings(campusId = CAMPUS_LONGSHAN)
        assertEquals(MapCampus.MAIN, MapCampus.fromId(main.effectiveCampusId(true)))
        assertEquals(MapCampus.LONGSHAN, MapCampus.fromId(longshan.effectiveCampusId(false)))
        assertEquals(MapCampus.LONGSHAN, MapCampus.fromId(AppSettings(campusId = "").effectiveCampusId(true)))
        assertEquals(MapCampus.MAIN, MapCampus.fromId(AppSettings(campusId = "").effectiveCampusId(false)))
    }

    @Test fun roomCodesAndAcademicLinksStayOnTheirCampus() {
        val main = offline(MapCampus.MAIN)
        assertEquals("C-F1-R01", main.search("C101").single().id)
        assertEquals("T-F1-C101", ls.search("C101").single().id)
        assertEquals("T-F1-C101", ls.search("龙山校区 教学楼 C栋-101室").single().id)
        assertEquals("T-F5-D504", ls.search("新教 d504").single().id)
        assertTrue(ls.search("C栋").any { it.name == "C101" })
        assertTrue(ls.search("C999").isEmpty())
        assertTrue(ls.search("教学楼南入口").any { it.kind == "exit" })
        assertNull(ls.route("T-F1-C101", "C-F1-R01"))
        assertNull(main.route("C-F1-R01", "T-F1-C101"))
        val target = ClassroomTarget(MapCampus.LONGSHAN, "D504")
        assertEquals(target, classroomTarget("新教D504", "龙山校区"))
        assertEquals(target, classroomTarget("504", "2", "新教D"))
        assertEquals(target, classroomTarget("D栋-504室", "龙山"))
        assertEquals("T-F5-D504", ls.room(target.room)?.id)
        assertEquals(ClassroomTarget(MapCampus.MAIN, "C101"), classroomTarget("二教101", "本部"))
        assertNull(classroomTarget("C101", ""))
        assertNull(classroomTarget("一教201", "龙山校区"))
        assertNull(classroomTarget("新教D504", "校本部"))
    }

    @Test fun allFiveFloorPlansAndDestinationsAreUsableOffline() {
        assertEquals((1..5).map { "T-F$it" }.toSet(), ls.data.floors.keys)
        for ((floor, shapes) in ls.data.floors) {
            assertTrue(shapes.isNotEmpty())
            for (shape in shapes) {
                assertTrue(shape.p.size >= 3)
                shape.node?.let { assertEquals(floor, ls.data.nodes[it].f) }
            }
        }
        assertEquals(8, ls.places.count { it.kind == "exit" })
        for (n in ls.places) {
            val route = checkNotNull(ls.route("T-F1-T-ENT-S", n.id)) { n.id }
            assertEquals(0.0, route.outdoor, 0.0)
            for ((floor, via) in route.connectors) {
                assertTrue("$floor $via", ls.data.floors.getValue(floor).any { it.via == via })
            }
        }
    }

    @Test fun crossWingRoutesFollowActualConnections() {
        val fifth = checkNotNull(ls.route("T-F5-C501", "T-F5-D501"))
        assertEquals(listOf("T-F5", "T-F4"), fifth.path.map { it.f }.distinct())
        assertEquals(listOf("T-F5", "T-F4", "T-F5"), fifth.steps.map { it.anchor.f })
        assertTrue(fifth.steps.all { it.anchor in fifth.path && it.anchor.f == it.floor })
        assertEquals("T-F5-D501", fifth.steps.last().anchor.id)
        assertTrue(fifth.hints.any { "4 层" in it })
        val second = checkNotNull(ls.route("T-F2-A203", "T-F2-B203"))
        assertEquals(2, second.changes)
        assertTrue(second.hints.any { "挑空" in it })
        assertEquals(0, ls.route("T-F3-D308", "T-F3-B307")?.changes)
        val lift = checkNotNull(ls.route("T-F1-B102", "T-F3-C304", RouteMode.STEP_FREE))
        assertTrue(lift.steps.any { "电梯" in it.text })
        assertFalse(lift.steps.any { "楼梯" in it.text })
        for (kind in listOf("exit", "toilet", "elevator")) {
            assertEquals(kind, ls.nearest("T-F1-AUD", kind, RouteMode.FASTEST)?.kind)
        }
    }

    @Test fun longshanOverviewAndRouteOpenOnTheRightCampus() {
        val overview = CampusMapRepository.webUrl(MapCampus.LONGSHAN, null, null, null, RouteMode.FASTEST, false, true).toHttpUrl()
        assertEquals("longshan", overview.queryParameter("campus"))
        assertEquals("all", overview.queryParameter("building"))
        assertNull(overview.queryParameter("floor"))
        val route = CampusMapRepository.webUrl(MapCampus.LONGSHAN, "T-F5", "T-F5-C501", "T-F5-D501",
            RouteMode.FASTEST, false, false).toHttpUrl()
        assertEquals("longshan", route.queryParameter("campus"))
        assertEquals("T", route.queryParameter("building"))
        assertEquals("5", route.queryParameter("floor"))
        assertEquals("T-F5-C501", route.queryParameter("from"))
        assertEquals("T-F5-D501", route.queryParameter("to"))
        assertNull(route.queryParameter("embed"))
    }
}
