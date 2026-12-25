package top.kiespro.stdu.data.weather

import top.kiespro.stdu.data.academic.TermCalculator
import top.kiespro.stdu.data.model.CourseBlock
import top.kiespro.stdu.data.model.CustomCourse
import top.kiespro.stdu.data.model.PeriodTime
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

enum class WindSeverity { CALM, MILD, NOTICE, WARNING, SEVERE }

data class WindLevel(
    val beaufort: Int,
    val levelText: String,
    val desc: String,
    val severity: WindSeverity,
    val tip: String?,
)

data class WindAssessment(
    val sustained: WindLevel,
    val gust: WindLevel,
    val speedKmh: Double,
    val gustsKmh: Double,
) {
    /** GB/T 28591-2012 标准单位（m/s） */
    val speedMs: Double get() = speedKmh / 3.6
    val gustsMs: Double get() = gustsKmh / 3.6

    /** 对齐中国气象局大风蓝色预警信号标准：平均风力 >= 6 级（10.8 m/s）或阵风 >= 7 级（13.9 m/s） */
    val isStrongWindWarning: Boolean
        get() = sustained.beaufort >= 6 || gust.beaufort >= 7

    /** 平均风力 >= 5 级或阵风 >= 6 级 */
    val isWindy: Boolean
        get() = sustained.beaufort >= 5 || gust.beaufort >= 6

    val alertText: String?
        get() = when {
            sustained.beaufort >= 8 || gust.beaufort >= 9 ->
                "${maxOf(sustained.beaufort, gust.beaufort)}级大风预警，注意高空坠物与骑行安全"
            sustained.beaufort >= 6 || gust.beaufort >= 7 ->
                "${if (gust.beaufort >= 7) "阵风${gust.levelText}" else sustained.levelText}大风预警，外出与骑行注意防风"
            sustained.beaufort >= 5 ->
                "5级清风，户外有风注意防风"
            else -> null
        }
}

enum class AqiGrade(val label: String) {
    GOOD("优"),
    MODERATE("良"),
    LIGHT_POLLUTION("轻度污染"),
    MODERATE_POLLUTION("中度污染"),
    HEAVY_POLLUTION("重度污染"),
    SEVERE_POLLUTION("严重污染"),
}

enum class CommuteEventKind { BEFORE_CLASS, AFTER_CLASS }

data class CommuteRainAdvice(
    val kind: CommuteEventKind,
    val startPeriod: Int,
    val endPeriod: Int,
    val eventTimeText: String,
    val definite: Boolean,
    val isSnow: Boolean,
    val detailText: String,
    val homeShortText: String,
)

data class EveningCoolingAdvice(
    val endTimeText: String,
    val endTemp: Int,
    val tempDrop: Int,
    val isEvening: Boolean,
    val detailText: String,
    val homeShortText: String,
)

enum class HourlyClassMarker(val label: String) {
    START("上课"),
    IN_CLASS("有课"),
    DISMISSAL("下课"),
}

enum class HomeBannerKind {
    CURRENT_RAIN,
    COMMUTE_RAIN,
    SOON_RAIN,
    DUST,
    STRONG_WIND,
    EVENING_COOLING,
    AIR_POLLUTION,
    NORMAL,
}

data class HomeBannerAdvice(
    val kind: HomeBannerKind,
    val text: String,
    val isAlert: Boolean,
)

data class WeatherAdvice(
    val presentation: WeatherPresentation,
    val wind: WindAssessment,
    val aqiGrade: AqiGrade?,
    val isDusty: Boolean,
    val dustAdvice: String?,
    val tempSpread: Int?,
    val uvLevelText: String?,
    val uvTip: String?,
    val clothingAdvice: String,
    val isCurrentlyRaining: Boolean,
    val isCurrentlySnowing: Boolean,
    val soonRainMinutes: Int?,
    val commuteRain: CommuteRainAdvice?,
    val eveningCooling: EveningCoolingAdvice?,
    val hasTodayClasses: Boolean,
    val hourlyMarkers: Map<Long, HourlyClassMarker>,
    val homeBanner: HomeBannerAdvice,
)

/**
 * 纯函数天气智能分析与课表联动引擎（无 Android 依赖，可 100% JVM 单元测试）。
 */
object WeatherAdviceEngine {
    private const val COMMUTE_WINDOW_MS = 30 * 60 * 1000L
    private const val MERGE_GAP_MS = 30 * 60 * 1000L
    private const val HOUR_MS = 60 * 60 * 1000L
    private const val TWO_HOURS_MS = 2 * HOUR_MS
    private val TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

    private data class ResolvedCourse(
        val startPeriod: Int,
        val endPeriod: Int,
        val startMillis: Long,
        val endMillis: Long,
        val startTime: LocalTime,
        val endTime: LocalTime,
    )

    private data class ClassSegment(
        val firstStartPeriod: Int,
        val firstEndPeriod: Int,
        val lastStartPeriod: Int,
        val lastEndPeriod: Int,
        val startMillis: Long,
        val endMillis: Long,
        val startTime: LocalTime,
        val endTime: LocalTime,
    )

    /** 合并教务课表与手动课程，筛选今日未隐藏的可见课程 */
    fun todayVisibleCourses(
        scheduleCourses: List<CourseBlock>,
        customCourses: List<CustomCourse>,
        hiddenCourseKeys: Set<String>,
        today: LocalDate,
        termStart: LocalDate,
        termWeeks: Int,
    ): List<CourseBlock> {
        val realWeek = TermCalculator.weekOf(termStart, today)
        if (today.isBefore(termStart) || realWeek < 1 || realWeek > termWeeks) {
            return emptyList()
        }
        val dow = today.dayOfWeek.value
        val merged = scheduleCourses + customCourses.map { it.toCourseBlock() }
        return merged.filter { course ->
            course.dayOfWeek == dow &&
                realWeek in course.weeks &&
                course.stableKey !in hiddenCourseKeys
        }.sortedWith(compareBy<CourseBlock> { it.startPeriod }.thenBy { it.endPeriod })
    }

    /** 按中国国标 GB/T 28591-2012《风力等级》将风速（km/h 折算为 0.1 m/s 精度）划分为 0–12+ 级 */
    fun windLevelOf(speedKmh: Double): WindLevel {
        val tenthsMs = ((speedKmh.coerceAtLeast(0.0) / 3.6) * 10.0).roundToInt()
        return when {
            tenthsMs <= 2 -> WindLevel(0, "0级", "无风", WindSeverity.CALM, null)
            tenthsMs <= 15 -> WindLevel(1, "1级", "软风", WindSeverity.CALM, null)
            tenthsMs <= 33 -> WindLevel(2, "2级", "轻风", WindSeverity.CALM, null)
            tenthsMs <= 54 -> WindLevel(3, "3级", "微风", WindSeverity.CALM, null)
            tenthsMs <= 79 -> WindLevel(4, "4级", "和风", WindSeverity.CALM, null)
            tenthsMs <= 107 -> WindLevel(5, "5级", "清风", WindSeverity.MILD, "户外有风，注意防风")
            tenthsMs <= 138 -> WindLevel(6, "6级", "强风", WindSeverity.NOTICE, "6级强风，外出注意防风")
            tenthsMs <= 171 -> WindLevel(7, "7级", "劲风", WindSeverity.WARNING, "7级大风预警，骑行注意安全")
            tenthsMs <= 207 -> WindLevel(8, "8级", "大风", WindSeverity.SEVERE, "8级大风预警，注意高空坠物与骑行安全")
            tenthsMs <= 244 -> WindLevel(9, "9级", "烈风", WindSeverity.SEVERE, "9级烈风预警，注意高空坠物与出行安全")
            tenthsMs <= 284 -> WindLevel(10, "10级", "狂风", WindSeverity.SEVERE, "10级狂风预警，尽量减少外出")
            tenthsMs <= 326 -> WindLevel(11, "11级", "暴风", WindSeverity.SEVERE, "11级暴风预警，注意避险")
            else -> WindLevel(12, "12级及以上", "飓风", WindSeverity.SEVERE, "12级以上飓风预警，避免外出")
        }
    }

    fun assessWind(speedKmh: Double, gustsKmh: Double): WindAssessment = WindAssessment(
        sustained = windLevelOf(speedKmh),
        gust = windLevelOf(gustsKmh),
        speedKmh = speedKmh.coerceAtLeast(0.0),
        gustsKmh = gustsKmh.coerceAtLeast(0.0),
    )

    /** 国标 HJ 633-2012 空气质量六档分级 */
    fun aqiGradeOf(aqi: Int): AqiGrade = when {
        aqi <= 50 -> AqiGrade.GOOD
        aqi <= 100 -> AqiGrade.MODERATE
        aqi <= 150 -> AqiGrade.LIGHT_POLLUTION
        aqi <= 200 -> AqiGrade.MODERATE_POLLUTION
        aqi <= 300 -> AqiGrade.HEAVY_POLLUTION
        else -> AqiGrade.SEVERE_POLLUTION
    }

    /** 浮尘 / 扬沙判定（对齐国标 PM10 污染线 150 µg/m³ 与 GB/T 28591 5级风 >= 8.0 m/s） */
    fun isDusty(air: AirQualityInfo?, windGustsKmh: Double): Boolean {
        if (air == null) return false
        return air.dust >= 100.0 || (air.pm10 >= 150.0 && windLevelOf(windGustsKmh).beaufort >= 5)
    }

    /** 按中国国标 GB/T 21005-2007《紫外线指数预报方法》五级划分 */
    fun uvSummary(uvIndexMax: Double?): Pair<String?, String?> {
        if (uvIndexMax == null) return null to null
        return when {
            uvIndexMax < 3.0 -> "最弱" to "无需特别防晒"
            uvIndexMax < 5.0 -> "弱" to "户外适当防晒"
            uvIndexMax < 7.0 -> "中等" to "建议涂防晒霜或遮阳"
            uvIndexMax < 10.0 -> "强" to "避免午后暴晒，加强防晒"
            else -> "很强" to "极强紫外线，尽量避免直晒"
        }
    }

    /** 综合分析气象快照与今日可见课程 */
    fun analyze(
        snapshot: CampusWeatherSnapshot,
        todayCourses: List<CourseBlock>,
        periodTimes: List<PeriodTime>,
        nowMillis: Long,
        today: LocalDate = Instant.ofEpochMilli(nowMillis).atZone(WeatherParser.SHANGHAI_ZONE).toLocalDate(),
        zoneId: ZoneId = WeatherParser.SHANGHAI_ZONE,
    ): WeatherAdvice {
        val current = snapshot.current
        val presentation = weatherPresentation(current.code, current.isDay)
        val wind = assessWind(current.windSpeedKmh, current.windGustsKmh)
        val aqiGrade = snapshot.airQuality?.let { aqiGradeOf(it.displayAqi) }
        val dusty = isDusty(snapshot.airQuality, current.windGustsKmh)
        val dustAdvice = if (dusty) "有扬沙/浮尘，外出建议佩戴防风防尘口罩" else null

        val todayDaily = snapshot.daily.firstOrNull { it.dateIso == today.toString() }
            ?: snapshot.daily.firstOrNull()
        val tempSpread = todayDaily?.let { (it.tempMax - it.tempMin).coerceAtLeast(0) }
        val uvMax = todayDaily?.uvIndexMax
        val (uvLevelText, uvTip) = uvSummary(uvMax)

        val segments = mergeAttendanceSegments(todayCourses, periodTimes, today, zoneId)
        val commuteRain = findEarliestCommuteRain(snapshot, segments, nowMillis)
        val eveningCooling = findEveningCooling(snapshot, segments, nowMillis)
        val hourlyMarkers = buildHourlyMarkers(snapshot.hourly, segments, today, zoneId)

        val clothing = buildClothingAdvice(
            apparentTemp = current.apparentTemp,
            tempSpread = tempSpread,
            windGustsKmh = current.windGustsKmh,
            uvIndexMax = uvMax ?: 0.0,
            hasEveningCooling = eveningCooling != null,
        )

        val currentlySnowing = isSnowWeatherCode(current.code)
        val currentlyRaining = snapshot.rainMinutes == 0 || isPrecipitationWeatherCode(current.code)
        val soonRainMinutes = snapshot.rainMinutes?.takeIf { it > 0 }

        val homeBanner = arbitrateHomeBanner(
            currentlyRaining = currentlyRaining,
            currentlySnowing = currentlySnowing,
            commuteRain = commuteRain,
            soonRainMinutes = soonRainMinutes,
            dusty = dusty,
            wind = wind,
            eveningCooling = eveningCooling,
            aqiGrade = aqiGrade,
            todayDaily = todayDaily,
        )

        return WeatherAdvice(
            presentation = presentation,
            wind = wind,
            aqiGrade = aqiGrade,
            isDusty = dusty,
            dustAdvice = dustAdvice,
            tempSpread = tempSpread,
            uvLevelText = uvLevelText,
            uvTip = uvTip,
            clothingAdvice = clothing,
            isCurrentlyRaining = currentlyRaining,
            isCurrentlySnowing = currentlySnowing,
            soonRainMinutes = soonRainMinutes,
            commuteRain = commuteRain,
            eveningCooling = eveningCooling,
            hasTodayClasses = segments.isNotEmpty(),
            hourlyMarkers = hourlyMarkers,
            homeBanner = homeBanner,
        )
    }

    internal fun buildClothingAdvice(
        apparentTemp: Int,
        tempSpread: Int?,
        windGustsKmh: Double,
        uvIndexMax: Double,
        hasEveningCooling: Boolean,
    ): String {
        val spread = tempSpread ?: 0
        val (base, extra) = when {
            apparentTemp < 0 ->
                "羽绒服 + 保暖内搭，注意防寒" to
                    if (windLevelOf(windGustsKmh).beaufort >= 5) "风寒明显，戴帽子围巾" else null
            apparentTemp in 0..7 ->
                "棉服或厚外套，内搭毛衣" to
                    if (spread >= 10) "早晚偏冷，注意叠穿" else null
            apparentTemp in 8..14 ->
                "夹克、卫衣或风衣" to
                    if (spread >= 10) "昼夜温差大，备外套" else null
            apparentTemp in 15..21 ->
                "长袖衬衫、针织衫或薄外套" to
                    if (hasEveningCooling) "晚间偏凉" else null
            apparentTemp in 22..27 ->
                "短袖或轻薄透气长袖" to
                    if (uvIndexMax >= 5.0) "注意防晒" else null
            else ->
                "清凉短袖，注意补水防暑" to
                    if (uvIndexMax >= 7.0) "强紫外线，遮阳防晒" else null
        }
        return if (extra != null) "$base，$extra" else base
    }

    private fun mergeAttendanceSegments(
        courses: List<CourseBlock>,
        periodTimes: List<PeriodTime>,
        today: LocalDate,
        zoneId: ZoneId,
    ): List<ClassSegment> {
        if (courses.isEmpty() || periodTimes.isEmpty()) return emptyList()
        val byPeriod = periodTimes.associateBy { it.period }
        val resolved = courses.mapNotNull { c ->
            val stPt = byPeriod[c.startPeriod] ?: periodTimes.getOrNull(c.startPeriod - 1) ?: return@mapNotNull null
            val enPt = byPeriod[c.endPeriod] ?: periodTimes.getOrNull(c.endPeriod - 1) ?: return@mapNotNull null
            val startTime = LocalTime.of(stPt.startHour, stPt.startMinute)
            val endTime = LocalTime.of(enPt.endHour, enPt.endMinute)
            val startMillis = today.atTime(startTime).atZone(zoneId).toInstant().toEpochMilli()
            val endMillis = today.atTime(endTime).atZone(zoneId).toInstant().toEpochMilli()
            if (endMillis <= startMillis) return@mapNotNull null
            ResolvedCourse(
                startPeriod = c.startPeriod,
                endPeriod = c.endPeriod,
                startMillis = startMillis,
                endMillis = endMillis,
                startTime = startTime,
                endTime = endTime,
            )
        }.sortedWith(compareBy<ResolvedCourse> { it.startMillis }.thenBy { it.endMillis })

        if (resolved.isEmpty()) return emptyList()

        val merged = mutableListOf<ClassSegment>()
        var cur = ClassSegment(
            firstStartPeriod = resolved[0].startPeriod,
            firstEndPeriod = resolved[0].endPeriod,
            lastStartPeriod = resolved[0].startPeriod,
            lastEndPeriod = resolved[0].endPeriod,
            startMillis = resolved[0].startMillis,
            endMillis = resolved[0].endMillis,
            startTime = resolved[0].startTime,
            endTime = resolved[0].endTime,
        )
        for (i in 1 until resolved.size) {
            val next = resolved[i]
            val gapMs = next.startMillis - cur.endMillis
            val adjacentPeriods = next.startPeriod <= cur.lastEndPeriod + 1
            if (gapMs <= MERGE_GAP_MS && (adjacentPeriods || gapMs <= 0L)) {
                cur = if (next.endMillis >= cur.endMillis) {
                    cur.copy(
                        lastStartPeriod = next.startPeriod,
                        lastEndPeriod = next.endPeriod,
                        endMillis = next.endMillis,
                        endTime = next.endTime,
                    )
                } else {
                    cur
                }
            } else {
                merged += cur
                cur = ClassSegment(
                    firstStartPeriod = next.startPeriod,
                    firstEndPeriod = next.endPeriod,
                    lastStartPeriod = next.startPeriod,
                    lastEndPeriod = next.endPeriod,
                    startMillis = next.startMillis,
                    endMillis = next.endMillis,
                    startTime = next.startTime,
                    endTime = next.endTime,
                )
            }
        }
        merged += cur
        return merged
    }

    private fun findEarliestCommuteRain(
        snapshot: CampusWeatherSnapshot,
        segments: List<ClassSegment>,
        nowMillis: Long,
    ): CommuteRainAdvice? {
        if (segments.isEmpty()) return null

        data class CandidateWindow(
            val kind: CommuteEventKind,
            val startPeriod: Int,
            val endPeriod: Int,
            val eventMillis: Long,
            val eventTime: LocalTime,
            val windowStart: Long,
            val windowEnd: Long,
        )

        val candidates = mutableListOf<CandidateWindow>()
        for (seg in segments) {
            if (seg.endMillis <= nowMillis) continue
            if (seg.startMillis > nowMillis) {
                candidates += CandidateWindow(
                    kind = CommuteEventKind.BEFORE_CLASS,
                    startPeriod = seg.firstStartPeriod,
                    endPeriod = seg.firstEndPeriod,
                    eventMillis = seg.startMillis,
                    eventTime = seg.startTime,
                    windowStart = seg.startMillis - COMMUTE_WINDOW_MS,
                    windowEnd = seg.startMillis,
                )
            }
            candidates += CandidateWindow(
                kind = CommuteEventKind.AFTER_CLASS,
                startPeriod = seg.lastStartPeriod,
                endPeriod = seg.lastEndPeriod,
                eventMillis = seg.endMillis,
                eventTime = seg.endTime,
                windowStart = seg.endMillis,
                windowEnd = seg.endMillis + COMMUTE_WINDOW_MS,
            )
        }
        candidates.sortBy { it.eventMillis }

        val minutelyBase = if (snapshot.fetchedAt > 0L) snapshot.fetchedAt else nowMillis
        val rainAt = snapshot.rainMinutes?.let { minutelyBase + it * 60_000L }

        for (c in candidates) {
            val withinTwoHours = c.windowStart <= nowMillis + TWO_HOURS_MS
            val minutelyHit = withinTwoHours && snapshot.rainMinutes != null && rainAt != null && (
                (snapshot.rainMinutes == 0 && c.windowStart <= nowMillis + HOUR_MS) ||
                    rainAt in (c.windowStart - 15 * 60_000L)..c.windowEnd
                )

            val overlappingHours = snapshot.hourly.filter { h ->
                h.epochMillis <= c.windowEnd && (h.epochMillis + HOUR_MS) > c.windowStart
            }
            val hitHours = overlappingHours.filter { h ->
                h.precipMm >= 0.1 || h.precipProb >= 45 || isPrecipitationWeatherCode(h.code)
            }

            if (!minutelyHit && hitHours.isEmpty()) continue

            val definite = minutelyHit || hitHours.any { h ->
                h.precipMm >= 0.1 || isPrecipitationWeatherCode(h.code)
            }
            val isSnow = hitHours.any { isSnowWeatherCode(it.code) } &&
                hitHours.none { it.code in 51..67 || it.code in 80..82 || it.code in 95..99 }

            val timeText = c.eventTime.format(TIME_FMT)
            val periodLabel = formatPeriodRange(c.startPeriod, c.endPeriod)
            val precipWord = when {
                isSnow && definite -> "有雪"
                isSnow -> "可能降雪"
                definite -> "有雨"
                else -> "可能降雨"
            }

            val detailText = when (c.kind) {
                CommuteEventKind.AFTER_CLASS ->
                    "${periodLabel}下课(${timeText})${precipWord}，出门记得带伞"
                CommuteEventKind.BEFORE_CLASS ->
                    "${periodLabel}上课前(${timeText})${precipWord}，提前带伞"
            }
            val homeShortText = when (c.kind) {
                CommuteEventKind.AFTER_CLASS ->
                    "第${c.endPeriod}节下课${if (isSnow) "有雪" else "有雨"}带伞"
                CommuteEventKind.BEFORE_CLASS ->
                    "第${c.startPeriod}节上课前带伞"
            }

            return CommuteRainAdvice(
                kind = c.kind,
                startPeriod = c.startPeriod,
                endPeriod = c.endPeriod,
                eventTimeText = timeText,
                definite = definite,
                isSnow = isSnow,
                detailText = detailText,
                homeShortText = homeShortText,
            )
        }
        return null
    }

    private fun findEveningCooling(
        snapshot: CampusWeatherSnapshot,
        segments: List<ClassSegment>,
        nowMillis: Long,
    ): EveningCoolingAdvice? {
        val lastSeg = segments.lastOrNull() ?: return null
        if (lastSeg.endMillis <= nowMillis) return null
        if (snapshot.hourly.isEmpty()) return null

        val targetHour = snapshot.hourly.firstOrNull { h ->
            h.epochMillis <= lastSeg.endMillis && lastSeg.endMillis < h.epochMillis + HOUR_MS
        } ?: snapshot.hourly.minByOrNull { kotlin.math.abs(it.epochMillis - lastSeg.endMillis) }
            ?.takeIf { kotlin.math.abs(it.epochMillis - lastSeg.endMillis) <= HOUR_MS }
            ?: return null

        val endTemp = targetHour.apparentTemp
        val drop = snapshot.current.temp - endTemp
        if (drop < 6 || endTemp > 14) return null

        val isEvening = lastSeg.endTime.hour >= 18
        val prefix = if (isEvening) "晚课下课" else "放学时"
        val timeText = lastSeg.endTime.format(TIME_FMT)
        return EveningCoolingAdvice(
            endTimeText = timeText,
            endTemp = endTemp,
            tempDrop = drop,
            isEvening = isEvening,
            detailText = "${prefix}(${timeText})降温至 ${endTemp}°C，出门备厚外套",
            homeShortText = if (isEvening) "晚课降温至${endTemp}°备外套" else "放学降温至${endTemp}°备外套",
        )
    }

    private fun buildHourlyMarkers(
        hourly: List<HourlyWeather>,
        segments: List<ClassSegment>,
        today: LocalDate,
        zoneId: ZoneId,
    ): Map<Long, HourlyClassMarker> {
        if (hourly.isEmpty() || segments.isEmpty()) return emptyMap()
        val result = LinkedHashMap<Long, HourlyClassMarker>()
        for (h in hourly) {
            val hDate = Instant.ofEpochMilli(h.epochMillis).atZone(zoneId).toLocalDate()
            if (hDate != today) continue
            val hStart = h.epochMillis
            val hEnd = hStart + HOUR_MS

            val marker = when {
                segments.any { it.endMillis in hStart until hEnd } -> HourlyClassMarker.DISMISSAL
                segments.any { it.startMillis in hStart until hEnd } -> HourlyClassMarker.START
                segments.any { it.startMillis < hEnd && it.endMillis > hStart } -> HourlyClassMarker.IN_CLASS
                else -> null
            }
            if (marker != null) result[h.epochMillis] = marker
        }
        return result
    }

    private fun arbitrateHomeBanner(
        currentlyRaining: Boolean,
        currentlySnowing: Boolean,
        commuteRain: CommuteRainAdvice?,
        soonRainMinutes: Int?,
        dusty: Boolean,
        wind: WindAssessment,
        eveningCooling: EveningCoolingAdvice?,
        aqiGrade: AqiGrade?,
        todayDaily: DailyWeather?,
    ): HomeBannerAdvice {
        if (currentlyRaining) {
            return HomeBannerAdvice(
                kind = HomeBannerKind.CURRENT_RAIN,
                text = if (currentlySnowing) "正在降雪注意防滑" else "正在下雨记得带伞",
                isAlert = true,
            )
        }
        if (commuteRain != null) {
            return HomeBannerAdvice(
                kind = HomeBannerKind.COMMUTE_RAIN,
                text = commuteRain.homeShortText,
                isAlert = true,
            )
        }
        if (soonRainMinutes != null) {
            return HomeBannerAdvice(
                kind = HomeBannerKind.SOON_RAIN,
                text = "约${soonRainMinutes}分钟后有雨",
                isAlert = true,
            )
        }
        if (dusty) {
            return HomeBannerAdvice(
                kind = HomeBannerKind.DUST,
                text = "扬沙浮尘戴口罩",
                isAlert = true,
            )
        }
        if (wind.isStrongWindWarning) {
            val topLevel = if (wind.gustsKmh >= wind.speedKmh) wind.gust else wind.sustained
            return HomeBannerAdvice(
                kind = HomeBannerKind.STRONG_WIND,
                text = "${topLevel.levelText}大风预警",
                isAlert = true,
            )
        }
        if (eveningCooling != null) {
            return HomeBannerAdvice(
                kind = HomeBannerKind.EVENING_COOLING,
                text = eveningCooling.homeShortText,
                isAlert = true,
            )
        }
        if (aqiGrade == AqiGrade.MODERATE_POLLUTION ||
            aqiGrade == AqiGrade.HEAVY_POLLUTION ||
            aqiGrade == AqiGrade.SEVERE_POLLUTION
        ) {
            return HomeBannerAdvice(
                kind = HomeBannerKind.AIR_POLLUTION,
                text = "空气${aqiGrade.label}",
                isAlert = true,
            )
        }

        val parts = buildList {
            if (todayDaily != null) add("${todayDaily.tempMin}°/${todayDaily.tempMax}°")
            if (aqiGrade != null) add("空气${aqiGrade.label}")
        }
        return HomeBannerAdvice(
            kind = HomeBannerKind.NORMAL,
            text = parts.joinToString(" · "),
            isAlert = false,
        )
    }

    private fun formatPeriodRange(start: Int, end: Int): String =
        if (end <= start) "第${start}节" else "第${start}–${end}节"
}
