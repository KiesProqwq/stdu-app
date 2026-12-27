package top.kiespro.stdu.ui.campusmap

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test
import top.kiespro.stdu.data.campusmap.CampusMapRepository
import top.kiespro.stdu.data.campusmap.MapCampus
import top.kiespro.stdu.data.campusmap.RouteMode

class MapWebBridgeTest {

    @Test
    fun trustedMapUriRestrictsOriginSchemePortAndPath() {
        val host = CampusMapRepository.HOST
        assertTrue(CampusMapRepository.isTrustedMapUri("https://$host/map/"))
        assertTrue(CampusMapRepository.isTrustedMapUri("https://$host/map/?campus=longshan&controls=native"))
        assertTrue(CampusMapRepository.isTrustedMapUri("https://$host/map/index.html?view=3d"))
        assertFalse(CampusMapRepository.isTrustedMapUri("http://$host/map/"))
        assertFalse(CampusMapRepository.isTrustedMapUri("https://$host:8443/map/"))
        assertFalse(CampusMapRepository.isTrustedMapUri("https://evil.example/map/"))
        assertFalse(CampusMapRepository.isTrustedMapUri("https://$host/api/"))
        assertFalse(CampusMapRepository.isTrustedMapUri("javascript:alert(1)"))
        assertFalse(CampusMapRepository.isTrustedMapUri("file:///android_asset/index.html"))
        assertFalse(CampusMapRepository.isTrustedMapUri(null))
    }

    @Test
    fun webCanvasUrlCarriesNativeControlsAndShareLinkStripsInternalParams() {
        val url = CampusMapRepository.webCanvasUrl(
            campus = MapCampus.LONGSHAN,
            building = "T",
            floor = 5,
            from = "T-F5-C501",
            to = "T-F5-D501",
            mode = RouteMode.FASTEST,
            signs = false,
            quality = MapQuality.HD.key,
            time = MapTimeMode.NIGHT.key,
            environment = true,
            theme = "dark",
            accentHex = "#1F5EAD",
        )
        val parsed = url.toHttpUrl()
        assertEquals("longshan", parsed.queryParameter("campus"))
        assertEquals("T", parsed.queryParameter("building"))
        assertEquals("5", parsed.queryParameter("floor"))
        assertEquals("1", parsed.queryParameter("embed"))
        assertEquals("app", parsed.queryParameter("shell"))
        assertEquals("native", parsed.queryParameter("controls"))
        assertEquals("dark", parsed.queryParameter("theme"))
        assertEquals("1F5EAD", parsed.queryParameter("accent"))
        assertEquals("night", parsed.queryParameter("time"))

        val clean = checkNotNull(CampusMapRepository.shareLink(url)).toHttpUrl()
        for (internal in listOf("embed", "shell", "controls", "theme", "accent")) {
            assertNull("Expected $internal stripped from share link", clean.queryParameter(internal))
        }
        assertEquals("longshan", clean.queryParameter("campus"))
        assertEquals("T-F5-C501", clean.queryParameter("from"))
        assertEquals("night", clean.queryParameter("time"))
    }

    @Test
    fun parseMapWebEventValidatesSchemaAndRejectsUntrustedInputs() {
        val host = CampusMapRepository.HOST
        val ready = parseMapWebEvent(
            """{"type":"ready","version":1,"campus":"longshan","building":"T","floor":4,"wing":"C","quality":"ultra","time":"night","phase":"night","environment":true,"explode":9,"shareUrl":"https://$host/map/?campus=longshan&controls=native"}""",
        ) as MapWebEvent.Ready
        assertEquals("longshan", ready.campus)
        assertEquals("T", ready.building)
        assertEquals(4, ready.floor)
        assertEquals("C", ready.wing)
        assertEquals(MapQuality.ULTRA, ready.quality)
        assertEquals(MapTimeMode.NIGHT, ready.time)
        assertEquals("https://$host/map/?campus=longshan", ready.shareUrl)

        val evilShare = parseMapWebEvent(
            """{"type":"state","campus":"main","building":"X","floor":99,"wing":"Z","quality":"bad","time":"bad","phase":"bad","shareUrl":"https://evil.example/map/"}""",
        ) as MapWebEvent.State
        assertEquals("all", evilShare.building)
        assertEquals(6, evilShare.floor)
        assertEquals("", evilShare.wing)
        assertEquals(MapQuality.HD, evilShare.quality)
        assertEquals(MapTimeMode.AUTO, evilShare.time)
        assertNull(evilShare.shareUrl)

        val tap = parseMapWebEvent(
            """{"type":"roomTap","nodeId":"T-F5-C501","floor":"T-F5","name":"C501","building":"T","wing":"C"}""",
        ) as MapWebEvent.RoomTap
        assertEquals("T-F5-C501", tap.nodeId)
        assertEquals("C501", tap.name)

        assertNull(parseMapWebEvent("""{"type":"roomTap","nodeId":""}"""))
        assertNull(parseMapWebEvent("""{"type":"exec","cmd":"rm -rf"}"""))
        assertNull(parseMapWebEvent("not json"))
        assertNull(parseMapWebEvent("x".repeat(9000)))
    }

    @Test
    fun encodeBridgeDispatchEscapesSpecialCharactersSafely() {
        val cmd = MapBridgeCommands.focusRoom("C501\");alert(1);//\u2028\u2029")
        val js = encodeBridgeDispatchJs(cmd)
        assertTrue(js.startsWith("window.CampusMapBridge&&window.CampusMapBridge.dispatch("))
        assertTrue(js.endsWith(");"))
        assertFalse(js.contains('\u2028'))
        assertFalse(js.contains('\u2029'))
        val payload = js.removePrefix("window.CampusMapBridge&&window.CampusMapBridge.dispatch(").removeSuffix(");")
        val decoded = Json.parseToJsonElement(payload).jsonObject
        assertEquals("focusRoom", decoded["action"]?.jsonPrimitive?.content)
        assertTrue(decoded["room"]?.jsonPrimitive?.content?.contains("C501") == true)
    }
}
