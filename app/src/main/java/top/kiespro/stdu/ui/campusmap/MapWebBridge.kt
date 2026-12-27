package top.kiespro.stdu.ui.campusmap

import android.webkit.WebView
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import top.kiespro.stdu.data.campusmap.CampusMapRepository
import top.kiespro.stdu.data.campusmap.RouteMode

internal enum class MapQuality(val key: String, val label: String, val summary: String) {
    FAST("fast", "流畅", "轻量几何 · 省电快速"),
    HD("hd", "高清", "完整材质 · 平衡清晰"),
    ULTRA("ultra", "极致", "写实材质 · 环境光遮蔽");

    companion object {
        fun fromKey(key: String?): MapQuality? = entries.firstOrNull { it.key == key }
    }
}

internal enum class MapTimeMode(val key: String, val label: String) {
    AUTO("auto", "自动"),
    DAWN("dawn", "清晨"),
    DAY("day", "白天"),
    DUSK("dusk", "傍晚"),
    NIGHT("night", "夜晚");

    companion object {
        fun fromKey(key: String?): MapTimeMode? = entries.firstOrNull { it.key == key }
    }
}

internal val MapPhaseShort = mapOf(
    "dawn" to "晨",
    "day" to "昼",
    "dusk" to "暮",
    "night" to "夜",
)

internal sealed interface MapWebEvent {
    data class Ready(
        val version: Int,
        val campus: String,
        val building: String,
        val floor: Int,
        val wing: String,
        val quality: MapQuality,
        val time: MapTimeMode,
        val phase: String,
        val environment: Boolean,
        val explode: Float,
        val shareUrl: String?,
    ) : MapWebEvent

    data class State(
        val campus: String,
        val building: String,
        val floor: Int,
        val wing: String,
        val quality: MapQuality,
        val time: MapTimeMode,
        val phase: String,
        val environment: Boolean,
        val explode: Float,
        val envStatus: String,
        val modelsStatus: String,
        val routeFloors: List<String>,
        val shareUrl: String?,
    ) : MapWebEvent

    data class BuildingTap(val building: String, val wing: String) : MapWebEvent
    data class RoomTap(val nodeId: String, val floor: String, val name: String, val building: String, val wing: String) : MapWebEvent
    data class Phase(val phase: String) : MapWebEvent
    data class Status(val loading: Boolean, val message: String, val kind: String) : MapWebEvent
    data class WebGlFallback(val reason: String) : MapWebEvent
}

private const val MAX_BRIDGE_PAYLOAD = 8192
private val AllowedBuildings = setOf("all", "A", "B", "C", "T")
private val AllowedWings = setOf("", "A", "B", "C", "D")
private val AllowedPhases = setOf("dawn", "day", "dusk", "night")
private val AllowedCampuses = setOf("main", "longshan")

private fun JsonObject.str(key: String, maxLen: Int = 128): String =
    (this[key] as? JsonPrimitive)?.contentOrNull?.take(maxLen).orEmpty()

private fun JsonObject.intVal(key: String, default: Int = 0): Int =
    (this[key] as? JsonPrimitive)?.intOrNull ?: default

private fun JsonObject.floatVal(key: String, default: Float = 0f): Float =
    (this[key] as? JsonPrimitive)?.floatOrNull ?: default

private fun JsonObject.boolVal(key: String, default: Boolean = false): Boolean =
    (this[key] as? JsonPrimitive)?.booleanOrNull ?: default

internal fun parseMapWebEvent(raw: String): MapWebEvent? {
    if (raw.isEmpty() || raw.length > MAX_BRIDGE_PAYLOAD) return null
    val obj = runCatching { Json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return null
    val type = obj.str("type", 32)
    fun safeBuilding() = obj.str("building", 8).takeIf { it in AllowedBuildings } ?: "all"
    fun safeWing() = obj.str("wing", 4).takeIf { it in AllowedWings }.orEmpty()
    fun safeCampus() = obj.str("campus", 16).takeIf { it in AllowedCampuses } ?: "main"
    fun safePhase() = obj.str("phase", 16).takeIf { it in AllowedPhases } ?: "day"
    fun safeQuality() = MapQuality.fromKey(obj.str("quality", 16)) ?: MapQuality.HD
    fun safeTime() = MapTimeMode.fromKey(obj.str("time", 16)) ?: MapTimeMode.AUTO
    fun safeShare() = obj.str("shareUrl", 512).takeIf { it.isNotEmpty() }?.let(CampusMapRepository::shareLink)
    return when (type) {
        "ready" -> MapWebEvent.Ready(
            version = obj.intVal("version", 1).coerceIn(1, 99),
            campus = safeCampus(),
            building = safeBuilding(),
            floor = obj.intVal("floor", 0).coerceIn(0, 6),
            wing = safeWing(),
            quality = safeQuality(),
            time = safeTime(),
            phase = safePhase(),
            environment = obj.boolVal("environment", true),
            explode = obj.floatVal("explode", 0f).coerceIn(0f, 14f),
            shareUrl = safeShare(),
        )
        "state" -> {
            val floors = runCatching {
                obj["routeFloors"]?.jsonArray?.mapNotNull { el ->
                    el.jsonPrimitive.contentOrNull?.takeIf { it.matches(Regex("[ABCT]-F[1-6]")) }
                }.orEmpty()
            }.getOrDefault(emptyList())
            MapWebEvent.State(
                campus = safeCampus(),
                building = safeBuilding(),
                floor = obj.intVal("floor", 0).coerceIn(0, 6),
                wing = safeWing(),
                quality = safeQuality(),
                time = safeTime(),
                phase = safePhase(),
                environment = obj.boolVal("environment", true),
                explode = obj.floatVal("explode", 0f).coerceIn(0f, 14f),
                envStatus = obj.str("envStatus", 24),
                modelsStatus = obj.str("modelsStatus", 24),
                routeFloors = floors,
                shareUrl = safeShare(),
            )
        }
        "buildingTap" -> MapWebEvent.BuildingTap(
            building = safeBuilding(),
            wing = safeWing(),
        )
        "roomTap" -> {
            val nodeId = obj.str("nodeId", 64)
            if (nodeId.isEmpty()) return null
            MapWebEvent.RoomTap(
                nodeId = nodeId,
                floor = obj.str("floor", 16),
                name = obj.str("name", 64),
                building = safeBuilding(),
                wing = safeWing(),
            )
        }
        "phase" -> MapWebEvent.Phase(safePhase())
        "status" -> MapWebEvent.Status(
            loading = obj.boolVal("loading", false),
            message = obj.str("message", 120),
            kind = obj.str("kind", 16).ifEmpty { "info" },
        )
        "webglFallback" -> MapWebEvent.WebGlFallback(
            reason = obj.str("reason", 120).ifEmpty { "3d_unavailable" },
        )
        else -> null
    }
}

internal fun encodeBridgeDispatchJs(command: JsonObject): String {
    val json = Json.encodeToString(JsonObject.serializer(), command)
        .replace("\u2028", "\\u2028")
        .replace("\u2029", "\\u2029")
    return "window.CampusMapBridge&&window.CampusMapBridge.dispatch($json);"
}

internal object MapBridgeCommands {
    fun setCampus(campus: String) = buildJsonObject {
        put("action", "setCampus")
        put("campus", campus)
    }

    fun setBuilding(building: String, wing: String? = null) = buildJsonObject {
        put("action", "setBuilding")
        put("building", building)
        if (!wing.isNullOrEmpty()) put("wing", wing)
    }

    fun setFloor(floor: Int, building: String? = null) = buildJsonObject {
        put("action", "setFloor")
        put("floor", floor)
        if (!building.isNullOrEmpty()) put("building", building)
    }

    fun focusWing(wing: String) = buildJsonObject {
        put("action", "focusWing")
        put("wing", wing)
    }

    fun focusRoom(room: String) = buildJsonObject {
        put("action", "focusRoom")
        put("room", room)
    }

    fun expandFloors(floors: List<Int>, building: String? = null, explode: Float? = null) = buildJsonObject {
        put("action", "expandFloors")
        put("floors", buildJsonArray { floors.forEach { add(JsonPrimitive(it)) } })
        if (!building.isNullOrEmpty()) put("building", building)
        if (explode != null) put("explode", explode)
    }

    fun setExplode(value: Float) = buildJsonObject {
        put("action", "setExplode")
        put("value", value)
    }

    fun setTime(mode: MapTimeMode) = buildJsonObject {
        put("action", "setTime")
        put("time", mode.key)
    }

    fun setQuality(quality: MapQuality) = buildJsonObject {
        put("action", "setQuality")
        put("quality", quality.key)
    }

    fun setEnvironment(enabled: Boolean) = buildJsonObject {
        put("action", "setEnvironment")
        put("enabled", enabled)
    }

    fun setTheme(dark: Boolean, accentHex: String) = buildJsonObject {
        put("action", "setTheme")
        put("theme", if (dark) "dark" else "light")
        put("accent", accentHex.removePrefix("#"))
    }

    fun showRoute(from: String, to: String, mode: RouteMode, signs: Boolean) = buildJsonObject {
        put("action", "showRoute")
        put("from", from)
        put("to", to)
        put("mode", mode.key)
        put("signs", signs)
    }

    fun clearRoute() = buildJsonObject { put("action", "clearRoute") }

    fun focusStep(floor: String, nodeId: String? = null) = buildJsonObject {
        put("action", "focusStep")
        put("floor", floor)
        if (!nodeId.isNullOrEmpty()) put("nodeId", nodeId)
    }

    fun fitRoute() = buildJsonObject { put("action", "fitRoute") }
    fun resetCamera() = buildJsonObject { put("action", "resetCamera") }
    fun focusGate() = buildJsonObject { put("action", "focusGate") }

    fun zoom(factor: Float) = buildJsonObject {
        put("action", "zoom")
        put("factor", factor)
    }

    fun setInsets(top: Int, bottom: Int, left: Int, right: Int) = buildJsonObject {
        put("action", "setInsets")
        put("insets", buildJsonObject {
            put("top", top)
            put("bottom", bottom)
            put("left", left)
            put("right", right)
        })
    }
}

private val CoalesceActions = setOf("setInsets", "setTheme", "setExplode", "setTime", "setQuality", "setEnvironment")

internal class MapBridgeController {
    private var webView: WebView? = null
    private var ready: Boolean = false
    private val pending = ArrayDeque<JsonObject>()

    fun attach(view: WebView) {
        webView = view
        ready = false
    }

    fun detach(view: WebView) {
        if (webView === view) {
            webView = null
            ready = false
            pending.clear()
        }
    }

    fun resetReady() {
        ready = false
    }

    fun markReady() {
        val view = webView ?: return
        if (!CampusMapRepository.isTrustedMapUri(view.url)) return
        ready = true
        while (pending.isNotEmpty()) {
            val cmd = pending.removeFirst()
            view.evaluateJavascript(encodeBridgeDispatchJs(cmd), null)
        }
    }

    fun send(command: JsonObject) {
        val view = webView
        if (!ready || view == null) {
            val action = command.str("action", 32)
            if (action in CoalesceActions) {
                pending.removeAll { it.str("action", 32) == action }
            }
            if (pending.size >= 16) pending.removeFirst()
            pending.addLast(command)
            return
        }
        view.post {
            if (!CampusMapRepository.isTrustedMapUri(view.url)) return@post
            view.evaluateJavascript(encodeBridgeDispatchJs(command), null)
        }
    }

    fun setCampus(campus: String) = send(MapBridgeCommands.setCampus(campus))
    fun setBuilding(building: String, wing: String? = null) = send(MapBridgeCommands.setBuilding(building, wing))
    fun setFloor(floor: Int, building: String? = null) = send(MapBridgeCommands.setFloor(floor, building))
    fun focusWing(wing: String) = send(MapBridgeCommands.focusWing(wing))
    fun focusRoom(room: String) = send(MapBridgeCommands.focusRoom(room))
    fun expandFloors(floors: List<Int>, building: String? = null, explode: Float? = null) =
        send(MapBridgeCommands.expandFloors(floors, building, explode))
    fun setExplode(value: Float) = send(MapBridgeCommands.setExplode(value))
    fun setTime(mode: MapTimeMode) = send(MapBridgeCommands.setTime(mode))
    fun setQuality(quality: MapQuality) = send(MapBridgeCommands.setQuality(quality))
    fun setEnvironment(enabled: Boolean) = send(MapBridgeCommands.setEnvironment(enabled))
    fun setTheme(dark: Boolean, accentHex: String) = send(MapBridgeCommands.setTheme(dark, accentHex))
    fun showRoute(from: String, to: String, mode: RouteMode, signs: Boolean) =
        send(MapBridgeCommands.showRoute(from, to, mode, signs))
    fun clearRoute() = send(MapBridgeCommands.clearRoute())
    fun focusStep(floor: String, nodeId: String? = null) = send(MapBridgeCommands.focusStep(floor, nodeId))
    fun fitRoute() = send(MapBridgeCommands.fitRoute())
    fun resetCamera() = send(MapBridgeCommands.resetCamera())
    fun focusGate() = send(MapBridgeCommands.focusGate())
    fun zoom(factor: Float) = send(MapBridgeCommands.zoom(factor))
    fun setInsets(top: Int, bottom: Int, left: Int, right: Int) =
        send(MapBridgeCommands.setInsets(top, bottom, left, right))
}
