package top.kiespro.stdu.ui.schedule

import top.kiespro.stdu.ui.adaptive.AdaptivePair
import top.kiespro.stdu.ui.campusmap.ClassroomDirections

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Notes
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.kiespro.stdu.data.academic.TermCalculator
import top.kiespro.stdu.data.model.CourseBlock
import top.kiespro.stdu.data.model.CourseMeta
import top.kiespro.stdu.data.model.CourseNote
import top.kiespro.stdu.data.model.CourseType
import top.kiespro.stdu.data.model.NoteKind
import top.kiespro.stdu.data.model.PeriodTime
import top.kiespro.stdu.data.xuexitong.HomeworkStatus
import top.kiespro.stdu.data.xuexitong.NoticeFormat
import top.kiespro.stdu.data.xuexitong.ScheduleChange
import top.kiespro.stdu.data.xuexitong.TaskItem
import top.kiespro.stdu.data.xuexitong.TaskStatus
import top.kiespro.stdu.ui.glass.HapticType
import top.kiespro.stdu.ui.glass.liquidPress
import top.kiespro.stdu.ui.theme.*
import top.kiespro.stdu.ui.xuexitong.*
import java.time.LocalDate
import java.time.LocalTime
import kotlin.math.abs

// ---------------------------------------------------------------- 状态模型与纯函数

/** 宽屏双栏右侧工作区标签页。 */
enum class ScheduleSideTab(val label: String) {
    DETAIL("详情"),
    NOTES("笔记"),
    TODO("待办"),
}

/** 笔记页范围筛选：仅看当前选中课程或查看全部课程笔记。 */
enum class NotesScopeFilter(val label: String) {
    CURRENT_COURSE("当前课程"),
    ALL_COURSES("全部课程"),
}

/** 待办页范围筛选：查看全部待办或仅看当前课程关联项。 */
enum class TodoScopeFilter(val label: String) {
    ALL("全部"),
    CURRENT_COURSE("当前课程"),
}

/** 右侧「笔记」页内联模式：列表 / 只读查看 / 内联新建或编辑。 */
enum class SideNoteMode { LIST, VIEW, EDIT }

/** 课程在双栏联动中的唯一选中键。 */
fun courseSelectionKey(course: CourseBlock): String = course.stableKey

/** 根据选中键查找当前可见课程。 */
fun resolveSelectedCourse(
    courses: List<CourseBlock>,
    hiddenCourses: Set<String>,
    selectedCourseKey: String?,
): CourseBlock? {
    if (selectedCourseKey.isNullOrBlank()) return null
    return courses.firstOrNull { it.stableKey == selectedCourseKey && it.stableKey !in hiddenCourses }
}

/**
 * 宽屏首次进入时解析默认选中的课程：
 * - 当前处于学期内且查看本周：优先正在上的课 → 今日下节课 → 本周后续课 → 今日最近一节 → 本周第一节；
 * - 查看其他周次或假期中：取当前周最早一节课；若该周无课返回 null（展示概览引导）。
 */
fun resolveDefaultCourse(
    courses: List<CourseBlock>,
    hiddenCourses: Set<String>,
    week: Int,
    today: LocalDate,
    now: LocalTime,
    termStart: LocalDate,
    termWeeks: Int,
    periodTimes: List<PeriodTime>,
): CourseBlock? {
    val visible = courses.filter { it.stableKey !in hiddenCourses }
    if (visible.isEmpty()) return null

    val realWeek = TermCalculator.weekOf(termStart, today)
    val inTerm = !today.isBefore(termStart) && realWeek <= termWeeks

    fun startOf(p: Int) = periodTimes.getOrNull(p - 1)?.let { LocalTime.of(it.startHour, it.startMinute) }
    fun endOf(p: Int) = periodTimes.getOrNull(p - 1)?.let { LocalTime.of(it.endHour, it.endMinute) }

    val weekSorted = visible
        .filter { it.coversWeek(week) }
        .sortedWith(compareBy<CourseBlock>({ it.dayOfWeek }, { it.startPeriod }, { it.isCustom }, { it.name }))

    if (inTerm && week == realWeek) {
        val todayDow = today.dayOfWeek.value
        val todayList = weekSorted.filter { it.dayOfWeek == todayDow }
        // 1) 正在上课
        todayList.firstOrNull { c ->
            val st = startOf(c.startPeriod)
            val en = endOf(c.endPeriod)
            st != null && en != null && !now.isBefore(st) && !now.isAfter(en)
        }?.let { return it }
        // 2) 今日下一节
        todayList.firstOrNull { c ->
            val st = startOf(c.startPeriod)
            st != null && now.isBefore(st)
        }?.let { return it }
        // 3) 本周后续几天的最早一节
        weekSorted.firstOrNull { it.dayOfWeek > todayDow }?.let { return it }
        // 4) 今日已下课的最后一节（便于课后记笔记）
        todayList.lastOrNull()?.let { return it }
    }

    return weekSorted.firstOrNull()
}

/** 今日可见课程（按节次排序），供右侧详情概览与快捷切换使用。 */
fun todayCoursesForOverview(
    courses: List<CourseBlock>,
    hiddenCourses: Set<String>,
    today: LocalDate,
    termStart: LocalDate,
    termWeeks: Int,
): List<CourseBlock> {
    val realWeek = TermCalculator.weekOf(termStart, today)
    if (today.isBefore(termStart) || realWeek > termWeeks) return emptyList()
    val dow = today.dayOfWeek.value
    return courses
        .filter { it.stableKey !in hiddenCourses && it.dayOfWeek == dow && it.coversWeek(realWeek) }
        .sortedWith(compareBy<CourseBlock>({ it.startPeriod }, { it.endPeriod }, { it.isCustom }, { it.name }))
}

/** 指定周次的可见课程（按星期、节次排序）。 */
fun weekCoursesSorted(
    courses: List<CourseBlock>,
    hiddenCourses: Set<String>,
    week: Int,
): List<CourseBlock> = courses
    .filter { it.stableKey !in hiddenCourses && it.coversWeek(week) }
    .sortedWith(compareBy<CourseBlock>({ it.dayOfWeek }, { it.startPeriod }, { it.isCustom }, { it.name }))

/**
 * 左侧课表点击课程时的右侧标签联动规则：
 * - 若已在「笔记」页，留在「笔记」页并同步到新点击的课程；
 * - 若在「详情」或「待办」页，切到「详情」页展示课程详情。
 */
fun nextTabOnCourseTap(currentTab: ScheduleSideTab): ScheduleSideTab =
    if (currentTab == ScheduleSideTab.NOTES) ScheduleSideTab.NOTES else ScheduleSideTab.DETAIL

/** 查找选中课程在当前周次所属的重叠冲突分组（仅当存在多门重叠课程时返回）。 */
fun findConflictGroupForCourse(
    courses: List<CourseBlock>,
    hiddenCourses: Set<String>,
    week: Int,
    selected: CourseBlock,
): ScheduleSlotGroup? {
    if (!selected.coversWeek(week)) return null
    val dayCourses = courses.filter {
        it.dayOfWeek == selected.dayOfWeek &&
            it.coversWeek(week) &&
            it.stableKey !in hiddenCourses
    }
    return groupDayConflicts(dayCourses).firstOrNull { group ->
        group.hasConflict && group.courses.any { it.stableKey == selected.stableKey }
    }
}

/**
 * 右侧反选某门课程后，判断是否需要切换左侧课表周次以使其高亮可见。
 * - 若课程在 [currentWeek] 已有排课，返回 null（无需切周）；
 * - 否则优先切到 [realWeek]（若该周有课），再优先最近的后续周，最后取距离最近的周次。
 */
fun preferredWeekForCourse(
    course: CourseBlock,
    currentWeek: Int,
    realWeek: Int,
    termWeeks: Int,
): Int? {
    if (course.coversWeek(currentWeek)) return null
    val validWeeks = course.weeks.filter { it in 1..termWeeks }.distinct().sorted()
    if (validWeeks.isEmpty()) return null
    if (realWeek in validWeeks) return realWeek
    return validWeeks.firstOrNull { it >= currentWeek }
        ?: validWeeks.minByOrNull { abs(it - currentWeek) }
}

private val courseNormRegex = Regex("""[\s《》【】\[\]()（）·\-_—:：]+""")

private fun normalizeCourseKey(raw: String): String =
    NoticeFormat.shortCourse(raw).replace(courseNormRegex, "").lowercase()

/** 判断两段课程名称是否指向同一门课（兼容学习通学期后缀、括号班号与空格差异）。 */
fun courseNameMatches(targetCourseName: String, candidateCourseName: String): Boolean {
    val a = targetCourseName.trim()
    val b = candidateCourseName.trim()
    if (a.isEmpty() || b.isEmpty()) return false
    if (a.equals(b, ignoreCase = true)) return true
    val na = normalizeCourseKey(a)
    val nb = normalizeCourseKey(b)
    if (na.isEmpty() || nb.isEmpty()) return false
    if (na == nb) return true
    val shorter = minOf(na.length, nb.length)
    return shorter >= 2 && (na.contains(nb) || nb.contains(na))
}

/** 从笔记/待办中的课程名反查课表中的课程块（优先当前周与未隐藏课程）。 */
fun matchCourseNameForLink(
    rawCourseName: String,
    courses: List<CourseBlock>,
    hiddenCourses: Set<String> = emptySet(),
    preferredWeek: Int? = null,
): CourseBlock? {
    if (rawCourseName.isBlank() || courses.isEmpty()) return null
    val visible = courses.filter { it.stableKey !in hiddenCourses }
    val candidates = visible.filter { courseNameMatches(it.name, rawCourseName) }
    if (candidates.isEmpty()) return null
    return candidates.sortedWith(
        compareBy<CourseBlock>(
            { if (it.name.equals(rawCourseName.trim(), ignoreCase = true)) 0 else 1 },
            { if (preferredWeek != null && it.coversWeek(preferredWeek)) 0 else 1 },
            { it.dayOfWeek },
            { it.startPeriod },
        )
    ).first()
}

/** 笔记页筛选与排序：未完成优先 → 提醒时间由近到远 → 最近更新优先。 */
fun filterNotesForPane(
    notes: List<CourseNote>,
    scope: NotesScopeFilter,
    selectedCourseName: String?,
    undoneOnly: Boolean,
    kindFilter: NoteKind? = null,
): List<CourseNote> = notes
    .asSequence()
    .filter { note ->
        val scopeMatch = scope == NotesScopeFilter.ALL_COURSES ||
            selectedCourseName.isNullOrBlank() ||
            courseNameMatches(selectedCourseName, note.course)
        val doneMatch = !undoneOnly || !note.done
        val kindMatch = kindFilter == null || note.kind == kindFilter
        scopeMatch && doneMatch && kindMatch
    }
    .sortedWith(
        compareBy<CourseNote>(
            { if (it.done) 1 else 0 },
            { it.remindAt ?: Long.MAX_VALUE },
            { -it.updatedAt },
            { -it.createdAt },
        )
    )
    .toList()

/** 待办页 A 区（课程待办笔记）：仅未完成项，作业与带提醒/考点置顶。 */
fun filterTodoNotes(
    notes: List<CourseNote>,
    scope: TodoScopeFilter,
    selectedCourseName: String?,
): List<CourseNote> = notes
    .asSequence()
    .filter { note ->
        !note.done && (
            scope == TodoScopeFilter.ALL ||
                selectedCourseName.isNullOrBlank() ||
                courseNameMatches(selectedCourseName, note.course)
            )
    }
    .sortedWith(
        compareBy<CourseNote>(
            { todoNotePriority(it) },
            { it.remindAt ?: Long.MAX_VALUE },
            { -it.updatedAt },
        )
    )
    .toList()

private fun todoNotePriority(note: CourseNote): Int = when {
    note.kind == NoteKind.HOMEWORK -> 0
    note.remindAt != null -> 1
    note.kind == NoteKind.POINT -> 2
    else -> 3
}

/** 待办页 B 区（学习通待办）：按当前课程筛选，未完成/未交置顶。 */
fun filterTasksForCourse(
    tasks: List<TaskItem>,
    scope: TodoScopeFilter,
    selectedCourseName: String?,
    doneTaskKeys: Set<String> = emptySet(),
): List<TaskItem> = tasks
    .asSequence()
    .filter { task ->
        scope == TodoScopeFilter.ALL ||
            selectedCourseName.isNullOrBlank() ||
            courseNameMatches(selectedCourseName, task.courseName) ||
            (task.courseName.isBlank() &&
                NoticeFormat.matchCourseName(task.title, task.latest.content, listOf(selectedCourseName)).isNotBlank())
    }
    .sortedWith(
        compareBy<TaskItem>(
            {
                if (it.key in doneTaskKeys || it.homeworkStatus?.isCompleted == true) 1 else 0
            },
            {
                when (it.status) {
                    TaskStatus.URGENT -> 0
                    TaskStatus.OPEN -> 1
                    TaskStatus.UNDATED -> 2
                    TaskStatus.CLOSED -> 3
                }
            },
            { it.deadlineMillis ?: Long.MAX_VALUE },
        )
    )
    .toList()

/** 待办页 B 区（学习通调停补异动）：按当前课程筛选。 */
fun filterChangesForCourse(
    changes: List<ScheduleChange>,
    scope: TodoScopeFilter,
    selectedCourseName: String?,
): List<ScheduleChange> = changes.filter { change ->
    scope == TodoScopeFilter.ALL ||
        selectedCourseName.isNullOrBlank() ||
        courseNameMatches(selectedCourseName, change.courseName) ||
        (change.courseName.isBlank() &&
            NoticeFormat.matchCourseName(change.notice.title, change.notice.content, listOf(selectedCourseName)).isNotBlank())
}

/** 计算待办标签页徽标数：未完成课程笔记 + 学习通进行中待办。 */
fun countPendingTodos(
    notes: List<CourseNote>,
    tasks: List<TaskItem>,
    doneTaskKeys: Set<String>,
): Int {
    val undoneNotes = notes.count { !it.done }
    val activeTasks = tasks.count {
        it.status != TaskStatus.CLOSED &&
            it.homeworkStatus?.isCompleted != true &&
            it.homeworkStatus != HomeworkStatus.EXPIRED &&
            it.key !in doneTaskKeys
    }
    return undoneNotes + activeTasks
}

/** 将离散周次压缩成简洁区间描述（例如 `[1,2,3,5,7]` → `"1-3、5、7周"`）。 */
fun formatWeeksSummary(weeks: List<Int>): String {
    val sorted = weeks.distinct().sorted()
    if (sorted.isEmpty()) return "—"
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

// ---------------------------------------------------------------- 右侧联动工作区 UI

private val SidePaneBg: Color
    get() = if (IsDark) Color(0xFF121216) else Color(0xFFFAFAFC)

@Composable
internal fun ScheduleSidePane(
    activeTab: ScheduleSideTab,
    onSelectTab: (ScheduleSideTab) -> Unit,
    selectedCourse: CourseBlock?,
    conflictGroup: ScheduleSlotGroup?,
    courses: List<CourseBlock>,
    hiddenCourses: Set<String>,
    paletteMap: Map<String, CoursePalette>,
    periodTimes: List<PeriodTime>,
    courseMeta: Map<String, CourseMeta>,
    allNotes: List<CourseNote>,
    xuexitong: XuexitongUiState,
    currentWeek: Int,
    realWeek: Int,
    termWeeks: Int,
    today: LocalDate,
    nowClock: LocalTime,
    nowMillis: Long,
    termStart: LocalDate,
    isCompactHeight: Boolean,
    bottomInset: Dp,
    notesScope: NotesScopeFilter,
    onNotesScopeChange: (NotesScopeFilter) -> Unit,
    notesUndoneOnly: Boolean,
    onNotesUndoneOnlyChange: (Boolean) -> Unit,
    noteMode: SideNoteMode,
    activeNoteId: String?,
    editNoteCourse: String,
    editNoteInitialKind: NoteKind,
    onNoteModeChange: (SideNoteMode, noteId: String?, courseName: String, initialKind: NoteKind) -> Unit,
    todoScope: TodoScopeFilter,
    onTodoScopeChange: (TodoScopeFilter) -> Unit,
    onSelectCourse: (CourseBlock, switchWeekIfNeeded: Boolean) -> Unit,
    onClearSelection: () -> Unit,
    onSelectCourseByName: (String) -> Unit,
    onJumpToWeek: (Int) -> Unit,
    onStartReschedule: (CourseBlock) -> Unit,
    onEditCustomCourse: (CourseBlock) -> Unit,
    onDeleteCustomCourse: (CourseBlock) -> Unit,
    onHideCourse: (CourseBlock) -> Unit,
    onEditCourseStyle: (CourseBlock) -> Unit,
    onSaveNote: (CourseNote) -> Unit,
    onDeleteNote: (String) -> Unit,
    onToggleNoteDone: (CourseNote) -> Unit,
    onImportNoteImage: suspend (ByteArray) -> String?,
    onRefreshXuexitong: () -> Unit,
    onConnectXuexitong: () -> Unit,
    onOpenNoticeCenter: () -> Unit,
    onOpenChaoxing: () -> Unit,
    onTaskDone: (String, Boolean) -> Unit,
    onApplyChange: (ScheduleChange) -> Unit,
    onOpenTaskDetail: (title: String, url: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val pendingTodoCount = remember(allNotes, xuexitong.tasks, xuexitong.doneTaskKeys) {
        countPendingTodos(allNotes, xuexitong.tasks, xuexitong.doneTaskKeys)
    }
    val notesBadgeCount = remember(allNotes, selectedCourse?.name) {
        if (selectedCourse != null) {
            allNotes.count { courseNameMatches(selectedCourse.name, it.course) }
        } else {
            allNotes.size
        }
    }
    val topPad = if (isCompactHeight) 6.dp else 10.dp

    Column(
        modifier
            .fillMaxSize()
            .background(SidePaneBg)
            .imePadding()
    ) {
        // ── 顶部三段联动标签栏：详情 | 笔记 | 待办
        SidePaneSegmentedBar(
            activeTab = activeTab,
            notesCount = notesBadgeCount,
            todoCount = pendingTodoCount,
            compact = isCompactHeight,
            onSelect = onSelectTab,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp)
                .padding(top = topPad, bottom = if (isCompactHeight) 6.dp else 10.dp),
        )
        HorizontalDivider(thickness = 0.6.dp, color = Hairline)

        // ── 主体工作区
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (activeTab) {
                ScheduleSideTab.DETAIL -> DetailTabContent(
                    selectedCourse = selectedCourse,
                    conflictGroup = conflictGroup,
                    courses = courses,
                    hiddenCourses = hiddenCourses,
                    paletteMap = paletteMap,
                    periodTimes = periodTimes,
                    courseMeta = courseMeta,
                    allNotes = allNotes,
                    xuexitong = xuexitong,
                    currentWeek = currentWeek,
                    realWeek = realWeek,
                    termWeeks = termWeeks,
                    today = today,
                    nowClock = nowClock,
                    termStart = termStart,
                    bottomInset = bottomInset,
                    onSelectCourse = onSelectCourse,
                    onClearSelection = onClearSelection,
                    onJumpToWeek = onJumpToWeek,
                    onAddNoteForCourse = { courseName ->
                        onNotesScopeChange(NotesScopeFilter.CURRENT_COURSE)
                        onNoteModeChange(SideNoteMode.EDIT, null, courseName, NoteKind.NOTE)
                        onSelectTab(ScheduleSideTab.NOTES)
                    },
                    onOpenNote = { note ->
                        onNotesScopeChange(NotesScopeFilter.CURRENT_COURSE)
                        onNoteModeChange(SideNoteMode.VIEW, note.id, note.course, note.kind)
                        onSelectTab(ScheduleSideTab.NOTES)
                    },
                    onViewAllCourseNotes = {
                        onNotesScopeChange(NotesScopeFilter.CURRENT_COURSE)
                        onNoteModeChange(SideNoteMode.LIST, null, selectedCourse?.name.orEmpty(), NoteKind.NOTE)
                        onSelectTab(ScheduleSideTab.NOTES)
                    },
                    onOpenCourseTodos = {
                        onTodoScopeChange(TodoScopeFilter.CURRENT_COURSE)
                        onSelectTab(ScheduleSideTab.TODO)
                    },
                    onToggleNoteDone = onToggleNoteDone,
                    onStartReschedule = onStartReschedule,
                    onEditCustomCourse = onEditCustomCourse,
                    onDeleteCustomCourse = onDeleteCustomCourse,
                    onHideCourse = onHideCourse,
                    onEditCourseStyle = onEditCourseStyle,
                )

                ScheduleSideTab.NOTES -> NotesTabContent(
                    selectedCourse = selectedCourse,
                    courses = courses,
                    hiddenCourses = hiddenCourses,
                    allNotes = allNotes,
                    scope = notesScope,
                    onScopeChange = onNotesScopeChange,
                    undoneOnly = notesUndoneOnly,
                    onUndoneOnlyChange = onNotesUndoneOnlyChange,
                    mode = noteMode,
                    activeNoteId = activeNoteId,
                    editCourseName = editNoteCourse,
                    editInitialKind = editNoteInitialKind,
                    bottomInset = bottomInset,
                    onModeChange = onNoteModeChange,
                    onSelectCourseByName = onSelectCourseByName,
                    onSaveNote = onSaveNote,
                    onDeleteNote = onDeleteNote,
                    onToggleNoteDone = onToggleNoteDone,
                    onImportImage = onImportNoteImage,
                )

                ScheduleSideTab.TODO -> TodoTabContent(
                    selectedCourse = selectedCourse,
                    courses = courses,
                    hiddenCourses = hiddenCourses,
                    allNotes = allNotes,
                    xuexitong = xuexitong,
                    nowMillis = nowMillis,
                    scope = todoScope,
                    onScopeChange = onTodoScopeChange,
                    bottomInset = bottomInset,
                    onToggleNoteDone = onToggleNoteDone,
                    onOpenNoteInTab = { note ->
                        onSelectCourseByName(note.course)
                        onNotesScopeChange(NotesScopeFilter.ALL_COURSES)
                        onNoteModeChange(SideNoteMode.VIEW, note.id, note.course, note.kind)
                        onSelectTab(ScheduleSideTab.NOTES)
                    },
                    onQuickAddHomeworkNote = { courseName ->
                        onNoteModeChange(SideNoteMode.EDIT, null, courseName, NoteKind.HOMEWORK)
                        onSelectTab(ScheduleSideTab.NOTES)
                    },
                    onSelectCourseByName = onSelectCourseByName,
                    onRefreshXuexitong = onRefreshXuexitong,
                    onConnectXuexitong = onConnectXuexitong,
                    onOpenNoticeCenter = onOpenNoticeCenter,
                    onOpenChaoxing = onOpenChaoxing,
                    onTaskDone = onTaskDone,
                    onApplyChange = onApplyChange,
                    onOpenTaskDetail = onOpenTaskDetail,
                )
            }
        }
    }
}

@Composable
private fun SidePaneSegmentedBar(
    activeTab: ScheduleSideTab,
    notesCount: Int,
    todoCount: Int,
    compact: Boolean,
    onSelect: (ScheduleSideTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(CardWhite)
            .border(1.dp, Hairline, RoundedCornerShape(14.dp))
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        ScheduleSideTab.entries.forEach { tab ->
            val selected = tab == activeTab
            val badge = when (tab) {
                ScheduleSideTab.DETAIL -> 0
                ScheduleSideTab.NOTES -> notesCount
                ScheduleSideTab.TODO -> todoCount
            }
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(11.dp))
                    .background(if (selected) BrandGreenSoft else Color.Transparent)
                    .liquidPress(pressedScale = 0.97f, haptic = HapticType.TICK) { onSelect(tab) }
                    .padding(vertical = if (compact) 6.dp else 8.dp, horizontal = 4.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    tab.label,
                    fontSize = if (compact) 12.sp else 13.sp,
                    lineHeight = 17.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    color = if (selected) BrandAccentText else InkMid,
                    maxLines = 1,
                    softWrap = false,
                )
                if (badge > 0) {
                    Spacer(Modifier.width(4.dp))
                    val badgeBg = when {
                        tab == ScheduleSideTab.TODO -> if (selected) BrandGreen else NoticeDangerBg
                        selected -> BrandGreen
                        else -> GlassControlColor
                    }
                    val badgeFg = when {
                        tab == ScheduleSideTab.TODO -> if (selected) BrandOnColor else NoticeDangerFg
                        selected -> BrandOnColor
                        else -> InkMid
                    }
                    Text(
                        if (badge > 99) "99+" else "$badge",
                        fontSize = 10.sp,
                        lineHeight = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = badgeFg,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(badgeBg)
                            .padding(horizontal = 5.dp, vertical = 1.dp),
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------- Tab 1：详情

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DetailTabContent(
    selectedCourse: CourseBlock?,
    conflictGroup: ScheduleSlotGroup?,
    courses: List<CourseBlock>,
    hiddenCourses: Set<String>,
    paletteMap: Map<String, CoursePalette>,
    periodTimes: List<PeriodTime>,
    courseMeta: Map<String, CourseMeta>,
    allNotes: List<CourseNote>,
    xuexitong: XuexitongUiState,
    currentWeek: Int,
    realWeek: Int,
    termWeeks: Int,
    today: LocalDate,
    nowClock: LocalTime,
    termStart: LocalDate,
    bottomInset: Dp,
    onSelectCourse: (CourseBlock, Boolean) -> Unit,
    onClearSelection: () -> Unit,
    onJumpToWeek: (Int) -> Unit,
    onAddNoteForCourse: (String) -> Unit,
    onOpenNote: (CourseNote) -> Unit,
    onViewAllCourseNotes: () -> Unit,
    onOpenCourseTodos: () -> Unit,
    onToggleNoteDone: (CourseNote) -> Unit,
    onStartReschedule: (CourseBlock) -> Unit,
    onEditCustomCourse: (CourseBlock) -> Unit,
    onDeleteCustomCourse: (CourseBlock) -> Unit,
    onHideCourse: (CourseBlock) -> Unit,
    onEditCourseStyle: (CourseBlock) -> Unit,
) {
    if (selectedCourse == null) {
        CourseOverviewEmptyState(
            courses = courses,
            hiddenCourses = hiddenCourses,
            periodTimes = periodTimes,
            currentWeek = currentWeek,
            today = today,
            nowClock = nowClock,
            termStart = termStart,
            termWeeks = termWeeks,
            bottomInset = bottomInset,
            onSelectCourse = onSelectCourse,
            onQuickAddNote = {
                val defaultName = courses.firstOrNull { it.stableKey !in hiddenCourses }?.name ?: "通用笔记"
                onAddNoteForCourse(defaultName)
            },
        )
        return
    }

    val courseNotes = remember(allNotes, selectedCourse.name) {
        filterNotesForPane(
            notes = allNotes,
            scope = NotesScopeFilter.CURRENT_COURSE,
            selectedCourseName = selectedCourse.name,
            undoneOnly = false,
        )
    }
    val pendingCourseTasks = remember(xuexitong.tasks, xuexitong.doneTaskKeys, selectedCourse.name) {
        filterTasksForCourse(
            tasks = xuexitong.tasks,
            scope = TodoScopeFilter.CURRENT_COURSE,
            selectedCourseName = selectedCourse.name,
            doneTaskKeys = xuexitong.doneTaskKeys,
        ).count {
            it.status != TaskStatus.CLOSED &&
                it.homeworkStatus?.isCompleted != true &&
                it.homeworkStatus != HomeworkStatus.EXPIRED &&
                it.key !in xuexitong.doneTaskKeys
        }
    }
    val meta = courseMeta[selectedCourse.name]
    val typeLabel = CourseType.label(meta?.type ?: CourseType.infer(selectedCourse.name))
    val targetWeek = remember(selectedCourse, currentWeek, realWeek, termWeeks) {
        preferredWeekForCourse(selectedCourse, currentWeek, realWeek, termWeeks)
    }
    val conflictRed = if (IsDark) Color(0xFFF08A8A) else Color(0xFFD64541)

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .navigationBarsPadding()
            .padding(bottom = bottomInset),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 顶部定位/概览条
        AdaptivePair(
            leading = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(CardWhite)
                        .border(1.dp, Hairline, RoundedCornerShape(50))
                        .liquidPress(pressedScale = 0.95f, haptic = HapticType.TICK, onClick = onClearSelection)
                        .padding(horizontal = 9.dp, vertical = 4.dp),
                ) {
                    Icon(Icons.Outlined.CalendarMonth, null, Modifier.size(13.dp), tint = InkMid)
                    Spacer(Modifier.width(4.dp))
                    Text("今日/本周概览", fontSize = 11.sp, lineHeight = 14.sp, color = InkMid, fontWeight = FontWeight.Medium)
                }
            },
        ) {
            if (targetWeek != null) {
                Text(
                    "第 ${targetWeek} 周上课 · 定位 ›",
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = BrandAccentText,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(BrandGreenSoft)
                        .liquidPress(pressedScale = 0.94f, haptic = HapticType.TICK) { onJumpToWeek(targetWeek) }
                        .padding(horizontal = 9.dp, vertical = 4.dp),
                )
            }
        }

        // 重叠冲突切换条（同槽多门课时直接在右侧一键切换）
        if (conflictGroup != null && conflictGroup.hasConflict) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(if (IsDark) Color(0xFF281B1E) else Color(0xFFFFF5F5))
                    .border(1.dp, conflictRed.copy(alpha = 0.30f), RoundedCornerShape(16.dp))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(conflictRed))
                    Text(
                        "本时段有 ${conflictGroup.courses.size} 门重叠课程，点击切换",
                        fontSize = 11.5.sp,
                        lineHeight = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = conflictRed,
                    )
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    conflictGroup.courses.forEach { c ->
                        val active = c.stableKey == selectedCourse.stableKey
                        val pal = paletteMap[c.name] ?: paletteFor(c.name)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (active) BrandGreen else CardWhite)
                                .border(
                                    1.dp,
                                    if (active) BrandGreen else Hairline,
                                    RoundedCornerShape(10.dp),
                                )
                                .liquidPress(pressedScale = 0.95f, haptic = HapticType.TICK) {
                                    onSelectCourse(c, false)
                                }
                                .padding(horizontal = 9.dp, vertical = 5.dp),
                        ) {
                            Box(
                                Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(if (active) BrandOnColor else pal.dot)
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                c.name + if (c.isCustom) " (手动)" else "",
                                fontSize = 11.5.sp,
                                lineHeight = 15.sp,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                color = if (active) BrandOnColor else InkDark,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }

        // 课程头卡 + 快捷操作
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(CardWhite)
                .border(1.dp, Hairline, RoundedCornerShape(20.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .liquidPress(pressedScale = 0.94f, haptic = HapticType.TICK) {
                            onEditCourseStyle(selectedCourse)
                        },
                ) {
                    CourseMonogram(selectedCourse.name, size = 48.dp, corner = 14.dp, fontSize = 19.sp)
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .offset(x = 3.dp, y = 3.dp)
                            .size(18.dp)
                            .clip(CircleShape)
                            .background(CardWhite)
                            .border(1.dp, Hairline, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Outlined.Palette,
                            contentDescription = "自定义配色与图标",
                            tint = BrandIcon,
                            modifier = Modifier.size(11.dp),
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        selectedCourse.name,
                        fontSize = 17.sp,
                        lineHeight = 22.sp,
                        fontWeight = FontWeight.Bold,
                        color = InkDark,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "${selectedCourse.teacher.ifBlank { "教师待定" }} · ${selectedCourse.place.ifBlank { "教室待定" }}",
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        color = InkMid,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        MetaTagChip(typeLabel, BrandAccentText, BrandGreenSoft)
                        if (meta != null && meta.credits > 0.0) {
                            val creditText = if (meta.credits % 1.0 == 0.0) "${meta.credits.toInt()}学分" else "${meta.credits}学分"
                            MetaTagChip(creditText, InkMid, GlassControlColor)
                        }
                        if (meta?.isHard == true) {
                            MetaTagChip("硬核", NoticeDangerFg, NoticeDangerBg)
                        }
                        if (selectedCourse.isCustom) {
                            MetaTagChip("手动课程", NoticeBlue, NoticeBlueSoft)
                        }
                    }
                }
            }

            // 快捷操作行：记笔记 / 调停补 / 自定义编辑与删除 / 教务课程隐藏
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                QuickActionPill(
                    icon = Icons.Outlined.EditNote,
                    label = "记笔记",
                    primary = true,
                    onClick = { onAddNoteForCourse(selectedCourse.name) },
                )
                QuickActionPill(
                    icon = Icons.Outlined.SwapHoriz,
                    label = "调停补",
                    onClick = { onStartReschedule(selectedCourse) },
                )
                QuickActionPill(
                    icon = Icons.Outlined.Palette,
                    label = "配色图标",
                    onClick = { onEditCourseStyle(selectedCourse) },
                )
                if (selectedCourse.isCustom) {
                    QuickActionPill(
                        icon = Icons.Outlined.Edit,
                        label = "编辑",
                        onClick = { onEditCustomCourse(selectedCourse) },
                    )
                    QuickActionPill(
                        icon = Icons.Outlined.DeleteOutline,
                        label = "删除",
                        danger = true,
                        onClick = { onDeleteCustomCourse(selectedCourse) },
                    )
                } else {
                    QuickActionPill(
                        icon = Icons.Outlined.VisibilityOff,
                        label = "隐藏",
                        onClick = { onHideCourse(selectedCourse) },
                    )
                }
            }

            HorizontalDivider(thickness = 0.6.dp, color = Hairline)

            // 课程详细属性
            Column {
                val dayLabel = SCHEDULE_DAY_NAMES[(selectedCourse.dayOfWeek - 1).coerceIn(0, 6)]
                DetailInfoRow(
                    Icons.Outlined.Schedule,
                    "时间",
                    "$dayLabel ${periodRangeText(periodTimes, selectedCourse.startPeriod, selectedCourse.endPeriod)}（${periodSpanText(selectedCourse.startPeriod, selectedCourse.endPeriod)}）",
                )
                DetailInfoRow(
                    Icons.AutoMirrored.Outlined.Notes,
                    "周次",
                    selectedCourse.weeksText.ifBlank { formatWeeksSummary(selectedCourse.weeks) },
                )
                DetailInfoRow(Icons.Outlined.LocationOn, "地点", selectedCourse.place.ifBlank { "—" })
                ClassroomDirections(selectedCourse.place, selectedCourse.campus)
                DetailInfoRow(Icons.Outlined.Person, "教师", selectedCourse.teacher.ifBlank { "—" })
                if (selectedCourse.campus.isNotBlank()) {
                    DetailInfoRow(Icons.Outlined.LocationCity, "校区", selectedCourse.campus)
                }
                if (selectedCourse.className.isNotBlank()) {
                    DetailInfoRow(Icons.Outlined.School, "教学班", selectedCourse.className)
                }
            }
        }

        // 学习通本课待办快捷跳转提示
        if (pendingCourseTasks > 0) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(NoticeBlueSoft)
                    .border(1.dp, NoticeBlue.copy(alpha = 0.25f), RoundedCornerShape(14.dp))
                    .liquidPress(pressedScale = 0.98f, haptic = HapticType.TICK, onClick = onOpenCourseTodos)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.NotificationsNone, null, Modifier.size(16.dp), tint = NoticeBlue)
                Spacer(Modifier.width(8.dp))
                Text(
                    "本课有 $pendingCourseTasks 项学习通待办",
                    fontSize = 12.5.sp,
                    lineHeight = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = NoticeBlue,
                    modifier = Modifier.weight(1f),
                )
                Text("查看 ›", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = NoticeBlue)
            }
        }

        // 课程关联笔记区（直接复用 CourseNotesSection）
        CourseNotesSection(
            notes = courseNotes,
            onAdd = { onAddNoteForCourse(selectedCourse.name) },
            onOpen = onOpenNote,
            onToggleDone = onToggleNoteDone,
            onViewAll = onViewAllCourseNotes,
        )
    }
}

@Composable
private fun CourseOverviewEmptyState(
    courses: List<CourseBlock>,
    hiddenCourses: Set<String>,
    periodTimes: List<PeriodTime>,
    currentWeek: Int,
    today: LocalDate,
    nowClock: LocalTime,
    termStart: LocalDate,
    termWeeks: Int,
    bottomInset: Dp,
    onSelectCourse: (CourseBlock, Boolean) -> Unit,
    onQuickAddNote: () -> Unit,
) {
    val todayCourses = remember(courses, hiddenCourses, today, termStart, termWeeks) {
        todayCoursesForOverview(courses, hiddenCourses, today, termStart, termWeeks)
    }
    val weekCourses = remember(courses, hiddenCourses, currentWeek) {
        weekCoursesSorted(courses, hiddenCourses, currentWeek)
    }
    val realWeek = remember(termStart, today) { TermCalculator.weekOf(termStart, today) }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .navigationBarsPadding()
            .padding(bottom = bottomInset),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 今日课程快速选择卡
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(CardWhite)
                .border(1.dp, Hairline, RoundedCornerShape(20.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FlowRow(
                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "今日课程",
                        fontSize = 15.sp,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight.Bold,
                        color = InkDark,
                    )
                    Text(
                        "${SCHEDULE_DAY_NAMES[(today.dayOfWeek.value - 1).coerceIn(0, 6)]} · ${today.monthValue}/${today.dayOfMonth}",
                        fontSize = 11.5.sp,
                        color = InkGray,
                    )
                }
                Text(
                    "+ 记一笔",
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = BrandOnColor,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(BrandGreen)
                        .liquidPress(pressedScale = 0.94f, onClick = onQuickAddNote)
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }

            if (todayCourses.isEmpty()) {
                Text(
                    "今天没有排课，点击左侧课表任意课程即可查看详情与笔记。",
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                    color = InkGray,
                )
            } else {
                todayCourses.forEach { c ->
                    val st = periodTimes.getOrNull(c.startPeriod - 1)?.let { LocalTime.of(it.startHour, it.startMinute) }
                    val en = periodTimes.getOrNull(c.endPeriod - 1)?.let { LocalTime.of(it.endHour, it.endMinute) }
                    val tag = when {
                        st != null && en != null && !nowClock.isBefore(st) && !nowClock.isAfter(en) -> "上课中"
                        st != null && nowClock.isBefore(st) -> "待上课"
                        else -> null
                    }
                    OverviewCoursePickRow(
                        course = c,
                        subtitle = "${periodRangeText(periodTimes, c.startPeriod, c.endPeriod)} · ${c.place.ifBlank { "教室待定" }}",
                        statusTag = tag,
                        onClick = { onSelectCourse(c, currentWeek != realWeek) },
                    )
                }
            }
        }

        // 本周课程快速选择（方便今日无课或切换周次时一键定位）
        if (weekCourses.isNotEmpty() && (todayCourses.isEmpty() || currentWeek != realWeek)) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(CardWhite)
                    .border(1.dp, Hairline, RoundedCornerShape(20.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    "第 $currentWeek 周课程（${weekCourses.size}）",
                    fontSize = 14.sp,
                    lineHeight = 19.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = InkDark,
                )
                weekCourses.take(8).forEach { c ->
                    val day = SCHEDULE_DAY_NAMES[(c.dayOfWeek - 1).coerceIn(0, 6)]
                    OverviewCoursePickRow(
                        course = c,
                        subtitle = "$day ${periodSpanText(c.startPeriod, c.endPeriod)} · ${c.place.ifBlank { "教室待定" }}",
                        statusTag = null,
                        onClick = { onSelectCourse(c, false) },
                    )
                }
            }
        }
    }
}

@Composable
private fun OverviewCoursePickRow(
    course: CourseBlock,
    subtitle: String,
    statusTag: String?,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(GlassControlColor)
            .border(1.dp, GlassEdge, RoundedCornerShape(14.dp))
            .liquidPress(pressedScale = 0.98f, haptic = HapticType.TICK, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CourseMonogram(course.name, size = 34.dp, corner = 10.dp, fontSize = 14.sp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    course.name,
                    fontSize = 13.5.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = InkDark,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (statusTag != null) {
                    Spacer(Modifier.width(6.dp))
                    MetaTagChip(
                        statusTag,
                        if (statusTag == "上课中") BrandOnColor else BrandAccentText,
                        if (statusTag == "上课中") BrandGreen else BrandGreenSoft,
                    )
                }
            }
            Spacer(Modifier.height(2.dp))
            Text(
                subtitle,
                fontSize = 11.5.sp,
                lineHeight = 15.sp,
                color = InkMid,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(Icons.Outlined.ChevronRight, null, Modifier.size(16.dp), tint = InkGray)
    }
}

// ---------------------------------------------------------------- Tab 2：笔记（内联查看 + 内联编辑）

@Composable
private fun NotesTabContent(
    selectedCourse: CourseBlock?,
    courses: List<CourseBlock>,
    hiddenCourses: Set<String>,
    allNotes: List<CourseNote>,
    scope: NotesScopeFilter,
    onScopeChange: (NotesScopeFilter) -> Unit,
    undoneOnly: Boolean,
    onUndoneOnlyChange: (Boolean) -> Unit,
    mode: SideNoteMode,
    activeNoteId: String?,
    editCourseName: String,
    editInitialKind: NoteKind,
    bottomInset: Dp,
    onModeChange: (SideNoteMode, noteId: String?, courseName: String, initialKind: NoteKind) -> Unit,
    onSelectCourseByName: (String) -> Unit,
    onSaveNote: (CourseNote) -> Unit,
    onDeleteNote: (String) -> Unit,
    onToggleNoteDone: (CourseNote) -> Unit,
    onImportImage: suspend (ByteArray) -> String?,
) {
    val availableCourseNames = remember(courses, hiddenCourses) {
        courses.filter { it.stableKey !in hiddenCourses }.map { it.name }.distinct()
    }

    when (mode) {
        SideNoteMode.VIEW -> {
            val live = remember(allNotes, activeNoteId) { allNotes.firstOrNull { it.id == activeNoteId } }
            if (live == null) {
                LaunchedEffect(activeNoteId) {
                    onModeChange(SideNoteMode.LIST, null, editCourseName, NoteKind.NOTE)
                }
                return
            }
            NoteViewContent(
                courseName = live.course,
                note = live,
                onEdit = { onModeChange(SideNoteMode.EDIT, live.id, live.course, live.kind) },
                onDelete = {
                    onDeleteNote(live.id)
                    onModeChange(SideNoteMode.LIST, null, live.course, NoteKind.NOTE)
                },
                onBack = { onModeChange(SideNoteMode.LIST, null, live.course, NoteKind.NOTE) },
                onToggleDone = { onToggleNoteDone(live) },
                onCourseClick = { onSelectCourseByName(live.course) },
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp, vertical = 12.dp)
                    .navigationBarsPadding()
                    .padding(bottom = bottomInset),
            )
            return
        }

        SideNoteMode.EDIT -> {
            val existing = remember(allNotes, activeNoteId) {
                activeNoteId?.let { id -> allNotes.firstOrNull { it.id == id } }
            }
            val targetCourse = editCourseName.ifBlank {
                existing?.course
                    ?: selectedCourse?.name
                    ?: availableCourseNames.firstOrNull()
                    ?: "通用笔记"
            }
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp, vertical = 12.dp)
                    .navigationBarsPadding()
                    .padding(bottom = bottomInset),
            ) {
                // 新建笔记且课表有课程时，允许在编辑区顶部快速切换归属课程
                if (existing == null && availableCourseNames.size > 1) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(bottom = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("课程:", fontSize = 11.sp, color = InkGray)
                        availableCourseNames.forEach { name ->
                            val picked = name == targetCourse
                            SideFilterChip(
                                label = NoticeFormat.shortCourse(name),
                                selected = picked,
                                onClick = {
                                    onModeChange(SideNoteMode.EDIT, null, name, editInitialKind)
                                    onSelectCourseByName(name)
                                },
                            )
                        }
                    }
                }
                NoteEditorContent(
                    courseName = targetCourse,
                    existing = existing,
                    initialKind = editInitialKind,
                    onCancel = { onModeChange(SideNoteMode.LIST, null, targetCourse, NoteKind.NOTE) },
                    onSave = { saved ->
                        onSaveNote(saved)
                        onModeChange(SideNoteMode.LIST, null, saved.course, NoteKind.NOTE)
                    },
                    onDelete = { id ->
                        onDeleteNote(id)
                        onModeChange(SideNoteMode.LIST, null, targetCourse, NoteKind.NOTE)
                    },
                    onImportImage = onImportImage,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            return
        }

        SideNoteMode.LIST -> Unit
    }

    val effectiveScope = if (selectedCourse == null) NotesScopeFilter.ALL_COURSES else scope
    val filtered = remember(allNotes, effectiveScope, selectedCourse?.name, undoneOnly) {
        filterNotesForPane(
            notes = allNotes,
            scope = effectiveScope,
            selectedCourseName = selectedCourse?.name,
            undoneOnly = undoneOnly,
        )
    }

    Column(Modifier.fillMaxSize()) {
        // 筛选条 + 新建按钮
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (selectedCourse != null) {
                    SideFilterChip(
                        label = NoticeFormat.shortCourse(selectedCourse.name).take(8),
                        selected = effectiveScope == NotesScopeFilter.CURRENT_COURSE,
                        onClick = { onScopeChange(NotesScopeFilter.CURRENT_COURSE) },
                    )
                }
                SideFilterChip(
                    label = NotesScopeFilter.ALL_COURSES.label,
                    selected = effectiveScope == NotesScopeFilter.ALL_COURSES,
                    onClick = { onScopeChange(NotesScopeFilter.ALL_COURSES) },
                )
                SideFilterChip(
                    label = "未完成",
                    selected = undoneOnly,
                    onClick = { onUndoneOnlyChange(!undoneOnly) },
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(BrandGreen)
                    .liquidPress(pressedScale = 0.94f, haptic = HapticType.CONFIRM) {
                        val defaultName = selectedCourse?.name ?: availableCourseNames.firstOrNull() ?: "通用笔记"
                        onModeChange(SideNoteMode.EDIT, null, defaultName, NoteKind.NOTE)
                    }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Icon(Icons.Filled.Add, null, Modifier.size(14.dp), tint = BrandOnColor)
                Spacer(Modifier.width(3.dp))
                Text(
                    "新建",
                    fontSize = 12.sp,
                    lineHeight = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = BrandOnColor,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }

        if (filtered.isEmpty()) {
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        if (undoneOnly) "没有未完成的笔记"
                        else if (effectiveScope == NotesScopeFilter.CURRENT_COURSE && selectedCourse != null)
                            "《${NoticeFormat.shortCourse(selectedCourse.name)}》还没有笔记"
                        else "还没有课程笔记",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = InkMid,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "看左侧课表同时可在右侧随手记作业、课堂笔记与考点",
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        color = InkGray,
                    )
                    Spacer(Modifier.height(14.dp))
                    Text(
                        "+ 新建笔记",
                        fontSize = 12.5.sp,
                        lineHeight = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = BrandOnColor,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(BrandGreen)
                            .liquidPress(pressedScale = 0.94f) {
                                val defaultName = selectedCourse?.name ?: availableCourseNames.firstOrNull() ?: "通用笔记"
                                onModeChange(SideNoteMode.EDIT, null, defaultName, NoteKind.NOTE)
                            }
                            .padding(horizontal = 14.dp, vertical = 7.dp),
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(
                    start = 14.dp,
                    end = 14.dp,
                    top = 2.dp,
                    bottom = bottomInset + 16.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(filtered, key = { it.id }) { note ->
                    val showCoursePill = effectiveScope == NotesScopeFilter.ALL_COURSES
                    NoteRow(
                        note = note,
                        onOpen = { onModeChange(SideNoteMode.VIEW, note.id, note.course, note.kind) },
                        onToggleDone = { onToggleNoteDone(note) },
                        courseBadge = if (showCoursePill) NoticeFormat.shortCourse(note.course) else null,
                        onCourseClick = if (showCoursePill) {
                            { onSelectCourseByName(note.course) }
                        } else null,
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------- Tab 3：待办

@Composable
private fun TodoTabContent(
    selectedCourse: CourseBlock?,
    courses: List<CourseBlock>,
    hiddenCourses: Set<String>,
    allNotes: List<CourseNote>,
    xuexitong: XuexitongUiState,
    nowMillis: Long,
    scope: TodoScopeFilter,
    onScopeChange: (TodoScopeFilter) -> Unit,
    bottomInset: Dp,
    onToggleNoteDone: (CourseNote) -> Unit,
    onOpenNoteInTab: (CourseNote) -> Unit,
    onQuickAddHomeworkNote: (String) -> Unit,
    onSelectCourseByName: (String) -> Unit,
    onRefreshXuexitong: () -> Unit,
    onConnectXuexitong: () -> Unit,
    onOpenNoticeCenter: () -> Unit,
    onOpenChaoxing: () -> Unit,
    onTaskDone: (String, Boolean) -> Unit,
    onApplyChange: (ScheduleChange) -> Unit,
    onOpenTaskDetail: (title: String, url: String) -> Unit,
) {
    val effectiveScope = if (selectedCourse == null) TodoScopeFilter.ALL else scope
    val todoNotes = remember(allNotes, effectiveScope, selectedCourse?.name) {
        filterTodoNotes(allNotes, effectiveScope, selectedCourse?.name)
    }
    val visibleTasks = remember(xuexitong.tasks, xuexitong.doneTaskKeys, effectiveScope, selectedCourse?.name) {
        filterTasksForCourse(xuexitong.tasks, effectiveScope, selectedCourse?.name, xuexitong.doneTaskKeys)
    }
    val visibleChanges = remember(xuexitong.changes, effectiveScope, selectedCourse?.name) {
        filterChangesForCourse(xuexitong.changes, effectiveScope, selectedCourse?.name)
    }
    val defaultCourseName = remember(selectedCourse, courses, hiddenCourses) {
        selectedCourse?.name
            ?: courses.firstOrNull { it.stableKey !in hiddenCourses }?.name
            ?: "通用笔记"
    }

    Column(Modifier.fillMaxSize()) {
        // 顶部筛选 + 学习通刷新 / 完整通知中心入口
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SideFilterChip(
                    label = TodoScopeFilter.ALL.label,
                    selected = effectiveScope == TodoScopeFilter.ALL,
                    onClick = { onScopeChange(TodoScopeFilter.ALL) },
                )
                if (selectedCourse != null) {
                    SideFilterChip(
                        label = NoticeFormat.shortCourse(selectedCourse.name).take(8),
                        selected = effectiveScope == TodoScopeFilter.CURRENT_COURSE,
                        onClick = { onScopeChange(TodoScopeFilter.CURRENT_COURSE) },
                    )
                }
            }
            if (xuexitong.loggedIn) {
                Icon(
                    Icons.Outlined.Refresh,
                    "刷新学习通",
                    tint = if (xuexitong.busy) BrandAccentText else InkMid,
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(CardWhite)
                        .border(1.dp, Hairline, CircleShape)
                        .liquidPress(enabled = !xuexitong.busy, pressedScale = 0.92f, onClick = onRefreshXuexitong)
                        .padding(6.dp),
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(CardWhite)
                    .border(1.dp, Hairline, RoundedCornerShape(50))
                    .liquidPress(pressedScale = 0.95f, onClick = onOpenNoticeCenter)
                    .padding(horizontal = 9.dp, vertical = 5.dp),
            ) {
                Text(
                    "通知中心",
                    fontSize = 11.5.sp,
                    lineHeight = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = BrandAccentText,
                    maxLines = 1,
                    softWrap = false,
                )
                Spacer(Modifier.width(2.dp))
                Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, Modifier.size(12.dp), tint = BrandAccentText)
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(
                start = 14.dp,
                end = 14.dp,
                top = 2.dp,
                bottom = bottomInset + 16.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // ── Section A：课程待办笔记
            item(key = "section-notes-header") {
                Row(
                    Modifier.fillMaxWidth().padding(top = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FlowRow(
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "课程待办笔记",
                            fontSize = 13.5.sp,
                            lineHeight = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = InkDark,
                        )
                        if (todoNotes.isNotEmpty()) {
                            MetaTagChip("${todoNotes.size}", BrandAccentText, BrandGreenSoft)
                        }
                    }
                    Text(
                        "+ 记作业",
                        fontSize = 11.5.sp,
                        lineHeight = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = BrandAccentText,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .liquidPress(pressedScale = 0.94f) { onQuickAddHomeworkNote(defaultCourseName) }
                            .padding(horizontal = 6.dp, vertical = 3.dp),
                    )
                }
            }

            if (todoNotes.isEmpty()) {
                item(key = "section-notes-empty") {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(CardWhite)
                            .border(1.dp, Hairline, RoundedCornerShape(14.dp))
                            .padding(horizontal = 12.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Outlined.CheckCircle, null, Modifier.size(16.dp), tint = BrandIcon)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            if (effectiveScope == TodoScopeFilter.CURRENT_COURSE && selectedCourse != null)
                                "当前课程暂无未完成笔记"
                            else "课程待办笔记已全部完成",
                            fontSize = 12.sp,
                            color = InkGray,
                        )
                    }
                }
            } else {
                items(todoNotes, key = { "todo-note-${it.id}" }) { note ->
                    NoteRow(
                        note = note,
                        onOpen = { onOpenNoteInTab(note) },
                        onToggleDone = { onToggleNoteDone(note) },
                        courseBadge = NoticeFormat.shortCourse(note.course),
                        onCourseClick = { onSelectCourseByName(note.course) },
                    )
                }
            }

            // ── Section B：学习通待办与异动
            item(key = "section-xxt-header") {
                Row(
                    Modifier.fillMaxWidth().padding(top = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FlowRow(
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "学习通待办与异动",
                            fontSize = 13.5.sp,
                            lineHeight = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = InkDark,
                        )
                        val xxtPending = visibleTasks.count {
                            it.status != TaskStatus.CLOSED &&
                                it.homeworkStatus?.isCompleted != true &&
                                it.homeworkStatus != HomeworkStatus.EXPIRED &&
                                it.key !in xuexitong.doneTaskKeys
                        } + visibleChanges.size
                        if (xxtPending > 0) {
                            MetaTagChip("$xxtPending", NoticeBlue, NoticeBlueSoft)
                        }
                    }
                    if (xuexitong.loggedIn && xuexitong.lastFetchAt > 0L) {
                        Text(
                            if (xuexitong.busy) "抓取中…" else NoticeFormat.fetchAge(xuexitong.lastFetchAt),
                            fontSize = 11.sp,
                            color = InkGray,
                        )
                    }
                }
            }

            if (!xuexitong.loggedIn) {
                item(key = "section-xxt-connect") {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(CardWhite)
                            .border(1.dp, Hairline, RoundedCornerShape(16.dp))
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            "连接学习通，自动聚合作业、考试与调课通知",
                            fontSize = 12.5.sp,
                            lineHeight = 18.sp,
                            color = InkMid,
                        )
                        Text(
                            "连接学习通",
                            fontSize = 12.5.sp,
                            lineHeight = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = BrandOnColor,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(BrandGreen)
                                .liquidPress(pressedScale = 0.94f, onClick = onConnectXuexitong)
                                .padding(horizontal = 14.dp, vertical = 7.dp),
                        )
                    }
                }
            } else {
                if (xuexitong.sessionExpired) {
                    item(key = "section-xxt-expired") {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(NoticeDangerBg)
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "学习通登录已失效",
                                color = NoticeDangerFg,
                                fontSize = 11.5.sp,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                "重新登录",
                                color = NoticeBlue,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .liquidPress(pressedScale = 0.94f, onClick = onConnectXuexitong)
                                    .padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        }
                    }
                }

                if (visibleChanges.isNotEmpty()) {
                    items(visibleChanges, key = { "side-change-${it.noticeId}" }) { change ->
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            val matched = remember(change.courseName, courses, hiddenCourses) {
                                matchCourseNameForLink(change.courseName, courses, hiddenCourses)
                            }
                            if (matched != null && matched.stableKey != selectedCourse?.stableKey) {
                                CourseLocateStrip(
                                    courseName = matched.name,
                                    onClick = { onSelectCourseByName(matched.name) },
                                )
                            }
                            ChangeCard(
                                change = change,
                                onApply = { onApplyChange(change) },
                                onOpenChaoxing = onOpenChaoxing,
                            )
                        }
                    }
                }

                if (visibleTasks.isNotEmpty()) {
                    items(visibleTasks, key = { "side-task-${it.key}" }) { task ->
                        val done = task.key in xuexitong.doneTaskKeys
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            val matched = remember(task.courseName, courses, hiddenCourses) {
                                matchCourseNameForLink(task.courseName, courses, hiddenCourses)
                            }
                            if (matched != null && matched.stableKey != selectedCourse?.stableKey) {
                                CourseLocateStrip(
                                    courseName = matched.name,
                                    onClick = { onSelectCourseByName(matched.name) },
                                )
                            }
                            TaskCard(
                                task = task,
                                courses = courses,
                                now = nowMillis,
                                done = done,
                                onOpenChaoxing = onOpenChaoxing,
                                onToggleDone = { onTaskDone(task.key, !done) },
                                onOpenDetail = onOpenTaskDetail,
                            )
                        }
                    }
                }

                if (visibleChanges.isEmpty() && visibleTasks.isEmpty()) {
                    item(key = "section-xxt-empty") {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(CardWhite)
                                .border(1.dp, Hairline, RoundedCornerShape(14.dp))
                                .padding(horizontal = 12.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Outlined.CheckCircle, null, Modifier.size(16.dp), tint = BrandIcon)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                if (effectiveScope == TodoScopeFilter.CURRENT_COURSE && selectedCourse != null)
                                    "本课暂无学习通待办或调课通知"
                                else "暂无学习通待办与异动",
                                fontSize = 12.sp,
                                color = InkGray,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                "查看全部通知 ›",
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = BrandAccentText,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .liquidPress(pressedScale = 0.94f, onClick = onOpenNoticeCenter)
                                    .padding(horizontal = 4.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- 小型通用组件

@Composable
private fun CourseLocateStrip(courseName: String, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(BrandGreenSoft)
            .liquidPress(pressedScale = 0.95f, haptic = HapticType.TICK, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Icon(Icons.Outlined.LocationOn, null, Modifier.size(12.dp), tint = BrandAccentText)
        Spacer(Modifier.width(3.dp))
        Text(
            "定位到课表：${NoticeFormat.shortCourse(courseName)}",
            fontSize = 10.5.sp,
            lineHeight = 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = BrandAccentText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SideFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Text(
        label,
        fontSize = 11.5.sp,
        lineHeight = 15.sp,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        color = if (selected) BrandOnColor else InkMid,
        maxLines = 1,
        softWrap = false,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(if (selected) BrandGreen else CardWhite)
            .border(1.dp, if (selected) BrandGreen else Hairline, RoundedCornerShape(50))
            .liquidPress(pressedScale = 0.95f, haptic = HapticType.TICK, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
    )
}

@Composable
private fun MetaTagChip(text: String, fg: Color, bg: Color) {
    Text(
        text,
        fontSize = 10.5.sp,
        lineHeight = 14.sp,
        fontWeight = FontWeight.SemiBold,
        color = fg,
        maxLines = 1,
        softWrap = false,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

@Composable
private fun QuickActionPill(
    icon: ImageVector,
    label: String,
    primary: Boolean = false,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    val dangerFg = if (IsDark) Color(0xFFF08A8A) else Color(0xFFD64541)
    val dangerBg = if (IsDark) Color(0xFF361D20) else Color(0xFFFFF1F2)
    val bg = when {
        primary -> BrandGreen
        danger -> dangerBg
        else -> GlassControlColor
    }
    val fg = when {
        primary -> BrandOnColor
        danger -> dangerFg
        else -> InkDark
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .then(if (!primary && !danger) Modifier.border(1.dp, Hairline, RoundedCornerShape(10.dp)) else Modifier)
            .liquidPress(
                pressedScale = 0.95f,
                haptic = if (danger) HapticType.REJECT else HapticType.TAP,
                onClick = onClick,
            )
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Icon(icon, null, Modifier.size(14.dp), tint = fg)
        Spacer(Modifier.width(4.dp))
        Text(
            label,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            fontWeight = FontWeight.SemiBold,
            color = fg,
            maxLines = 1,
            softWrap = false,
        )
    }
}
