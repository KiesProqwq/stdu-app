package top.kiespro.stdu.data.academic

import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import java.time.DateTimeException
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** 正方的考试时间是学校当地时间，保留原文以展示周次、场次等补充信息。 */
val EXAM_ZONE: ZoneId = ZoneId.of("Asia/Shanghai")

@Serializable
data class ExamItem(
    val courseName: String,
    val time: String = "",
    val location: String = "",
    val campus: String = "",
    val seat: String = "",
    val examName: String = "",
    val method: String = "",
    val note: String = "",
) {
    @Transient
    val slot: ExamSlot? = parseExamSlot(time)
}

enum class ExamStatus { UPCOMING, IN_PROGRESS, UNCONFIRMED, ENDED }

data class ExamSlot(val date: LocalDate, val start: LocalTime?, val end: LocalTime?) {
    fun statusAt(now: LocalDateTime): ExamStatus = when {
        date.isBefore(now.toLocalDate()) -> ExamStatus.ENDED
        date.isAfter(now.toLocalDate()) -> ExamStatus.UPCOMING
        start == null -> ExamStatus.UNCONFIRMED
        now.toLocalTime() < start -> ExamStatus.UPCOMING
        end == null -> ExamStatus.UNCONFIRMED
        now.toLocalTime() < end -> ExamStatus.IN_PROGRESS
        else -> ExamStatus.ENDED
    }
}

private val examDate = Regex("""(\d{4})[-年./](\d{1,2})[-月./](\d{1,2})""")
private val examTime = Regex("""(?<!\d)(\d{1,2})\s*[:：]\s*(\d{2})(?:[:：]\d{2})?(?!\d)""")

private fun parseExamSlot(text: String): ExamSlot? {
    val match = examDate.find(text) ?: return null
    val (year, month, day) = match.destructured
    val date = try {
        LocalDate.of(year.toInt(), month.toInt(), day.toInt())
    } catch (_: DateTimeException) {
        return null
    }
    val times = examTime.findAll(text, match.range.last + 1).take(2).map {
        val (hour, minute) = it.destructured
        runCatching { LocalTime.of(hour.toInt(), minute.toInt()) }.getOrNull()
    }.toList()
    val start = times.firstOrNull()
    val end = times.getOrNull(1)?.takeIf { start != null && it > start }
    return ExamSlot(date, start, end)
}

/** 最近的未结束场次排在前面，时间待定的记录不能算作已结束。 */
data class ExamOverview(val remaining: List<ExamItem>, val pending: List<ExamItem>, val ended: List<ExamItem>) {
    val total: Int get() = remaining.size + pending.size + ended.size
    val entryText: String get() = when {
        total == 0 -> "暂无安排"
        pending.isNotEmpty() -> "共 $total 场"
        remaining.isEmpty() -> "全部结束"
        else -> "剩 ${remaining.size} 场"
    }
}

fun summarizeExams(items: List<ExamItem>, now: LocalDateTime): ExamOverview {
    val sorted = items.sortedWith(compareBy({ it.slot?.date }, { it.slot?.start }))
    val (ended, rest) = sorted.partition { it.slot?.statusAt(now) == ExamStatus.ENDED }
    val (pending, remaining) = rest.partition { it.slot == null || it.slot.statusAt(now) == ExamStatus.UNCONFIRMED }
    return ExamOverview(remaining, pending, ended.asReversed())
}
