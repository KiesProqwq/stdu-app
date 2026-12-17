package top.kiespro.stdu.data.model

import kotlinx.serialization.Serializable

/**
 * 一门课程在课表中的一个“格子”：第 dayOfWeek 天的第 startPeriod..endPeriod 节，
 * 在 weeks 中的每一周上课。字段名与 new-school-sdk 解析结果保持一致。
 */
@Serializable
data class CourseBlock(
    val name: String,
    val place: String,
    val teacher: String,
    val campus: String,
    val dayOfWeek: Int,
    val startPeriod: Int,
    val endPeriod: Int,
    val weeks: List<Int>,
    val weeksText: String,
    val className: String = "",
    val isCustom: Boolean = false,
) {
    fun coversWeek(week: Int): Boolean = week in weeks

    /** 本地管理（隐藏/恢复）用的稳定标识：同一门课的同一格子 */
    val stableKey: String
        get() = buildString(name.length + teacher.length + className.length + 24) {
            append(name).append('|').append(dayOfWeek).append('|')
            append(startPeriod).append('|').append(endPeriod).append('|')
            append(teacher).append('|').append(className)
            if (isCustom) append("|custom")
        }
}

@Serializable
data class StudentInfo(
    val name: String = "",
    val studentId: String = "",
    val className: String = "",
    val department: String = "",
    val major: String = "",
    val grade: String = "",
    val birthday: String = "",
)

/**
 * 统计页「空闲时间块分析」：用户手动添加的事务占用（每周重复）。
 * startMin / endMin 为当日 0 点起的分钟数，[startMin, endMin) 视为被占用。
 */
@Serializable
data class BusyBlock(
    val id: Long,
    val title: String,
    val dayOfWeek: Int,   // 1=周一 .. 7=周日
    val startMin: Int,
    val endMin: Int,
)

@Serializable
data class CachedSchedule(
    val xnm: Int = 0,
    val term: Int = 1,
    val fetchedAt: Long = 0L,
    val student: StudentInfo = StudentInfo(),
    val courses: List<CourseBlock> = emptyList(),
) {
    fun isEmpty() = courses.isEmpty()
}

/** 单节课的作息时间（24 小时制） */
@Serializable
data class PeriodTime(
    val period: Int,
    val startHour: Int,
    val startMinute: Int,
    val endHour: Int,
    val endMinute: Int,
) {
    fun startText(): String = "%02d:%02d".format(startHour, startMinute)
    fun endText(): String = "%02d:%02d".format(endHour, endMinute)
}

/** 用户手动添加的课程（本地，独立于教务同步数据，合并进课表显示） */
@Serializable
data class CustomCourse(
    val name: String,
    val place: String = "",
    val teacher: String = "",
    val dayOfWeek: Int,
    val startPeriod: Int,
    val endPeriod: Int,
    val startWeek: Int,
    val endWeek: Int,
    val oddOnly: Boolean = false,
    val evenOnly: Boolean = false,
) {
    fun toCourseBlock(): CourseBlock {
        val weeks = (startWeek..endWeek).filter {
            if (oddOnly) it % 2 == 1 else if (evenOnly) it % 2 == 0 else true
        }
        return CourseBlock(
            name = name, place = place, teacher = teacher, campus = "",
            dayOfWeek = dayOfWeek, startPeriod = startPeriod, endPeriod = endPeriod,
            weeks = weeks, weeksText = "", isCustom = true,
        )
    }
}

/**
 * 课程笔记：一门课下用户自己记的东西。
 *
 * 三种类型（作业 / 笔记 / 考点）用同一张表，只是 kind 不同——
 * 用户心里「这门课要交什么、老师讲了什么、考什么」本来就是同一处翻。
 */
@Serializable
data class CourseNote(
    val id: String,
    /** 归属课程名，与 CourseBlock.name 对齐 */
    val course: String,
    val kind: NoteKind = NoteKind.NOTE,
    val content: String = "",
    /** 图片的本地绝对路径（复制到 files/notes 后再存，原图被删也不影响） */
    val images: List<String> = emptyList(),
    /** 可选提醒时间；null 表示不提醒 */
    val remindAt: Long? = null,
    val remindText: String = "",
    val done: Boolean = false,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
)

@Serializable
enum class NoteKind(val label: String) {
    HOMEWORK("作业"),
    NOTE("笔记"),
    POINT("考点"),
}

/** 校本部教学各节次时间安排（共 13 节：上午 1–5、下午 6–10、晚上 11–13） */
fun benbuPeriodTimes(): List<PeriodTime> = listOf(
    PeriodTime(1, 8, 0, 8, 45),
    PeriodTime(2, 8, 50, 9, 35),
    PeriodTime(3, 9, 50, 10, 35),
    PeriodTime(4, 10, 40, 11, 25),
    PeriodTime(5, 11, 30, 12, 15),
    PeriodTime(6, 14, 0, 14, 45),
    PeriodTime(7, 14, 50, 15, 35),
    PeriodTime(8, 15, 50, 16, 35),
    PeriodTime(9, 16, 40, 17, 25),
    PeriodTime(10, 17, 30, 18, 15),
    PeriodTime(11, 19, 0, 19, 45),
    PeriodTime(12, 19, 50, 20, 35),
    PeriodTime(13, 20, 40, 21, 25),
)

/** 龙山校区教学各节次时间安排（共 11 节：上午 1–4、下午 5–8、晚上 9–11） */
fun longshanPeriodTimes(): List<PeriodTime> = listOf(
    PeriodTime(1, 8, 10, 8, 55),
    PeriodTime(2, 9, 0, 9, 45),
    PeriodTime(3, 10, 0, 10, 45),
    PeriodTime(4, 10, 50, 11, 35),
    PeriodTime(5, 14, 0, 14, 45),
    PeriodTime(6, 14, 50, 15, 35),
    PeriodTime(7, 15, 50, 16, 35),
    PeriodTime(8, 16, 40, 17, 25),
    PeriodTime(9, 19, 0, 19, 45),
    PeriodTime(10, 19, 50, 20, 35),
    PeriodTime(11, 20, 40, 21, 25),
)

/** 默认作息时间表（校本部 13 节） */
fun defaultPeriodTimes(): List<PeriodTime> = benbuPeriodTimes()

const val PROFILE_STANDARD_800 = "standard_800"
const val PROFILE_SHIFT_810 = "shift_810"

/** 一套完整的校区/学院作息方案（支持预设切换与逐节自定义） */
@Serializable
data class PeriodProfile(
    val id: String,
    val name: String,
    val periods: List<PeriodTime>,
    val builtin: Boolean = false,
) {
    fun firstStartText(): String = periods.minByOrNull { it.period }?.startText() ?: "08:00"
}

fun shiftPeriods(
    base: List<PeriodTime>,
    periodRange: IntRange = 1..4,
    deltaMinutes: Int = 10,
): List<PeriodTime> = base.map { p ->
    if (p.period !in periodRange) p
    else {
        val s = (p.startHour * 60 + p.startMinute + deltaMinutes).coerceIn(0, 23 * 60 + 59)
        val e = (p.endHour * 60 + p.endMinute + deltaMinutes).coerceIn(0, 23 * 60 + 59)
        p.copy(startHour = s / 60, startMinute = s % 60, endHour = e / 60, endMinute = e % 60)
    }
}

/** 石家庄铁道大学预设作息方案 */
fun builtinPeriodProfiles(): List<PeriodProfile> = listOf(
    PeriodProfile(
        id = PROFILE_STANDARD_800,
        name = "校本部作息（08:00）",
        periods = benbuPeriodTimes(),
        builtin = true,
    ),
    PeriodProfile(
        id = PROFILE_SHIFT_810,
        name = "龙山校区作息（08:10）",
        periods = longshanPeriodTimes(),
        builtin = true,
    ),
)
