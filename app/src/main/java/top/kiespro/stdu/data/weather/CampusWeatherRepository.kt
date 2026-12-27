package top.kiespro.stdu.data.weather

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import top.kiespro.stdu.data.model.CampusOption
import top.kiespro.stdu.data.model.campusById
import top.kiespro.stdu.data.network.SharedHttpClient
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/** 天气拉取结果：区分在线最新 / 缓存命中与离线降级回退 */
data class WeatherFetchOutcome(
    val snapshot: CampusWeatherSnapshot?,
    val offlineFallback: Boolean = false,
)

internal interface WeatherSnapshotStore {
    fun read(campusId: String): String?
    fun write(campusId: String, rawJson: String)
}

internal class SharedPrefsWeatherStore(context: Context) : WeatherSnapshotStore {
    private val app = context.applicationContext

    override fun read(campusId: String): String? = runCatching {
        app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(keyFor(campusId), null)
    }.getOrNull()

    override fun write(campusId: String, rawJson: String) {
        try {
            app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(keyFor(campusId), rawJson)
                .apply()
        } catch (_: Exception) {
        }
    }

    companion object {
        const val PREFS_NAME = "campus_weather_cache_v2"
        fun keyFor(campusId: String): String = "snapshot_$campusId"
    }
}

/**
 * Open-Meteo Forecast 与 Air Quality 响应纯函数解析器（无 Android 依赖，便于 JVM 单测）。
 */
object WeatherParser {
    val SHANGHAI_ZONE: ZoneId = ZoneId.of("Asia/Shanghai")

    private val json = Json { ignoreUnknownKeys = true }

    fun parseForecast(
        campusId: String,
        body: String,
        fetchedAt: Long,
        zoneId: ZoneId = SHANGHAI_ZONE,
    ): CampusWeatherSnapshot? = runCatching {
        val root = json.parseToJsonElement(body).jsonObject
        val cur = root["current"] as? JsonObject ?: return null

        val rawTemp = cur.finiteDouble("temperature_2m") ?: return null
        val rawApparent = cur.finiteDouble("apparent_temperature") ?: rawTemp
        val humidity = (cur.finiteDouble("relative_humidity_2m")?.roundToInt() ?: 0).coerceIn(0, 100)
        val code = cur.intVal("weather_code") ?: 3
        val windSpeed = (cur.finiteDouble("wind_speed_10m") ?: 0.0).coerceAtLeast(0.0)
        val windGusts = (cur.finiteDouble("wind_gusts_10m") ?: windSpeed).coerceAtLeast(0.0)
        val isDay = cur.isDayVal("is_day")

        val rainMinutes = parseMinutelyRainMinutes(root["minutely_15"] as? JsonObject)
        val hourly = parseHourly(root["hourly"] as? JsonObject, zoneId)
        val daily = parseDaily(root["daily"] as? JsonObject)

        CampusWeatherSnapshot(
            campusId = campusId,
            fetchedAt = fetchedAt,
            current = CurrentWeather(
                code = code,
                temp = rawTemp.roundToInt(),
                apparentTemp = rawApparent.roundToInt(),
                humidity = humidity,
                windSpeedKmh = windSpeed,
                windGustsKmh = windGusts,
                isDay = isDay,
            ),
            rainMinutes = rainMinutes,
            hourly = hourly,
            daily = daily,
        )
    }.getOrNull()

    fun parseAirQuality(body: String): AirQualityInfo? = runCatching {
        val root = json.parseToJsonElement(body).jsonObject
        val cur = root["current"] as? JsonObject ?: return null
        val usAqiRaw = cur.finiteDouble("us_aqi")?.roundToInt()?.takeIf { it >= 0 }
        val pm25Raw = cur.finiteDouble("pm2_5")?.coerceAtLeast(0.0)
        val pm10Raw = cur.finiteDouble("pm10")?.coerceAtLeast(0.0)
        val dust = (cur.finiteDouble("dust") ?: 0.0).coerceAtLeast(0.0)
        val ozone = cur.finiteDouble("ozone")?.coerceAtLeast(0.0)
        val no2 = cur.finiteDouble("nitrogen_dioxide")?.coerceAtLeast(0.0)
        val so2 = cur.finiteDouble("sulphur_dioxide")?.coerceAtLeast(0.0)
        val co = cur.finiteDouble("carbon_monoxide")?.coerceAtLeast(0.0)

        val hasPollutant = pm25Raw != null || pm10Raw != null ||
            ozone != null || no2 != null || so2 != null || co != null
        if (!hasPollutant && usAqiRaw == null) return null

        val cnAqi = if (hasPollutant) {
            ChinaAqiCalculator.compute(
                pm25 = pm25Raw,
                pm10 = pm10Raw,
                ozone = ozone,
                nitrogenDioxide = no2,
                sulphurDioxide = so2,
                carbonMonoxide = co,
            )
        } else {
            usAqiRaw!!
        }

        AirQualityInfo(
            cnAqi = cnAqi,
            usAqi = usAqiRaw ?: cnAqi,
            pm25 = pm25Raw ?: 0.0,
            pm10 = pm10Raw ?: 0.0,
            dust = dust,
            ozone = ozone,
            nitrogenDioxide = no2,
            sulphurDioxide = so2,
            carbonMonoxide = co,
        )
    }.getOrNull()

    private fun parseMinutelyRainMinutes(minutely: JsonObject?): Int? {
        val precArr = minutely?.get("precipitation") as? JsonArray ?: return null
        val limit = minOf(precArr.size, 8)
        for (idx in 0 until limit) {
            val v = precArr[idx].finiteDouble() ?: 0.0
            if (v > 0.05) return idx * 15
        }
        return null
    }

    private fun parseHourly(hourly: JsonObject?, zoneId: ZoneId): List<HourlyWeather> {
        if (hourly == null) return emptyList()
        val times = hourly["time"] as? JsonArray ?: return emptyList()
        val temps = hourly["temperature_2m"] as? JsonArray
        val apparents = hourly["apparent_temperature"] as? JsonArray
        val probs = hourly["precipitation_probability"] as? JsonArray
        val precips = hourly["precipitation"] as? JsonArray
        val codes = hourly["weather_code"] as? JsonArray
        val winds = hourly["wind_speed_10m"] as? JsonArray

        val result = ArrayList<HourlyWeather>(times.size)
        for (i in 0 until times.size) {
            val timeIso = times[i].stringVal()?.takeIf { it.isNotBlank() } ?: continue
            val epochMillis = runCatching {
                LocalDateTime.parse(timeIso).atZone(zoneId).toInstant().toEpochMilli()
            }.getOrNull() ?: continue
            val tempD = temps?.getOrNull(i)?.finiteDouble() ?: continue
            val appD = apparents?.getOrNull(i)?.finiteDouble() ?: tempD
            val prob = (probs?.getOrNull(i)?.finiteDouble()?.roundToInt() ?: 0).coerceIn(0, 100)
            val precipMm = (precips?.getOrNull(i)?.finiteDouble() ?: 0.0).coerceAtLeast(0.0)
            val code = codes?.getOrNull(i)?.intVal() ?: 3
            val wind = (winds?.getOrNull(i)?.finiteDouble() ?: 0.0).coerceAtLeast(0.0)
            result += HourlyWeather(
                timeIso = timeIso,
                epochMillis = epochMillis,
                temp = tempD.roundToInt(),
                apparentTemp = appD.roundToInt(),
                code = code,
                precipProb = prob,
                precipMm = precipMm,
                windSpeedKmh = wind,
            )
        }
        return result
    }

    private fun parseDaily(daily: JsonObject?): List<DailyWeather> {
        if (daily == null) return emptyList()
        val dates = daily["time"] as? JsonArray ?: return emptyList()
        val codes = daily["weather_code"] as? JsonArray
        val maxs = daily["temperature_2m_max"] as? JsonArray
        val mins = daily["temperature_2m_min"] as? JsonArray
        val probs = daily["precipitation_probability_max"] as? JsonArray
        val winds = daily["wind_speed_10m_max"] as? JsonArray
        val uvs = daily["uv_index_max"] as? JsonArray

        val result = ArrayList<DailyWeather>(dates.size)
        for (i in 0 until dates.size) {
            val dateIso = dates[i].stringVal()?.takeIf { it.isNotBlank() } ?: continue
            val minD = mins?.getOrNull(i)?.finiteDouble()
            val maxD = maxs?.getOrNull(i)?.finiteDouble()
            if (minD == null && maxD == null) continue
            val tempMin = (minD ?: maxD!!).roundToInt()
            val tempMax = (maxD ?: minD!!).roundToInt()
            val code = codes?.getOrNull(i)?.intVal() ?: 3
            val probMax = (probs?.getOrNull(i)?.finiteDouble()?.roundToInt() ?: 0).coerceIn(0, 100)
            val windMax = (winds?.getOrNull(i)?.finiteDouble() ?: 0.0).coerceAtLeast(0.0)
            val uvMax = (uvs?.getOrNull(i)?.finiteDouble() ?: 0.0).coerceAtLeast(0.0)
            result += DailyWeather(
                dateIso = dateIso,
                code = code,
                tempMin = minOf(tempMin, tempMax),
                tempMax = maxOf(tempMin, tempMax),
                precipProbMax = probMax,
                windMaxKmh = windMax,
                uvIndexMax = uvMax,
            )
        }
        return result
    }

    private fun JsonObject.finiteDouble(key: String): Double? = this[key]?.finiteDouble()
    private fun JsonObject.intVal(key: String): Int? = this[key]?.intVal()
    private fun JsonObject.isDayVal(key: String): Boolean {
        val prim = this[key] as? JsonPrimitive ?: return true
        if (prim is JsonNull) return true
        prim.booleanOrNull?.let { return it }
        prim.intOrNull?.let { return it != 0 }
        return true
    }

    private fun JsonElement.finiteDouble(): Double? {
        val prim = this as? JsonPrimitive ?: return null
        if (prim is JsonNull) return null
        val d = prim.doubleOrNull ?: return null
        return if (d.isFinite()) d else null
    }

    private fun JsonElement.intVal(): Int? {
        val prim = this as? JsonPrimitive ?: return null
        if (prim is JsonNull) return null
        prim.intOrNull?.let { return it }
        val d = prim.doubleOrNull ?: return null
        return if (d.isFinite()) d.roundToInt() else null
    }

    private fun JsonElement.stringVal(): String? {
        val prim = this as? JsonPrimitive ?: return null
        if (prim is JsonNull || !prim.isString) return null
        return prim.content
    }
}

/**
 * 分校区实时天气与空气质量仓储：
 * - 按校区隔离内存与磁盘缓存（campus_weather_cache_v2 / snapshot_<campusId>）
 * - 主预报 15 分钟 TTL、空气质量 30 分钟 TTL；手动 force 刷新内置 10 秒防抖
 * - 并发拉取主预报与空气质量并故障隔离（AQI 失败保留有效缓存或置 null，不阻塞主天气）
 * - 按校区独立 Mutex 去重，两校区对照查询互不阻塞
 */
class CampusWeatherRepository internal constructor(
    private val store: WeatherSnapshotStore,
    private val forecastClient: OkHttpClient,
    private val airClient: OkHttpClient,
    private val forecastBaseUrl: String = DEFAULT_FORECAST_BASE_URL,
    private val airBaseUrl: String = DEFAULT_AIR_BASE_URL,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val memoryCache = ConcurrentHashMap<String, CampusWeatherSnapshot>()
    private val campusMutexes = ConcurrentHashMap<String, Mutex>()

    fun cached(campusId: String): CampusWeatherSnapshot? {
        val id = normalizeCampusId(campusId)
        memoryCache[id]?.let { return it }
        val raw = store.read(id) ?: return null
        return runCatching {
            json.decodeFromString(CampusWeatherSnapshot.serializer(), raw)
        }.getOrNull()?.also { snap ->
            memoryCache[id] = snap
        }
    }

    fun isFresh(campusId: String, nowMillis: Long = clock()): Boolean {
        val snap = cached(campusId) ?: return false
        return isMainFresh(snap, nowMillis)
    }

    suspend fun getOrRefresh(campusId: String, force: Boolean = false): CampusWeatherSnapshot? =
        fetchWithStatus(campusId, force).snapshot

    suspend fun refresh(campusId: String, force: Boolean = false): CampusWeatherSnapshot? {
        val outcome = fetchWithStatus(campusId, force)
        return if (outcome.offlineFallback) null else outcome.snapshot
    }

    suspend fun fetchWithStatus(
        campusId: String,
        force: Boolean = false,
    ): WeatherFetchOutcome {
        val campus = campusById(campusId)
        val id = campus.id
        val existing = cached(id)
        val initialNow = clock()
        if (shouldServeCached(existing, force, initialNow)) {
            return WeatherFetchOutcome(existing, offlineFallback = false)
        }

        return mutexFor(id).withLock {
            val latest = cached(id)
            val now = clock()
            if (shouldServeCached(latest, force, now)) {
                return@withLock WeatherFetchOutcome(latest, offlineFallback = false)
            }

            val airReusable = latest?.airQuality != null && isAirFresh(latest, now)
            val shouldFetchAir = force || !airReusable

            val (freshForecast, freshAir) = coroutineScope {
                val forecastTask = async(Dispatchers.IO) { fetchForecast(campus, now) }
                val airTask = if (shouldFetchAir) {
                    async(Dispatchers.IO) { fetchAirQuality(campus) }
                } else {
                    null
                }
                val forecast = forecastTask.await()
                if (forecast == null) {
                    airTask?.cancel()
                    null to null
                } else {
                    val air = runCatching { airTask?.await() }.getOrNull()
                    forecast to air
                }
            }

            if (freshForecast == null) {
                return@withLock WeatherFetchOutcome(
                    snapshot = latest,
                    offlineFallback = latest != null,
                )
            }

            val (finalAir, finalAirTs) = when {
                freshAir != null -> freshAir to now
                airReusable -> latest.airQuality to latest.airFetchedAt
                else -> null to 0L
            }

            val merged = freshForecast.copy(
                airQuality = finalAir,
                airFetchedAt = finalAirTs,
            )
            memoryCache[id] = merged
            try {
                store.write(id, json.encodeToString(CampusWeatherSnapshot.serializer(), merged))
            } catch (_: Exception) {
            }
            WeatherFetchOutcome(merged, offlineFallback = false)
        }
    }

    private fun shouldServeCached(
        snap: CampusWeatherSnapshot?,
        force: Boolean,
        now: Long,
    ): Boolean {
        if (snap == null) return false
        return if (force) {
            (now - snap.fetchedAt) in 0 until FORCE_DEBOUNCE_MS
        } else {
            isMainFresh(snap, now)
        }
    }

    private fun isMainFresh(snap: CampusWeatherSnapshot, now: Long): Boolean =
        (now - snap.fetchedAt) in 0 until MAIN_FRESH_MS

    private fun isAirFresh(snap: CampusWeatherSnapshot, now: Long): Boolean =
        snap.airFetchedAt > 0L && (now - snap.airFetchedAt) in 0 until AIR_FRESH_MS

    private fun mutexFor(campusId: String): Mutex =
        campusMutexes.computeIfAbsent(campusId) { Mutex() }

    private fun normalizeCampusId(campusId: String): String = campusById(campusId).id

    private fun buildForecastUrl(campus: CampusOption): String {
        val lat = String.format(Locale.US, "%.4f", campus.latitude)
        val lon = String.format(Locale.US, "%.4f", campus.longitude)
        return "$forecastBaseUrl?latitude=$lat&longitude=$lon" +
            "&current=temperature_2m,apparent_temperature,relative_humidity_2m,weather_code,wind_speed_10m,wind_gusts_10m,is_day" +
            "&minutely_15=precipitation&forecast_minutely_15=8" +
            "&hourly=temperature_2m,apparent_temperature,precipitation_probability,precipitation,weather_code,wind_speed_10m" +
            "&forecast_hours=24" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max,wind_speed_10m_max,uv_index_max" +
            "&forecast_days=4" +
            "&wind_speed_unit=kmh&timezone=Asia%2FShanghai"
    }

    private fun buildAirUrl(campus: CampusOption): String {
        val lat = String.format(Locale.US, "%.4f", campus.latitude)
        val lon = String.format(Locale.US, "%.4f", campus.longitude)
        return "$airBaseUrl?latitude=$lat&longitude=$lon" +
            "&current=pm2_5,pm10,dust,ozone,nitrogen_dioxide,sulphur_dioxide,carbon_monoxide&timezone=Asia%2FShanghai"
    }

    private fun fetchForecast(campus: CampusOption, fetchedAt: Long): CampusWeatherSnapshot? =
        runCatching {
            val req = Request.Builder().url(buildForecastUrl(campus)).build()
            forecastClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string() ?: return null
                WeatherParser.parseForecast(campus.id, body, fetchedAt)
            }
        }.getOrNull()

    private fun fetchAirQuality(campus: CampusOption): AirQualityInfo? =
        runCatching {
            val req = Request.Builder().url(buildAirUrl(campus)).build()
            airClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string() ?: return null
                WeatherParser.parseAirQuality(body)
            }
        }.getOrNull()

    companion object {
        const val MAIN_FRESH_MS = 15 * 60 * 1000L
        const val AIR_FRESH_MS = 30 * 60 * 1000L
        const val FORCE_DEBOUNCE_MS = 10 * 1000L

        const val DEFAULT_FORECAST_BASE_URL = "https://api.open-meteo.com/v1/forecast"
        const val DEFAULT_AIR_BASE_URL = "https://air-quality-api.open-meteo.com/v1/air-quality"

        @Volatile
        private var instance: CampusWeatherRepository? = null

        private val defaultForecastClient: OkHttpClient by lazy {
            SharedHttpClient.newBuilder()
                .callTimeout(5, TimeUnit.SECONDS)
                .build()
        }

        private val defaultAirClient: OkHttpClient by lazy {
            SharedHttpClient.newBuilder()
                .callTimeout(3500, TimeUnit.MILLISECONDS)
                .build()
        }

        fun getInstance(context: Context): CampusWeatherRepository =
            instance ?: synchronized(this) {
                instance ?: CampusWeatherRepository(
                    store = SharedPrefsWeatherStore(context.applicationContext),
                    forecastClient = defaultForecastClient,
                    airClient = defaultAirClient,
                ).also { instance = it }
            }

        fun cached(context: Context, campusId: String): CampusWeatherSnapshot? =
            getInstance(context).cached(campusId)

        fun isFresh(
            context: Context,
            campusId: String,
            nowMillis: Long = System.currentTimeMillis(),
        ): Boolean = getInstance(context).isFresh(campusId, nowMillis)

        suspend fun getOrRefresh(
            context: Context,
            campusId: String,
            force: Boolean = false,
        ): CampusWeatherSnapshot? = getInstance(context).getOrRefresh(campusId, force)

        suspend fun refresh(
            context: Context,
            campusId: String,
            force: Boolean = false,
        ): CampusWeatherSnapshot? = getInstance(context).refresh(campusId, force)

        suspend fun fetchWithStatus(
            context: Context,
            campusId: String,
            force: Boolean = false,
        ): WeatherFetchOutcome = getInstance(context).fetchWithStatus(campusId, force)
    }
}
