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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.kiespro.stdu.data.laundry.*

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

class LaundryViewModel(app: Application) : AndroidViewModel(app) {
    private val store by lazy { LaundryStore(app) }
    private val api by lazy { YiheLaundryApi() }

    private val _state = MutableStateFlow(LaundryUiState())
    val state = _state.asStateFlow()

    private var smsTimerJob: Job? = null
    private var refreshJob: Job? = null

    private val hydrateJob: Job = viewModelScope.launch {
        val (acc, devs, noticeDismissed, loginDismissed) = withContext(Dispatchers.IO) {
            listOf(
                store.loadAccount(),
                store.loadDevices(),
                store.isNoticeDismissed(),
                store.isLoginPromptDismissed(),
            )
        }
        @Suppress("UNCHECKED_CAST")
        val loadedAccount = acc as YiheAccount?
        @Suppress("UNCHECKED_CAST")
        val loadedDevices = devs as List<YiheDevice>
        val loadedNotice = noticeDismissed as Boolean
        val loadedLogin = loginDismissed as Boolean
        _state.update { cur ->
            cur.copy(
                account = cur.account ?: loadedAccount,
                devices = cur.devices.ifEmpty { loadedDevices },
                noticeDismissed = cur.noticeDismissed || loadedNotice,
                loginPromptDismissed = cur.loginPromptDismissed || loadedLogin,
            )
        }
    }

    private suspend fun persistAccount(account: YiheAccount) {
        withContext(Dispatchers.IO) { store.saveAccount(account) }
    }

    fun onPageResume() {
        refreshAll(silent = true)
    }

    fun clearMessage() {
        _state.update { it.copy(message = null, error = false) }
    }

    fun dismissNotice() {
        store.setNoticeDismissed(true)
        _state.update { it.copy(noticeDismissed = true) }
    }

    fun dismissLoginPrompt() {
        store.setLoginPromptDismissed(true)
        _state.update { it.copy(loginPromptDismissed = true) }
    }

    fun restorePrompts() {
        store.setNoticeDismissed(false)
        store.setLoginPromptDismissed(false)
        _state.update { it.copy(noticeDismissed = false, loginPromptDismissed = false) }
    }

    fun refreshAll(silent: Boolean = false) {
        if (refreshJob?.isActive == true) return
        refreshJob = viewModelScope.launch {
            hydrateJob.join()
            val snapshot = _state.value
            val devices = snapshot.devices
            val active = snapshot.activeDevice
            val targets = buildList {
                addAll(devices)
                if (active != null && none { it.devMac == active.devMac }) add(active)
            }
            if (!silent) {
                _state.update { it.copy(refreshing = true, message = null, error = false) }
            }
            _state.update { it.copy(loadingStatusMacs = it.loadingStatusMacs + targets.map { d -> d.devMac }) }
            try {
                coroutineScope {
                    val accDeferred = snapshot.account?.let { acc ->
                        async { runCatching { api.queryAccountInfo(acc.phone, acc.ispId, acc.accId) } }
                    }
                    val statusJobs = targets.map { d ->
                        async {
                            d.devMac to runCatching {
                                api.getDeviceStatus(
                                    ispId = d.ispId.takeIf { it > 0 } ?: YiheLaundryApi.DEFAULT_STDU_ISP_ID,
                                    devMac = d.devMac,
                                    accTel = snapshot.account?.phone ?: "0",
                                )
                            }
                        }
                    }

                    accDeferred?.await()?.onSuccess { freshAcc ->
                        persistAccount(freshAcc)
                        _state.update { it.copy(account = freshAcc) }
                    }

                    val updatedStatuses = _state.value.statuses.toMutableMap()
                    var anyFailed = false
                    statusJobs.awaitAll().forEach { (mac, res) ->
                        res.onSuccess { st -> updatedStatuses[mac] = st }
                            .onFailure { anyFailed = true }
                    }
                    _state.update {
                        it.copy(
                            statuses = updatedStatuses,
                            loadingStatusMacs = it.loadingStatusMacs - targets.map { d -> d.devMac }.toSet(),
                            refreshing = false,
                            message = if (!silent && anyFailed && targets.isNotEmpty()) "部分设备状态刷新失败，请稍后重试" else it.message,
                            error = if (!silent && anyFailed && targets.isNotEmpty()) true else it.error,
                        )
                    }
                }
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        loadingStatusMacs = emptySet(),
                        refreshing = false,
                        message = if (silent) it.message else (e.message ?: "刷新失败"),
                        error = if (silent) it.error else true,
                    )
                }
            }
        }
    }

    fun openDevice(device: YiheDevice) {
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
        if (_state.value.busy) return
        _state.update { it.copy(activeDevice = null, selectedChooseIdx = null) }
    }

    fun selectMode(chooseIdx: Int) {
        _state.update { it.copy(selectedChooseIdx = chooseIdx) }
    }

    fun refreshSingleDevice(device: YiheDevice) {
        viewModelScope.launch {
            _state.update { it.copy(loadingStatusMacs = it.loadingStatusMacs + device.devMac) }
            val acc = _state.value.account
            val statusRes = runCatching {
                api.getDeviceStatus(
                    ispId = device.ispId.takeIf { it > 0 } ?: YiheLaundryApi.DEFAULT_STDU_ISP_ID,
                    devMac = device.devMac,
                    accTel = acc?.phone ?: "0",
                )
            }
            if (acc != null) {
                runCatching { api.queryAccountInfo(acc.phone, acc.ispId, acc.accId) }.onSuccess { fresh ->
                    persistAccount(fresh)
                    _state.update { it.copy(account = fresh) }
                }
            }
            _state.update { s ->
                val nextMap = s.statuses.toMutableMap()
                statusRes.onSuccess { nextMap[device.devMac] = it }
                s.copy(
                    statuses = nextMap,
                    loadingStatusMacs = s.loadingStatusMacs - device.devMac,
                    message = statusRes.exceptionOrNull()?.message ?: s.message,
                    error = if (statusRes.isFailure) true else s.error,
                )
            }
        }
    }

    fun lookupAndOpen(rawInput: String, saveAsFavorite: Boolean) {
        val devMac = YiheLaundryApi.parseDevMac(rawInput)
        if (devMac == null) {
            _state.update { it.copy(message = "未识别到一合物联设备编号（格式如 YH2436000903）", error = true) }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(busy = true, busyHint = "正在查询洗衣机信息…", message = null, error = false) }
            try {
                val acc = _state.value.account
                val device = api.getDevParaByMac(devMac, accTel = acc?.phone ?: "0", ispId = 0)
                val status = runCatching {
                    api.getDeviceStatus(
                        ispId = device.ispId.takeIf { it > 0 } ?: YiheLaundryApi.DEFAULT_STDU_ISP_ID,
                        devMac = device.devMac,
                        accTel = acc?.phone ?: "0",
                    )
                }.getOrNull()

                val nextDevices = if (saveAsFavorite) {
                    val existing = _state.value.devices.filterNot { it.devMac == device.devMac }
                    (listOf(device) + existing).also(store::saveDevices)
                } else {
                    // If already saved, refresh its metadata (name/modes) silently.
                    val existing = _state.value.devices
                    if (existing.any { it.devMac == device.devMac }) {
                        existing.map { if (it.devMac == device.devMac) device else it }.also(store::saveDevices)
                    } else {
                        existing
                    }
                }

                _state.update { s ->
                    val nextStatuses = if (status != null) s.statuses + (device.devMac to status) else s.statuses
                    s.copy(
                        devices = nextDevices,
                        statuses = nextStatuses,
                        activeDevice = device,
                        selectedChooseIdx = null,
                        busy = false,
                        busyHint = null,
                        message = if (saveAsFavorite) "已添加常用洗衣机「${device.devName}」" else null,
                        error = false,
                    )
                }
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        busy = false,
                        busyHint = null,
                        message = e.message ?: "查询设备失败，请重试",
                        error = true,
                    )
                }
            }
        }
    }

    fun toggleFavorite(device: YiheDevice) {
        val current = _state.value.devices
        val exists = current.any { it.devMac == device.devMac }
        val next = if (exists) current.filterNot { it.devMac == device.devMac } else listOf(device) + current
        store.saveDevices(next)
        _state.update {
            it.copy(
                devices = next,
                message = if (exists) "已移出常用洗衣机" else "已加入常用洗衣机",
                error = false,
            )
        }
    }

    fun removeDevice(devMac: String) {
        val next = _state.value.devices.filterNot { it.devMac == devMac }
        store.saveDevices(next)
        _state.update { it.copy(devices = next) }
    }

    fun sendSmsCode(phone: String) {
        if (!YiheLaundryApi.isValidPhone(phone)) {
            _state.update { it.copy(message = "请输入正确的 11 位手机号", error = true) }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(busy = true, busyHint = "正在发送验证码…", message = null, error = false) }
            try {
                api.sendSmsCode(phone)
                _state.update { it.copy(busy = false, busyHint = null, message = "验证码已发送，请查收短信", error = false) }
                startSmsCountdown()
            } catch (e: Exception) {
                _state.update {
                    it.copy(busy = false, busyHint = null, message = e.message ?: "发送验证码失败", error = true)
                }
            }
        }
    }

    fun loginBySms(phone: String, code: String, onSuccess: () -> Unit = {}) {
        if (!YiheLaundryApi.isValidPhone(phone)) {
            _state.update { it.copy(message = "请输入正确的 11 位手机号", error = true) }
            return
        }
        if (code.trim().length < 4) {
            _state.update { it.copy(message = "请输入短信验证码", error = true) }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(busy = true, busyHint = "正在登录…", message = null, error = false) }
            try {
                val account = api.loginBySms(phone, code)
                val hydrated = hydrateAfterLogin(account)
                persistAccount(hydrated)
                _state.update {
                    it.copy(
                        account = hydrated,
                        busy = false,
                        busyHint = null,
                        message = "一合物联登录成功",
                        error = false,
                    )
                }
                onSuccess()
                refreshAll(silent = true)
            } catch (e: Exception) {
                _state.update {
                    it.copy(busy = false, busyHint = null, message = e.message ?: "短信登录失败", error = true)
                }
            }
        }
    }

    fun loginByPassword(phone: String, password: String, onSuccess: () -> Unit = {}) {
        if (!YiheLaundryApi.isValidPhone(phone)) {
            _state.update { it.copy(message = "请输入正确的 11 位手机号", error = true) }
            return
        }
        if (password.isBlank()) {
            _state.update { it.copy(message = "请输入密码", error = true) }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(busy = true, busyHint = "正在登录…", message = null, error = false) }
            try {
                val account = api.loginByPassword(phone, password)
                val hydrated = hydrateAfterLogin(account)
                persistAccount(hydrated)
                _state.update {
                    it.copy(
                        account = hydrated,
                        busy = false,
                        busyHint = null,
                        message = "一合物联登录成功",
                        error = false,
                    )
                }
                onSuccess()
                refreshAll(silent = true)
            } catch (e: Exception) {
                _state.update {
                    it.copy(busy = false, busyHint = null, message = e.message ?: "密码登录失败", error = true)
                }
            }
        }
    }

    fun logout() {
        store.clearAccount()
        _state.update { it.copy(account = null, message = "已退出一合物联账户", error = false) }
    }

    /**
     * Native 4G balance start matching official XiYiDeviceActivity flow:
     * 1. Ensure ispId is bound + refresh account balance & device status
     * 2. Verify online, idle, and balance >= mode.priceLi
     * 3. createXfOrder -> delay 1s -> downQueryCmd -> poll status (3s / 6s / 9s) for heartbeat advance
     * 4. Auto cancelXfOrder (+ stopXfOrder if assigned) if machine does not respond
     */
    fun startDevice(device: YiheDevice, mode: YiheMode) {
        val currentAcc = _state.value.account
        if (currentAcc == null) {
            _state.update { it.copy(message = "请先登录一合物联账户，或使用支付宝小程序直付", error = true) }
            return
        }
        if (!device.is4G) {
            _state.update {
                it.copy(
                    message = "该机器为蓝牙连接款（非 4G），请使用支付宝小程序或官方 App 启动",
                    error = true,
                )
            }
            return
        }
        if (_state.value.busy) return

        viewModelScope.launch {
            _state.update { it.copy(busy = true, busyHint = "正在核验余额与机器状态…", message = null, error = false) }
            try {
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

                delay(1000L)
                _state.update { it.copy(busyHint = "正在确认洗衣机响应…") }
                runCatching { api.downQueryCmd(acc.phone, effectiveIspId, device.devId, device.devMac) }

                var confirmed = false
                var latestStatus = preStatus
                for (attempt in 0 until 3) {
                    delay(3000L)
                    val checked = runCatching {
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
                    _state.update { it.copy(busyHint = "设备未响应，正在自动撤单退费…") }
                    runCatching {
                        api.cancelOrder(acc.phone, device.devMac, effectiveIspId, device.devId, order.orderId)
                    }
                    if (latestStatus.lastAccId == acc.accId.toString()) {
                        runCatching {
                            api.stopOrder(acc.phone, device.devMac, effectiveIspId, device.devId, order.orderId)
                        }
                    }
                    acc = runCatching { api.queryAccountInfo(acc.phone, effectiveIspId, acc.accId) }
                        .getOrDefault(acc).also { persistAccount(it) }
                    _state.update {
                        it.copy(
                            account = acc,
                            busy = false,
                            busyHint = null,
                            message = "设备响应超时，已自动取消订单，费用将退回账户余额",
                            error = true,
                        )
                    }
                    return@launch
                }

                acc = runCatching { api.queryAccountInfo(acc.phone, effectiveIspId, acc.accId) }
                    .getOrDefault(acc).also { persistAccount(it) }
                _state.update {
                    it.copy(
                        account = acc,
                        activeDevice = null,
                        selectedChooseIdx = null,
                        busy = false,
                        busyHint = null,
                        message = "已启动「${device.devName}」· ${mode.label}（¥${YiheLaundryApi.formatCompactPrice(mode.priceLi)}）",
                        error = false,
                    )
                }
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        busy = false,
                        busyHint = null,
                        message = e.message ?: "启动失败，请检查网络后重试",
                        error = true,
                    )
                }
            }
        }
    }

    private suspend fun hydrateAfterLogin(account: YiheAccount): YiheAccount {
        if (account.ispId > 0) {
            return runCatching { api.queryAccountInfo(account.phone, account.ispId, account.accId) }
                .getOrDefault(account)
        }
        val bound = runCatching { api.bindIsp(account.phone, YiheLaundryApi.DEFAULT_STDU_ISP_ID, account.accId) }
            .getOrDefault(account)
        return runCatching { api.queryAccountInfo(bound.phone, bound.ispId, bound.accId) }
            .getOrDefault(bound)
    }

    private fun startSmsCountdown() {
        smsTimerJob?.cancel()
        smsTimerJob = viewModelScope.launch {
            for (sec in 60 downTo 0) {
                _state.update { it.copy(smsSeconds = sec) }
                if (sec > 0) delay(1000L)
            }
        }
    }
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
