package top.kiespro.stdu.data.academic

import kotlinx.serialization.Serializable
import top.kiespro.stdu.data.model.CAMPUS_BENBU
import top.kiespro.stdu.data.model.CAMPUS_LONGSHAN
import top.kiespro.stdu.data.model.PeriodProfile
import top.kiespro.stdu.data.model.PeriodTime
import top.kiespro.stdu.data.model.benbuPeriodTimes
import top.kiespro.stdu.data.model.defaultPeriodProfileIdForCampus
import top.kiespro.stdu.data.model.defaultPeriodTimes
import top.kiespro.stdu.data.model.longshanPeriodTimes

/** 单门课程成绩条目（对应正方教务 cjcx_cxDgXscj 接口字段） */
@Serializable
data class GradeItem(
    val courseName: String,
    val courseCode: String = "",
    val courseNature: String = "",
    val credit: Double = 0.0,
    val scoreText: String,
    val numericScore: Double? = null,
    val gpa: Double? = null,
    val teacher: String = "",
    val examMethod: String = "",
    val examNature: String = "",
    val department: String = "",
    val xnm: Int = 0,
    val term: Int = 1,
    val termLabel: String = "",
    val submittedAt: String = "",
) {
    val passed: Boolean
        get() = when {
            numericScore != null -> numericScore >= 60.0
            gpa != null -> gpa > 0.0
            else -> scoreText !in FAILED_LABELS && scoreText.isNotBlank()
        }

    companion object {
        private val FAILED_LABELS = setOf("不及格", "不合格", "未通过", "缺考", "舞弊", "作弊", "取消资格")
    }
}

@Serializable
data class CachedGrades(
    val account: String = "",
    val fetchedAt: Long = 0L,
    val items: List<GradeItem> = emptyList(),
)

data class GradeSummary(
    val totalCount: Int,
    val passedCount: Int,
    val totalCredits: Double,
    val weightedGpa: Double?,
    val weightedAvgScore: Double?,
)

fun summarizeGrades(items: List<GradeItem>): GradeSummary {
    val passedItems = items.filter { it.passed }
    val earnedCredits = passedItems.sumOf { it.credit }

    val gpaItems = items.filter { it.credit > 0.0 && it.gpa != null }
    val gpaCredits = gpaItems.sumOf { it.credit }
    val weightedGpa = if (gpaCredits > 0.0) {
        gpaItems.sumOf { it.credit * (it.gpa ?: 0.0) } / gpaCredits
    } else null

    val scoreItems = items.filter { it.credit > 0.0 && it.numericScore != null }
    val scoreCredits = scoreItems.sumOf { it.credit }
    val weightedScore = if (scoreCredits > 0.0) {
        scoreItems.sumOf { it.credit * (it.numericScore ?: 0.0) } / scoreCredits
    } else null

    return GradeSummary(
        totalCount = items.size,
        passedCount = passedItems.size,
        totalCredits = earnedCredits,
        weightedGpa = weightedGpa,
        weightedAvgScore = weightedScore,
    )
}

data class BuildingOption(val id: String, val name: String)
data class RoomTypeOption(val id: String, val name: String)

data class CampusClassroomMeta(
    val campusId: String,
    val buildings: List<BuildingOption>,
    val maxPeriod: Int,
)

data class EmptyClassroomQuery(
    val campusId: String,
    val xnm: Int,
    val term: Int,
    val week: Int,
    val dayOfWeek: Int,
    val periods: Set<Int>,
    val buildingId: String = "",
    val roomTypeId: String = "",
)

data class EmptyClassroom(
    val id: String,
    val name: String,
    val building: String,
    val floor: String,
    val campus: String,
    val roomType: String,
    val seats: Int,
    val examSeats: Int,
    val department: String = "",
)

val STDU_ROOM_TYPES = listOf(
    RoomTypeOption("", "全部类型"),
    RoomTypeOption("01", "普通教室"),
    RoomTypeOption("06", "多媒体"),
    RoomTypeOption("04", "机房"),
    RoomTypeOption("03", "语音室"),
    RoomTypeOption("05", "专用"),
)

fun defaultBuildingsForCampus(campusId: String): List<BuildingOption> = when (campusId) {
    "2" -> listOf(
        BuildingOption("", "全部教学楼"),
        BuildingOption("36", "新教A"),
        BuildingOption("37", "新教B"),
        BuildingOption("38", "新教C"),
        BuildingOption("39", "新教D"),
        BuildingOption("45", "龙山讲堂"),
        BuildingOption("100", "工训"),
        BuildingOption("44", "食堂楼"),
        BuildingOption("0100", "体育"),
    )
    else -> listOf(
        BuildingOption("", "全部教学楼"),
        BuildingOption("31", "第一教学楼"),
        BuildingOption("7", "第二教学楼"),
        BuildingOption("21", "第三教学楼"),
        BuildingOption("23", "第四教学楼"),
        BuildingOption("28", "五教"),
        BuildingOption("6", "春晖楼"),
        BuildingOption("13", "基础楼"),
        BuildingOption("27", "土木"),
        BuildingOption("12", "机械"),
        BuildingOption("9", "工"),
        BuildingOption("15", "阶"),
        BuildingOption("16", "九实"),
        BuildingOption("46", "科技楼"),
        BuildingOption("41", "第1实验楼"),
        BuildingOption("42", "第2实验楼"),
        BuildingOption("43", "第3实验楼"),
        BuildingOption("10", "工程训练中心"),
        BuildingOption("11", "融创中心"),
        BuildingOption("26", "图书馆"),
    )
}

fun defaultMaxPeriodForCampus(campusId: String): Int = if (campusId == "2") 11 else 13

/** 正方教务周次位掩码：第 n 周对应 2^(n-1) */
fun weekBitmask(week: Int): Long = 1L shl (week.coerceIn(1, 30) - 1)

/** 正方教务节次位掩码：勾选的节次集合对应 sum(2^(p-1)) */
fun periodsBitmask(periods: Collection<Int>): Long =
    periods.fold(0L) { acc, p -> if (p in 1..20) acc or (1L shl (p - 1)) else acc }

/**
 * 单间空教室从当前查询起始节次开始的连续空闲时段信息。
 *
 * @property startPeriod 连续空闲起始节次（所选节次的最小节）
 * @property endPeriod 连续空闲结束节次（含）
 * @property periodCount 连续空闲节数（endPeriod - startPeriod + 1）
 * @property endTimeText 结束节次对应的下课时间，如 "17:25"（作息表缺失时为空）
 * @property nextBusyPeriod 紧随其后的首节有课节次；空至当日最后一节或边界未知时为 null
 * @property nextBusyStartText 紧随其后有课节次的上课时间，如 "19:00"
 * @property untilDayEnd 是否一路连续空至当日最后一节（endPeriod == maxPeriod）
 * @property exact 是否已确认精确边界（false 表示后一节探测失败，仅代表“至少空至 endPeriod”）
 * @property freePeriodsInRest 从 startPeriod 到 maxPeriod 中已知空闲的节次集合
 * @property unknownPeriodsInRest 从 startPeriod 到 maxPeriod 中未探测/失败的节次集合
 */
data class RoomFreeSpan(
    val startPeriod: Int,
    val endPeriod: Int,
    val periodCount: Int,
    val endTimeText: String,
    val nextBusyPeriod: Int? = null,
    val nextBusyStartText: String = "",
    val untilDayEnd: Boolean = false,
    val exact: Boolean = true,
    val freePeriodsInRest: Set<Int> = emptySet(),
    val unknownPeriodsInRest: Set<Int> = emptySet(),
) {
    /** 网格卡片主标注，如 "空至 17:25" / "至少至 17:25" / "空至第8节" */
    fun compactUntilLabel(): String = when {
        endTimeText.isNotBlank() -> if (exact) "空至 $endTimeText" else "至少至 $endTimeText"
        else -> if (exact) "空至第${endPeriod}节" else "至少至第${endPeriod}节"
    }

    /** 网格卡片节数文本，如 "共6节" / "≥6节" */
    fun compactCountLabel(): String = if (exact) "共${periodCount}节" else "≥${periodCount}节"

    /** 详情页主标题，如 "连续空至 17:25（共 6 节）" */
    fun fullSummaryLabel(): String {
        val prefix = if (exact) "连续空至" else "至少连续空至"
        val until = if (endTimeText.isNotBlank()) " $endTimeText" else "第${endPeriod}节"
        val count = if (exact) "共 $periodCount 节" else "至少 $periodCount 节"
        return "$prefix$until（$count）"
    }

    /** 详情页补充说明，如 "第 3-8 节 · 第 9 节 19:00 起有课" */
    fun detailSubtitle(): String {
        val range = if (startPeriod == endPeriod) "第 ${startPeriod} 节" else "第 ${startPeriod}-${endPeriod} 节"
        val suffix = when {
            !exact -> "后续部分节次未获取"
            untilDayEnd -> "今日后续无课"
            nextBusyPeriod != null && nextBusyStartText.isNotBlank() -> "第 ${nextBusyPeriod} 节 ${nextBusyStartText} 起有课"
            nextBusyPeriod != null -> "第 ${nextBusyPeriod} 节起有课"
            else -> ""
        }
        return if (suffix.isNotBlank()) "$range · $suffix" else range
    }
}

/** 计算从所选最小节次到当日末节之间，尚需单独探测空闲教室的节次列表。 */
fun periodsToProbeForContinuity(selectedPeriods: Set<Int>, maxPeriod: Int): List<Int> {
    val start = selectedPeriods.minOrNull() ?: return emptyList()
    if (start > maxPeriod) return emptyList()
    return (start..maxPeriod).filter { it !in selectedPeriods }
}

/** 解析指定校区空教室对应的作息时间表：优先使用该校区绑定方案（含用户自定义编辑），避免跨校区查看时节次时间错位。 */
fun resolveEmptyRoomPeriodTimes(
    campusId: String,
    profiles: List<PeriodProfile>,
    maxPeriod: Int = defaultMaxPeriodForCampus(campusId),
): List<PeriodTime> {
    val boundId = defaultPeriodProfileIdForCampus(campusId)
    val bound = boundId?.let { id -> profiles.firstOrNull { it.id == id } }
    if (bound != null && bound.periods.size >= maxPeriod) {
        return bound.periods
    }
    return when (campusId) {
        CAMPUS_LONGSHAN -> longshanPeriodTimes()
        CAMPUS_BENBU -> benbuPeriodTimes()
        else -> defaultPeriodTimes()
    }
}

/**
 * 结合当前已确认空闲的 [selectedPeriods] 与各单节探测结果 [probedFreeRoomIds]，
 * 为 [rooms] 中每间教室计算从所选最小节次开始的连续空闲时段。
 *
 * 未出现在 [probedFreeRoomIds] 键集合中的后续节次视为未知（而非误判为有课），
 * 仅在紧邻下一节明确探测为空/非空时才标记 exact = true。
 */
fun computeContinuousFreeSpans(
    rooms: List<EmptyClassroom>,
    selectedPeriods: Set<Int>,
    maxPeriod: Int,
    probedFreeRoomIds: Map<Int, Set<String>>,
    periodTimes: List<PeriodTime>,
): Map<String, RoomFreeSpan> {
    if (rooms.isEmpty() || selectedPeriods.isEmpty()) return emptyMap()
    val start = selectedPeriods.minOrNull() ?: return emptyMap()
    val effectiveMax = maxOf(maxPeriod, selectedPeriods.maxOrNull() ?: start)
    val timeByPeriod = periodTimes.associateBy { it.period }
    val out = LinkedHashMap<String, RoomFreeSpan>(rooms.size)

    for (room in rooms) {
        val freeRest = linkedSetOf<Int>()
        val unknownRest = linkedSetOf<Int>()
        for (p in start..effectiveMax) {
            when {
                p in selectedPeriods -> freeRest.add(p)
                p !in probedFreeRoomIds -> unknownRest.add(p)
                room.id in probedFreeRoomIds.getValue(p) -> freeRest.add(p)
            }
        }

        var end = start
        while (end + 1 <= effectiveMax && (end + 1) in freeRest) {
            end++
        }
        val next = end + 1
        val untilDayEnd = end >= effectiveMax
        val exact = untilDayEnd || next !in unknownRest
        val nextBusy = if (!untilDayEnd && exact) next else null

        out[room.id] = RoomFreeSpan(
            startPeriod = start,
            endPeriod = end,
            periodCount = end - start + 1,
            endTimeText = timeByPeriod[end]?.endText().orEmpty(),
            nextBusyPeriod = nextBusy,
            nextBusyStartText = nextBusy?.let { timeByPeriod[it]?.startText() }.orEmpty(),
            untilDayEnd = untilDayEnd,
            exact = exact,
            freePeriodsInRest = freeRest,
            unknownPeriodsInRest = unknownRest,
        )
    }
    return out
}
