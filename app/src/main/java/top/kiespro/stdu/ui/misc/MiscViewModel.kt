package top.kiespro.stdu.ui.misc

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import top.kiespro.stdu.TimetableApp
import top.kiespro.stdu.data.academic.*
import top.kiespro.stdu.data.food.CachedLongshanFood
import top.kiespro.stdu.data.food.FoodShop
import top.kiespro.stdu.data.food.FoodWheelScope
import top.kiespro.stdu.data.library.*
import top.kiespro.stdu.data.local.Crypto
import top.kiespro.stdu.data.model.*
import top.kiespro.stdu.data.news.JwcState
import top.kiespro.stdu.data.network.PortalHumanVerifyException
import java.io.IOException
import java.time.LocalTime

data class ExamUiState(
    val data: CachedExams? = null,
    val loading: Boolean = false,
    val error: String? = null,
    val showingCache: Boolean = false,
)

data class MiscUiState(
    val gradesLoading: Boolean = false,
    val gradesLoaded: Boolean = false,
    val gradesFetchedAt: Long = 0L,
    val gradesError: String? = null,
    val grades: List<GradeItem> = emptyList(),
    val selectedGradeTerm: String = "",

    val examAccount: String = "",
    val exams: Map<TermSpec, ExamUiState> = emptyMap(),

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
    val roomFreeSpans: Map<String, RoomFreeSpan> = emptyMap(),
    val roomFreeSpansLoading: Boolean = false,
    val roomFreeSpansError: Boolean = false,
    val sortRoomsByFreeDuration: Boolean = false,
    val roomPeriodTimes: List<PeriodTime> = longshanPeriodTimes(),
    val roomKeyword: String = "",

    // 图书系统：门户借阅统计（带本地缓存）
    val libraryStats: LibraryBorrowStats? = null,
    val libraryStatsLoading: Boolean = false,
    val libraryStatsAttempted: Boolean = false,
    val libraryStatsError: String? = null,
    val libraryStatsHumanVerifyBlocked: Boolean = false,

    // 图书系统：OPAC 馆藏检索
    val libraryKeyword: String = "",
    val libraryField: LibrarySearchField = LibrarySearchField.ANY,
    val libraryCampusScope: LibraryCampusScope = LibraryCampusScope.LONGSHAN,
    val librarySelectedLocationCode: String = "",
    val libraryDocType: LibraryDocType = LibraryDocType.ALL,
    val librarySortField: LibrarySortField = LibrarySortField.RELEVANCE,
    val librarySearching: Boolean = false,
    val libraryLoadingMore: Boolean = false,
    val librarySearched: Boolean = false,
    val librarySearchError: String? = null,
    val libraryTotal: Int = 0,
    val libraryPage: Int = 1,
    val libraryBooks: List<LibraryBookItem> = emptyList(),
    val libraryLocationFacets: List<LibraryLocationFacet> = emptyList(),

    // 图书系统：单本馆藏明细
    val librarySelectedBook: LibraryBookItem? = null,
    val libraryHoldingsLoading: Boolean = false,
    val libraryHoldingsError: String? = null,
    val libraryHoldings: List<LibraryHoldingItem> = emptyList(),

    // 龙山校区：随机吃什么转盘（每次进入抓取，失败回退上次缓存；默认不选全量商户）
    val foodWheelLoading: Boolean = false,
    val foodWheelFromCache: Boolean = false,
    val foodWheelFetchedAt: Long = 0L,
    val foodWheelError: String? = null,
    val foodWheelAllShops: List<FoodShop> = emptyList(),
    val foodWheelScope: FoodWheelScope = FoodWheelScope.CANTEEN_F1_F2,
    val foodWheelExcludedIds: Set<Int> = emptySet(),
    val foodWheelHistory: List<FoodShop> = emptyList(),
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

    val news = container.jwcNews.state.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), JwcState())

    fun refreshNews(force: Boolean = false) = viewModelScope.launch(Dispatchers.IO) {
        container.jwcNews.refresh(force)
    }

    fun markNewsRead(urls: List<String>) = viewModelScope.launch(Dispatchers.IO) {
        container.jwcNews.markRead(urls)
    }

    private var initializedAccount: String? = null
    private var syncedPreferredCampusId: String? = null
    private var roomsQueryJob: Job? = null
    private var librarySearchJob: Job? = null
    private var libraryHoldingsJob: Job? = null
    private var foodWheelJob: Job? = null
    private val examScope = viewModelScope + SupervisorJob(viewModelScope.coroutineContext.job)

    private data class RoomDayCacheKey(
        val account: String,
        val campusId: String,
        val xnm: Int,
        val term: Int,
        val week: Int,
        val dayOfWeek: Int,
        val roomTypeId: String,
    )

    private class RoomDayCacheEntry(
        val periods: MutableMap<Int, Set<String>> = LinkedHashMap(),
        var updatedAt: Long = System.currentTimeMillis(),
    )

    private val roomDayCacheLock = Any()
    private val roomDayFreeCache = LinkedHashMap<RoomDayCacheKey, RoomDayCacheEntry>(16, 0.75f, true)

    private fun clearRoomDayCache(key: RoomDayCacheKey? = null) {
        synchronized(roomDayCacheLock) {
            if (key == null) {
                roomDayFreeCache.clear()
            } else {
                roomDayFreeCache.remove(key)
                if (key.roomTypeId.isNotBlank()) {
                    roomDayFreeCache.remove(key.copy(roomTypeId = ""))
                }
            }
        }
    }

    private fun getCachedPeriodFreeIds(
        key: RoomDayCacheKey,
        periods: Collection<Int>,
        now: Long = System.currentTimeMillis(),
    ): Map<Int, Set<String>> = synchronized(roomDayCacheLock) {
        fun freshEntry(k: RoomDayCacheKey): RoomDayCacheEntry? {
            val e = roomDayFreeCache[k] ?: return null
            if (now - e.updatedAt >= ROOM_PERIOD_CACHE_TTL_MS) {
                roomDayFreeCache.remove(k)
                return null
            }
            return e
        }
        val direct = freshEntry(key)
        val allTypes = if (key.roomTypeId.isNotBlank()) freshEntry(key.copy(roomTypeId = "")) else null
        val out = LinkedHashMap<Int, Set<String>>()
        for (p in periods) {
            val ids = direct?.periods?.get(p) ?: allTypes?.periods?.get(p)
            if (ids != null) out[p] = ids
        }
        out
    }

    private fun putCachedPeriodFreeIds(
        key: RoomDayCacheKey,
        period: Int,
        ids: Set<String>,
        now: Long = System.currentTimeMillis(),
    ) {
        synchronized(roomDayCacheLock) {
            val existing = roomDayFreeCache[key]
            val entry = if (existing != null && now - existing.updatedAt < ROOM_PERIOD_CACHE_TTL_MS) {
                existing
            } else {
                RoomDayCacheEntry(updatedAt = now).also { roomDayFreeCache[key] = it }
            }
            entry.periods[period] = ids
            entry.updatedAt = now
            while (roomDayFreeCache.size > ROOM_DAY_CACHE_MAX_KEYS) {
                val eldest = roomDayFreeCache.keys.firstOrNull() ?: break
                roomDayFreeCache.remove(eldest)
            }
        }
    }

    init {
        // 退出登录时杂项页可能不在屏幕上，但 ViewModel 仍由 Activity 持有。
        viewModelScope.launch {
            container.settings.flow.map { it.account }.distinctUntilChanged().collect(::setExamAccount)
        }
    }

    private fun setExamAccount(account: String) {
        if (account == _state.value.examAccount) return
        examScope.coroutineContext.cancelChildren()
        _state.update { it.copy(examAccount = account, exams = emptyMap()) }
    }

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
                clearRoomDayCache()
                val cachedGrades = withContext(Dispatchers.IO) { container.gradesCache.load(s.account) }
                val cachedLibrary = withContext(Dispatchers.IO) { container.libraryStatsCache.load(s.account) }
                val cachedFood = withContext(Dispatchers.IO) { container.longshanFoodCache.load() }
                val maxP = defaultMaxPeriodForCampus(preferredCampusId)
                val periodTimes = resolveEmptyRoomPeriodTimes(preferredCampusId, s.periodProfiles(), maxP)
                val defaultLibraryScope = campusScopeFromCampusId(preferredCampusId)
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
                        roomFreeSpans = emptyMap(),
                        roomFreeSpansLoading = false,
                        roomFreeSpansError = false,
                        roomPeriodTimes = periodTimes,
                        roomsQueried = false,
                        roomsError = null,
                        libraryStats = cachedLibrary?.stats,
                        libraryStatsAttempted = false,
                        libraryStatsError = null,
                        libraryStatsHumanVerifyBlocked = false,
                        libraryCampusScope = defaultLibraryScope,
                        librarySelectedLocationCode = "",
                        foodWheelAllShops = it.foodWheelAllShops.ifEmpty { cachedFood?.shops.orEmpty() },
                        foodWheelFetchedAt = if (it.foodWheelFetchedAt > 0L) it.foodWheelFetchedAt else cachedFood?.fetchedAt ?: 0L,
                        foodWheelFromCache = it.foodWheelAllShops.isEmpty() && cachedFood?.shops?.isNotEmpty() == true,
                    )
                }
                if (s.account.isNotBlank() && s.hasAuthCredential) {
                    if (cachedGrades == null) refreshGrades()
                    refreshCampusMeta(preferredCampusId, currentTerm)
                }
            } else if (campusPrefChanged) {
                syncedPreferredCampusId = preferredCampusId
                applyCampusSwitch(preferredCampusId, currentTerm, autoQuery = _state.value.roomsQueried)
                val nextLibraryScope = campusScopeFromCampusId(preferredCampusId)
                _state.update {
                    it.copy(
                        libraryCampusScope = nextLibraryScope,
                        librarySelectedLocationCode = "",
                    )
                }
                if (_state.value.librarySearched && _state.value.libraryKeyword.isNotBlank()) {
                    searchLibrary()
                }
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

    private fun hydrateSessionCookies(account: String, cookiesEnc: String): Boolean {
        val raw = runCatching { Crypto.decrypt(cookiesEnc) }.getOrNull().orEmpty()
        if (raw.isNotBlank()) {
            container.academicClient.restoreCookiesIfNeeded(account, raw)
        }
        return container.academicClient.sessionClientFor(account) != null
    }

    fun refreshGrades() {
        if (_state.value.gradesLoading) return
        viewModelScope.launch {
            val s = container.settings.first()
            if (s.account.isBlank()) {
                _state.update { it.copy(gradesError = "请先登录教务账号") }
                return@launch
            }
            val password = runCatching { Crypto.decrypt(s.passwordEnc) }.getOrNull().orEmpty()
            val hasSession = hydrateSessionCookies(s.account, s.stduCookiesEnc)
            if (password.isBlank() && !hasSession) {
                _state.update { it.copy(gradesError = "登录凭据已失效，请重新登录后同步") }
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

    /** 入口和详情共用同一学期的结果。切换查询学期不影响入口显示的课表学期。 */
    fun loadExams(account: String, term: TermSpec, force: Boolean = false) {
        setExamAccount(account)
        val previous = _state.value.exams[term]
        if (previous?.loading == true) return
        fun isFresh(data: CachedExams) = System.currentTimeMillis() - data.fetchedAt in 0 until EXAM_CACHE_TTL_MS
        if (!force && previous?.data != null && isFresh(previous.data)) return
        fun publish(state: ExamUiState) {
            _state.update {
                if (it.examAccount != account) it
                else it.copy(exams = it.exams + (term to state))
            }
        }
        if (account.isBlank()) {
            publish(ExamUiState(error = "请先登录教务账号"))
            return
        }
        publish(ExamUiState(previous?.data, loading = true))
        examScope.launch {
            val cached = previous?.data ?: withContext(Dispatchers.IO) { container.examCache.load(account, term) }
            if (cached != null) {
                val refresh = force || !isFresh(cached)
                publish(ExamUiState(cached, loading = refresh))
                if (!refresh) return@launch
            }
            try {
                val s = container.settings.first()
                if (s.account != account) return@launch
                val result = withContext(Dispatchers.IO) {
                    val password = runCatching { Crypto.decrypt(s.passwordEnc) }.getOrNull().orEmpty()
                    val hasSession = hydrateSessionCookies(account, s.stduCookiesEnc)
                    if (password.isBlank() && !hasSession) throw IOException("登录凭据已失效，请重新登录后查询")
                    val items = container.academicClient.fetchExams(account, password, term.xnm, term.term, s.baseUrl)
                    CachedExams(account, System.currentTimeMillis(), items)
                }
                if (container.settings.first().account != account) return@launch
                val saved = withContext(Dispatchers.IO) {
                    runCatching { container.examCache.save(term, result) }.isSuccess
                }
                publish(ExamUiState(result, error = if (saved) null else "已更新考试安排，但未能保存到本机"))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val message = when (e) {
                    is java.net.UnknownHostException, is java.net.SocketException, is java.net.SocketTimeoutException -> null
                    is IOException -> e.message
                    else -> null
                } ?: "考试查询失败，请检查网络后重试"
                publish(ExamUiState(cached, error = message, showingCache = cached != null))
            }
        }
    }

    fun selectCampus(campusId: String, currentTerm: TermSpec) {
        if (_state.value.campusId == campusId) return
        applyCampusSwitch(campusId, currentTerm, autoQuery = true)
    }

    private fun applyCampusSwitch(campusId: String, currentTerm: TermSpec, autoQuery: Boolean) {
        val maxP = defaultMaxPeriodForCampus(campusId)
        val fallbackTimes = if (campusId == CAMPUS_LONGSHAN) longshanPeriodTimes() else benbuPeriodTimes()
        _state.update {
            val trimmedPeriods = it.selectedPeriods.filterTo(linkedSetOf()) { p -> p <= maxP }.ifEmpty { setOf(1, 2) }
            it.copy(
                campusId = campusId,
                buildings = defaultBuildingsForCampus(campusId),
                maxPeriod = maxP,
                selectedBuildingName = "",
                selectedPeriods = trimmedPeriods,
                rooms = emptyList(),
                roomFreeSpans = emptyMap(),
                roomFreeSpansLoading = false,
                roomFreeSpansError = false,
                roomPeriodTimes = fallbackTimes,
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
            if (s.account.isBlank() || !s.hasAuthCredential) return@launch
            val password = runCatching { Crypto.decrypt(s.passwordEnc) }.getOrNull().orEmpty()
            val hasSession = hydrateSessionCookies(s.account, s.stduCookiesEnc)
            if (password.isBlank() && !hasSession) return@launch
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

            var maxPeriodChanged = false
            _state.update { cur ->
                if (cur.campusId != campusId) cur
                else {
                    maxPeriodChanged = cur.maxPeriod != meta.maxPeriod && cur.roomsQueried
                    cur.copy(
                        buildings = meta.buildings,
                        maxPeriod = meta.maxPeriod,
                        selectedPeriods = cur.selectedPeriods.filterTo(linkedSetOf()) { p -> p <= meta.maxPeriod }.ifEmpty { setOf(1, 2) },
                    )
                }
            }
            if (maxPeriodChanged) queryEmptyClassrooms(currentTerm)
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

    fun toggleSortRoomsByFreeDuration() {
        _state.update { it.copy(sortRoomsByFreeDuration = !it.sortRoomsByFreeDuration) }
    }

    fun queryEmptyClassrooms(currentTerm: TermSpec, forceRefresh: Boolean = false) {
        roomsQueryJob?.cancel()
        roomsQueryJob = viewModelScope.launch {
            val s = container.settings.first()
            if (s.account.isBlank()) {
                _state.update { it.copy(roomsLoading = false, roomFreeSpansLoading = false, roomsError = "请先登录教务账号") }
                return@launch
            }
            val password = runCatching { Crypto.decrypt(s.passwordEnc) }.getOrNull().orEmpty()
            val hasSession = hydrateSessionCookies(s.account, s.stduCookiesEnc)
            if (password.isBlank() && !hasSession) {
                _state.update { it.copy(roomsLoading = false, roomFreeSpansLoading = false, roomsError = "登录凭据已失效，请重新登录后使用") }
                return@launch
            }
            val snap = _state.value
            val maxP = maxOf(snap.maxPeriod, snap.selectedPeriods.maxOrNull() ?: 1)
            val periodTimes = resolveEmptyRoomPeriodTimes(snap.campusId, s.periodProfiles(), maxP)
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
            val cacheKey = RoomDayCacheKey(
                account = s.account,
                campusId = query.campusId,
                xnm = query.xnm,
                term = query.term,
                week = query.week,
                dayOfWeek = query.dayOfWeek,
                roomTypeId = query.roomTypeId,
            )
            if (forceRefresh) clearRoomDayCache(cacheKey)
            _state.update {
                it.copy(
                    roomsLoading = true,
                    roomsError = null,
                    roomFreeSpansLoading = false,
                    roomFreeSpansError = false,
                    roomPeriodTimes = periodTimes,
                )
            }
            try {
                val list = withContext(Dispatchers.IO) {
                    container.academicClient.fetchEmptyClassrooms(
                        account = s.account,
                        password = password,
                        query = query,
                        baseUrl = s.baseUrl,
                    )
                }
                if (query.periods.size == 1) {
                    putCachedPeriodFreeIds(cacheKey, query.periods.first(), list.mapTo(HashSet()) { it.id })
                }

                val probePeriods = periodsToProbeForContinuity(query.periods, maxP)
                val cachedProbes = getCachedPeriodFreeIds(cacheKey, probePeriods)
                val missingPeriods = probePeriods.filter { it !in cachedProbes }

                val immediateSpans = if (list.isNotEmpty() && missingPeriods.isEmpty()) {
                    computeContinuousFreeSpans(
                        rooms = list,
                        selectedPeriods = query.periods,
                        maxPeriod = maxP,
                        probedFreeRoomIds = cachedProbes,
                        periodTimes = periodTimes,
                    )
                } else {
                    emptyMap()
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
                        roomFreeSpans = immediateSpans,
                        roomFreeSpansLoading = list.isNotEmpty() && missingPeriods.isNotEmpty(),
                        roomFreeSpansError = false,
                        roomPeriodTimes = periodTimes,
                    )
                }

                if (list.isNotEmpty() && missingPeriods.isNotEmpty()) {
                    val mergedProbes = LinkedHashMap<Int, Set<String>>(cachedProbes)
                    val semaphore = Semaphore(ROOM_PROBE_CONCURRENCY)
                    val probeResults = coroutineScope {
                        missingPeriods.map { period ->
                            async(Dispatchers.IO) {
                                semaphore.withPermit {
                                    try {
                                        val ids = container.academicClient.fetchEmptyClassrooms(
                                            account = s.account,
                                            password = password,
                                            query = query.copy(periods = setOf(period)),
                                            baseUrl = s.baseUrl,
                                        ).mapTo(HashSet()) { it.id }
                                        putCachedPeriodFreeIds(cacheKey, period, ids)
                                        period to ids
                                    } catch (ce: CancellationException) {
                                        throw ce
                                    } catch (_: Throwable) {
                                        period to null
                                    }
                                }
                            }
                        }.awaitAll()
                    }
                    for ((period, ids) in probeResults) {
                        if (ids != null) mergedProbes[period] = ids
                    }
                    val hasAnyProbe = mergedProbes.isNotEmpty()
                    val spans = if (hasAnyProbe) {
                        computeContinuousFreeSpans(
                            rooms = list,
                            selectedPeriods = query.periods,
                            maxPeriod = maxP,
                            probedFreeRoomIds = mergedProbes,
                            periodTimes = periodTimes,
                        )
                    } else {
                        emptyMap()
                    }
                    _state.update { cur ->
                        cur.copy(
                            roomFreeSpans = spans,
                            roomFreeSpansLoading = false,
                            roomFreeSpansError = !hasAnyProbe,
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update {
                    it.copy(
                        roomsLoading = false,
                        roomFreeSpansLoading = false,
                        roomsQueried = true,
                        roomsError = e.message?.takeIf { m -> m.isNotBlank() } ?: "空教室获取失败，请检查校园网连接后重试",
                    )
                }
            }
        }
    }

    /** 进入「图书系统」页时首次自动尝试拉取门户借阅统计（失败时保留本地缓存，不阻塞馆藏检索） */
    fun ensureLibraryEntered() {
        val snap = _state.value
        if (!snap.libraryStatsAttempted && !snap.libraryStatsLoading) {
            refreshLibraryStats()
        }
    }

    fun refreshLibraryStats() {
        if (_state.value.libraryStatsLoading) return
        viewModelScope.launch {
            val s = container.settings.first()
            if (s.account.isBlank()) {
                _state.update {
                    it.copy(
                        libraryStatsAttempted = true,
                        libraryStatsHumanVerifyBlocked = false,
                        libraryStatsError = "请先登录统一身份认证账号以同步借阅统计",
                    )
                }
                return@launch
            }
            val password = runCatching { Crypto.decrypt(s.passwordEnc) }.getOrNull().orEmpty()
            val hasSession = hydrateSessionCookies(s.account, s.stduCookiesEnc)
            if (password.isBlank() && !hasSession) {
                _state.update {
                    it.copy(
                        libraryStatsAttempted = true,
                        libraryStatsHumanVerifyBlocked = false,
                        libraryStatsError = "登录凭据已失效，请重新登录后同步借阅统计",
                    )
                }
                return@launch
            }
            _state.update {
                it.copy(
                    libraryStatsLoading = true,
                    libraryStatsAttempted = true,
                    libraryStatsError = null,
                    libraryStatsHumanVerifyBlocked = false,
                )
            }
            try {
                val stats = withContext(Dispatchers.IO) {
                    container.libraryClient.fetchBorrowStats(
                        account = s.account,
                        password = password,
                    )
                }
                withContext(Dispatchers.IO) {
                    container.libraryStatsCache.save(CachedLibraryStats(account = s.account, stats = stats))
                }
                _state.update {
                    it.copy(
                        libraryStats = stats,
                        libraryStatsLoading = false,
                        libraryStatsError = null,
                        libraryStatsHumanVerifyBlocked = false,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: PortalHumanVerifyException) {
                _state.update { cur ->
                    val hint = if (cur.libraryStats != null) {
                        "外网暂不支持刷新借阅统计，已展示上次缓存"
                    } else {
                        "借阅统计仅支持校园网刷新，下方检索不受影响"
                    }
                    cur.copy(
                        libraryStatsLoading = false,
                        libraryStatsHumanVerifyBlocked = true,
                        libraryStatsError = hint,
                    )
                }
            } catch (e: Throwable) {
                _state.update { cur ->
                    val base = e.message?.takeIf { m -> m.isNotBlank() } ?: "借阅统计刷新失败，请稍后重试"
                    val msg = if (cur.libraryStats != null) "$base（已展示上次缓存）" else base
                    cur.copy(
                        libraryStatsLoading = false,
                        libraryStatsHumanVerifyBlocked = false,
                        libraryStatsError = msg,
                    )
                }
            }
        }
    }

    fun setLibraryKeyword(keyword: String) {
        _state.update { it.copy(libraryKeyword = keyword) }
    }

    fun selectLibraryField(field: LibrarySearchField) {
        if (_state.value.libraryField == field) return
        _state.update { it.copy(libraryField = field) }
        if (_state.value.librarySearched && _state.value.libraryKeyword.isNotBlank()) {
            searchLibrary()
        }
    }

    fun selectLibraryCampusScope(scope: LibraryCampusScope) {
        if (_state.value.libraryCampusScope == scope && _state.value.librarySelectedLocationCode.isEmpty()) return
        _state.update {
            it.copy(
                libraryCampusScope = scope,
                librarySelectedLocationCode = "",
            )
        }
        if (_state.value.librarySearched && _state.value.libraryKeyword.isNotBlank()) {
            searchLibrary()
        }
    }

    fun selectLibraryLocation(locationCode: String) {
        if (_state.value.librarySelectedLocationCode == locationCode) return
        _state.update { it.copy(librarySelectedLocationCode = locationCode) }
        if (_state.value.librarySearched && _state.value.libraryKeyword.isNotBlank()) {
            searchLibrary()
        }
    }

    fun selectLibraryDocType(docType: LibraryDocType) {
        if (_state.value.libraryDocType == docType) return
        _state.update { it.copy(libraryDocType = docType) }
        if (_state.value.librarySearched && _state.value.libraryKeyword.isNotBlank()) {
            searchLibrary()
        }
    }

    fun selectLibrarySortField(sortField: LibrarySortField) {
        if (_state.value.librarySortField == sortField) return
        _state.update { it.copy(librarySortField = sortField) }
        if (_state.value.librarySearched && _state.value.libraryKeyword.isNotBlank()) {
            searchLibrary()
        }
    }

    fun searchLibrary() {
        val snap = _state.value
        val kw = snap.libraryKeyword.trim()
        if (kw.isEmpty()) {
            _state.update { it.copy(librarySearchError = "请输入书名、作者、ISBN 或索书号") }
            return
        }
        runLibrarySearch(page = 1, append = false)
    }

    fun loadMoreLibrary() {
        val snap = _state.value
        if (snap.librarySearching || snap.libraryLoadingMore) return
        if (snap.libraryBooks.size >= snap.libraryTotal) return
        runLibrarySearch(page = snap.libraryPage + 1, append = true)
    }

    private fun runLibrarySearch(page: Int, append: Boolean) {
        librarySearchJob?.cancel()
        librarySearchJob = viewModelScope.launch {
            val snap = _state.value
            val kw = snap.libraryKeyword.trim()
            if (kw.isEmpty()) return@launch
            val s = container.settings.first()
            val password = runCatching { Crypto.decrypt(s.passwordEnc) }.getOrNull().orEmpty()
            if (s.account.isNotBlank()) hydrateSessionCookies(s.account, s.stduCookiesEnc)

            _state.update {
                if (append) it.copy(libraryLoadingMore = true, librarySearchError = null)
                else it.copy(
                    librarySearching = true,
                    libraryLoadingMore = false,
                    librarySearchError = null,
                    libraryPage = 1,
                )
            }
            try {
                val res = withContext(Dispatchers.IO) {
                    container.libraryClient.searchBooks(
                        keyword = kw,
                        field = snap.libraryField,
                        campusScope = snap.libraryCampusScope,
                        selectedLocationCode = snap.librarySelectedLocationCode,
                        docType = snap.libraryDocType,
                        sortField = snap.librarySortField,
                        page = page,
                        pageSize = LIBRARY_PAGE_SIZE,
                        account = s.account,
                        password = password,
                    )
                }
                _state.update { cur ->
                    val mergedBooks = if (append) {
                        val existing = cur.libraryBooks.mapTo(HashSet()) { it.marcRecNo.ifBlank { "${it.title}|${it.callNo}" } }
                        cur.libraryBooks + res.items.filter {
                            existing.add(it.marcRecNo.ifBlank { "${it.title}|${it.callNo}" })
                        }
                    } else {
                        res.items
                    }
                    cur.copy(
                        librarySearching = false,
                        libraryLoadingMore = false,
                        librarySearched = true,
                        librarySearchError = null,
                        libraryTotal = res.total,
                        libraryPage = res.page,
                        libraryBooks = mergedBooks,
                        libraryLocationFacets = if (append && res.locationFacets.isEmpty()) cur.libraryLocationFacets else res.locationFacets,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update {
                    it.copy(
                        librarySearching = false,
                        libraryLoadingMore = false,
                        librarySearched = true,
                        librarySearchError = e.message?.takeIf { m -> m.isNotBlank() } ?: "馆藏检索失败，请检查网络连接后重试",
                    )
                }
            }
        }
    }

    fun openBookHoldings(book: LibraryBookItem) {
        libraryHoldingsJob?.cancel()
        _state.update {
            it.copy(
                librarySelectedBook = book,
                libraryHoldingsLoading = true,
                libraryHoldingsError = null,
                libraryHoldings = emptyList(),
            )
        }
        libraryHoldingsJob = viewModelScope.launch {
            val s = container.settings.first()
            val password = runCatching { Crypto.decrypt(s.passwordEnc) }.getOrNull().orEmpty()
            if (s.account.isNotBlank()) hydrateSessionCookies(s.account, s.stduCookiesEnc)
            val preferredScope = _state.value.libraryCampusScope
            try {
                val holdings = withContext(Dispatchers.IO) {
                    container.libraryClient.fetchHoldings(
                        marcRecNo = book.marcRecNo,
                        account = s.account,
                        password = password,
                    )
                }
                val sorted = holdings.sortedWith(
                    compareByDescending<LibraryHoldingItem> { h ->
                        when (preferredScope) {
                            LibraryCampusScope.LONGSHAN -> h.isLongshan
                            LibraryCampusScope.BENBU -> !h.isLongshan
                            LibraryCampusScope.ALL -> false
                        }
                    }.thenByDescending { it.available }
                        .thenBy { it.location }
                )
                _state.update { cur ->
                    if (cur.librarySelectedBook?.marcRecNo != book.marcRecNo) cur
                    else cur.copy(
                        libraryHoldingsLoading = false,
                        libraryHoldingsError = null,
                        libraryHoldings = sorted,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { cur ->
                    if (cur.librarySelectedBook?.marcRecNo != book.marcRecNo) cur
                    else cur.copy(
                        libraryHoldingsLoading = false,
                        libraryHoldingsError = e.message?.takeIf { m -> m.isNotBlank() } ?: "馆藏明细加载失败，请重试",
                    )
                }
            }
        }
    }

    fun dismissBookHoldings() {
        libraryHoldingsJob?.cancel()
        _state.update {
            it.copy(
                librarySelectedBook = null,
                libraryHoldingsLoading = false,
                libraryHoldingsError = null,
                libraryHoldings = emptyList(),
            )
        }
    }

    /** 每次进入「随机吃什么转盘」或手动刷新时抓取一次最新商户；失败时回退上次缓存。 */
    fun refreshFoodWheel() {
        foodWheelJob?.cancel()
        foodWheelJob = viewModelScope.launch {
            val cached = withContext(Dispatchers.IO) { container.longshanFoodCache.load() }
            _state.update { cur ->
                val initialShops = cur.foodWheelAllShops.ifEmpty { cached?.shops.orEmpty() }
                val initialFetchedAt = if (cur.foodWheelFetchedAt > 0L) cur.foodWheelFetchedAt else cached?.fetchedAt ?: 0L
                cur.copy(
                    foodWheelLoading = true,
                    foodWheelError = null,
                    foodWheelAllShops = initialShops,
                    foodWheelFetchedAt = initialFetchedAt,
                    foodWheelFromCache = cur.foodWheelAllShops.isEmpty() && cached?.shops?.isNotEmpty() == true,
                )
            }
            try {
                val fresh = container.longshanFoodApi.fetchAllShops()
                val now = System.currentTimeMillis()
                withContext(Dispatchers.IO) {
                    container.longshanFoodCache.save(CachedLongshanFood(fetchedAt = now, shops = fresh))
                }
                _state.update {
                    it.copy(
                        foodWheelLoading = false,
                        foodWheelFromCache = false,
                        foodWheelFetchedAt = now,
                        foodWheelError = null,
                        foodWheelAllShops = fresh,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                val fallback = cached ?: withContext(Dispatchers.IO) { container.longshanFoodCache.load() }
                _state.update { cur ->
                    val fallbackShops = cur.foodWheelAllShops.ifEmpty { fallback?.shops.orEmpty() }
                    val fallbackAt = if (cur.foodWheelFetchedAt > 0L) cur.foodWheelFetchedAt else fallback?.fetchedAt ?: 0L
                    val hasFallback = fallbackShops.isNotEmpty()
                    val msg = if (hasFallback) {
                        "实时抓取失败，已使用上次缓存"
                    } else {
                        e.message?.takeIf { m -> m.isNotBlank() } ?: "商户数据获取失败，请检查网络后重试"
                    }
                    cur.copy(
                        foodWheelLoading = false,
                        foodWheelFromCache = hasFallback,
                        foodWheelFetchedAt = fallbackAt,
                        foodWheelError = msg,
                        foodWheelAllShops = fallbackShops,
                    )
                }
            }
        }
    }

    fun selectFoodWheelScope(scope: FoodWheelScope) {
        if (_state.value.foodWheelScope == scope) return
        _state.update { it.copy(foodWheelScope = scope) }
    }

    fun toggleFoodWheelExcluded(shopId: Int) {
        _state.update { cur ->
            val next = if (shopId in cur.foodWheelExcludedIds) {
                cur.foodWheelExcludedIds - shopId
            } else {
                cur.foodWheelExcludedIds + shopId
            }
            cur.copy(foodWheelExcludedIds = next)
        }
    }

    fun excludeFoodWheelShop(shopId: Int) {
        _state.update { cur ->
            cur.copy(foodWheelExcludedIds = cur.foodWheelExcludedIds + shopId)
        }
    }

    fun clearFoodWheelExclusions() {
        _state.update { it.copy(foodWheelExcludedIds = emptySet()) }
    }

    fun recordFoodWheelWin(shop: FoodShop) {
        _state.update { cur ->
            val updated = (listOf(shop) + cur.foodWheelHistory.filterNot { it.id == shop.id }).take(8)
            cur.copy(foodWheelHistory = updated)
        }
    }

    companion object {
        private const val LIBRARY_PAGE_SIZE = 20
        private const val EXAM_CACHE_TTL_MS = 15 * 60_000L
        private const val ROOM_PERIOD_CACHE_TTL_MS = 10 * 60_000L
        private const val ROOM_DAY_CACHE_MAX_KEYS = 12
        private const val ROOM_PROBE_CONCURRENCY = 3
    }
}
