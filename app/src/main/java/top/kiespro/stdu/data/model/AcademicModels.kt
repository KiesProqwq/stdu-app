package top.kiespro.stdu.data.model

import kotlinx.serialization.Serializable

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

const val CAMPUS_LONGSHAN = "2"
const val CAMPUS_BENBU = "1"

data class CampusOption(val id: String, val name: String, val shortName: String = name)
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

val STDU_CAMPUSES = listOf(
    CampusOption(CAMPUS_LONGSHAN, "龙山校区", "龙山校区"),
    CampusOption(CAMPUS_BENBU, "石家庄铁道大学本部校区", "本部校区"),
)

fun campusById(id: String): CampusOption =
    STDU_CAMPUSES.firstOrNull { it.id == id } ?: STDU_CAMPUSES.first()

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

fun defaultMaxPeriodForCampus(campusId: String): Int = if (campusId == "2") 11 else 12

/** 正方教务周次位掩码：第 n 周对应 2^(n-1) */
fun weekBitmask(week: Int): Long = 1L shl (week.coerceIn(1, 30) - 1)

/** 正方教务节次位掩码：勾选的节次集合对应 sum(2^(p-1)) */
fun periodsBitmask(periods: Collection<Int>): Long =
    periods.fold(0L) { acc, p -> if (p in 1..20) acc or (1L shl (p - 1)) else acc }
