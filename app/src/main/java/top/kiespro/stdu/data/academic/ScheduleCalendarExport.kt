package top.kiespro.stdu.data.academic

import android.Manifest
import android.content.ClipData
import android.content.ContentProviderOperation
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.CalendarContract
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import top.kiespro.stdu.data.model.CourseBlock
import top.kiespro.stdu.data.model.PeriodTime
import java.io.File
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** 日历导出与系统日历同步的周次范围 */
enum class CalendarExportScope(val label: String) {
    FULL_TERM("整学期"),
    FROM_CURRENT_WEEK("本周及以后"),
    CURRENT_WEEK("仅本周"),
}

/** 展开到具体日期的单次上课日程，供 .ics 与系统日历共用 */
data class CalendarSession(
    val uid: String,
    val customUri: String,
    val courseName: String,
    val location: String,
    val teacher: String,
    val campus: String,
    val week: Int,
    val dayOfWeek: Int,
    val startPeriod: Int,
    val endPeriod: Int,
    val startDateTime: LocalDateTime,
    val endDateTime: LocalDateTime,
    val description: String,
)

/** 纯 Kotlin 课表日程构建与 RFC 5545 .ics 生成器（不依赖 Android Framework，可直接 JVM 单测） */
object ScheduleCalendarBuilder {

    val ZONE_SHANGHAI: ZoneId = ZoneId.of("Asia/Shanghai")
    private const val ZONE_ID_STR = "Asia/Shanghai"
    private const val ICS_CRLF = "\r\n"
    private const val ICS_MAX_OCTETS = 75
    private val ICS_LOCAL_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")
    private val ICS_UTC_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'")
    private val TIME_HM_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

    /** 将离散周次压缩成紧凑中文区间，如 [1,2,3,5,7] → "1-3、5、7周" */
    fun formatWeeksCompact(weeks: List<Int>): String {
        val sorted = weeks.distinct().sorted()
        if (sorted.isEmpty()) return ""
        val parts = mutableListOf<String>()
        var start = sorted.first()
        var prev = start
        for (i in 1 until sorted.size) {
            val cur = sorted[i]
            if (cur == prev + 1) {
                prev = cur
            } else {
                parts += if (start == prev) "$start" else "$start-$prev"
                start = cur
                prev = cur
            }
        }
        parts += if (start == prev) "$start" else "$start-$prev"
        return parts.joinToString("、") + "周"
    }

    /** 将课程块展开为具体日期的单节日程列表 */
    fun buildSessions(
        courses: List<CourseBlock>,
        hiddenCourseKeys: Set<String>,
        term: TermSpec,
        termStart: LocalDate,
        termWeeks: Int,
        currentWeek: Int,
        periodTimes: List<PeriodTime>,
        scope: CalendarExportScope,
    ): List<CalendarSession> {
        if (courses.isEmpty() || periodTimes.isEmpty()) return emptyList()
        val safeTermWeeks = termWeeks.coerceAtLeast(1)
        val clampedCurrent = currentWeek.coerceIn(1, safeTermWeeks)
        val weekRange = when (scope) {
            CalendarExportScope.FULL_TERM -> 1..safeTermWeeks
            CalendarExportScope.FROM_CURRENT_WEEK -> clampedCurrent..safeTermWeeks
            CalendarExportScope.CURRENT_WEEK -> clampedCurrent..clampedCurrent
        }

        val periodByNumber = periodTimes.associateBy { it.period }
        val seen = HashSet<String>()
        val result = mutableListOf<CalendarSession>()

        for (course in courses) {
            if (course.stableKey in hiddenCourseKeys) continue
            if (course.dayOfWeek !in 1..7) continue
            val cleanName = course.name.trim()
            if (cleanName.isEmpty()) continue

            val startPt = periodByNumber[course.startPeriod]
                ?: periodTimes.getOrNull(course.startPeriod - 1)
                ?: continue
            val endPt = periodByNumber[course.endPeriod]
                ?: periodTimes.getOrNull(course.endPeriod - 1)
                ?: startPt

            val startTime = runCatching { LocalTime.of(startPt.startHour, startPt.startMinute) }.getOrNull() ?: continue
            val endTime = runCatching { LocalTime.of(endPt.endHour, endPt.endMinute) }.getOrNull() ?: continue
            if (!endTime.isAfter(startTime)) continue

            val cleanPlace = course.place.trim()
            val cleanTeacher = course.teacher.trim()
            val cleanCampus = course.campus.trim()
            val weeksSummary = course.weeksText.trim().ifEmpty { formatWeeksCompact(course.weeks) }
            val periodLabel = if (course.endPeriod <= course.startPeriod) {
                "第${course.startPeriod}节"
            } else {
                "第${course.startPeriod}-${course.endPeriod}节"
            }
            val timeRange = "${startTime.format(TIME_HM_FMT)}-${endTime.format(TIME_HM_FMT)}"
            val courseHash = shortSha256("${course.stableKey}|$cleanPlace")

            val matchedWeeks = course.weeks.distinct().sorted().filter { it in weekRange }
            for (week in matchedWeeks) {
                val date = termStart.plusDays((week - 1) * 7L + (course.dayOfWeek - 1).toLong())
                val startDt = LocalDateTime.of(date, startTime)
                val endDt = LocalDateTime.of(date, endTime)
                val dedupeKey = "$startDt|$endDt|$cleanName|$cleanPlace"
                if (!seen.add(dedupeKey)) continue

                val desc = buildString {
                    append("第 ").append(week).append(" 周 · ").append(periodLabel).append(" (").append(timeRange).append(")")
                    if (cleanTeacher.isNotEmpty()) append("\n教师：").append(cleanTeacher)
                    if (cleanCampus.isNotEmpty()) append("\n校区：").append(cleanCampus)
                    if (weeksSummary.isNotEmpty()) append("\n周次：").append(weeksSummary)
                    append("\n由铁大通课表同步")
                }

                result += CalendarSession(
                    uid = "stdu-${term.xnm}-${term.term}-$courseHash-w$week-d${course.dayOfWeek}-p${course.startPeriod}-${course.endPeriod}@stdu.kiespro.top",
                    customUri = "stdu://timetable/${term.xnm}-${term.term}/$courseHash/w$week",
                    courseName = cleanName,
                    location = cleanPlace,
                    teacher = cleanTeacher,
                    campus = cleanCampus,
                    week = week,
                    dayOfWeek = course.dayOfWeek,
                    startPeriod = course.startPeriod,
                    endPeriod = course.endPeriod,
                    startDateTime = startDt,
                    endDateTime = endDt,
                    description = desc,
                )
            }
        }

        result.sortWith(compareBy({ it.startDateTime }, { it.endDateTime }, { it.courseName }, { it.location }))
        return result
    }

    /** 生成严格符合 RFC 5545 的 .ics 日历文本（含 VTIMEZONE、UTF-8 字节折行与可选 VALARM） */
    fun buildIcs(
        sessions: List<CalendarSession>,
        termLabel: String,
        reminderMinutes: Int = 15,
        generatedAtUtc: Instant = Instant.now(),
    ): String {
        val dtStamp = generatedAtUtc.atOffset(ZoneOffset.UTC).format(ICS_UTC_FMT)
        val calName = "铁大通课表 · ${termLabel.trim().ifEmpty { "课程表" }}"
        val sb = StringBuilder(sessions.size * 380 + 512)

        fun appendLine(raw: String) {
            sb.append(foldIcsLine(raw)).append(ICS_CRLF)
        }

        appendLine("BEGIN:VCALENDAR")
        appendLine("VERSION:2.0")
        appendLine("PRODID:-//STDU Campus//Timetable//ZH")
        appendLine("CALSCALE:GREGORIAN")
        appendLine("METHOD:PUBLISH")
        appendLine("X-WR-CALNAME:${escapeIcsText(calName)}")
        appendLine("X-WR-TIMEZONE:$ZONE_ID_STR")
        appendLine("BEGIN:VTIMEZONE")
        appendLine("TZID:$ZONE_ID_STR")
        appendLine("X-LIC-LOCATION:$ZONE_ID_STR")
        appendLine("BEGIN:STANDARD")
        appendLine("TZOFFSETFROM:+0800")
        appendLine("TZOFFSETTO:+0800")
        appendLine("TZNAME:CST")
        appendLine("DTSTART:19700101T000000")
        appendLine("END:STANDARD")
        appendLine("END:VTIMEZONE")

        for (session in sessions) {
            appendLine("BEGIN:VEVENT")
            appendLine("UID:${session.uid}")
            appendLine("DTSTAMP:$dtStamp")
            appendLine("DTSTART;TZID=$ZONE_ID_STR:${session.startDateTime.format(ICS_LOCAL_FMT)}")
            appendLine("DTEND;TZID=$ZONE_ID_STR:${session.endDateTime.format(ICS_LOCAL_FMT)}")
            appendLine("SUMMARY:${escapeIcsText(session.courseName)}")
            if (session.location.isNotEmpty()) {
                appendLine("LOCATION:${escapeIcsText(session.location)}")
            }
            appendLine("DESCRIPTION:${escapeIcsText(session.description)}")
            appendLine("STATUS:CONFIRMED")
            appendLine("TRANSP:OPAQUE")
            if (reminderMinutes > 0) {
                val alarmDesc = if (session.location.isNotEmpty()) {
                    "即将上课：${session.courseName} @ ${session.location}"
                } else {
                    "即将上课：${session.courseName}"
                }
                appendLine("BEGIN:VALARM")
                appendLine("ACTION:DISPLAY")
                appendLine("TRIGGER:-PT${reminderMinutes}M")
                appendLine("DESCRIPTION:${escapeIcsText(alarmDesc)}")
                appendLine("END:VALARM")
            }
            appendLine("END:VEVENT")
        }

        appendLine("END:VCALENDAR")
        return sb.toString()
    }

    /** RFC 5545 §3.3.11 TEXT 值转义 */
    internal fun escapeIcsText(raw: String): String {
        val sb = StringBuilder(raw.length + 16)
        var i = 0
        while (i < raw.length) {
            when (val ch = raw[i]) {
                '\\' -> sb.append("\\\\")
                ';' -> sb.append("\\;")
                ',' -> sb.append("\\,")
                '\r' -> {
                    if (i + 1 < raw.length && raw[i + 1] == '\n') i++
                    sb.append("\\n")
                }
                '\n' -> sb.append("\\n")
                else -> sb.append(ch)
            }
            i++
        }
        return sb.toString()
    }

    /** RFC 5545 §3.1 按 UTF-8 字节数（上限 75 octets）安全折行，绝不拆断多字节字符或代理对 */
    internal fun foldIcsLine(line: String): String {
        if (line.toByteArray(Charsets.UTF_8).size <= ICS_MAX_OCTETS) return line
        val out = StringBuilder(line.length + 16)
        var lineBytes = 0
        var i = 0
        while (i < line.length) {
            val cp = Character.codePointAt(line, i)
            val charCount = Character.charCount(cp)
            val cpBytes = utf8ByteLength(cp)
            if (lineBytes > 0 && lineBytes + cpBytes > ICS_MAX_OCTETS) {
                out.append(ICS_CRLF).append(' ')
                lineBytes = 1
            }
            out.append(line, i, i + charCount)
            lineBytes += cpBytes
            i += charCount
        }
        return out.toString()
    }

    private fun utf8ByteLength(codePoint: Int): Int = when {
        codePoint <= 0x7F -> 1
        codePoint <= 0x7FF -> 2
        codePoint <= 0xFFFF -> 3
        else -> 4
    }

    internal fun shortSha256(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        val hex = CharArray(12)
        val table = "0123456789abcdef"
        for (i in 0 until 6) {
            val v = digest[i].toInt() and 0xFF
            hex[i * 2] = table[v ushr 4]
            hex[i * 2 + 1] = table[v and 0x0F]
        }
        return String(hex)
    }

    fun buildExportFileName(term: TermSpec, scope: CalendarExportScope, week: Int): String {
        val suffix = when (scope) {
            CalendarExportScope.FULL_TERM -> "整学期"
            CalendarExportScope.FROM_CURRENT_WEEK -> "第${week}周起"
            CalendarExportScope.CURRENT_WEEK -> "第${week}周"
        }
        return "铁大通课表_${term.xnm}-${term.xnm + 1}_第${term.term}学期_${suffix}.ics"
    }
}

/** 手机上可写入的系统日历账户信息 */
data class DeviceCalendar(
    val id: Long,
    val displayName: String,
    val accountName: String,
    val isPrimary: Boolean,
    val isStduManaged: Boolean,
    val color: Int,
)

@Serializable
data class SyncedTermRecord(
    val termKey: String,
    val calendarId: Long,
    val calendarName: String,
    val eventIds: List<Long>,
    val syncedAt: Long,
)

data class CalendarSyncResult(
    val calendarName: String,
    val insertedCount: Int,
    val removedOldCount: Int,
)

/** Android 系统日历写入 / 清理 与 .ics 文件导出工具 */
object SystemCalendarSync {

    const val STDU_ACCOUNT_NAME = "铁大通"
    const val STDU_CALENDAR_DISPLAY_NAME = "铁大通课表"
    private const val PREFS_NAME = "stdu_calendar_sync"
    private const val EXPORT_DIR = "exports"
    private val json = Json { ignoreUnknownKeys = true }

    fun hasCalendarPermissions(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED

    private fun termKeyOf(term: TermSpec): String = "${term.xnm}-${term.term}"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun lastSyncRecord(context: Context, term: TermSpec): SyncedTermRecord? {
        val raw = prefs(context).getString("term_${termKeyOf(term)}", null) ?: return null
        return runCatching { json.decodeFromString(SyncedTermRecord.serializer(), raw) }.getOrNull()
    }

    fun hasAnySyncRecord(context: Context): Boolean =
        prefs(context).all.keys.any { it.startsWith("term_") }

    private fun saveSyncRecord(context: Context, record: SyncedTermRecord) {
        val encoded = json.encodeToString(SyncedTermRecord.serializer(), record)
        prefs(context).edit().putString("term_${record.termKey}", encoded).apply()
    }

    private fun removeSyncRecord(context: Context, termKey: String) {
        prefs(context).edit().remove("term_$termKey").apply()
    }

    /** 查询设备上所有可写入的系统日历（主日历优先，便于手环/手表直接同步） */
    fun listWritableCalendars(context: Context): List<DeviceCalendar> {
        if (!hasCalendarPermissions(context)) return emptyList()
        val projection = arrayOf(
            CalendarContract.Calendars._ID,
            CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
            CalendarContract.Calendars.ACCOUNT_NAME,
            CalendarContract.Calendars.ACCOUNT_TYPE,
            CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL,
            CalendarContract.Calendars.CALENDAR_COLOR,
            CalendarContract.Calendars.VISIBLE,
            CalendarContract.Calendars.IS_PRIMARY,
        )
        val selection = "${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL} >= ? AND " +
            "(${CalendarContract.Calendars.DELETED} IS NULL OR ${CalendarContract.Calendars.DELETED} = 0)"
        val selectionArgs = arrayOf(CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR.toString())

        val rawList = mutableListOf<Pair<Int, DeviceCalendar>>()
        try {
            context.contentResolver.query(
                CalendarContract.Calendars.CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                null,
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(CalendarContract.Calendars._ID)
                val nameCol = cursor.getColumnIndex(CalendarContract.Calendars.CALENDAR_DISPLAY_NAME)
                val accCol = cursor.getColumnIndex(CalendarContract.Calendars.ACCOUNT_NAME)
                val typeCol = cursor.getColumnIndex(CalendarContract.Calendars.ACCOUNT_TYPE)
                val colorCol = cursor.getColumnIndex(CalendarContract.Calendars.CALENDAR_COLOR)
                val visCol = cursor.getColumnIndex(CalendarContract.Calendars.VISIBLE)
                val primCol = cursor.getColumnIndex(CalendarContract.Calendars.IS_PRIMARY)

                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val displayName = nameCol.takeIf { it >= 0 }?.let(cursor::getString).orEmpty()
                        .ifBlank { "系统日历 #$id" }
                    val accountName = accCol.takeIf { it >= 0 }?.let(cursor::getString).orEmpty()
                    val accountType = typeCol.takeIf { it >= 0 }?.let(cursor::getString).orEmpty()
                    val color = colorCol.takeIf { it >= 0 }?.let(cursor::getInt) ?: 0xFF174B8E.toInt()
                    val visible = visCol.takeIf { it >= 0 }?.let(cursor::getInt) ?: 1
                    val isPrimary = primCol.takeIf { it >= 0 }?.let { cursor.getInt(it) == 1 } ?: false
                    val isStdu = accountType == CalendarContract.ACCOUNT_TYPE_LOCAL &&
                        accountName == STDU_ACCOUNT_NAME

                    // 排除明显只读语义的节日/生日订阅日历排在后面
                    val lower = displayName.lowercase()
                    val isHolidayOrBirthday = "节假日" in displayName || "生日" in displayName ||
                        "holiday" in lower || "birthday" in lower

                    val sortScore = buildSortScore(
                        visible = visible == 1,
                        isPrimary = isPrimary,
                        isStdu = isStdu,
                        isHolidayOrBirthday = isHolidayOrBirthday,
                    )
                    rawList += sortScore to DeviceCalendar(
                        id = id,
                        displayName = displayName,
                        accountName = accountName,
                        isPrimary = isPrimary,
                        isStduManaged = isStdu,
                        color = color,
                    )
                }
            }
        } catch (_: Exception) {
        }
        return rawList.sortedWith(compareBy({ it.first }, { it.second.displayName })).map { it.second }
    }

    private fun buildSortScore(
        visible: Boolean,
        isPrimary: Boolean,
        isStdu: Boolean,
        isHolidayOrBirthday: Boolean,
    ): Int {
        var score = 0
        if (!visible) score += 100
        if (isHolidayOrBirthday) score += 50
        if (isPrimary) score -= 20
        if (isStdu) score -= 10
        return score
    }

    /** 查找或创建一个独立的本地「铁大通课表」日历账户，方便用户在系统日历中一键显隐 */
    fun ensureStduLocalCalendar(context: Context, colorArgb: Int): Long? {
        if (!hasCalendarPermissions(context)) return null
        val existing = listWritableCalendars(context).firstOrNull { it.isStduManaged }
        if (existing != null) return existing.id

        val uri = CalendarContract.Calendars.CONTENT_URI.buildUpon()
            .appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
            .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_NAME, STDU_ACCOUNT_NAME)
            .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
            .build()

        val values = ContentValues().apply {
            put(CalendarContract.Calendars.ACCOUNT_NAME, STDU_ACCOUNT_NAME)
            put(CalendarContract.Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
            put(CalendarContract.Calendars.NAME, "stdu_timetable")
            put(CalendarContract.Calendars.CALENDAR_DISPLAY_NAME, STDU_CALENDAR_DISPLAY_NAME)
            put(CalendarContract.Calendars.CALENDAR_COLOR, colorArgb)
            put(CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL, CalendarContract.Calendars.CAL_ACCESS_OWNER)
            put(CalendarContract.Calendars.OWNER_ACCOUNT, STDU_ACCOUNT_NAME)
            put(CalendarContract.Calendars.CALENDAR_TIME_ZONE, ScheduleCalendarBuilder.ZONE_SHANGHAI.id)
            put(CalendarContract.Calendars.VISIBLE, 1)
            put(CalendarContract.Calendars.SYNC_EVENTS, 1)
            put(
                CalendarContract.Calendars.ALLOWED_REMINDERS,
                "${CalendarContract.Reminders.METHOD_DEFAULT},${CalendarContract.Reminders.METHOD_ALERT}",
            )
        }
        return runCatching {
            context.contentResolver.insert(uri, values)?.lastPathSegment?.toLongOrNull()
        }.getOrNull()
    }

    /** 将课程日程幂等写入目标系统日历：先清除同学期旧日程，再批量写入新日程与课前提醒 */
    fun syncToSystemCalendar(
        context: Context,
        calendarId: Long,
        calendarName: String,
        term: TermSpec,
        sessions: List<CalendarSession>,
        reminderMinutes: Int,
    ): Result<CalendarSyncResult> = runCatching {
        check(hasCalendarPermissions(context)) { "请先授予日历读写权限" }
        check(sessions.isNotEmpty()) { "当前范围暂无课程可同步" }

        val removed = clearSyncedEventsForTermInternal(context, term)
        val insertedIds = insertSessionsBatch(
            context = context,
            calendarId = calendarId,
            sessions = sessions,
            reminderMinutes = reminderMinutes,
            includeCustomAppColumns = true,
        )

        saveSyncRecord(
            context,
            SyncedTermRecord(
                termKey = termKeyOf(term),
                calendarId = calendarId,
                calendarName = calendarName,
                eventIds = insertedIds,
                syncedAt = System.currentTimeMillis(),
            ),
        )
        CalendarSyncResult(
            calendarName = calendarName,
            insertedCount = insertedIds.size,
            removedOldCount = removed,
        )
    }

    private fun insertSessionsBatch(
        context: Context,
        calendarId: Long,
        sessions: List<CalendarSession>,
        reminderMinutes: Int,
        includeCustomAppColumns: Boolean,
    ): List<Long> {
        val insertedIds = ArrayList<Long>(sessions.size)
        val chunkSize = 40
        var useCustomCols = includeCustomAppColumns

        for (chunk in sessions.chunked(chunkSize)) {
            val batchIds = runCatching {
                executeInsertChunk(context, calendarId, chunk, reminderMinutes, useCustomCols)
            }.getOrElse { err ->
                // 部分定制 ROM 对非系统应用的 CUSTOM_APP_URI 列有校验限制，回退纯标准列并依赖本地 ID 追踪清理
                if (useCustomCols) {
                    useCustomCols = false
                    executeInsertChunk(context, calendarId, chunk, reminderMinutes, includeCustomAppColumns = false)
                } else {
                    throw err
                }
            }
            insertedIds += batchIds
        }
        return insertedIds
    }

    private fun executeInsertChunk(
        context: Context,
        calendarId: Long,
        chunk: List<CalendarSession>,
        reminderMinutes: Int,
        includeCustomAppColumns: Boolean,
    ): List<Long> {
        val ops = ArrayList<ContentProviderOperation>(chunk.size * if (reminderMinutes > 0) 2 else 1)
        val eventOpIndices = IntArray(chunk.size)
        val zone = ScheduleCalendarBuilder.ZONE_SHANGHAI

        chunk.forEachIndexed { idx, session ->
            val startMillis = session.startDateTime.atZone(zone).toInstant().toEpochMilli()
            val endMillis = session.endDateTime.atZone(zone).toInstant().toEpochMilli()
            val eventOpIndex = ops.size
            eventOpIndices[idx] = eventOpIndex

            val builder = ContentProviderOperation.newInsert(CalendarContract.Events.CONTENT_URI)
                .withValue(CalendarContract.Events.CALENDAR_ID, calendarId)
                .withValue(CalendarContract.Events.TITLE, session.courseName)
                .withValue(CalendarContract.Events.DESCRIPTION, session.description)
                .withValue(CalendarContract.Events.DTSTART, startMillis)
                .withValue(CalendarContract.Events.DTEND, endMillis)
                .withValue(CalendarContract.Events.EVENT_TIMEZONE, zone.id)
                .withValue(CalendarContract.Events.AVAILABILITY, CalendarContract.Events.AVAILABILITY_BUSY)
                .withValue(CalendarContract.Events.HAS_ALARM, if (reminderMinutes > 0) 1 else 0)

            if (session.location.isNotEmpty()) {
                builder.withValue(CalendarContract.Events.EVENT_LOCATION, session.location)
            }
            if (includeCustomAppColumns) {
                builder.withValue(CalendarContract.Events.CUSTOM_APP_PACKAGE, context.packageName)
                builder.withValue(CalendarContract.Events.CUSTOM_APP_URI, session.customUri)
            }
            ops += builder.build()

            if (reminderMinutes > 0) {
                ops += ContentProviderOperation.newInsert(CalendarContract.Reminders.CONTENT_URI)
                    .withValueBackReference(CalendarContract.Reminders.EVENT_ID, eventOpIndex)
                    .withValue(CalendarContract.Reminders.MINUTES, reminderMinutes)
                    .withValue(CalendarContract.Reminders.METHOD, CalendarContract.Reminders.METHOD_ALERT)
                    .build()
            }
        }

        val results = context.contentResolver.applyBatch(CalendarContract.AUTHORITY, ops)
        val ids = ArrayList<Long>(chunk.size)
        for (opIdx in eventOpIndices) {
            results.getOrNull(opIdx)?.uri?.lastPathSegment?.toLongOrNull()?.let { ids += it }
        }
        return ids
    }

    /** 清除指定学期（或全部学期）曾写入系统日历的铁大通课程日程，不触碰用户个人日程 */
    fun clearSyncedEvents(context: Context, term: TermSpec? = null): Result<Int> = runCatching {
        check(hasCalendarPermissions(context)) { "请先授予日历读写权限" }
        if (term != null) {
            clearSyncedEventsForTermInternal(context, term)
        } else {
            var total = 0
            val allKeys = prefs(context).all.keys.filter { it.startsWith("term_") }
            for (prefKey in allKeys) {
                val raw = prefs(context).getString(prefKey, null) ?: continue
                val record = runCatching { json.decodeFromString(SyncedTermRecord.serializer(), raw) }.getOrNull()
                if (record != null) {
                    total += deleteEventsByIds(context, record.eventIds)
                    prefs(context).edit().remove(prefKey).apply()
                }
            }
            total += deleteEventsByAppTag(context, uriPrefix = "stdu://timetable/")
            total
        }
    }

    private fun clearSyncedEventsForTermInternal(context: Context, term: TermSpec): Int {
        val tKey = termKeyOf(term)
        var removed = 0
        lastSyncRecord(context, term)?.let { record ->
            removed += deleteEventsByIds(context, record.eventIds)
            removeSyncRecord(context, tKey)
        }
        removed += deleteEventsByAppTag(context, uriPrefix = "stdu://timetable/$tKey/")
        return removed
    }

    private fun deleteEventsByIds(context: Context, ids: List<Long>): Int {
        if (ids.isEmpty()) return 0
        var total = 0
        for (chunk in ids.chunked(50)) {
            val placeholders = chunk.joinToString(",") { "?" }
            val args = chunk.map { it.toString() }.toTypedArray()
            total += runCatching {
                context.contentResolver.delete(
                    CalendarContract.Events.CONTENT_URI,
                    "${CalendarContract.Events._ID} IN ($placeholders)",
                    args,
                )
            }.getOrDefault(0)
        }
        return total
    }

    private fun deleteEventsByAppTag(context: Context, uriPrefix: String): Int = runCatching {
        context.contentResolver.delete(
            CalendarContract.Events.CONTENT_URI,
            "${CalendarContract.Events.CUSTOM_APP_PACKAGE} = ? AND ${CalendarContract.Events.CUSTOM_APP_URI} LIKE ?",
            arrayOf(context.packageName, "$uriPrefix%"),
        )
    }.getOrDefault(0)

    /** 写入缓存目录（供 FileProvider 分享或系统日历打开）并顺手清理 24 小时前旧导出文件 */
    fun writeIcsToCache(context: Context, icsContent: String, fileName: String): File {
        val dir = File(context.cacheDir, EXPORT_DIR).apply { mkdirs() }
        pruneStaleCacheFiles(dir)
        val file = File(dir, sanitizeFileName(fileName, defaultExt = ".ics"))
        file.writeText(icsContent, Charsets.UTF_8)
        return file
    }

    private fun pruneStaleCacheFiles(dir: File) {
        val cutoff = System.currentTimeMillis() - 24 * 60 * 60_000L
        dir.listFiles()?.forEach { f ->
            if (f.isFile && f.lastModified() < cutoff) {
                try {
                    f.delete()
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun fileProviderUri(context: Context, file: File): Uri =
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)

    fun shareIcs(context: Context, file: File): Boolean = runCatching {
        val uri = fileProviderUri(context, file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/calendar"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, file.nameWithoutExtension)
            clipData = ClipData.newRawUri(file.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(send, "分享日历文件 (.ics)").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(chooser)
        true
    }.getOrDefault(false)

    fun openIcsInCalendar(context: Context, file: File): Boolean = runCatching {
        val uri = fileProviderUri(context, file)
        val view = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "text/calendar")
            clipData = ClipData.newRawUri(file.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching {
            context.startActivity(view)
            true
        }.getOrElse {
            val chooser = Intent.createChooser(view, "选择日历应用导入").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(chooser)
            true
        }
    }.getOrDefault(false)

    /** Android 10+ 免权限直接保存到「下载/铁大通」目录 */
    fun saveIcsToDownloads(context: Context, icsContent: String, fileName: String): Result<String> = runCatching {
        val safeName = sanitizeFileName(fileName, defaultExt = ".ics")
        check(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) { "NEED_SAF" }
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, safeName)
            put(MediaStore.Downloads.MIME_TYPE, "text/calendar")
            put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/铁大通")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("无法创建下载文件")
        try {
            resolver.openOutputStream(uri)?.use { out ->
                out.write(icsContent.toByteArray(Charsets.UTF_8))
                out.flush()
            } ?: error("无法写入文件内容")
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        } catch (e: Throwable) {
            try {
                resolver.delete(uri, null, null)
            } catch (_: Exception) {
            }
            throw e
        }
        "Download/铁大通/$safeName"
    }

    internal fun sanitizeFileName(raw: String, defaultExt: String): String {
        val cleaned = raw.replace(Regex("""[\\/:*?"<>|]"""), "_").trim()
        val base = cleaned.ifBlank { "铁大通课表" }
        return if (base.endsWith(defaultExt, ignoreCase = true)) base else "$base$defaultExt"
    }
}
