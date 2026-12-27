package top.kiespro.stdu.data.campusmap

import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class CampusRouterTest {
    private val router = CampusRouter.parse(File("src/main/assets/campus_map.json").readText())

    @Test fun referenceRoutesFromCampusTwin() {
        val input = checkNotNull(javaClass.getResource("/campus_routes.json")).readText()
        val cases = Json.parseToJsonElement(input).jsonArray
        assertEquals(240, cases.size)
        for (value in cases) {
            val test = value.jsonObject
            fun field(name: String) = test.getValue(name).jsonPrimitive.content
            val route = checkNotNull(router.route(field("src"), field("dst"), signs = field("signs").toBoolean()))
            assertEquals(test.toString(), field("m").toDouble(), route.meters, 0.05)
            assertEquals(test.toString(), field("s").toDouble(), route.seconds, 0.15)
            assertEquals(field("levels").toInt(), route.changes)
            assertEquals(test.getValue("hints").jsonArray.map { it.jsonPrimitive.content }, route.hints)
        }
    }

    @Test fun modeRestrictionsAndFacilities() {
        val from = "A-F1-ENTS"
        val to = "A-F6-R16"
        val accessible = checkNotNull(router.route(from, to, RouteMode.STEP_FREE))
        assertTrue(accessible.steps.any { "电梯" in it.text })
        assertFalse(accessible.steps.any { "楼梯" in it.text })
        assertTrue(accessible.hints.isEmpty())
        assertNull(router.route("B-F1-R01", "B-F2-R01", RouteMode.STEP_FREE))
        val fewer = checkNotNull(router.route(from, "A-F5-R04", RouteMode.FEWER_STAIRS))
        assertTrue(fewer.steps.any { "电梯" in it.text })
        for (kind in listOf("toilet", "elevator", "exit")) {
            val near = checkNotNull(router.nearest("A-F2-R01", kind, RouteMode.FASTEST))
            assertEquals(kind, near.kind)
            assertEquals("A", near.building)
        }
        assertNull(router.nearest("C-F3-R02", "elevator", RouteMode.FASTEST))
        assertNull(router.route("invalid", to))
        assertEquals(0.0, router.route(from, from)!!.seconds, 0.0)
    }

    @Test fun crossBuildingIsExplicitlyEstimated() {
        val route = checkNotNull(router.route("A-F2-R01", "C-F3-R02"))
        assertTrue(route.outdoor > 0)
        assertTrue(route.hints.any { "估算" in it })
        assertEquals(1, route.steps.count { "室外" in it.text })
    }

    @Test fun academicLinksAndSearchOnlyUseActualNumbers() {
        val overview = CampusMapRepository.webUrl(MapCampus.MAIN, null, null, null, RouteMode.FASTEST, true, true).toHttpUrl()
        assertEquals("main", overview.queryParameter("campus"))
        assertEquals("all", overview.queryParameter("building"))
        assertNull(overview.queryParameter("floor"))
        assertEquals("A201", classroomQuery("基础教学楼 201", "校本部"))
        assertEquals("A405", classroomQuery("405", "本部", "基础楼"))
        assertEquals("B201", classroomQuery("第一教学楼 201", "校本部"))
        assertEquals("C302", classroomQuery("302", "本部", "第二教学楼"))
        assertNull(classroomQuery("第3教学楼401", ""))
        assertNull(classroomQuery("新教A201", "龙山校区"))
        assertNull(classroomQuery("一教201", "龙山校区"))
        assertNull(classroomQuery("第四教学楼201", "校本部"))
        assertNull(classroomQuery("201", ""))
        assertNull(router.room("B207"))
        assertEquals("A-F2-R01", router.search("基础楼201").single().id)
        assertEquals("B-F2-R01", router.search("一教201").single().id)
        assertEquals("C-F3-R02", router.search("二教302").single().id)
        assertTrue(router.search("厕所").any { it.building == "C" })
        assertTrue(router.room("A101")!!.inferred)
    }

    @Test fun eachBuildingHasReachableRoomsAndAnnotatedTransfers() {
        for (building in router.data.buildings.keys) {
            val start = "$building-F1-ENTS"
            for (n in router.places.filter { it.building == building }) {
                val r = checkNotNull(router.route(start, n.id)) { n.id }
                assertEquals(0.0, r.outdoor, 0.0)
                for ((floor, via) in r.connectors) {
                    assertTrue("$floor $via", router.data.floors.getValue(floor).any { it.via == via })
                }
            }
        }
    }

    @Test fun webLinksCarryOnlySelectedMapOptions() {
        val from = "A-E1@A-F1"
        val to = "A-F4-R05"
        val link = CampusMapRepository.webUrl(MapCampus.MAIN, "A-F4", from, to, RouteMode.STEP_FREE, false, true).toHttpUrl()
        assertEquals("https", link.scheme)
        assertEquals(CampusMapRepository.HOST, link.host)
        assertEquals("/map/", link.encodedPath)
        assertEquals(setOf("campus", "building", "floor", "mode", "view", "signage", "from", "to", "embed"), link.queryParameterNames)
        assertEquals("4", link.queryParameter("floor"))
        assertEquals("step_free", link.queryParameter("mode"))
        assertEquals(from, link.queryParameter("from"))
        assertEquals(to, link.queryParameter("to"))
        val empty = CampusMapRepository.webUrl(MapCampus.MAIN, "B-F2", null, null, RouteMode.FASTEST, true, false).toHttpUrl()
        assertNull(empty.queryParameter("embed"))
        assertNull(empty.queryParameter("to"))
    }
}
