package top.kiespro.stdu.data.campusnet

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.IOException
import java.time.YearMonth
import java.time.ZoneId

/**
 * 校园网认证、防锁定保护、流量统计与在线设备管理仓储。
 */
class CampusNetRepository internal constructor(
    private val store: CampusNetStore,
    private val networkProvider: CampusNetNetworkProvider,
    private val client: RaasCampusNetClient = RaasCampusNetClient(),
    private val clock: () -> Long = System::currentTimeMillis,
    private val yearMonthProvider: () -> YearMonth = { YearMonth.now(SHANGHAI_ZONE) },
) {
    constructor(
        context: Context,
        store: CampusNetStore,
    ) : this(
        store = store,
        networkProvider = CampusNetNetworkBinder(context.applicationContext),
        client = RaasCampusNetClient(),
    )

    private val operationMutex = Mutex()
    private val _configFlow = MutableStateFlow(store.loadConfig())
    val configFlow: StateFlow<CampusNetConfig> = _configFlow.asStateFlow()

    private val _snapshotFlow = MutableStateFlow(store.loadSnapshot())
    val snapshotFlow: StateFlow<CampusNetSnapshot?> = _snapshotFlow.asStateFlow()

    @Volatile
    private var lastPortalContext: PortalContext? = null

    fun isWifiCaptivePortalQuick(): Boolean = networkProvider.isWifiCaptivePortalQuick()

    fun hasActiveWifi(): Boolean = networkProvider.hasActiveWifi()

    suspend fun probeAndRefresh(fetchUcenter: Boolean = true): CampusNetSnapshot =
        withContext(Dispatchers.IO) {
            operationMutex.withLock {
                probeAndRefreshLocked(fetchUcenter = fetchUcenter, resolvedCreds = null)
            }
        }

    suspend fun login(
        selectedOptionId: String? = null,
        selectionType: CampusNetSelectionType? = null,
        userConfirmedUnlock: Boolean = false,
    ): CampusNetAuthResult = withContext(Dispatchers.IO) {
        operationMutex.withLock {
            val now = clock()
            var config = _configFlow.value

            // 严格防锁定：冷却时间内或上次凭据异常未由用户确认时，禁止继续尝试。
            if (config.lockedUntilMillis > now) {
                val remainSec = ((config.lockedUntilMillis - now + 999L) / 1000L).coerceAtLeast(1L)
                val reason = config.lockoutReason.ifBlank { "账号已暂时锁定，请约 ${formatCooldown(remainSec)} 后再试" }
                return@withLock CampusNetAuthResult.LockedOut(
                    reason = reason,
                    lockedUntilMillis = config.lockedUntilMillis,
                )
            }
            if (config.needsCredentialConfirm && !userConfirmedUnlock) {
                val reason = config.lockoutReason.ifBlank { "上次认证因凭据异常已暂停自动重试，请确认账号密码后再试" }
                return@withLock CampusNetAuthResult.LockedOut(
                    reason = reason,
                    lockedUntilMillis = config.lockedUntilMillis,
                )
            }

            val creds = resolveCredentials(config)
                ?: return@withLock CampusNetAuthResult.NeedCredentials("请先设置校园网账号和密码")
            val (username, password) = creds

            val clients = networkProvider.bindWifiClients()
            if (clients == null) {
                updateOfflineSnapshot(CampusNetConnectionStatus.NO_WIFI)
                return@withLock CampusNetAuthResult.Failure("未连接到 Wi-Fi，请先连接校园网 Wi-Fi")
            }

            // 如果处于二次选线阶段且已有上下文，沿用同一 PortalContext；否则先探测网关与 IP/MAC/VLAN。
            val portalContext = if (selectedOptionId != null && lastPortalContext != null) {
                lastPortalContext!!
            } else {
                when (val probe = client.probe(clients.probeClient, clients.apiClient, config.gatewayBaseUrl)) {
                    PortalProbeOutcome.NotCampusWifi -> {
                        updateOfflineSnapshot(CampusNetConnectionStatus.NOT_CAMPUS_WIFI)
                        return@withLock CampusNetAuthResult.Failure("当前 Wi-Fi 未检测到校园网认证网关")
                    }
                    is PortalProbeOutcome.Online -> {
                        lastPortalContext = probe.context
                        clients.reportConnected()
                        if (probe.stats.ucenterToken.isNotBlank()) {
                            store.saveUcenterToken(probe.stats.ucenterToken)
                        }
                        val snap = buildOnlineSnapshot(
                            apiClient = clients.apiClient,
                            context = probe.context,
                            stats = probe.stats,
                            fetchUcenter = true,
                            resolvedCreds = creds,
                        )
                        return@withLock CampusNetAuthResult.Success("校园网已在线", snap)
                    }
                    is PortalProbeOutcome.CaptivePortal -> {
                        lastPortalContext = probe.context
                        probe.context
                    }
                }
            }

            if (userConfirmedUnlock && config.needsCredentialConfirm) {
                config = updateConfig(
                    config.copy(
                        needsCredentialConfirm = false,
                        lockoutReason = "",
                        lockedUntilMillis = 0L,
                    ),
                )
            }

            var endpoint = when {
                selectedOptionId != null && selectionType == CampusNetSelectionType.RADIUS_PROXY ->
                    PortalAuthEndpoint.RADIUS_PROXY
                selectedOptionId != null && selectionType == CampusNetSelectionType.PORTAL_ISP ->
                    PortalAuthEndpoint.PORTAL_ISP
                else -> PortalAuthEndpoint.LOGIN
            }
            var currentOptionId = selectedOptionId.orEmpty()
            val visitedSelectionTypes = mutableSetOf<CampusNetSelectionType>()

            repeat(3) {
                when (
                    val step = client.portalLogin(
                        client = clients.apiClient,
                        context = portalContext,
                        endpoint = endpoint,
                        username = username,
                        password = password,
                        selectedOptionId = currentOptionId,
                    )
                ) {
                    is PortalLoginStep.Success -> {
                        if (config.needsCredentialConfirm || config.lockedUntilMillis != 0L || config.lockoutReason.isNotEmpty()) {
                            config = updateConfig(
                                config.copy(
                                    lockedUntilMillis = 0L,
                                    needsCredentialConfirm = false,
                                    lockoutReason = "",
                                ),
                            )
                        }
                        clients.reportConnected()
                        val freshStats = client.fetchPortalConf(clients.apiClient, portalContext)
                            ?: PortalStats(online = true, username = username, ip = portalContext.ip)
                        if (freshStats.ucenterToken.isNotBlank()) {
                            store.saveUcenterToken(freshStats.ucenterToken)
                        }
                        val effectiveStats = freshStats.copy(
                            online = true,
                            username = freshStats.username.ifBlank { username },
                            ip = freshStats.ip.ifBlank { portalContext.ip },
                        )
                        val snapshot = buildOnlineSnapshot(
                            apiClient = clients.apiClient,
                            context = portalContext.copy(ip = effectiveStats.ip),
                            stats = effectiveStats,
                            fetchUcenter = true,
                            resolvedCreds = creds,
                        )
                        return@withLock CampusNetAuthResult.Success(step.message, snapshot)
                    }
                    is PortalLoginStep.NeedSelection -> {
                        val preferredId = config.preferredProxyId
                        val markedOptions = step.options.map { opt ->
                            opt.copy(isCurrent = opt.isCurrent || (preferredId.isNotBlank() && opt.id == preferredId))
                        }
                        val autoPick = if (step.type !in visitedSelectionTypes) {
                            when {
                                markedOptions.size == 1 -> markedOptions.first()
                                preferredId.isNotBlank() -> markedOptions.firstOrNull { it.id == preferredId }
                                else -> null
                            }
                        } else {
                            null
                        }
                        if (autoPick != null) {
                            visitedSelectionTypes += step.type
                            endpoint = when (step.type) {
                                CampusNetSelectionType.RADIUS_PROXY -> PortalAuthEndpoint.RADIUS_PROXY
                                CampusNetSelectionType.PORTAL_ISP -> PortalAuthEndpoint.PORTAL_ISP
                            }
                            currentOptionId = autoPick.id
                        } else {
                            return@withLock CampusNetAuthResult.NeedSelection(
                                type = step.type,
                                options = markedOptions,
                                portalContext = portalContext,
                            )
                        }
                    }
                    is PortalLoginStep.LockedOut -> {
                        config = updateConfig(
                            config.copy(
                                lockedUntilMillis = step.lockedUntilMillis,
                                needsCredentialConfirm = true,
                                lockoutReason = step.reason,
                            ),
                        )
                        return@withLock CampusNetAuthResult.LockedOut(
                            reason = step.reason,
                            lockedUntilMillis = step.lockedUntilMillis,
                            remainingAttempts = step.remainingAttempts,
                        )
                    }
                    is PortalLoginStep.Failure -> {
                        return@withLock CampusNetAuthResult.Failure(step.message)
                    }
                }
            }

            CampusNetAuthResult.Failure("认证步骤过多，请手动选择线路后重试")
        }
    }

    suspend fun logoutCurrent(): Result<String> = withContext(Dispatchers.IO) {
        operationMutex.withLock {
            val clients = networkProvider.bindWifiClients()
                ?: return@withLock Result.failure(IOException("未连接到 Wi-Fi"))
            val gateway = lastPortalContext?.gatewayBaseUrl
                ?: _snapshotFlow.value?.gatewayBaseUrl
                ?: _configFlow.value.gatewayBaseUrl
            val currentDevice = _snapshotFlow.value?.onlineDevices?.firstOrNull { it.isCurrent }
            val fallbackIp = _snapshotFlow.value?.currentIp.orEmpty().ifBlank { currentDevice?.userIp.orEmpty() }
            val fallbackMac = currentDevice?.mac.orEmpty()
            val baseCtx = lastPortalContext ?: PortalContext(gatewayBaseUrl = gateway)
            var ctx = baseCtx.copy(
                ip = baseCtx.ip.ifBlank { fallbackIp },
                mac = baseCtx.mac.ifBlank { fallbackMac },
            )
            if (ctx.ip.isBlank()) {
                val stats = client.fetchPortalConf(clients.apiClient, ctx)
                if (stats != null && stats.ip.isNotBlank()) {
                    ctx = ctx.copy(ip = stats.ip)
                }
            }
            val result = client.portalLogout(clients.apiClient, ctx)
            if (result.isSuccess) {
                store.clearUcenterToken()
                val prev = _snapshotFlow.value
                val next = (prev ?: CampusNetSnapshot(status = CampusNetConnectionStatus.CAPTIVE_PORTAL)).copy(
                    status = CampusNetConnectionStatus.CAPTIVE_PORTAL,
                    gatewayBaseUrl = ctx.gatewayBaseUrl,
                    currentIp = ctx.ip,
                    loginStartTime = "",
                    onlineCount = 0,
                    currentSessionTrafficBytes = 0L,
                    onlineDevices = emptyList(),
                    ucenterAvailable = false,
                )
                _snapshotFlow.value = next
                store.saveSnapshot(next)
            }
            result
        }
    }

    suspend fun kickDevice(sessionId: String): Result<String> = withContext(Dispatchers.IO) {
        operationMutex.withLock {
            val cleanSid = sessionId.trim()
            if (cleanSid.isEmpty()) {
                return@withLock Result.failure(IllegalArgumentException("设备会话 ID 不能为空"))
            }
            val clients = networkProvider.bindWifiClients()
                ?: return@withLock Result.failure(IOException("未连接到 Wi-Fi"))
            val gateway = lastPortalContext?.gatewayBaseUrl
                ?: _snapshotFlow.value?.gatewayBaseUrl
                ?: _configFlow.value.gatewayBaseUrl

            var token = resolveInitialUcenterToken(clients.apiClient, gateway)
            if (token.isBlank()) {
                token = tryAcquireUcenterTokenByLogin(clients.apiClient, gateway, resolvedCreds = null)
                    ?: return@withLock Result.failure(IOException("未能获取自助服务令牌，请先刷新或重新登录"))
            }

            var outcome = client.kickOnlineDevice(clients.apiClient, gateway, token, cleanSid)
            if (outcome is UcenterCallOutcome.Unauthorized) {
                store.clearUcenterToken()
                val refreshed = tryAcquireUcenterTokenByLogin(clients.apiClient, gateway, resolvedCreds = null)
                if (!refreshed.isNullOrBlank()) {
                    outcome = client.kickOnlineDevice(clients.apiClient, gateway, refreshed, cleanSid)
                }
            }

            when (outcome) {
                is UcenterCallOutcome.Success -> {
                    probeAndRefreshLocked(fetchUcenter = true, resolvedCreds = null)
                    Result.success(outcome.value)
                }
                UcenterCallOutcome.Unauthorized ->
                    Result.failure(IOException("自助服务令牌已失效，请确认凭据或稍后重试"))
                is UcenterCallOutcome.Failure ->
                    Result.failure(IOException(outcome.message))
            }
        }
    }

    suspend fun saveCredentials(
        account: String,
        password: String?,
        gatewayBaseUrl: String,
    ) = withContext(Dispatchers.IO) {
        operationMutex.withLock {
            val current = _configFlow.value
            val cleanAccount = account.trim()
            val cleanGateway = normalizeGatewayUrl(gatewayBaseUrl)
            val accountChanged = cleanAccount != current.customAccount
            val newPassword = password?.takeIf { it.isNotBlank() }
            val passwordUpdated = newPassword != null
            val credentialsChanged = accountChanged || passwordUpdated

            if (newPassword != null) {
                store.saveCustomPassword(newPassword)
            } else if (accountChanged) {
                store.clearCustomPassword()
            }

            if (credentialsChanged) {
                store.clearUcenterToken()
            }

            val reloadedHasPassword = store.loadConfig().hasCustomPassword
            val next = current.copy(
                customAccount = cleanAccount,
                hasCustomPassword = reloadedHasPassword,
                gatewayBaseUrl = cleanGateway,
                lockedUntilMillis = if (credentialsChanged) 0L else current.lockedUntilMillis,
                needsCredentialConfirm = if (credentialsChanged) false else current.needsCredentialConfirm,
                lockoutReason = if (credentialsChanged) "" else current.lockoutReason,
            )
            updateConfig(next)
        }
    }

    suspend fun clearLockoutConfirmation() = withContext(Dispatchers.IO) {
        operationMutex.withLock {
            val current = _configFlow.value
            val now = clock()
            val next = current.copy(
                needsCredentialConfirm = false,
                lockoutReason = "",
                lockedUntilMillis = if (current.lockedUntilMillis <= now) 0L else current.lockedUntilMillis,
            )
            updateConfig(next)
        }
    }

    suspend fun savePreferredProxyId(proxyId: String) = withContext(Dispatchers.IO) {
        operationMutex.withLock {
            val current = _configFlow.value
            updateConfig(current.copy(preferredProxyId = proxyId.trim()))
        }
    }

    private suspend fun probeAndRefreshLocked(
        fetchUcenter: Boolean,
        resolvedCreds: Pair<String, String>?,
    ): CampusNetSnapshot {
        val clients = networkProvider.bindWifiClients()
            ?: return updateOfflineSnapshot(CampusNetConnectionStatus.NO_WIFI)

        return when (val probe = client.probe(clients.probeClient, clients.apiClient, _configFlow.value.gatewayBaseUrl)) {
            PortalProbeOutcome.NotCampusWifi -> updateOfflineSnapshot(CampusNetConnectionStatus.NOT_CAMPUS_WIFI)
            is PortalProbeOutcome.CaptivePortal -> {
                lastPortalContext = probe.context
                val prev = _snapshotFlow.value
                val snap = (prev ?: CampusNetSnapshot(status = CampusNetConnectionStatus.CAPTIVE_PORTAL)).copy(
                    status = CampusNetConnectionStatus.CAPTIVE_PORTAL,
                    gatewayBaseUrl = probe.context.gatewayBaseUrl,
                    currentIp = probe.context.ip.ifBlank { probe.stats?.ip.orEmpty() },
                    username = probe.stats?.username.orEmpty().ifBlank { prev?.username.orEmpty() },
                    loginStartTime = "",
                    onlineCount = 0,
                    currentSessionTrafficBytes = 0L,
                    onlineDevices = emptyList(),
                    ucenterAvailable = false,
                    fetchedAtMillis = prev?.fetchedAtMillis ?: clock(),
                )
                _snapshotFlow.value = snap
                if (prev == null) store.saveSnapshot(snap)
                snap
            }
            is PortalProbeOutcome.Online -> {
                lastPortalContext = probe.context
                if (probe.stats.ucenterToken.isNotBlank()) {
                    store.saveUcenterToken(probe.stats.ucenterToken)
                }
                buildOnlineSnapshot(
                    apiClient = clients.apiClient,
                    context = probe.context,
                    stats = probe.stats,
                    fetchUcenter = fetchUcenter,
                    resolvedCreds = resolvedCreds,
                )
            }
        }
    }

    private suspend fun buildOnlineSnapshot(
        apiClient: OkHttpClient,
        context: PortalContext,
        stats: PortalStats,
        fetchUcenter: Boolean,
        resolvedCreds: Pair<String, String>?,
    ): CampusNetSnapshot {
        val prev = _snapshotFlow.value
        val now = clock()

        if (!fetchUcenter) {
            val snap = (prev ?: CampusNetSnapshot(status = CampusNetConnectionStatus.ONLINE)).copy(
                status = CampusNetConnectionStatus.ONLINE,
                gatewayBaseUrl = context.gatewayBaseUrl,
                username = stats.username.ifBlank { prev?.username.orEmpty() },
                currentIp = stats.ip.ifBlank { context.ip },
                loginStartTime = stats.startTime.ifBlank { prev?.loginStartTime.orEmpty() },
                onlineCount = maxOf(prev?.onlineCount ?: 0, 1),
                ucenterAvailable = false,
                fetchedAtMillis = now,
            )
            _snapshotFlow.value = snap
            store.saveSnapshot(snap)
            return snap
        }

        val bundle = fetchUcenterBundle(
            apiClient = apiClient,
            gatewayBaseUrl = context.gatewayBaseUrl,
            initialToken = stats.ucenterToken.ifBlank { store.loadUcenterToken() },
            resolvedCreds = resolvedCreds,
        )

        val snapshot = if (bundle != null) {
            val traffic = RaasCampusNetClient.aggregateTraffic(
                onlineDevices = bundle.onlineDevices,
                logs = bundle.recentLogs,
                currentMonth = yearMonthProvider(),
            )
            val currentDevice = bundle.onlineDevices.firstOrNull { it.isCurrent }
                ?: bundle.onlineDevices.firstOrNull { it.userIp.isNotBlank() && it.userIp == stats.ip }
            val carrier = resolveCarrierName(currentDevice, bundle.proxyAccounts, bundle.recentLogs)
                .ifBlank { prev?.carrierName.orEmpty() }
            val resolvedOnlineCount = when {
                bundle.infoOnlineCount > 0 -> bundle.infoOnlineCount
                bundle.onlineListTotal > 0 -> bundle.onlineListTotal
                bundle.onlineDevices.isNotEmpty() -> bundle.onlineDevices.size
                else -> 1
            }
            CampusNetSnapshot(
                status = CampusNetConnectionStatus.ONLINE,
                gatewayBaseUrl = context.gatewayBaseUrl,
                username = stats.username.ifBlank { prev?.username.orEmpty() },
                currentIp = stats.ip.ifBlank { currentDevice?.userIp.orEmpty() }.ifBlank { context.ip },
                loginStartTime = stats.startTime.ifBlank { currentDevice?.startTime.orEmpty() },
                carrierName = carrier,
                onlineCount = resolvedOnlineCount,
                currentSessionTrafficBytes = traffic.currentSessionBytes,
                monthTrafficBytes = traffic.monthBytes,
                last30DaysTrafficBytes = traffic.last30DaysBytes,
                onlineDevices = bundle.onlineDevices,
                proxyAccounts = bundle.proxyAccounts,
                recentLogs = bundle.recentLogs,
                ucenterAvailable = true,
                fetchedAtMillis = now,
            )
        } else {
            (prev ?: CampusNetSnapshot(status = CampusNetConnectionStatus.ONLINE)).copy(
                status = CampusNetConnectionStatus.ONLINE,
                gatewayBaseUrl = context.gatewayBaseUrl,
                username = stats.username.ifBlank { prev?.username.orEmpty() },
                currentIp = stats.ip.ifBlank { context.ip },
                loginStartTime = stats.startTime.ifBlank { prev?.loginStartTime.orEmpty() },
                onlineCount = maxOf(prev?.onlineCount ?: 0, 1),
                ucenterAvailable = false,
                fetchedAtMillis = now,
            )
        }

        _snapshotFlow.value = snapshot
        store.saveSnapshot(snapshot)
        return snapshot
    }

    private data class UcenterBundle(
        val infoOnlineCount: Int,
        val onlineListTotal: Int,
        val onlineDevices: List<CampusNetOnlineDevice>,
        val proxyAccounts: List<CampusNetProxyAccount>,
        val recentLogs: List<CampusNetAuthLogItem>,
    )

    private sealed interface UcenterQueryResult {
        data class Success(val bundle: UcenterBundle) : UcenterQueryResult
        data object Unauthorized : UcenterQueryResult
        data object TransientFailure : UcenterQueryResult
    }

    private suspend fun fetchUcenterBundle(
        apiClient: OkHttpClient,
        gatewayBaseUrl: String,
        initialToken: String,
        resolvedCreds: Pair<String, String>?,
    ): UcenterBundle? {
        var token = initialToken.trim()
        var attemptedLogin = false
        if (token.isEmpty()) {
            attemptedLogin = true
            token = tryAcquireUcenterTokenByLogin(apiClient, gatewayBaseUrl, resolvedCreds) ?: return null
        }

        when (val firstTry = queryUcenterWithToken(apiClient, gatewayBaseUrl, token)) {
            is UcenterQueryResult.Success -> return firstTry.bundle
            UcenterQueryResult.TransientFailure -> return null
            UcenterQueryResult.Unauthorized -> {
                if (attemptedLogin) return null
            }
        }

        // 仅在旧 token 返回 401/403 时重新登录一次并重拉一次；瞬时非 403 错误不触发登录，绝不死循环。
        val refreshedToken = tryAcquireUcenterTokenByLogin(apiClient, gatewayBaseUrl, resolvedCreds) ?: return null
        return (queryUcenterWithToken(apiClient, gatewayBaseUrl, refreshedToken) as? UcenterQueryResult.Success)?.bundle
    }

    private fun queryUcenterWithToken(
        apiClient: OkHttpClient,
        gatewayBaseUrl: String,
        token: String,
    ): UcenterQueryResult {
        val onlineOutcome = client.fetchOnlineDevices(apiClient, gatewayBaseUrl, token)
        if (onlineOutcome is UcenterCallOutcome.Unauthorized) {
            store.clearUcenterToken()
            return UcenterQueryResult.Unauthorized
        }
        val infoOutcome = client.fetchUcenterInfoOnlineCount(apiClient, gatewayBaseUrl, token)
        if (infoOutcome is UcenterCallOutcome.Unauthorized) {
            store.clearUcenterToken()
            return UcenterQueryResult.Unauthorized
        }
        val proxyOutcome = client.fetchProxyAccounts(apiClient, gatewayBaseUrl, token)
        if (proxyOutcome is UcenterCallOutcome.Unauthorized) {
            store.clearUcenterToken()
            return UcenterQueryResult.Unauthorized
        }
        val logOutcome = client.fetchAuthLogs(apiClient, gatewayBaseUrl, token)
        if (logOutcome is UcenterCallOutcome.Unauthorized) {
            store.clearUcenterToken()
            return UcenterQueryResult.Unauthorized
        }

        val anySuccess = onlineOutcome is UcenterCallOutcome.Success<*> ||
            infoOutcome is UcenterCallOutcome.Success<*> ||
            proxyOutcome is UcenterCallOutcome.Success<*> ||
            logOutcome is UcenterCallOutcome.Success<*>
        if (!anySuccess) return UcenterQueryResult.TransientFailure

        val onlineList = (onlineOutcome as? UcenterCallOutcome.Success<OnlineListResult>)?.value
        val infoCount = (infoOutcome as? UcenterCallOutcome.Success<Int>)?.value ?: 0
        val proxies = (proxyOutcome as? UcenterCallOutcome.Success<List<CampusNetProxyAccount>>)?.value.orEmpty()
        val logs = (logOutcome as? UcenterCallOutcome.Success<List<CampusNetAuthLogItem>>)?.value.orEmpty()

        return UcenterQueryResult.Success(
            UcenterBundle(
                infoOnlineCount = infoCount,
                onlineListTotal = onlineList?.total ?: 0,
                onlineDevices = onlineList?.devices.orEmpty(),
                proxyAccounts = proxies,
                recentLogs = logs,
            ),
        )
    }

    private fun resolveInitialUcenterToken(apiClient: OkHttpClient, gatewayBaseUrl: String): String {
        val cached = store.loadUcenterToken()
        if (cached.isNotBlank()) return cached
        val stats = client.fetchPortalConf(apiClient, PortalContext(gatewayBaseUrl = gatewayBaseUrl))
        val fromConf = stats?.ucenterToken.orEmpty().trim()
        if (fromConf.isNotBlank()) {
            store.saveUcenterToken(fromConf)
        }
        return fromConf
    }

    private suspend fun tryAcquireUcenterTokenByLogin(
        apiClient: OkHttpClient,
        gatewayBaseUrl: String,
        resolvedCreds: Pair<String, String>?,
    ): String? {
        val config = _configFlow.value
        val now = clock()
        // 处于防锁定或需确认凭据状态时，禁止后台自动尝试 UCenter 登录。
        if (config.needsCredentialConfirm || config.lockedUntilMillis > now) return null

        val (username, password) = resolvedCreds ?: resolveCredentials(config) ?: return null
        return when (val outcome = client.ucenterLocalLogin(apiClient, gatewayBaseUrl, username, password)) {
            is UcenterLoginOutcome.Success -> {
                store.saveUcenterToken(outcome.token)
                outcome.token
            }
            is UcenterLoginOutcome.LockedOut -> {
                updateConfig(
                    config.copy(
                        lockedUntilMillis = outcome.lockedUntilMillis,
                        needsCredentialConfirm = true,
                        lockoutReason = outcome.reason,
                    ),
                )
                null
            }
            is UcenterLoginOutcome.CaptchaRequired,
            is UcenterLoginOutcome.Failure,
            -> null
        }
    }

    private fun resolveCredentials(config: CampusNetConfig): Pair<String, String>? {
        val account = config.customAccount.trim()
        val password = store.loadCustomPassword()
        return if (account.isBlank() || password.isNullOrBlank()) null else account to password
    }

    private fun updateOfflineSnapshot(status: CampusNetConnectionStatus): CampusNetSnapshot {
        val prev = _snapshotFlow.value
        val snap = (prev ?: CampusNetSnapshot(status = status, gatewayBaseUrl = _configFlow.value.gatewayBaseUrl)).copy(
            status = status,
            currentIp = "",
            ucenterAvailable = false,
        )
        _snapshotFlow.value = snap
        return snap
    }

    private fun updateConfig(config: CampusNetConfig): CampusNetConfig {
        store.saveConfig(config)
        val refreshed = store.loadConfig()
        _configFlow.value = refreshed
        return refreshed
    }

    private fun resolveCarrierName(
        currentDevice: CampusNetOnlineDevice?,
        proxyAccounts: List<CampusNetProxyAccount>,
        logs: List<CampusNetAuthLogItem>,
    ): String {
        if (currentDevice != null) {
            proxyAccounts.firstOrNull {
                it.account.isNotBlank() && it.account == currentDevice.proxyAccount && it.ispName.isNotBlank()
            }?.ispName?.let { return it }
            proxyAccounts.firstOrNull {
                currentDevice.ispId > 0 && it.ispId == currentDevice.ispId && it.ispName.isNotBlank()
            }?.ispName?.let { return it }
        }
        proxyAccounts.firstOrNull { it.enabled && it.ispName.isNotBlank() }?.ispName?.let { return it }
        proxyAccounts.firstOrNull { it.ispName.isNotBlank() }?.ispName?.let { return it }
        logs.firstOrNull { it.ispName.isNotBlank() }?.ispName?.let { return it }
        return ""
    }

    private fun formatCooldown(seconds: Long): String {
        val mins = seconds / 60L
        val secs = seconds % 60L
        return when {
            mins > 0L && secs > 0L -> "${mins} 分 ${secs} 秒"
            mins > 0L -> "${mins} 分钟"
            else -> "${secs} 秒"
        }
    }

    companion object {
        private val SHANGHAI_ZONE: ZoneId = ZoneId.of("Asia/Shanghai")
    }
}
