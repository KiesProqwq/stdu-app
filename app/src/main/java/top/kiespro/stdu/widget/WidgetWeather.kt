package top.kiespro.stdu.widget

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import top.kiespro.stdu.data.network.SharedHttpClient
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/**
 * 校园实时天气（首页与桌面 Widget 共用 15 分钟内存 + 磁盘缓存）：
 * 复用全应用共享 [SharedHttpClient]，并以协程 [Mutex] 并发去重，绝不泄漏裸线程。
 */
object WidgetWeather {

    data class Info(
        /** Open-Meteo weather_code（渲染器据此选图标与描述） */
        val code: Int,
        val temp: Int,
        /** 未来 2 小时内首次降水距离现在的分钟数（0 表示正在下雨，null 表示无雨） */
        val rainMinutes: Int? = null,
    ) {
        /** 首页天气详情行（如「☀️ 23° · 晴 · 约30分钟后有雨」） */
        fun displayLine(): String {
            val (emoji, desc) = when (code) {
                0 -> "☀️" to "晴"
                1 -> "🌤️" to "晴间多云"
                2 -> "⛅" to "多云"
                3 -> "☁️" to "阴"
                45, 48 -> "🌫️" to "雾"
                in 51..57 -> "🌦️" to "毛毛雨"
                in 61..67, in 80..82 -> "🌧️" to "雨"
                in 71..77, in 85..86 -> "❄️" to "雪"
                in 95..99 -> "⛈️" to "雷雨"
                else -> "⛅" to "多云"
            }
            val advice = when {
                rainMinutes == null -> ""
                rainMinutes <= 0 -> "记得带伞"
                else -> "约${rainMinutes}分钟后有雨"
            }
            return listOf("$emoji ${temp}°", desc, advice)
                .filter { it.isNotBlank() }
                .joinToString(" · ")
        }
    }

    private const val PREFS = "widget_weather_cache"
    private const val KEY_JSON = "json"
    private const val KEY_TS = "ts"
    private const val FRESH_MS = 15 * 60 * 1000L

    @Volatile
    private var memoryCache: Pair<Long, Info>? = null
    private val fetchMutex = Mutex()

    private val http: OkHttpClient by lazy {
        SharedHttpClient.newBuilder()
            .callTimeout(5, TimeUnit.SECONDS)
            .build()
    }

    fun cached(context: Context): Info? {
        memoryCache?.second?.let { return it }
        val sp = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = sp.getString(KEY_JSON, null) ?: return null
        val ts = sp.getLong(KEY_TS, 0L)
        return runCatching { fromJson(JSONObject(raw)) }.getOrNull()?.also { info ->
            memoryCache = ts to info
        }
    }

    fun isFresh(context: Context, nowMillis: Long = System.currentTimeMillis()): Boolean {
        memoryCache?.let { (ts, _) -> return nowMillis - ts < FRESH_MS }
        val sp = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return nowMillis - sp.getLong(KEY_TS, 0L) < FRESH_MS
    }

    /** 优先返回 15 分钟内的新鲜缓存，过期时并发去重刷新一次。 */
    suspend fun getOrRefresh(context: Context): Info? {
        val app = context.applicationContext
        val local = cached(app)
        if (local != null && isFresh(app)) return local
        return refresh(app) ?: local
    }

    /** 在 IO 协程中刷新天气并持久化，并发请求自动合并去重。 */
    suspend fun refresh(context: Context): Info? = fetchMutex.withLock {
        val app = context.applicationContext
        val local = cached(app)
        if (local != null && isFresh(app)) return local
        val fresh = withContext(Dispatchers.IO) { fetch() }
        if (fresh != null) store(app, fresh)
        fresh
    }

    private fun store(context: Context, info: Info) {
        val now = System.currentTimeMillis()
        memoryCache = now to info
        runCatching {
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_JSON, toJson(info).toString())
                .putLong(KEY_TS, now)
                .apply()
        }
    }

    private fun toJson(i: Info) = JSONObject()
        .put("c", i.code)
        .put("t", i.temp)
        .apply { if (i.rainMinutes != null) put("r", i.rainMinutes) }

    private fun fromJson(o: JSONObject) = Info(
        code = o.optInt("c", 3),
        temp = o.optInt("t", 0),
        rainMinutes = if (o.has("r") && !o.isNull("r")) o.optInt("r") else null,
    )

    private fun fetch(): Info? = runCatching {
        val url = "https://api.open-meteo.com/v1/forecast" +
            "?latitude=38.078&longitude=114.513" +
            "&current=temperature_2m,weather_code" +
            "&minutely_15=precipitation&forecast_minutely_15=8" +
            "&timezone=Asia%2FShanghai"
        http.newCall(Request.Builder().url(url).build()).execute().use { resp ->
            val body = resp.body?.string() ?: return null
            val root = JSONObject(body)
            val cur = root.optJSONObject("current") ?: return null
            val temp = cur.optDouble("temperature_2m", Double.NaN)
            if (temp.isNaN()) return null
            val precArr = root.optJSONObject("minutely_15")?.optJSONArray("precipitation")
            var rainMinutes: Int? = null
            if (precArr != null) {
                val limit = minOf(precArr.length(), 8)
                for (idx in 0 until limit) {
                    if (precArr.optDouble(idx, 0.0) > 0.05) {
                        rainMinutes = idx * 15
                        break
                    }
                }
            }
            Info(
                code = cur.optInt("weather_code", 3),
                temp = temp.roundToInt(),
                rainMinutes = rainMinutes,
            )
        }
    }.getOrNull()
}
