package top.kiespro.stdu.data.weather

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import top.kiespro.stdu.R
import top.kiespro.stdu.data.model.CAMPUS_LONGSHAN
import top.kiespro.stdu.data.model.CourseBlock
import top.kiespro.stdu.data.model.CustomCourse
import top.kiespro.stdu.data.model.longshanPeriodTimes
import top.kiespro.stdu.widget.WidgetRenderer
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

class WeatherAdviceEngineTest {

    private val testDate: LocalDate = LocalDate.of(2026, 4, 15) // 周三 (dayOfWeek = 3)
    private val termStart: LocalDate = LocalDate.of(2026, 3, 2) // 第 7 周
    private val periods = longshanPeriodTimes()

    private fun epochOf(hour: Int, minute: Int = 0): Long =
        LocalDateTime.of(testDate, LocalTime.of(hour, minute))
            .atZone(WeatherParser.SHANGHAI_ZONE)
            .toInstant()
            .toEpochMilli()

    private fun hourItem(
        hour: Int,
        temp: Int = 20,
        apparent: Int = temp,
        code: Int = 0,
        prob: Int = 0,
        mm: Double = 0.0,
        wind: Double = 10.0,
    ) = HourlyWeather(
        timeIso = "${testDate}T%02d:00".format(hour),
        epochMillis = epochOf(hour, 0),
        temp = temp,
        apparentTemp = apparent,
        code = code,
        precipProb = prob,
        precipMm = mm,
        windSpeedKmh = wind,
    )

    private fun baseSnapshot(
        nowMillis: Long,
        code: Int = 0,
        temp: Int = 22,
        apparentTemp: Int = 21,
        windSpeed: Double = 10.0,
        windGusts: Double = 15.0,
        rainMinutes: Int? = null,
        hourly: List<HourlyWeather> = (8..23).map { hourItem(it, temp = temp, apparent = apparentTemp) },
        daily: List<DailyWeather> = listOf(
            DailyWeather(testDate.toString(), code, tempMin = 11, tempMax = 24, precipProbMax = 10, windMaxKmh = 20.0, uvIndexMax = 5.0),
        ),
        air: AirQualityInfo? = AirQualityInfo(cnAqi = 20, usAqi = 38, pm25 = 10.0, pm10 = 24.0, dust = 8.0),
    ) = CampusWeatherSnapshot(
        campusId = CAMPUS_LONGSHAN,
        fetchedAt = nowMillis,
        current = CurrentWeather(
            code = code,
            temp = temp,
            apparentTemp = apparentTemp,
            humidity = 45,
            windSpeedKmh = windSpeed,
            windGustsKmh = windGusts,
            isDay = true,
        ),
        rainMinutes = rainMinutes,
        hourly = hourly,
        daily = daily,
        airQuality = air,
        airFetchedAt = if (air != null) nowMillis else 0L,
    )

    private fun course(
        name: String,
        startPeriod: Int,
        endPeriod: Int,
        dayOfWeek: Int = testDate.dayOfWeek.value,
        weeks: List<Int> = listOf(7),
    ) = CourseBlock(
        name = name,
        place = "明德楼101",
        teacher = "张老师",
        campus = "龙山校区",
        dayOfWeek = dayOfWeek,
        startPeriod = startPeriod,
        endPeriod = endPeriod,
        weeks = weeks,
        weeksText = "7周",
    )

    @Test
    fun windBoundariesCoverGb28591ZeroThroughTwelve() {
        // GB/T 28591-2012 以 m/s 划分（传入 km/h = m/s * 3.6）
        assertEquals("0级", WeatherAdviceEngine.windLevelOf(0.0).levelText)
        assertEquals("0级", WeatherAdviceEngine.windLevelOf(0.2 * 3.6).levelText)
        assertEquals("1级", WeatherAdviceEngine.windLevelOf(0.3 * 3.6).levelText)
        assertEquals("2级", WeatherAdviceEngine.windLevelOf(1.6 * 3.6).levelText)
        assertEquals("3级", WeatherAdviceEngine.windLevelOf(3.4 * 3.6).levelText)
        assertEquals("4级", WeatherAdviceEngine.windLevelOf(5.5 * 3.6).levelText)
        assertEquals("5级", WeatherAdviceEngine.windLevelOf(8.0 * 3.6).levelText)
        assertEquals("6级", WeatherAdviceEngine.windLevelOf(10.8 * 3.6).levelText)
        assertEquals("7级", WeatherAdviceEngine.windLevelOf(13.9 * 3.6).levelText)
        assertEquals(WindSeverity.WARNING, WeatherAdviceEngine.windLevelOf(17.1 * 3.6).severity)
        assertEquals("8级", WeatherAdviceEngine.windLevelOf(17.2 * 3.6).levelText)
        assertEquals(WindSeverity.SEVERE, WeatherAdviceEngine.windLevelOf(17.2 * 3.6).severity)
        assertEquals("9级", WeatherAdviceEngine.windLevelOf(20.8 * 3.6).levelText)
        assertEquals("10级", WeatherAdviceEngine.windLevelOf(24.5 * 3.6).levelText)
        assertEquals("11级", WeatherAdviceEngine.windLevelOf(28.5 * 3.6).levelText)
        assertEquals("12级及以上", WeatherAdviceEngine.windLevelOf(32.7 * 3.6).levelText)
    }

    @Test
    fun aqiSixTiersUvGb21005AndDustDetection() {
        assertEquals(AqiGrade.GOOD, WeatherAdviceEngine.aqiGradeOf(0))
        assertEquals(AqiGrade.GOOD, WeatherAdviceEngine.aqiGradeOf(50))
        assertEquals(AqiGrade.MODERATE, WeatherAdviceEngine.aqiGradeOf(51))
        assertEquals(AqiGrade.MODERATE, WeatherAdviceEngine.aqiGradeOf(100))
        assertEquals(AqiGrade.LIGHT_POLLUTION, WeatherAdviceEngine.aqiGradeOf(101))
        assertEquals(AqiGrade.LIGHT_POLLUTION, WeatherAdviceEngine.aqiGradeOf(150))
        assertEquals(AqiGrade.MODERATE_POLLUTION, WeatherAdviceEngine.aqiGradeOf(151))
        assertEquals(AqiGrade.MODERATE_POLLUTION, WeatherAdviceEngine.aqiGradeOf(200))
        assertEquals(AqiGrade.HEAVY_POLLUTION, WeatherAdviceEngine.aqiGradeOf(201))
        assertEquals(AqiGrade.HEAVY_POLLUTION, WeatherAdviceEngine.aqiGradeOf(300))
        assertEquals(AqiGrade.SEVERE_POLLUTION, WeatherAdviceEngine.aqiGradeOf(301))

        assertEquals("最弱", WeatherAdviceEngine.uvSummary(2.5).first)
        assertEquals("弱", WeatherAdviceEngine.uvSummary(4.0).first)
        assertEquals("中等", WeatherAdviceEngine.uvSummary(6.0).first)
        assertEquals("强", WeatherAdviceEngine.uvSummary(8.5).first)
        assertEquals("很强", WeatherAdviceEngine.uvSummary(10.5).first)

        assertTrue(WeatherAdviceEngine.isDusty(AirQualityInfo(cnAqi = 120, pm25 = 40.0, pm10 = 90.0, dust = 100.0), windGustsKmh = 10.0))
        assertTrue(WeatherAdviceEngine.isDusty(AirQualityInfo(cnAqi = 140, pm25 = 45.0, pm10 = 150.0, dust = 50.0), windGustsKmh = 8.0 * 3.6))
        assertFalse(WeatherAdviceEngine.isDusty(AirQualityInfo(cnAqi = 140, pm25 = 45.0, pm10 = 150.0, dust = 50.0), windGustsKmh = 7.9 * 3.6))
        assertFalse(WeatherAdviceEngine.isDusty(null, windGustsKmh = 45.0))
    }

    @Test
    fun currentlyRainingTakesHighestPriorityOverAfternoonCommuteRain() {
        val now = epochOf(13, 0)
        val hourly = (8..22).map { h ->
            if (h == 17) hourItem(h, temp = 18, code = 61, prob = 80, mm = 2.5)
            else hourItem(h, temp = 20)
        }
        val snap = baseSnapshot(now, code = 61, temp = 19, rainMinutes = 0, hourly = hourly)
        val classes = listOf(course("高等数学", startPeriod = 7, endPeriod = 8))

        val advice = WeatherAdviceEngine.analyze(snap, classes, periods, now, testDate)
        assertEquals(HomeBannerKind.CURRENT_RAIN, advice.homeBanner.kind)
        assertTrue(advice.homeBanner.isAlert)
        assertNotNull(advice.commuteRain)
    }

    @Test
    fun afternoonDismissalRainMatchesSeventhEighthPeriodAndMergesConsecutiveClasses() {
        // 5-6节 (14:00-15:35) 与 7-8节 (15:50-17:25) 连堂合并为一个出勤段 [14:00, 17:25]
        // 15:00 有雨但处于连堂课室内课间，不误报；17:00 有雨命中 17:25 下课窗口
        val now = epochOf(12, 30)
        val hourly = (8..22).map { h ->
            when (h) {
                15 -> hourItem(h, temp = 19, code = 61, prob = 70, mm = 1.0)
                17 -> hourItem(h, temp = 18, code = 61, prob = 80, mm = 1.6)
                else -> hourItem(h, temp = 20)
            }
        }
        val snap = baseSnapshot(now, code = 2, temp = 20, hourly = hourly)
        val classes = listOf(
            course("大学英语", startPeriod = 5, endPeriod = 6),
            course("数据结构", startPeriod = 7, endPeriod = 8),
        )

        val advice = WeatherAdviceEngine.analyze(snap, classes, periods, now, testDate)
        assertNotNull(advice.commuteRain)
        val rain = advice.commuteRain!!
        assertEquals(CommuteEventKind.AFTER_CLASS, rain.kind)
        assertEquals(7, rain.startPeriod)
        assertEquals(8, rain.endPeriod)
        assertEquals("17:25", rain.eventTimeText)
        assertTrue(rain.detailText.contains("第7–8节下课(17:25)有雨"))
        assertEquals(HomeBannerKind.COMMUTE_RAIN, advice.homeBanner.kind)
        assertEquals("第8节下课有雨带伞", advice.homeBanner.text)

        // 逐时课表锚点校验：14:00 上课、15:00/16:00 有课、17:00 下课
        assertEquals(HourlyClassMarker.START, advice.hourlyMarkers[epochOf(14)])
        assertEquals(HourlyClassMarker.IN_CLASS, advice.hourlyMarkers[epochOf(15)])
        assertEquals(HourlyClassMarker.IN_CLASS, advice.hourlyMarkers[epochOf(16)])
        assertEquals(HourlyClassMarker.DISMISSAL, advice.hourlyMarkers[epochOf(17)])
    }

    @Test
    fun lunchGapDoesNotMergeMorningAndAfternoonSegments() {
        // 3-4节 (10:00-11:35) 与 5-6节 (14:00-15:35) 间隔午休 > 30min，不合并；14:00 上课前有雨应命中
        val now = epochOf(9, 0)
        val hourly = (8..22).map { h ->
            if (h == 14) hourItem(h, temp = 18, code = 2, prob = 55, mm = 0.0)
            else hourItem(h, temp = 20)
        }
        val snap = baseSnapshot(now, code = 1, temp = 20, hourly = hourly)
        val classes = listOf(
            course("线性代数", startPeriod = 3, endPeriod = 4),
            course("物理实验", startPeriod = 5, endPeriod = 6),
        )

        val advice = WeatherAdviceEngine.analyze(snap, classes, periods, now, testDate)
        val commuteRain = advice.commuteRain
        assertNotNull(commuteRain)
        assertEquals(CommuteEventKind.BEFORE_CLASS, commuteRain!!.kind)
        assertEquals("14:00", commuteRain.eventTimeText)
        assertTrue(commuteRain.detailText.contains("第5–6节上课前(14:00)可能降雨"))
    }

    @Test
    fun eveningCoolingTriggersWhenDropAtLeastSixAndEndTempAtMostFourteen() {
        val now = epochOf(15, 0)
        val hourly = (8..23).map { h ->
            val app = if (h >= 21) 11 else 20
            hourItem(h, temp = app + 1, apparent = app)
        }
        val snap = baseSnapshot(now, code = 0, temp = 20, apparentTemp = 19, hourly = hourly)
        val classes = listOf(course("形势与政策", startPeriod = 9, endPeriod = 11)) // 19:00-21:25

        val advice = WeatherAdviceEngine.analyze(snap, classes, periods, now, testDate)
        assertNull(advice.commuteRain)
        val cooling = advice.eveningCooling
        assertNotNull(cooling)
        assertEquals("21:25", cooling!!.endTimeText)
        assertEquals(11, cooling.endTemp)
        assertTrue(cooling.detailText.contains("晚课下课(21:25)降温至 11°C"))
        assertEquals(HomeBannerKind.EVENING_COOLING, advice.homeBanner.kind)
        assertTrue(advice.clothingAdvice.contains("晚间偏凉"))
    }

    @Test
    fun clothingTiersAndWidgetIconMappingCoverAllBuckets() {
        assertTrue(WeatherAdviceEngine.buildClothingAdvice(-3, 8, 32.0, 2.0, false).contains("戴帽子围巾"))
        assertTrue(WeatherAdviceEngine.buildClothingAdvice(4, 12, 10.0, 2.0, false).contains("早晚偏冷"))
        assertTrue(WeatherAdviceEngine.buildClothingAdvice(12, 11, 10.0, 3.0, false).contains("昼夜温差大"))
        assertTrue(WeatherAdviceEngine.buildClothingAdvice(18, 6, 10.0, 4.0, true).contains("晚间偏凉"))
        assertTrue(WeatherAdviceEngine.buildClothingAdvice(25, 6, 10.0, 6.5, false).contains("注意防晒"))
        assertTrue(WeatherAdviceEngine.buildClothingAdvice(31, 6, 10.0, 7.5, false).contains("强紫外线"))

        assertEquals(R.drawable.i_weather_sun, WidgetRenderer.weatherIconRes(0))
        assertEquals(R.drawable.i_weather_partly, WidgetRenderer.weatherIconRes(1))
        assertEquals(R.drawable.i_weather_partly, WidgetRenderer.weatherIconRes(2))
        assertEquals(R.drawable.i_weather_cloud, WidgetRenderer.weatherIconRes(3))
        assertEquals(R.drawable.i_weather_fog, WidgetRenderer.weatherIconRes(45))
        assertEquals(R.drawable.i_rain, WidgetRenderer.weatherIconRes(61))
        assertEquals(R.drawable.i_rain, WidgetRenderer.weatherIconRes(80))
        assertEquals(R.drawable.i_weather_snow, WidgetRenderer.weatherIconRes(73))
        assertEquals(R.drawable.i_weather_storm, WidgetRenderer.weatherIconRes(95))
    }

    @Test
    fun noClassWeekendShowsNormalSummaryAndFiltersHiddenAndCustomCourses() {
        val now = epochOf(10, 0)
        val snap = baseSnapshot(now, code = 0, temp = 22, apparentTemp = 22)

        // 无课周末：首页显示 最高/最低温 + 空气质量
        val weekendAdvice = WeatherAdviceEngine.analyze(snap, emptyList(), periods, now, testDate)
        assertFalse(weekendAdvice.hasTodayClasses)
        assertEquals(HomeBannerKind.NORMAL, weekendAdvice.homeBanner.kind)
        assertFalse(weekendAdvice.homeBanner.isAlert)
        assertEquals("11°/24° · 空气优", weekendAdvice.homeBanner.text)

        // 校验 todayVisibleCourses：过滤隐藏课、非今日/非本周课，合并手动课程
        val hiddenCourse = course("被隐藏的课", 5, 6)
        val otherWeekCourse = course("下周才上的课", 1, 2, weeks = listOf(8))
        val otherDayCourse = course("周四的课", 1, 2, dayOfWeek = 4)
        val customToday = CustomCourse(
            name = "自习打卡",
            dayOfWeek = testDate.dayOfWeek.value,
            startPeriod = 7,
            endPeriod = 8,
            startWeek = 1,
            endWeek = 16,
        )

        val visible = WeatherAdviceEngine.todayVisibleCourses(
            scheduleCourses = listOf(hiddenCourse, otherWeekCourse, otherDayCourse),
            customCourses = listOf(customToday),
            hiddenCourseKeys = setOf(hiddenCourse.stableKey),
            today = testDate,
            termStart = termStart,
            termWeeks = 16,
        )
        assertEquals(1, visible.size)
        assertEquals("自习打卡", visible[0].name)
        assertTrue(visible[0].isCustom)
    }
}
