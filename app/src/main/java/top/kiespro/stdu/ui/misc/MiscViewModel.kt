package top.kiespro.stdu.ui.misc

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import top.kiespro.stdu.TimetableApp
import top.kiespro.stdu.data.TermCalculator
import top.kiespro.stdu.data.TermSpec
import top.kiespro.stdu.data.local.Crypto
import top.kiespro.stdu.data.model.BuildingOption
import top.kiespro.stdu.data.model.CAMPUS_LONGSHAN
import top.kiespro.stdu.data.model.CachedGrades
import top.kiespro.stdu.data.model.EmptyClassroom
import top.kiespro.stdu.data.model.EmptyClassroomQuery
import top.kiespro.stdu.data.model.GradeItem
import top.kiespro.stdu.data.model.defaultBuildingsForCampus
import top.kiespro.stdu.data.model.defaultMaxPeriodForCampus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalTime

data class MiscUiState(
    val gradesLoading: Boolean = false,
    val gradesLoaded: Boolean = false,
    val gradesFetchedAt: Long = 0L,
    val gradesError: String? = null,
    val grades: List<GradeItem> = emptyList(),
    val selectedGradeTerm: String = "",

    val campusId: String = CAMPUS_LONGSHAN,
    val buildings: List<BuildingOption> = defaultBuildingsForCampus(CAMPUS_LONGSHAN),
    val maxPeriod: Int = defaultMaxPeriodForCampus(CAMPUS_LONGSHAN),
    /** 本地筛选的教学楼名称（空串表示全部教学楼；全校区数据一次拉取后本地即时筛选） */
    val selectedBuildingName: String = "",
    val roomTypeId: String = "",
    val week: Int = 1,
    val dayOfWeek: Int = TermCalculator.today().dayOfWeek.value,
    val selectedPeriods: Set<Int> = defaultCurrentPeriods(),
    val roomsLoading: Boolean = false,
    val roomsQueried: Boolean = false,
    val roomsError: String? = null,
    val rooms: List<EmptyClassroom> = emptyList(),
    val roomKeyword: String = "",
)

private fun defaultCurrentPeriods(): Set<Int> {
    val now = LocalTime.now()
    val mins = now.hour * 60 + now.minute
    return when {
        mins < 9 * 60 + 50 -> setOf(1, 2)
        mins < 12 * 60 + 30 -> setOf(3, 4)
        mins < 15 * 60 + 45 -> setOf(5, 6)
        mins < 18 * 60 + 0 -> setOf(7, 8)
        else -> setOf(9, 10)
    }
}

class MiscViewModel(app: Application) : AndroidViewModel(app) {

    private val container get() = (getApplication() as TimetableApp).container

    private val _state = MutableStateFlow(MiscUiState())
    val state: StateFlow<MiscUiState> = _state.asStateFlow()

    private var initializedAccount: String? = null
    private var syncedPreferredCampusId: String? = null
    private var roomsQueryJob: Job? = null

    fun enter(
        currentTerm: TermSpec,
        currentWeek: Int,
        preferredCampusId: String,
    ) {
        viewModelScope.launch {
            val s = container.settings.first()
            val accountChanged = initializedAccount != s.account || !_state.value.gradesLoaded
            val campusPrefChanged = syncedPreferredCampusId != null && syncedPreferredCampusId != preferredCampusId

            if (accountChanged) {
                initializedAccount = s.account
                syncedPreferredCampusId = preferredCampusId
                val cachedGrades = withContext(Dispatchers.IO) { container.gradesCache.load(s.account) }
                val maxP = defaultMaxPeriodForCampus(preferredCampusId)
                _state.update {
                    it.copy(
                        grades = cachedGrades?.items.orEmpty(),
                        gradesFetchedAt = cachedGrades?.fetchedAt ?: 0L,
                        gradesLoaded = true,
                        gradesError = null,
                        campusId = preferredCampusId,
                        buildings = defaultBuildingsForCampus(preferredCampusId),
                        maxPeriod = maxP,
                        selectedBuildingName = "",
                        selectedPeriods = it.selectedPeriods.filterTo(linkedSetOf()) { p -> p <= maxP }.ifEmpty { defaultCurrentPeriods() },
                        week = currentWeek.coerceIn(1, s.termWeeks.coerceAtLeast(1)),
                        rooms = emptyList(),
                        roomsQueried = false,
                        roomsError = null,
                    )
                }
                if (s.account.isNotBlank() && s.passwordEnc.isNotBlank()) {
                    if (cachedGrades == null) refreshGrades()
                    refreshCampusMeta(preferredCampusId, currentTerm)
                }
            } else if (campusPrefChanged) {
                syncedPreferredCampusId = preferredCampusId
                applyCampusSwitch(preferredCampusId, currentTerm, autoQuery = _state.value.roomsQueried)
            }
        }
    }

    /** 进入「空教室」页面时调用：如果尚未拉取过则自动展示全局默认校区的全部空教室 */
    fun ensureEmptyClassroomsLoaded(currentTerm: TermSpec) {
        val snap = _state.value
        if (!snap.roomsQueried && !snap.roomsLoading) {
            queryEmptyClassrooms(currentTerm)
        }
    }

    fun refreshGrades() {
        if (_state.value.gradesLoading) return
        viewModelScope.launch {
            val s = container.settings.first()
            if (s.account.isBlank()) {
                _state.update { it.copy(gradesError = "请先登录教务账号") }
                return@launch
            }
            val password = runCatching { Crypto.decrypt(s.passwordEnc) }.getOrNull()
            if (password.isNullOrBlank()) {
                _state.update { it.copy(gradesError = "未保存教务密码，请重新登录后同步") }
                return@launch
            }
            _state.update { it.copy(gradesLoading = true, gradesError = null) }
            try {
                val list = withContext(Dispatchers.IO) {
                    container.academicClient.fetchGrades(
                        account = s.account,
                        password = password,
                        baseUrl = s.baseUrl,
                    )
                }
                val now = System.currentTimeMillis()
                val cached = CachedGrades(account = s.account, fetchedAt = now, items = list)
                withContext(Dispatchers.IO) { container.gradesCache.save(cached) }
                _state.update {
                    val validTerm = if (it.selectedGradeTerm.isNotBlank() && list.none { g -> g.termLabel == it.selectedGradeTerm }) "" else it.selectedGradeTerm
                    it.copy(
                        gradesLoading = false,
                        gradesLoaded = true,
                        gradesFetchedAt = now,
                        gradesError = null,
                        grades = list,
                        selectedGradeTerm = validTerm,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update {
                    it.copy(
                        gradesLoading = false,
                        gradesError = e.message?.takeIf { m -> m.isNotBlank() } ?: "成绩获取失败，请检查校园网连接后重试",
                    )
                }
            }
        }
    }

    fun selectGradeTerm(termLabel: String) {
        _state.update { it.copy(selectedGradeTerm = termLabel) }
    }

    fun selectCampus(campusId: String, currentTerm: TermSpec) {
        if (_state.value.campusId == campusId) return
        applyCampusSwitch(campusId, currentTerm, autoQuery = true)
    }

    private fun applyCampusSwitch(campusId: String, currentTerm: TermSpec, autoQuery: Boolean) {
        val maxP = defaultMaxPeriodForCampus(campusId)
        _state.update {
            val trimmedPeriods = it.selectedPeriods.filterTo(linkedSetOf()) { p -> p <= maxP }.ifEmpty { setOf(1, 2) }
            it.copy(
                campusId = campusId,
                buildings = defaultBuildingsForCampus(campusId),
                maxPeriod = maxP,
                selectedBuildingName = "",
                selectedPeriods = trimmedPeriods,
                rooms = emptyList(),
                roomsQueried = false,
                roomsError = null,
            )
        }
        refreshCampusMeta(campusId, currentTerm)
        if (autoQuery) queryEmptyClassrooms(currentTerm)
    }

    private fun refreshCampusMeta(campusId: String, currentTerm: TermSpec) {
        viewModelScope.launch {
            val s = container.settings.first()
            if (s.account.isBlank() || s.passwordEnc.isBlank()) return@launch
            val password = runCatching { Crypto.decrypt(s.passwordEnc) }.getOrNull() ?: return@launch
            val meta = runCatching {
                withContext(Dispatchers.IO) {
                    container.academicClient.fetchCampusClassroomMeta(
                        account = s.account,
                        password = password,
                        campusId = campusId,
                        year = currentTerm.xnm,
                        term = currentTerm.term,
                        baseUrl = s.baseUrl,
                    )
                }
            }.getOrNull() ?: return@launch

            _state.update { cur ->
                if (cur.campusId != campusId) cur
                else cur.copy(
                    buildings = meta.buildings,
                    maxPeriod = meta.maxPeriod,
                    selectedPeriods = cur.selectedPeriods.filterTo(linkedSetOf()) { p -> p <= meta.maxPeriod }.ifEmpty { setOf(1, 2) },
                )
            }
        }
    }

    /** 本地即时按教学楼筛选（无需重新请求网络） */
    fun selectBuildingName(name: String) = _state.update { it.copy(selectedBuildingName = name) }

    fun selectRoomType(id: String, currentTerm: TermSpec) {
        if (_state.value.roomTypeId == id) return
        _state.update { it.copy(roomTypeId = id) }
        queryEmptyClassrooms(currentTerm)
    }

    fun selectRoomWeek(week: Int, maxWeeks: Int, currentTerm: TermSpec) {
        val clamped = week.coerceIn(1, maxWeeks.coerceAtLeast(1))
        if (_state.value.week == clamped) return
        _state.update { it.copy(week = clamped) }
        queryEmptyClassrooms(currentTerm)
    }

    fun selectRoomDay(day: Int, currentTerm: TermSpec) {
        val clamped = day.coerceIn(1, 7)
        if (_state.value.dayOfWeek == clamped) return
        _state.update { it.copy(dayOfWeek = clamped) }
        queryEmptyClassrooms(currentTerm)
    }

    fun togglePeriod(period: Int, currentTerm: TermSpec) {
        var changed = false
        _state.update { cur ->
            val next = cur.selectedPeriods.toMutableSet()
            if (period in next) {
                if (next.size > 1) {
                    next.remove(period)
                    changed = true
                }
            } else {
                next.add(period)
                changed = true
            }
            cur.copy(selectedPeriods = next.sorted().toSet())
        }
        if (changed) queryEmptyClassrooms(currentTerm)
    }

    fun setPeriods(periods: Set<Int>, currentTerm: TermSpec) {
        if (periods.isEmpty()) return
        var changed = false
        _state.update { cur ->
            val valid = periods.filterTo(linkedSetOf()) { it in 1..cur.maxPeriod }
            if (valid.isEmpty() || valid == cur.selectedPeriods) cur
            else {
                changed = true
                cur.copy(selectedPeriods = valid)
            }
        }
        if (changed) queryEmptyClassrooms(currentTerm)
    }

    fun setRoomKeyword(keyword: String) {
        _state.update { it.copy(roomKeyword = keyword) }
    }

    fun queryEmptyClassrooms(currentTerm: TermSpec) {
        roomsQueryJob?.cancel()
        roomsQueryJob = viewModelScope.launch {
            val s = container.settings.first()
            if (s.account.isBlank()) {
                _state.update { it.copy(roomsLoading = false, roomsError = "请先登录教务账号") }
                return@launch
            }
            val password = runCatching { Crypto.decrypt(s.passwordEnc) }.getOrNull()
            if (password.isNullOrBlank()) {
                _state.update { it.copy(roomsLoading = false, roomsError = "未保存教务密码，请重新登录后使用") }
                return@launch
            }
            val snap = _state.value
            // 始终拉取整个校区的空闲教室，教学楼在本地即时筛选
            val query = EmptyClassroomQuery(
                campusId = snap.campusId,
                xnm = currentTerm.xnm,
                term = currentTerm.term,
                week = snap.week,
                dayOfWeek = snap.dayOfWeek,
                periods = snap.selectedPeriods,
                buildingId = "",
                roomTypeId = snap.roomTypeId,
            )
            _state.update { it.copy(roomsLoading = true, roomsError = null) }
            try {
                val list = withContext(Dispatchers.IO) {
                    container.academicClient.fetchEmptyClassrooms(
                        account = s.account,
                        password = password,
                        query = query,
                        baseUrl = s.baseUrl,
                    )
                }
                _state.update { cur ->
                    val validBuilding = if (cur.selectedBuildingName.isNotBlank() && list.none { it.building == cur.selectedBuildingName }) {
                        ""
                    } else cur.selectedBuildingName
                    cur.copy(
                        roomsLoading = false,
                        roomsQueried = true,
                        roomsError = null,
                        rooms = list,
                        selectedBuildingName = validBuilding,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update {
                    it.copy(
                        roomsLoading = false,
                        roomsQueried = true,
                        roomsError = e.message?.takeIf { m -> m.isNotBlank() } ?: "空教室获取失败，请检查校园网连接后重试",
                    )
                }
            }
        }
    }
}
