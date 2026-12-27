package top.kiespro.stdu.ui.laundry

import android.app.Activity
import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import top.kiespro.stdu.data.laundry.*
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

data class LaundryUiState(
    val account: YiheAccount? = null,
    val devices: List<YiheDevice> = emptyList(),
    val statuses: Map<String, YiheDeviceStatus> = emptyMap(),
    val loadingStatusMacs: Set<String> = emptySet(),
    val activeDevice: YiheDevice? = null,
    val selectedChooseIdx: Int? = null,
    val noticeDismissed: Boolean = false,
    val loginPromptDismissed: Boolean = false,
    val refreshing: Boolean = false,
    val busy: Boolean = false,
    val busyHint: String? = null,
    val smsSeconds: Int = 0,
    val message: String? = null,
    val error: Boolean = false,
) {
    val loggedIn: Boolean get() = account != null

    val maskedPhone: String
        get() {
            val p = account?.phone.orEmpty()
            return if (p.length == 11) "${p.take(3)}****${p.takeLast(4)}" else p
        }

    val accountSummary: String
        get() {
            val acc = account ?: return ""
            return "一合物联 ($maskedPhone) · ¥${YiheLaundryApi.formatBalance(acc.totalBalanceLi)}"
        }
}

internal interface LaundryStoreGateway {
    fun loadAccount(): YiheAccount?
    fun saveAccount(account: YiheAccount)
    fun clearAccount()
    fun isNoticeDismissed(): Boolean
    fun setNoticeDismissed(dismissed: Boolean)
    fun isLoginPromptDismissed(): Boolean
    fun setLoginPromptDismissed(dismissed: Boolean)
    fun loadDevices(): List<YiheDevice>
    fun saveDevices(devices: List<YiheDevice>)
}

internal interface LaundryApiGateway {
    suspend fun getDevParaByMac(devMac: String, accTel: String = "0", ispId: Int = 0): YiheDevice
    suspend fun getDeviceStatus(ispId: Int, devMac: String, accTel: String = "0"): YiheDeviceStatus
    suspend fun sendSmsCode(phone: String)
    suspend fun loginBySms(phone: String, code: String): YiheAccount
    suspend fun loginByPassword(phone: String, password: String): YiheAccount
    suspend fun queryAccountInfo(phone: String, ispId: Int, accId: Int): YiheAccount
    suspend fun bindIsp(phone: String, ispId: Int, accId: Int): YiheAccount
    suspend fun createOrder(
        phone: String,
        devMac: String,
        ispId: Int,
        accId: Int,
        devId: Int,
        chooseIdx: Int,
    ): YiheOrderResult

    suspend fun downQueryCmd(phone: String, ispId: Int, devId: Int, devMac: String)
    suspend fun cancelOrder(phone: String, devMac: String, ispId: Int, devId: Int, orderId: String)
    suspend fun stopOrder(phone: String, devMac: String, ispId: Int, devId: Int, orderId: String)
}

private class LazyLaundryStoreGateway(private val provider: () -> LaundryStore) : LaundryStoreGateway {
    override fun loadAccount(): YiheAccount? = provider().loadAccount()
    override fun saveAccount(account: YiheAccount) = provider().saveAccount(account)
    override fun clearAccount() = provider().clearAccount()
    override fun isNoticeDismissed(): Boolean = provider().isNoticeDismissed()
    override fun setNoticeDismissed(dismissed: Boolean) = provider().setNoticeDismissed(dismissed)
    override fun isLoginPromptDismissed(): Boolean = provider().isLoginPromptDismissed()
    override fun setLoginPromptDismissed(dismissed: Boolean) = provider().setLoginPromptDismissed(dismissed)
    override fun loadDevices(): List<YiheDevice> = provider().loadDevices()
    override fun saveDevices(devices: List<YiheDevice>) = provider().saveDevices(devices)
}

private class LazyYiheLaundryApiGateway(private val provider: () -> YiheLaundryApi) : LaundryApiGateway {
    override suspend fun getDevParaByMac(devMac: String, accTel: String, ispId: Int): YiheDevice =
        provider().getDevParaByMac(devMac, accTel, ispId)

    override suspend fun getDeviceStatus(ispId: Int, devMac: String, accTel: String): YiheDeviceStatus =
        provider().getDeviceStatus(ispId, devMac, accTel)

    override suspend fun sendSmsCode(phone: String) = provider().sendSmsCode(phone)

    override suspend fun loginBySms(phone: String, code: String): YiheAccount =
        provider().loginBySms(phone, code)

    override suspend fun loginByPassword(phone: String, password: String): YiheAccount =
        provider().loginByPassword(phone, password)

    override suspend fun queryAccountInfo(phone: String, ispId: Int, accId: Int): YiheAccount =
        provider().queryAccountInfo(phone, ispId, accId)

    override suspend fun bindIsp(phone: String, ispId: Int, accId: Int): YiheAccount =
        provider().bindIsp(phone, ispId, accId)

    override suspend fun createOrder(
        phone: String,
        devMac: String,
        ispId: Int,
        accId: Int,
        devId: Int,
        chooseIdx: Int,
    ): YiheOrderResult = provider().createOrder(phone, devMac, ispId, accId, devId, chooseIdx)

    override suspend fun downQueryCmd(phone: String, ispId: Int, devId: Int, devMac: String) =
        provider().downQueryCmd(phone, ispId, devId, devMac)

    override suspend fun cancelOrder(phone: String, devMac: String, ispId: Int, devId: Int, orderId: String) =
        provider().cancelOrder(phone, devMac, ispId, devId, orderId)

    override suspend fun stopOrder(phone: String, devMac: String, ispId: Int, devId: Int, orderId: String) =
        provider().stopOrder(phone, devMac, ispId, devId, orderId)
}

private data class HydratedLaundryData(
    val account: YiheAccount?,
    val devices: List<YiheDevice>,
    val noticeDismissed: Boolean,
    val loginPromptDismissed: Boolean,
)

private inline fun <T> cancellableRunCatching(block: () -> T): Result<T> = try {
    Result.success(block())
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    Result.failure(e)
}

internal class LaundryController(
    private val scope: CoroutineScope,
    private val store: LaundryStoreGateway,
    private val api: LaundryApiGateway,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val downQueryDelayMs: Long = 1000L,
    private val pollIntervalMs: Long = 3000L,
    private val smsCooldownSeconds: Int = 60,
    private val smsTickMs: Long = 1000L,
) {
    private val _state = MutableStateFlow(LaundryUiState())
    val state: StateFlow<LaundryUiState> = _state.asStateFlow()

    /** Single-flight mutual exclusion for foreground user operations (SMS, login, logout, lookup, start/refund). */
    private val operationMutex = Mutex()

    /** Explicit single-flight guard for order cancellation / refund calls. */
    private val refundMutex = Mutex()

    /** Single-flight guard for refreshAll(). */
    private val refreshMutex = Mutex()

    /** Serializes persisted account/device/prompt mutations against disk to prevent lost updates. */
    private val persistMutex = Mutex()

    /** Incremented on login/logout so in-flight refreshes cannot resurrect stale accounts. */
    private val accountEpoch = AtomicLong(0L)

    private val refreshLock = Any()
    private var refreshJob: Job? = null
    private var refreshAllLoadingMacs: Set<String> = emptySet()
    private val singleRefreshInFlight = mutableSetOf<String>()
    private val singleRefreshJobs = mutableMapOf<String, Job>()

    private var smsTimerJob: Job? = null

    internal val hydrateJob: Job = scope.launch {
        val loaded = try {
            withContext(ioDispatcher) {
                HydratedLaundryData(
                    account = store.loadAccount(),
                    devices = store.loadDevices(),
                    noticeDismissed = store.isNoticeDismissed(),
                    loginPromptDismissed = store.isLoginPromptDismissed(),
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return@launch
        }
        _state.update { cur ->
            cur.copy(
                account = cur.account ?: loaded.account,
                devices = cur.devices.ifEmpty { loaded.devices },
                noticeDismissed = cur.noticeDismissed || loaded.noticeDismissed,
                loginPromptDismissed = cur.loginPromptDismissed || loaded.loginPromptDismissed,
            )
        }
    }

    private suspend fun persistAccount(account: YiheAccount) {
        persistMutex.withLock {
            withContext(ioDispatcher) { store.saveAccount(account) }
        }
    }

    private suspend fun persistAccountIfEpochMatches(account: YiheAccount, expectedEpoch: Long) {
        persistMutex.withLock {
            if (accountEpoch.get() != expectedEpoch) return
            withContext(ioDispatcher) { store.saveAccount(account) }
            _state.update { it.copy(account = account) }
        }
    }

    private fun launchStoreMutation(block: suspend () -> Unit): Job = scope.launch {
        hydrateJob.join()
        persistMutex.withLock {
            block()
        }
    }

    private fun launchExclusiveOperation(
        busyHint: String?,
        onCompletedNormally: (() -> Unit)? = null,
        block: suspend () -> Unit,
    ): Job? {
        if (!scope.isActive) return null
        if (!operationMutex.tryLock()) return null
        val released = AtomicBoolean(false)
        fun release() {
            if (released.compareAndSet(false, true)) {
                _state.update { it.copy(busy = false, busyHint = null) }
                operationMutex.unlock()
            }
        }
        _state.update {
            it.copy(
                busy = true,
                busyHint = busyHint,
                message = null,
                error = false,
            )
        }
        return try {
            val job = scope.launch(start = CoroutineStart.LAZY) {
                var normalExit = false
                try {
                    hydrateJob.join()
                    block()
                    normalExit = true
                } finally {
                    release()
                }
                if (normalExit && isActive) {
                    onCompletedNormally?.invoke()
                }
            }
            job.invokeOnCompletion { release() }
            job.start()
            job
        } catch (t: Throwable) {
            release()
            throw t
        }
    }

    private fun cancelActiveRefreshes() {
        val jobsToCancel = synchronized(refreshLock) {
            buildList {
                refreshJob?.let(::add)
                addAll(singleRefreshJobs.values)
            }
        }
        jobsToCancel.forEach { it.cancel() }
    }

    private fun updateRefreshAllLoadingMacs(macs: Set<String>) {
        synchronized(refreshLock) {
            refreshAllLoadingMacs = macs
            val combined = refreshAllLoadingMacs + singleRefreshInFlight
            _state.update { it.copy(loadingStatusMacs = combined) }
        }
    }

    private fun syncLoadingStatusMacsLocked() {
        val combined = refreshAllLoadingMacs + singleRefreshInFlight
        _state.update { it.copy(loadingStatusMacs = combined) }
    }

    fun onPageResume(): Job? = refreshAll(silent = true)

    fun clearMessage() {
        _state.update { it.copy(message = null, error = false) }
    }

    fun dismissNotice(): Job = launchStoreMutation {
        withContext(ioDispatcher) { store.setNoticeDismissed(true) }
        _state.update { it.copy(noticeDismissed = true) }
    }

    fun dismissLoginPrompt(): Job = launchStoreMutation {
        withContext(ioDispatcher) { store.setLoginPromptDismissed(true) }
        _state.update { it.copy(loginPromptDismissed = true) }
    }

    fun restorePrompts(): Job = launchStoreMutation {
        withContext(ioDispatcher) {
            store.setNoticeDismissed(false)
            store.setLoginPromptDismissed(false)
        }
        _state.update { it.copy(noticeDismissed = false, loginPromptDismissed = false) }
    }

    fun refreshAll(silent: Boolean = false): Job? {
        if (!scope.isActive) return null
        if (operationMutex.isLocked) return null
        if (!refreshMutex.tryLock()) return null
        val released = AtomicBoolean(false)
        var currentJob: Job? = null
        fun release() {
            if (released.compareAndSet(false, true)) {
                synchronized(refreshLock) {
                    refreshAllLoadingMacs = emptySet()
                    if (refreshJob === currentJob) refreshJob = null
                    syncLoadingStatusMacsLocked()
                }
                _state.update { it.copy(refreshing = false) }
                refreshMutex.unlock()
            }
        }
        if (!silent) {
            _state.update { it.copy(refreshing = true, message = null, error = false) }
        }
        return try {
            val job = scope.launch(start = CoroutineStart.LAZY) {
                try {
                    hydrateJob.join()
                    if (operationMutex.isLocked) return@launch
                    val epoch = accountEpoch.get()
                    val snapshot = _state.value
                    val devices = snapshot.devices
                    val active = snapshot.activeDevice
                    val targets = buildList {
                        addAll(devices)
                        if (active != null && none { it.devMac == active.devMac }) add(active)
                    }
                    updateRefreshAllLoadingMacs(targets.map { it.devMac }.toSet())
                    coroutineScope {
                        val accDeferred = snapshot.account?.let { acc ->
                            async { cancellableRunCatching { api.queryAccountInfo(acc.phone, acc.ispId, acc.accId) } }
                        }
                        val statusJobs = targets.map { d ->
                            async {
                                d.devMac to cancellableRunCatching {
                                    api.getDeviceStatus(
                                        ispId = d.ispId.takeIf { it > 0 } ?: YiheLaundryApi.DEFAULT_STDU_ISP_ID,
                                        devMac = d.devMac,
                                        accTel = snapshot.account?.phone ?: "0",
                                    )
                                }
                            }
                        }

                        val accRes = accDeferred?.await()
                        accRes?.onSuccess { freshAcc ->
                            persistAccountIfEpochMatches(freshAcc, epoch)
                        }

                        val fetchedStatuses = mutableMapOf<String, YiheDeviceStatus>()
                        var anyFailed = false
                        statusJobs.awaitAll().forEach { (mac, res) ->
                            res.onSuccess { st -> fetchedStatuses[mac] = st }
                                .onFailure { anyFailed = true }
                        }
                        val accFailedOnly = accRes?.isFailure == true && targets.isEmpty()
                        _state.update {
                            it.copy(
                                statuses = it.statuses + fetchedStatuses,
                                message = when {
                                    !silent && anyFailed && targets.isNotEmpty() -> "部分设备状态刷新失败，请稍后重试"
                                    !silent && accFailedOnly -> accRes.exceptionOrNull()?.message ?: "刷新失败"
                                    else -> it.message
                                },
                                error = when {
                                    !silent && anyFailed && targets.isNotEmpty() -> true
                                    !silent && accFailedOnly -> true
                                    else -> it.error
                                },
                            )
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _state.update {
                        it.copy(
                            message = if (silent) it.message else (e.message ?: "刷新失败"),
                            error = if (silent) it.error else true,
                        )
                    }
                } finally {
                    release()
                }
            }
            currentJob = job
            synchronized(refreshLock) {
                refreshJob = job
            }
            job.invokeOnCompletion { release() }
            job.start()
            job
        } catch (t: Throwable) {
            release()
            throw t
        }
    }

    fun openDevice(device: YiheDevice) {
        if (_state.value.busy || operationMutex.isLocked) return
        _state.update {
            it.copy(
                activeDevice = device,
                selectedChooseIdx = null,
                message = null,
                error = false,
            )
        }
        refreshSingleDevice(device)
    }

    fun closeDeviceSheet() {
        if (_state.value.busy || operationMutex.isLocked) return
        _state.update { it.copy(activeDevice = null, selectedChooseIdx = null) }
    }

    fun selectMode(chooseIdx: Int) {
        if (_state.value.busy || operationMutex.isLocked) return
        _state.update { it.copy(selectedChooseIdx = chooseIdx) }
    }

    fun refreshSingleDevice(device: YiheDevice): Job? {
        if (!scope.isActive) return null
        if (operationMutex.isLocked) return null
        val mac = device.devMac
        synchronized(refreshLock) {
            if (!singleRefreshInFlight.add(mac)) return null
            syncLoadingStatusMacsLocked()
        }
        val released = AtomicBoolean(false)
        var currentJob: Job? = null
        fun release() {
            if (released.compareAndSet(false, true)) {
                synchronized(refreshLock) {
                    singleRefreshInFlight.remove(mac)
                    if (singleRefreshJobs[mac] === currentJob) {
                        singleRefreshJobs.remove(mac)
                    }
                    syncLoadingStatusMacsLocked()
                }
            }
        }
        return try {
            val job = scope.launch(start = CoroutineStart.LAZY) {
                try {
                    hydrateJob.join()
                    if (operationMutex.isLocked) return@launch
                    val epoch = accountEpoch.get()
                    val acc = _state.value.account
                    val statusRes = cancellableRunCatching {
                        api.getDeviceStatus(
                            ispId = device.ispId.takeIf { it > 0 } ?: YiheLaundryApi.DEFAULT_STDU_ISP_ID,
                            devMac = mac,
                            accTel = acc?.phone ?: "0",
                        )
                    }
                    if (acc != null) {
                        cancellableRunCatching {
                            api.queryAccountInfo(acc.phone, acc.ispId, acc.accId)
                        }.onSuccess { fresh ->
                            persistAccountIfEpochMatches(fresh, epoch)
                        }
                    }
                    _state.update { s ->
                        val nextMap = if (statusRes.isSuccess) {
                            s.statuses + (mac to statusRes.getOrThrow())
                        } else {
                            s.statuses
                        }
                        s.copy(
                            statuses = nextMap,
                            message = statusRes.exceptionOrNull()?.message ?: s.message,
                            error = if (statusRes.isFailure) true else s.error,
                        )
                    }
                } finally {
                    release()
                }
            }
            currentJob = job
            synchronized(refreshLock) {
                singleRefreshJobs[mac] = job
            }
            job.invokeOnCompletion { release() }
            job.start()
            job
        } catch (t: Throwable) {
            release()
            throw t
        }
    }

    fun lookupAndOpen(rawInput: String, saveAsFavorite: Boolean): Job? {
        if (operationMutex.isLocked) return null
        val devMac = YiheLaundryApi.parseDevMac(rawInput)
        if (devMac == null) {
            _state.update { it.copy(message = "未识别到一合物联设备编号（格式如 YH2436000903）", error = true) }
            return null
        }
        return launchExclusiveOperation(busyHint = "正在查询洗衣机信息…") {
            try {
                val acc = _state.value.account
                val device = api.getDevParaByMac(devMac, accTel = acc?.phone ?: "0", ispId = 0)
                val status = cancellableRunCatching {
                    api.getDeviceStatus(
                        ispId = device.ispId.takeIf { it > 0 } ?: YiheLaundryApi.DEFAULT_STDU_ISP_ID,
                        devMac = device.devMac,
                        accTel = acc?.phone ?: "0",
                    )
                }.getOrNull()

                persistMutex.withLock {
                    val existing = _state.value.devices
                    val updated = when {
                        saveAsFavorite -> listOf(device) + existing.filterNot { it.devMac == device.devMac }
                        existing.any { it.devMac == device.devMac } ->
                            existing.map { if (it.devMac == device.devMac) device else it }
                        else -> null
                    }
                    val nextDevices = updated ?: existing
                    if (updated != null) {
                        withContext(ioDispatcher) { store.saveDevices(updated) }
                    }
                    _state.update { s ->
                        val nextStatuses = if (status != null) s.statuses + (device.devMac to status) else s.statuses
                        s.copy(
                            devices = nextDevices,
                            statuses = nextStatuses,
                            activeDevice = device,
                            selectedChooseIdx = null,
                            message = if (saveAsFavorite) "已添加常用洗衣机「${device.devName}」" else null,
                            error = false,
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        message = e.message ?: "查询设备失败，请重试",
                        error = true,
                    )
                }
            }
        }
    }

    fun toggleFavorite(device: YiheDevice): Job = launchStoreMutation {
        val current = _state.value.devices
        val exists = current.any { it.devMac == device.devMac }
        val next = if (exists) current.filterNot { it.devMac == device.devMac } else listOf(device) + current
        withContext(ioDispatcher) { store.saveDevices(next) }
        _state.update {
            it.copy(
                devices = next,
                message = if (exists) "已移出常用洗衣机" else "已加入常用洗衣机",
                error = false,
            )
        }
    }

    fun removeDevice(devMac: String): Job = launchStoreMutation {
        val next = _state.value.devices.filterNot { it.devMac == devMac }
        withContext(ioDispatcher) { store.saveDevices(next) }
        _state.update { it.copy(devices = next) }
    }

    fun sendSmsCode(phone: String): Job? {
        if (operationMutex.isLocked || _state.value.smsSeconds > 0) return null
        if (!YiheLaundryApi.isValidPhone(phone)) {
            _state.update { it.copy(message = "请输入正确的 11 位手机号", error = true) }
            return null
        }
        return launchExclusiveOperation(busyHint = "正在发送验证码…") {
            if (_state.value.smsSeconds > 0) return@launchExclusiveOperation
            try {
                api.sendSmsCode(phone)
                _state.update {
                    it.copy(
                        smsSeconds = smsCooldownSeconds,
                        message = "验证码已发送，请查收短信",
                        error = false,
                    )
                }
                startSmsCountdown()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        message = e.message ?: "发送验证码失败",
                        error = true,
                    )
                }
            }
        }
    }

    private fun launchLogin(
        errorFallback: String,
        onSuccess: () -> Unit,
        authenticate: suspend () -> YiheAccount,
    ): Job? {
        var succeeded = false
        return launchExclusiveOperation(
            busyHint = "正在登录…",
            onCompletedNormally = {
                if (succeeded) {
                    onSuccess()
                    refreshAll(silent = true)
                }
            },
        ) {
            try {
                val account = authenticate()
                val hydrated = hydrateAfterLogin(account)
                cancelActiveRefreshes()
                accountEpoch.incrementAndGet()
                persistAccount(hydrated)
                _state.update {
                    it.copy(
                        account = hydrated,
                        message = "一合物联登录成功",
                        error = false,
                    )
                }
                succeeded = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        message = e.message ?: errorFallback,
                        error = true,
                    )
                }
            }
        }
    }

    fun loginBySms(phone: String, code: String, onSuccess: () -> Unit = {}): Job? {
        if (operationMutex.isLocked) return null
        if (!YiheLaundryApi.isValidPhone(phone)) {
            _state.update { it.copy(message = "请输入正确的 11 位手机号", error = true) }
            return null
        }
        if (code.trim().length < 4) {
            _state.update { it.copy(message = "请输入短信验证码", error = true) }
            return null
        }
        return launchLogin("短信登录失败", onSuccess) { api.loginBySms(phone, code) }
    }

    fun loginByPassword(phone: String, password: String, onSuccess: () -> Unit = {}): Job? {
        if (operationMutex.isLocked) return null
        if (!YiheLaundryApi.isValidPhone(phone)) {
            _state.update { it.copy(message = "请输入正确的 11 位手机号", error = true) }
            return null
        }
        if (password.isBlank()) {
            _state.update { it.copy(message = "请输入密码", error = true) }
            return null
        }
        return launchLogin("密码登录失败", onSuccess) { api.loginByPassword(phone, password) }
    }

    fun logout(): Job? = launchExclusiveOperation(busyHint = null) {
        cancelActiveRefreshes()
        accountEpoch.incrementAndGet()
        persistMutex.withLock {
            withContext(ioDispatcher) { store.clearAccount() }
            _state.update { it.copy(account = null, message = "已退出一合物联账户", error = false) }
        }
    }

    /**
     * Native 4G balance start matching official XiYiDeviceActivity flow:
     * 1. Ensure ispId is bound + refresh account balance & device status
     * 2. Verify online, idle, and balance >= mode.priceLi
     * 3. createXfOrder -> delay 1s -> downQueryCmd -> poll status (3s / 6s / 9s) for heartbeat advance
     * 4. Auto cancelXfOrder (+ stopXfOrder if assigned) if machine does not respond
     */
    fun startDevice(device: YiheDevice, mode: YiheMode): Job? {
        if (operationMutex.isLocked) return null
        if (!device.is4G) {
            _state.update {
                it.copy(
                    message = "该机器为蓝牙连接款（非 4G），请使用支付宝小程序或官方 App 启动",
                    error = true,
                )
            }
            return null
        }

        return launchExclusiveOperation(busyHint = "正在核验余额与机器状态…") {
            try {
                val currentAcc = _state.value.account
                if (currentAcc == null) {
                    _state.update {
                        it.copy(message = "请先登录一合物联账户，或使用支付宝小程序直付", error = true)
                    }
                    return@launchExclusiveOperation
                }

                cancelActiveRefreshes()
                accountEpoch.incrementAndGet()

                val targetIspId = device.ispId.takeIf { it > 0 } ?: YiheLaundryApi.DEFAULT_STDU_ISP_ID
                var acc = if (currentAcc.ispId == 0) {
                    api.bindIsp(currentAcc.phone, targetIspId, currentAcc.accId).also { persistAccount(it) }
                } else {
                    api.queryAccountInfo(currentAcc.phone, currentAcc.ispId, currentAcc.accId).also { persistAccount(it) }
                }
                _state.update { it.copy(account = acc) }

                val preStatus = api.getDeviceStatus(targetIspId, device.devMac, acc.phone)
                _state.update { it.copy(statuses = it.statuses + (device.devMac to preStatus)) }

                when {
                    !preStatus.isUse -> throw YiheApiException("设备已禁用，请联系管理员")
                    !preStatus.online -> throw YiheApiException("设备当前离线，请稍后重试")
                    preStatus.useId == 2 || preStatus.errId != 0 ->
                        throw YiheApiException(preStatus.errDesc.ifBlank { "设备故障，暂不可用" })
                    preStatus.useId != 0 -> throw YiheApiException("洗衣机正在使用中，请稍后再试")
                    acc.totalBalanceLi < mode.priceLi -> {
                        val diff = mode.priceLi - acc.totalBalanceLi
                        throw YiheApiException(
                            "余额不足（还差 ¥${YiheLaundryApi.formatBalance(diff)}），请在官方一合物联 App 充值余额，或改用支付宝小程序直付",
                        )
                    }
                }

                val oldOnLineDt = preStatus.onLineDt.ifBlank { YiheLaundryApi.nowSqlTimestamp() }
                val effectiveIspId = acc.ispId.takeIf { it > 0 } ?: targetIspId

                _state.update { it.copy(busyHint = "正在下发启动指令…") }
                val order = api.createOrder(
                    phone = acc.phone,
                    devMac = device.devMac,
                    ispId = effectiveIspId,
                    accId = acc.accId,
                    devId = device.devId,
                    chooseIdx = mode.chooseIdx,
                )

                delay(downQueryDelayMs)
                _state.update { it.copy(busyHint = "正在确认洗衣机响应…") }
                cancellableRunCatching { api.downQueryCmd(acc.phone, effectiveIspId, device.devId, device.devMac) }

                var confirmed = false
                var latestStatus = preStatus
                for (attempt in 0 until 3) {
                    delay(pollIntervalMs)
                    val checked = cancellableRunCatching {
                        api.getDeviceStatus(effectiveIspId, device.devMac, acc.phone)
                    }.getOrNull()
                    if (checked != null) {
                        latestStatus = checked
                        _state.update { s -> s.copy(statuses = s.statuses + (device.devMac to checked)) }
                        val heartbeatAdvanced = !YiheLaundryApi.isHeartbeatNotAdvanced(checked.onLineDt, oldOnLineDt)
                        val assignedToMe = checked.useId == 1 && checked.lastAccId == acc.accId.toString()
                        if (heartbeatAdvanced || assignedToMe) {
                            confirmed = true
                            break
                        }
                    }
                }

                if (!confirmed) {
                    val cancelRes = refundTimedOutOrder(
                        acc = acc,
                        device = device,
                        ispId = effectiveIspId,
                        orderId = order.orderId,
                        needsStopOrder = latestStatus.lastAccId == acc.accId.toString(),
                    )
                    acc = refreshBalanceAfterOrder(acc, effectiveIspId)
                    val refundMessage = if (cancelRes.isSuccess) {
                        "设备响应超时，已自动取消订单，费用将退回账户余额"
                    } else {
                        "设备响应超时，自动撤单失败（订单号 ${order.orderId}），请在一合物联 App 核实退款"
                    }
                    _state.update {
                        it.copy(
                            account = acc,
                            message = refundMessage,
                            error = true,
                        )
                    }
                    return@launchExclusiveOperation
                }

                acc = refreshBalanceAfterOrder(acc, effectiveIspId)
                _state.update {
                    it.copy(
                        account = acc,
                        activeDevice = null,
                        selectedChooseIdx = null,
                        message = "已启动「${device.devName}」· ${mode.label}（¥${YiheLaundryApi.formatCompactPrice(mode.priceLi)}）",
                        error = false,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        message = e.message ?: "启动失败，请检查网络后重试",
                        error = true,
                    )
                }
            }
        }
    }

    private suspend fun refundTimedOutOrder(
        acc: YiheAccount,
        device: YiheDevice,
        ispId: Int,
        orderId: String,
        needsStopOrder: Boolean,
    ): Result<Unit> {
        if (!refundMutex.tryLock()) return Result.success(Unit)
        return try {
            _state.update { it.copy(busyHint = "设备未响应，正在自动撤单退费…") }
            val cancelRes = cancellableRunCatching {
                api.cancelOrder(acc.phone, device.devMac, ispId, device.devId, orderId)
            }
            if (needsStopOrder) {
                cancellableRunCatching {
                    api.stopOrder(acc.phone, device.devMac, ispId, device.devId, orderId)
                }
            }
            cancelRes
        } finally {
            refundMutex.unlock()
        }
    }

    private suspend fun refreshBalanceAfterOrder(current: YiheAccount, ispId: Int): YiheAccount =
        cancellableRunCatching {
            val fresh = api.queryAccountInfo(current.phone, ispId, current.accId)
            persistAccount(fresh)
            fresh
        }.getOrDefault(current)

    private suspend fun hydrateAfterLogin(account: YiheAccount): YiheAccount {
        if (account.ispId > 0) {
            return cancellableRunCatching { api.queryAccountInfo(account.phone, account.ispId, account.accId) }
                .getOrDefault(account)
        }
        val bound = cancellableRunCatching {
            api.bindIsp(account.phone, YiheLaundryApi.DEFAULT_STDU_ISP_ID, account.accId)
        }.getOrDefault(account)
        return cancellableRunCatching { api.queryAccountInfo(bound.phone, bound.ispId, bound.accId) }
            .getOrDefault(bound)
    }

    private fun startSmsCountdown() {
        smsTimerJob?.cancel()
        smsTimerJob = scope.launch {
            for (sec in (smsCooldownSeconds - 1) downTo 0) {
                delay(smsTickMs)
                _state.update { it.copy(smsSeconds = sec) }
            }
        }
    }
}

class LaundryViewModel(app: Application) : AndroidViewModel(app) {
    private val store by lazy { LaundryStore(app) }
    private val api by lazy { YiheLaundryApi() }
    private val controller = LaundryController(
        scope = viewModelScope,
        store = LazyLaundryStoreGateway { store },
        api = LazyYiheLaundryApiGateway { api },
    )

    val state: StateFlow<LaundryUiState> = controller.state

    fun onPageResume() { controller.onPageResume() }
    fun clearMessage() { controller.clearMessage() }
    fun dismissNotice() { controller.dismissNotice() }
    fun dismissLoginPrompt() { controller.dismissLoginPrompt() }
    fun restorePrompts() { controller.restorePrompts() }
    fun refreshAll(silent: Boolean = false) { controller.refreshAll(silent) }
    fun openDevice(device: YiheDevice) { controller.openDevice(device) }
    fun closeDeviceSheet() { controller.closeDeviceSheet() }
    fun selectMode(chooseIdx: Int) { controller.selectMode(chooseIdx) }
    fun refreshSingleDevice(device: YiheDevice) { controller.refreshSingleDevice(device) }
    fun lookupAndOpen(rawInput: String, saveAsFavorite: Boolean) { controller.lookupAndOpen(rawInput, saveAsFavorite) }
    fun toggleFavorite(device: YiheDevice) { controller.toggleFavorite(device) }
    fun removeDevice(devMac: String) { controller.removeDevice(devMac) }
    fun sendSmsCode(phone: String) { controller.sendSmsCode(phone) }
    fun loginBySms(phone: String, code: String, onSuccess: () -> Unit = {}) { controller.loginBySms(phone, code, onSuccess) }
    fun loginByPassword(phone: String, password: String, onSuccess: () -> Unit = {}) { controller.loginByPassword(phone, password, onSuccess) }
    fun logout() { controller.logout() }
    fun startDevice(device: YiheDevice, mode: YiheMode) { controller.startDevice(device, mode) }
}

/**
 * External payment launchers (Alipay MiniProgram + Official Yihe App for WeChat recharge).
 * Intentionally excludes WeChat MiniProgram because STDU (sysUseFlag=6) disables it.
 */
object LaundryExternalLauncher {
    fun openAlipayMiniProgram(context: Context, devMac: String?) {
        val (directScheme, webFallback) = YiheLaundryApi.buildAlipayMiniProgramSchemes(devMac)
        if (tryStartView(context, directScheme, YiheLaundryApi.ALIPAY_PACKAGE)) return
        if (tryStartView(context, directScheme, null)) return
        if (tryStartView(context, webFallback, null)) return
        Toast.makeText(context, "未检测到支付宝，请先安装支付宝客户端", Toast.LENGTH_SHORT).show()
    }

    fun openYiheAppForWeChatRecharge(context: Context) {
        val launch = context.packageManager.getLaunchIntentForPackage(YiheLaundryApi.YIHE_PACKAGE)
        if (launch == null) {
            Toast.makeText(context, "未安装「一合物联」App，请先在应用商店下载或改用支付宝小程序", Toast.LENGTH_LONG).show()
            return
        }
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(launch) }.onFailure {
            Toast.makeText(context, "无法打开「一合物联」App", Toast.LENGTH_SHORT).show()
        }
    }

    private fun tryStartView(context: Context, uri: String, pkg: String?): Boolean {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uri)).apply {
            if (pkg != null) setPackage(pkg)
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            if (intent.resolveActivity(context.packageManager) == null) return false
            context.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        } catch (_: IllegalArgumentException) {
            false
        }
    }
}
