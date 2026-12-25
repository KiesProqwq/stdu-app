package top.kiespro.stdu.data.campusnet

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.YearMonth
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class CampusNetRepositoryTest {

    private class FakeNetworkProvider(
        var wifiActive: Boolean = true,
        var captiveQuick: Boolean = false,
        val reportCalls: AtomicInteger = AtomicInteger(0),
    ) : CampusNetNetworkProvider {
        private val probeClient = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).build()
        private val apiClient = OkHttpClient.Builder().followRedirects(true).build()

        override fun hasActiveWifi(): Boolean = wifiActive
        override fun isWifiCaptivePortalQuick(): Boolean = wifiActive && captiveQuick
        override fun bindWifiClients(): BoundCampusNetClients? = if (!wifiActive) {
            null
        } else {
            BoundCampusNetClients(
                probeClient = probeClient,
                apiClient = apiClient,
                reportConnected = { reportCalls.incrementAndGet() },
            )
        }
    }

    private fun encryptedStore(dir: File): CampusNetStore = CampusNetStore(
        directory = dir,
        encryptSecret = { Base64.getEncoder().encodeToString(it.toByteArray(Charsets.UTF_8)) },
        decryptSecret = { String(Base64.getDecoder().decode(it), Charsets.UTF_8) },
    )

    @Test
    fun store_encryptsCustomPasswordAndTokenAndPersistsSnapshot() {
        val dir = Files.createTempDirectory("campus_net_store_test").toFile()
        try {
            val store = encryptedStore(dir)
            store.saveConfig(
                CampusNetConfig(
                    customAccount = "20260001",
                    gatewayBaseUrl = "192.168.252.210:8080/",
                ),
            )
            store.saveCustomPassword("SecretPass!9")
            store.saveUcenterToken("tok_secret_77")

            val rawText = File(dir, "campus_net_config.json").readText()
            assertFalse(rawText.contains("SecretPass!9"))
            assertFalse(rawText.contains("tok_secret_77"))
            assertTrue(rawText.contains(CampusNetStore.ENCRYPTED_PREFIX))

            val loadedCfg = store.loadConfig()
            assertTrue(loadedCfg.hasCustomPassword)
            assertEquals("http://192.168.252.210:8080", loadedCfg.gatewayBaseUrl)
            assertEquals("SecretPass!9", store.loadCustomPassword())
            assertEquals("tok_secret_77", store.loadUcenterToken())

            val snap = CampusNetSnapshot(
                status = CampusNetConnectionStatus.ONLINE,
                username = "20260001",
                currentIp = "10.2.0.10",
                monthTrafficBytes = 123_456L,
                ucenterAvailable = true,
                fetchedAtMillis = 9999L,
            )
            store.saveSnapshot(snap)
            assertEquals(snap, store.loadSnapshot())

            // Keystore 损坏时安全返回 null，不崩溃
            val broken = CampusNetStore(
                directory = dir,
                encryptSecret = { throw IllegalStateException("keystore broken") },
                decryptSecret = { throw IllegalStateException("keystore broken") },
            )
            assertNull(broken.loadCustomPassword())
            assertEquals("", broken.loadUcenterToken())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun login_autoSelectsSingleRadiusProxyReportsConnectivityAndFetchesUcenter() = runBlocking {
        val dir = Files.createTempDirectory("campus_net_repo_login").toFile()
        val server = MockWebServer()
        server.start()
        try {
            val base = server.url("/").toString().trimEnd('/')
            val store = encryptedStore(dir)
            val net = FakeNetworkProvider(wifiActive = true, captiveQuick = true)
            val now = AtomicLong(1_700_000_000_000L)
            val repo = CampusNetRepository(
                store = store,
                networkProvider = net,
                client = RaasCampusNetClient(probeUrl = "$base/generate_204", clock = now::get),
                clock = now::get,
                yearMonthProvider = { YearMonth.of(2026, 12) },
            )
            repo.saveCredentials("20260001", "Pass@1234#", base)

            // 1. probe -> 302 captive portal
            server.enqueue(
                MockResponse().setResponseCode(302)
                    .addHeader("Location", "$base?wlanuserip=10.2.0.10&clientmac=00:11:22:33:44:55&vlan=0.0"),
            )
            // 2. /api/public/auth/login -> code 2 with single RADIUS proxy
            server.enqueue(
                MockResponse().setBody(
                    """{"code":2,"data":[{"id":77,"pxyacct":"13800000001","isp_name":"联通","enable":1}]}""",
                ),
            )
            // 3. /api/public/auth/radius_proxy -> code 0 success
            server.enqueue(MockResponse().setBody("""{"code":0,"msg":"认证成功"}"""))
            // 4. /api/public/index/conf -> online with ucenter_token
            server.enqueue(
                MockResponse().setBody(
                    """{"code":0,"data":{"stats":{"online":true,"username":"20260001","ip":"10.2.0.10","start_time":"2026-12-24 10:00:00","ucenter_token":"tok_ok"}}}""",
                ),
            )
            // 5. UCenter online/list, info/get, pxyacct/list, auth_log/list
            server.enqueue(
                MockResponse().setBody(
                    """{"code":0,"data":{"total":1,"list":[{"session_id":"sid1","user_ip":"10.2.0.10","mac":"00:11:22:33:44:55","device":"Phone","devtype_text":"手机","elapsed":"00:05:00","start_time":"2026-12-24 10:00:00","total_traffic":2048,"total_traffic_text":"2.0 KB","tx":512,"rx":1536,"tx_text":"512 B","rx_text":"1.5 KB","is_current":true,"pxy":"13800000001","isp_id":2}]}}""",
                ),
            )
            server.enqueue(MockResponse().setBody("""{"code":0,"data":{"online":1}}"""))
            server.enqueue(
                MockResponse().setBody(
                    """{"code":0,"data":{"list":[{"id":77,"isp_id":2,"isp_name":"联通","pxyacct":"13800000001","enable":1,"success_count":5,"failed_count":0,"total_count":5}]}}""",
                ),
            )
            server.enqueue(
                MockResponse().setBody(
                    """{"code":0,"data":{"list":[{"id":1,"sid":"sid1","ip":"10.2.0.10","device":"Phone","isp_name":"联通","start_time_formatted":"2026-12-24 10:00:00","end_time_formatted":"","session_time":300,"session_time_formatted":"5m","total_traffic":1024,"total_traffic_formatted":"1.0 KB","term_display":"手机"}]}}""",
                ),
            )

            val result = repo.login()
            assertTrue(result is CampusNetAuthResult.Success)
            val snap = (result as CampusNetAuthResult.Success).snapshot
            assertEquals(CampusNetConnectionStatus.ONLINE, snap.status)
            assertEquals("10.2.0.10", snap.currentIp)
            assertEquals("联通", snap.carrierName)
            assertEquals(2048L, snap.currentSessionTrafficBytes)
            assertEquals(2048L, snap.monthTrafficBytes)
            assertTrue(snap.ucenterAvailable)
            assertEquals(1, net.reportCalls.get())

            // 验证选线请求确实命中 /api/public/auth/radius_proxy 且带上 id=77
            server.takeRequest() // probe
            assertEquals("/api/public/auth/login", server.takeRequest().requestUrl?.encodedPath)
            val proxyReq = server.takeRequest()
            assertEquals("/api/public/auth/radius_proxy", proxyReq.requestUrl?.encodedPath)
            assertEquals("77", proxyReq.requestUrl?.queryParameter("id"))
        } finally {
            server.shutdown()
            dir.deleteRecursively()
        }
    }

    @Test
    fun login_multipleOptionsReturnsNeedSelectionAndRespectsPreferredProxyId() = runBlocking {
        val dir = Files.createTempDirectory("campus_net_repo_sel").toFile()
        val server = MockWebServer()
        server.start()
        try {
            val base = server.url("/").toString().trimEnd('/')
            val store = encryptedStore(dir)
            val net = FakeNetworkProvider(wifiActive = true)
            val repo = CampusNetRepository(
                store = store,
                networkProvider = net,
                client = RaasCampusNetClient(probeUrl = "$base/generate_204"),
            )
            repo.saveCredentials("20260001", "Pass@1234#", base)

            // 首次登录：多线路 -> 返回 NeedSelection
            server.enqueue(
                MockResponse().setResponseCode(302)
                    .addHeader("Location", "$base?wlanuserip=10.2.0.12&vlan=0.0"),
            )
            server.enqueue(
                MockResponse().setBody(
                    """{"code":2,"data":[{"id":"101","pxyacct":"acct1","isp_name":"联通","enable":1},{"id":"102","pxyacct":"acct2","isp_name":"电信","enable":1}]}""",
                ),
            )
            val first = repo.login()
            assertTrue(first is CampusNetAuthResult.NeedSelection)
            val needSel = first as CampusNetAuthResult.NeedSelection
            assertEquals(CampusNetSelectionType.RADIUS_PROXY, needSel.type)
            assertEquals(2, needSel.options.size)

            // 保存首选线路并显式选线完成登录
            repo.savePreferredProxyId("102")
            server.enqueue(MockResponse().setBody("""{"code":0,"msg":"登录成功"}"""))
            server.enqueue(
                MockResponse().setBody("""{"code":0,"data":{"stats":{"online":true,"username":"20260001","ip":"10.2.0.12"}}}"""),
            )
            // UCenter env captcha -> 跳过 ucenter 登录，但整体登录仍成功
            server.enqueue(
                MockResponse().setBody("""{"code":0,"data":{"login_lock_time":0,"login_code":1,"login_nonce":"x","org_id":1}}"""),
            )

            val second = repo.login(selectedOptionId = "102", selectionType = CampusNetSelectionType.RADIUS_PROXY)
            assertTrue(second is CampusNetAuthResult.Success)
            server.takeRequest() // probe
            server.takeRequest() // login
            val selectedReq = server.takeRequest()
            assertEquals("/api/public/auth/radius_proxy", selectedReq.requestUrl?.encodedPath)
            assertEquals("102", selectedReq.requestUrl?.queryParameter("id"))
        } finally {
            server.shutdown()
            dir.deleteRecursively()
        }
    }

    @Test
    fun antiLockout_blocksRetriesAfterCode5AndCode4UntilConfirmedOrCredentialsUpdated() = runBlocking {
        val dir = Files.createTempDirectory("campus_net_repo_lock").toFile()
        val server = MockWebServer()
        server.start()
        try {
            val base = server.url("/").toString().trimEnd('/')
            val store = encryptedStore(dir)
            val net = FakeNetworkProvider(wifiActive = true)
            val now = AtomicLong(1_700_000_000_000L)
            val repo = CampusNetRepository(
                store = store,
                networkProvider = net,
                client = RaasCampusNetClient(probeUrl = "$base/generate_204", clock = now::get),
                clock = now::get,
            )
            repo.saveCredentials("20260001", "WrongPass", base)

            // 1. code 5 -> 设置 needsCredentialConfirm = true
            server.enqueue(
                MockResponse().setResponseCode(302).addHeader("Location", "$base?wlanuserip=10.2.0.10&vlan=0.0"),
            )
            server.enqueue(
                MockResponse().setBody("""{"code":5,"msg":"密码错误","data":{"remaining_attempts":4,"lock_time_minutes":10}}"""),
            )
            val r1 = repo.login()
            assertTrue(r1 is CampusNetAuthResult.LockedOut)
            assertEquals(4, (r1 as CampusNetAuthResult.LockedOut).remainingAttempts)
            assertTrue(repo.configFlow.value.needsCredentialConfirm)
            val requestsAfterCode5 = server.requestCount

            // 2. 未确认时再次调用 login() -> 零网络请求直接拦截
            val blocked = repo.login(userConfirmedUnlock = false)
            assertTrue(blocked is CampusNetAuthResult.LockedOut)
            assertEquals(requestsAfterCode5, server.requestCount)

            // 3. 用户确认后触发 code 4 (ttl = 120s) -> 冷却期内即便 userConfirmedUnlock=true 也拦截
            server.enqueue(
                MockResponse().setResponseCode(302).addHeader("Location", "$base?wlanuserip=10.2.0.10&vlan=0.0"),
            )
            server.enqueue(MockResponse().setBody("""{"code":4,"msg":"已锁定","data":{"ttl":120}}"""))
            val r2 = repo.login(userConfirmedUnlock = true)
            assertTrue(r2 is CampusNetAuthResult.LockedOut)
            assertEquals(now.get() + 120_000L, repo.configFlow.value.lockedUntilMillis)
            val requestsAfterCode4 = server.requestCount

            val blockedCooldown = repo.login(userConfirmedUnlock = true)
            assertTrue(blockedCooldown is CampusNetAuthResult.LockedOut)
            assertEquals(requestsAfterCode4, server.requestCount)

            // 4. 更新账号密码会清除锁定状态，且不传新密码仅修改网关时保留已有密码
            repo.saveCredentials("20260002", "NewPass@1", base)
            assertFalse(repo.configFlow.value.needsCredentialConfirm)
            assertEquals(0L, repo.configFlow.value.lockedUntilMillis)
            assertEquals("", repo.configFlow.value.lockoutReason)
            assertTrue(repo.configFlow.value.hasCustomPassword)

            repo.saveCredentials("20260002", null, base)
            assertTrue(repo.configFlow.value.hasCustomPassword)
            assertEquals("NewPass@1", store.loadCustomPassword())
        } finally {
            server.shutdown()
            dir.deleteRecursively()
        }
    }

    @Test
    fun ucenter403_refreshesTokenOnceForRefreshAndKickAndPreservesOfflineCache() = runBlocking {
        val dir = Files.createTempDirectory("campus_net_repo_ucenter").toFile()
        val server = MockWebServer()
        server.start()
        try {
            val base = server.url("/").toString().trimEnd('/')
            val store = encryptedStore(dir)
            val net = FakeNetworkProvider(wifiActive = true)
            val repo = CampusNetRepository(
                store = store,
                networkProvider = net,
                client = RaasCampusNetClient(probeUrl = "$base/generate_204"),
                yearMonthProvider = { YearMonth.of(2026, 12) },
            )
            repo.saveCredentials("20260001", "Pass@1234#", base)
            store.saveUcenterToken("stale_tok")

            // probe -> 204 + index/conf online (无 token，触发使用旧缓存 stale_tok)
            server.enqueue(MockResponse().setResponseCode(204))
            server.enqueue(
                MockResponse().setBody("""{"code":0,"data":{"stats":{"online":true,"username":"20260001","ip":"10.2.0.10"}}}"""),
            )
            // online/list 使用 stale_tok -> 403
            server.enqueue(MockResponse().setBody("""{"code":403,"msg":"expired"}"""))
            // 触发一次 UCenter local_login
            server.enqueue(
                MockResponse().setBody("""{"code":0,"data":{"login_lock_time":0,"login_code":0,"login_nonce":"nn","org_id":1}}"""),
            )
            server.enqueue(MockResponse().setBody("""{"code":0,"data":{"token":"fresh_tok"}}"""))
            // 重试拉取 4 个 UCenter 接口
            server.enqueue(
                MockResponse().setBody(
                    """{"code":0,"data":{"total":2,"list":[{"session_id":"sid_me","user_ip":"10.2.0.10","mac":"00:11:22:33:44:55","device":"Phone","devtype_text":"手机","elapsed":"10m","start_time":"2026-12-24 10:00:00","total_traffic":4096,"total_traffic_text":"4.0 KB","tx":1024,"rx":3072,"tx_text":"1.0 KB","rx_text":"3.0 KB","is_current":true,"pxy":"","isp_id":1},{"session_id":"sid_other","user_ip":"10.2.0.20","mac":"00:11:22:33:44:99","device":"PC","devtype_text":"电脑","elapsed":"1h","start_time":"2026-12-24 09:00:00","total_traffic":8192,"total_traffic_text":"8.0 KB","tx":2048,"rx":6144,"tx_text":"2.0 KB","rx_text":"6.0 KB","is_current":false,"pxy":"","isp_id":1}]}}""",
                ),
            )
            server.enqueue(MockResponse().setBody("""{"code":0,"data":{"online":2}}"""))
            server.enqueue(MockResponse().setBody("""{"code":0,"data":{"list":[]}}"""))
            server.enqueue(MockResponse().setBody("""{"code":0,"data":{"list":[]}}"""))

            val snap = repo.probeAndRefresh(fetchUcenter = true)
            assertEquals(CampusNetConnectionStatus.ONLINE, snap.status)
            assertTrue(snap.ucenterAvailable)
            assertEquals(2, snap.onlineCount)
            assertEquals(12_288L, snap.monthTrafficBytes)
            assertEquals("fresh_tok", store.loadUcenterToken())

            // 踢下线另一台设备
            server.enqueue(MockResponse().setBody("""{"code":0,"msg":"已踢下线"}"""))
            // kick 后自动刷新一次状态
            server.enqueue(MockResponse().setResponseCode(204))
            server.enqueue(
                MockResponse().setBody("""{"code":0,"data":{"stats":{"online":true,"username":"20260001","ip":"10.2.0.10","ucenter_token":"fresh_tok"}}}"""),
            )
            server.enqueue(
                MockResponse().setBody(
                    """{"code":0,"data":{"total":1,"list":[{"session_id":"sid_me","user_ip":"10.2.0.10","mac":"00:11:22:33:44:55","device":"Phone","devtype_text":"手机","elapsed":"11m","start_time":"2026-12-24 10:00:00","total_traffic":4096,"total_traffic_text":"4.0 KB","tx":1024,"rx":3072,"tx_text":"1.0 KB","rx_text":"3.0 KB","is_current":true,"pxy":"","isp_id":1}]}}""",
                ),
            )
            server.enqueue(MockResponse().setBody("""{"code":0,"data":{"online":1}}"""))
            server.enqueue(MockResponse().setBody("""{"code":0,"data":{"list":[]}}"""))
            server.enqueue(MockResponse().setBody("""{"code":0,"data":{"list":[]}}"""))

            val kickRes = repo.kickDevice("sid_other")
            assertTrue(kickRes.isSuccess)
            assertEquals(1, repo.snapshotFlow.value?.onlineCount)

            // 断开 Wi-Fi 时保留离线历史流量快照
            net.wifiActive = false
            val offlineSnap = repo.probeAndRefresh()
            assertEquals(CampusNetConnectionStatus.NO_WIFI, offlineSnap.status)
            assertFalse(offlineSnap.ucenterAvailable)
            assertNotNull(repo.snapshotFlow.value)
            assertEquals(4096L, offlineSnap.monthTrafficBytes)
        } finally {
            server.shutdown()
            dir.deleteRecursively()
        }
    }

    @Test
    fun login_missingCredentialsReturnsNeedCredentialsAndLogoutClearsToken() = runBlocking {
        val dir = Files.createTempDirectory("campus_net_repo_creds").toFile()
        val server = MockWebServer()
        server.start()
        try {
            val base = server.url("/").toString().trimEnd('/')
            val store = encryptedStore(dir)
            val net = FakeNetworkProvider(wifiActive = true)
            val repo = CampusNetRepository(
                store = store,
                networkProvider = net,
                client = RaasCampusNetClient(probeUrl = "$base/generate_204"),
            )
            repo.saveCredentials("", null, base)

            val needCreds = repo.login()
            assertTrue(needCreds is CampusNetAuthResult.NeedCredentials)
            assertEquals("请先设置校园网账号和密码", (needCreds as CampusNetAuthResult.NeedCredentials).reason)

            // 仅填账号不填密码也返回 NeedCredentials
            repo.saveCredentials("20260001", null, base)
            val missingPwd = repo.login()
            assertTrue(missingPwd is CampusNetAuthResult.NeedCredentials)

            // logoutCurrent 会先补查 conf 获取 ip 再执行 POST /api/public/auth/logout，并清空本地 UCenter 令牌
            store.saveUcenterToken("tok_before_logout")
            assertEquals("tok_before_logout", store.loadUcenterToken())
            server.enqueue(
                MockResponse().setBody("""{"code":0,"data":{"stats":{"online":true,"ip":"10.2.0.15"}}}"""),
            )
            server.enqueue(MockResponse().setBody("""{"code":0,"msg":"已下线"}"""))
            val logoutRes = repo.logoutCurrent()
            assertTrue(logoutRes.isSuccess)
            assertEquals("", store.loadUcenterToken())
            assertEquals(CampusNetConnectionStatus.CAPTIVE_PORTAL, repo.snapshotFlow.value?.status)
        } finally {
            server.shutdown()
            dir.deleteRecursively()
        }
    }

    @Test
    fun store_loadsLegacyJsonWithRemovedFieldAndUpdatePasswordOverwritesAndClearsLockout() = runBlocking {
        val dir = Files.createTempDirectory("campus_net_legacy_json").toFile()
        try {
            val encodedOld = CampusNetStore.ENCRYPTED_PREFIX +
                Base64.getEncoder().encodeToString("OldPass@1".toByteArray(Charsets.UTF_8))
            val encodedTok = CampusNetStore.ENCRYPTED_PREFIX +
                Base64.getEncoder().encodeToString("old_ucenter_tok".toByteArray(Charsets.UTF_8))
            File(dir, "campus_net_config.json").writeText(
                """
                {
                  "customAccount": "20260009",
                  "useAcademicCredentials": true,
                  "customPasswordEnc": "$encodedOld",
                  "gatewayBaseUrl": "http://192.168.252.210:8080",
                  "preferredProxyId": "101",
                  "lockedUntilMillis": 1999999999999,
                  "needsCredentialConfirm": true,
                  "lockoutReason": "密码错误",
                  "ucenterTokenEnc": "$encodedTok"
                }
                """.trimIndent(),
            )

            val store = encryptedStore(dir)
            val loaded = store.loadConfig()
            assertEquals("20260009", loaded.customAccount)
            assertTrue(loaded.hasCustomPassword)
            assertEquals("http://192.168.252.210:8080", loaded.gatewayBaseUrl)
            assertEquals("101", loaded.preferredProxyId)
            assertEquals(1999999999999L, loaded.lockedUntilMillis)
            assertTrue(loaded.needsCredentialConfirm)
            assertEquals("密码错误", loaded.lockoutReason)
            assertEquals("OldPass@1", store.loadCustomPassword())
            assertEquals("old_ucenter_tok", store.loadUcenterToken())

            // 仅修改网关（账号与密码均未变）保留原密码与锁定状态
            val repo = CampusNetRepository(
                store = store,
                networkProvider = FakeNetworkProvider(wifiActive = true),
            )
            repo.saveCredentials("20260009", null, "http://192.168.252.211:8080")
            assertEquals("OldPass@1", store.loadCustomPassword())
            assertEquals("http://192.168.252.211:8080", repo.configFlow.value.gatewayBaseUrl)
            assertTrue(repo.configFlow.value.needsCredentialConfirm)
            assertEquals(1999999999999L, repo.configFlow.value.lockedUntilMillis)

            // 修改密码会覆盖本地加密密码、清空 UCenter 令牌并解除锁定状态
            repo.saveCredentials("20260009", "UpdatedPass@2", "http://192.168.252.210:8080")
            assertEquals("UpdatedPass@2", store.loadCustomPassword())
            assertEquals("", store.loadUcenterToken())
            assertTrue(repo.configFlow.value.hasCustomPassword)
            assertEquals(0L, repo.configFlow.value.lockedUntilMillis)
            assertFalse(repo.configFlow.value.needsCredentialConfirm)
            assertEquals("", repo.configFlow.value.lockoutReason)

            // 更换账号且未传新密码时清空旧密码，防止错用旧密码登录新账号
            repo.saveCredentials("20260010", null, "http://192.168.252.210:8080")
            assertEquals("20260010", repo.configFlow.value.customAccount)
            assertFalse(repo.configFlow.value.hasCustomPassword)
            assertNull(store.loadCustomPassword())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun captivePortalClearsOnlineDevices_transientUcenterFailureSkipsLogin_logoutBackfillsMac() = runBlocking {
        val dir = Files.createTempDirectory("campus_net_repo_edge").toFile()
        val server = MockWebServer()
        server.start()
        try {
            val base = server.url("/").toString().trimEnd('/')
            val store = encryptedStore(dir)
            val net = FakeNetworkProvider(wifiActive = true)
            val repo = CampusNetRepository(
                store = store,
                networkProvider = net,
                client = RaasCampusNetClient(probeUrl = "$base/generate_204"),
                yearMonthProvider = { YearMonth.of(2026, 12) },
            )
            repo.saveCredentials("20260001", "Pass@1234#", base)

            // 1. 204 + index/conf 在线（mac 为空），UCenter 返回当前设备 mac 与月流量
            server.enqueue(MockResponse().setResponseCode(204))
            server.enqueue(
                MockResponse().setBody("""{"code":0,"data":{"stats":{"online":true,"username":"20260001","ip":"10.2.0.30","ucenter_token":"tok_1"}}}"""),
            )
            server.enqueue(
                MockResponse().setBody(
                    """{"code":0,"data":{"total":1,"list":[{"session_id":"sid_30","user_ip":"10.2.0.30","mac":"aa:bb:cc:dd:ee:01","device":"Phone","devtype_text":"手机","elapsed":"5m","start_time":"2026-12-24 10:00:00","total_traffic":2048,"total_traffic_text":"2.0 KB","tx":512,"rx":1536,"tx_text":"512 B","rx_text":"1.5 KB","is_current":true,"pxy":"","isp_id":1}]}}""",
                ),
            )
            server.enqueue(MockResponse().setBody("""{"code":0,"data":{"online":1}}"""))
            server.enqueue(MockResponse().setBody("""{"code":0,"data":{"list":[]}}"""))
            server.enqueue(MockResponse().setBody("""{"code":0,"data":{"list":[]}}"""))

            val onlineSnap = repo.probeAndRefresh(fetchUcenter = true)
            assertEquals(1, onlineSnap.onlineDevices.size)
            assertEquals(2048L, onlineSnap.monthTrafficBytes)

            // 2. 瞬时 500 错误（非 401/403）不应触发 ucenterLocalLogin
            server.enqueue(MockResponse().setResponseCode(204))
            server.enqueue(
                MockResponse().setBody("""{"code":0,"data":{"stats":{"online":true,"username":"20260001","ip":"10.2.0.30","ucenter_token":"tok_1"}}}"""),
            )
            repeat(4) { server.enqueue(MockResponse().setResponseCode(500).setBody("""{"code":500,"msg":"busy"}""")) }
            val countBeforeTransient = server.requestCount
            val transientSnap = repo.probeAndRefresh(fetchUcenter = true)
            assertEquals(CampusNetConnectionStatus.ONLINE, transientSnap.status)
            assertFalse(transientSnap.ucenterAvailable)
            // 仅发出 probe + conf + 4 个 UCenter GET，总共 6 次，绝未触发 load_login_env / local_login
            assertEquals(countBeforeTransient + 6, server.requestCount)

            // 3. logoutCurrent 在 lastPortalContext 来自 204+conf（mac=""）时，仍从当前设备回填 mac
            server.enqueue(MockResponse().setBody("""{"code":0,"msg":"已下线"}"""))
            val logoutRes = repo.logoutCurrent()
            assertTrue(logoutRes.isSuccess)
            var lastLogoutBody = ""
            while (true) {
                val req = server.takeRequest(100, java.util.concurrent.TimeUnit.MILLISECONDS) ?: break
                if (req.requestUrl?.encodedPath == "/api/public/auth/logout") {
                    lastLogoutBody = req.body.readUtf8()
                }
            }
            assertTrue(lastLogoutBody.contains("ip=10.2.0.30"))
            assertTrue(lastLogoutBody.contains("mac=aa%3Abb%3Acc%3Add%3Aee%3A01"))

            // 4. 先恢复一个含 onlineDevices 的缓存快照，再切到 CaptivePortal -> 应清空 onlineDevices 且保留月流量
            store.saveSnapshot(onlineSnap)
            val repo2 = CampusNetRepository(
                store = store,
                networkProvider = net,
                client = RaasCampusNetClient(probeUrl = "$base/generate_204"),
            )
            repo2.saveCredentials("20260001", "Pass@1234#", base)
            server.enqueue(
                MockResponse().setResponseCode(302)
                    .addHeader("Location", "$base?wlanuserip=10.2.0.30&vlan=0.0"),
            )
            val captiveSnap = repo2.probeAndRefresh(fetchUcenter = true)
            assertEquals(CampusNetConnectionStatus.CAPTIVE_PORTAL, captiveSnap.status)
            assertEquals(0, captiveSnap.onlineCount)
            assertTrue(captiveSnap.onlineDevices.isEmpty())
            assertEquals(2048L, captiveSnap.monthTrafficBytes)
        } finally {
            server.shutdown()
            dir.deleteRecursively()
        }
    }
}
