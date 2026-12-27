package top.kiespro.stdu.ui.gym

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
import top.kiespro.stdu.data.gym.GymAvailability
import top.kiespro.stdu.data.gym.GymBannedException
import top.kiespro.stdu.data.gym.GymBookingLogic
import top.kiespro.stdu.data.gym.GymCompanion
import top.kiespro.stdu.data.gym.GymCompanionLookupResult
import top.kiespro.stdu.data.gym.GymDateOption
import top.kiespro.stdu.data.gym.GymNotice
import top.kiespro.stdu.data.gym.GymNotification
import top.kiespro.stdu.data.gym.GymOpeningRules
import top.kiespro.stdu.data.gym.GymReservation
import top.kiespro.stdu.data.gym.GymReservationLog
import top.kiespro.stdu.data.gym.GymReservationTab
import top.kiespro.stdu.data.gym.GymSessionExpiredException
import top.kiespro.stdu.data.gym.GymSportType
import top.kiespro.stdu.data.gym.GymStartTimeOption
import top.kiespro.stdu.data.gym.GymTimePeriod
import top.kiespro.stdu.data.gym.GymUserProfile
import top.kiespro.stdu.data.local.Crypto
import top.kiespro.stdu.data.network.PortalHumanVerifyException
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID

enum class GymSubScreen {
    TIME_SELECT,
    VENUE_SELECT,
    MY_RESERVATIONS,
    RULES,
}

enum class GymVenueViewMode {
    FLOOR_PLAN,
    LIST,
}

data class GymConfirmSheetState(
    val visible: Boolean = false,
    val checking: Boolean = false,
    val venueId: Int = 0,
    val venueName: String = "",
    val venueNumber: Int? = null,
    val sport: GymSportType = GymSportType.BADMINTON,
    val date: String = "",
    val dateTitle: String = "",
    val dateShortLabel: String = "",
    val weekdayLabel: String = "",
    val startTime: String = "",
    val endTime: String = "",
    val durationSlots: Int = 2,
    val slotTimes: List<String> = emptyList(),
    val companionLimit: Int = 0,
    val companionInput: String = "",
    val companionLookingUp: Boolean = false,
    val companionError: String? = null,
    val selectedCompanions: List<GymCompanion> = emptyList(),
    val submitting: Boolean = false,
    val submitError: String? = null,
    val idempotencyKey: String = "",
)

data class GymReservationDetailState(
    val visible: Boolean = false,
    val loading: Boolean = false,
    val reservation: GymReservation? = null,
    val logs: List<GymReservationLog> = emptyList(),
    val error: String? = null,
)

data class GymUiState(
    val account: String = "",
    val profile: GymUserProfile? = null,
    val subScreen: GymSubScreen = GymSubScreen.TIME_SELECT,

    // 规则、公告与日期列表
    val rules: GymOpeningRules = GymOpeningRules(),
    val dateOptions: List<GymDateOption> = GymBookingLogic.buildDateOptions(GymOpeningRules()),
    val notices: List<GymNotice> = emptyList(),
    val unreadNotifications: Int = 0,

    // 选时间状态（图 1）
    val selectedDate: String = LocalDate.now().toString(),
    val selectedSport: GymSportType = GymSportType.BADMINTON,
    val durationSlots: Int = 2,
    val selectedPeriod: GymTimePeriod = GymTimePeriod.EVENING,
    val userPickedPeriod: Boolean = false,
    val selectedStartTime: String? = null,

    // 余位与计算结果
    val availability: GymAvailability? = null,
    val startTimeOptions: List<GymStartTimeOption> = emptyList(),
    val loading: Boolean = false,
    val refreshing: Boolean = false,
    val attempted: Boolean = false,
    val error: String? = null,
    val authRequired: Boolean = false,
    val banUntil: String? = null,
    val infoBanner: String? = null,

    // 选场地状态（图 2）
    val selectedVenueId: Int? = null,
    val venueViewMode: GymVenueViewMode = GymVenueViewMode.FLOOR_PLAN,
    val showUnavailableInList: Boolean = false,
    val takenOverMessage: String? = null,

    // 核对单弹窗 & 成功弹窗
    val confirmSheet: GymConfirmSheetState = GymConfirmSheetState(),
    val bookingSuccess: GymReservation? = null,

    // 我的预约 & 详情 & 取消 & 消息
    val myTab: GymReservationTab = GymReservationTab.UPCOMING,
    val myReservations: List<GymReservation> = emptyList(),
    val upcomingReservations: List<GymReservation> = emptyList(),
    val myLoading: Boolean = false,
    val myError: String? = null,
    val cancellingId: Int? = null,
    val detailState: GymReservationDetailState = GymReservationDetailState(),
    val notificationsVisible: Boolean = false,
    val notificationsLoading: Boolean = false,
    val notifications: List<GymNotification> = emptyList(),
    val locationPreview: Pair<GymSportType, Int>? = null,
) {
    val selectedDateOption: GymDateOption?
        get() = dateOptions.firstOrNull { it.isoDate == selectedDate }

    val selectedStartOption: GymStartTimeOption?
        get() = selectedStartTime?.let { st -> startTimeOptions.firstOrNull { it.startTime == st } }

    val selectedVenueEvaluation
        get() = selectedVenueId?.let { vid ->
            selectedStartOption?.venueEvaluations?.firstOrNull { it.venue.id == vid }
        }
}

class GymViewModel(app: Application) : AndroidViewModel(app) {

    private val container get() = (getApplication() as TimetableApp).container

    private val _state = MutableStateFlow(GymUiState())
    val state: StateFlow<GymUiState> = _state.asStateFlow()

    private var loadedAccount: String? = null
    private var generation: Long = 0L
    private var loadJob: Job? = null
    private var availabilityJob: Job? = null
    private var myJob: Job? = null
    private var submitJob: Job? = null

    fun enter(account: String) {
        val clean = account.trim()
        if (loadedAccount != clean) {
            loadedAccount = clean
            generation++
            cancelActiveJobs()
            val defaultRules = GymOpeningRules()
            val today = LocalDate.now()
            _state.value = GymUiState(
                account = clean,
                rules = defaultRules,
                dateOptions = GymBookingLogic.buildDateOptions(defaultRules, today),
                selectedDate = today.toString(),
                selectedPeriod = defaultPeriodForNow(),
            )
            refreshAll()
        } else if (!_state.value.attempted && !_state.value.loading) {
            refreshAll()
        }
    }

    /** 离开校本部或隐藏入口时清除本次选择并重置子页。 */
    fun resetSelectionOnLeave() {
        generation++
        cancelActiveJobs()
        _state.update { cur ->
            cur.copy(
                subScreen = GymSubScreen.TIME_SELECT,
                selectedStartTime = null,
                selectedVenueId = null,
                takenOverMessage = null,
                infoBanner = null,
                confirmSheet = GymConfirmSheetState(),
                bookingSuccess = null,
                detailState = GymReservationDetailState(),
                notificationsVisible = false,
                locationPreview = null,
            )
        }
    }

    fun navigateTo(screen: GymSubScreen) {
        _state.update { it.copy(subScreen = screen, infoBanner = null) }
        if (screen == GymSubScreen.MY_RESERVATIONS) {
            loadMyReservations(_state.value.myTab)
        }
    }

    fun navigateBackSubScreen(): Boolean {
        val cur = _state.value
        if (cur.confirmSheet.visible) {
            dismissConfirmSheet()
            return true
        }
        if (cur.detailState.visible) {
            dismissReservationDetail()
            return true
        }
        if (cur.notificationsVisible) {
            dismissNotifications()
            return true
        }
        if (cur.locationPreview != null) {
            dismissLocationPreview()
            return true
        }
        return when (cur.subScreen) {
            GymSubScreen.TIME_SELECT -> false
            GymSubScreen.VENUE_SELECT -> {
                _state.update { it.copy(subScreen = GymSubScreen.TIME_SELECT, takenOverMessage = null) }
                true
            }
            GymSubScreen.MY_RESERVATIONS, GymSubScreen.RULES -> {
                _state.update { it.copy(subScreen = GymSubScreen.TIME_SELECT) }
                true
            }
        }
    }

    fun refreshAll(forceReauth: Boolean = false) {
        val gen = ++generation
        loadJob?.cancel()
        availabilityJob?.cancel()
        loadJob = viewModelScope.launch {
            val creds = resolveCredentials(gen) ?: return@launch
            _state.update {
                it.copy(
                    loading = it.availability == null,
                    refreshing = it.availability != null,
                    attempted = true,
                    error = null,
                    authRequired = false,
                    banUntil = null,
                    infoBanner = null,
                )
            }
            try {
                val profile = withContext(Dispatchers.IO) {
                    container.gymClient.ensureSession(creds.account, creds.password, forceRefresh = forceReauth)
                }
                val rules = withContext(Dispatchers.IO) {
                    container.gymClient.fetchOpeningRules(creds.account, creds.password)
                }
                val today = LocalDate.now()
                val dateOptions = GymBookingLogic.buildDateOptions(rules, today)

                // 并行拉取非关键辅助信息（即将开始的预约用于冲突检测、公告、未读数）
                val upcoming = withContext(Dispatchers.IO) {
                    runCatching {
                        container.gymClient.fetchMyReservations(creds.account, creds.password, GymReservationTab.UPCOMING)
                    }.getOrDefault(emptyList())
                }
                val notices = withContext(Dispatchers.IO) {
                    runCatching { container.gymClient.fetchActiveNotices(creds.account, creds.password) }
                        .getOrDefault(emptyList())
                }
                val unread = withContext(Dispatchers.IO) {
                    runCatching { container.gymClient.fetchUnreadNotificationCount(creds.account, creds.password) }
                        .getOrDefault(0)
                }

                if (gen != generation) return@launch

                val cur = _state.value
                val clampedDuration = cur.durationSlots.coerceIn(1, rules.maxSlotsPerBooking.coerceIn(1, 4))
                val initialDate = chooseInitialDate(cur.selectedDate, dateOptions, rules, today)
                val availability = withContext(Dispatchers.IO) {
                    container.gymClient.fetchAvailability(creds.account, creds.password, initialDate, cur.selectedSport)
                }
                if (gen != generation) return@launch

                // 若今天已经全部过期，自动切到下一个已开放日期
                var finalDate = initialDate
                var finalAvailability = availability
                var computed = GymBookingLogic.computeStartTimeOptions(
                    availability = finalAvailability,
                    durationSlots = clampedDuration,
                    userIdentity = profile.identity,
                    today = today,
                    nowTime = LocalTime.now(),
                    myReservations = upcoming,
                )
                if (finalDate == today.toString() && computed.all { it.expired }) {
                    val nextBookable = dateOptions.firstOrNull { it.bookable && it.isoDate > finalDate }
                    if (nextBookable != null) {
                        val nextAvail = withContext(Dispatchers.IO) {
                            runCatching {
                                container.gymClient.fetchAvailability(
                                    creds.account,
                                    creds.password,
                                    nextBookable.isoDate,
                                    cur.selectedSport,
                                )
                            }.getOrNull()
                        }
                        if (gen != generation) return@launch
                        if (nextAvail != null) {
                            finalDate = nextBookable.isoDate
                            finalAvailability = nextAvail
                            computed = GymBookingLogic.computeStartTimeOptions(
                                availability = finalAvailability,
                                durationSlots = clampedDuration,
                                userIdentity = profile.identity,
                                today = today,
                                nowTime = LocalTime.now(),
                                myReservations = upcoming,
                            )
                        }
                    }
                }

                val keptStart = cur.selectedStartTime?.takeIf { st ->
                    computed.any { it.startTime == st && it.selectable }
                }
                val effectivePeriod = resolvePeriod(
                    currentPeriod = cur.selectedPeriod,
                    userPicked = cur.userPickedPeriod,
                    selectedStart = keptStart,
                    options = computed,
                )
                val keptVenueId = if (keptStart != null) {
                    val evals = computed.firstOrNull { it.startTime == keptStart }?.venueEvaluations.orEmpty()
                    cur.selectedVenueId?.takeIf { vid -> evals.any { it.venue.id == vid && it.isAvailable } }
                } else {
                    null
                }

                _state.update {
                    it.copy(
                        account = creds.account,
                        profile = profile,
                        rules = rules,
                        dateOptions = dateOptions,
                        notices = notices,
                        unreadNotifications = unread,
                        upcomingReservations = upcoming,
                        myReservations = if (it.myTab == GymReservationTab.UPCOMING) upcoming else it.myReservations,
                        selectedDate = finalDate,
                        durationSlots = clampedDuration,
                        availability = finalAvailability,
                        startTimeOptions = computed,
                        selectedPeriod = effectivePeriod,
                        selectedStartTime = keptStart,
                        selectedVenueId = keptVenueId,
                        loading = false,
                        refreshing = false,
                        error = null,
                        authRequired = false,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (gen != generation) return@launch
                applyLoadFailure(e)
            }
        }
    }

    fun selectDate(dateOption: GymDateOption) {
        if (!dateOption.bookable) {
            // 未到放号时间点击时，实时重查 rules/opening 确认是否已放号
            recheckLockedDate(dateOption)
            return
        }
        if (dateOption.isoDate == _state.value.selectedDate && _state.value.availability != null) return
        _state.update {
            it.copy(
                selectedDate = dateOption.isoDate,
                selectedStartTime = null,
                selectedVenueId = null,
                userPickedPeriod = false,
                takenOverMessage = null,
                infoBanner = null,
            )
        }
        reloadAvailability()
    }

    private fun recheckLockedDate(target: GymDateOption) {
        val gen = ++generation
        availabilityJob?.cancel()
        availabilityJob = viewModelScope.launch {
            val creds = resolveCredentials(gen) ?: return@launch
            _state.update { it.copy(refreshing = true, infoBanner = null) }
            try {
                val rules = withContext(Dispatchers.IO) {
                    container.gymClient.fetchOpeningRules(creds.account, creds.password)
                }
                if (gen != generation) return@launch
                val updatedDates = GymBookingLogic.buildDateOptions(rules, LocalDate.now())
                val refreshed = updatedDates.firstOrNull { it.isoDate == target.isoDate }
                if (refreshed != null && refreshed.bookable) {
                    _state.update {
                        it.copy(
                            rules = rules,
                            dateOptions = updatedDates,
                            selectedDate = refreshed.isoDate,
                            selectedStartTime = null,
                            selectedVenueId = null,
                            userPickedPeriod = false,
                            refreshing = false,
                            infoBanner = null,
                        )
                    }
                    reloadAvailability()
                } else {
                    _state.update {
                        it.copy(
                            rules = rules,
                            dateOptions = updatedDates,
                            refreshing = false,
                            infoBanner = "${target.title}场地将于每天 ${rules.openTime} 开放预约",
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (gen != generation) return@launch
                _state.update { it.copy(refreshing = false, infoBanner = e.message ?: "放号状态刷新失败") }
            }
        }
    }

    fun selectSport(sport: GymSportType) {
        if (sport == _state.value.selectedSport && _state.value.availability != null) return
        _state.update {
            it.copy(
                selectedSport = sport,
                selectedStartTime = null,
                selectedVenueId = null,
                userPickedPeriod = false,
                takenOverMessage = null,
                infoBanner = null,
            )
        }
        reloadAvailability()
    }

    fun selectDuration(durationSlots: Int) {
        val cur = _state.value
        val maxSlots = cur.rules.maxSlotsPerBooking.coerceIn(1, 4)
        val clamped = durationSlots.coerceIn(1, maxSlots)
        if (clamped == cur.durationSlots) return
        val availability = cur.availability
        if (availability == null) {
            _state.update { it.copy(durationSlots = clamped, selectedStartTime = null, selectedVenueId = null) }
            return
        }
        val recomputed = GymBookingLogic.computeStartTimeOptions(
            availability = availability,
            durationSlots = clamped,
            userIdentity = cur.profile?.identity ?: 0,
            today = LocalDate.now(),
            nowTime = LocalTime.now(),
            myReservations = cur.upcomingReservations,
        )
        // 更改时长后保留仍有效的起点
        val keptStart = cur.selectedStartTime?.takeIf { st ->
            recomputed.any { it.startTime == st && it.selectable }
        }
        val keptVenue = if (keptStart != null) {
            val evals = recomputed.firstOrNull { it.startTime == keptStart }?.venueEvaluations.orEmpty()
            cur.selectedVenueId?.takeIf { vid -> evals.any { it.venue.id == vid && it.isAvailable } }
        } else {
            null
        }
        _state.update {
            it.copy(
                durationSlots = clamped,
                startTimeOptions = recomputed,
                selectedStartTime = keptStart,
                selectedVenueId = keptVenue,
                takenOverMessage = null,
            )
        }
    }

    fun selectPeriod(period: GymTimePeriod) {
        _state.update { it.copy(selectedPeriod = period, userPickedPeriod = true) }
    }

    fun selectStartTime(option: GymStartTimeOption) {
        if (!option.selectable) return
        _state.update { cur ->
            val keptVenue = cur.selectedVenueId?.takeIf { vid ->
                option.venueEvaluations.any { it.venue.id == vid && it.isAvailable }
            }
            cur.copy(
                selectedStartTime = option.startTime,
                selectedVenueId = keptVenue,
                takenOverMessage = null,
                infoBanner = null,
            )
        }
    }

    fun proceedToVenueSelection() {
        val cur = _state.value
        if (cur.selectedStartOption == null) {
            _state.update { it.copy(infoBanner = "请先选择开始时间") }
            return
        }
        _state.update {
            it.copy(
                subScreen = GymSubScreen.VENUE_SELECT,
                takenOverMessage = null,
                infoBanner = null,
            )
        }
        // 进入选场页时后台静默刷新一次余位，保持实时准确
        reloadAvailability(preserveSubScreen = true)
    }

    fun setVenueViewMode(mode: GymVenueViewMode) {
        _state.update { it.copy(venueViewMode = mode) }
    }

    fun toggleShowUnavailableInList() {
        _state.update { it.copy(showUnavailableInList = !it.showUnavailableInList) }
    }

    fun selectVenue(venueId: Int) {
        val eval = _state.value.selectedStartOption?.venueEvaluations?.firstOrNull { it.venue.id == venueId }
            ?: return
        if (!eval.isAvailable) {
            _state.update { it.copy(infoBanner = "${eval.venue.name}：${eval.reason}") }
            return
        }
        _state.update { cur ->
            val next = if (cur.selectedVenueId == venueId) null else venueId
            cur.copy(selectedVenueId = next, infoBanner = null, takenOverMessage = null)
        }
    }

    /** 打开核对预约底部弹窗：先静默复查该场地实时余位并探测随行上限。 */
    fun openConfirmSheet() {
        val cur = _state.value
        val startOpt = cur.selectedStartOption ?: return
        val venueEval = cur.selectedVenueEvaluation ?: return
        val dateOpt = cur.selectedDateOption ?: return
        val venue = venueEval.venue

        val initialSheet = GymConfirmSheetState(
            visible = true,
            checking = true,
            venueId = venue.id,
            venueName = venue.name,
            venueNumber = venue.number,
            sport = cur.selectedSport,
            date = cur.selectedDate,
            dateTitle = dateOpt.title,
            dateShortLabel = dateOpt.shortDateLabel,
            weekdayLabel = dateOpt.weekdayLabel,
            startTime = startOpt.startTime,
            endTime = startOpt.endTime,
            durationSlots = cur.durationSlots,
            slotTimes = startOpt.slotTimes,
            idempotencyKey = UUID.randomUUID().toString(),
        )
        _state.update { it.copy(confirmSheet = initialSheet, infoBanner = null, takenOverMessage = null) }

        val gen = generation
        viewModelScope.launch {
            val creds = resolveCredentials(gen, forModal = true) ?: return@launch
            try {
                val freshAvail = withContext(Dispatchers.IO) {
                    container.gymClient.fetchAvailability(creds.account, creds.password, cur.selectedDate, cur.selectedSport)
                }
                if (gen != generation) return@launch
                val recomputed = GymBookingLogic.computeStartTimeOptions(
                    availability = freshAvail,
                    durationSlots = cur.durationSlots,
                    userIdentity = _state.value.profile?.identity ?: 0,
                    today = LocalDate.now(),
                    nowTime = LocalTime.now(),
                    myReservations = _state.value.upcomingReservations,
                )
                val freshOpt = recomputed.firstOrNull { it.startTime == startOpt.startTime }
                val freshVenueEval = freshOpt?.venueEvaluations?.firstOrNull { it.venue.id == venue.id }
                if (freshVenueEval == null || !freshVenueEval.isAvailable) {
                    // 位置被占：保留原时间，清除旧位置，提示重新选场
                    val shortName = venue.number?.let { "${it}${cur.selectedSport.unitSuffix}" } ?: venue.name
                    _state.update {
                        it.copy(
                            availability = freshAvail,
                            startTimeOptions = recomputed,
                            selectedVenueId = null,
                            confirmSheet = GymConfirmSheetState(),
                            takenOverMessage = "$shortName 刚被约走了，时间不用重选，请换一块场地。",
                        )
                    }
                    return@launch
                }
                val companionLimit = withContext(Dispatchers.IO) {
                    runCatching {
                        container.gymClient.fetchCompanionLimit(
                            account = creds.account,
                            password = creds.password,
                            venueId = venue.id,
                            date = cur.selectedDate,
                            startTime = startOpt.startTime,
                            endTime = startOpt.endTime,
                        )
                    }.getOrDefault(0)
                }
                if (gen != generation) return@launch
                _state.update {
                    it.copy(
                        availability = freshAvail,
                        startTimeOptions = recomputed,
                        confirmSheet = it.confirmSheet.copy(
                            checking = false,
                            companionLimit = companionLimit,
                        ),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (gen != generation) return@launch
                _state.update {
                    it.copy(
                        confirmSheet = it.confirmSheet.copy(
                            checking = false,
                            submitError = e.message ?: "余位复查失败，请稍后重试",
                        ),
                    )
                }
            }
        }
    }

    fun dismissConfirmSheet() {
        if (_state.value.confirmSheet.submitting) return
        _state.update { it.copy(confirmSheet = GymConfirmSheetState()) }
    }

    fun onCompanionInputChange(text: String) {
        _state.update {
            it.copy(
                confirmSheet = it.confirmSheet.copy(
                    companionInput = text,
                    companionError = null,
                ),
            )
        }
    }

    /** 输入完整学号反推姓名，或输入完整姓名反推学号；绝不展示模糊候选列表。 */
    fun addCompanionByExactInput() {
        val sheet = _state.value.confirmSheet
        if (sheet.companionLookingUp || sheet.submitting) return
        val input = sheet.companionInput.trim()
        if (input.isEmpty()) {
            _state.update {
                it.copy(confirmSheet = it.confirmSheet.copy(companionError = "请输入完整学号或姓名"))
            }
            return
        }
        val gen = generation
        viewModelScope.launch {
            val creds = resolveCredentials(gen, forModal = true) ?: return@launch
            _state.update {
                it.copy(
                    confirmSheet = it.confirmSheet.copy(
                        companionLookingUp = true,
                        companionError = null,
                    ),
                )
            }
            try {
                val (result, limit) = withContext(Dispatchers.IO) {
                    container.gymClient.lookupExactCompanion(
                        account = creds.account,
                        password = creds.password,
                        venueId = sheet.venueId,
                        date = sheet.date,
                        startTime = sheet.startTime,
                        endTime = sheet.endTime,
                        rawInput = input,
                        selected = sheet.selectedCompanions,
                        fallbackLimit = sheet.companionLimit,
                    )
                }
                if (gen != generation) return@launch
                _state.update { cur ->
                    val curSheet = cur.confirmSheet
                    when (result) {
                        is GymCompanionLookupResult.Matched -> cur.copy(
                            confirmSheet = curSheet.copy(
                                companionLimit = limit,
                                companionLookingUp = false,
                                companionInput = "",
                                companionError = null,
                                selectedCompanions = curSheet.selectedCompanions + result.companion,
                            ),
                        )
                        is GymCompanionLookupResult.NotFound -> cur.copy(
                            confirmSheet = curSheet.copy(
                                companionLimit = limit,
                                companionLookingUp = false,
                                companionError = result.message,
                            ),
                        )
                        is GymCompanionLookupResult.AmbiguousName -> cur.copy(
                            confirmSheet = curSheet.copy(
                                companionLimit = limit,
                                companionLookingUp = false,
                                companionError = result.message,
                            ),
                        )
                        is GymCompanionLookupResult.Unavailable -> cur.copy(
                            confirmSheet = curSheet.copy(
                                companionLimit = limit,
                                companionLookingUp = false,
                                companionError = result.message,
                            ),
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (gen != generation) return@launch
                _state.update {
                    it.copy(
                        confirmSheet = it.confirmSheet.copy(
                            companionLookingUp = false,
                            companionError = e.message ?: "核对随行人员失败，请重试",
                        ),
                    )
                }
            }
        }
    }

    fun removeCompanion(companionId: Int) {
        _state.update { cur ->
            cur.copy(
                confirmSheet = cur.confirmSheet.copy(
                    selectedCompanions = cur.confirmSheet.selectedCompanions.filterNot { it.id == companionId },
                    companionError = null,
                ),
            )
        }
    }

    fun submitBooking() {
        val sheet = _state.value.confirmSheet
        if (sheet.submitting || sheet.checking || submitJob?.isActive == true) return
        val gen = generation
        submitJob = viewModelScope.launch {
            val creds = resolveCredentials(gen, forModal = true) ?: return@launch
            _state.update {
                it.copy(confirmSheet = it.confirmSheet.copy(submitting = true, submitError = null))
            }
            try {
                val created = withContext(Dispatchers.IO) {
                    container.gymClient.createReservation(
                        account = creds.account,
                        password = creds.password,
                        venueId = sheet.venueId,
                        date = sheet.date,
                        startTime = sheet.startTime,
                        durationSlots = sheet.durationSlots,
                        slotTimes = sheet.slotTimes,
                        companionIds = sheet.selectedCompanions.map { it.id },
                        idempotencyKey = sheet.idempotencyKey.ifBlank { UUID.randomUUID().toString() },
                    )
                }
                if (gen != generation) return@launch
                _state.update {
                    it.copy(
                        confirmSheet = GymConfirmSheetState(),
                        bookingSuccess = created,
                        selectedVenueId = null,
                        upcomingReservations = listOf(created) + it.upcomingReservations.filterNot { r -> r.id == created.id },
                    )
                }
                reloadAvailability(preserveSubScreen = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: GymBannedException) {
                if (gen != generation) return@launch
                _state.update {
                    it.copy(
                        confirmSheet = GymConfirmSheetState(),
                        banUntil = e.banUntil.ifBlank { "--" },
                        error = e.message,
                    )
                }
            } catch (e: PortalHumanVerifyException) {
                if (gen != generation) return@launch
                _state.update {
                    it.copy(
                        confirmSheet = it.confirmSheet.copy(submitting = false, submitError = e.message),
                        authRequired = true,
                    )
                }
            } catch (e: Throwable) {
                if (gen != generation) return@launch
                val msg = e.message?.takeIf { it.isNotBlank() }
                    ?: "提交未确认成功，请先在「我的预约」核实，避免重复预约"
                _state.update {
                    it.copy(
                        confirmSheet = it.confirmSheet.copy(
                            submitting = false,
                            submitError = msg,
                        ),
                    )
                }
            }
        }
    }

    fun dismissBookingSuccess(openMyReservations: Boolean = false) {
        _state.update {
            it.copy(
                bookingSuccess = null,
                subScreen = if (openMyReservations) GymSubScreen.MY_RESERVATIONS else GymSubScreen.TIME_SELECT,
            )
        }
        if (openMyReservations) {
            loadMyReservations(GymReservationTab.UPCOMING)
        }
    }

    fun selectMyTab(tab: GymReservationTab) {
        _state.update { it.copy(myTab = tab) }
        loadMyReservations(tab)
    }

    fun loadMyReservations(tab: GymReservationTab = _state.value.myTab) {
        val gen = generation
        myJob?.cancel()
        myJob = viewModelScope.launch {
            val creds = resolveCredentials(gen) ?: return@launch
            _state.update { it.copy(myLoading = true, myError = null) }
            try {
                val list = withContext(Dispatchers.IO) {
                    container.gymClient.fetchMyReservations(creds.account, creds.password, tab)
                }
                if (gen != generation) return@launch
                _state.update { cur ->
                    val updatedUpcoming = if (tab == GymReservationTab.UPCOMING) list else cur.upcomingReservations
                    val recomputed = cur.availability?.let { avail ->
                        GymBookingLogic.computeStartTimeOptions(
                            availability = avail,
                            durationSlots = cur.durationSlots,
                            userIdentity = cur.profile?.identity ?: 0,
                            today = LocalDate.now(),
                            nowTime = LocalTime.now(),
                            myReservations = updatedUpcoming,
                        )
                    } ?: cur.startTimeOptions
                    cur.copy(
                        myLoading = false,
                        myError = null,
                        myReservations = list,
                        upcomingReservations = updatedUpcoming,
                        startTimeOptions = recomputed,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (gen != generation) return@launch
                _state.update {
                    it.copy(
                        myLoading = false,
                        myError = e.message ?: "预约记录加载失败，请重试",
                        authRequired = e is PortalHumanVerifyException || e is GymSessionExpiredException,
                    )
                }
            }
        }
    }

    fun cancelReservation(reservation: GymReservation) {
        if (_state.value.cancellingId != null) return
        val gen = generation
        viewModelScope.launch {
            val creds = resolveCredentials(gen) ?: return@launch
            _state.update { it.copy(cancellingId = reservation.id, myError = null) }
            try {
                withContext(Dispatchers.IO) {
                    container.gymClient.cancelReservation(creds.account, creds.password, reservation.id)
                }
                if (gen != generation) return@launch
                _state.update { cur ->
                    cur.copy(
                        cancellingId = null,
                        myReservations = cur.myReservations.filterNot { it.id == reservation.id },
                        upcomingReservations = cur.upcomingReservations.filterNot { it.id == reservation.id },
                        infoBanner = "已取消 ${reservation.venueName}（${reservation.startTime}–${reservation.endTime}）的预约",
                    )
                }
                if (_state.value.detailState.visible && _state.value.detailState.reservation?.id == reservation.id) {
                    openReservationDetail(reservation.id)
                }
                reloadAvailability(preserveSubScreen = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (gen != generation) return@launch
                _state.update {
                    it.copy(
                        cancellingId = null,
                        myError = e.message ?: "取消预约失败，请重试",
                    )
                }
            }
        }
    }

    fun openReservationDetail(reservationId: Int) {
        val gen = generation
        val existing = _state.value.myReservations.firstOrNull { it.id == reservationId }
            ?: _state.value.upcomingReservations.firstOrNull { it.id == reservationId }
        _state.update {
            it.copy(
                detailState = GymReservationDetailState(
                    visible = true,
                    loading = true,
                    reservation = existing,
                ),
            )
        }
        viewModelScope.launch {
            val creds = resolveCredentials(gen, forModal = true) ?: return@launch
            try {
                val detail = withContext(Dispatchers.IO) {
                    container.gymClient.fetchReservationDetail(creds.account, creds.password, reservationId)
                }
                val logs = withContext(Dispatchers.IO) {
                    runCatching { container.gymClient.fetchReservationLogs(creds.account, creds.password, reservationId) }
                        .getOrDefault(emptyList())
                }
                if (gen != generation) return@launch
                _state.update {
                    it.copy(
                        detailState = GymReservationDetailState(
                            visible = true,
                            loading = false,
                            reservation = detail,
                            logs = logs,
                        ),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (gen != generation) return@launch
                _state.update {
                    it.copy(
                        detailState = it.detailState.copy(
                            loading = false,
                            error = e.message ?: "预约详情加载失败",
                        ),
                    )
                }
            }
        }
    }

    fun dismissReservationDetail() {
        _state.update { it.copy(detailState = GymReservationDetailState()) }
    }

    fun openLocationPreview(sport: GymSportType, venueNumber: Int) {
        _state.update { it.copy(locationPreview = sport to venueNumber) }
    }

    fun dismissLocationPreview() {
        _state.update { it.copy(locationPreview = null) }
    }

    fun openNotifications() {
        val gen = generation
        _state.update { it.copy(notificationsVisible = true, notificationsLoading = true) }
        viewModelScope.launch {
            val creds = resolveCredentials(gen, forModal = true) ?: return@launch
            try {
                val list = withContext(Dispatchers.IO) {
                    container.gymClient.fetchNotifications(creds.account, creds.password)
                }
                if (gen != generation) return@launch
                _state.update {
                    it.copy(
                        notificationsLoading = false,
                        notifications = list,
                        unreadNotifications = list.count { n -> !n.isRead },
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                if (gen != generation) return@launch
                _state.update { it.copy(notificationsLoading = false) }
            }
        }
    }

    fun dismissNotifications() {
        _state.update { it.copy(notificationsVisible = false) }
    }

    fun markAllNotificationsRead() {
        val gen = generation
        viewModelScope.launch {
            val creds = resolveCredentials(gen, forModal = true) ?: return@launch
            runCatching {
                withContext(Dispatchers.IO) {
                    container.gymClient.markAllNotificationsRead(creds.account, creds.password)
                }
            }.onSuccess {
                if (gen != generation) return@onSuccess
                _state.update { cur ->
                    cur.copy(
                        unreadNotifications = 0,
                        notifications = cur.notifications.map { it.copy(isRead = true) },
                    )
                }
            }
        }
    }

    fun clickNotification(item: GymNotification) {
        val gen = generation
        if (!item.isRead) {
            viewModelScope.launch {
                val creds = resolveCredentials(gen, forModal = true) ?: return@launch
                runCatching {
                    withContext(Dispatchers.IO) {
                        container.gymClient.markNotificationRead(creds.account, creds.password, item.id)
                    }
                }.onSuccess {
                    if (gen != generation) return@onSuccess
                    _state.update { cur ->
                        val updated = cur.notifications.map { if (it.id == item.id) it.copy(isRead = true) else it }
                        cur.copy(notifications = updated, unreadNotifications = updated.count { !it.isRead })
                    }
                }
            }
        }
        item.relatedId?.let { rid ->
            _state.update { it.copy(notificationsVisible = false) }
            openReservationDetail(rid)
        }
    }

    fun clearInfoBanner() {
        _state.update { it.copy(infoBanner = null) }
    }

    private fun reloadAvailability(preserveSubScreen: Boolean = false) {
        val gen = ++generation
        availabilityJob?.cancel()
        availabilityJob = viewModelScope.launch {
            val creds = resolveCredentials(gen) ?: return@launch
            val snap = _state.value
            _state.update {
                it.copy(
                    loading = it.availability == null,
                    refreshing = it.availability != null,
                    error = null,
                    authRequired = false,
                )
            }
            try {
                val avail = withContext(Dispatchers.IO) {
                    container.gymClient.fetchAvailability(creds.account, creds.password, snap.selectedDate, snap.selectedSport)
                }
                if (gen != generation) return@launch
                val cur = _state.value
                val computed = GymBookingLogic.computeStartTimeOptions(
                    availability = avail,
                    durationSlots = cur.durationSlots,
                    userIdentity = cur.profile?.identity ?: 0,
                    today = LocalDate.now(),
                    nowTime = LocalTime.now(),
                    myReservations = cur.upcomingReservations,
                )
                val keptStart = cur.selectedStartTime?.takeIf { st ->
                    computed.any { it.startTime == st && it.selectable }
                }
                val effectivePeriod = resolvePeriod(
                    currentPeriod = cur.selectedPeriod,
                    userPicked = cur.userPickedPeriod,
                    selectedStart = keptStart,
                    options = computed,
                )
                val keptVenue = if (keptStart != null) {
                    val evals = computed.firstOrNull { it.startTime == keptStart }?.venueEvaluations.orEmpty()
                    cur.selectedVenueId?.takeIf { vid -> evals.any { it.venue.id == vid && it.isAvailable } }
                } else {
                    null
                }
                val nextSub = if (preserveSubScreen && cur.subScreen == GymSubScreen.VENUE_SELECT && keptStart == null) {
                    GymSubScreen.TIME_SELECT
                } else {
                    cur.subScreen
                }
                _state.update {
                    it.copy(
                        availability = avail,
                        startTimeOptions = computed,
                        selectedPeriod = effectivePeriod,
                        selectedStartTime = keptStart,
                        selectedVenueId = keptVenue,
                        subScreen = nextSub,
                        loading = false,
                        refreshing = false,
                        error = null,
                        authRequired = false,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (gen != generation) return@launch
                applyLoadFailure(e)
            }
        }
    }

    private fun applyLoadFailure(e: Throwable) {
        when (e) {
            is GymBannedException -> _state.update {
                it.copy(
                    loading = false,
                    refreshing = false,
                    banUntil = e.banUntil.ifBlank { "--" },
                    error = e.message,
                )
            }
            is PortalHumanVerifyException -> _state.update {
                it.copy(
                    loading = false,
                    refreshing = false,
                    authRequired = true,
                    error = e.message ?: "外网触发人机校验，请点击「网页认证」后重试",
                )
            }
            is GymSessionExpiredException -> _state.update {
                it.copy(
                    loading = false,
                    refreshing = false,
                    authRequired = true,
                    error = e.message ?: "体育馆登录状态已失效，请重新认证",
                )
            }
            else -> _state.update {
                val msg = e.message?.takeIf { m -> m.isNotBlank() } ?: "场馆数据加载失败，请稍后重试"
                it.copy(
                    loading = false,
                    refreshing = false,
                    authRequired = msg.contains("认证") || msg.contains("登录") || msg.contains("会话"),
                    error = msg,
                )
            }
        }
    }

    private data class ResolvedCreds(val account: String, val password: String)

    private suspend fun resolveCredentials(gen: Long, forModal: Boolean = false): ResolvedCreds? {
        val s = container.settings.first()
        if (gen != generation) return null
        if (s.account.isBlank()) {
            _state.update {
                if (forModal) it.copy(confirmSheet = it.confirmSheet.copy(checking = false, submitting = false, submitError = "请先登录统一身份认证账号"))
                else it.copy(loading = false, refreshing = false, attempted = true, error = "请先登录统一身份认证账号")
            }
            return null
        }
        val password = runCatching { Crypto.decrypt(s.passwordEnc) }.getOrNull().orEmpty()
        val rawCookies = runCatching { Crypto.decrypt(s.stduCookiesEnc) }.getOrNull().orEmpty()
        if (rawCookies.isNotBlank()) {
            container.academicClient.restoreCookiesIfNeeded(s.account, rawCookies)
        }
        val hasSession = container.academicClient.sessionClientFor(s.account) != null
        if (password.isBlank() && !hasSession) {
            _state.update {
                if (forModal) it.copy(
                    authRequired = true,
                    confirmSheet = it.confirmSheet.copy(checking = false, submitting = false, submitError = "登录态未就绪，请先完成统一身份认证"),
                ) else it.copy(
                    loading = false,
                    refreshing = false,
                    attempted = true,
                    authRequired = true,
                    error = "统一身份认证会话未就绪，请点击「网页认证」后重试",
                )
            }
            return null
        }
        return ResolvedCreds(account = s.account, password = password)
    }

    private fun cancelActiveJobs() {
        loadJob?.cancel()
        availabilityJob?.cancel()
        myJob?.cancel()
        submitJob?.cancel()
    }

    private fun chooseInitialDate(
        current: String,
        options: List<GymDateOption>,
        rules: GymOpeningRules,
        today: LocalDate,
    ): String {
        val existing = options.firstOrNull { it.isoDate == current && it.bookable }
        if (existing != null) return existing.isoDate
        val firstBookable = options.firstOrNull { it.bookable }
        return firstBookable?.isoDate ?: rules.bookableDates.firstOrNull() ?: today.toString()
    }

    private fun resolvePeriod(
        currentPeriod: GymTimePeriod,
        userPicked: Boolean,
        selectedStart: String?,
        options: List<GymStartTimeOption>,
    ): GymTimePeriod {
        if (selectedStart != null) {
            options.firstOrNull { it.startTime == selectedStart }?.let { return it.period }
        }
        if (userPicked) return currentPeriod
        val availableInCurrent = options.any { it.period == currentPeriod && it.selectable }
        if (availableInCurrent) return currentPeriod
        return GymTimePeriod.entries.firstOrNull { p -> options.any { it.period == p && it.selectable } }
            ?: GymTimePeriod.entries.firstOrNull { p -> options.any { it.period == p && !it.expired } }
            ?: currentPeriod
    }

    private fun defaultPeriodForNow(now: LocalTime = LocalTime.now()): GymTimePeriod = when {
        now.hour < 12 -> GymTimePeriod.MORNING
        now.hour < 18 -> GymTimePeriod.AFTERNOON
        else -> GymTimePeriod.EVENING
    }
}
