package top.kiespro.stdu.ui.laundry

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import top.kiespro.stdu.data.laundry.YiheAccount
import top.kiespro.stdu.data.laundry.YiheDevice
import top.kiespro.stdu.data.laundry.YiheDeviceStatus
import top.kiespro.stdu.data.laundry.YiheMode
import top.kiespro.stdu.data.laundry.YiheOrderResult
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class LaundryViewModelTest {

    private val mode = YiheMode(chooseIdx = 3, label = "标准洗", priceLi = 2600)

    private fun device(mac: String, name: String = mac, txTypeId: Int = 2) = YiheDevice(
        devMac = mac,
        devId = 1001,
        ispId = 1999,
        ispName = "石家庄铁道大学",
        areaName = "5号楼",
        devName = name,
        txTypeId = txTypeId,
        devPicId = 4,
        modeId = 7,
        modes = listOf(mode),
    )

    private fun account(phone: String = "13800138000", balanceLi: Int = 5000, ispId: Int = 1999) = YiheAccount(
        phone = phone,
        accId = 888,
        ispId = ispId,
        balanceLi = balanceLi,
    )

    private fun status(
        mac: String,
        online: Boolean = true,
        useId: Int = 0,
        onLineDt: String = "2026-12-11 15:00:00",
        lastAccId: String = "0",
    ) = YiheDeviceStatus(
        devId = "1001",
        devMac = mac,
        isUse = true,
        online = online,
        useId = useId,
        useDesc = if (useId == 0) "空闲" else "使用中",
        errId = 0,
        errDesc = "",
        onLineDt = onLineDt,
        lastXfDt = "",
        lastAccId = lastAccId,
    )

    private class FakeLaundryStore(
        initialAccount: YiheAccount? = null,
        initialDevices: List<YiheDevice> = emptyList(),
        initialNoticeDismissed: Boolean = false,
        initialLoginPromptDismissed: Boolean = false,
        private val hydrateGate: CountDownLatch? = null,
    ) : LaundryStoreGateway {
        @Volatile var account: YiheAccount? = initialAccount
        @Volatile var devices: List<YiheDevice> = initialDevices
        @Volatile var storedNoticeDismissed: Boolean = initialNoticeDismissed
        @Volatile var storedLoginPromptDismissed: Boolean = initialLoginPromptDismissed
        val hydrateEntered = CountDownLatch(1)

        override fun loadAccount(): YiheAccount? {
            hydrateEntered.countDown()
            hydrateGate?.await(5, TimeUnit.SECONDS)
            return account
        }

        override fun saveAccount(account: YiheAccount) {
            this.account = account
        }

        override fun clearAccount() {
            this.account = null
        }

        override fun isNoticeDismissed(): Boolean = storedNoticeDismissed

        override fun setNoticeDismissed(dismissed: Boolean) {
            storedNoticeDismissed = dismissed
        }

        override fun isLoginPromptDismissed(): Boolean = storedLoginPromptDismissed

        override fun setLoginPromptDismissed(dismissed: Boolean) {
            storedLoginPromptDismissed = dismissed
        }

        override fun loadDevices(): List<YiheDevice> = devices

        override fun saveDevices(devices: List<YiheDevice>) {
            this.devices = devices
        }
    }

    private open class FakeLaundryApi : LaundryApiGateway {
        val sendSmsCalls = AtomicInteger(0)
        val loginSmsCalls = AtomicInteger(0)
        val loginPwdCalls = AtomicInteger(0)
        val createOrderCalls = AtomicInteger(0)
        val downQueryCalls = AtomicInteger(0)
        val cancelOrderCalls = AtomicInteger(0)
        val stopOrderCalls = AtomicInteger(0)
        val getStatusCalls = AtomicInteger(0)
        val queryAccountCalls = AtomicInteger(0)
        @Volatile var lastLookupTel: String? = null

        var onGetDevParaByMac: suspend (String, String, Int) -> YiheDevice = { mac, _, _ ->
            YiheDevice(mac, 1001, 1999, "STDU", "5号楼", mac, 2, 4, 7, emptyList())
        }
        var onGetDeviceStatus: suspend (Int, String, String) -> YiheDeviceStatus = { _, mac, _ ->
            YiheDeviceStatus("1001", mac, true, true, 0, "空闲", 0, "", "2026-12-11 15:00:00", "", "0")
        }
        var onSendSmsCode: suspend (String) -> Unit = {}
        var onLoginBySms: suspend (String, String) -> YiheAccount = { phone, _ ->
            YiheAccount(phone, 888, 1999, 5000)
        }
        var onLoginByPassword: suspend (String, String) -> YiheAccount = { phone, _ ->
            YiheAccount(phone, 888, 1999, 5000)
        }
        var onQueryAccountInfo: suspend (String, Int, Int) -> YiheAccount = { phone, ispId, accId ->
            YiheAccount(phone, accId, ispId, 5000)
        }
        var onBindIsp: suspend (String, Int, Int) -> YiheAccount = { phone, ispId, accId ->
            YiheAccount(phone, accId, ispId, 5000)
        }
        var onCreateOrder: suspend (String, String, Int, Int, Int, Int) -> YiheOrderResult = { _, _, _, _, _, _ ->
            YiheOrderResult("ORDER-1")
        }
        var onDownQueryCmd: suspend (String, Int, Int, String) -> Unit = { _, _, _, _ -> }
        var onCancelOrder: suspend (String, String, Int, Int, String) -> Unit = { _, _, _, _, _ -> }
        var onStopOrder: suspend (String, String, Int, Int, String) -> Unit = { _, _, _, _, _ -> }

        override suspend fun getDevParaByMac(devMac: String, accTel: String, ispId: Int): YiheDevice {
            lastLookupTel = accTel
            return onGetDevParaByMac(devMac, accTel, ispId)
        }

        override suspend fun getDeviceStatus(ispId: Int, devMac: String, accTel: String): YiheDeviceStatus {
            getStatusCalls.incrementAndGet()
            return onGetDeviceStatus(ispId, devMac, accTel)
        }

        override suspend fun sendSmsCode(phone: String) {
            sendSmsCalls.incrementAndGet()
            onSendSmsCode(phone)
        }

        override suspend fun loginBySms(phone: String, code: String): YiheAccount {
            loginSmsCalls.incrementAndGet()
            return onLoginBySms(phone, code)
        }

        override suspend fun loginByPassword(phone: String, password: String): YiheAccount {
            loginPwdCalls.incrementAndGet()
            return onLoginByPassword(phone, password)
        }

        override suspend fun queryAccountInfo(phone: String, ispId: Int, accId: Int): YiheAccount {
            queryAccountCalls.incrementAndGet()
            return onQueryAccountInfo(phone, ispId, accId)
        }

        override suspend fun bindIsp(phone: String, ispId: Int, accId: Int): YiheAccount =
            onBindIsp(phone, ispId, accId)

        override suspend fun createOrder(
            phone: String,
            devMac: String,
            ispId: Int,
            accId: Int,
            devId: Int,
            chooseIdx: Int,
        ): YiheOrderResult {
            createOrderCalls.incrementAndGet()
            return onCreateOrder(phone, devMac, ispId, accId, devId, chooseIdx)
        }

        override suspend fun downQueryCmd(phone: String, ispId: Int, devId: Int, devMac: String) {
            downQueryCalls.incrementAndGet()
            onDownQueryCmd(phone, ispId, devId, devMac)
        }

        override suspend fun cancelOrder(phone: String, devMac: String, ispId: Int, devId: Int, orderId: String) {
            cancelOrderCalls.incrementAndGet()
            onCancelOrder(phone, devMac, ispId, devId, orderId)
        }

        override suspend fun stopOrder(phone: String, devMac: String, ispId: Int, devId: Int, orderId: String) {
            stopOrderCalls.incrementAndGet()
            onStopOrder(phone, devMac, ispId, devId, orderId)
        }
    }

    private fun newController(
        scope: CoroutineScope,
        store: FakeLaundryStore,
        api: FakeLaundryApi,
        smsCooldownSeconds: Int = 60,
        smsTickMs: Long = 1000L,
    ) = LaundryController(
        scope = scope,
        store = store,
        api = api,
        ioDispatcher = Dispatchers.IO,
        downQueryDelayMs = 1L,
        pollIntervalMs = 1L,
        smsCooldownSeconds = smsCooldownSeconds,
        smsTickMs = smsTickMs,
    )

    @Test
    fun earlyToggleFavoriteAndRemoveDeviceWaitForHydrationWithoutWipingPersistedFavorites() = runBlocking {
        val gate = CountDownLatch(1)
        val devA = device("YH2436000001", "一号机")
        val devB = device("YH2436000002", "二号机")
        val devC = device("YH2436000003", "三号机")
        val store = FakeLaundryStore(initialDevices = listOf(devA, devB), hydrateGate = gate)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val controller = newController(scope, store, FakeLaundryApi())
            assertTrue(store.hydrateEntered.await(3, TimeUnit.SECONDS))

            val addJob = controller.toggleFavorite(devC)
            val removeJob = controller.removeDevice(devA.devMac)
            gate.countDown()

            addJob.join()
            removeJob.join()

            assertEquals(listOf(devC.devMac, devB.devMac), controller.state.value.devices.map { it.devMac })
            assertEquals(listOf(devC.devMac, devB.devMac), store.devices.map { it.devMac })
        } finally {
            gate.countDown()
            scope.cancel()
        }
    }

    @Test
    fun earlyLookupAndStartDeviceAwaitHydratedAccountAndDevices() = runBlocking {
        val gate = CountDownLatch(1)
        val savedDev = device("YH2436000001", "已有洗衣机")
        val scannedDev = device("YH2436000009", "新扫码洗衣机")
        val acc = account(phone = "13900139000", balanceLi = 5000)
        val store = FakeLaundryStore(initialAccount = acc, initialDevices = listOf(savedDev), hydrateGate = gate)
        val api = FakeLaundryApi().apply {
            onGetDevParaByMac = { _, _, _ -> scannedDev }
            val calls = AtomicInteger(0)
            onGetDeviceStatus = { _, mac, _ ->
                if (calls.getAndIncrement() == 0) {
                    status(mac, onLineDt = "2026-12-11 15:00:00")
                } else {
                    status(mac, useId = 1, onLineDt = "2026-12-11 15:00:05", lastAccId = acc.accId.toString())
                }
            }
            onQueryAccountInfo = { _, _, _ -> acc.copy(balanceLi = 2400) }
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val controller = newController(scope, store, api)
            assertTrue(store.hydrateEntered.await(3, TimeUnit.SECONDS))

            val lookupJob = controller.lookupAndOpen(scannedDev.devMac, saveAsFavorite = true)
            assertNotNull(lookupJob)
            gate.countDown()
            lookupJob!!.join()

            assertEquals("13900139000", api.lastLookupTel)
            assertEquals(listOf(scannedDev.devMac, savedDev.devMac), store.devices.map { it.devMac })

            // Also verify startDevice awaits hydration before checking account
            val gate2 = CountDownLatch(1)
            try {
                val store2 = FakeLaundryStore(initialAccount = acc, hydrateGate = gate2)
                val api2 = FakeLaundryApi().apply {
                    val calls = AtomicInteger(0)
                    onGetDeviceStatus = { _, mac, _ ->
                        if (calls.getAndIncrement() == 0) {
                            status(mac, onLineDt = "2026-12-11 15:00:00")
                        } else {
                            status(mac, useId = 1, onLineDt = "2026-12-11 15:00:08", lastAccId = acc.accId.toString())
                        }
                    }
                    onQueryAccountInfo = { _, _, _ -> acc }
                }
                val controller2 = newController(scope, store2, api2)
                assertTrue(store2.hydrateEntered.await(3, TimeUnit.SECONDS))

                val startJob = controller2.startDevice(scannedDev, mode)
                assertNotNull(startJob)
                gate2.countDown()
                startJob!!.join()

                assertEquals(1, api2.createOrderCalls.get())
                assertFalse(controller2.state.value.error)
                assertFalse(controller2.state.value.busy)
            } finally {
                gate2.countDown()
            }
        } finally {
            gate.countDown()
            scope.cancel()
        }
    }

    @Test
    fun earlyLogoutAndRestorePromptsAreNotOverwrittenByHydration() = runBlocking {
        val gate = CountDownLatch(1)
        val store = FakeLaundryStore(
            initialAccount = account(),
            initialNoticeDismissed = true,
            initialLoginPromptDismissed = true,
            hydrateGate = gate,
        )
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val controller = newController(scope, store, FakeLaundryApi())
            assertTrue(store.hydrateEntered.await(3, TimeUnit.SECONDS))

            val logoutJob = controller.logout()
            val restoreJob = controller.restorePrompts()
            assertNotNull(logoutJob)
            gate.countDown()

            logoutJob!!.join()
            restoreJob.join()

            assertNull(controller.state.value.account)
            assertNull(store.account)
            assertFalse(controller.state.value.noticeDismissed)
            assertFalse(controller.state.value.loginPromptDismissed)
            assertFalse(store.storedNoticeDismissed)
            assertFalse(store.storedLoginPromptDismissed)
        } finally {
            gate.countDown()
            scope.cancel()
        }
    }

    @Test
    fun rapidDoubleClicksOnSmsLoginStartDeviceAndRefreshAreDeduplicated() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            // 1. SMS single-flight + immediate cooldown enforcement
            val smsEntered = CompletableDeferred<Unit>()
            val smsRelease = CompletableDeferred<Unit>()
            val smsApi = FakeLaundryApi().apply {
                onSendSmsCode = {
                    smsEntered.complete(Unit)
                    smsRelease.await()
                }
            }
            val smsController = newController(scope, FakeLaundryStore(), smsApi, smsCooldownSeconds = 10, smsTickMs = 5000L)
            smsController.hydrateJob.join()

            val firstSms = smsController.sendSmsCode("13800138000")
            assertNotNull(firstSms)
            smsEntered.await()
            assertNull(smsController.sendSmsCode("13800138000"))
            smsRelease.complete(Unit)
            firstSms!!.join()
            assertEquals(1, smsApi.sendSmsCalls.get())
            assertEquals(10, smsController.state.value.smsSeconds)
            assertNull(smsController.sendSmsCode("13800138000"))
            assertEquals(1, smsApi.sendSmsCalls.get())

            // 2. Login single-flight across SMS & Password
            val loginEntered = CompletableDeferred<Unit>()
            val loginRelease = CompletableDeferred<Unit>()
            val loginApi = FakeLaundryApi().apply {
                onLoginBySms = { phone, _ ->
                    loginEntered.complete(Unit)
                    loginRelease.await()
                    account(phone = phone)
                }
            }
            val loginController = newController(scope, FakeLaundryStore(), loginApi)
            loginController.hydrateJob.join()

            val onSuccessCount = AtomicInteger(0)
            val firstLogin = loginController.loginBySms("13800138000", "123456") { onSuccessCount.incrementAndGet() }
            assertNotNull(firstLogin)
            loginEntered.await()
            assertNull(loginController.loginBySms("13800138000", "123456"))
            assertNull(loginController.loginByPassword("13800138000", "secret"))
            loginRelease.complete(Unit)
            firstLogin!!.join()
            assertEquals(1, loginApi.loginSmsCalls.get())
            assertEquals(0, loginApi.loginPwdCalls.get())
            assertEquals(1, onSuccessCount.get())

            // 3. Real-money startDevice single-flight (blocks duplicate start AND concurrent logout)
            val orderEntered = CompletableDeferred<Unit>()
            val orderRelease = CompletableDeferred<Unit>()
            val dev = device("YH2436000010")
            val acc = account()
            val startApi = FakeLaundryApi().apply {
                val polls = AtomicInteger(0)
                onGetDeviceStatus = { _, mac, _ ->
                    if (polls.getAndIncrement() == 0) {
                        status(mac, onLineDt = "2026-12-11 15:00:00")
                    } else {
                        status(mac, useId = 1, onLineDt = "2026-12-11 15:00:10", lastAccId = acc.accId.toString())
                    }
                }
                onCreateOrder = { _, _, _, _, _, _ ->
                    orderEntered.complete(Unit)
                    orderRelease.await()
                    YiheOrderResult("ORD-99")
                }
            }
            val startStore = FakeLaundryStore(initialAccount = acc)
            val startController = newController(scope, startStore, startApi)
            startController.hydrateJob.join()

            val firstStart = startController.startDevice(dev, mode)
            assertNotNull(firstStart)
            orderEntered.await()
            assertNull(startController.startDevice(dev, mode))
            assertNull(startController.logout())
            orderRelease.complete(Unit)
            firstStart!!.join()
            assertEquals(1, startApi.createOrderCalls.get())
            assertNotNull(startController.state.value.account)
            assertFalse(startController.state.value.busy)

            // 4. refreshAll and refreshSingleDevice single-flight
            val statusEntered = CompletableDeferred<Unit>()
            val statusRelease = CompletableDeferred<Unit>()
            val refreshApi = FakeLaundryApi().apply {
                onGetDeviceStatus = { _, mac, _ ->
                    statusEntered.complete(Unit)
                    statusRelease.await()
                    status(mac)
                }
            }
            val refreshController = newController(scope, FakeLaundryStore(initialDevices = listOf(dev)), refreshApi)
            refreshController.hydrateJob.join()

            val r1 = refreshController.refreshAll(silent = false)
            assertNotNull(r1)
            statusEntered.await()
            assertNull(refreshController.refreshAll(silent = false))
            statusRelease.complete(Unit)
            r1!!.join()
            assertEquals(1, refreshApi.getStatusCalls.get())
            assertFalse(refreshController.state.value.refreshing)
            assertTrue(refreshController.state.value.loadingStatusMacs.isEmpty())

            // 5. refreshSingleDevice per-MAC single-flight
            val singleEntered = CompletableDeferred<Unit>()
            val singleRelease = CompletableDeferred<Unit>()
            refreshApi.onGetDeviceStatus = { _, mac, _ ->
                singleEntered.complete(Unit)
                singleRelease.await()
                status(mac)
            }
            val s1 = refreshController.refreshSingleDevice(dev)
            assertNotNull(s1)
            singleEntered.await()
            assertNull(refreshController.refreshSingleDevice(dev))
            singleRelease.complete(Unit)
            s1!!.join()
            assertEquals(2, refreshApi.getStatusCalls.get())
            assertTrue(refreshController.state.value.loadingStatusMacs.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun startDeviceTimeoutAutoCancelsAndStopsOrderAndReportsCancelFailureHonestly() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val acc = account(balanceLi = 5000)
            val dev = device("YH2436000020")

            // Case A: cancelOrder succeeds
            val apiOk = FakeLaundryApi().apply {
                onGetDeviceStatus = { _, mac, _ ->
                    status(mac, useId = 0, onLineDt = "2026-12-11 15:00:00", lastAccId = acc.accId.toString())
                }
                onCreateOrder = { _, _, _, _, _, _ -> YiheOrderResult("ORD-TIMEOUT-1") }
            }
            val controllerOk = newController(scope, FakeLaundryStore(initialAccount = acc), apiOk)
            controllerOk.hydrateJob.join()

            controllerOk.startDevice(dev, mode)!!.join()
            assertEquals(1, apiOk.createOrderCalls.get())
            assertEquals(1, apiOk.cancelOrderCalls.get())
            assertEquals(1, apiOk.stopOrderCalls.get())
            assertFalse(controllerOk.state.value.busy)
            assertTrue(controllerOk.state.value.error)
            assertTrue(controllerOk.state.value.message.orEmpty().contains("已自动取消订单"))

            // Case B: cancelOrder throws IOException
            val apiFail = FakeLaundryApi().apply {
                onGetDeviceStatus = { _, mac, _ ->
                    status(mac, useId = 0, onLineDt = "2026-12-11 15:00:00", lastAccId = "0")
                }
                onCreateOrder = { _, _, _, _, _, _ -> YiheOrderResult("ORD-TIMEOUT-2") }
                onCancelOrder = { _, _, _, _, _ -> throw IOException("network error") }
            }
            val controllerFail = newController(scope, FakeLaundryStore(initialAccount = acc), apiFail)
            controllerFail.hydrateJob.join()

            controllerFail.startDevice(dev, mode)!!.join()
            assertEquals(1, apiFail.cancelOrderCalls.get())
            assertEquals(0, apiFail.stopOrderCalls.get())
            assertFalse(controllerFail.state.value.busy)
            assertTrue(controllerFail.state.value.error)
            assertTrue(controllerFail.state.value.message.orEmpty().contains("ORD-TIMEOUT-2"))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun cancellationIsAlwaysRethrownInStartDeviceDownQueryRefundAndRefreshAll() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val acc = account(balanceLi = 5000)
            val dev = device("YH2436000030")

            // 1. Cancel inside downQueryCmd: must rethrow CancellationException and NOT proceed to polling
            val downEntered = CompletableDeferred<Unit>()
            val downHold = CompletableDeferred<Unit>()
            val downApi = FakeLaundryApi().apply {
                onGetDeviceStatus = { _, mac, _ -> status(mac) }
                onDownQueryCmd = { _, _, _, _ ->
                    downEntered.complete(Unit)
                    downHold.await()
                }
            }
            val c1 = newController(scope, FakeLaundryStore(initialAccount = acc), downApi)
            c1.hydrateJob.join()

            val startJob1 = c1.startDevice(dev, mode)!!
            downEntered.await()
            val statusCallsBeforeCancel = downApi.getStatusCalls.get()
            startJob1.cancel()
            startJob1.join()

            assertTrue(startJob1.isCancelled)
            assertEquals(statusCallsBeforeCancel, downApi.getStatusCalls.get())
            assertEquals(0, downApi.cancelOrderCalls.get())
            assertFalse(c1.state.value.busy)
            assertNull(c1.state.value.busyHint)

            // 2. Cancel inside refund (cancelOrder): must rethrow CancellationException and NOT call stopOrder or fake success
            val refundEntered = CompletableDeferred<Unit>()
            val refundHold = CompletableDeferred<Unit>()
            val refundApi = FakeLaundryApi().apply {
                onGetDeviceStatus = { _, mac, _ ->
                    status(mac, useId = 0, onLineDt = "2026-12-11 15:00:00", lastAccId = acc.accId.toString())
                }
                onCancelOrder = { _, _, _, _, _ ->
                    refundEntered.complete(Unit)
                    refundHold.await()
                }
            }
            val c2 = newController(scope, FakeLaundryStore(initialAccount = acc), refundApi)
            c2.hydrateJob.join()

            val startJob2 = c2.startDevice(dev, mode)!!
            refundEntered.await()
            startJob2.cancel()
            startJob2.join()

            assertTrue(startJob2.isCancelled)
            assertEquals(1, refundApi.cancelOrderCalls.get())
            assertEquals(0, refundApi.stopOrderCalls.get())
            assertFalse(c2.state.value.busy)
            assertNull(c2.state.value.message)
            // Lock must be released after cancellation so subsequent operations succeed
            val followUpLogout = c2.logout()
            assertNotNull(followUpLogout)
            followUpLogout!!.join()
            assertNull(c2.state.value.account)

            // 3. Cancel inside refreshAll async status fetch: must rethrow CancellationException and reset flags/lock
            val refreshEntered = CompletableDeferred<Unit>()
            val refreshHold = CompletableDeferred<Unit>()
            val refreshApi = FakeLaundryApi().apply {
                onGetDeviceStatus = { _, mac, _ ->
                    refreshEntered.complete(Unit)
                    refreshHold.await()
                    status(mac)
                }
            }
            val c3 = newController(scope, FakeLaundryStore(initialDevices = listOf(dev)), refreshApi)
            c3.hydrateJob.join()

            val refreshJob = c3.refreshAll(silent = false)!!
            refreshEntered.await()
            refreshJob.cancel()
            refreshJob.join()

            assertTrue(refreshJob.isCancelled)
            assertFalse(c3.state.value.refreshing)
            assertTrue(c3.state.value.loadingStatusMacs.isEmpty())
            // Mutex released cleanly -> next refreshAll starts
            refreshApi.onGetDeviceStatus = { _, mac, _ -> status(mac) }
            val nextRefresh = c3.refreshAll(silent = false)
            assertNotNull(nextRefresh)
            nextRefresh!!.join()
            assertFalse(c3.state.value.refreshing)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun logoutCancelsInFlightRefreshAndPreventsZombieAccountResurrection() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val acc = account()
            val queryEntered = CompletableDeferred<Unit>()
            val queryRelease = CompletableDeferred<Unit>()
            val store = FakeLaundryStore(initialAccount = acc)
            val api = FakeLaundryApi().apply {
                onQueryAccountInfo = { _, _, _ ->
                    queryEntered.complete(Unit)
                    queryRelease.await()
                    acc.copy(balanceLi = 9999)
                }
            }
            val controller = newController(scope, store, api)
            controller.hydrateJob.join()

            val refreshJob = controller.refreshAll(silent = true)!!
            queryEntered.await()

            val logoutJob = controller.logout()!!
            queryRelease.complete(Unit)
            logoutJob.join()
            refreshJob.join()

            assertNull(controller.state.value.account)
            assertNull(store.account)
        } finally {
            scope.cancel()
        }
    }
}
