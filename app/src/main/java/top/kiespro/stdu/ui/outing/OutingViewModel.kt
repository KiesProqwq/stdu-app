package top.kiespro.stdu.ui.outing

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
import top.kiespro.stdu.data.local.Crypto
import top.kiespro.stdu.data.network.PortalHumanVerifyException
import top.kiespro.stdu.data.outing.OutingFormDraft
import top.kiespro.stdu.data.outing.OutingPreset
import top.kiespro.stdu.data.outing.OutingRecord
import top.kiespro.stdu.data.outing.PortalServiceItem
import top.kiespro.stdu.data.outing.StduOutingClient
import top.kiespro.stdu.data.outing.defaultOutingPresets
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

data class OutingUiState(
    val account: String = "",
    val serviceEntry: PortalServiceItem? = null,
    val draft: OutingFormDraft? = null,
    val loading: Boolean = false,
    val attempted: Boolean = false,
    val error: String? = null,
    val authRequired: Boolean = false,

    // 用户填写的 4 项核心字段
    val departTime: String = OutingViewModel.defaultDepartTime(),
    val returnTime: String = OutingViewModel.defaultReturnTime(OutingViewModel.defaultDepartTime(), 60),
    val reason: String = "",
    val destination: String = "",

    // 提交状态
    val submitting: Boolean = false,
    val submitSuccessMessage: String? = null,
    val submitError: String? = null,

    // 常用模板与最近记录
    val presets: List<OutingPreset> = defaultOutingPresets(),
    val records: List<OutingRecord> = emptyList(),
    val recordsLoading: Boolean = false,
)

class OutingViewModel(app: Application) : AndroidViewModel(app) {

    private val container get() = (getApplication() as TimetableApp).container

    private val _state = MutableStateFlow(OutingUiState())
    val state: StateFlow<OutingUiState> = _state.asStateFlow()

    private var loadedAccount: String? = null
    private var loadJob: Job? = null
    private var submitJob: Job? = null

    fun enter(account: String) {
        val clean = account.trim()
        if (loadedAccount != clean) {
            loadedAccount = clean
            viewModelScope.launch {
                val local = withContext(Dispatchers.IO) { container.outingStore.load(clean) }
                val depart = defaultDepartTime()
                val ret = defaultReturnTime(depart, 60)
                _state.update {
                    it.copy(
                        account = clean,
                        presets = local.presets,
                        reason = it.reason.ifBlank { local.lastReason },
                        destination = it.destination.ifBlank { local.lastDestination },
                        departTime = depart,
                        returnTime = ret,
                        records = local.recentRecords,
                        attempted = false,
                        error = null,
                        authRequired = false,
                        submitSuccessMessage = null,
                        submitError = null,
                    )
                }
                refreshAll()
            }
        } else if (!_state.value.attempted && !_state.value.loading) {
            refreshAll()
        }
    }

    /** 拉取门户办事目录条目 + 学工外出登记预填表单 + 最近记录。 */
    fun refreshAll() {
        if (loadJob?.isActive == true) return
        loadJob = viewModelScope.launch {
            val creds = resolveCredentials() ?: return@launch
            _state.update {
                it.copy(
                    loading = true,
                    attempted = true,
                    error = null,
                    authRequired = false,
                )
            }
            // 非阻塞拉取门户 188 项办事目录定位条目
            val serviceEntry = withContext(Dispatchers.IO) {
                runCatching { container.outingClient.fetchOutingServiceEntry(creds.account) }.getOrNull()
            }
            try {
                val draft = withContext(Dispatchers.IO) {
                    container.outingClient.fetchFormDraft(creds.account, creds.password)
                }
                val remoteRecords = withContext(Dispatchers.IO) {
                    runCatching {
                        container.outingClient.fetchRecentRecords(creds.account, creds.password, currentPage = 1, showCount = 15)
                    }.getOrNull()
                }
                _state.update { cur ->
                    val mergedRecords = if (!remoteRecords.isNullOrEmpty()) remoteRecords else cur.records
                    cur.copy(
                        account = creds.account,
                        serviceEntry = serviceEntry ?: cur.serviceEntry,
                        draft = draft,
                        loading = false,
                        error = null,
                        authRequired = false,
                        records = mergedRecords,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: PortalHumanVerifyException) {
                _state.update {
                    it.copy(
                        serviceEntry = serviceEntry ?: it.serviceEntry,
                        loading = false,
                        authRequired = true,
                        error = e.message ?: "外网触发人机校验，请点击「学工校验」完成认证",
                    )
                }
            } catch (e: Throwable) {
                val msg = e.message?.takeIf { it.isNotBlank() } ?: "学工外出登记表单加载失败，请点击「学工校验」刷新会话"
                _state.update {
                    it.copy(
                        serviceEntry = serviceEntry ?: it.serviceEntry,
                        loading = false,
                        authRequired = msg.contains("校验") || msg.contains("登录") || msg.contains("会话"),
                        error = msg,
                    )
                }
            }
        }
    }

    fun setDepartTime(time: String) {
        _state.update { cur ->
            val adjustedReturn = ensureReturnAfter(time, cur.returnTime)
            cur.copy(departTime = time, returnTime = adjustedReturn, submitError = null)
        }
    }

    fun setReturnTime(time: String) {
        _state.update { it.copy(returnTime = time, submitError = null) }
    }

    /** 以当前时间为起点，快速设定返回时长（如 +30分 / +1小时 / +2小时）。 */
    fun applyQuickDuration(minutes: Int) {
        val depart = defaultDepartTime()
        val ret = defaultReturnTime(depart, minutes)
        _state.update { it.copy(departTime = depart, returnTime = ret, submitError = null) }
    }

    /** 快速将返回时间设为当天封顶安全时间 21:50:00。 */
    fun applyReturnBeforeCurfew() {
        val depart = _state.value.departTime
        val target = "21:50:00"
        val start = runCatching { LocalTime.parse(depart, TIME_FMT) }.getOrNull()
        val finalReturn = if (start != null && !LocalTime.of(21, 50, 0).isAfter(start)) {
            "21:59:00"
        } else {
            target
        }
        _state.update { it.copy(returnTime = finalReturn, submitError = null) }
    }

    fun setReason(text: String) {
        _state.update { it.copy(reason = text, submitError = null) }
    }

    fun setDestination(text: String) {
        _state.update { it.copy(destination = text, submitError = null) }
    }

    /** 一键套用常用外出模板（填入事由、地点并自动推算起止时间）。 */
    fun applyPreset(preset: OutingPreset) {
        val depart = defaultDepartTime()
        val ret = defaultReturnTime(depart, preset.durationMinutes)
        _state.update {
            it.copy(
                departTime = depart,
                returnTime = ret,
                reason = preset.reason,
                destination = preset.destination,
                submitError = null,
                submitSuccessMessage = null,
            )
        }
    }

    /** 将当前事由与地点保存为常用快速模板。 */
    fun saveCurrentAsPreset() {
        val snap = _state.value
        val reason = snap.reason.trim()
        val dest = snap.destination.trim()
        if (reason.isEmpty() || dest.isEmpty()) {
            _state.update { it.copy(submitError = "请先填写外出事由与外出地点再保存模板") }
            return
        }
        val duration = computeDurationMinutes(snap.departTime, snap.returnTime).coerceIn(15, 480)
        val preset = OutingPreset(
            id = "custom_${System.currentTimeMillis()}",
            label = "$reason · $dest",
            reason = reason,
            destination = dest,
            durationMinutes = duration,
        )
        viewModelScope.launch {
            val updated = withContext(Dispatchers.IO) {
                container.outingStore.addPreset(snap.account, preset)
            }
            _state.update { it.copy(presets = updated.presets, submitError = null) }
        }
    }

    fun deletePreset(presetId: String) {
        val account = _state.value.account
        viewModelScope.launch {
            val updated = withContext(Dispatchers.IO) {
                container.outingStore.removePreset(account, presetId)
            }
            _state.update { it.copy(presets = updated.presets) }
        }
    }

    fun dismissSubmitSuccess() {
        _state.update { it.copy(submitSuccessMessage = null) }
    }

    /** 提交龙山外出登记（`POST /zftal-xgxt-web/form-manage/add/wcdj.zf`）。 */
    fun submit() {
        if (submitJob?.isActive == true) return
        val snap = _state.value
        val draft = snap.draft
        if (draft == null) {
            _state.update { it.copy(submitError = "学生预填信息尚未加载，请先刷新或完成「学工校验」") }
            return
        }
        val validationError = StduOutingClient.validateInputs(
            departTime = snap.departTime,
            returnTime = snap.returnTime,
            reason = snap.reason,
            destination = snap.destination,
        )
        if (validationError != null) {
            _state.update { it.copy(submitError = validationError) }
            return
        }

        submitJob = viewModelScope.launch {
            val creds = resolveCredentials(forSubmit = true) ?: return@launch
            _state.update { it.copy(submitting = true, submitError = null, submitSuccessMessage = null) }
            val now = LocalDateTime.now()
            try {
                val msg = withContext(Dispatchers.IO) {
                    container.outingClient.submitOuting(
                        account = creds.account,
                        password = creds.password,
                        draft = draft,
                        departTime = snap.departTime,
                        returnTime = snap.returnTime,
                        reason = snap.reason,
                        destination = snap.destination,
                        now = now,
                    )
                }
                val submittedRecord = OutingRecord(
                    id = "",
                    createTime = now.format(DATE_TIME_FMT),
                    applyTime = draft.applyTime.ifBlank { now.format(DATE_TIME_FMT) },
                    departTime = snap.departTime.trim(),
                    returnTime = snap.returnTime.trim(),
                    reason = snap.reason.trim(),
                    destination = snap.destination.trim(),
                )
                val localUpdated = withContext(Dispatchers.IO) {
                    container.outingStore.recordSubmission(
                        account = creds.account,
                        reason = snap.reason.trim(),
                        destination = snap.destination.trim(),
                        record = submittedRecord,
                    )
                }
                val remoteRecords = withContext(Dispatchers.IO) {
                    runCatching {
                        container.outingClient.fetchRecentRecords(creds.account, creds.password, currentPage = 1, showCount = 15)
                    }.getOrNull()
                }
                _state.update { cur ->
                    cur.copy(
                        submitting = false,
                        submitError = null,
                        submitSuccessMessage = "时间：${snap.departTime.take(5)} – ${snap.returnTime.take(5)}\n事由：${snap.reason.trim()}\n地点：${snap.destination.trim()}\n\n报备已提交成功，龙山及校本部门禁权限自动生效。",
                        records = if (!remoteRecords.isNullOrEmpty()) remoteRecords else localUpdated.recentRecords,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: PortalHumanVerifyException) {
                _state.update {
                    it.copy(
                        submitting = false,
                        authRequired = true,
                        submitError = e.message ?: "外网触发人机校验，请完成「学工校验」后重试",
                    )
                }
            } catch (e: Throwable) {
                val err = e.message?.takeIf { it.isNotBlank() } ?: "提交失败，请检查学工登录态后重试"
                _state.update {
                    it.copy(
                        submitting = false,
                        authRequired = err.contains("校验") || err.contains("登录") || err.contains("会话"),
                        submitError = err,
                    )
                }
            }
        }
    }

    private data class ResolvedCreds(val account: String, val password: String)

    private suspend fun resolveCredentials(forSubmit: Boolean = false): ResolvedCreds? {
        val s = container.settings.first()
        if (s.account.isBlank()) {
            _state.update {
                if (forSubmit) it.copy(submitting = false, submitError = "请先登录统一身份认证账号")
                else it.copy(loading = false, attempted = true, error = "请先登录统一身份认证账号")
            }
            return null
        }
        val password = runCatching { Crypto.decrypt(s.passwordEnc) }.getOrNull().orEmpty()
        val hasSession = hydrateSessionCookies(s.account, s.stduCookiesEnc)
        if (password.isBlank() && !hasSession) {
            _state.update {
                if (forSubmit) it.copy(submitting = false, authRequired = true, submitError = "学工会话已失效，请点击「学工校验」刷新登录")
                else it.copy(loading = false, attempted = true, authRequired = true, error = "学工会话未就绪，请点击「学工校验」刷新登录")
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

    companion object {
        private val TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.US)
        private val DATE_TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.US)
        private val MIN_ALLOWED: LocalTime = LocalTime.of(6, 0, 0)
        private val MAX_DEPART: LocalTime = LocalTime.of(21, 58, 0)
        private val MAX_RETURN: LocalTime = LocalTime.of(21, 59, 59)

        internal fun defaultDepartTime(now: LocalTime = LocalTime.now()): String {
            val clamped = when {
                now.isBefore(MIN_ALLOWED) -> MIN_ALLOWED
                now.isAfter(MAX_DEPART) -> MAX_DEPART
                else -> now.withNano(0)
            }
            return clamped.format(TIME_FMT)
        }

        internal fun defaultReturnTime(departStr: String, durationMinutes: Int): String {
            val start = runCatching { LocalTime.parse(departStr, TIME_FMT) }.getOrDefault(LocalTime.of(12, 0, 0))
            val added = start.plusMinutes(durationMinutes.coerceAtLeast(5).toLong())
            val clamped = if (added.isBefore(start) || added.isAfter(MAX_RETURN)) MAX_RETURN else added
            return clamped.format(TIME_FMT)
        }

        private fun ensureReturnAfter(departStr: String, currentReturnStr: String): String {
            val start = runCatching { LocalTime.parse(departStr, TIME_FMT) }.getOrNull() ?: return currentReturnStr
            val end = runCatching { LocalTime.parse(currentReturnStr, TIME_FMT) }.getOrNull()
            return if (end == null || !end.isAfter(start)) {
                defaultReturnTime(departStr, 60)
            } else {
                currentReturnStr
            }
        }

        private fun computeDurationMinutes(departStr: String, returnStr: String): Int {
            val start = runCatching { LocalTime.parse(departStr, TIME_FMT) }.getOrNull() ?: return 60
            val end = runCatching { LocalTime.parse(returnStr, TIME_FMT) }.getOrNull() ?: return 60
            return ((end.toSecondOfDay() - start.toSecondOfDay()) / 60).coerceAtLeast(15)
        }
    }
}
