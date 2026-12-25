package top.kiespro.stdu.widget

import android.content.Context
import org.json.JSONObject
import top.kiespro.stdu.data.model.CAMPUS_BENBU
import top.kiespro.stdu.data.model.CAMPUS_LONGSHAN
import top.kiespro.stdu.data.model.campusById
import top.kiespro.stdu.data.weather.CampusWeatherRepository
import top.kiespro.stdu.data.weather.CampusWeatherSnapshot
import top.kiespro.stdu.data.weather.weatherPresentation

/**
 * 桌面 Widget 轻量化天气适配器：
 * 内部委托给 [CampusWeatherRepository] 按校区独立缓存与并发去重，
 * 同时向后兼容旧版 `widget_weather_cache` 键（原旧缓存固定为本部坐标，仅作本部首次冷启兜底）。
 */
object WidgetWeather {

    data class Info(
        /** Open-Meteo weather_code（渲染器据此选图标与描述） */
        val code: Int,
        val temp: Int,
        /** 未来 2 小时内首次降水距离现在的分钟数（0 表示正在下雨，null 表示无雨） */
        val rainMinutes: Int? = null,
    ) {
        /** 兜底单行天气文案（如「☀️ 23° · 晴 · 约30分钟后有雨」） */
        fun displayLine(): String {
            val pres = weatherPresentation(code)
            val advice = when {
                rainMinutes == null -> ""
                rainMinutes <= 0 -> "记得带伞"
                else -> "约${rainMinutes}分钟后有雨"
            }
            return listOf("${pres.emoji} ${temp}°", pres.label, advice)
                .filter { it.isNotBlank() }
                .joinToString(" · ")
        }
    }

    private const val LEGACY_PREFS = "widget_weather_cache"
    private const val LEGACY_KEY_JSON = "json"

    fun cached(context: Context, campusId: String = CAMPUS_LONGSHAN): Info? {
        val app = context.applicationContext
        val id = campusById(campusId).id
        CampusWeatherRepository.cached(app, id)?.let { return it.toWidgetInfo() }
        if (id == CAMPUS_BENBU) {
            return readLegacyBenbuCache(app)
        }
        return null
    }

    fun isFresh(
        context: Context,
        campusId: String = CAMPUS_LONGSHAN,
        nowMillis: Long = System.currentTimeMillis(),
    ): Boolean = CampusWeatherRepository.isFresh(context.applicationContext, campusId, nowMillis)

    /** 优先返回 15 分钟内的新鲜缓存，过期时并发去重刷新一次。 */
    suspend fun getOrRefresh(context: Context, campusId: String = CAMPUS_LONGSHAN): Info? {
        val app = context.applicationContext
        return CampusWeatherRepository.getOrRefresh(app, campusId)?.toWidgetInfo()
            ?: cached(app, campusId)
    }

    /** 在 IO 协程中刷新天气并持久化，并发请求自动合并去重。 */
    suspend fun refresh(context: Context, campusId: String = CAMPUS_LONGSHAN): Info? =
        CampusWeatherRepository.refresh(context.applicationContext, campusId)?.toWidgetInfo()

    private fun readLegacyBenbuCache(context: Context): Info? = runCatching {
        val sp = context.getSharedPreferences(LEGACY_PREFS, Context.MODE_PRIVATE)
        val raw = sp.getString(LEGACY_KEY_JSON, null) ?: return null
        val o = JSONObject(raw)
        Info(
            code = o.optInt("c", 3),
            temp = o.optInt("t", 0),
            rainMinutes = if (o.has("r") && !o.isNull("r")) o.optInt("r") else null,
        )
    }.getOrNull()
}

fun CampusWeatherSnapshot.toWidgetInfo(): WidgetWeather.Info = WidgetWeather.Info(
    code = current.code,
    temp = current.temp,
    rainMinutes = rainMinutes,
)
