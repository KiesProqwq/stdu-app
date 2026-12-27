package top.kiespro.stdu.data.campusmap

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import top.kiespro.stdu.data.model.CAMPUS_LONGSHAN

internal enum class MapCampus(val title: String, val webId: String, val asset: String) {
    MAIN("校本部", "main", "campus_map.json"),
    LONGSHAN("龙山校区", "longshan", "campus_map_longshan.json");

    companion object {
        fun fromId(id: String) = if (id == CAMPUS_LONGSHAN) LONGSHAN else MAIN
    }
}

internal object CampusMapRepository {
    private val cached = mutableMapOf<MapCampus, CampusRouter>()
    private val lock = Mutex()

    suspend fun load(context: Context, campus: MapCampus): CampusRouter =
        withContext(Dispatchers.IO) {
            lock.withLock {
                cached.getOrPut(campus) {
                    context.assets.open(campus.asset).bufferedReader().use { CampusRouter.parse(it.readText()) }
                }
            }
        }

    const val HOST = "xn--psszg58co75h8ve4zs.icu"

    fun isTrustedMapUri(raw: String?): Boolean {
        val url = raw?.toHttpUrlOrNull() ?: return false
        if (url.scheme != "https" || url.host != HOST || url.port != 443) return false
        return url.encodedPath == "/map/" || url.encodedPath == "/map/index.html"
    }

    fun shareLink(raw: String): String? {
        val url = raw.toHttpUrlOrNull() ?: return null
        if (url.scheme != "https" || url.host != HOST || url.port != 443 || url.encodedPath != "/map/") return null
        val clean = "https://$HOST/map/".toHttpUrl().newBuilder()
        for (key in listOf("campus", "building", "floor", "from", "to", "mode", "signage", "view",
            "quality", "time", "explode", "env")) {
            url.queryParameter(key)?.let { clean.addQueryParameter(key, it) }
        }
        return clean.build().toString()
    }

    fun webUrl(campus: MapCampus, floor: String?, from: String?, to: String?, mode: RouteMode, signs: Boolean, embed: Boolean) =
        "https://$HOST/map/".toHttpUrl().newBuilder().apply {
            addQueryParameter("campus", campus.webId)
            addQueryParameter("building", floor?.substringBefore("-") ?: "all")
            if (floor != null) addQueryParameter("floor", floor.substringAfter("-F"))
            addQueryParameter("mode", mode.key)
            addQueryParameter("signage", if (signs) "1" else "0")
            addQueryParameter("view", "3d")
            if (from != null) addQueryParameter("from", from)
            if (to != null) addQueryParameter("to", to)
            if (embed) addQueryParameter("embed", "1")
        }.build().toString()

    fun webCanvasUrl(
        campus: MapCampus,
        building: String,
        floor: Int,
        from: String?,
        to: String?,
        mode: RouteMode,
        signs: Boolean,
        quality: String,
        time: String,
        environment: Boolean,
        theme: String,
        accentHex: String,
        explode: Float = 0f,
    ): String = "https://$HOST/map/".toHttpUrl().newBuilder().apply {
        addQueryParameter("campus", campus.webId)
        addQueryParameter("building", building)
        if (floor > 0 && building != "all") addQueryParameter("floor", floor.toString())
        addQueryParameter("view", "3d")
        addQueryParameter("mode", mode.key)
        addQueryParameter("signage", if (signs) "1" else "0")
        addQueryParameter("quality", quality)
        if (time != "auto") addQueryParameter("time", time)
        if (!environment) addQueryParameter("env", "0")
        if (explode > 0f && floor == 0 && building != "all") addQueryParameter("explode", explode.toString())
        if (from != null) addQueryParameter("from", from)
        if (to != null) addQueryParameter("to", to)
        addQueryParameter("embed", "1")
        addQueryParameter("shell", "app")
        addQueryParameter("controls", "native")
        addQueryParameter("theme", if (theme == "dark") "dark" else "light")
        val cleanAccent = accentHex.removePrefix("#")
        if (cleanAccent.matches(Regex("[0-9a-fA-F]{6}"))) addQueryParameter("accent", cleanAccent)
    }.build().toString()
}

internal data class PlanSelection(
    val from: String?, val to: String?, val floor: String, val mode: RouteMode, val signs: Boolean,
)

internal fun CampusRouter.readMapLink(raw: String, campus: MapCampus): PlanSelection? {
    val link = CampusMapRepository.shareLink(raw)?.toHttpUrl() ?: return null
    if ((link.queryParameter("campus") ?: "main") != campus.webId) return null
    val from = get(link.queryParameter("from"))
    val to = get(link.queryParameter("to"))
    val building = link.queryParameter("building")
    val level = link.queryParameter("floor") ?: "1"
    val floor = "$building-F$level".takeIf { it in data.floors } ?: from?.f ?: to?.f ?: data.floors.keys.first()
    val mode = RouteMode.entries.find { it.key == link.queryParameter("mode") } ?: RouteMode.FASTEST
    return PlanSelection(from?.id, to?.id, floor, mode, !isLongshan && link.queryParameter("signage") != "0")
}
