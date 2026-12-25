package top.kiespro.stdu.data.campusnet

import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.YearMonth

class RaasCampusNetClientTest {

    private fun testClients(): Pair<OkHttpClient, OkHttpClient> {
        val probe = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).build()
        val api = OkHttpClient.Builder().followRedirects(true).build()
        return probe to api
    }

    @Test
    fun probe_detects302CaptivePortalAndExtractsContext() {
        val server = MockWebServer()
        server.start()
        try {
            val redirectLocation =
                "http://192.168.252.210:8080?wlanuserip=10.2.0.10&clientip=10.2.0.10&wlanacname=amnoon" +
                    "&clientmac=00:11:22:33:44:55&paip=192.168.252.210&vlan=0.0&domain=stdu"
            server.enqueue(MockResponse().setResponseCode(302).addHeader("Location", redirectLocation))

            val (probeClient, apiClient) = testClients()
            val client = RaasCampusNetClient(probeUrl = server.url("/generate_204").toString())
            val outcome = client.probe(probeClient, apiClient, DEFAULT_GATEWAY_URL)

            assertTrue(outcome is PortalProbeOutcome.CaptivePortal)
            val ctx = (outcome as PortalProbeOutcome.CaptivePortal).context
            assertEquals("http://192.168.252.210:8080", ctx.gatewayBaseUrl)
            assertEquals("10.2.0.10", ctx.ip)
            assertEquals("00:11:22:33:44:55", ctx.mac)
            assertEquals("0.0", ctx.vlan)
            assertEquals("stdu", ctx.domain)
            assertEquals("amnoon", ctx.acName)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun probe_rejectsUntrustedHttpsCaptivePortalRedirect() {
        val server = MockWebServer()
        server.start()
        try {
            val (probeClient, apiClient) = testClients()
            val client = RaasCampusNetClient(probeUrl = server.url("/generate_204").toString())

            // 1. 302 跳转至非校园网 HTTPS 钓鱼/外部 Portal -> 必须拒绝并返回 NotCampusWifi
            server.enqueue(
                MockResponse().setResponseCode(302)
                    .addHeader("Location", "https://portal.untrusted.example/auth?wlanuserip=10.0.0.2&vlan=0.0"),
            )
            assertEquals(PortalProbeOutcome.NotCampusWifi, client.probe(probeClient, apiClient, DEFAULT_GATEWAY_URL))

            // 2. 伪造前缀域名 fake-stdu.edu.cn 与后缀域名 stdu.edu.cn.evil.example 均被拒绝
            assertFalse(RaasCampusNetClient.isTrustedGatewayHost("https://fake-stdu.edu.cn"))
            assertFalse(RaasCampusNetClient.isTrustedGatewayHost("https://stdu.edu.cn.evil.example"))
            assertTrue(RaasCampusNetClient.isTrustedGatewayHost("https://auth.stdu.edu.cn"))
            assertTrue(RaasCampusNetClient.isTrustedGatewayHost("http://192.168.252.210:8080"))
            assertTrue(RaasCampusNetClient.isTrustedGatewayHost("http://192.168.252.211:8080"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun probe_detectsHtmlJsAndMetaRefreshRedirects() {
        val jsHtml = """<html><script>window.location.href='http://192.168.252.211:8080?clientip=10.2.1.5&mac=aa:bb:cc:dd:ee:ff&vlan=10.0';</script></html>"""
        val jsUrl = RaasCampusNetClient.extractHtmlRedirectUrl(jsHtml)
        val jsCtx = RaasCampusNetClient.extractPortalContextFromUrl(jsUrl!!)!!
        assertEquals("http://192.168.252.211:8080", jsCtx.gatewayBaseUrl)
        assertEquals("10.2.1.5", jsCtx.ip)
        assertEquals("aa:bb:cc:dd:ee:ff", jsCtx.mac)
        assertEquals("10.0", jsCtx.vlan)

        val metaHtml = """<html><head><meta http-equiv="refresh" content="0;url=http://192.168.252.210:8080?wlanuserip=10.2.2.8"></head></html>"""
        val metaUrl = RaasCampusNetClient.extractHtmlRedirectUrl(metaHtml)
        val metaCtx = RaasCampusNetClient.extractPortalContextFromUrl(metaUrl!!)!!
        assertEquals("http://192.168.252.210:8080", metaCtx.gatewayBaseUrl)
        assertEquals("10.2.2.8", metaCtx.ip)
        assertEquals("0.0", metaCtx.vlan)
    }

    @Test
    fun probe_204ChecksIndexConfOnlineAndOfflineAndNotCampusWifi() {
        val server = MockWebServer()
        server.start()
        try {
            val base = server.url("/").toString().trimEnd('/')
            val (probeClient, apiClient) = testClients()
            val client = RaasCampusNetClient(probeUrl = "$base/generate_204")

            // 1. 204 + index/conf online = true -> ONLINE
            server.enqueue(MockResponse().setResponseCode(204))
            server.enqueue(
                MockResponse().setBody(
                    """{"code":0,"data":{"stats":{"online":true,"username":"20260001","ip":"10.2.0.10","start_time":"2026-12-24 09:00:00","ucenter_token":"tok_abc123"}}}""",
                ),
            )
            val online = client.probe(probeClient, apiClient, base)
            assertTrue(online is PortalProbeOutcome.Online)
            val onlineOutcome = online as PortalProbeOutcome.Online
            assertEquals("20260001", onlineOutcome.stats.username)
            assertEquals("10.2.0.10", onlineOutcome.stats.ip)
            assertEquals("tok_abc123", onlineOutcome.stats.ucenterToken)

            // 2. 204 + index/conf online = false -> CAPTIVE_PORTAL
            server.enqueue(MockResponse().setResponseCode(204))
            server.enqueue(
                MockResponse().setBody(
                    """{"code":0,"data":{"stats":{"online":false,"ip":"10.2.0.11"}}}""",
                ),
            )
            val offline = client.probe(probeClient, apiClient, base)
            assertTrue(offline is PortalProbeOutcome.CaptivePortal)
            assertEquals("10.2.0.11", (offline as PortalProbeOutcome.CaptivePortal).context.ip)

            // 3. 204 + index/conf returns non-JSON 404 -> NOT_CAMPUS_WIFI
            server.enqueue(MockResponse().setResponseCode(204))
            server.enqueue(MockResponse().setResponseCode(404).setBody("not found"))
            val notCampus = client.probe(probeClient, apiClient, base)
            assertTrue(notCampus is PortalProbeOutcome.NotCampusWifi)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun portalLogin_verifiesEncryptedParamsAndAllReturnCodes() {
        val server = MockWebServer()
        server.start()
        try {
            val base = server.url("/").toString().trimEnd('/')
            val (_, apiClient) = testClients()
            val fixedNow = 1_700_000_000_000L
            val client = RaasCampusNetClient(clock = { fixedNow })
            val ctx = PortalContext(
                gatewayBaseUrl = base,
                ip = "10.2.0.10",
                mac = "00:11:22:33:44:55",
                vlan = "0.0",
                domain = "campus",
            )

            // code 0: success
            server.enqueue(MockResponse().setBody("""{"code":0,"msg":"登录成功"}"""))
            val ok = client.portalLogin(apiClient, ctx, PortalAuthEndpoint.LOGIN, "20260001", "Pass@1234#")
            assertTrue(ok is PortalLoginStep.Success)
            val req = server.takeRequest()
            assertEquals("/api/public/auth/login", req.requestUrl?.encodedPath)
            assertEquals(PanabitCrypto.encryptV1("20260001"), req.requestUrl?.queryParameter("username"))
            assertEquals(PanabitCrypto.encryptV1("Pass@1234#"), req.requestUrl?.queryParameter("password"))
            assertEquals("10.2.0.10", req.requestUrl?.queryParameter("ip"))
            assertEquals("00:11:22:33:44:55", req.requestUrl?.queryParameter("mac"))
            assertEquals("0.0", req.requestUrl?.queryParameter("vlan"))
            assertEquals("XMLHttpRequest", req.getHeader("X-Requested-With"))
            assertEquals("zh-CN", req.getHeader("Language"))

            // code 2: RADIUS proxy options
            server.enqueue(
                MockResponse().setBody(
                    """{"code":2,"data":[{"id":11,"pxyacct":"13800000001","isp_name":"联通","enable":1},{"id":12,"pxyacct":"13800000002","isp_name":"移动","enable":1}]}""",
                ),
            )
            val rad = client.portalLogin(apiClient, ctx, PortalAuthEndpoint.LOGIN, "20260001", "Pass@1234#")
            assertTrue(rad is PortalLoginStep.NeedSelection)
            val radSel = rad as PortalLoginStep.NeedSelection
            assertEquals(CampusNetSelectionType.RADIUS_PROXY, radSel.type)
            assertEquals(2, radSel.options.size)
            assertEquals("11", radSel.options[0].id)
            assertEquals("联通", radSel.options[0].ispName)

            // code 7: Portal ISP options
            server.enqueue(
                MockResponse().setBody(
                    """{"code":7,"data":[{"id":"isp1","name":"校园网"},{"id":"isp2","text":"中国联通"}]}""",
                ),
            )
            val isp = client.portalLogin(apiClient, ctx, PortalAuthEndpoint.LOGIN, "20260001", "Pass@1234#")
            assertTrue(isp is PortalLoginStep.NeedSelection)
            val ispSel = isp as PortalLoginStep.NeedSelection
            assertEquals(CampusNetSelectionType.PORTAL_ISP, ispSel.type)
            assertEquals("中国联通", ispSel.options[1].label)

            // code 3: must change password -> LockedOut
            server.enqueue(MockResponse().setBody("""{"code":3,"msg":"请先修改初始密码"}"""))
            val code3 = client.portalLogin(apiClient, ctx, PortalAuthEndpoint.LOGIN, "20260001", "Pass@1234#")
            assertTrue(code3 is PortalLoginStep.LockedOut)

            // code 4: locked with ttl
            server.enqueue(MockResponse().setBody("""{"code":4,"msg":"账号已锁定","data":{"ttl":300}}"""))
            val code4 = client.portalLogin(apiClient, ctx, PortalAuthEndpoint.LOGIN, "20260001", "Pass@1234#")
            assertTrue(code4 is PortalLoginStep.LockedOut)
            assertEquals(fixedNow + 300_000L, (code4 as PortalLoginStep.LockedOut).lockedUntilMillis)

            // code 5: auth failed with remaining_attempts
            server.enqueue(
                MockResponse().setBody(
                    """{"code":5,"msg":"用户名或密码错误","data":{"remaining_attempts":3,"lock_time_minutes":15}}""",
                ),
            )
            val code5 = client.portalLogin(apiClient, ctx, PortalAuthEndpoint.LOGIN, "20260001", "WrongPass")
            assertTrue(code5 is PortalLoginStep.LockedOut)
            val locked5 = code5 as PortalLoginStep.LockedOut
            assertEquals(3, locked5.remainingAttempts)
            assertTrue(locked5.reason.contains("3"))

            // code 8: no plan -> Failure (not LockedOut)
            server.enqueue(MockResponse().setBody("""{"code":8,"msg":"未订购套餐"}"""))
            val code8 = client.portalLogin(apiClient, ctx, PortalAuthEndpoint.LOGIN, "20260001", "Pass@1234#")
            assertTrue(code8 is PortalLoginStep.Failure)

            // unknown code with password keyword -> LockedOut
            server.enqueue(MockResponse().setBody("""{"code":99,"msg":"账号已停用"}"""))
            val code99 = client.portalLogin(apiClient, ctx, PortalAuthEndpoint.LOGIN, "20260001", "Pass@1234#")
            assertTrue(code99 is PortalLoginStep.LockedOut)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun portalLogout_sendsFormEncodedBody() {
        val server = MockWebServer()
        server.start()
        try {
            val base = server.url("/").toString().trimEnd('/')
            val (_, apiClient) = testClients()
            val client = RaasCampusNetClient()

            server.enqueue(MockResponse().setBody("""{"code":0,"msg":"下线成功"}"""))
            val result = client.portalLogout(
                apiClient,
                PortalContext(gatewayBaseUrl = base, ip = "10.2.0.10", mac = "00:11:22:33:44:55", vlan = "0.0"),
            )
            assertTrue(result.isSuccess)
            val req = server.takeRequest()
            assertEquals("POST", req.method)
            assertEquals("/api/public/auth/logout", req.requestUrl?.encodedPath)
            val body = req.body.readUtf8()
            assertTrue(body.contains("ip=10.2.0.10"))
            assertTrue(body.contains("vlan=0.0"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun ucenter_loginAndRawAuthorizationHeaderAndCaptchaLockoutGuards() {
        val server = MockWebServer()
        server.start()
        try {
            val base = server.url("/").toString().trimEnd('/')
            val (_, apiClient) = testClients()
            val fixedNow = 1_700_000_000_000L
            val client = RaasCampusNetClient(clock = { fixedNow })

            // 1. Captcha required -> abort without calling local_login
            server.enqueue(
                MockResponse().setBody(
                    """{"code":0,"data":{"login_lock_time":0,"login_code":1,"login_nonce":"n1","org_id":1}}""",
                ),
            )
            val captcha = client.ucenterLocalLogin(apiClient, base, "20260001", "Pass@1234#")
            assertTrue(captcha is UcenterLoginOutcome.CaptchaRequired)
            assertEquals(1, server.requestCount)
            server.takeRequest()

            // 2. Locked env -> abort without calling local_login
            server.enqueue(
                MockResponse().setBody(
                    """{"code":0,"data":{"login_lock_time":120,"login_code":0,"login_nonce":"n2","org_id":1}}""",
                ),
            )
            val locked = client.ucenterLocalLogin(apiClient, base, "20260001", "Pass@1234#")
            assertTrue(locked is UcenterLoginOutcome.LockedOut)
            assertEquals(fixedNow + 120_000L, (locked as UcenterLoginOutcome.LockedOut).lockedUntilMillis)
            server.takeRequest()

            // 3. Normal v2 login -> returns raw token, used WITHOUT Bearer prefix
            server.enqueue(
                MockResponse().setBody(
                    """{"code":0,"data":{"login_lock_time":0,"login_code":0,"login_nonce":"nonce42","org_id":"7"}}""",
                ),
            )
            server.enqueue(
                MockResponse().setBody("""{"code":0,"data":{"token":"raw_ucenter_token_xyz"}}"""),
            )
            val loginOk = client.ucenterLocalLogin(apiClient, base, "20260001", "Pass@1234#")
            assertTrue(loginOk is UcenterLoginOutcome.Success)
            assertEquals("raw_ucenter_token_xyz", (loginOk as UcenterLoginOutcome.Success).token)
            server.takeRequest() // load_login_env
            val loginReq = server.takeRequest()
            assertEquals("/api/ucenter/public/local_login", loginReq.requestUrl?.encodedPath)
            val loginBody = loginReq.body.readUtf8()
            assertTrue(loginBody.contains("username=v2%3A"))
            assertTrue(loginBody.contains("password=v2%3A"))
            assertTrue(loginBody.contains("org_id=7"))
            assertTrue(loginBody.contains("login_nonce=nonce42"))

            // 4. Authenticated ucenter call uses raw Authorization header (NO Bearer prefix)
            server.enqueue(
                MockResponse().setBody(
                    """{"code":0,"data":{"total":1,"list":[{"session_id":"s1","user_ip":"10.2.0.10","mac":"00:11:22:33:44:55","device":"Android","devtype_text":"手机","elapsed":"01:20:00","start_time":"2026-12-24 08:00:00","total_traffic":1048576,"total_traffic_text":"1.00 MB","tx":262144,"rx":786432,"tx_text":"256.0 KB","rx_text":"768.0 KB","is_current":true,"pxy":"13800000001","isp_id":2}]}}""",
                ),
            )
            val listOutcome = client.fetchOnlineDevices(apiClient, base, "raw_ucenter_token_xyz")
            assertTrue(listOutcome is UcenterCallOutcome.Success)
            val listReq = server.takeRequest()
            assertEquals("raw_ucenter_token_xyz", listReq.getHeader("Authorization"))
            assertFalse(listReq.getHeader("Authorization").orEmpty().startsWith("Bearer "))
            assertEquals("ch", listReq.getHeader("Language"))
            val device = (listOutcome as UcenterCallOutcome.Success).value.devices.first()
            assertEquals("s1", device.sessionId)
            assertTrue(device.isCurrent)
            assertEquals(1_048_576L, device.totalTrafficBytes)

            // 5. code == 403 maps to Unauthorized
            server.enqueue(MockResponse().setBody("""{"code":403,"msg":"token expired"}"""))
            val unauth = client.fetchUcenterInfoOnlineCount(apiClient, base, "expired_token")
            assertTrue(unauth is UcenterCallOutcome.Unauthorized)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun aggregateTraffic_deduplicatesBySessionIdAndFiltersCurrentMonth() {
        val onlineDevices = listOf(
            CampusNetOnlineDevice(
                sessionId = "sid_cur",
                userIp = "10.2.0.10",
                mac = "00:11:22:33:44:55",
                device = "Phone",
                devTypeText = "手机",
                elapsed = "02:00:00",
                startTime = "2026-12-24 10:00:00",
                totalTrafficBytes = 500L,
                totalTrafficText = "500 B",
                txBytes = 100L,
                rxBytes = 400L,
                txText = "100 B",
                rxText = "400 B",
                isCurrent = true,
                proxyAccount = "",
                ispId = 1,
            ),
            CampusNetOnlineDevice(
                sessionId = "sid_laptop",
                userIp = "10.2.0.11",
                mac = "00:11:22:33:44:66",
                device = "Laptop",
                devTypeText = "电脑",
                elapsed = "01:00:00",
                startTime = "2026-12-24 11:00:00",
                totalTrafficBytes = 200L,
                totalTrafficText = "200 B",
                txBytes = 50L,
                rxBytes = 150L,
                txText = "50 B",
                rxText = "150 B",
                isCurrent = false,
                proxyAccount = "",
                ispId = 1,
            ),
        )
        val logs = listOf(
            // 与在线设备 sid_cur 重复且流量更小，应按 max(300, 500) = 500 计一次
            CampusNetAuthLogItem(
                id = 1L,
                sessionId = "sid_cur",
                ip = "10.2.0.10",
                device = "Phone",
                ispName = "联通",
                startTime = "2026-12-24 10:00:00",
                endTime = "",
                sessionTimeSeconds = 7200L,
                sessionTimeText = "2h",
                totalTrafficBytes = 300L,
                totalTrafficText = "300 B",
                termDisplay = "手机",
            ),
            // 本月历史会话
            CampusNetAuthLogItem(
                id = 2L,
                sessionId = "sid_dec_old",
                ip = "10.2.0.10",
                device = "Phone",
                ispName = "联通",
                startTime = "2026-12-10 08:00:00",
                endTime = "2026-12-10 12:00:00",
                sessionTimeSeconds = 14400L,
                sessionTimeText = "4h",
                totalTrafficBytes = 1_000L,
                totalTrafficText = "1000 B",
                termDisplay = "手机",
            ),
            // 上个月（仍在近 30 天内，但不属于 2026-12 本月）
            CampusNetAuthLogItem(
                id = 3L,
                sessionId = "sid_nov",
                ip = "10.2.0.10",
                device = "Phone",
                ispName = "联通",
                startTime = "2026-11-28 08:00:00",
                endTime = "2026-11-28 09:00:00",
                sessionTimeSeconds = 3600L,
                sessionTimeText = "1h",
                totalTrafficBytes = 4_000L,
                totalTrafficText = "4000 B",
                termDisplay = "手机",
            ),
        )

        val summary = RaasCampusNetClient.aggregateTraffic(
            onlineDevices = onlineDevices,
            logs = logs,
            currentMonth = YearMonth.of(2026, 12),
        )

        assertEquals(500L, summary.currentSessionBytes)
        // 本月：sid_cur(500) + sid_laptop(200) + sid_dec_old(1000) = 1700
        assertEquals(1_700L, summary.monthBytes)
        // 近 30 天：1700 + sid_nov(4000) = 5700
        assertEquals(5_700L, summary.last30DaysBytes)
    }

    @Test
    fun formatTrafficBytes_formatsReadableUnits() {
        assertEquals("0 B", formatTrafficBytes(0L))
        assertEquals("0 B", formatTrafficBytes(-10L))
        assertEquals("512 B", formatTrafficBytes(512L))
        assertEquals("1.5 KB", formatTrafficBytes(1536L))
        assertEquals("2.00 MB", formatTrafficBytes(2L * 1024L * 1024L))
        assertEquals("1.50 GB", formatTrafficBytes((1.5 * 1024 * 1024 * 1024).toLong()))
        assertNull(RaasCampusNetClient.extractHtmlRedirectUrl("<html>no redirect</html>"))
    }
}
