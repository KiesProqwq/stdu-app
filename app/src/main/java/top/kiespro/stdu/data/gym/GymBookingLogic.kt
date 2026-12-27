package top.kiespro.stdu.data.gym

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class GymTimePeriod(val label: String) {
    MORNING("上午"),
    AFTERNOON("下午"),
    EVENING("晚上"),
}

data class GymDateOption(
    val date: LocalDate,
    val isoDate: String,
    val title: String,
    val shortDateLabel: String,
    val weekdayLabel: String,
    val bookable: Boolean,
    val openTime: String,
)

/** 单块场地在所选连续时段内的聚合状态。 */
enum class GymVenueWindowState {
    AVAILABLE,
    BOOKED,
    LOCKED,
    PRIORITY_STAFF,
    PRIORITY_STUDENT,
    MINE,
    UNAVAILABLE,
}

data class GymVenueEvaluation(
    val venue: GymVenue,
    val state: GymVenueWindowState,
    val reason: String,
) {
    val isAvailable: Boolean get() = state == GymVenueWindowState.AVAILABLE
}

data class GymStartTimeOption(
    val startTime: String,
    val endTime: String,
    val slotTimes: List<String>,
    val period: GymTimePeriod,
    val availableCount: Int,
    val venueEvaluations: List<GymVenueEvaluation>,
    val expired: Boolean,
    val conflictWithMyReservation: GymReservation? = null,
) {
    val selectable: Boolean get() = !expired && availableCount > 0
}

/** 体育馆核心纯业务逻辑：日期窗口、连续时段交集、优先场判定、平面图排位与同行人精确反推。 */
object GymBookingLogic {

    private val ISO_DATE_FMT: DateTimeFormatter = DateTimeFormatter.ISO_LOCAL_DATE

    /** 羽毛球室实测排位（从每排左侧读起）：上排 6–10，下排 1–5。 */
    val BADMINTON_ROWS: List<List<Int>> = listOf(
        listOf(6, 7, 8, 9, 10),
        listOf(1, 2, 3, 4, 5),
    )

    /** 乒乓球室实测排位（共 22 台，从每排左侧读起）。 */
    val TABLE_TENNIS_ROWS: List<List<Int>> = listOf(
        listOf(3, 4, 5, 6),
        listOf(2, 12, 11, 10, 9, 8, 7),
        listOf(1, 13, 14, 15, 16, 17, 18),
        listOf(22, 21, 20, 19),
    )

    fun layoutRowsFor(sport: GymSportType): List<List<Int>> = when (sport) {
        GymSportType.BADMINTON -> BADMINTON_ROWS
        GymSportType.TABLE_TENNIS -> TABLE_TENNIS_ROWS
    }

    /** 从场地名称解析编号（如「羽毛球8号场」→ 8、「乒乓球21号台」→ 21），避免依赖跳号的 venue_id。 */
    fun parseVenueNumber(name: String): Int? =
        Regex("""(\d+)""").find(name)?.groupValues?.getOrNull(1)?.toIntOrNull()

    /** 返回场地在场馆内的易读排位描述（用于列表视图和我的预约位置提示）。 */
    fun describePosition(sport: GymSportType, number: Int?): String {
        if (number == null) return ""
        val rows = layoutRowsFor(sport)
        rows.forEachIndexed { rowIdx, row ->
            val colIdx = row.indexOf(number)
            if (colIdx >= 0) {
                val rowName = when (sport) {
                    GymSportType.BADMINTON -> if (rowIdx == 0) "上排" else "下排"
                    GymSportType.TABLE_TENNIS -> when (rowIdx) {
                        0 -> "第一排"
                        1 -> "第二排"
                        2 -> "第三排"
                        else -> "第四排"
                    }
                }
                val posName = when {
                    row.size >= 5 && colIdx == row.size / 2 -> "正中间"
                    colIdx == 0 -> "最左侧"
                    colIdx == row.lastIndex -> "最右侧"
                    colIdx < row.size / 2 -> "左起第 ${colIdx + 1} ${if (sport == GymSportType.BADMINTON) "块" else "台"}"
                    else -> "右起第 ${row.size - colIdx} ${if (sport == GymSportType.BADMINTON) "块" else "台"}"
                }
                return "$rowName · $posName"
            }
        }
        return ""
    }

    fun buildDateOptions(
        rules: GymOpeningRules,
        today: LocalDate = LocalDate.now(),
    ): List<GymDateOption> {
        val count = rules.bookingDays.coerceIn(1, 7)
        val bookableSet = rules.bookableDates.toSet()
        val titles = listOf("今天", "明天", "后天", "大后天")
        return (0 until count).map { offset ->
            val d = today.plusDays(offset.toLong())
            val iso = d.format(ISO_DATE_FMT)
            val bookable = bookableSet.isEmpty() || iso in bookableSet
            GymDateOption(
                date = d,
                isoDate = iso,
                title = titles.getOrElse(offset) { "${offset}天后" },
                shortDateLabel = "${d.monthValue} 月 ${d.dayOfMonth} 日",
                weekdayLabel = weekdayZh(d.dayOfWeek),
                bookable = bookable,
                openTime = rules.openTime.ifBlank { "07:00" },
            )
        }
    }

    fun weekdayZh(dayOfWeek: DayOfWeek): String = when (dayOfWeek) {
        DayOfWeek.MONDAY -> "周一"
        DayOfWeek.TUESDAY -> "周二"
        DayOfWeek.WEDNESDAY -> "周三"
        DayOfWeek.THURSDAY -> "周四"
        DayOfWeek.FRIDAY -> "周五"
        DayOfWeek.SATURDAY -> "周六"
        DayOfWeek.SUNDAY -> "周日"
    }

    fun parseMinutes(hhmm: String): Int? {
        val parts = hhmm.trim().split(":")
        if (parts.size < 2) return null
        val h = parts[0].toIntOrNull() ?: return null
        val m = parts[1].toIntOrNull() ?: return null
        if (h !in 0..24 || m !in 0..59) return null
        return h * 60 + m
    }

    fun formatMinutes(totalMinutes: Int): String {
        val h = (totalMinutes / 60).coerceAtLeast(0)
        val m = (totalMinutes % 60).coerceAtLeast(0)
        return String.format(Locale.US, "%02d:%02d", h, m)
    }

    fun addMinutes(hhmm: String, deltaMinutes: Int): String {
        val base = parseMinutes(hhmm) ?: return hhmm
        return formatMinutes(base + deltaMinutes)
    }

    fun periodOf(hhmm: String): GymTimePeriod {
        val mins = parseMinutes(hhmm) ?: 0
        return when {
            mins < 12 * 60 -> GymTimePeriod.MORNING
            mins < 18 * 60 -> GymTimePeriod.AFTERNOON
            else -> GymTimePeriod.EVENING
        }
    }

    fun formatDurationLabel(durationSlots: Int): String = when (durationSlots) {
        1 -> "30 分钟"
        2 -> "1 小时"
        3 -> "1.5 小时"
        4 -> "2 小时"
        else -> {
            val hours = durationSlots * 0.5
            if (hours % 1.0 == 0.0) "${hours.toInt()} 小时" else "$hours 小时"
        }
    }

    fun buildSlotTimes(startTime: String, durationSlots: Int): List<String> {
        val count = durationSlots.coerceAtLeast(1)
        return (0 until count).map { idx -> addMinutes(startTime, idx * 30) }
    }

    /** 判定时段重叠：一段结束与另一段开始恰好衔接时按不重叠处理。 */
    fun findConflictingReservation(
        date: String,
        startTime: String,
        endTime: String,
        myReservations: List<GymReservation>,
    ): GymReservation? {
        val reqStart = parseMinutes(startTime) ?: return null
        val reqEnd = parseMinutes(endTime) ?: return null
        return myReservations.firstOrNull { r ->
            if (r.status != "booked" || r.date != date) return@firstOrNull false
            val rStart = parseMinutes(r.startTime) ?: return@firstOrNull false
            val rEnd = parseMinutes(r.endTime) ?: return@firstOrNull false
            reqStart < rEnd && rStart < reqEnd
        }
    }

    /**
     * 逐个半小时核对每块场地的开放、占用、锁定与优先场权限，按同一场地求连续交集。
     * 绝不根据总量推算可用场号；若某场地缺失任意一段数据，视为不可约。
     */
    fun computeStartTimeOptions(
        availability: GymAvailability,
        durationSlots: Int,
        userIdentity: Int,
        today: LocalDate = LocalDate.now(),
        nowTime: LocalTime = LocalTime.now(),
        myReservations: List<GymReservation> = emptyList(),
    ): List<GymStartTimeOption> {
        val step = durationSlots.coerceAtLeast(1)
        val allSlots = availability.slots
        if (allSlots.size < step) return emptyList()

        val todayIso = today.format(ISO_DATE_FMT)
        val isToday = availability.date == todayIso
        val isFutureDate = availability.date > todayIso
        val nowMinutes = nowTime.hour * 60 + nowTime.minute

        val result = ArrayList<GymStartTimeOption>(allSlots.size)
        for (startIdx in 0..(allSlots.size - step)) {
            val windowTimes = allSlots.subList(startIdx, startIdx + step)
            // 校验半小时序列严格连续，避免服务端跳段时误算连续可约
            var contiguous = true
            for (k in 1 until windowTimes.size) {
                val prev = parseMinutes(windowTimes[k - 1])
                val cur = parseMinutes(windowTimes[k])
                if (prev == null || cur == null || cur - prev != 30) {
                    contiguous = false
                    break
                }
            }
            if (!contiguous) continue

            val startTime = windowTimes.first()
            val endTime = addMinutes(windowTimes.last(), 30)
            val startMin = parseMinutes(startTime) ?: continue
            val expired = isToday && startMin <= nowMinutes

            val evaluations = availability.venues.map { venue ->
                evaluateVenueForWindow(
                    venue = venue,
                    windowTimes = windowTimes,
                    isFutureDate = isFutureDate,
                    userIdentity = userIdentity,
                    expired = expired,
                )
            }
            val availableCount = if (expired) 0 else evaluations.count { it.isAvailable }
            val conflict = findConflictingReservation(availability.date, startTime, endTime, myReservations)

            result += GymStartTimeOption(
                startTime = startTime,
                endTime = endTime,
                slotTimes = windowTimes.toList(),
                period = periodOf(startTime),
                availableCount = availableCount,
                venueEvaluations = evaluations,
                expired = expired,
                conflictWithMyReservation = conflict,
            )
        }
        return result
    }

    private fun evaluateVenueForWindow(
        venue: GymVenue,
        windowTimes: List<String>,
        isFutureDate: Boolean,
        userIdentity: Int,
        expired: Boolean,
    ): GymVenueEvaluation {
        if (expired) {
            return GymVenueEvaluation(venue, GymVenueWindowState.UNAVAILABLE, "该时段已开始")
        }
        val slotByTime = venue.slots.associateBy { it.time }
        val windowSlots = windowTimes.map { t -> slotByTime[t] }
        if (windowSlots.any { it == null }) {
            return GymVenueEvaluation(venue, GymVenueWindowState.UNAVAILABLE, "连续余位待确认")
        }
        val nonNullSlots = windowSlots.filterNotNull()

        // 任一段已被本人预约
        if (nonNullSlots.any { it.status == GymSlotStatus.MINE }) {
            return GymVenueEvaluation(venue, GymVenueWindowState.MINE, "本人该时段已约")
        }
        // 优先场校验：次日及以后教优仅教职工、学优仅学生；后端直接返回 priority 时也按优先场受限展示
        val staffRestricted = isFutureDate && venue.isPriority == 1 && userIdentity != 2
        val studentRestricted = isFutureDate && venue.isPriority == 2 && userIdentity != 1
        val anyBackendPriority = nonNullSlots.any { it.status == GymSlotStatus.PRIORITY }
        if (staffRestricted || (anyBackendPriority && venue.isPriority == 1)) {
            return GymVenueEvaluation(venue, GymVenueWindowState.PRIORITY_STAFF, "次日及以后仅限教职工预约")
        }
        if (studentRestricted || (anyBackendPriority && venue.isPriority == 2)) {
            return GymVenueEvaluation(venue, GymVenueWindowState.PRIORITY_STUDENT, "次日及以后仅限学生预约")
        }
        // 全部时段均为 FREE 才算连续可用
        if (nonNullSlots.all { it.status == GymSlotStatus.FREE }) {
            return GymVenueEvaluation(venue, GymVenueWindowState.AVAILABLE, "可全程使用")
        }
        // 细分不可用原因，确保已约 / 锁定 / 共享分开说明
        return when {
            nonNullSlots.any { it.status == GymSlotStatus.LOCKED } ->
                GymVenueEvaluation(venue, GymVenueWindowState.LOCKED, "时段已锁定")
            nonNullSlots.any { it.status == GymSlotStatus.BOOKED } ->
                GymVenueEvaluation(venue, GymVenueWindowState.BOOKED, "时段已被预约")
            nonNullSlots.any { it.status == GymSlotStatus.SHARED } ->
                GymVenueEvaluation(venue, GymVenueWindowState.UNAVAILABLE, "共享场地占用")
            nonNullSlots.any { it.status == GymSlotStatus.OUTSIDE } ->
                GymVenueEvaluation(venue, GymVenueWindowState.UNAVAILABLE, "非开放时段")
            else ->
                GymVenueEvaluation(venue, GymVenueWindowState.UNAVAILABLE, "当前不可约")
        }
    }

    /**
     * 随行人员精确匹配反推：
     * - 输入学号 → 精确匹配 `username`，自动带出姓名；
     * - 输入姓名 → 精确匹配完整 `name`，若唯一命中则自动带出学号；若重名则提示改输完整学号，绝不展开候选预览列表。
     */
    fun resolveExactCompanion(
        rawInput: String,
        candidates: List<GymCompanion>,
        selected: List<GymCompanion>,
        limit: Int,
        selfUsername: String = "",
    ): GymCompanionLookupResult {
        val query = rawInput.trim()
        if (query.isEmpty()) {
            return GymCompanionLookupResult.NotFound("请输入完整学号或姓名")
        }
        if (limit <= 0) {
            return GymCompanionLookupResult.Unavailable("当前场地不支持添加随行人员")
        }
        if (selected.size >= limit) {
            return GymCompanionLookupResult.Unavailable("最多可带 $limit 名随行人员")
        }

        // 1) 优先按学号精确匹配
        val byUsername = candidates.filter { it.username.equals(query, ignoreCase = true) }
        val matched = when {
            byUsername.size == 1 -> byUsername.first()
            else -> {
                // 2) 再按完整姓名精确匹配（禁止子串模糊匹配）
                val byName = candidates.filter { it.name.trim() == query }
                when {
                    byName.isEmpty() -> {
                        val isLikelyId = query.all { it.isDigit() }
                        val hint = if (isLikelyId) {
                            "未找到学号「$query」对应的本校用户"
                        } else {
                            "未找到姓名为「$query」的本校用户，请检查拼写或改用学号"
                        }
                        return GymCompanionLookupResult.NotFound(hint)
                    }
                    byName.size > 1 -> {
                        return GymCompanionLookupResult.AmbiguousName("存在多位名为「$query」的用户，请输入完整学号添加")
                    }
                    else -> byName.first()
                }
            }
        }

        if (selfUsername.isNotBlank() && matched.username.equals(selfUsername.trim(), ignoreCase = true)) {
            return GymCompanionLookupResult.Unavailable("无需将本人添加为随行人员")
        }
        if (selected.any { it.id == matched.id || it.username.equals(matched.username, ignoreCase = true) }) {
            return GymCompanionLookupResult.Unavailable("已在随行人员列表中")
        }
        if (matched.conflict) {
            val venueSuffix = matched.conflictVenue.takeIf { it.isNotBlank() }?.let { "（$it）" }.orEmpty()
            return GymCompanionLookupResult.Unavailable("该用户在此时间段已有预约$venueSuffix")
        }
        if (matched.banned) {
            return GymCompanionLookupResult.Unavailable("该用户处于禁约期，不可作为随行人员")
        }
        if (matched.quotaFull) {
            return GymCompanionLookupResult.Unavailable("该用户 7 天内预约次数已达上限，不可作为随行人员")
        }
        return GymCompanionLookupResult.Matched(matched)
    }

    /** 汇总平面图底部的优先场提示文案（仅展示次日及以后实际存在的优先场）。 */
    fun priorityFootnote(
        venues: List<GymVenue>,
        dateOption: GymDateOption?,
        sport: GymSportType,
        today: LocalDate = LocalDate.now(),
    ): String? {
        if (dateOption == null || !dateOption.date.isAfter(today)) return null
        val staffNums = venues.filter { it.isPriority == 1 }.mapNotNull { it.number }.sorted()
        val studentNums = venues.filter { it.isPriority == 2 }.mapNotNull { it.number }.sorted()
        val parts = mutableListOf<String>()
        if (staffNums.isNotEmpty()) {
            parts += "${staffNums.joinToString("、")}${sport.unitSuffix}${dateOption.title}仅限教职工预约"
        }
        if (studentNums.isNotEmpty()) {
            parts += "${studentNums.joinToString("、")}${sport.unitSuffix}${dateOption.title}仅限学生预约"
        }
        return parts.takeIf { it.isNotEmpty() }?.joinToString("；")?.plus("。")
    }
}
