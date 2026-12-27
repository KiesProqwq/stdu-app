package top.kiespro.stdu.data.campusmap

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import top.kiespro.stdu.data.model.CAMPUS_BENBU
import top.kiespro.stdu.data.model.CAMPUS_LONGSHAN
import java.util.PriorityQueue
import kotlin.math.roundToInt

@Serializable
internal data class MapNode(
    val f: String, val p: List<Float>, val id: String = "", val name: String = "",
    val kind: String = "", val via: String = "", val fn: String = "", val inferred: Boolean = false,
    val wing: String = "",
) {
    val building get() = f.substringBefore("-")
    val level get() = f.substringAfter("-F").toIntOrNull() ?: 0
    val numberedRoom get() = name.isNotEmpty() && (name.all(Char::isDigit) ||
        (wing.isNotEmpty() && (kind == "classroom" || kind == "office") && name.last().isDigit()))
}

@Serializable
internal data class MapShape(
    val kind: String, val p: List<List<Float>>, val name: String = "", val node: Int? = null,
    val via: String = "",
)

@Serializable
internal data class MapEdge(
    val a: Int, val b: Int, val m: Double, val s: Double, val back: Double = s,
    val kind: String = "", val via: String = "", val name: String = "",
) {
    fun time(from: Int) = if (from == a) s else back
    fun other(from: Int) = if (from == a) b else a
}

@Serializable
internal data class MapBuilding(val name: String, val count: Int)

@Serializable
internal data class CampusData(
    val buildings: Map<String, MapBuilding>, val floors: Map<String, List<MapShape>>,
    val nodes: List<MapNode>, val edges: List<MapEdge>,
)

internal enum class RouteMode(val key: String, val title: String) {
    FASTEST("fastest", "最快"), FEWER_STAIRS("fewer_stairs", "少爬楼"), STEP_FREE("step_free", "不走楼梯"),
}

internal data class MapStep(val floor: String, val text: String, val anchor: MapNode)
internal data class MapRoute(
    val path: List<MapNode>, val meters: Double, val seconds: Double, val changes: Int,
    val hints: List<String>, val steps: List<MapStep>, val outdoor: Double,
    val connectors: Set<Pair<String, String>>,
)

private val roomPattern = Regex("""(?:校本部|本部)?(?:基础(?:教学楼|楼|教)|基教(?:楼)?|第?([一二12])教(?:学楼|楼)?)[-—]?(\d{3})(?:教室|室)?""")

/** Returns an exact building + door number. Never use an internal Rxx suffix as a door number. */
internal fun classroomQuery(place: String, campus: String, building: String = ""): String? {
    if ("龙山" in campus + place + building || campus == CAMPUS_LONGSHAN) return null
    val text = place.replace(Regex("""\s+"""), "")
    val full = if (text.matches(Regex("""\d{3}室?"""))) building + text else text
    val match = roomPattern.matchEntire(full) ?: return null
    val id = when (match.groupValues[1]) {
        "一", "1" -> "B"
        "二", "2" -> "C"
        else -> "A"
    }
    return id + match.groupValues[2]
}

private val wingRoom = Regex("""(?:龙山(?:校区)?)?(?:新教(?:学楼)?|教学楼)?([A-E])栋?[-—]?(\d{3})(?:教室|室)?""")
private fun wingNumber(text: String): String? = wingRoom.matchEntire(text)?.let {
    it.groupValues[1] + it.groupValues[2]
}

internal data class ClassroomTarget(val campus: MapCampus, val room: String)

internal fun classroomTarget(place: String, campus: String, building: String = ""): ClassroomTarget? {
    classroomQuery(place, campus, building)?.let { return ClassroomTarget(MapCampus.MAIN, it) }
    if (campus == CAMPUS_BENBU || "本部" in campus + place + building) return null
    val location = (place + building).filterNot(Char::isWhitespace)
    // A201 alone is ambiguous across campuses. Require a campus or a Longshan building name.
    if (campus != CAMPUS_LONGSHAN && "龙山" !in campus + location && "新教" !in location) return null
    val text = place.uppercase().filterNot(Char::isWhitespace)
    val full = if (text.matches(Regex("""\d{3}(?:教室|室)?"""))) building.uppercase().filterNot(Char::isWhitespace) + text else text
    return wingNumber(full)?.let { ClassroomTarget(MapCampus.LONGSHAN, it) }
}

internal class CampusRouter(val data: CampusData) {
    companion object {
        private val format = Json { ignoreUnknownKeys = true }
        fun parse(json: String) = CampusRouter(format.decodeFromString<CampusData>(json))
    }

    val isLongshan = "T" in data.buildings
    private val nodes = data.nodes
    private val indices = nodes.indices.filter { nodes[it].id.isNotEmpty() }.associateBy { nodes[it].id }
    val places = indices.values.map { nodes[it] }.sortedWith(compareBy({ it.f }, { it.name }, { it.id }))
    private val links = Array(nodes.size) { mutableListOf<MapEdge>() }.also { lists ->
        for (e in data.edges) {
            lists[e.a].add(e)
            lists[e.b].add(e)
        }
    }

    fun get(id: String?) = id?.let { indices[it] }?.let(nodes::get)
    fun floorName(f: String) = "${data.buildings.getValue(f.substringBefore("-")).name} ${f.substringAfter("-F")} 层"
    fun title(n: MapNode) = "${floorName(n.f)} · ${n.name}" + if (n.inferred) "（推定）" else ""
    private fun roomCode(n: MapNode) = if (isLongshan) n.name else n.building + n.name
    fun room(query: String?) = places.singleOrNull { roomCode(it) == query }
    fun search(raw: String): List<MapNode> {
        val normalized = raw.uppercase().filterNot(Char::isWhitespace)
        val query = if (isLongshan) {
            wingNumber(normalized) ?: normalized.removePrefix("龙山校区").removePrefix("龙山")
                .removePrefix("新教").removePrefix("教学楼")
        } else classroomQuery(raw, "") ?: normalized
        val wing = query.removeSuffix("栋")
        if (isLongshan && wing.length == 1 && wing[0] in 'A'..'E') {
            return places.filter { it.wing == wing || it.name.startsWith(wing + "栋") }
        }
        return places.filter { n ->
            val b = data.buildings.getValue(n.building).name
            val kind = when (n.kind) {
                "toilet" -> "卫生间 厕所 洗手间 wc"
                "classroom" -> "教室"
                "exit" -> "入口 出口 大门"
                "lecture_hall" -> "报告厅 阶梯教室 礼堂"
                "elevator" -> "电梯 无障碍"
                else -> n.kind
            }
            val text = "${n.id} ${n.name} ${n.fn} $kind $b${n.name} ${roomCode(n)} $b${n.level}层 ${n.level}F"
            text.contains(query, ignoreCase = true)
        }
    }

    private data class Visit(val index: Int, val cost: Double)
    private data class Hop(val start: MapNode, val end: MapNode, val edge: MapEdge, val seconds: Double)

    fun route(from: String, to: String, mode: RouteMode = RouteMode.FASTEST, signs: Boolean = true): MapRoute? {
        val target = indices[to] ?: return null
        return solve(indices[from] ?: return null, target, "", mode, signs)
    }

    fun nearest(from: String, kind: String, mode: RouteMode): MapNode? {
        return solve(indices[from] ?: return null, null, kind, mode, false)?.path?.last()
    }

    private fun solve(start: Int, target: Int?, kind: String, mode: RouteMode, signs: Boolean): MapRoute? {
        val destination = target?.let(nodes::get)
        val via = destination?.via.orEmpty().takeIf { signs && mode != RouteMode.STEP_FREE }.orEmpty()
        val costs = DoubleArray(nodes.size) { Double.POSITIVE_INFINITY }
        val prev = arrayOfNulls<MapEdge>(nodes.size)
        val queue = PriorityQueue(compareBy(Visit::cost, Visit::index))
        costs[start] = 0.0
        queue.add(Visit(start, 0.0))
        while (queue.isNotEmpty()) {
            val (i, cost) = queue.remove()
            if (cost > costs[i]) continue
            if (i == target || (target == null && i != start && nodes[i].kind == kind)) {
                val hops = mutableListOf<Hop>()
                var end = i
                while (end != start) {
                    val edge = checkNotNull(prev[end])
                    val begin = edge.other(end)
                    hops += Hop(nodes[begin], nodes[end], edge, edge.time(begin))
                    end = begin
                }
                return describe(nodes[start], hops.asReversed(), via)
            }
            for (e in links[i]) {
                val j = e.other(i)
                if (e.kind == "estimate" && nodes[j].building != destination?.building) continue
                if (mode == RouteMode.STEP_FREE && e.kind == "stair") continue
                if (via.isNotEmpty() && e.via.isNotEmpty() && nodes[j].f == destination?.f && e.via != via) continue
                val penalty = if (mode == RouteMode.FEWER_STAIRS && e.kind == "stair") 90.0 else 0.0
                val next = cost + e.time(i) + penalty
                if (next < costs[j]) {
                    costs[j] = next
                    prev[j] = e
                    queue.add(Visit(j, next))
                }
            }
        }
        return null
    }

    private fun describe(start: MapNode, hops: List<Hop>, via: String): MapRoute {
        val path = listOf(start) + hops.map { it.end }
        val end = path.last()
        val steps = mutableListOf<MapStep>()
        val hints = mutableListOf<String>()
        val vertical = hops.filter { it.edge.via.isNotEmpty() }
        val entry = vertical.lastOrNull { it.end.f == end.f }
        if (via.isNotEmpty() && entry != null) {
            val direction = if (entry.end.level > entry.start.level) "上行" else "下行"
            hints += "现场指示：前往 ${end.name} 请经 ${entry.start.level} 层 ${entry.edge.name}$direction"
        }
        var walk = 0.0
        var outdoor = 0.0
        var i = 0
        while (i < hops.size) {
            val hop = hops[i++]
            val (a, b, e) = hop
            if (e.kind == "estimate") {
                outdoor += e.m
                steps += MapStep(a.f, "步行 ${walk.roundToInt()} 米，从${title(a)}出楼", a)
                steps += MapStep(b.f, "前往${title(b)}（室外估算 ${e.m.roundToInt()} 米）", b)
            } else if (e.via.isNotEmpty()) {
                var last = b
                // Merge successive hops on the same connector in the same direction.
                while (i < hops.size) {
                    val next = hops[i]
                    if (next.edge.via != e.via || (next.end.level > last.level) != (b.level > a.level)) break
                    last = next.end
                    i++
                }
                if (start.f == end.f && hop == vertical.first()) {
                    hints += when (start.f) {
                        "T-F5" -> "5 层连廊不互通，需经 ${last.level} 层连廊跨栋绕行"
                        "T-F2" -> "2 层南侧 A、B 栋之间为挑空中庭，需经 ${last.level} 层绕行"
                        else -> "${start.level} 层南侧东西不连通，需经 ${last.level} 层绕行"
                    }
                }
                val connector = if ("-S" in e.name) "楼梯" + e.name.substringAfter("-S") else e.name
                val action = if (last.level > a.level) "上至" else "下至"
                steps += MapStep(a.f, "${floorName(a.f)} · 步行 ${walk.roundToInt()} 米，经$connector$action ${last.level} 层", a)
            } else {
                walk += e.m
                continue
            }
            walk = 0.0
        }
        if (outdoor > 0) hints += "室外仅估算距离，无实测路网，请按现场道路通行"
        steps += MapStep(end.f, if (hops.isEmpty()) "起点与终点相同" else "步行 ${walk.roundToInt()} 米，到达${title(end)}", end)
        val connectors = vertical.flatMap { listOf(it.start.f to it.edge.via, it.end.f to it.edge.via) }.toSet()
        return MapRoute(path, hops.sumOf { it.edge.m }, hops.sumOf { it.seconds }, vertical.size,
            hints, steps, outdoor, connectors)
    }
}
