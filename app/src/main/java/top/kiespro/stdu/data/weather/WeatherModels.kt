package top.kiespro.stdu.data.weather

import kotlinx.serialization.Serializable

@Serializable
data class CampusWeatherSnapshot(
    val campusId: String,
    val fetchedAt: Long,
    val current: CurrentWeather,
    /** 未来 2 小时内首次降水距今分钟数（0 = 正在下，null = 2h 内无雨） */
    val rainMinutes: Int? = null,
    val hourly: List<HourlyWeather> = emptyList(),
    val daily: List<DailyWeather> = emptyList(),
    val airQuality: AirQualityInfo? = null,
    val airFetchedAt: Long = 0L,
)

@Serializable
data class CurrentWeather(
    val code: Int,
    val temp: Int,
    val apparentTemp: Int,
    val humidity: Int,
    val windSpeedKmh: Double,
    val windGustsKmh: Double,
    val isDay: Boolean = true,
)

@Serializable
data class HourlyWeather(
    /** ISO 本地时间 yyyy-MM-dd'T'HH:mm */
    val timeIso: String,
    val epochMillis: Long,
    val temp: Int,
    val apparentTemp: Int,
    val code: Int,
    val precipProb: Int,
    val precipMm: Double,
    val windSpeedKmh: Double,
)

@Serializable
data class DailyWeather(
    /** yyyy-MM-dd */
    val dateIso: String,
    val code: Int,
    val tempMin: Int,
    val tempMax: Int,
    val precipProbMax: Int,
    val windMaxKmh: Double,
    val uvIndexMax: Double,
)

@Serializable
data class AirQualityInfo(
    /** 中国国标实时 AQI（HJ 633-2012）；-1 表示旧缓存未写入，读取时按实时浓度自动补算 */
    val cnAqi: Int = -1,
    val usAqi: Int = 0,
    val pm25: Double = 0.0,
    val pm10: Double = 0.0,
    val dust: Double = 0.0,
    val ozone: Double? = null,
    val nitrogenDioxide: Double? = null,
    val sulphurDioxide: Double? = null,
    val carbonMonoxide: Double? = null,
) {
    /** 对外统一展示与分级的实时国标 AQI */
    val displayAqi: Int
        get() = when {
            cnAqi >= 0 -> cnAqi
            pm25 > 0.0 || pm10 > 0.0 ||
                (ozone ?: 0.0) > 0.0 ||
                (nitrogenDioxide ?: 0.0) > 0.0 ||
                (sulphurDioxide ?: 0.0) > 0.0 ||
                (carbonMonoxide ?: 0.0) > 0.0 -> ChinaAqiCalculator.compute(
                pm25 = pm25,
                pm10 = pm10,
                ozone = ozone,
                nitrogenDioxide = nitrogenDioxide,
                sulphurDioxide = sulphurDioxide,
                carbonMonoxide = carbonMonoxide,
            )
            else -> usAqi.coerceAtLeast(0)
        }
}

/**
 * 中国生态环境部《环境空气质量指数（AQI）技术规定（试行）》（HJ 633-2012）实时小时 AQI 计算器。
 * 输入浓度单位均为 µg/m³（与 Open-Meteo Air Quality 接口返回一致，其中 CO 内部折算为 mg/m³）。
 */
object ChinaAqiCalculator {
    private val IAQI_LEVELS = doubleArrayOf(0.0, 50.0, 100.0, 150.0, 200.0, 300.0, 400.0, 500.0)

    // 实时报按 HJ 633-2012 标准表：PM2.5 / PM10 沿用 24h 限值表对当前小时浓度实时换算
    private val BP_PM25 = doubleArrayOf(0.0, 35.0, 75.0, 115.0, 150.0, 250.0, 350.0, 500.0)
    private val BP_PM10 = doubleArrayOf(0.0, 50.0, 150.0, 250.0, 350.0, 420.0, 500.0, 600.0)
    private val BP_O3_1H = doubleArrayOf(0.0, 160.0, 200.0, 300.0, 400.0, 800.0, 1000.0, 1200.0)
    private val BP_NO2_1H = doubleArrayOf(0.0, 100.0, 200.0, 700.0, 1200.0, 2340.0, 3090.0, 3840.0)
    private val BP_SO2_1H = doubleArrayOf(0.0, 150.0, 500.0, 650.0, 800.0, 1600.0, 2100.0, 2620.0)
    // CO 1h 限值（mg/m³）：0, 5, 10, 35, 60, 90, 120, 150
    private val BP_CO_1H_MG = doubleArrayOf(0.0, 5.0, 10.0, 35.0, 60.0, 90.0, 120.0, 150.0)

    fun compute(
        pm25: Double? = null,
        pm10: Double? = null,
        ozone: Double? = null,
        nitrogenDioxide: Double? = null,
        sulphurDioxide: Double? = null,
        carbonMonoxide: Double? = null,
    ): Int {
        var maxIaqi = 0
        pm25?.let { maxIaqi = maxOf(maxIaqi, iaqi(it, BP_PM25)) }
        pm10?.let { maxIaqi = maxOf(maxIaqi, iaqi(it, BP_PM10)) }
        ozone?.let { maxIaqi = maxOf(maxIaqi, iaqi(it, BP_O3_1H)) }
        nitrogenDioxide?.let { maxIaqi = maxOf(maxIaqi, iaqi(it, BP_NO2_1H)) }
        sulphurDioxide?.let { maxIaqi = maxOf(maxIaqi, iaqi(it, BP_SO2_1H)) }
        carbonMonoxide?.let { maxIaqi = maxOf(maxIaqi, iaqi(it / 1000.0, BP_CO_1H_MG)) }
        return maxIaqi
    }

    internal fun iaqi(concentration: Double, breakpoints: DoubleArray): Int {
        if (!concentration.isFinite() || concentration <= 0.0) return 0
        val last = breakpoints.lastIndex
        if (concentration >= breakpoints[last]) return IAQI_LEVELS[last].toInt()
        for (i in 0 until last) {
            val bpLo = breakpoints[i]
            val bpHi = breakpoints[i + 1]
            if (concentration <= bpHi) {
                val iaqiLo = IAQI_LEVELS[i]
                val iaqiHi = IAQI_LEVELS[i + 1]
                val value = (iaqiHi - iaqiLo) / (bpHi - bpLo) * (concentration - bpLo) + iaqiLo
                return kotlin.math.ceil(value).toInt().coerceIn(0, 500)
            }
        }
        return 500
    }
}

data class WeatherPresentation(
    val emoji: String,
    val label: String,
)

/** WMO 天气码对应的表情与简明中文描述 */
fun weatherPresentation(code: Int, isDay: Boolean = true): WeatherPresentation = when (code) {
    0 -> WeatherPresentation(if (isDay) "☀️" else "🌙", "晴")
    1 -> WeatherPresentation(if (isDay) "🌤️" else "☁️", "晴间多云")
    2 -> WeatherPresentation("⛅", "多云")
    3 -> WeatherPresentation("☁️", "阴")
    45, 48 -> WeatherPresentation("🌫️", "雾")
    in 51..57 -> WeatherPresentation("🌦️", "毛毛雨")
    61 -> WeatherPresentation("🌧️", "小雨")
    63 -> WeatherPresentation("🌧️", "中雨")
    65 -> WeatherPresentation("🌧️", "大雨")
    66, 67 -> WeatherPresentation("🌧️", "冻雨")
    in 80..82 -> WeatherPresentation("🌧️", "阵雨")
    71 -> WeatherPresentation("❄️", "小雪")
    73 -> WeatherPresentation("❄️", "中雪")
    75 -> WeatherPresentation("❄️", "大雪")
    77 -> WeatherPresentation("❄️", "霰")
    85, 86 -> WeatherPresentation("❄️", "阵雪")
    in 95..99 -> WeatherPresentation("⛈️", "雷雨")
    else -> WeatherPresentation("⛅", "多云")
}

fun isSnowWeatherCode(code: Int): Boolean = code in 71..77 || code in 85..86

fun isPrecipitationWeatherCode(code: Int): Boolean =
    code in 51..67 || code in 71..77 || code in 80..86 || code in 95..99
