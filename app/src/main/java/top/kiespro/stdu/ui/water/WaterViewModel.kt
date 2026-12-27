package top.kiespro.stdu.ui.water

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import top.kiespro.stdu.data.water.*
import java.io.IOException
import java.util.*
import java.util.concurrent.atomic.AtomicLong

data class TmallSyncStep(
    val index: Int,
    val name: String,
    val passed: Boolean,
    val detail: String,
)

data class TmallSyncDiagnostic(
    val source: String,
    val steps: List<TmallSyncStep>,
    val guide: String,
    val succeeded: Boolean,
) {
    fun formatReport(): String = buildString {
        appendLine("[铁大通 · 天猫校园导入诊断] 方式=$source 结果=${if (succeeded) "成功" else "失败"}")
        steps.forEach { s ->
            appendLine("${if (s.passed) "✓" else "✗"} 步骤${s.index} ${s.name}: ${s.detail}")
        }
        if (guide.isNotBlank()) appendLine("处理建议: $guide")
    }.trim()
}

data class WaterUiState(
    val provider: WaterProvider = WaterProvider.TMALL,
    // 天猫校园
    val tmallLoggedIn: Boolean = false,
    val tmallAccount: String = "",
    val tmallDevices: List<WaterDevice> = emptyList(),
    val tmallSelectedId: String = "",
    val tmallSyncDiag: TmallSyncDiagnostic? = null,
    // 天猫校园每日 0.1 元饮水券（淘宝闪购 .ele.me 独立会话）
    val voucherLoggedIn: Boolean = false,
    val voucherDismissed: Boolean = false,
    val voucherClaimedToday: Boolean = false,
    val voucherBusy: Boolean = false,
    val voucherExpired: Boolean = false,
    val voucherNote: String = "",
    // 慧生活798
    val life798LoggedIn: Boolean = false,
    val life798Configured: Boolean = false,
    val phone: String = "",
    val graphCode: String = "",
    val smsCode: String = "",
    val captcha: Bitmap? = null,
    val smsSeconds: Int = 0,
    val life798Devices: List<WaterDevice> = emptyList(),
    val life798SelectedId: String = "",
    // 公共状态
    val busy: Boolean = false,
    val processingDeviceId: String? = null,
    val lastQuickDevice: WaterDevice? = null,
    val message: String? = null,
    val error: Boolean = false,
    val tmallStartSeconds: Int = 0,
    val life798StartSeconds: Int = 0,
    val refreshFailed: Boolean = false,
    // 天猫校园配套版（tmcampus-*-lspatched.apk）更新检测结果
    val tmcampusUpdate: top.kiespro.stdu.data.update.TmcampusUpdateInfo? = null,
) {
    val loggedIn: Boolean
        get() = if (provider == WaterProvider.TMALL) tmallLoggedIn else life798LoggedIn

    val anyLoggedIn: Boolean
        get() = tmallLoggedIn || life798LoggedIn

    val account: String
        get() = if (provider == WaterProvider.TMALL) tmallAccount else phone

    val accountSummary: String
        get() = when {
            tmallLoggedIn && life798LoggedIn -> "天猫校园 · 慧生活798"
            tmallLoggedIn -> "天猫校园 (${WaterSessionImport.maskAccount(tmallAccount)})"
            life798LoggedIn -> "慧生活798 (${WaterSessionImport.maskAccount(phone)})"
            else -> ""
        }

    val devices: List<WaterDevice>
        get() = if (provider == WaterProvider.TMALL) tmallDevices else life798Devices

    val selectedId: String
        get() = if (provider == WaterProvider.TMALL) tmallSelectedId else life798SelectedId

    val device: WaterDevice?
        get() = devices.firstOrNull { it.id == selectedId }

    val startSeconds: Int
        get() = if (provider == WaterProvider.TMALL) tmallStartSeconds else life798StartSeconds

    val validPhone: Boolean
        get() = phone.matches(Regex("^1\\d{10}$"))
}

class WaterViewModel(application: Application) : AndroidViewModel(application) {
    private val api798 by lazy { Life798WaterApi() }
    private val store by lazy { WaterStore(application) }
    private val apkDownloader get() = (getApplication<Application>() as top.kiespro.stdu.TimetableApp).container.apkDownloader
    private val appScope
        get() = (getApplication<Application>() as? top.kiespro.stdu.TimetableApp)?.container?.appScope ?: viewModelScope

    val apkDownloadState: kotlinx.coroutines.flow.StateFlow<top.kiespro.stdu.data.update.ApkDownloadState>
        get() = apkDownloader.state

    private val voucherStoreMutex = Mutex()
    private val tmallStoreMutex = Mutex()
    private val voucherGeneration = AtomicLong(0L)
    private val tmallGeneration = AtomicLong(0L)

    // Main-thread confined immutable cookie snapshots.
    private var tmallCookies: Map<String, String> = emptyMap()
    private var voucherCookies: Map<String, String> = emptyMap()
    private var voucherUserId: String = ""
    private var voucherClaimJob: Job? = null
    private var enterJob: Job? = null
    private var tmcampusCheckedOnce = false
    private var tmcampusChecking = false
    private var token798: String = ""
    private var captchaKey = ""
    private var smsPhone = ""
    private var tmallCooldownJob: Job? = null
    private var life798CooldownJob: Job? = null
    private var smsCooldownJob: Job? = null

    private val _state = MutableStateFlow(
        WaterUiState(life798Configured = api798.configured),
    )
    val state = _state.asStateFlow()

    // 避免构造 WaterViewModel 时在主线程同步读写加密 SharedPreferences 阻塞冷启动首帧。
    private val hydrateJob: Job = viewModelScope.launch(Dispatchers.IO) {
        val savedProvider = store.activeProvider()
        val savedTmallCookies = store.tmallCookies().toMap()
        val savedTmallAccount = store.tmallAccountId()
        val savedTmallDevices = store.devicesTmall()
        val savedTmallSelected = store.selectedIdTmall()
        val savedVoucherCookies = store.elemeVoucherCookies().toMap()
        val savedVoucherUserId = store.elemeVoucherUserId()
        val savedVoucherDismissed = store.isVoucherDismissed()
        val savedVoucherClaimed = store.isVoucherClaimedToday()
        val savedVoucherNote = if (savedVoucherClaimed) store.voucherNote() else ""
        val savedToken798 = store.token798()
        val savedPhone798 = store.phone798()
        val savedDevices798 = store.devices798()
        val savedSelected798 = store.selectedId798()

        withContext(Dispatchers.Main.immediate) {
            val tmallUntouched = tmallGeneration.get() == 0L
            val voucherUntouched = voucherGeneration.get() == 0L
            if (tmallUntouched && tmallCookies.isEmpty()) tmallCookies = savedTmallCookies
            if (voucherUntouched && voucherCookies.isEmpty()) voucherCookies = savedVoucherCookies
            if (voucherUntouched && voucherUserId.isBlank()) voucherUserId = savedVoucherUserId
            if (token798.isBlank()) token798 = savedToken798
            _state.update { cur ->
                if (cur.busy) cur else cur.copy(
                    provider = savedProvider,
                    tmallLoggedIn = !tmallCookies["cookie2"].isNullOrBlank(),
                    tmallAccount = cur.tmallAccount.ifBlank { if (tmallUntouched) savedTmallAccount else "" },
                    tmallDevices = cur.tmallDevices.ifEmpty { savedTmallDevices },
                    tmallSelectedId = cur.tmallSelectedId.ifBlank { savedTmallSelected },
                    voucherLoggedIn = voucherCookies.isNotEmpty(),
                    voucherDismissed = if (voucherUntouched) savedVoucherDismissed else cur.voucherDismissed,
                    voucherClaimedToday = if (voucherUntouched) savedVoucherClaimed else cur.voucherClaimedToday,
                    voucherNote = cur.voucherNote.ifBlank { if (voucherUntouched) savedVoucherNote else "" },
                    life798LoggedIn = token798.isNotBlank(),
                    phone = cur.phone.ifBlank { savedPhone798 },
                    life798Devices = cur.life798Devices.ifEmpty { savedDevices798 },
                    life798SelectedId = cur.life798SelectedId.ifBlank { savedSelected798 },
                )
            }
        }
    }

    internal data class StoredUnlockOutcome(
        val provider: WaterProvider,
        val message: String,
        val error: Boolean = false,
        val updatedTmallCookies: Map<String, String>? = null,
        val tmallExpired: Boolean = false,
        val life798Expired: Boolean = false,
    )

    private data class TmallCouponPlan(
        val promotionDetail: Map<String, Any?>? = null,
        val smartSelect: Boolean = false,
        val source: String = "FAST_START",
        val hint: String = "",
    )

    internal companion object {
        val PAYMENT_FALLBACK_CODES = setOf(-82, -88, -20)

        private fun validateTmallDeviceInfo(info: WaterDeviceInfo) {
            if (!info.online) throw IOException("饮水机当前离线，请稍后再试")
            if (!info.inBusinessTime) throw IOException("当前不在饮水机营业时间内")
            if (info.faultText.isNotBlank()) throw IOException("设备故障：${info.faultText}")
            if (!info.canUse) throw IOException("饮水机当前不可用，请稍后再试")
        }

        private suspend fun resolveTmallCoupon(
            api: TmallWaterApi,
            info: WaterDeviceInfo?,
            voucherClaimedToday: Boolean,
        ): TmallCouponPlan {
            if (info == null) return TmallCouponPlan(smartSelect = true, source = "")
            val result = withContext(Dispatchers.IO) {
                try {
                    Result.success(api.fetchUsableCoupons(info))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Result.failure(e)
                }
            }
            return result.fold(
                onSuccess = { list ->
                    val chosen = list.firstOrNull { it.isExchange } ?: list.firstOrNull()
                    if (chosen != null) {
                        TmallCouponPlan(
                            promotionDetail = chosen.promotionDetail,
                            source = "",
                            hint = "（已用券：${chosen.name}）",
                        )
                    } else {
                        TmallCouponPlan(
                            hint = if (voucherClaimedToday) "（未查到可用券）" else "",
                        )
                    }
                },
                onFailure = { err ->
                    val code = (err as? MtopError)?.code ?: err.javaClass.simpleName
                    TmallCouponPlan(
                        smartSelect = true,
                        source = "",
                        hint = "（查券异常:$code，已尝试智能选券）",
                    )
                },
            )
        }

        private suspend fun prepareTmallClient(store: WaterStore): Pair<MtopClient, Map<String, String>?> {
            val savedCookies = withContext(Dispatchers.IO) { store.tmallCookies() }
            if (savedCookies["cookie2"].isNullOrBlank()) throw IOException("天猫校园登录态已失效，请重新同步")
            val activeCookies = LinkedHashMap(savedCookies)
            var refreshed: Map<String, String>? = null
            withContext(Dispatchers.IO) { CookiePuller.pull() }?.let { pulled ->
                if (pulled != savedCookies && withContext(Dispatchers.IO) { TmallWaterApi(MtopClient(LinkedHashMap(pulled))).campusProbeOk() }) {
                    activeCookies.clear()
                    activeCookies.putAll(pulled)
                    val snapshot = pulled.toMap()
                    withContext(Dispatchers.IO) { store.saveTmallCookies(snapshot) }
                    refreshed = snapshot
                }
            }
            return MtopClient(activeCookies) to refreshed
        }

        private suspend fun executeTmallDeviceUnlock(
            store: WaterStore,
            target: WaterDevice,
            voucherClaimedToday: Boolean,
        ): Pair<String, Map<String, String>?> {
            val resNo = target.id
            val (client, pulledCookies) = prepareTmallClient(store)
            val initialCookies = client.export().toMap()
            var latestCookies = pulledCookies
            val api = TmallWaterApi(client)
            val info = withContext(Dispatchers.IO) {
                try {
                    api.deviceInfo(resNo)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            }
            if (info != null) validateTmallDeviceInfo(info)
            val couponPlan = resolveTmallCoupon(api, info, voucherClaimedToday)

            withContext(Dispatchers.IO) { store.markTmallControlAttempt() }
            try {
                withContext(Dispatchers.IO) {
                    api.start(
                        resNo = resNo,
                        source = couponPlan.source,
                        smartSelectCoupon = couponPlan.smartSelect,
                        promotionDetail = couponPlan.promotionDetail,
                    )
                }
            } catch (_: java.net.SocketTimeoutException) {
                throw IOException("解锁结果未确认，请查看饮水机状态，避免重复触发")
            }
            val exported = client.export().toMap()
            if (exported != initialCookies && !exported["cookie2"].isNullOrBlank()) {
                try {
                    withContext(Dispatchers.IO) { store.saveTmallCookies(exported) }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Unlock already succeeded; ignore secondary cookie write error.
                }
                latestCookies = exported
            }
            val label = info?.name?.takeIf { it.isNotBlank() } ?: target.name
            return "「$label」已解锁${couponPlan.hint}，请按机器上的「出水」键接水" to latestCookies
        }

        private suspend fun execute798DeviceUnlock(
            store: WaterStore,
            api798: Life798WaterApi,
            id: String,
        ): String {
            val currentToken = withContext(Dispatchers.IO) { store.token798() }
            if (currentToken.isBlank()) throw WaterSessionExpired()
            // 状态预检只用于给出更准确的提示；会话过期立即上抛，普通网络错误不阻止启动请求。
            val status = withContext(Dispatchers.IO) {
                try {
                    api798.status(currentToken, id)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: WaterSessionExpired) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            }
            if (status?.offline == true) throw IOException("设备当前不在线，请稍后再试")
            if (status?.disabled == true) throw IOException("设备已被禁用，请联系管理员")
            if (status != null && !status.available) throw IOException("设备正在使用中，请稍后再试")

            withContext(Dispatchers.IO) { store.markControlAttempt() }
            try {
                withContext(Dispatchers.IO) { api798.start(currentToken, id, ptype = 91) }
            } catch (_: java.net.SocketTimeoutException) {
                throw IOException("启动结果未确认，请先查看设备状态，避免重复启动")
            } catch (e: WaterApiException) {
                if (e.code !in PAYMENT_FALLBACK_CODES) throw e
                try {
                    withContext(Dispatchers.IO) { api798.start(currentToken, id, ptype = 21) }
                } catch (_: WaterApiException) {
                    throw e
                } catch (_: java.net.SocketTimeoutException) {
                    throw IOException("启动结果未确认，请先查看设备状态，避免重复启动")
                }
            }
            return "设备已启动，请在饮水机上选择水温并接水"
        }

        internal suspend fun executeStoredDeviceUnlock(
            store: WaterStore,
            api798: Life798WaterApi,
            account: String,
            widgetDeviceId: String,
        ): StoredUnlockOutcome {
            val (fallbackProvider, _) = WaterDevice.parseWidgetDeviceId(widgetDeviceId)
            val target = withContext(Dispatchers.IO) { store.resolveWidgetTarget(widgetDeviceId, account) }
                ?: return StoredUnlockOutcome(
                    provider = fallbackProvider,
                    message = "饮水账户已退出或设备已移除，请重新选择",
                    error = true,
                )
            return try {
                when (target.provider) {
                    WaterProvider.TMALL -> {
                        if (withContext(Dispatchers.IO) { store.tmallCooldownRemaining() } > 0) {
                            throw IOException("刚发送过解锁请求，请稍后再试")
                        }
                        val claimedToday = withContext(Dispatchers.IO) { store.isVoucherClaimedToday() }
                        val (msg, updatedCookies) = executeTmallDeviceUnlock(store, target, claimedToday)
                        StoredUnlockOutcome(
                            provider = WaterProvider.TMALL,
                            message = msg,
                            updatedTmallCookies = updatedCookies,
                        )
                    }
                    WaterProvider.LIFE798 -> {
                        if (withContext(Dispatchers.IO) { store.controlCooldownRemaining() } > 0) {
                            throw IOException("刚发送过启动请求，请先确认饮水机状态")
                        }
                        val msg = execute798DeviceUnlock(store, api798, target.id)
                        StoredUnlockOutcome(
                            provider = WaterProvider.LIFE798,
                            message = msg,
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: WaterSessionExpired) {
                withContext(Dispatchers.IO) { store.expire798() }
                StoredUnlockOutcome(
                    provider = WaterProvider.LIFE798,
                    message = e.message ?: "慧生活798登录已过期",
                    error = true,
                    life798Expired = true,
                )
            } catch (e: MtopError) {
                if (e.isSessionExpired) {
                    withContext(Dispatchers.IO) { store.clearTmallSession() }
                }
                StoredUnlockOutcome(
                    provider = WaterProvider.TMALL,
                    message = e.human(),
                    error = true,
                    tmallExpired = e.isSessionExpired,
                )
            } catch (e: Exception) {
                StoredUnlockOutcome(
                    provider = target.provider,
                    message = e.message ?: "网络连接失败，请重试",
                    error = true,
                )
            }
        }
    }

    fun switchProvider(provider: WaterProvider) {
        if (_state.value.busy || _state.value.provider == provider) return
        store.setActiveProvider(provider)
        _state.update {
            it.copy(provider = provider, message = null, error = false, refreshFailed = false, lastQuickDevice = null)
        }
        if (provider == WaterProvider.TMALL && !tmcampusCheckedOnce) {
            checkTmcampusUpdate()
        }
    }

    fun enter() {
        if (enterJob?.isActive == true) return
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            hydrateJob.join()
            val voucherGen = voucherGeneration.get()
            val (claimedToday, noteText) = withContext(Dispatchers.IO) {
                val claimed = store.isVoucherClaimedToday()
                claimed to if (claimed) store.voucherNote() else ""
            }
            if (voucherGeneration.get() == voucherGen) {
                if (_state.value.voucherClaimedToday != claimedToday) {
                    _state.update {
                        it.copy(
                            voucherClaimedToday = claimedToday,
                            voucherNote = noteText,
                        )
                    }
                }
                if (voucherCookies.isNotEmpty() && !claimedToday && !_state.value.voucherExpired) {
                    claimDailyVoucher(silent = true)
                }
            }
            if (_state.value.busy) return@launch
            val tmallGen = tmallGeneration.get()
            // Silently sync from patched Tmall Campus if running in background.
            val pull = withContext(Dispatchers.IO) { CookiePuller.pullDetailed() }
            if (!_state.value.busy && tmallGeneration.get() == tmallGen) {
                when (pull) {
                    is CookiePullResult.Success -> {
                        val pulled = pull.cookies
                        if (!_state.value.tmallLoggedIn || pulled != tmallCookies) {
                            val client = MtopClient(LinkedHashMap(pulled))
                            val probe = withContext(Dispatchers.IO) { TmallWaterApi(client).probeCampusSession() }
                            if (!_state.value.busy && tmallGeneration.get() == tmallGen) {
                                when (probe) {
                                    is CampusProbeResult.Ok -> {
                                        try {
                                            adoptTmallCookies(
                                                jar = client.export(),
                                                notice = "已自动同步天猫校园登录态",
                                                expectedGen = tmallGen,
                                            )
                                        } catch (e: CancellationException) {
                                            throw e
                                        } catch (err: Exception) {
                                            if (!_state.value.tmallLoggedIn && tmallGeneration.get() == tmallGen) {
                                                val installed = withContext(Dispatchers.IO) {
                                                    top.kiespro.stdu.data.update.TmcampusUpdateChecker.readInstalled(getApplication())
                                                }
                                                _state.update {
                                                    it.copy(
                                                        tmallSyncDiag = TmallSyncDiagnostic(
                                                            source = "自动同步",
                                                            steps = listOf(
                                                                stepInstalled(installed),
                                                                TmallSyncStep(2, "连接本地同步端口", true, "已连上 127.0.0.1:${CookiePuller.PORT}（${pull.elapsedMs}ms）"),
                                                                TmallSyncStep(3, "读取并解析 Cookie", true, "共 ${pull.keyNames.size} 项，含 cookie2"),
                                                                TmallSyncStep(4, "校园身份校验", true, "通过（_m_h5_tk=${if (probe.tokenPresent) "正常" else "空"}）"),
                                                                TmallSyncStep(5, "本机加密保存", false, "${err.javaClass.simpleName}: ${err.message ?: "保存失败"}"),
                                                            ),
                                                            guide = "本机加密存储写入失败，请重试或重启应用后再同步。",
                                                            succeeded = false,
                                                        ),
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    is CampusProbeResult.Failed -> {
                                        if (!_state.value.tmallLoggedIn && tmallGeneration.get() == tmallGen) {
                                            val installed = withContext(Dispatchers.IO) {
                                                top.kiespro.stdu.data.update.TmcampusUpdateChecker.readInstalled(getApplication())
                                            }
                                            _state.update {
                                                it.copy(
                                                    tmallSyncDiag = TmallSyncDiagnostic(
                                                        source = "自动同步",
                                                        steps = listOf(
                                                            stepInstalled(installed),
                                                            TmallSyncStep(2, "连接本地同步端口", true, "已连上 127.0.0.1:${CookiePuller.PORT}（${pull.elapsedMs}ms）"),
                                                            TmallSyncStep(3, "读取并解析 Cookie", true, "共 ${pull.keyNames.size} 项，键=${pull.keyNames.take(8).joinToString(",")}"),
                                                            TmallSyncStep(4, "校园身份校验", false, "${probe.code}：${probe.detail}（Set-Cookie=${probe.setCookieCount}）"),
                                                        ),
                                                        guide = probe.guide,
                                                        succeeded = false,
                                                    ),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    is CookiePullResult.Failed -> {
                        // Only surface silent-sync diagnostics when patched Tmall Campus port was actually reachable
                        // (e.g. user opened patched Tmall Campus and switched back, but cookie wasn't ready yet).
                        if (!_state.value.tmallLoggedIn && pull.portReachable && tmallGeneration.get() == tmallGen) {
                            val installed = withContext(Dispatchers.IO) {
                                top.kiespro.stdu.data.update.TmcampusUpdateChecker.readInstalled(getApplication())
                            }
                            val steps = buildList {
                                add(stepInstalled(installed))
                                if (pull.stage == PullFailureStage.READ_TIMEOUT) {
                                    add(TmallSyncStep(2, "连接本地同步端口", false, "${pull.summary}（${pull.detail}）"))
                                } else {
                                    add(TmallSyncStep(2, "连接本地同步端口", true, "已连上 127.0.0.1:${CookiePuller.PORT}"))
                                    add(TmallSyncStep(3, "读取并解析 Cookie", false, "${pull.summary}（${pull.detail}）"))
                                }
                            }
                            _state.update {
                                it.copy(
                                    tmallSyncDiag = TmallSyncDiagnostic(
                                        source = "自动同步",
                                        steps = steps,
                                        guide = pull.guide,
                                        succeeded = false,
                                    ),
                                )
                            }
                        }
                    }
                }
            }
            if (_state.value.provider == WaterProvider.LIFE798 && token798.isNotBlank()) {
                refresh()
            }
            refreshInstalledTmcampus()
            if (_state.value.provider == WaterProvider.TMALL && !tmcampusCheckedOnce) {
                checkTmcampusUpdate()
            }
        }
        enterJob = job
        job.start()
    }

    fun message(text: String) {
        _state.update { it.copy(message = text, error = true, lastQuickDevice = null) }
    }

    fun logout(target: WaterProvider = _state.value.provider) {
        if (_state.value.busy) return
        runAction {
            when (target) {
                WaterProvider.TMALL -> {
                    val clearGen = tmallGeneration.incrementAndGet()
                    enterJob?.cancel()
                    tmallCookies = emptyMap()
                    withContext(Dispatchers.IO) {
                        tmallStoreMutex.withLock {
                            if (tmallGeneration.get() == clearGen) {
                                store.clearTmallSession()
                            }
                        }
                    }
                    _state.update {
                        it.copy(
                            tmallLoggedIn = false,
                            tmallAccount = "",
                            refreshFailed = false,
                            lastQuickDevice = null,
                            message = "已清除天猫校园登录态",
                        )
                    }
                }
                WaterProvider.LIFE798 -> {
                    withContext(Dispatchers.IO) { store.expire798() }
                    token798 = ""
                    captchaKey = ""
                    smsPhone = ""
                    _state.update {
                        it.copy(
                            life798LoggedIn = false,
                            captcha = null,
                            graphCode = "",
                            smsCode = "",
                            refreshFailed = false,
                            lastQuickDevice = null,
                            message = "已退出慧生活798账户",
                        )
                    }
                }
            }
        }
    }

    // ---------------- 天猫校园登录态获取 ----------------

    fun syncFromTmall() {
        runAction {
            val steps = mutableListOf<TmallSyncStep>()
            val installed = withContext(Dispatchers.IO) {
                top.kiespro.stdu.data.update.TmcampusUpdateChecker.readInstalled(getApplication())
            }
            steps += stepInstalled(installed)
            if (!installed.installed) {
                val guide = "未检测到天猫校园（com.tmall.campus.and），请先点击上方卡片下载安装「天猫校园饮水配套版」，打开登录后再同步。"
                _state.update { it.copy(tmallSyncDiag = TmallSyncDiagnostic("本地同步", steps, guide, false)) }
                throw IOException("步骤 1/5 失败：未安装天猫校园")
            }

            val pull = withContext(Dispatchers.IO) { CookiePuller.pullDetailed() }
            when (pull) {
                is CookiePullResult.Failed -> {
                    when (pull.stage) {
                        PullFailureStage.CONNECT_REFUSED,
                        PullFailureStage.READ_TIMEOUT,
                        PullFailureStage.SOCKET_ERROR,
                        -> {
                            steps += TmallSyncStep(2, "连接本地同步端口", false, "${pull.summary}（${pull.detail}）")
                            _state.update { it.copy(tmallSyncDiag = TmallSyncDiagnostic("本地同步", steps, pull.guide, false)) }
                            throw IOException("步骤 2/5 失败：${pull.summary}")
                        }
                        else -> {
                            steps += TmallSyncStep(2, "连接本地同步端口", true, "已连上 127.0.0.1:${CookiePuller.PORT}")
                            steps += TmallSyncStep(3, "读取并解析 Cookie", false, "${pull.summary}（${pull.detail}）")
                            _state.update { it.copy(tmallSyncDiag = TmallSyncDiagnostic("本地同步", steps, pull.guide, false)) }
                            throw IOException("步骤 3/5 失败：${pull.summary}")
                        }
                    }
                }
                is CookiePullResult.Success -> {
                    steps += TmallSyncStep(2, "连接本地同步端口", true, "已连上 127.0.0.1:${CookiePuller.PORT}（${pull.elapsedMs}ms）")
                    steps += TmallSyncStep(
                        3,
                        "读取并解析 Cookie",
                        true,
                        "共 ${pull.keyNames.size} 项（含 cookie2，键=${pull.keyNames.take(8).joinToString(",")}）",
                    )
                    verifyAndAdoptTmall(
                        jar = pull.cookies,
                        successMessage = "已同步天猫校园登录态",
                        source = "本地同步",
                        priorSteps = steps,
                    )
                }
            }
        }
    }

    fun importManual(raw: String) {
        val jar = WaterSessionImport.parseManualCookies(raw)
        if (jar == null) {
            val steps = listOf(
                TmallSyncStep(3, "解析手动输入", false, "未识别到 cookie2（长度=${raw.trim().length}）"),
            )
            _state.update {
                it.copy(
                    tmallSyncDiag = TmallSyncDiagnostic(
                        source = "手动导入",
                        steps = steps,
                        guide = "请粘贴 .confong.cn 域的 cookie2 值、完整 Cookie 请求头或 JSON。",
                        succeeded = false,
                    ),
                )
            }
            return message("步骤 3/5 失败：未识别到有效的 cookie2 或 Cookie JSON")
        }
        runAction {
            val keys = jar.keys.sorted()
            val prior = listOf(
                TmallSyncStep(3, "解析手动输入", true, "共 ${keys.size} 项（键=${keys.take(8).joinToString(",")}）"),
            )
            verifyAndAdoptTmall(jar, "已导入天猫校园登录态", source = "手动导入", priorSteps = prior)
        }
    }

    private fun stepInstalled(installed: top.kiespro.stdu.data.update.InstalledTmcampus): TmallSyncStep =
        if (installed.installed) {
            TmallSyncStep(1, "检测天猫校园安装", true, "已安装 v${installed.versionName ?: "未知"}")
        } else {
            TmallSyncStep(1, "检测天猫校园安装", false, "未检测到 com.tmall.campus.and")
        }

    private suspend fun verifyAndAdoptTmall(
        jar: Map<String, String>,
        successMessage: String,
        source: String = "本地同步",
        priorSteps: List<TmallSyncStep> = emptyList(),
    ) {
        val steps = priorSteps.toMutableList()
        val client = MtopClient(LinkedHashMap(jar))
        when (val probe = withContext(Dispatchers.IO) { TmallWaterApi(client).probeCampusSession() }) {
            is CampusProbeResult.Failed -> {
                steps += TmallSyncStep(
                    4,
                    "校园身份校验",
                    false,
                    "${probe.code}：${probe.detail}（_m_h5_tk=${if (probe.tokenPresent) "已获取" else "空"}，Set-Cookie=${probe.setCookieCount}）",
                )
                _state.update { it.copy(tmallSyncDiag = TmallSyncDiagnostic(source, steps, probe.guide, false)) }
                throw IOException("步骤 4/5 失败：校园身份校验未通过（${probe.code}）")
            }
            is CampusProbeResult.Ok -> {
                steps += TmallSyncStep(
                    4,
                    "校园身份校验",
                    true,
                    "通过（_m_h5_tk=${if (probe.tokenPresent) "已获取" else "无需刷新"}）",
                )
            }
        }
        try {
            adoptTmallCookies(client.export(), successMessage)
            steps += TmallSyncStep(5, "本机加密保存", true, "已写入 Keystore 加密存储")
            _state.update { it.copy(tmallSyncDiag = null) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            steps += TmallSyncStep(5, "本机加密保存", false, "${e.javaClass.simpleName}: ${e.message ?: "存储失败"}")
            _state.update {
                it.copy(
                    tmallSyncDiag = TmallSyncDiagnostic(
                        source = source,
                        steps = steps,
                        guide = "本机加密存储写入失败，请重试；若反复出现请尝试重启手机或清除铁大通缓存后重试。",
                        succeeded = false,
                    ),
                )
            }
            throw IOException("步骤 5/5 失败：${e.message ?: "本机加密保存失败"}")
        }
    }

    private suspend fun adoptTmallCookies(
        jar: Map<String, String>,
        notice: String,
        expectedGen: Long? = null,
    ): Boolean {
        val snapshot = jar.toMap()
        val saved = withContext(Dispatchers.IO) {
            tmallStoreMutex.withLock {
                if (expectedGen != null && tmallGeneration.get() != expectedGen) return@withLock false
                store.saveTmallCookies(snapshot)
                true
            }
        }
        if (!saved || (expectedGen != null && tmallGeneration.get() != expectedGen)) return false
        tmallGeneration.incrementAndGet()
        tmallCookies = snapshot
        val account = WaterSessionImport.accountId(snapshot)
        _state.update {
            it.copy(
                tmallLoggedIn = true,
                tmallAccount = account,
                tmallSyncDiag = null,
                refreshFailed = false,
                message = notice,
                error = false,
            )
        }
        return true
    }

    // ---------------- 天猫校园每日 0.1 元饮水券（淘宝闪购自动领取） ----------------

    suspend fun confirmVoucherWebLogin(harvested: Map<String, String>): Result<String> {
        if (harvested.isEmpty()) {
            return Result.failure(IOException("未读取到登录 Cookie，请先完成手机号登录再试"))
        }
        return try {
            val startGen = withContext(Dispatchers.Main.immediate) {
                hydrateJob.join()
                voucherGeneration.get()
            }
            val api = WaterVoucherApi(LinkedHashMap(harvested))
            val userId = withContext(Dispatchers.IO) { api.checkSession() }
                ?: throw IOException("未检测到淘宝闪购登录态，请确认短信登录成功后再试")
            val savedCookies = api.exportCookies().toMap()
            val saved = withContext(Dispatchers.IO) {
                voucherStoreMutex.withLock {
                    if (voucherGeneration.get() != startGen) return@withLock false
                    store.saveElemeVoucherSession(savedCookies, userId)
                    true
                }
            }
            if (!saved) {
                throw IOException("登录状态已变更，请重试")
            }
            val sessionGen = withContext(Dispatchers.Main.immediate) {
                if (voucherGeneration.get() != startGen) {
                    throw IOException("登录状态已变更，请重试")
                }
                voucherClaimJob?.cancel()
                voucherClaimJob = null
                val nextGen = voucherGeneration.incrementAndGet()
                voucherCookies = savedCookies
                voucherUserId = userId
                _state.update {
                    it.copy(
                        voucherLoggedIn = true,
                        voucherDismissed = false,
                        voucherExpired = false,
                    )
                }
                nextGen
            }
            val outcome = try {
                withContext(Dispatchers.IO) { api.checkAndClaim(userId) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            val updatedCookies = api.exportCookies().toMap()
            val shouldPersistUpdated = withContext(Dispatchers.Main.immediate) {
                if (voucherGeneration.get() != sessionGen) {
                    throw IOException("登录状态已变更，请重试")
                }
                if (updatedCookies.isNotEmpty() && updatedCookies != voucherCookies) {
                    voucherCookies = updatedCookies
                    true
                } else {
                    false
                }
            }
            if (shouldPersistUpdated) {
                try {
                    persistVoucherSessionIfCurrent(sessionGen, updatedCookies, userId)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Initial session is already persisted; ignore secondary cookie refresh failure.
                }
            }
            withContext(Dispatchers.Main.immediate) {
                if (voucherGeneration.get() != sessionGen) {
                    throw IOException("登录状态已变更，请重试")
                }
                applyVoucherOutcome(outcome, silent = false, expectedGen = sessionGen)
            }
            val summary = when (outcome) {
                is VoucherOutcome.Claimed ->
                    if (outcome.freshlyClaimed) "已开启自动领券，今日 0.1 元饮水券已领取"
                    else "已开启自动领券，今日饮水券已领取"
                is VoucherOutcome.Unavailable -> "已开启自动领券（${outcome.reason}）"
                is VoucherOutcome.Failed -> "已开启自动领券（${outcome.reason}）"
                null -> "已开启自动领券"
            }
            Result.success(summary)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun claimDailyVoucher(silent: Boolean = false) {
        if (voucherClaimJob?.isActive == true || voucherCookies.isEmpty()) return
        val gen = voucherGeneration.get()
        val cookieSnapshot = LinkedHashMap(voucherCookies)
        val initialUid = voucherUserId
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            _state.update { it.copy(voucherBusy = true, voucherExpired = false) }
            try {
                val api = WaterVoucherApi(cookieSnapshot)
                val resolvedUid = if (initialUid.isBlank()) {
                    withContext(Dispatchers.IO) { api.checkSession().orEmpty() }
                } else {
                    initialUid
                }
                if (voucherGeneration.get() != gen) return@launch
                if (initialUid.isBlank() && resolvedUid.isNotBlank()) {
                    voucherUserId = resolvedUid
                    val initialExport = api.exportCookies().toMap()
                    if (initialExport.isNotEmpty()) {
                        voucherCookies = initialExport
                    }
                    try {
                        persistVoucherSessionIfCurrent(gen, voucherCookies, resolvedUid)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // Continue claim even if secondary uid persistence fails.
                    }
                }
                val outcome = withContext(Dispatchers.IO) { api.checkAndClaim(resolvedUid) }
                if (voucherGeneration.get() != gen) return@launch
                val updatedCookies = api.exportCookies().toMap()
                if (updatedCookies.isNotEmpty() && updatedCookies != voucherCookies) {
                    voucherCookies = updatedCookies
                    val uid = voucherUserId
                    try {
                        persistVoucherSessionIfCurrent(gen, updatedCookies, uid)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // Ignore secondary cookie refresh persistence failure.
                    }
                }
                applyVoucherOutcome(outcome, silent = silent, expectedGen = gen)
            } catch (e: CancellationException) {
                throw e
            } catch (_: VoucherSessionExpired) {
                if (voucherGeneration.get() == gen) {
                    _state.update {
                        it.copy(
                            voucherExpired = true,
                            voucherClaimedToday = false,
                            voucherNote = "淘宝闪购登录态已过期，请重新登录",
                        )
                    }
                }
            } catch (e: Exception) {
                if (!silent && voucherGeneration.get() == gen) {
                    _state.update { it.copy(voucherNote = e.message ?: "领券请求失败，可稍后重试") }
                }
            } finally {
                if (voucherGeneration.get() == gen) {
                    _state.update { it.copy(voucherBusy = false) }
                }
            }
        }
        voucherClaimJob = job
        job.start()
    }

    fun dismissVoucherPrompt() {
        store.setVoucherDismissed(true)
        _state.update { it.copy(voucherDismissed = true) }
    }

    fun restoreVoucherPrompt() {
        store.setVoucherDismissed(false)
        _state.update { it.copy(voucherDismissed = false) }
    }

    fun disconnectVoucher() {
        val clearGen = voucherGeneration.incrementAndGet()
        voucherClaimJob?.cancel()
        voucherClaimJob = null
        voucherCookies = emptyMap()
        voucherUserId = ""
        ElemeWebCookies.clearWebViewCookies()
        _state.update {
            it.copy(
                voucherLoggedIn = false,
                voucherClaimedToday = false,
                voucherBusy = false,
                voucherExpired = false,
                voucherNote = "",
            )
        }
        appScope.launch(Dispatchers.IO) {
            voucherStoreMutex.withLock {
                if (voucherGeneration.get() == clearGen) {
                    store.clearElemeVoucherSession()
                }
            }
        }
    }

    private suspend fun persistVoucherSessionIfCurrent(
        expectedGen: Long,
        cookies: Map<String, String>,
        userId: String,
    ): Boolean = withContext(Dispatchers.IO) {
        voucherStoreMutex.withLock {
            if (voucherGeneration.get() != expectedGen) return@withLock false
            store.saveElemeVoucherSession(cookies, userId)
            true
        }
    }

    private suspend fun applyVoucherOutcome(
        outcome: VoucherOutcome?,
        silent: Boolean,
        expectedGen: Long,
    ) {
        if (voucherGeneration.get() != expectedGen) return
        when (outcome) {
            is VoucherOutcome.Claimed -> {
                val persisted = withContext(Dispatchers.IO) {
                    voucherStoreMutex.withLock {
                        if (voucherGeneration.get() != expectedGen) return@withLock false
                        store.markVoucherClaimed(outcome.subtitle)
                        true
                    }
                }
                if (!persisted || voucherGeneration.get() != expectedGen) return
                _state.update { cur ->
                    val notice = if (outcome.freshlyClaimed && !cur.busy && cur.message == null) {
                        "已自动领取今日 0.1 元饮水券"
                    } else cur.message
                    cur.copy(
                        voucherLoggedIn = true,
                        voucherDismissed = false,
                        voucherClaimedToday = true,
                        voucherExpired = false,
                        voucherNote = outcome.subtitle,
                        message = notice,
                        error = if (notice != cur.message) false else cur.error,
                    )
                }
            }
            is VoucherOutcome.Unavailable -> {
                _state.update {
                    it.copy(
                        voucherLoggedIn = true,
                        voucherDismissed = false,
                        voucherExpired = false,
                        voucherNote = outcome.reason,
                    )
                }
            }
            is VoucherOutcome.Failed -> {
                _state.update {
                    it.copy(
                        voucherLoggedIn = true,
                        voucherDismissed = false,
                        voucherExpired = false,
                        voucherNote = outcome.reason,
                        message = if (!silent && !it.busy) outcome.reason else it.message,
                        error = if (!silent && !it.busy) true else it.error,
                    )
                }
            }
            null -> {
                _state.update { it.copy(voucherLoggedIn = true, voucherDismissed = false, voucherExpired = false) }
            }
        }
    }

    // ---------------- 慧生活798 登录 ----------------

    fun phone(value: String) {
        captchaKey = ""
        smsPhone = ""
        _state.update {
            it.copy(
                phone = value.filter(Char::isDigit).take(11),
                captcha = null,
                graphCode = "",
                smsCode = "",
                message = null,
            )
        }
    }

    fun graph(value: String) {
        _state.update { it.copy(graphCode = value.trim().take(12)) }
    }

    fun sms(value: String) {
        _state.update { it.copy(smsCode = value.filter(Char::isDigit).take(8)) }
    }

    fun loadCaptcha() {
        if (!_state.value.validPhone) return message("请输入正确的手机号")
        runAction {
            captchaKey = ""
            _state.update { it.copy(captcha = null, graphCode = "") }
            val key = UUID.randomUUID().toString().replace("-", "").take(10)
            val bitmap = withContext(Dispatchers.IO) {
                val bytes = api798.captcha(key)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: error("图形验证码解析失败")
            }
            captchaKey = key
            _state.update { it.copy(captcha = bitmap) }
        }
    }

    fun sendSms() {
        val s = _state.value
        if (!s.validPhone || captchaKey.isBlank() || s.graphCode.isBlank() || s.smsSeconds > 0) return
        val key = captchaKey
        runAction {
            withContext(Dispatchers.IO) { api798.sendSms(s.phone, s.graphCode, key) }
            smsPhone = s.phone
            _state.update { it.copy(message = "短信已发送，请查收", error = false) }
            countdownSms(60)
        }
    }

    fun login798() {
        val s = _state.value
        if (!s.validPhone || s.smsCode.isBlank() || smsPhone != s.phone) return message("请先获取短信验证码")
        runAction {
            val newToken = withContext(Dispatchers.IO) { api798.login(s.phone, s.smsCode) }
            withContext(Dispatchers.IO) { store.saveLogin798(newToken, s.phone) }
            token798 = newToken
            _state.update {
                it.copy(
                    life798LoggedIn = true,
                    captcha = null,
                    graphCode = "",
                    smsCode = "",
                    life798Devices = store.devices798(),
                    life798SelectedId = store.selectedId798(),
                )
            }
            refreshDevices798()
        }
    }

    // ---------------- 常用饮水机管理 ----------------

    private suspend fun syncDevices798() {
        val remote = withContext(Dispatchers.IO) { api798.devices(token798) }
        val devices = (remote + _state.value.life798Devices).distinctBy { it.id }
        val selected = _state.value.life798SelectedId.takeIf { id -> devices.any { it.id == id } }
            ?: devices.firstOrNull()?.id.orEmpty()
        store.saveDevices798(devices, selected)
        _state.update { it.copy(life798Devices = devices, life798SelectedId = selected) }
    }

    private suspend fun refreshDevices798() {
        _state.update { it.copy(refreshFailed = false) }
        try {
            syncDevices798()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.update { it.copy(refreshFailed = true) }
            throw e
        }
    }

    fun refresh() {
        when (_state.value.provider) {
            WaterProvider.TMALL -> {
                if (tmallCookies["cookie2"].isNullOrBlank()) return
                runAction {
                    _state.update { it.copy(refreshFailed = false) }
                    try {
                        refreshTmallSessionIfAvailable()
                        val client = MtopClient(LinkedHashMap(tmallCookies))
                        val api = TmallWaterApi(client)
                        if (!withContext(Dispatchers.IO) { api.campusProbeOk() }) {
                            handleTmallExpired()
                            throw IOException("天猫校园登录态已过期，请重新同步或导入")
                        }
                        val current = _state.value.device
                        if (current != null) {
                            val info = withContext(Dispatchers.IO) { api.deviceInfo(current.id) }
                            val updated = _state.value.tmallDevices.map { if (it.id == current.id) info.toSaved() else it }
                            store.saveDevicesTmall(updated, info.resNo)
                            _state.update { it.copy(tmallDevices = updated, tmallSelectedId = info.resNo) }
                        }
                        persistUpdatedTmallCookies(client)
                        _state.update { it.copy(message = "天猫校园状态正常", error = false) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        _state.update { it.copy(refreshFailed = true) }
                        throw e
                    }
                }
            }
            WaterProvider.LIFE798 -> {
                if (token798.isNotBlank()) runAction { refreshDevices798() }
            }
        }
    }

    fun select(id: String) {
        if (_state.value.busy) return
        when (_state.value.provider) {
            WaterProvider.TMALL -> {
                if (_state.value.tmallDevices.none { it.id == id }) return
                store.saveDevicesTmall(_state.value.tmallDevices, id)
                _state.update { it.copy(tmallSelectedId = id, message = null) }
            }
            WaterProvider.LIFE798 -> {
                if (_state.value.life798Devices.none { it.id == id }) return
                store.saveDevices798(_state.value.life798Devices, id)
                _state.update { it.copy(life798SelectedId = id, message = null) }
            }
        }
        top.kiespro.stdu.widget.ServiceWidgetUpdater.updateAll(getApplication())
    }

    fun removeDevice(id: String) {
        if (_state.value.busy) return
        when (_state.value.provider) {
            WaterProvider.TMALL -> {
                val remaining = _state.value.tmallDevices.filterNot { it.id == id }
                val next = if (_state.value.tmallSelectedId == id) remaining.firstOrNull()?.id.orEmpty() else _state.value.tmallSelectedId
                store.saveDevicesTmall(remaining, next)
                _state.update { it.copy(tmallDevices = remaining, tmallSelectedId = next, message = "已移除常用饮水机", error = false) }
            }
            WaterProvider.LIFE798 -> {
                val remaining = _state.value.life798Devices.filterNot { it.id == id }
                val next = if (_state.value.life798SelectedId == id) remaining.firstOrNull()?.id.orEmpty() else _state.value.life798SelectedId
                store.saveDevices798(remaining, next)
                _state.update { it.copy(life798Devices = remaining, life798SelectedId = next, message = "已从常用列表移除", error = false) }
            }
        }
        top.kiespro.stdu.widget.ServiceWidgetUpdater.updateAll(getApplication())
    }

    fun bind(raw: String, fromScan: Boolean = false) {
        val detected = DeviceIdParser.detectProvider(raw)
        val target = detected ?: _state.value.provider
        if (target != _state.value.provider) {
            store.setActiveProvider(target)
            _state.update { it.copy(provider = target) }
        }
        when (target) {
            WaterProvider.TMALL -> bindTmall(raw)
            WaterProvider.LIFE798 -> bind798(raw, fromScan)
        }
    }

    private fun bindTmall(raw: String) {
        val parsed = QrCodec.parse(raw)
            ?: return message("未识别到有效的天猫校园设备号（内容：${raw.take(48)}）")
        if (tmallCookies["cookie2"].isNullOrBlank()) {
            return message("已识别天猫校园饮水机（${parsed.code}），请先同步天猫校园登录态")
        }
        runAction {
            val client = MtopClient(LinkedHashMap(tmallCookies))
            val info = withContext(Dispatchers.IO) { TmallWaterApi(client).deviceInfo(parsed.code) }
            persistUpdatedTmallCookies(client)
            val saved = info.toSaved()
            val devices = _state.value.tmallDevices.filterNot { it.id == saved.id } + saved
            store.saveDevicesTmall(devices, saved.id)
            _state.update {
                it.copy(
                    tmallDevices = devices,
                    tmallSelectedId = saved.id,
                    lastQuickDevice = null,
                    message = "已将「${saved.name}」加入常用饮水机",
                    error = false,
                )
            }
        }
    }

    private fun bind798(raw: String, fromScan: Boolean) {
        val parsed = DeviceIdParser.normalize(raw)
        if (!Regex("[A-Za-z0-9][A-Za-z0-9_-]{5,63}").matches(parsed) || !parsed.any(Char::isDigit)) {
            return message("未识别到有效慧生活798设备编号（内容：${raw.take(48)}）")
        }
        if (token798.isBlank()) {
            return message("已识别慧生活798饮水机（$parsed），请先登录慧生活798账户")
        }
        runAction {
            val id = if (fromScan) withContext(Dispatchers.IO) { api798.resolveQrDevice(token798, parsed) } else parsed
            withContext(Dispatchers.IO) { api798.bind(token798, id) }
            val existing = _state.value.life798Devices
            val devices = if (existing.any { it.id == id }) existing else existing + WaterDevice(id, "饮水设备", provider = WaterProvider.LIFE798)
            store.saveDevices798(devices, id)
            _state.update {
                it.copy(
                    life798Devices = devices,
                    life798SelectedId = id,
                    lastQuickDevice = null,
                    message = "已加入常用慧生活798饮水机",
                    error = false,
                )
            }
            syncDevices798()
        }
    }

    /** Save the most recently scan-unlocked ad-hoc machine into presets on user tap. */
    fun saveLastQuickDevice() {
        val dev = _state.value.lastQuickDevice ?: return
        when (dev.provider) {
            WaterProvider.TMALL -> {
                val updated = _state.value.tmallDevices.filterNot { it.id == dev.id } + dev
                store.saveDevicesTmall(updated, dev.id)
                _state.update {
                    it.copy(
                        tmallDevices = updated,
                        tmallSelectedId = dev.id,
                        lastQuickDevice = null,
                        message = "已将「${dev.name}」保存为常用饮水机",
                        error = false,
                    )
                }
                top.kiespro.stdu.widget.ServiceWidgetUpdater.updateAll(getApplication())
            }
            WaterProvider.LIFE798 -> bind798(dev.id, fromScan = false)
        }
    }

    // ---------------- 扫码即开（不污染常用列表）& 常用一键开锁 ----------------

    /** Direct scan-to-unlock for any drinking machine without adding it to presets. */
    fun scanAndStart(raw: String) {
        val detected = DeviceIdParser.detectProvider(raw)
        val target = detected ?: _state.value.provider
        if (target != _state.value.provider) {
            store.setActiveProvider(target)
            _state.update { it.copy(provider = target) }
        }
        when (target) {
            WaterProvider.TMALL -> scanAndStartTmall(raw)
            WaterProvider.LIFE798 -> scanAndStart798(raw)
        }
    }

    private fun scanAndStartTmall(raw: String) {
        val parsed = QrCodec.parse(raw)
            ?: return message("未识别到有效的天猫校园饮水机二维码（内容：${raw.take(48)}）")
        if (tmallCookies["cookie2"].isNullOrBlank()) {
            return message("已识别天猫校园饮水机（${parsed.code}），请先同步天猫校园登录态后再扫码开锁")
        }
        runAction(deviceId = parsed.code) {
            if (store.tmallCooldownRemaining() > 0) {
                throw IOException("刚发送过解锁请求，请稍后再试")
            }
            val (client, refreshed) = prepareTmallClient(store)
            if (refreshed != null) {
                tmallCookies = refreshed
                _state.update { it.copy(tmallAccount = WaterSessionImport.accountId(refreshed)) }
            }
            val api = TmallWaterApi(client)
            val info = withContext(Dispatchers.IO) { api.deviceInfo(parsed.code) }
            validateTmallDeviceInfo(info)
            val couponPlan = resolveTmallCoupon(api, info, _state.value.voucherClaimedToday)

            store.markTmallControlAttempt()
            try {
                withContext(Dispatchers.IO) {
                    api.start(
                        resNo = info.resNo,
                        source = couponPlan.source,
                        smartSelectCoupon = couponPlan.smartSelect,
                        promotionDetail = couponPlan.promotionDetail,
                    )
                }
            } catch (_: java.net.SocketTimeoutException) {
                throw IOException("解锁结果未确认，请查看饮水机状态，避免重复触发")
            }
            persistUpdatedTmallCookies(client)

            val saved = info.toSaved()
            val alreadyPreset = _state.value.tmallDevices.any { it.id == saved.id }
            _state.update {
                it.copy(
                    lastQuickDevice = if (alreadyPreset) null else saved,
                    message = "「${saved.name}」已解锁${couponPlan.hint}，请按机器上的「出水」键接水",
                    error = false,
                )
            }
            countdownProvider(WaterProvider.TMALL, WaterStore.TMALL_COOLDOWN_SECONDS)
        }
    }

    private fun scanAndStart798(raw: String) {
        val parsed = DeviceIdParser.normalize(raw)
        if (!Regex("[A-Za-z0-9][A-Za-z0-9_-]{5,63}").matches(parsed) || !parsed.any(Char::isDigit)) {
            return message("未识别到有效慧生活798饮水机二维码（内容：${raw.take(48)}）")
        }
        if (token798.isBlank()) {
            return message("已识别慧生活798饮水机（$parsed），请先登录慧生活798账户后再扫码启动")
        }
        runAction(deviceId = parsed) {
            if (store.controlCooldownRemaining() > 0) {
                throw IOException("刚发送过启动请求，请先确认设备状态")
            }
            val resolvedId = withContext(Dispatchers.IO) { api798.resolveQrDevice(token798, parsed) }
            val msg = execute798DeviceUnlock(store, api798, resolvedId)
            val alreadyPreset = _state.value.life798Devices.any { it.id == resolvedId }
            _state.update {
                it.copy(
                    lastQuickDevice = if (alreadyPreset) null else WaterDevice(resolvedId, "饮水机 $resolvedId", provider = WaterProvider.LIFE798),
                    message = msg,
                    error = false,
                )
            }
            countdownProvider(WaterProvider.LIFE798, WaterStore.CONTROL_COOLDOWN_SECONDS)
        }
    }

    fun startDevice(device: WaterDevice) {
        when (device.provider) {
            WaterProvider.TMALL -> {
                if (_state.value.tmallSelectedId != device.id) {
                    store.saveDevicesTmall(_state.value.tmallDevices, device.id)
                    _state.update { it.copy(tmallSelectedId = device.id) }
                }
                startFromWidget(store.tmallAccountId(), device.widgetDeviceId)
            }
            WaterProvider.LIFE798 -> {
                if (_state.value.life798SelectedId != device.id) {
                    store.saveDevices798(_state.value.life798Devices, device.id)
                    _state.update { it.copy(life798SelectedId = device.id) }
                }
                startFromWidget(store.phone798(), device.widgetDeviceId)
            }
        }
    }

    fun start() {
        val device = _state.value.device ?: return
        startDevice(device)
    }

    fun startFromWidget(account: String, widgetDeviceId: String) {
        val (_, rawId) = WaterDevice.parseWidgetDeviceId(widgetDeviceId)
        runAction(deviceId = rawId) {
            val outcome = executeStoredDeviceUnlock(store, api798, account, widgetDeviceId)
            outcome.updatedTmallCookies?.let { updated ->
                tmallCookies = updated
                _state.update { it.copy(tmallAccount = WaterSessionImport.accountId(updated)) }
            }
            if (outcome.tmallExpired) {
                tmallGeneration.incrementAndGet()
                tmallCookies = emptyMap()
                _state.update { it.copy(tmallLoggedIn = false, tmallAccount = "") }
            }
            if (outcome.life798Expired) {
                token798 = ""
                captchaKey = ""
                smsPhone = ""
                _state.update { it.copy(life798LoggedIn = false, captcha = null, graphCode = "", smsCode = "") }
            }
            _state.update {
                it.copy(
                    lastQuickDevice = null,
                    message = outcome.message,
                    error = outcome.error,
                )
            }
            if (!outcome.error) {
                val cooldown = if (outcome.provider == WaterProvider.TMALL) {
                    WaterStore.TMALL_COOLDOWN_SECONDS
                } else {
                    WaterStore.CONTROL_COOLDOWN_SECONDS
                }
                countdownProvider(outcome.provider, cooldown)
            }
        }
    }

    private suspend fun refreshTmallSessionIfAvailable() {
        val gen = tmallGeneration.get()
        withContext(Dispatchers.IO) { CookiePuller.pull() }?.let { pulled ->
            if (tmallGeneration.get() != gen) return
            if (pulled != tmallCookies && withContext(Dispatchers.IO) { TmallWaterApi(MtopClient(LinkedHashMap(pulled))).campusProbeOk() }) {
                val snapshot = pulled.toMap()
                val saved = withContext(Dispatchers.IO) {
                    tmallStoreMutex.withLock {
                        if (tmallGeneration.get() != gen) return@withLock false
                        store.saveTmallCookies(snapshot)
                        true
                    }
                }
                if (saved && tmallGeneration.get() == gen) {
                    tmallCookies = snapshot
                    _state.update { it.copy(tmallAccount = WaterSessionImport.accountId(snapshot)) }
                }
            }
        }
    }

    private fun persistUpdatedTmallCookies(client: MtopClient) {
        val updated = client.export().toMap()
        if (updated != tmallCookies && !updated["cookie2"].isNullOrBlank()) {
            tmallCookies = updated
            val gen = tmallGeneration.get()
            appScope.launch(Dispatchers.IO) {
                tmallStoreMutex.withLock {
                    if (tmallGeneration.get() == gen) {
                        try {
                            store.saveTmallCookies(updated)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                        }
                    }
                }
            }
        }
    }

    private suspend fun handleTmallExpired() {
        val clearGen = tmallGeneration.incrementAndGet()
        tmallCookies = emptyMap()
        withContext(Dispatchers.IO) {
            tmallStoreMutex.withLock {
                if (tmallGeneration.get() == clearGen) {
                    store.clearTmallSession()
                }
            }
        }
        _state.update { it.copy(tmallLoggedIn = false, tmallAccount = "") }
    }

    private suspend fun handle798Expired() {
        withContext(Dispatchers.IO) { store.expire798() }
        token798 = ""
        captchaKey = ""
        smsPhone = ""
        _state.update { it.copy(life798LoggedIn = false, captcha = null, graphCode = "", smsCode = "") }
    }

    private fun runAction(deviceId: String? = null, action: suspend () -> Unit) {
        if (_state.value.busy) return
        viewModelScope.launch {
            val acquired = top.kiespro.stdu.widget.ServiceOperationGate.water.tryRun {
                _state.update {
                    it.copy(
                        busy = true,
                        processingDeviceId = deviceId,
                        message = null,
                        error = false,
                        lastQuickDevice = null,
                    )
                }
                try {
                    hydrateJob.join()
                    action()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: WaterSessionExpired) {
                    handle798Expired()
                    _state.update { it.copy(message = e.message ?: "慧生活798登录已过期", error = true) }
                } catch (e: MtopError) {
                    if (e.isSessionExpired) handleTmallExpired()
                    _state.update { it.copy(message = e.human(), error = true) }
                } catch (e: Exception) {
                    _state.update { it.copy(message = e.message ?: "网络连接失败，请重试", error = true) }
                } finally {
                    _state.update { it.copy(busy = false, processingDeviceId = null) }
                    top.kiespro.stdu.widget.ServiceWidgetUpdater.requestUpdateAll(getApplication())
                }
            }
            if (!acquired) {
                message("饮水操作正在进行，请稍后再试")
            }
        }
    }

    fun checkTmcampusUpdate() {
        if (tmcampusChecking) return
        tmcampusChecking = true
        viewModelScope.launch {
            try {
                val info = top.kiespro.stdu.data.update.TmcampusUpdateChecker()
                    .check(getApplication())
                    .getOrNull()
                if (info != null) {
                    tmcampusCheckedOnce = true
                    _state.update { it.copy(tmcampusUpdate = info) }
                }
            } finally {
                tmcampusChecking = false
            }
        }
    }

    fun refreshInstalledTmcampus() {
        val current = _state.value.tmcampusUpdate ?: return
        val installed = top.kiespro.stdu.data.update.TmcampusUpdateChecker.readInstalled(getApplication())
        val installedVer = installed.versionName?.let(top.kiespro.stdu.data.update.UpdateChecker::normalizeVersion)
            ?.takeIf { it.isNotBlank() }
        val newStatus = when {
            !installed.installed || installedVer == null ->
                top.kiespro.stdu.data.update.TmcampusUpdateStatus.NOT_INSTALLED
            top.kiespro.stdu.data.update.UpdateChecker.isNewer(current.remoteVersion, installedVer) ->
                top.kiespro.stdu.data.update.TmcampusUpdateStatus.OUTDATED
            else ->
                top.kiespro.stdu.data.update.TmcampusUpdateStatus.UP_TO_DATE
        }
        if (newStatus != current.status || installed.versionName != current.installedVersion) {
            _state.update {
                it.copy(tmcampusUpdate = current.copy(installedVersion = installed.versionName, status = newStatus))
            }
        }
    }

    fun startTmcampusDownload(info: top.kiespro.stdu.data.update.TmcampusUpdateInfo, url: String) {
        apkDownloader.startDownload(
            targetId = top.kiespro.stdu.data.update.AppApkDownloader.TARGET_TMCAMPUS,
            label = "${info.name} ${info.remoteVersion}",
            url = url,
            fileName = info.fileName,
            expectedSha256 = null,
        )
    }

    fun cancelTmcampusDownload() = apkDownloader.cancel()

    fun resetTmcampusDownloadIfFinished() = apkDownloader.resetIfFinished()

    fun installDownloadedApk(context: android.content.Context) {
        apkDownloader.triggerInstall(context)
    }

    fun resumePendingInstall(context: android.content.Context) {
        apkDownloader.resumePendingInstallIfPermitted(context)
    }

    private fun countdownSms(seconds: Int) {
        smsCooldownJob?.cancel()
        val deadline = SystemClock.elapsedRealtime() + seconds * 1000L
        _state.update { it.copy(smsSeconds = seconds) }
        smsCooldownJob = viewModelScope.launch {
            do {
                delay(1000)
                val remaining = ((deadline - SystemClock.elapsedRealtime() + 999) / 1000).toInt().coerceAtLeast(0)
                _state.update { it.copy(smsSeconds = remaining) }
            } while (remaining > 0)
        }
    }

    private fun countdownProvider(provider: WaterProvider, seconds: Int) {
        when (provider) {
            WaterProvider.TMALL -> tmallCooldownJob?.cancel()
            WaterProvider.LIFE798 -> life798CooldownJob?.cancel()
        }
        val deadline = SystemClock.elapsedRealtime() + seconds * 1000L
        val setRemaining: (Int) -> Unit = { value ->
            _state.update {
                if (provider == WaterProvider.TMALL) it.copy(tmallStartSeconds = value)
                else it.copy(life798StartSeconds = value)
            }
        }
        setRemaining(seconds)
        val job = viewModelScope.launch {
            do {
                delay(1000)
                val remaining = ((deadline - SystemClock.elapsedRealtime() + 999) / 1000).toInt().coerceAtLeast(0)
                setRemaining(remaining)
            } while (remaining > 0)
        }
        when (provider) {
            WaterProvider.TMALL -> tmallCooldownJob = job
            WaterProvider.LIFE798 -> life798CooldownJob = job
        }
    }
}
