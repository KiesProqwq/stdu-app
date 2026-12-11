package top.kiespro.stdu.data.laundry

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

class YiheLaundryApiTest {

    @Test
    fun buildAuthHeaderMatchesOfficialFormula() {
        val header = YiheLaundryApi.buildAuthHeader("0", "20261211153000")
        val expectedSign = YiheLaundryApi.md5Upper("accTel=0&timeStamp=20261211153000&key=appYhznkjyxgs2505")
        assertEquals("accTel=0&timeStamp=20261211153000&sign=$expectedSign", header)
        assertEquals(32, expectedSign.length)
        assertEquals(expectedSign, expectedSign.uppercase())
    }

    @Test
    fun encryptPasswordMatchesAesEcbPkcs5() {
        val cipherText = YiheLaundryApi.encryptPassword("123456")
        assertTrue(cipherText.isNotBlank())
        val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec("P12appYhznkjyxgs".toByteArray(Charsets.UTF_8), "AES"))
        val decrypted = String(cipher.doFinal(Base64.getDecoder().decode(cipherText)), Charsets.UTF_8)
        assertEquals("123456", decrypted)
    }

    @Test
    fun parseDevMacHandlesUrlsAndBareCodes() {
        assertEquals("YH2436000903", YiheLaundryApi.parseDevMac("https://yhapp.szyhznkj.net/yhApp?name=YH2436000903"))
        assertEquals("YH2436000903", YiheLaundryApi.parseDevMac("https://www.szyhznkj.net/minapp?name=YH2436000903&t=abc"))
        assertEquals("YH2436000903", YiheLaundryApi.parseDevMac("https://www.szyhznkj.net/mhzzxy?name=yh2436000903"))
        assertEquals("YH2436000903", YiheLaundryApi.parseDevMac("  yh2436000903 "))
        assertNull(YiheLaundryApi.parseDevMac("https://example.com/foo"))
        assertNull(YiheLaundryApi.parseDevMac(""))
    }

    @Test
    fun parseModesPreservesOneBasedChooseIdxWhenReversedForDisplay() {
        val modes = YiheLaundryApi.parseModes("500,1900,2600,3600", "甩干,快速洗,标准洗,大物洗")
        assertEquals(4, modes.size)
        assertEquals(1, modes[0].chooseIdx)
        assertEquals("甩干", modes[0].label)
        assertEquals(500, modes[0].priceLi)
        assertEquals(4, modes[3].chooseIdx)
        assertEquals("大物洗", modes[3].label)

        val dev = YiheDevice("YH2436000903", 374323, 1999, "石家庄铁道大学", "5号楼", "四号楼五层右", 2, 4, 7, modes)
        assertTrue(dev.is4G)
        assertEquals("大物洗", dev.displayModes.first().label)
        assertEquals(4, dev.displayModes.first().chooseIdx)
        assertEquals("甩干", dev.displayModes.last().label)
        assertEquals(1, dev.displayModes.last().chooseIdx)
    }

    @Test
    fun heartbeatComparisonMatchesOfficialSemantics() {
        assertTrue(YiheLaundryApi.isHeartbeatNotAdvanced("2026-12-11 15:00:00", "2026-12-11 15:00:00"))
        assertTrue(YiheLaundryApi.isHeartbeatNotAdvanced("2026-12-11 14:59:59", "2026-12-11 15:00:00"))
        assertFalse(YiheLaundryApi.isHeartbeatNotAdvanced("2026-12-11 15:00:05", "2026-12-11 15:00:00"))
    }

    @Test
    fun buildAlipaySchemeIncludesDevMacAndNoWeChat() {
        val (direct, web) = YiheLaundryApi.buildAlipayMiniProgramSchemes("YH2436000903", timestampMs = 1700000000000L)
        assertTrue(direct.startsWith("alipays://platformapi/startapp?appId=2018121762556958"))
        assertTrue(direct.contains("YH2436000903"))
        assertTrue(direct.contains("_t=1700000000000"))
        assertTrue(web.startsWith("https://ds.alipay.com/?scheme="))
        assertFalse(direct.contains("weixin"))
        assertFalse(web.contains("weixin"))
    }

    @Test
    fun formatPriceAndBalance() {
        assertEquals("0.5", YiheLaundryApi.formatCompactPrice(500))
        assertEquals("3.6", YiheLaundryApi.formatCompactPrice(3600))
        assertEquals("2", YiheLaundryApi.formatCompactPrice(2000))
        assertEquals("2.60", YiheLaundryApi.formatBalance(2600))
        assertEquals("0.00", YiheLaundryApi.formatBalance(0))
    }

    @Test
    fun mockServerDeviceStatusAndOrderRoundTrip() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val api = YiheLaundryApi(baseUrl = server.url("/xcxInterface/app").toString())

            server.enqueue(
                MockResponse().setBody(
                    """{"code":0,"msg":"操作成功","data":{"devid":"374323","ispid":"1999","ispname":"石家庄铁道大学","areaname":"5号楼","devname":"四号楼五层右","txtypeid":"2","devpicid":"4","modeid":"7","listmoney":"500,1900,2600,3600","descript":"甩干,快速洗,标准洗,大物洗"}}""",
                ),
            )
            val device = api.getDevParaByMac("YH2436000903")
            val devReq = server.takeRequest()
            assertEquals("/xcxInterface/app/getDevParaByMac", devReq.path)
            assertTrue(devReq.getHeader("Authorization")!!.startsWith("accTel=0&timeStamp="))
            assertEquals(374323, device.devId)
            assertEquals("四号楼五层右", device.devName)
            assertEquals(4, device.modes.size)

            server.enqueue(
                MockResponse().setBody(
                    """{"code":0,"msg":"操作成功","data":{"devId":"374323","devMac":"YH2436000903","isUse":"1","statusId":"1","useId":"0","useDesc":"空闲","errId":"0","errDesc":"正常","onLineDt":"2026-12-11 15:20:00","lastAccId":"0"}}""",
                ),
            )
            val status = api.getDeviceStatus(1999, "YH2436000903")
            assertTrue(status.isIdle)
            assertFalse(status.isInUse)
            assertFalse(status.isFault)

            server.enqueue(
                MockResponse().setBody(
                    """{"code":0,"msg":"操作成功","data":{"retCode":1,"retMsg":"ok","ispId":1999,"accId":888,"accMr":5000,"accMg":0,"accStatusId":1,"accTel":"13800138000"}}""",
                ),
            )
            val acc = api.loginBySms("13800138000", "123456")
            assertEquals(888, acc.accId)
            assertEquals(5000, acc.totalBalanceLi)

            server.enqueue(
                MockResponse().setBody("""{"code":0,"msg":"操作成功","data":{"xfOrderId":"99123"}}"""),
            )
            val order = api.createOrder("13800138000", "YH2436000903", 1999, 888, 374323, 3)
            assertEquals("99123", order.orderId)
        } finally {
            server.shutdown()
        }
    }
}
