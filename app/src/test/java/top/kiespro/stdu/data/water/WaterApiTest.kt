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
        assertNull(req.getHeader("ApplicationType"))
        assertEquals("3.1.9", req.getHeader("VersionCode"))
        assertEquals(
            "iLife798/3.1.9 (iPhone; iOS 17.0; Scale/3.00) iOS_ilife798_3.1.9",
            req.getHeader("User-Agent"),
        )
        assertEquals(
            "md5:" + java.security.MessageDigest.getInstance("MD5")
                .digest("authCode=123456&un=13800000000aB3dF6hJ9kL2nP5rT8wY1eG4iM7oQ0v".toByteArray())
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

    // ---------------- 天猫校园每日 0.1 元饮水券（淘宝闪购）测试 ----------------

    @Test
    fun voucherFetchPlanIdParsesStudentRightsComponentAndFallsBack() {
        val voucherApi = WaterVoucherApi(
            cookies = linkedMapOf("_m_h5_tk" to "tok123_1700000000000"),
            gatewayPrefix = server.url("/h5").toString(),
        )
        reply(
            """{"ret":["SUCCESS::调用成功"],"data":{"result":{"content":{"components":[
                {"name":"@ali/ad-weex-mod-rule","data":{}},
                {"name":"@ali/ad-weex-mod-student-combined-rights","data":{"tmWaterCoupon":{"isShow":true,"deliveryPlanId":"60009999"}}}
            ]}}}}""",
        )
        assertEquals("60009999", voucherApi.fetchPlanId())
        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertTrue(req.path!!.startsWith("/h5/${WaterVoucherApi.API_PAGE_INFO}/1.0/?"))
        assertTrue(req.getHeader("x-ele-ua")!!.contains("miniapp.taobao.etpure"))

        // Missing component falls back to DEFAULT_PLAN_ID
        reply("""{"ret":["SUCCESS::调用成功"],"data":{"result":{"content":{"components":[]}}}}""")
        assertEquals(WaterVoucherApi.DEFAULT_PLAN_ID, voucherApi.fetchPlanId())
    }

    @Test
    fun voucherCheckSessionAndTokenBootstrapRetry() {
        val voucherApi = WaterVoucherApi(
            cookies = linkedMapOf("SID" to "ele-sid"),
            gatewayPrefix = server.url("/h5").toString(),
        )
        server.enqueue(
            MockResponse()
                .addHeader("Set-Cookie", "_m_h5_tk=freshToken_1700000000000; Path=/; Domain=.ele.me")
                .addHeader("Set-Cookie", "SID=; Path=/; Domain=.ele.me")
                .setBody("""{"ret":["FAIL_SYS_TOKEN_EMPTY::令牌为空"],"data":{}}"""),
        )
        reply("""{"ret":["SUCCESS::调用成功"],"data":{"value":{"localId":"998877","havanaId":"112233"}}}""")

        assertEquals("998877", voucherApi.checkSession())
        assertEquals("freshToken", voucherApi.token())
        assertEquals("ele-sid", voucherApi.exportCookies()["SID"])
        server.takeRequest()
        server.takeRequest()

        // Unauthenticated errorCode 000502 returns null
        reply("""{"ret":["UNKNOWN_FAIL_CODE::系统开小差了"],"data":{"errorCode":"000502","errorMessage":"需要登录"}}""")
        assertNull(voucherApi.checkSession())
    }

    @Test
    fun voucherCheckAndClaimDrawsWhenUnclaimedAndHandlesExpiredSession() {
        val voucherApi = WaterVoucherApi(
            cookies = linkedMapOf("SID" to "ele-sid", "_m_h5_tk" to "tok_123"),
            gatewayPrefix = server.url("/h5").toString(),
        )
        // 1) pageinfo.query
        reply("""{"ret":["SUCCESS::调用成功"],"data":{"result":{"content":{"components":[{"name":"@ali/ad-weex-mod-student-combined-rights","data":{"tmWaterCoupon":{"deliveryPlanId":"60003951"}}}]}}}}""")
        // 2) play.delivery.et -> not claimed yet
        reply("""{"ret":["SUCCESS::调用成功"],"data":{"result":{"result":{"isHide":false,"hasDrawCoupon":false,"mainHeadline":"天猫校园专享饮水券","subHeadline":"每日可领0.1元饮水券"}}}}""")
        // 3) play.draw.v2 -> success 200
        reply("""{"ret":["SUCCESS::调用成功"],"data":{"result":{"result":{"code":"200","msg":"成功"}}}}""")
        // 4) refreshed play.delivery.et
        reply("""{"ret":["SUCCESS::调用成功"],"data":{"result":{"result":{"isHide":false,"hasDrawCoupon":true,"mainHeadline":"天猫校园专享饮水券","subHeadline":"今日饮水券已领取 需在天猫校园app内使用"}}}}""")

        val outcome = voucherApi.checkAndClaim(userId = "998877")
        assertTrue(outcome is VoucherOutcome.Claimed)
        val claimed = outcome as VoucherOutcome.Claimed
        assertTrue(claimed.freshlyClaimed)
        assertEquals("今日饮水券已领取 需在天猫校园app内使用", claimed.subtitle)

        server.takeRequest() // pageinfo
        val deliveryReq = server.takeRequest()
        assertEquals(WaterVoucherApi.DEFAULT_ASAC, deliveryReq.getHeader("asac"))
        val drawReq = server.takeRequest()
        assertTrue(drawReq.path!!.startsWith("/h5/${WaterVoucherApi.API_PLAY_DRAW_V2}/1.0/?"))
        assertEquals(WaterVoucherApi.DEFAULT_ASAC, drawReq.getHeader("asac"))
        val drawForm = java.net.URLDecoder.decode(drawReq.body.readUtf8(), "UTF-8")
        assertTrue(drawForm.contains("\"action\":\"draw\""))
        assertTrue(drawForm.contains("\"planId\":\"60003951\""))
        server.takeRequest() // refreshed delivery

        // Session expired throws VoucherSessionExpired
        reply("""{"ret":["FAIL_SYS_SESSION_EXPIRED::Session过期"],"data":{}}""")
        try {
            voucherApi.queryVoucher("60003951", "998877")
            fail("Expected VoucherSessionExpired")
        } catch (_: VoucherSessionExpired) {
            // expected
        }
    }

    @Test
    fun tmallWaterStartChecksCouponListAndPassesSmartSelectCoupon() {
        val mtop = MtopClient(
            cookies = linkedMapOf("cookie2" to "cm-sess", "_m_h5_tk" to "tok_123"),
            gatewayPrefix = server.url("/h5").toString(),
        )
        val tmall = TmallWaterApi(mtop)

        reply(
            """{"ret":["SUCCESS::调用成功"],"data":{"data":{"deviceResponse":{
                "deviceCode":"630102040","deviceId":"869451084947543","deviceName":"五楼饮水机",
                "campusAreaId":500960,"deviceType":"DRINKING_MACHINE","maxWithholdAmountYuan":"2.5",
                "onlineStatus":"ONLINE","deviceCanUse":true
            },"deviceBusinessAttributeDTO":{"isv":"CAMPUS"}}}}""",
        )
        val info = tmall.deviceInfo("tmxy869451084947543")
        assertEquals(500960L, info.campusAreaId)
        assertEquals(250, info.maxOutWaterAmount)
        server.takeRequest()

        reply(
            """{"ret":["SUCCESS::调用成功"],"data":{"data":{"response":{"canUseList":[{
                "activityInstanceId":"inst_1","activityId":"act_1","activityName":"0.1元饮水使用券",
                "activityBizCode":"BIZ_WATER","activitySourceType":"SRC","outActivityInstanceId":"out_1",
                "toolCode":"TOOL","activityCouponReverseType":"EXCHANGE_COUPON","exchangeType":"FIXED_AMOUNT",
                "userPayAmount":10,"userPayAmountYuan":"0.1","singleDiscountMoney":200,"singleDiscountMoneyYuan":"2"
            }]}}}}""",
        )
        val coupons = tmall.fetchUsableCoupons(info)
        assertEquals(1, coupons.size)
        assertTrue(coupons[0].isExchange)
        assertEquals("0.1元饮水使用券", coupons[0].name)
        val couponReq = server.takeRequest()
        assertEquals(MtopClient.FRONT_APP_VER, couponReq.getHeader("front-app-ver"))
        assertTrue(couponReq.path!!.startsWith("/h5/${TmallWaterApi.API_WATER_COUPON_LIST}/1.0/?"))
        val couponData = JSONObject(couponReq.requestUrl!!.queryParameter("data")!!)
        assertEquals("WATER_COUPON_INSTANCE_LIST", couponData.getString("requestType"))
        val innerJson = JSONObject(couponData.getString("requestJson"))
        assertEquals("630102040", innerJson.getString("resNo"))
        assertEquals("869451084947543", innerJson.getString("deviceId"))
        assertEquals(500960L, innerJson.getLong("campusAreaCode"))
        assertEquals(250, innerJson.getInt("maxOutWaterAmount"))

        reply("""{"ret":["SUCCESS::调用成功"],"data":{"isvOrderId":"o1","shareServiceInfoId":"s1"}}""")
        tmall.start(info.resNo, source = "", promotionDetail = coupons[0].promotionDetail)
        val startReq = server.takeRequest()
        assertEquals(MtopClient.FRONT_APP_VER, startReq.getHeader("front-app-ver"))
        val startData = JSONObject(startReq.requestUrl!!.queryParameter("data")!!)
        assertEquals("630102040", startData.getString("deviceId"))
        assertFalse(startData.has("deviceConsumeSourceStr"))
        val promoArr = org.json.JSONArray(startData.getString("promotionDetailDTOListStr"))
        assertEquals(1, promoArr.length())
        val promo = promoArr.getJSONObject(0)
        assertEquals("inst_1", promo.getString("promotionInstanceId"))
        assertEquals("act_1", promo.getString("promotionActivityId"))
        assertEquals(10L, promo.getLong("promotionFee"))
        assertEquals("EXCHANGE_COUPON", promo.getString("couponReverseType"))
        assertEquals("FIXED_AMOUNT", promo.getString("exchangeType"))

        // Without coupon, neither promotionDetailDTOListStr nor smartSelectCoupon is sent
        reply("""{"ret":["SUCCESS::调用成功"],"data":{"isvOrderId":"o2","shareServiceInfoId":"s2"}}""")
        tmall.start(info.resNo, smartSelectCoupon = false)
        val startNoCouponData = JSONObject(server.takeRequest().requestUrl!!.queryParameter("data")!!)
        assertFalse(startNoCouponData.has("smartSelectCoupon"))
        assertFalse(startNoCouponData.has("promotionDetailDTOListStr"))

        // Stop matches official H5 payload {"deviceId": resNo}
        reply("""{"ret":["SUCCESS::调用成功"],"data":{}}""")
        tmall.stop(info.resNo)
        val stopReq = server.takeRequest()
        assertTrue(stopReq.path!!.startsWith("/h5/${TmallWaterApi.API_WATER_STOP}/1.0/?"))
        val stopData = JSONObject(stopReq.requestUrl!!.queryParameter("data")!!)
        assertEquals("630102040", stopData.getString("deviceId"))
        assertEquals(1, stopData.length())
    }

    @Test
    fun mtopExtractsLowercaseSetCookieAndReportsExactCampusProbeFailure() {
        val extracted = MtopClient.extractSetCookies(
            mapOf(
                null to listOf("HTTP/2 200"),
                "set-cookie" to listOf("_m_h5_tk=lower_123; Path=/"),
                "Set-Cookie" to listOf("other=1; Path=/"),
            ),
        )
        assertEquals(2, extracted.size)

        val mtop = MtopClient(
            cookies = linkedMapOf("cookie2" to "cm-sess"),
            gatewayPrefix = server.url("/h5").toString(),
        )
        server.enqueue(
            MockResponse()
                .addHeader("set-cookie", "_m_h5_tk=bootTok_1700000000000; Path=/; Domain=.taobao.com")
                .addHeader("set-cookie", "cookie2=; Path=/; Domain=.confong.cn")
                .setBody("""{"ret":["FAIL_SYS_TOKEN_EMPTY::令牌为空"],"data":{}}"""),
        )
        reply("""{"ret":["SUCCESS::调用成功"],"data":{"campusId":"1"}}""")
        val ok = TmallWaterApi(mtop).probeCampusSession()
        assertTrue(ok is CampusProbeResult.Ok)
        assertEquals("bootTok", mtop.token())
        assertEquals("cm-sess", mtop.export()["cookie2"])
        server.takeRequest()
        server.takeRequest()

        reply("""{"ret":["CM_FAIL_BIZ_USER_NOT_LOG_IN::未登录"],"data":{}}""")
        val failed = TmallWaterApi(mtop).probeCampusSession()
        assertTrue(failed is CampusProbeResult.Failed)
        val detail = failed as CampusProbeResult.Failed
        assertEquals("CM_FAIL_BIZ_USER_NOT_LOG_IN", detail.code)
        assertTrue(detail.guide.contains("confong.cn"))
    }

    @Test
    fun cookiePullerReportsExactStagesWithoutNewlineDependency() = kotlinx.coroutines.runBlocking {
        fun serveSequence(vararg responses: String): Int {
            val srv = java.net.ServerSocket(0, 4, java.net.InetAddress.getByName("127.0.0.1"))
            val port = srv.localPort
            Thread {
                srv.use { ss ->
                    for (responseBody in responses) {
                        ss.accept().use { sock ->
                            sock.getInputStream().bufferedReader().readLine()
                            sock.getOutputStream().write(responseBody.toByteArray(Charsets.UTF_8))
                            sock.getOutputStream().flush()
                        }
                    }
                }
            }.start()
            return port
        }

        // 1) "null" without trailing newline -> EMPTY_OR_NULL (port reachable)
        val nullRes = CookiePuller.pullDetailed(port = serveSequence("null"), retryOnTimeout = false)
        assertTrue(nullRes is CookiePullResult.Failed)
        assertEquals(PullFailureStage.EMPTY_OR_NULL, (nullRes as CookiePullResult.Failed).stage)
        assertTrue(nullRes.portReachable)

        // 2) JSON missing cookie2 -> MISSING_COOKIE2
        val missingRes = CookiePuller.pullDetailed(port = serveSequence("""{"cookies":{"unb":"12345"}}"""), retryOnTimeout = false)
        assertEquals(PullFailureStage.MISSING_COOKIE2, (missingRes as CookiePullResult.Failed).stage)

        // 3) Valid envelope without trailing newline -> Success
        val okRes = CookiePuller.pullDetailed(
            port = serveSequence("""{"cookies":{"cookie2":"cm_tok_1234567890","munb":"998877"}}"""),
            retryOnTimeout = false,
        )
        assertTrue(okRes is CookiePullResult.Success)
        val ok = okRes as CookiePullResult.Success
        assertEquals("cm_tok_1234567890", ok.cookies["cookie2"])
        assertEquals(listOf("cookie2", "munb"), ok.keyNames)

        // 4) Closed port -> CONNECT_REFUSED (port not reachable)
        val closedPort = java.net.ServerSocket(0).use { it.localPort }
        val refused = CookiePuller.pullDetailed(port = closedPort, retryOnTimeout = false)
        assertEquals(PullFailureStage.CONNECT_REFUSED, (refused as CookiePullResult.Failed).stage)
        assertFalse(refused.portReachable)

        // 5) Transient "null" followed by valid payload retries via suspending delay
        val retryRes = CookiePuller.pullDetailed(
            port = serveSequence("null", """{"cookies":{"cookie2":"cm_retry_9988","munb":"776655"}}"""),
            retryOnTimeout = true,
        )
        assertTrue(retryRes is CookiePullResult.Success)
        assertEquals("cm_retry_9988", (retryRes as CookiePullResult.Success).cookies["cookie2"])
    }
}
