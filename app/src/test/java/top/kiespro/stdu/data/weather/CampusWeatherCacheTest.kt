package top.kiespro.stdu.data.weather

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import top.kiespro.stdu.data.model.CAMPUS_BENBU
import top.kiespro.stdu.data.model.CAMPUS_LONGSHAN
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class CampusWeatherCacheTest {

    private lateinit var server: MockWebServer
    private lateinit var store: InMemoryWeatherStore
    private lateinit var clockMs: AtomicLong

    private class InMemoryWeatherStore : WeatherSnapshotStore {
        val data = ConcurrentHashMap<String, String>()
        override fun read(campusId: String): String? = data[campusId]
        override fun write(campusId: String, rawJson: String) {
            data[campusId] = rawJson
        }
    }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        store = InMemoryWeatherStore()
        clockMs = AtomicLong(1_775_800_000_000L)
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun newRepo(): CampusWeatherRepository {
        val client = OkHttpClient()
        return CampusWeatherRepository(
            store = store,
            forecastClient = client,
            airClient = client,
            forecastBaseUrl = server.url("/v1/forecast").toString(),
            airBaseUrl = server.url("/v1/air-quality").toString(),
            clock = { clockMs.get() },
        )
    }

    private fun forecastBody(temp: Double, code: Int = 0): String = """
        {
          "current": {
            "temperature_2m": $temp,
            "apparent_temperature": ${temp - 1.0},
            "relative_humidity_2m": 40,
            "weather_code": $code,
            "wind_speed_10m": 12.0,
            "wind_gusts_10m": 18.0,
            "is_day": 1
          },
          "minutely_15": { "precipitation": [0, 0, 0, 0, 0, 0, 0, 0] },
          "hourly": {
            "time": ["2026-04-10T14:00"],
            "temperature_2m": [$temp],
            "apparent_temperature": [${temp - 1.0}],
            "precipitation_probability": [10],
            "precipitation": [0.0],
            "weather_code": [$code],
            "wind_speed_10m": [12.0]
          },
          "daily": {
            "time": ["2026-04-10"],
            "weather_code": [$code],
            "temperature_2m_max": [${temp + 4.0}],
            "temperature_2m_min": [${temp - 6.0}],
            "precipitation_probability_max": [10],
            "wind_speed_10m_max": [18.0],
            "uv_index_max": [5.0]
          }
        }
    """.trimIndent()

    private fun airBody(pm25: Double): String = """
        {
          "current": {
            "pm2_5": $pm25,
            "pm10": $pm25,
            "dust": 10.0,
            "ozone": 20.0,
            "nitrogen_dioxide": 25.0,
            "sulphur_dioxide": 10.0,
            "carbon_monoxide": 500.0
          }
        }
    """.trimIndent()

    @Test
    fun benbuAndLongshanCachesStayIsolatedAndSendCampusCoordinates() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = request.requestUrl!!
                val lat = url.queryParameter("latitude")
                return when (url.encodedPath) {
                    "/v1/forecast" -> {
                        val temp = if (lat == "38.0780") 25.0 else 19.0
                        MockResponse().setBody(forecastBody(temp))
                    }
                    "/v1/air-quality" -> {
                        // 本部 PM2.5=75 => 国标 AQI 100；龙山 PM2.5=35 => 国标 AQI 50
                        val pm25 = if (lat == "38.0780") 75.0 else 35.0
                        MockResponse().setBody(airBody(pm25))
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        val repo = newRepo()
        val benbu = repo.getOrRefresh(CAMPUS_BENBU)
        val longshan = repo.getOrRefresh(CAMPUS_LONGSHAN)

        assertNotNull(benbu)
        assertNotNull(longshan)
        assertEquals(25, benbu!!.current.temp)
        assertEquals(100, benbu.airQuality!!.displayAqi)
        assertEquals(19, longshan!!.current.temp)
        assertEquals(50, longshan.airQuality!!.displayAqi)

        // 重建仓库实例（清空内存缓存），验证持久化按校区隔离互不串写
        val reloaded = newRepo()
        assertEquals(25, reloaded.cached(CAMPUS_BENBU)!!.current.temp)
        assertEquals(19, reloaded.cached(CAMPUS_LONGSHAN)!!.current.temp)
    }

    @Test
    fun dualTtlReusesAqiAtSixteenMinutesAndRefreshesAqiAfterThirtyMinutes() = runBlocking {
        val forecastHits = AtomicInteger(0)
        val airHits = AtomicInteger(0)

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                when (request.requestUrl!!.encodedPath) {
                    "/v1/forecast" -> {
                        val n = forecastHits.incrementAndGet()
                        MockResponse().setBody(forecastBody(20.0 + n))
                    }
                    "/v1/air-quality" -> {
                        val n = airHits.incrementAndGet()
                        // 第 1 次 PM2.5=35 => AQI 50；第 2 次 PM2.5=75 => AQI 100
                        MockResponse().setBody(airBody(if (n == 1) 35.0 else 75.0))
                    }
                    else -> MockResponse().setResponseCode(404)
                }
        }

        val repo = newRepo()

        // T = 0：主天气与 AQI 均拉取 1 次
        val t0 = repo.getOrRefresh(CAMPUS_LONGSHAN)!!
        assertEquals(21, t0.current.temp)
        assertEquals(50, t0.airQuality!!.displayAqi)
        assertEquals(1, forecastHits.get())
        assertEquals(1, airHits.get())

        // T = 10 min：双缓存均新鲜，0 次新请求
        clockMs.addAndGet(10 * 60_000L)
        assertTrue(repo.isFresh(CAMPUS_LONGSHAN))
        val t10 = repo.getOrRefresh(CAMPUS_LONGSHAN)!!
        assertEquals(21, t10.current.temp)
        assertEquals(1, forecastHits.get())
        assertEquals(1, airHits.get())

        // T = 16 min：主天气过期刷新，但 AQI 未满 30 分钟直接复用旧值
        clockMs.addAndGet(6 * 60_000L)
        assertFalse(repo.isFresh(CAMPUS_LONGSHAN))
        val t16 = repo.getOrRefresh(CAMPUS_LONGSHAN)!!
        assertEquals(22, t16.current.temp)
        assertEquals(50, t16.airQuality!!.displayAqi)
        assertEquals(t0.airFetchedAt, t16.airFetchedAt)
        assertEquals(2, forecastHits.get())
        assertEquals(1, airHits.get())

        // T = 32 min：主天气与 AQI 均过期，二者一起刷新
        clockMs.addAndGet(16 * 60_000L)
        val t32 = repo.getOrRefresh(CAMPUS_LONGSHAN)!!
        assertEquals(23, t32.current.temp)
        assertEquals(100, t32.airQuality!!.displayAqi)
        assertEquals(3, forecastHits.get())
        assertEquals(2, airHits.get())
    }

    @Test
    fun airQualityFailureDoesNotBlockMainWeatherAndRespectsForceDebounce() = runBlocking {
        val forecastHits = AtomicInteger(0)
        val failAir = AtomicBoolean(true)

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                when (request.requestUrl!!.encodedPath) {
                    "/v1/forecast" -> {
                        val n = forecastHits.incrementAndGet()
                        MockResponse().setBody(forecastBody(18.0 + n))
                    }
                    "/v1/air-quality" -> {
                        if (failAir.get()) MockResponse().setResponseCode(503)
                        else MockResponse().setBody(airBody(44.2))
                    }
                    else -> MockResponse().setResponseCode(404)
                }
        }

        val repo = newRepo()

        // 首次 AQI 失败：主天气正常返回，airQuality 为 null
        val first = repo.getOrRefresh(CAMPUS_BENBU)
        assertNotNull(first)
        assertEquals(19, first!!.current.temp)
        assertNull(first.airQuality)
        assertEquals(1, forecastHits.get())

        // 5 秒内 force 刷新命中 10 秒防抖，不重打网络
        clockMs.addAndGet(5_000L)
        val debounced = repo.getOrRefresh(CAMPUS_BENBU, force = true)
        assertEquals(19, debounced!!.current.temp)
        assertEquals(1, forecastHits.get())

        // 超过 10 秒后 force 刷新绕过 15 分钟 TTL，AQI 恢复正常（PM2.5=44.2 => 国标 62）
        failAir.set(false)
        clockMs.addAndGet(6_000L)
        val forced = repo.getOrRefresh(CAMPUS_BENBU, force = true)
        assertEquals(20, forced!!.current.temp)
        assertEquals(62, forced.airQuality!!.displayAqi)
        assertEquals(2, forecastHits.get())

        // 后续 AQI 再次故障且尚在 30 分钟内：保留上次有效 AQI
        failAir.set(true)
        clockMs.addAndGet(16 * 60_000L)
        val degraded = repo.getOrRefresh(CAMPUS_BENBU, force = true)
        assertEquals(21, degraded!!.current.temp)
        assertEquals(62, degraded.airQuality!!.displayAqi)
    }

    @Test
    fun forecastFailureFallsBackToCachedSnapshotAndConcurrentCallsDeduplicate() = runBlocking {
        val forecastHits = AtomicInteger(0)
        val failForecast = AtomicBoolean(false)

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                when (request.requestUrl!!.encodedPath) {
                    "/v1/forecast" -> {
                        if (failForecast.get()) {
                            MockResponse().setResponseCode(500)
                        } else {
                            forecastHits.incrementAndGet()
                            MockResponse().setBody(forecastBody(24.0))
                        }
                    }
                    "/v1/air-quality" -> MockResponse().setBody(airBody(35.0))
                    else -> MockResponse().setResponseCode(404)
                }
        }

        val repo = newRepo()

        // 同校区并发 4 次拉取合并为 1 次主预报请求
        val concurrent = (1..4).map { async { repo.getOrRefresh(CAMPUS_LONGSHAN) } }.awaitAll()
        assertTrue(concurrent.all { it?.current?.temp == 24 })
        assertEquals(1, forecastHits.get())

        // 过期后主接口失败 -> 返回旧缓存并标记 offlineFallback = true
        failForecast.set(true)
        clockMs.addAndGet(20 * 60_000L)
        val outcome = repo.fetchWithStatus(CAMPUS_LONGSHAN)
        assertTrue(outcome.offlineFallback)
        assertNotNull(outcome.snapshot)
        assertEquals(24, outcome.snapshot!!.current.temp)
    }
}
