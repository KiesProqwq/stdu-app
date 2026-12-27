package top.kiespro.stdu.ui.campusnet

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.kiespro.stdu.TimetableApp
import top.kiespro.stdu.campusnet.CampusNetWidgetUpdater
import top.kiespro.stdu.data.campusnet.CampusNetAuthResult
import top.kiespro.stdu.data.campusnet.CampusNetConfig
import top.kiespro.stdu.data.campusnet.CampusNetConnectionStatus
import top.kiespro.stdu.data.campusnet.CampusNetSelectionOption
import top.kiespro.stdu.data.campusnet.CampusNetSelectionType
import top.kiespro.stdu.data.campusnet.CampusNetSnapshot
import top.kiespro.stdu.data.campusnet.DEFAULT_GATEWAY_URL

data class CampusNetSelectionPrompt(
    val type: CampusNetSelectionType,
    val options: List<CampusNetSelectionOption>,
)

data class CampusNetFeedback(
    val text: String,
    val isError: Boolean = false,
)

data class CampusNetUiState(
    val config: CampusNetConfig = CampusNetConfig(),
    val snapshot: CampusNetSnapshot = CampusNetSnapshot(status = CampusNetConnectionStatus.UNKNOWN),
    val academicAccount: String = "",
    val loading: Boolean = false,
    val authBusy: Boolean = false,
    val kickingSessionId: String? = null,
    val savingCredentials: Boolean = false,
    val selectionPrompt: CampusNetSelectionPrompt? = null,
    val feedback: CampusNetFeedback? = null,
    val captiveBannerVisible: Boolean = false,
    val captiveBannerDismissed: Boolean = false,
    val captiveBannerBusy: Boolean = false,
    val captiveBannerMessage: String? = null,
    val enteredOnce: Boolean = false,
    val expandCredentialsNonce: Int = 0,
) {
    val isLockedOrNeedsConfirm: Boolean
        get() = config.needsCredentialConfirm || config.lockedUntilMillis > System.currentTimeMillis()

    val hasUsableCredentials: Boolean
        get() = config.customAccount.isNotBlank() && config.hasCustomPassword

    val hasConfiguredCredentials: Boolean
        get() = hasUsableCredentials

    val effectiveAccountDisplay: String
        get() = config.customAccount.ifBlank { snapshot.username.ifBlank { academicAccount } }
}

class CampusNetViewModel(app: Application) : AndroidViewModel(app) {

    private val container get() = (getApplication() as TimetableApp).container
    private val repository get() = container.campusNetRepository

    private val _state = MutableStateFlow(CampusNetUiState())
    val state: StateFlow<CampusNetUiState> = _state.asStateFlow()

    private var refreshJob: Job? = null
    private var authJob: Job? = null
    private var bannerCheckJob: Job? = null
    private var kickJob: Job? = null
    private var lastPanelProbeAtMillis: Long = 0L

    init {
        viewModelScope.launch {
            repository.configFlow.collect { config ->
                _state.update { it.copy(config = config) }
                try {
                    CampusNetWidgetUpdater.requestUpdateAll(getApplication())
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                }
            }
        }
        viewModelScope.launch {
            repository.snapshotFlow.collect { snapshot ->
                val resolved = snapshot ?: CampusNetSnapshot(status = CampusNetConnectionStatus.UNKNOWN)
                _state.update { cur ->
                    val shouldHideBanner = resolved.status == CampusNetConnectionStatus.ONLINE
                    cur.copy(
                        snapshot = resolved,
                        captiveBannerVisible = if (shouldHideBanner) false else cur.captiveBannerVisible,
                        captiveBannerMessage = if (shouldHideBanner) null else cur.captiveBannerMessage,
                    )
                }
                try {
                    CampusNetWidgetUpdater.requestUpdateAll(getApplication())
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                }
            }
        }
        viewModelScope.launch {
            container.settings.flow.collect { settings ->
                _state.update {
                    it.copy(academicAccount = settings.account.trim())
                }
            }
        }
    }

    /**
     * 应用冷启动或回到前台（ON_RESUME）时触发单次轻量检测，无后台轮询。
     * 若本会话已手动关闭横幅则跳过，避免打扰。
     */
    fun checkCaptiveBannerOnResume() {
        val snap = _state.value
        if (snap.captiveBannerDismissed || snap.captiveBannerBusy || snap.authBusy) return
        if (bannerCheckJob?.isActive == true) return
        bannerCheckJob = viewModelScope.launch {
            val isCaptive = withContext(Dispatchers.IO) {
                runCatching { repository.isWifiCaptivePortalQuick() }.getOrDefault(false)
            }
            _state.update { cur ->
                if (cur.captiveBannerDismissed) {
                    cur.copy(captiveBannerVisible = false)
                } else {
                    cur.copy(
                        captiveBannerVisible = isCaptive,
                        captiveBannerMessage = if (isCaptive) cur.captiveBannerMessage else null,
                    )
                }
            }
        }
    }

    fun dismissCaptiveBanner() {
        _state.update {
            it.copy(
                captiveBannerDismissed = true,
                captiveBannerVisible = false,
                captiveBannerMessage = null,
            )
        }
    }

    /**
     * 顶部待认证横幅一键操作：凭据就绪且未触发防锁定时直接登录，否则跳转校园网认证面板处理。
     */
    fun onBannerPrimaryAction(onOpenPanel: () -> Unit) {
        val cur = _state.value
        if (cur.captiveBannerBusy || cur.authBusy) return
        if (cur.isLockedOrNeedsConfirm || !cur.hasUsableCredentials) {
            onOpenPanel()
            return
        }
        authJob?.cancel()
        authJob = viewModelScope.launch {
            _state.update { it.copy(captiveBannerBusy = true, authBusy = true, captiveBannerMessage = null) }
            try {
                val result = withContext(Dispatchers.IO) {
                    repository.login(
                        selectedOptionId = null,
                        selectionType = null,
                        userConfirmedUnlock = false,
                    )
                }
                when (result) {
                    is CampusNetAuthResult.Success -> {
                        _state.update {
                            it.copy(
                                captiveBannerBusy = false,
                                authBusy = false,
                                captiveBannerVisible = false,
                                captiveBannerMessage = null,
                                selectionPrompt = null,
                                feedback = CampusNetFeedback(
                                    text = result.message.ifBlank { "校园网认证成功" },
                                    isError = false,
                                ),
                            )
                        }
                    }

                    is CampusNetAuthResult.NeedSelection -> {
                        _state.update {
                            it.copy(
                                captiveBannerBusy = false,
                                authBusy = false,
                                selectionPrompt = CampusNetSelectionPrompt(
                                    type = result.type,
                                    options = result.options,
                                ),
                            )
                        }
                        onOpenPanel()
                    }

                    is CampusNetAuthResult.LockedOut -> {
                        _state.update {
                            it.copy(
                                captiveBannerBusy = false,
                                authBusy = false,
                                captiveBannerMessage = result.reason,
                                feedback = CampusNetFeedback(result.reason, isError = true),
                            )
                        }
                        onOpenPanel()
                    }

                    is CampusNetAuthResult.NeedCredentials -> {
                        _state.update {
                            it.copy(
                                captiveBannerBusy = false,
                                authBusy = false,
                                captiveBannerMessage = result.reason,
                                expandCredentialsNonce = it.expandCredentialsNonce + 1,
                                feedback = CampusNetFeedback(result.reason, isError = true),
                            )
                        }
                        onOpenPanel()
                    }

                    is CampusNetAuthResult.Failure -> {
                        val msg = result.message.ifBlank { "认证失败，点击查看详情" }
                        _state.update {
                            it.copy(
                                captiveBannerBusy = false,
                                authBusy = false,
                                captiveBannerMessage = msg,
                                feedback = CampusNetFeedback(msg, isError = true),
                            )
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                val msg = e.message?.takeIf { it.isNotBlank() } ?: "认证请求异常"
                _state.update {
                    it.copy(
                        captiveBannerBusy = false,
                        authBusy = false,
                        captiveBannerMessage = msg,
                        feedback = CampusNetFeedback(msg, isError = true),
                    )
                }
            }
        }
    }

    /** 进入校园网面板时按需刷新（15 秒内避免重复探测）。 */
    fun enterPanel() {
        val now = System.currentTimeMillis()
        val firstEnter = !_state.value.enteredOnce
        if (firstEnter) {
            _state.update { it.copy(enteredOnce = true) }
        }
        if (firstEnter || now - lastPanelProbeAtMillis >= PANEL_REFRESH_MIN_INTERVAL_MS) {
            refresh(fetchUcenter = true)
        }
    }

    fun refresh(fetchUcenter: Boolean = true) {
        if (refreshJob?.isActive == true) return
        refreshJob = viewModelScope.launch {
            _state.update { it.copy(loading = true) }
            try {
                withContext(Dispatchers.IO) {
                    repository.probeAndRefresh(fetchUcenter = fetchUcenter)
                }
                lastPanelProbeAtMillis = System.currentTimeMillis()
                _state.update { it.copy(loading = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                val msg = e.message?.takeIf { it.isNotBlank() } ?: "刷新校园网状态失败"
                _state.update {
                    it.copy(
                        loading = false,
                        feedback = CampusNetFeedback(msg, isError = true),
                    )
                }
            }
        }
    }

    fun login(
        selectedOptionId: String? = null,
        selectionType: CampusNetSelectionType? = null,
        userConfirmedUnlock: Boolean = false,
    ) {
        if (authJob?.isActive == true) return
        authJob = viewModelScope.launch {
            _state.update { it.copy(authBusy = true, feedback = null) }
            executeLogin(
                selectedOptionId = selectedOptionId,
                selectionType = selectionType,
                userConfirmedUnlock = userConfirmedUnlock,
            )
        }
    }

    private suspend fun executeLogin(
        selectedOptionId: String?,
        selectionType: CampusNetSelectionType?,
        userConfirmedUnlock: Boolean,
    ) {
        try {
            val result = withContext(Dispatchers.IO) {
                repository.login(
                    selectedOptionId = selectedOptionId,
                    selectionType = selectionType,
                    userConfirmedUnlock = userConfirmedUnlock,
                )
            }
            lastPanelProbeAtMillis = System.currentTimeMillis()
            when (result) {
                is CampusNetAuthResult.Success -> {
                    _state.update {
                        it.copy(
                            authBusy = false,
                            selectionPrompt = null,
                            captiveBannerVisible = false,
                            captiveBannerMessage = null,
                            feedback = CampusNetFeedback(
                                text = result.message.ifBlank { "校园网认证成功" },
                                isError = false,
                            ),
                        )
                    }
                }

                is CampusNetAuthResult.NeedSelection -> {
                    _state.update {
                        it.copy(
                            authBusy = false,
                            selectionPrompt = CampusNetSelectionPrompt(
                                type = result.type,
                                options = result.options,
                            ),
                        )
                    }
                }

                is CampusNetAuthResult.LockedOut -> {
                    _state.update {
                        it.copy(
                            authBusy = false,
                            selectionPrompt = null,
                            feedback = CampusNetFeedback(result.reason, isError = true),
                        )
                    }
                }

                is CampusNetAuthResult.NeedCredentials -> {
                    _state.update {
                        it.copy(
                            authBusy = false,
                            selectionPrompt = null,
                            expandCredentialsNonce = it.expandCredentialsNonce + 1,
                            feedback = CampusNetFeedback(result.reason, isError = true),
                        )
                    }
                }

                is CampusNetAuthResult.Failure -> {
                    _state.update {
                        it.copy(
                            authBusy = false,
                            feedback = CampusNetFeedback(
                                text = result.message.ifBlank { "校园网认证失败" },
                                isError = true,
                            ),
                        )
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            _state.update {
                it.copy(
                    authBusy = false,
                    feedback = CampusNetFeedback(
                        text = e.message?.takeIf { m -> m.isNotBlank() } ?: "校园网认证请求失败",
                        isError = true,
                    ),
                )
            }
        }
    }

    fun confirmUnlockAndRetry() {
        login(userConfirmedUnlock = true)
    }

    fun confirmSelection(option: CampusNetSelectionOption, rememberAsDefault: Boolean) {
        val prompt = _state.value.selectionPrompt ?: return
        _state.update { it.copy(selectionPrompt = null) }
        if (authJob?.isActive == true) return
        authJob = viewModelScope.launch {
            _state.update { it.copy(authBusy = true, feedback = null) }
            try {
                if (rememberAsDefault) {
                    withContext(Dispatchers.IO) {
                        repository.savePreferredProxyId(option.id)
                    }
                }
                val result = withContext(Dispatchers.IO) {
                    repository.login(
                        selectedOptionId = option.id,
                        selectionType = prompt.type,
                        userConfirmedUnlock = false,
                    )
                }
                lastPanelProbeAtMillis = System.currentTimeMillis()
                when (result) {
                    is CampusNetAuthResult.Success -> {
                        _state.update {
                            it.copy(
                                authBusy = false,
                                captiveBannerVisible = false,
                                captiveBannerMessage = null,
                                feedback = CampusNetFeedback(
                                    text = result.message.ifBlank { "校园网认证成功" },
                                    isError = false,
                                ),
                            )
                        }
                    }

                    is CampusNetAuthResult.NeedSelection -> {
                        _state.update {
                            it.copy(
                                authBusy = false,
                                selectionPrompt = CampusNetSelectionPrompt(
                                    type = result.type,
                                    options = result.options,
                                ),
                            )
                        }
                    }

                    is CampusNetAuthResult.LockedOut -> {
                        _state.update {
                            it.copy(
                                authBusy = false,
                                feedback = CampusNetFeedback(result.reason, isError = true),
                            )
                        }
                    }

                    is CampusNetAuthResult.NeedCredentials -> {
                        _state.update {
                            it.copy(
                                authBusy = false,
                                feedback = CampusNetFeedback(result.reason, isError = true),
                            )
                        }
                    }

                    is CampusNetAuthResult.Failure -> {
                        _state.update {
                            it.copy(
                                authBusy = false,
                                feedback = CampusNetFeedback(
                                    text = result.message.ifBlank { "校园网认证失败" },
                                    isError = true,
                                ),
                            )
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update {
                    it.copy(
                        authBusy = false,
                        feedback = CampusNetFeedback(
                            text = e.message?.takeIf { m -> m.isNotBlank() } ?: "校园网认证请求失败",
                            isError = true,
                        ),
                    )
                }
            }
        }
    }

    fun dismissSelectionPrompt() {
        _state.update { it.copy(selectionPrompt = null) }
    }

    fun logoutCurrent() {
        if (authJob?.isActive == true) return
        authJob = viewModelScope.launch {
            _state.update { it.copy(authBusy = true, feedback = null) }
            try {
                val res = withContext(Dispatchers.IO) { repository.logoutCurrent() }
                lastPanelProbeAtMillis = System.currentTimeMillis()
                val feedback = res.fold(
                    onSuccess = { msg -> CampusNetFeedback(msg.ifBlank { "当前设备已下线" }, isError = false) },
                    onFailure = { err -> CampusNetFeedback(err.message?.takeIf { it.isNotBlank() } ?: "下线操作失败", isError = true) },
                )
                _state.update { it.copy(authBusy = false, feedback = feedback) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update {
                    it.copy(
                        authBusy = false,
                        feedback = CampusNetFeedback(
                            text = e.message?.takeIf { m -> m.isNotBlank() } ?: "下线操作失败",
                            isError = true,
                        ),
                    )
                }
            }
        }
    }

    fun kickDevice(sessionId: String) {
        if (sessionId.isBlank() || kickJob?.isActive == true) return
        kickJob = viewModelScope.launch {
            _state.update { it.copy(kickingSessionId = sessionId, feedback = null) }
            try {
                val res = withContext(Dispatchers.IO) { repository.kickDevice(sessionId) }
                lastPanelProbeAtMillis = System.currentTimeMillis()
                val feedback = res.fold(
                    onSuccess = { msg -> CampusNetFeedback(msg.ifBlank { "已将该设备踢下线" }, isError = false) },
                    onFailure = { err -> CampusNetFeedback(err.message?.takeIf { it.isNotBlank() } ?: "踢下线操作失败", isError = true) },
                )
                _state.update { it.copy(kickingSessionId = null, feedback = feedback) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update {
                    it.copy(
                        kickingSessionId = null,
                        feedback = CampusNetFeedback(
                            text = e.message?.takeIf { m -> m.isNotBlank() } ?: "踢下线操作失败",
                            isError = true,
                        ),
                    )
                }
            }
        }
    }

    fun saveCredentials(
        account: String,
        password: String?,
        gatewayBaseUrl: String,
        loginAfterSave: Boolean = false,
    ) {
        if (_state.value.savingCredentials || (loginAfterSave && authJob?.isActive == true)) return
        val cleanAccount = account.trim()
        val cleanGateway = gatewayBaseUrl.trim().ifBlank { DEFAULT_GATEWAY_URL }
        if (cleanAccount.isBlank()) {
            _state.update {
                it.copy(feedback = CampusNetFeedback("请输入校园网账号", isError = true))
            }
            return
        }
        val effectivePassword = password?.takeIf { it.isNotBlank() }
        val currentConfig = _state.value.config
        val accountChanged = cleanAccount != currentConfig.customAccount
        if (effectivePassword == null && (!currentConfig.hasCustomPassword || accountChanged)) {
            _state.update {
                it.copy(feedback = CampusNetFeedback("请输入校园网密码", isError = true))
            }
            return
        }
        val job = viewModelScope.launch {
            _state.update {
                it.copy(
                    savingCredentials = true,
                    authBusy = if (loginAfterSave) true else it.authBusy,
                    feedback = null,
                )
            }
            try {
                withContext(Dispatchers.IO) {
                    repository.saveCredentials(
                        account = cleanAccount,
                        password = effectivePassword,
                        gatewayBaseUrl = cleanGateway,
                    )
                }
                val latestConfig = repository.configFlow.value
                if (!loginAfterSave) {
                    _state.update {
                        it.copy(
                            config = latestConfig,
                            savingCredentials = false,
                            feedback = CampusNetFeedback("校园网账号密码已保存", isError = false),
                        )
                    }
                    return@launch
                }
                _state.update {
                    it.copy(
                        config = latestConfig,
                        savingCredentials = false,
                    )
                }
                executeLogin(
                    selectedOptionId = null,
                    selectionType = null,
                    userConfirmedUnlock = false,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update {
                    it.copy(
                        savingCredentials = false,
                        authBusy = if (loginAfterSave) false else it.authBusy,
                        feedback = CampusNetFeedback(
                            text = e.message?.takeIf { m -> m.isNotBlank() } ?: "保存账号密码失败",
                            isError = true,
                        ),
                    )
                }
            }
        }
        if (loginAfterSave) {
            authJob = job
        }
    }

    fun clearFeedback() {
        _state.update { it.copy(feedback = null) }
    }

    companion object {
        private const val PANEL_REFRESH_MIN_INTERVAL_MS = 15_000L
    }
}
