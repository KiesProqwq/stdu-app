package top.kiespro.stdu.data.food

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import top.kiespro.stdu.data.local.LongshanFoodCache
import top.kiespro.stdu.ui.misc.MiscUiState
import java.nio.file.Files

class LongshanFoodApiTest {

    @Test
    fun defaultWheelScopeIsNotAllMerchants() {
        val state = MiscUiState()
        assertEquals(FoodWheelScope.CANTEEN_F1_F2, state.foodWheelScope)
        assertNotEquals(FoodWheelScope.ALL, state.foodWheelScope)
    }

    @Test
    fun filterRulesDropRestingShopsAndJinChanChanAndRespectScopes() {
        val shops = listOf(
            FoodShop(id = 11783, title = "周大厨快餐（一楼）", isInBusiness = true, isRest = false, categoryIds = listOf(1194, 1197)),
            FoodShop(id = 21717, title = "状元嫏炸鸡捞饭", isInBusiness = false, isRest = true, categoryIds = listOf(1194)),
            FoodShop(id = 16867, title = "HALOU汉堡", isInBusiness = true, isRest = false, categoryIds = listOf(1195, 1190)),
            FoodShop(id = 19999, title = "已休二楼店", isInBusiness = true, isRest = true, categoryIds = listOf(1195)),
            FoodShop(id = 20191, title = "金铲铲小馆", isInBusiness = true, isRest = false, categoryIds = listOf(1192)),
            FoodShop(id = 17399, title = "0090汉堡工厂", isInBusiness = true, isRest = false, categoryIds = listOf(1190, 1193)),
            FoodShop(id = 22178, title = "快递代取", isInBusiness = false, isRest = true, categoryIds = listOf(1197)),
        )

        val defaultPool = LongshanFoodRules.filterEligibleShops(shops, FoodWheelScope.CANTEEN_F1_F2)
        assertEquals(listOf(11783, 16867), defaultPool.map { it.id })

        val floor1Pool = LongshanFoodRules.filterEligibleShops(shops, FoodWheelScope.FLOOR_1)
        assertEquals(listOf(11783), floor1Pool.map { it.id })

        val floor2Pool = LongshanFoodRules.filterEligibleShops(shops, FoodWheelScope.FLOOR_2)
        assertEquals(listOf(16867), floor2Pool.map { it.id })

        val allPool = LongshanFoodRules.filterEligibleShops(shops, FoodWheelScope.ALL)
        assertEquals(listOf(11783, 16867, 17399), allPool.map { it.id })
        assertTrue(allPool.none { it.id == 20191 })

        val excludedPool = LongshanFoodRules.filterEligibleShops(shops, FoodWheelScope.CANTEEN_F1_F2, excludedIds = setOf(11783))
        assertEquals(listOf(16867), excludedPool.map { it.id })
    }

    @Test
    fun mockServerFetchesWithBrowserUaAndMergesPages() = runBlocking {
        val server = MockWebServer()
        val page1 = """
            {
              "message": {
                "errno": 0,
                "message": {
                  "stores": {
                    "total": 3,
                    "pagetotal": 2,
                    "stores": [
                      {
                        "id": "11783",
                        "title": "周大厨快餐（一楼）",
                        "address": "石家庄铁道大学龙山校区 食堂一楼",
                        "score": "4.5",
                        "sailed": "24000+",
                        "send_price": "8.0",
                        "delivery_price": "0",
                        "business_hours_cn": "11:30~13:00,16:30~18:00",
                        "is_in_business": "1",
                        "is_rest": "0",
                        "cate_parentid1": "1194",
                        "cate_parentid2": "1197"
                      },
                      {
                        "id": 20191,
                        "title": "金铲铲小馆",
                        "is_in_business": 1,
                        "is_rest": 0,
                        "cate_parentid1": 1192,
                        "cate_parentid2": 1192
                      }
                    ]
                  }
                }
              }
            }
        """.trimIndent()
        val page2 = """
            {
              "message": {
                "errno": 0,
                "message": {
                  "stores": {
                    "total": 3,
                    "pagetotal": 2,
                    "stores": [
                      {
                        "id": "16867",
                        "title": "HALOU汉堡",
                        "is_in_business": 1,
                        "is_rest": 0,
                        "cate_parentid1": "1195",
                        "cate_parentid2": "1190"
                      }
                    ]
                  }
                }
              }
            }
        """.trimIndent()
        server.enqueue(MockResponse().setBody(page1))
        server.enqueue(MockResponse().setBody(page2))
        server.start()
        try {
            val api = LongshanFoodApi(baseUrl = server.url("/app/wxapp.php").toString())
            val shops = api.fetchAllShops()
            assertEquals(3, shops.size)
            assertEquals(listOf(11783, 20191, 16867), shops.map { it.id })
            assertTrue(shops[0].isFloor1)
            assertTrue(shops[2].isFloor2)

            val req1 = server.takeRequest()
            assertTrue(req1.getHeader("User-Agent").orEmpty().contains("Chrome/"))
            assertEquals("wxapp", req1.requestUrl?.queryParameter("from"))
            assertEquals("0", req1.requestUrl?.queryParameter("cid"))
            assertEquals("1", req1.requestUrl?.queryParameter("page"))

            val req2 = server.takeRequest()
            assertEquals("2", req2.requestUrl?.queryParameter("page"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun wheelTargetAngleAlwaysLandsOnExactTargetSlice() {
        for (n in listOf(1, 2, 7, 13, 16, 29, 41)) {
            for (target in 0 until n) {
                val cwDeg = FoodWheelMath.computeSpinTargetDegrees(
                    currentRotation = 37.5f,
                    targetIndex = target,
                    sliceCount = n,
                    extraTurns = 7,
                    clockwise = true,
                    innerFraction = 0.5f,
                )
                assertTrue(cwDeg > 37.5f + 7 * 360f - 0.1f)
                assertEquals("cw n=$n target=$target", target, FoodWheelMath.sliceIndexAtRotation(cwDeg, n))

                val ccwDeg = FoodWheelMath.computeSpinTargetDegrees(
                    currentRotation = -125f,
                    targetIndex = target,
                    sliceCount = n,
                    extraTurns = 6,
                    clockwise = false,
                    innerFraction = 0.25f,
                )
                assertTrue(ccwDeg < -125f - 6 * 360f + 0.1f)
                assertEquals("ccw n=$n target=$target", target, FoodWheelMath.sliceIndexAtRotation(ccwDeg, n))
            }
        }
    }

    @Test
    fun cacheRoundTripPersistsAndRestoresFallbackShops() {
        val dir = Files.createTempDirectory("food_cache_test").toFile()
        try {
            val cache = LongshanFoodCache(dir)
            assertNull(cache.load())
            val payload = CachedLongshanFood(
                fetchedAt = 1797153600000L,
                shops = listOf(
                    FoodShop(id = 11783, title = "周大厨快餐（一楼）", score = "4.5", categoryIds = listOf(1194)),
                    FoodShop(id = 16867, title = "HALOU汉堡", score = "4.9", categoryIds = listOf(1195)),
                ),
            )
            cache.save(payload)
            val restored = cache.load()
            assertEquals(payload, restored)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun sliceLabelStripsFloorSuffixAndTruncatesCleanly() {
        assertEquals("周大厨快餐", FoodWheelMath.formatSliceLabel("周大厨快餐（一楼）", 12))
        assertTrue(FoodWheelMath.formatSliceLabel("一碗捞面 刀削面 板面 拌面（新店开业！！！）", 28).length <= 6)
    }
}
