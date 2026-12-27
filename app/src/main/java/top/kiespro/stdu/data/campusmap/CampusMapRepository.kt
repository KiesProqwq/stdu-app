package top.kiespro.stdu.data.campusmap

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl

internal object CampusMapRepository {
    @Volatile private var cached: CampusRouter? = null
    private val lock = Mutex()

    suspend fun load(context: Context): CampusRouter {
        cached?.let { return it }
        return withContext(Dispatchers.IO) {
            lock.withLock {
                cached ?: context.assets.open("campus_map.json").bufferedReader().use {
                    CampusRouter.parse(it.readText()).also { router -> cached = router }
                }
            }
        }
    }

    const val HOST = "xn--psszg58co75h8ve4zs.icu"

    fun webUrl(floor: String?, from: String?, to: String?, mode: RouteMode, signs: Boolean, embed: Boolean) =
        "https://$HOST/map/".toHttpUrl().newBuilder().apply {
            addQueryParameter("building", floor?.substringBefore("-") ?: "all")
            if (floor != null) addQueryParameter("floor", floor.substringAfter("-F"))
            addQueryParameter("mode", mode.key)
            addQueryParameter("signage", if (signs) "1" else "0")
            addQueryParameter("view", "3d")
            if (from != null) addQueryParameter("from", from)
            if (to != null) addQueryParameter("to", to)
            if (embed) addQueryParameter("embed", "1")
        }.build().toString()
}
