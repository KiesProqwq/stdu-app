package top.kiespro.stdu.data

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import top.kiespro.stdu.data.local.CampusCardStore
import top.kiespro.stdu.data.model.CachedCampusCard
import top.kiespro.stdu.data.model.CampusCardInfo
import top.kiespro.stdu.data.model.CampusCardMonthlySpend
import java.io.IOException
import java.nio.file.Files
import java.time.LocalDateTime
import java.time.YearMonth

class StduCardClientTest {

    @Test
    fun qrCodec_byteExactRoundTripAgainstRealSamples() {
        val sample1 = "zj6C6C2E6A24262420222622256A24262420272426202424272F27226A2727202620246A276A53572755265522216A266AAEC9C6D4F8CC6A"
        val sample2 = "zj6C6C2E6A24262420222622256A242624202724262E2725242124266A2727202620246A276A53572755265522216A266AAEC9C6D4F8CC6A"

        val d1 = CampusCardQrCodec.decode(sample1)
        assertNotNull(d1)
        assertEquals("zz8", d1!!.prefix)
        assertEquals("20264043", d1.studentId)
        assertEquals("20261206221914", d1.timestamp)
        assertEquals("116062", d1.cardAccount)
        assertEquals("1", d1.flag1)
        assertEquals("EA1C0C47", d1.cardPhyId)
        assertEquals("0", d1.flag2)
        assertEquals("高新钰", d1.name)

        val d2 = CampusCardQrCodec.decode(sample2)
        assertNotNull(d2)
        assertEquals("20261208132720", d2!!.timestamp)
        assertEquals(d1.cardAccount, d2.cardAccount)
        assertEquals(d1.cardPhyId, d2.cardPhyId)

        val profile = d1.toProfile()
        assertEquals(sample1, CampusCardQrCodec.encode(profile, LocalDateTime.of(2026, 12, 6, 22, 19, 14)))
        assertEquals(sample2, CampusCardQrCodec.encode(profile, LocalDateTime.of(2026, 12, 8, 13, 27, 20)))

        // 时钟偏移校准：输入 13:45:20 且偏移 -1080 秒（-18 分钟）应精确生成 13:27:20
        val shifted = profile.copy(clockOffsetSeconds = -1080L)
        assertEquals(sample2, CampusCardQrCodec.encode(shifted, LocalDateTime.of(2026, 12, 8, 13, 45, 20)))
    }

    @Test
    fun qrCodec_rejectsInvalidInput() {
        assertNull(CampusCardQrCodec.decode(""))
        assertNull(CampusCardQrCodec.decode("https://example.com"))
        assertNull(CampusCardQrCodec.decode("zj123"))
        assertNull(CampusCardQrCodec.decode("zjZZZZZZZZZZZZZZZZ"))
    }

    @Test
    fun parseCardInfo_realPortalPayload() {
        val raw = JSONObject(
            """
            {
              "data": [
                {
                  "totalCount": 15.5,
                  "kh": "20264043",
                  "yw": 15.5
                }
              ],
              "error_code": 0,
              "message": "请求成功!"
            }
            """.trimIndent(),
        )
        val info = StduCardClient.parseCardInfo(raw, "fallback")
        assertEquals("20264043", info.cardNo)
        assertEquals(15.5, info.balance, 0.001)
        assertTrue(info.fetchedAt > 0L)
    }

    @Test
    fun parseMonthlyTrend_fillsMissingMonthsChronologically() {
        val raw = JSONObject(
            """
            {
              "data": [
                { "month": "2026-11", "consumption": 1.5 },
                { "month": "2026-09", "consumption": 3 }
              ],
              "error_code": 0,
              "message": "请求成功!"
            }
            """.trimIndent(),
        )
        val trend = StduCardClient.parseMonthlyTrend(raw, months = 6, anchorMonth = YearMonth.of(2026, 12))
        assertEquals(6, trend.size)
        assertEquals(listOf("2026-07", "2026-08", "2026-09", "2026-10", "2026-11", "2026-12"), trend.map { it.month })
        assertEquals(0.0, trend[0].consumption, 0.001)
        assertEquals(3.0, trend[2].consumption, 0.001)
        assertEquals(1.5, trend[4].consumption, 0.001)
        assertEquals(0.0, trend[5].consumption, 0.001)
    }

    @Test
    fun parseConsumerList_andTransactionTypes() {
        val listRaw = JSONObject(
            """
            {
              "error_code": 0,
              "message": "请求成功!",
              "data": {
                "totalCount": 25,
                "items": [
                  {
                    "xflx": "餐费支出",
                    "xfsj": "2026-12-08 12:10:05",
                    "xfdd": "龙山第一食堂二层",
                    "xfe": 12.5
                  },
                  {
                    "xflx": "圈存充值",
                    "xfsj": "2026-12-07 18:00:00",
                    "xfdd": "微信充值",
                    "xfe": "+50"
                  }
                ]
              }
            }
            """.trimIndent(),
        )
        val page = StduCardClient.parseConsumerList(listRaw, currentPage = 1, pageSize = 20)
        assertEquals(25, page.totalCount)
        assertEquals(2, page.items.size)
        assertEquals("餐费支出", page.items[0].type)
        assertEquals("龙山第一食堂二层", page.items[0].location)
        assertEquals("12.50", page.items[0].amount)
        assertEquals("+50.00", page.items[1].amount)

        val typesRaw = JSONObject(
            """
            {
              "error_code": 0,
              "data": [
                {"jylx": "餐费支出"},
                {"jylx": "浴池消费"},
                {"jylx": "餐费支出"}
              ]
            }
            """.trimIndent(),
        )
        assertEquals(listOf("餐费支出", "浴池消费"), StduCardClient.parseTransactionTypes(typesRaw))
    }

    @Test
    fun mockServer_verifiesQueryParamsAndHumanVerify() {
        val server = MockWebServer()
        server.start()
        try {
            val client = StduCardClient(portalBaseUrl = server.url("/").toString().trimEnd('/'))

            server.enqueue(
                MockResponse().setBody(
                    """{"error_code":0,"data":{"totalCount":1,"items":[{"xflx":"餐费","xfsj":"2026-12-08 08:00","xfdd":"食堂","xfe":"3.5"}]}}""",
                ),
            )
            val page = client.fetchConsumerList(
                account = "20264043",
                currentPage = 2,
                pageSize = 15,
                startDate = "2026-11-08",
                endDate = "2026-12-08",
                transactionType = "餐费",
            )
            assertEquals(1, page.items.size)
            val req = server.takeRequest()
            assertEquals("/api/yikat/consumerList", req.requestUrl?.encodedPath)
            assertEquals("2", req.requestUrl?.queryParameter("currentPage"))
            assertEquals("15", req.requestUrl?.queryParameter("pageSize"))
            assertEquals("2026-11-08", req.requestUrl?.queryParameter("kssj"))
            assertEquals("2026-12-08", req.requestUrl?.queryParameter("jssj"))
            assertEquals("餐费", req.requestUrl?.queryParameter("jylx"))

            server.enqueue(
                MockResponse().setBody("""<html><body>wengine-auth/human-verify</body></html>"""),
            )
            var humanVerifyThrown = false
            try {
                client.fetchCardInfo("20264043")
            } catch (_: PortalHumanVerifyException) {
                humanVerifyThrown = true
            }
            assertTrue(humanVerifyThrown)

            server.enqueue(MockResponse().setBody("""{"error_code":-4,"message":"登录异常!"}"""))
            var unauthThrown = false
            try {
                client.fetchCardInfo("20264043", password = "")
            } catch (_: IOException) {
                unauthThrown = true
            }
            assertTrue(unauthThrown)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun campusCardStore_persistsCacheAndPerAccountIdentity() {
        val dir = Files.createTempDirectory("card_store_test").toFile()
        try {
            val store = CampusCardStore(dir)
            val cached = CachedCampusCard(
                account = "20264043",
                info = CampusCardInfo(cardNo = "20264043", balance = 15.5, fetchedAt = 1000L),
                trendMonths = 6,
                trend = listOf(CampusCardMonthlySpend("2026-11", 1.5)),
                fetchedAt = 1000L,
            )
            store.saveCache(cached)
            assertEquals(15.5, store.loadCache("20264043")?.info?.balance ?: -1.0, 0.001)
            assertNull(store.loadCache("99999999"))

            val sample = "zj6C6C2E6A24262420222622256A242624202724262E2725242124266A2727202620246A276A53572755265522216A266AAEC9C6D4F8CC6A"
            val profile = CampusCardQrCodec.decode(sample)!!.toProfile()
            store.saveIdentity("20264043", profile)
            val loaded = store.loadIdentity("20264043")
            assertEquals("116062", loaded?.cardAccount)
            assertEquals("EA1C0C47", loaded?.cardPhyId)
            assertNull(store.loadIdentity("99999999"))

            store.clearIdentity("20264043")
            assertNull(store.loadIdentity("20264043"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun campusCardStore_encryptsIdentityMigratesLegacyPlaintextAndClearsAll() {
        val dir = Files.createTempDirectory("card_store_enc_test").toFile()
        try {
            val sample = "zj6C6C2E6A24262420222622256A242624202724262E2725242124266A2727202620246A276A53572755265522216A266AAEC9C6D4F8CC6A"
            val profile = CampusCardQrCodec.decode(sample)!!.toProfile()
            val encode: (String) -> String = { plain ->
                java.util.Base64.getEncoder().encodeToString(plain.toByteArray(Charsets.UTF_8))
            }
            val decode: (String) -> String = { enc ->
                String(java.util.Base64.getDecoder().decode(enc), Charsets.UTF_8)
            }

            // 1. 加密落盘：磁盘文件内容带 ENC1: 前缀，不暴露明文字段
            val encryptedStore = CampusCardStore(dir, encryptIdentity = encode, decryptIdentity = decode)
            encryptedStore.saveIdentity("20264043", profile)
            val identityFile = java.io.File(dir, "campus_card_identity.json")
            val rawEncrypted = identityFile.readText()
            assertTrue(rawEncrypted.startsWith(CampusCardStore.ENCRYPTED_PREFIX))
            assertFalse(rawEncrypted.contains("116062"))
            assertFalse(rawEncrypted.contains("EA1C0C47"))
            assertEquals("116062", encryptedStore.loadIdentity("20264043")?.cardAccount)

            // 2. 退出全部清空：无参 clearIdentity() 彻底删除磁盘文件
            encryptedStore.clearIdentity()
            assertFalse(identityFile.exists())
            assertNull(encryptedStore.loadIdentity("20264043"))

            // 3. 老版本明文兼容迁移：读取后自动原地重加密
            val legacyStore = CampusCardStore(dir)
            legacyStore.saveIdentity("20264043", profile)
            assertTrue(identityFile.readText().contains("116062"))
            assertEquals("116062", encryptedStore.loadIdentity("20264043")?.cardAccount)
            val migratedText = identityFile.readText()
            assertTrue(migratedText.startsWith(CampusCardStore.ENCRYPTED_PREFIX))
            assertFalse(migratedText.contains("116062"))

            // 4. 损坏/密钥变更导致无法解密时安全返回 null，不崩溃
            val brokenStore = CampusCardStore(
                dir,
                encryptIdentity = encode,
                decryptIdentity = { throw IllegalStateException("keystore reset") },
            )
            assertNull(brokenStore.loadIdentity("20264043"))
        } finally {
            dir.deleteRecursively()
        }
    }
}
