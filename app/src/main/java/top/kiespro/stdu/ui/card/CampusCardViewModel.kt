package top.kiespro.stdu.ui.card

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
import top.kiespro.stdu.data.card.CachedCampusCard
import top.kiespro.stdu.data.card.CampusCardIdentityProfile
import top.kiespro.stdu.data.card.CampusCardInfo
import top.kiespro.stdu.data.card.CampusCardMonthlySpend
import top.kiespro.stdu.data.card.CampusCardQrCodec
import top.kiespro.stdu.data.card.CampusCardTransaction
import top.kiespro.stdu.data.local.Crypto
import top.kiespro.stdu.data.network.PortalHumanVerifyException
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

data class CampusCardUiState(
    val account: String = "",
    val info: CampusCardInfo? = null,
    val loading: Boolean = false,
    val attempted: Boolean = false,
    val error: String? = null,
    val humanVerifyBlocked: Boolean = false,

    // 近 3 / 6 / 12 个月消费趋势（默认近 6 月）
    val trendMonths: Int = 6,
    val trend: List<CampusCardMonthlySpend> = emptyList(),
    val trendLoading: Boolean = false,

    // 消费流水（支持日期范围 + 类型筛选 + 分页加载更多）
    val rangeDays: Int = 30,
    val selectedType: String = "",
    val transactionTypes: List<String> = emptyList(),
    val transactions: List<CampusCardTransaction> = emptyList(),
    val transactionsTotal: Int = 0,
    val transactionsPage: Int = 1,
    val transactionsLoading: Boolean = false,
    val transactionsLoadingMore: Boolean = false,
    val transactionsError: String? = null,

    // 门禁身份码固定模板（本地离线出码）
    val identityProfile: CampusCardIdentityProfile? = null,
    val identityMessage: String? = null,
) {
    val hasMoreTransactions: Boolean
        get() = transactions.size < transactionsTotal
}

class CampusCardViewModel(app: Application) : AndroidViewModel(app) {

    private val container get() = (getApplication() as TimetableApp).container

    private val _state = MutableStateFlow(CampusCardUiState())
    val state: StateFlow<CampusCardUiState> = _state.asStateFlow()

    private var loadedAccount: String? = null
    private var refreshJob: Job? = null
    private var trendJob: Job? = null
    private var transactionsJob: Job? = null

    /** 进入主页或校园卡页时初始化本地缓存与身份码模板。 */
    fun hydrateForAccount(account: String) {
        val clean = account.trim()
        if (loadedAccount == clean && _state.value.account == clean) return
        loadedAccount = clean
        if (clean.isBlank()) {
            refreshJob?.cancel()
            trendJob?.cancel()
            transactionsJob?.cancel()
        }
        viewModelScope.launch {
            val cached = withContext(Dispatchers.IO) { container.campusCardStore.loadCache(clean) }
            val identity = withContext(Dispatchers.IO) { container.campusCardStore.loadIdentity(clean) }
            _state.update {
                it.copy(
                    account = clean,
                    info = cached?.info,
                    loading = false,
                    trendMonths = cached?.trendMonths?.takeIf { m -> m in listOf(3, 6, 12) } ?: 6,
                    trend = cached?.trend.orEmpty(),
                    trendLoading = false,
                    transactions = cached?.transactions.orEmpty(),
                    transactionsTotal = cached?.transactionsTotal ?: 0,
                    transactionTypes = cached?.transactionTypes.orEmpty(),
                    transactionsPage = 1,
                    transactionsLoading = false,
                    transactionsLoadingMore = false,
                    attempted = false,
                    error = null,
                    humanVerifyBlocked = false,
                    transactionsError = null,
                    identityProfile = identity,
                    identityMessage = null,
                )
            }
        }
    }

    /** 进入校园卡详情页时首次自动拉取门户一卡通数据。 */
    fun ensureEntered(account: String) {
        val clean = account.trim()
        if (loadedAccount != clean) {
            hydrateForAccount(clean)
        }
        val snap = _state.value
        if (!snap.attempted && !snap.loading) {
            refreshAll()
        }
    }

    /** 刷新一卡通余额、消费趋势、交易类型和第一页流水。 */
    fun refreshAll() {
        if (refreshJob?.isActive == true) return
        refreshJob = viewModelScope.launch {
            val creds = resolveCredentials() ?: return@launch
            val snap = _state.value
            val (startDate, endDate) = dateRangeStrings(snap.rangeDays)
            _state.update {
                it.copy(
                    loading = true,
                    attempted = true,
                    error = null,
                    humanVerifyBlocked = false,
                    transactionsError = null,
                )
            }
            try {
                val info = withContext(Dispatchers.IO) {
                    container.cardClient.fetchCardInfo(creds.account, creds.password)
                }
                val trend = withContext(Dispatchers.IO) {
                    runCatching {
                        container.cardClient.fetchMonthlyTrend(creds.account, creds.password, months = snap.trendMonths)
                    }.getOrNull()
                }
                val types = withContext(Dispatchers.IO) {
                    runCatching {
                        container.cardClient.fetchTransactionTypes(creds.account, creds.password)
                    }.getOrNull()
                }
                var txError: String? = null
                val page = withContext(Dispatchers.IO) {
                    runCatching {
                        container.cardClient.fetchConsumerList(
                            account = creds.account,
                            password = creds.password,
                            currentPage = 1,
                            pageSize = PAGE_SIZE,
                            startDate = startDate,
                            endDate = endDate,
                            transactionType = snap.selectedType,
                        )
                    }.onFailure { err ->
                        if (err is CancellationException) throw err
                        txError = err.message
                    }.getOrNull()
                }

                val mergedTrend = trend ?: _state.value.trend
                val mergedTypes = types ?: _state.value.transactionTypes
                val mergedTx = page?.items ?: _state.value.transactions
                val mergedTotal = page?.totalCount ?: _state.value.transactionsTotal

                _state.update { cur ->
                    cur.copy(
                        account = creds.account,
                        info = info,
                        loading = false,
                        error = null,
                        humanVerifyBlocked = false,
                        trend = mergedTrend,
                        transactionTypes = mergedTypes,
                        transactions = mergedTx,
                        transactionsTotal = mergedTotal,
                        transactionsPage = 1,
                        transactionsError = txError,
                    )
                }
                persistCacheSnapshot(creds.account)
            } catch (e: CancellationException) {
                throw e
            } catch (_: PortalHumanVerifyException) {
                _state.update { cur ->
                    val hint = if (cur.info != null) {
                        "外网触发门户人机校验，已展示上次缓存；点击「门户校验」可立即刷新"
                    } else {
                        "外网访问门户触发人机校验，请点击「门户校验」完成验证或连接校园网后刷新"
                    }
                    cur.copy(
                        loading = false,
                        humanVerifyBlocked = true,
                        error = hint,
                    )
                }
            } catch (e: Throwable) {
                _state.update { cur ->
                    val fallback = if (cur.info != null) "刷新失败，已展示上次缓存" else "校园卡数据获取失败，请检查网络或刷新门户会话"
                    cur.copy(
                        loading = false,
                        humanVerifyBlocked = false,
                        error = e.message?.takeIf { it.isNotBlank() } ?: fallback,
                    )
                }
            }
        }
    }

    /** 切换消费趋势周期（3 / 6 / 12 个月）。 */
    fun selectTrendMonths(months: Int) {
        if (months == _state.value.trendMonths && _state.value.trend.isNotEmpty()) return
        _state.update { it.copy(trendMonths = months) }
        trendJob?.cancel()
        trendJob = viewModelScope.launch {
            val creds = resolveCredentials(silentError = true) ?: return@launch
            _state.update { it.copy(trendLoading = true) }
            try {
                val list = withContext(Dispatchers.IO) {
                    container.cardClient.fetchMonthlyTrend(creds.account, creds.password, months = months)
                }
                _state.update { it.copy(trend = list, trendLoading = false) }
                persistCacheSnapshot(creds.account)
            } catch (e: CancellationException) {
                throw e
            } catch (_: PortalHumanVerifyException) {
                _state.update { it.copy(trendLoading = false, humanVerifyBlocked = true, error = "外网触发门户人机校验，请点击「门户校验」后重试") }
            } catch (e: Throwable) {
                _state.update { it.copy(trendLoading = false, error = e.message?.takeIf { m -> m.isNotBlank() } ?: "消费趋势加载失败") }
            }
        }
    }

    /** 切换流水查询天数（7 / 30 / 90 天）。 */
    fun selectRangeDays(days: Int) {
        if (days == _state.value.rangeDays) return
        _state.update { it.copy(rangeDays = days) }
        queryTransactions(page = 1, append = false)
    }

    /** 切换流水交易类型筛选（空串代表全部）。 */
    fun selectTransactionType(type: String) {
        if (type == _state.value.selectedType) return
        _state.update { it.copy(selectedType = type) }
        queryTransactions(page = 1, append = false)
    }

    /** 加载下一页消费流水。 */
    fun loadMoreTransactions() {
        val snap = _state.value
        if (snap.transactionsLoading || snap.transactionsLoadingMore || !snap.hasMoreTransactions) return
        queryTransactions(page = snap.transactionsPage + 1, append = true)
    }

    private fun queryTransactions(page: Int, append: Boolean) {
        transactionsJob?.cancel()
        transactionsJob = viewModelScope.launch {
            val creds = resolveCredentials(silentError = true) ?: return@launch
            val snap = _state.value
            val (startDate, endDate) = dateRangeStrings(snap.rangeDays)
            _state.update {
                it.copy(
                    transactionsLoading = !append,
                    transactionsLoadingMore = append,
                    transactionsError = null,
                )
            }
            try {
                val res = withContext(Dispatchers.IO) {
                    container.cardClient.fetchConsumerList(
                        account = creds.account,
                        password = creds.password,
                        currentPage = page,
                        pageSize = PAGE_SIZE,
                        startDate = startDate,
                        endDate = endDate,
                        transactionType = snap.selectedType,
                    )
                }
                _state.update { cur ->
                    val merged = if (append) cur.transactions + res.items else res.items
                    cur.copy(
                        transactions = merged,
                        transactionsTotal = res.totalCount,
                        transactionsPage = res.currentPage,
                        transactionsLoading = false,
                        transactionsLoadingMore = false,
                        transactionsError = null,
                    )
                }
                if (!append && snap.selectedType.isBlank()) {
                    persistCacheSnapshot(creds.account)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: PortalHumanVerifyException) {
                _state.update {
                    it.copy(
                        transactionsLoading = false,
                        transactionsLoadingMore = false,
                        humanVerifyBlocked = true,
                        transactionsError = "外网触发门户人机校验，请先完成门户校验",
                    )
                }
            } catch (e: Throwable) {
                _state.update {
                    it.copy(
                        transactionsLoading = false,
                        transactionsLoadingMore = false,
                        transactionsError = e.message?.takeIf { m -> m.isNotBlank() } ?: "消费流水加载失败",
                    )
                }
            }
        }
    }

    /**
     * 导入随行校园门禁二维码原文，自动解码提取固定模板并持久化保存。
     * @return 成功返回已保存的模板，失败返回错误原因。
     */
    fun importIdentityQr(rawText: String, fallbackAccount: String = ""): Result<CampusCardIdentityProfile> {
        val decoded = CampusCardQrCodec.decode(rawText)
            ?: return Result.failure(IllegalArgumentException("未能识别为随行校园门禁二维码，请选择「随行校园-门禁二维码」截图或直接扫描门禁码"))
        val profile = decoded.toProfile()
        val key = fallbackAccount.trim().ifBlank { _state.value.account }.ifBlank { profile.studentId }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { container.campusCardStore.saveIdentity(key, profile) }
                .onFailure {
                    _state.update {
                        it.copy(identityMessage = "身份码加密保存失败，本次可用但重启后可能需要重新导入")
                    }
                }
        }
        _state.update {
            it.copy(
                identityProfile = profile,
                identityMessage = "已绑定 ${profile.name}（${profile.studentId}），以后离线秒开",
            )
        }
        return Result.success(profile)
    }

    /** 微调门禁二维码时钟偏移（单位：秒，用于闸机时钟与本机存在固定偏差时校准）。 */
    fun updateClockOffset(offsetSeconds: Long) {
        val current = _state.value.identityProfile ?: return
        val updated = current.copy(clockOffsetSeconds = offsetSeconds.coerceIn(-3600L, 3600L))
        val key = _state.value.account.ifBlank { updated.studentId }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { container.campusCardStore.saveIdentity(key, updated) }
                .onFailure {
                    _state.update { it.copy(identityMessage = "时钟偏移加密保存失败，请重试") }
                }
        }
        _state.update { it.copy(identityProfile = updated) }
    }

    /** 清除当前账号已保存的身份码模板。 */
    fun clearIdentityProfile() {
        val key = _state.value.account.ifBlank { _state.value.identityProfile?.studentId.orEmpty() }
        viewModelScope.launch(Dispatchers.IO) {
            container.campusCardStore.clearIdentity(key)
        }
        _state.update { it.copy(identityProfile = null, identityMessage = null) }
    }

    fun clearIdentityMessage() {
        _state.update { it.copy(identityMessage = null) }
    }

    private data class ResolvedCreds(val account: String, val password: String)

    private suspend fun resolveCredentials(silentError: Boolean = false): ResolvedCreds? {
        val s = container.settings.first()
        if (s.account.isBlank()) {
            if (!silentError) {
                _state.update {
                    it.copy(
                        loading = false,
                        attempted = true,
                        error = "请先登录统一身份认证账号以查询校园卡",
                    )
                }
            }
            return null
        }
        val password = runCatching { Crypto.decrypt(s.passwordEnc) }.getOrNull().orEmpty()
        val hasSession = hydrateSessionCookies(s.account, s.stduCookiesEnc)
        if (password.isBlank() && !hasSession) {
            if (!silentError) {
                _state.update {
                    it.copy(
                        loading = false,
                        attempted = true,
                        error = "登录凭据已失效，请重新登录或通过「门户校验」刷新会话",
                    )
                }
            }
            return null
        }
        return ResolvedCreds(account = s.account, password = password)
    }

    private fun hydrateSessionCookies(account: String, cookiesEnc: String): Boolean {
        if (account.isBlank()) return false
        val raw = runCatching { Crypto.decrypt(cookiesEnc) }.getOrNull().orEmpty()
        if (raw.isNotBlank()) {
            container.academicClient.restoreCookiesIfNeeded(account, raw)
        }
        return container.academicClient.sessionClientFor(account) != null
    }

    private suspend fun persistCacheSnapshot(account: String) {
        val snap = _state.value
        val cache = CachedCampusCard(
            account = account,
            info = snap.info,
            trendMonths = snap.trendMonths,
            trend = snap.trend,
            transactions = snap.transactions.take(PAGE_SIZE),
            transactionsTotal = snap.transactionsTotal,
            transactionTypes = snap.transactionTypes,
            fetchedAt = System.currentTimeMillis(),
        )
        withContext(Dispatchers.IO) {
            container.campusCardStore.saveCache(cache)
        }
    }

    companion object {
        private const val PAGE_SIZE = 20
        private val DATE_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.US)

        private fun dateRangeStrings(days: Int): Pair<String, String> {
            val end = LocalDate.now()
            val start = end.minusDays(days.coerceAtLeast(1).toLong())
            return start.format(DATE_FORMATTER) to end.format(DATE_FORMATTER)
        }
    }
}
