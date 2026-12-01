package top.kiespro.stdu.data.water

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.IOException

class WaterApiTest {
    private lateinit var server: MockWebServer
    private lateinit var api798: Life798WaterApi

    @Before
    fun setup() {
        server = MockWebServer()
        server.start()
        api798 = Life798WaterApi(server.url("/api/v1").toString(), "test-client")
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun reply(body: String) {
        server.enqueue(MockResponse().setBody(body))
    }

    // ---------------- 慧生活798 测试 ----------------

    @Test
    fun smsUsesGraphCodeAndAccountHeaders() {
        reply("""{"code":0}""")
        api798.sendSms("13800000000", "ABCD", "captcha-key")
        val req = server.takeRequest()
        assertEquals("/api/v1/acc/login/code", req.path)
        assertEquals("1,1", req.getHeader("ApplicationType"))
        val body = JSONObject(req.body.readUtf8())
        assertEquals("ABCD", body.getString("authCode"))
        assertEquals("captcha-key", body.getString("s"))
    }

    @Test
    fun loginSignsRequestAndOmitsCid() {
        reply("""{"code":0,"data":{"al":{"token":"device-token"}}}""")
        assertEquals("device-token", api798.login("13800000000", "123456"))
        val req = server.takeRequest()
        assertEquals("1,1", req.getHeader("ApplicationType"))
        assertEquals(Life798WaterApi.VERSION_CODE, req.getHeader("VersionCode"))
        assertEquals(
            "md5:" + java.security.MessageDigest.getInstance("MD5")
                .digest("authCode=123456&un=13800000000AbCdEfGhIjKlMnOpQrStUvWxYz12345".toByteArray())
                .joinToString("") { "%02x".format(it) },
            "md5:" + req.requestUrl!!.queryParameter("sign"),
        )
        val body = JSONObject(req.body.readUtf8())
        assertEquals("123456", body.getString("authCode"))
        assertEquals("13800000000", body.getString("un"))
        assertFalse(body.has("cid"))
        assertFalse(body.has("openCode"))
    }

    @Test
    fun favoritesAreDeduplicatedAndTaggedLife798() {
        reply("""{"code":0,"data":{"account":{"id":"1"},"favos":[{"id":"12345678","name":"宿舍一楼"},{"id":"12345678"},{"id":"87654321"},{}]}}""")
        val devices = api798.devices("token")
        assertEquals(
            listOf(
                WaterDevice("12345678", "宿舍一楼", provider = WaterProvider.LIFE798),
                WaterDevice("87654321", "饮水设备", provider = WaterProvider.LIFE798),
            ),
            devices,
        )
        assertEquals("token", server.takeRequest().getHeader("Authorization"))
    }

    @Test
    fun startUsesOfficialClientHeadersAndParameters() {
        reply("""{"code":0}""")
        api798.start("token", "12345678")
        val req = server.takeRequest()
        assertEquals("/api/v1/dev/start?did=12345678&upgrade=true&ptype=91&args=&rcp=false&cnt=1", req.path)
        assertEquals("1,1", req.getHeader("ApplicationType"))
        assertEquals("token", req.getHeader("Authorization"))
        assertEquals("3.1.9", req.getHeader("VersionCode"))
        assertEquals("Android_ilife798_3.1.9", req.getHeader("User-Agent"))
    }

    @Test
    fun qrCodeNormalizationAndProviderAutoDetection() {
        assertEquals("12345678", DeviceIdParser.normalize("https://example.com/?did=12345678"))
        assertEquals("12345678", DeviceIdParser.normalize("https://www.hnkzy.com/q/12345678"))
        assertEquals(WaterProvider.LIFE798, DeviceIdParser.detectProvider("https://www.hnkzy.com/q/12345678"))
        assertEquals(WaterProvider.TMALL, DeviceIdParser.detectProvider("https://share.confong.cn/xh?id=tmxy869451084947543"))
        assertNull(DeviceIdParser.detectProvider("630102040"))
    }

    // ---------------- 天猫校园 (TMallKey) 测试 ----------------

    @Test
    fun mtopSignAndSetCookieProtection() {
        assertEquals("abc123", MtopClient.parseToken("abc123_1700000000000"))
        val client = MtopClient(linkedMapOf("cookie2" to "cm-session"))
        client.absorb(
            listOf(
                "cookie2=tb-session; Path=/; Domain=.taobao.com; HttpOnly",
                "_m_h5_tk=newtok_123; Path=/; Domain=.taobao.com",
            ),
        )
        assertEquals("cm-session", client.export()["cookie2"])
        assertEquals("newtok", client.token())

        client.absorb(listOf("cookie2=cm-renewed; Path=/; Domain=.confong.cn; HttpOnly"))
        assertEquals("cm-renewed", client.export()["cookie2"])
    }

    @Test
    fun tmallQrCodecAndWidgetDeviceRouting() {
        assertEquals(
            "tmxy869451084947543",
            QrCodec.parse("https://share.confong.cn/xh?id=tmxy869451084947543")?.code,
        )
        assertEquals("630102040", QrCodec.parse(" 630102040 ")?.code)

        val tmallDev = WaterDevice("630102040", "五楼饮水机", provider = WaterProvider.TMALL)
        val lifeDev = WaterDevice("12345678", "一楼饮水机", provider = WaterProvider.LIFE798)
        assertEquals(WaterProvider.TMALL to "630102040", WaterDevice.parseWidgetDeviceId(tmallDev.widgetDeviceId))
        assertEquals(WaterProvider.LIFE798 to "12345678", WaterDevice.parseWidgetDeviceId(lifeDev.widgetDeviceId))
    }
}
