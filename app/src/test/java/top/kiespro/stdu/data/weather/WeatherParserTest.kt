package top.kiespro.stdu.data.weather

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import top.kiespro.stdu.data.model.CAMPUS_BENBU
import top.kiespro.stdu.data.model.CAMPUS_LONGSHAN
import java.time.LocalDateTime

class WeatherParserTest {

    @Test
    fun parseFullForecastAndMinutelyRain() {
        val sampleJson = """
            {
              "latitude": 37.88,
              "longitude": 114.37,
              "current": {
                "temperature_2m": 21.6,
                "apparent_temperature": 19.4,
                "relative_humidity_2m": 48,
                "weather_code": 2,
                "wind_speed_10m": 18.5,
                "wind_gusts_10m": 31.2,
                "is_day": 1
              },
              "minutely_15": {
                "time": ["2026-04-10T14:00","2026-04-10T14:15","2026-04-10T14:30","2026-04-10T14:45"],
                "precipitation": [0.0, 0.04, 0.05, 0.32]
              },
              "hourly": {
                "time": ["2026-04-10T14:00", "2026-04-10T15:00"],
                "temperature_2m": [21.6, 19.2],
                "apparent_temperature": [19.4, 17.6],
                "precipitation_probability": [20, 65],
                "precipitation": [0.0, 1.4],
                "weather_code": [2, 61],
                "wind_speed_10m": [18.5, 22.0]
              },
              "daily": {
                "time": ["2026-04-10", "2026-04-11"],
                "weather_code": [61, 0],
                "temperature_2m_max": [24.4, 26.5],
                "temperature_2m_min": [10.6, 12.2],
                "precipitation_probability_max": [70, 5],
                "wind_speed_10m_max": [28.3, 15.1],
                "uv_index_max": [6.8, 7.5]
              }
            }
        """.trimIndent()

        val fetchedAt = 1_775_800_800_000L
        val snap = WeatherParser.parseForecast(CAMPUS_LONGSHAN, sampleJson, fetchedAt)
        assertNotNull(snap)
        snap!!

        assertEquals(CAMPUS_LONGSHAN, snap.campusId)
        assertEquals(fetchedAt, snap.fetchedAt)
        assertEquals(2, snap.current.code)
        assertEquals(22, snap.current.temp)
        assertEquals(19, snap.current.apparentTemp)
        assertEquals(48, snap.current.humidity)
        assertEquals(18.5, snap.current.windSpeedKmh, 0.001)
        assertEquals(31.2, snap.current.windGustsKmh, 0.001)
        assertTrue(snap.current.isDay)
        // index 3 => 3 * 15 = 45 分钟后（前 3 项 <= 0.05 忽略）
        assertEquals(45, snap.rainMinutes)

        assertEquals(2, snap.hourly.size)
        val expectedEpoch = LocalDateTime.parse("2026-04-10T14:00")
            .atZone(WeatherParser.SHANGHAI_ZONE)
            .toInstant()
            .toEpochMilli()
        assertEquals(expectedEpoch, snap.hourly[0].epochMillis)
        assertEquals(22, snap.hourly[0].temp)
        assertEquals(65, snap.hourly[1].precipProb)
        assertEquals(1.4, snap.hourly[1].precipMm, 0.001)
        assertEquals(61, snap.hourly[1].code)

        assertEquals(2, snap.daily.size)
        assertEquals("2026-04-10", snap.daily[0].dateIso)
        assertEquals(11, snap.daily[0].tempMin)
        assertEquals(24, snap.daily[0].tempMax)
        assertEquals(70, snap.daily[0].precipProbMax)
        assertEquals(6.8, snap.daily[0].uvIndexMax, 0.001)
    }

    @Test
    fun parseNegativeTemperaturesRoundingAndNightFlag() {
        val sampleJson = """
            {
              "current": {
                "temperature_2m": -2.6,
                "apparent_temperature": -5.4,
                "relative_humidity_2m": 35,
                "weather_code": 0,
                "wind_speed_10m": 8.0,
                "is_day": 0
              },
              "minutely_15": {
                "precipitation": [0.2, 0.0]
              },
              "hourly": {
                "time": ["2026-01-15T22:00", "2026-01-15T23:00"],
                "temperature_2m": [-0.3, -1.6],
                "apparent_temperature": [-3.6, -4.4]
              },
              "daily": {
                "time": ["2026-01-15"],
                "temperature_2m_max": [-0.4],
                "temperature_2m_min": [-9.6]
              }
            }
        """.trimIndent()

        val snap = WeatherParser.parseForecast(CAMPUS_BENBU, sampleJson, 1000L)
        assertNotNull(snap)
        snap!!

        assertEquals(-3, snap.current.temp)
        assertEquals(-5, snap.current.apparentTemp)
        assertEquals(8.0, snap.current.windGustsKmh, 0.001) // 缺失阵风时回退持续风速
        assertFalse(snap.current.isDay)
        assertEquals(0, snap.rainMinutes) // 第 0 项即 > 0.05 => 正在下雨

        assertEquals(0, snap.hourly[0].temp)
        assertEquals(-2, snap.hourly[1].temp)
        assertEquals(-4, snap.hourly[0].apparentTemp)
        assertEquals(-4, snap.hourly[1].apparentTemp)

        assertEquals(-10, snap.daily[0].tempMin)
        assertEquals(0, snap.daily[0].tempMax)
    }

    @Test
    fun parseForecastToleratesMissingFieldsAndEmptyArrays() {
        val minimalJson = """
            {
              "current": {
                "temperature_2m": 15.2
              },
              "minutely_15": {
                "precipitation": [0, 0, 0, 0, 0, 0, 0, 0, 5.0]
              },
              "hourly": {
                "time": ["2026-04-10T10:00", "bad-time", "2026-04-10T11:00"],
                "temperature_2m": [15.2, 16.0, null]
              },
              "daily": {
                "time": []
              }
            }
        """.trimIndent()

        val snap = WeatherParser.parseForecast(CAMPUS_BENBU, minimalJson, 2000L)
        assertNotNull(snap)
        snap!!

        assertEquals(15, snap.current.temp)
        assertEquals(15, snap.current.apparentTemp)
        assertEquals(3, snap.current.code)
        // 超出前 8 项（未来 2 小时）的降水不计入 rainMinutes
        assertNull(snap.rainMinutes)
        // 无效时间与 null 温度项自动跳过，仅保留有效项
        assertEquals(1, snap.hourly.size)
        assertEquals("2026-04-10T10:00", snap.hourly[0].timeIso)
        assertTrue(snap.daily.isEmpty())

        assertNull(WeatherParser.parseForecast(CAMPUS_BENBU, """{"current":{}}""", 2000L))
        assertNull(WeatherParser.parseForecast(CAMPUS_BENBU, "{broken", 2000L))
    }

    @Test
    fun parseAirQualityValidAndMalformedPayloads() {
        val valid = """
            {
              "current": {
                "pm2_5": 44.2,
                "pm10": 47.0,
                "dust": 18.0,
                "ozone": 24.0,
                "nitrogen_dioxide": 51.7,
                "sulphur_dioxide": 22.0,
                "carbon_monoxide": 1738.0
              }
            }
        """.trimIndent()
        val air = WeatherParser.parseAirQuality(valid)
        assertNotNull(air)
        // 国标 HJ 633-2012：PM2.5=44.2 => ceil(50 + 50/40*(44.2-35)) = 62（主导污染物）
        assertEquals(62, air!!.displayAqi)
        assertEquals(62, air.cnAqi)
        assertEquals(44.2, air.pm25, 0.001)
        assertEquals(47.0, air.pm10, 0.001)
        assertEquals(18.0, air.dust, 0.001)
        assertEquals(1738.0, air.carbonMonoxide!!, 0.001)

        // 仅含部分污染物时仍按国标正常计算
        val partial = """{"current": {"pm2_5": 35.0, "pm10": null, "dust": null}}"""
        val partialAir = WeatherParser.parseAirQuality(partial)
        assertNotNull(partialAir)
        assertEquals(50, partialAir!!.displayAqi)
        assertEquals(0.0, partialAir.dust, 0.001)

        // 旧缓存兼容：未存 cnAqi（默认 -1）时自动用已缓存 pm25/pm10 按国标实时补算，不沿用滞后 usAqi
        val legacyCached = AirQualityInfo(usAqi = 277, pm25 = 44.2, pm10 = 47.0, dust = 2.0)
        assertEquals(62, legacyCached.displayAqi)

        assertNull(WeatherParser.parseAirQuality("""{"current": {"pm2_5": null, "pm10": null}}"""))
        assertNull(WeatherParser.parseAirQuality("""{"current": {}}"""))
        assertNull(WeatherParser.parseAirQuality("not-json"))
    }

    @Test
    fun chinaAqiCalculatorMatchesHj633Breakpoints() {
        assertEquals(0, ChinaAqiCalculator.compute(pm25 = 0.0))
        assertEquals(50, ChinaAqiCalculator.compute(pm25 = 35.0))
        assertEquals(100, ChinaAqiCalculator.compute(pm25 = 75.0))
        assertEquals(150, ChinaAqiCalculator.compute(pm25 = 115.0))
        assertEquals(200, ChinaAqiCalculator.compute(pm25 = 150.0))
        assertEquals(300, ChinaAqiCalculator.compute(pm25 = 250.0))
        assertEquals(400, ChinaAqiCalculator.compute(pm25 = 350.0))
        assertEquals(500, ChinaAqiCalculator.compute(pm25 = 500.0))
        assertEquals(500, ChinaAqiCalculator.compute(pm25 = 650.0))

        // PM10=200 => IAQI 125；CO=10000 µg/m³ (10 mg/m³) => IAQI 100；取最大值 125
        assertEquals(
            125,
            ChinaAqiCalculator.compute(
                pm25 = 20.0,
                pm10 = 200.0,
                ozone = 160.0,
                nitrogenDioxide = 100.0,
                sulphurDioxide = 150.0,
                carbonMonoxide = 10_000.0,
            ),
        )
    }
}
