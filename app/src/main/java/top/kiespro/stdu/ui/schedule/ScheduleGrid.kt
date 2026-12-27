package top.kiespro.stdu.ui.schedule

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.kiespro.stdu.data.model.CourseBlock
import top.kiespro.stdu.data.model.PeriodTime
import top.kiespro.stdu.ui.glass.HapticType
import top.kiespro.stdu.ui.glass.liquidPress
import top.kiespro.stdu.ui.theme.*
import java.time.LocalDate
import java.time.LocalTime

private val DAY_CHARS = listOf("一", "二", "三", "四", "五", "六", "日")
private val MONTH_EN = listOf(
    "JAN", "FEB", "MAR", "APR", "MAY", "JUN", "JUL", "AUG", "SEP", "OCT", "NOV", "DEC"
)

private val RowHeight = 64.dp

/** 供排课面板把课表滚到当前草稿时段用（网格行高 + 表头高度） */
internal val ScheduleRowHeight = RowHeight
private val LeftColumnWidth = 58.dp
/** 横轴（表头）行高：配合表头文字的显式 lineHeight 收紧，由原 60dp 降到 46dp */
private val HeaderHeight = 46.dp
internal val ScheduleHeaderHeight = HeaderHeight

/** 今日强调（示例图的暖红） */
private val TodayAccent: Color
    get() = if (IsDark) Color(0xFFF08A8A) else Color(0xFFD95F5F)

/** 当前时刻红线指示色（与今日强调同色系，跨粉红课程卡时保持清晰辨识度） */
private val TimeIndicatorRed: Color
    get() = if (IsDark) Color(0xFFFF6B6B) else Color(0xFFE5484D)

/** 当日列极浅暖色底，强化今日列纵向归属 */
private val TodayColumnTint: Color
    get() = TodayAccent.copy(alpha = if (IsDark) 0.06f else 0.035f)

internal enum class TimeIndicatorZone {
    BEFORE_FIRST,
    IN_PERIOD,
    IN_BREAK,
    AFTER_LAST,
}

internal data class CurrentTimeIndicator(
    /** 以单节行高为单位的纵向位置（0f = 第 1 节顶部，N = 第 N 节底部） */
    val rowPosition: Float,
    val zone: TimeIndicatorZone,
    /** 当前所处 1-based 节次；课间、开课前、放学后为 null */
    val activePeriod: Int?,
)

internal fun resolveTodayColumnIndex(
    shownDays: IntRange,
    weekStart: LocalDate,
    today: LocalDate?,
): Int? {
    if (today == null) return null
    return shownDays.indexOfFirst { day ->
        weekStart.plusDays((day - 1).toLong()) == today
    }.takeIf { it >= 0 }
}

/**
 * 将当前时刻映射到非均匀节次网格的纵向行位置：
 * - 节次内：按起止秒数线性插值，实时反映本节已过比例；
 * - 课间 / 午休 / 晚休：停靠在上一节与下一节交界线；
 * - 首节前 / 末节后：分别停靠在首节顶部与末节底部。
 */
internal fun calculateCurrentTimeIndicator(
    now: LocalTime,
    periodTimes: List<PeriodTime>,
    maxPeriod: Int,
): CurrentTimeIndicator? {
    if (periodTimes.isEmpty() || maxPeriod <= 0) return null
    val timedCount = minOf(periodTimes.size, maxPeriod)
    val slots = ArrayList<Triple<Int, Int, Int>>(timedCount)
    for (index in 0 until timedCount) {
        val pt = periodTimes[index]
        val startSec = pt.startHour * 3600 + pt.startMinute * 60
        val endSec = pt.endHour * 3600 + pt.endMinute * 60
        if (startSec >= 0 && endSec > startSec) {
            slots.add(Triple(index, startSec, endSec))
        }
    }
    if (slots.isEmpty()) return null

    val nowSec = now.toSecondOfDay()
    val first = slots.first()
    if (nowSec < first.second) {
        return CurrentTimeIndicator(
            rowPosition = first.first.toFloat(),
            zone = TimeIndicatorZone.BEFORE_FIRST,
            activePeriod = null,
        )
    }

    for (i in slots.indices) {
        val (rowIndex, startSec, endSec) = slots[i]
        if (nowSec < startSec) {
            val prevEndRow = slots[i - 1].first + 1
            return CurrentTimeIndicator(
                rowPosition = (prevEndRow + rowIndex) / 2f,
                zone = TimeIndicatorZone.IN_BREAK,
                activePeriod = null,
            )
        }
        if (nowSec < endSec) {
            val fraction = (nowSec - startSec).toFloat() / (endSec - startSec).toFloat()
            return CurrentTimeIndicator(
                rowPosition = rowIndex + fraction,
                zone = TimeIndicatorZone.IN_PERIOD,
                activePeriod = rowIndex + 1,
            )
        }
    }

    val last = slots.last()
    return CurrentTimeIndicator(
        rowPosition = (last.first + 1).toFloat(),
        zone = TimeIndicatorZone.AFTER_LAST,
        activePeriod = null,
    )
}

/** 白色网格底 + 浅灰网格线 */
private val GridBg: Color
    get() = if (IsDark) Color(0xFF1B1B20) else Color.White
private val GridLine: Color
    get() = if (IsDark) Color.White.copy(alpha = 0.08f) else Color(0xFFF1F1F3)

/**
 * 二维网格（对照参考图）：
 * - 交叉角：月份（数字 + 英文缩写），强调色
 * - 横轴：单字星期 + 日期 + 圆点；周六/周日使用强调色；今日为“今” + 暖红点
 * - 纵轴：无底色，大节次号 + 紧凑起止时间
 * - 白色网格底 + 浅灰网格线；课程为马卡龙色块，教师/教室沉底浅色遮罩内居中
 */
@Composable
fun ScheduleGrid(
    weekCourses: List<CourseBlock>,
    weekStart: LocalDate,
    today: LocalDate?,
    periodTimes: List<PeriodTime>,
    nowTime: LocalTime? = null,
    paletteMap: Map<String, CoursePalette> = emptyMap(),
    showWeekend: Boolean = true,
    draft: GridDraft? = null,
    selectedCourseKey: String? = null,
    onSlotClick: (ScheduleSlotGroup) -> Unit,
    modifier: Modifier = Modifier,
) {
    // 只由设置决定：勾选“显示周六 / 周日”就恒显示 7 列（即使当周末没课），
    // 避免列数随周次忽宽忽窄、也避免开关看起来“失灵”。
    val shownDays = if (showWeekend) 1..7 else 1..5
    // 始终展示完整的一天作息节次（校本部 13 节 / 龙山校区 11 节），即使晚上无课也保留剩余时段网格
    val maxPeriod = maxOf(
        8,
        periodTimes.size,
        weekCourses.maxOfOrNull { it.endPeriod } ?: 0,
        draft?.slots?.maxOfOrNull { it.end } ?: 0,
    )
    val narrow = shownDays.last > 5
    val headerBg = if (IsDark) Color(0xFF1C1C20) else Color.White
    val weekendColor = BrandIcon
    val dayGroups = remember(weekCourses) {
        weekCourses.groupBy { it.dayOfWeek }.mapValues { (_, list) -> groupDayConflicts(list) }
    }
    val todayColumnIndex = remember(shownDays, weekStart, today) {
        resolveTodayColumnIndex(shownDays, weekStart, today)
    }
    val timeIndicator = remember(todayColumnIndex, nowTime, periodTimes, maxPeriod) {
        if (todayColumnIndex == null || nowTime == null) null
        else calculateCurrentTimeIndicator(nowTime, periodTimes, maxPeriod)
    }

    Column(modifier) {
        // ---- 横轴：交叉角月份（强调色）+ 单字星期 + 日期 + 圆点 ----
        Row(
            Modifier
                .fillMaxWidth()
                .height(HeaderHeight)
                .background(headerBg)
        ) {
            Box(
                Modifier
                    .width(LeftColumnWidth)
                    .fillMaxHeight(),
                // 月份始终居中于两轴交点
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        "${weekStart.monthValue}",
                        fontSize = 20.sp,
                        lineHeight = 21.sp,
                        fontWeight = FontWeight.Bold,
                        color = BrandIcon,
                    )
                    Text(
                        MONTH_EN[weekStart.monthValue - 1],
                        fontSize = 8.sp,
                        lineHeight = 10.sp,
                        letterSpacing = 1.sp,
                        color = BrandIcon.copy(alpha = 0.65f),
                    )
                }
            }
            shownDays.forEach { day ->
                val date = weekStart.plusDays((day - 1).toLong())
                val isToday = today != null && today == date
                val isWeekend = day >= 6
                val dayColor = when {
                    isToday -> TodayAccent
                    isWeekend -> weekendColor
                    else -> InkMid
                }
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            if (isToday) "今" else DAY_CHARS[day - 1],
                            // 横轴字号：14.3sp 调小 20% → 11.44sp
                            fontSize = 11.44.sp,
                            lineHeight = 13.sp,
                            fontWeight = if (isToday || isWeekend) FontWeight.SemiBold else FontWeight.Medium,
                            color = dayColor,
                        )
                        Text(
                            "${date.dayOfMonth}",
                            // 横轴字号：10.4sp 调小 20% → 8.32sp
                            fontSize = 8.32.sp,
                            lineHeight = 10.sp,
                            color = when {
                                isToday -> TodayAccent
                                isWeekend -> weekendColor.copy(alpha = 0.75f)
                                else -> InkGray
                            },
                        )
                        Spacer(Modifier.height(2.dp))
                        Box(
                            Modifier
                                .size(3.dp)
                                .clip(CircleShape)
                                .background(
                                    when {
                                        isToday -> TodayAccent
                                        else -> InkGray.copy(alpha = 0.35f)
                                    }
                                )
                        )
                    }
                }
            }
        }

        // ---- 主体：时间轴（无底色）+ 白色网格 ----
        Box(
            Modifier
                .fillMaxWidth()
                .height(RowHeight * maxPeriod)
        ) {
            Row(Modifier.fillMaxSize()) {
                Column(
                    Modifier
                        .width(LeftColumnWidth)
                        .fillMaxHeight()
                ) {
                    for (p in 1..maxPeriod) {
                        val pt = periodTimes.getOrNull(p - 1)
                        val isCurrentPeriod = timeIndicator?.activePeriod == p
                        Box(
                            Modifier.fillMaxWidth().height(RowHeight),
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                // 节次号：主信息
                                Text(
                                    "$p",
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isCurrentPeriod) TimeIndicatorRed else InkDark,
                                )
                                Spacer(Modifier.height(1.dp))
                                // 上课 / 下课时间紧凑排列
                                Text(
                                    pt?.startText() ?: " ",
                                    fontSize = 9.sp,
                                    lineHeight = 10.sp,
                                    color = if (isCurrentPeriod) TimeIndicatorRed.copy(alpha = 0.85f) else InkMid,
                                )
                                Text(
                                    pt?.endText() ?: " ",
                                    fontSize = 9.sp,
                                    lineHeight = 10.sp,
                                    color = if (isCurrentPeriod) TimeIndicatorRed.copy(alpha = 0.72f) else InkGray,
                                )
                            }
                        }
                    }
                }

                shownDays.forEach { day ->
                    val isTodayCol = today != null && weekStart.plusDays((day - 1).toLong()) == today
                    // 竖向网格线
                    Box(
                        Modifier
                            .width(1.dp)
                            .fillMaxHeight()
                            .background(GridLine)
                    )
                    Box(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .background(GridBg)
                            .then(if (isTodayCol) Modifier.background(TodayColumnTint) else Modifier)
                    ) {
                        // 横向网格线（底层）
                        Column(Modifier.fillMaxSize()) {
                            repeat(maxPeriod) {
                                Box(Modifier.fillMaxWidth().height(RowHeight)) {
                                    HorizontalDivider(thickness = 1.dp, color = GridLine)
                                }
                            }
                        }
                        // 课程卡：按同天重叠分组渲染，冲突时段以叠卡 + 红点 ×N 醒目提示
                        dayGroups[day].orEmpty().forEach { group ->
                            val top = ((group.startPeriod - 1) * RowHeight.value).dp + 3.dp
                            val cardHeight =
                                ((group.endPeriod - group.startPeriod + 1) * RowHeight.value).dp - 6.dp
                            val activeCourse = selectedCourseKey?.let { key ->
                                group.courses.firstOrNull { it.stableKey == key }
                            }
                            CourseCard(
                                group = group,
                                narrow = narrow,
                                paletteMap = paletteMap,
                                selected = activeCourse != null,
                                displayCourse = activeCourse ?: group.primary,
                                modifier = Modifier
                                    .offset(y = top)
                                    .height(cardHeight)
                                    .padding(horizontal = 2.dp),
                                onClick = { onSlotClick(group) },
                            )
                        }
                        // 排课草稿：半透明幽灵卡，压在真课程上面才看得见冲突
                        draft?.slots?.forEachIndexed { index, slot ->
                            if (slot.day != day) return@forEachIndexed
                            val top = ((slot.start - 1) * RowHeight.value).dp + 3.dp
                            val cardHeight =
                                ((slot.end - slot.start + 1) * RowHeight.value).dp - 6.dp
                            GhostCard(
                                title = draft.label.ifBlank { "新建课程" },
                                place = draft.place,
                                day = slot.day,
                                start = slot.start,
                                end = slot.end,
                                conflict = index in draft.conflictIndexes,
                                active = index == draft.activeIndex,
                                narrow = narrow,
                                modifier = Modifier
                                    .offset(y = top)
                                    .height(cardHeight)
                                    .padding(horizontal = 2.dp),
                            )
                        }
                    }
                }
            }

            // 当前时刻红线指示器：置于课程卡之上、排课手势之下，不拦截点击
            if (timeIndicator != null && todayColumnIndex != null) {
                val indicatorAlpha = if (draft == null) 1f else 0.35f
                val lineColor = TimeIndicatorRed.copy(alpha = indicatorAlpha)
                val guideColor = TimeIndicatorRed.copy(
                    alpha = (if (IsDark) 0.24f else 0.18f) * indicatorAlpha,
                )
                val casingColor = GridBg.copy(alpha = 0.88f * indicatorAlpha)
                val dayCount = shownDays.count()
                Canvas(Modifier.fillMaxSize()) {
                    val leftPx = LeftColumnWidth.toPx()
                    val dividerPx = 1.dp.toPx()
                    val colWidth = (size.width - leftPx - dayCount * dividerPx) / dayCount
                    if (colWidth <= 0f) return@Canvas

                    val rowPx = RowHeight.toPx()
                    val edgeInsetPx = 1.5.dp.toPx()
                    val y = (timeIndicator.rowPosition * rowPx)
                        .coerceIn(edgeInsetPx, (size.height - edgeInsetPx).coerceAtLeast(edgeInsetPx))

                    val dayStartX = leftPx + todayColumnIndex * (dividerPx + colWidth) + dividerPx
                    val dayEndX = dayStartX + colWidth
                    val dotRadiusPx = 3.5.dp.toPx()
                    val dotOuterRadiusPx = 4.5.dp.toPx()
                    val lineStrokePx = 2.dp.toPx()
                    val casingStrokePx = 3.5.dp.toPx()
                    val guideStrokePx = 1.dp.toPx()

                    // 其余列极细参考线：把左侧节次时间自然导引到当日列
                    val leftGuideStart = leftPx + dividerPx
                    val leftGuideEnd = dayStartX - dotOuterRadiusPx
                    if (todayColumnIndex > 0 && leftGuideEnd > leftGuideStart) {
                        drawLine(
                            color = guideColor,
                            start = Offset(leftGuideStart, y),
                            end = Offset(leftGuideEnd, y),
                            strokeWidth = guideStrokePx,
                        )
                    }
                    val rightGuideStart = dayEndX + dividerPx
                    if (todayColumnIndex < dayCount - 1 && size.width > rightGuideStart) {
                        drawLine(
                            color = guideColor,
                            start = Offset(rightGuideStart, y),
                            end = Offset(size.width, y),
                            strokeWidth = guideStrokePx,
                        )
                    }

                    // 当日列主红线（带底色细描边，跨粉红等浅色课程卡依旧清晰）
                    val todayLineEnd = (dayEndX - lineStrokePx / 2f).coerceAtLeast(dayStartX)
                    drawLine(
                        color = casingColor,
                        start = Offset(dayStartX, y),
                        end = Offset(todayLineEnd, y),
                        strokeWidth = casingStrokePx,
                        cap = StrokeCap.Round,
                    )
                    drawLine(
                        color = lineColor,
                        start = Offset(dayStartX, y),
                        end = Offset(todayLineEnd, y),
                        strokeWidth = lineStrokePx,
                        cap = StrokeCap.Round,
                    )

                    // 当日列左缘圆点
                    val dotCenter = Offset(dayStartX, y)
                    drawCircle(
                        color = casingColor,
                        radius = dotOuterRadiusPx,
                        center = dotCenter,
                    )
                    drawCircle(
                        color = lineColor,
                        radius = dotRadiusPx,
                        center = dotCenter,
                    )
                }
            }

            // 手势层：整个网格一块画布，按坐标换算成「周几 + 第几节」
            if (draft != null) {
                val density = LocalDensity.current
                val leftPx = with(density) { LeftColumnWidth.toPx() }
                val rowPx = with(density) { RowHeight.toPx() }
                Box(
                    Modifier
                        .fillMaxSize()
                        .pointerInput(draft, rowPx, leftPx) {
                            fun hit(pos: Offset): Pair<Int, Int>? {
                                val x = pos.x - leftPx
                                if (x < 0f) return null
                                val colW = size.width - leftPx
                                if (colW <= 0f) return null
                                val day = (x / (colW / shownDays.count())).toInt() + 1
                                val period = (pos.y / rowPx).toInt() + 1
                                return day.coerceIn(shownDays.first, shownDays.last) to
                                    period.coerceIn(1, maxPeriod)
                            }

                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                val at = hit(down.position) ?: return@awaitEachGesture
                                // 命中的是不是已有草稿块？靠几何判断，不额外铺热区
                                val y = down.position.y
                                val draftHit = draft.slots.indexOfFirst { s ->
                                    s.day == at.first &&
                                        y >= ((s.start - 1) * rowPx) && y < (s.end * rowPx)
                                }
                                val mode = when {
                                    draftHit < 0 -> ArrangeDragMode.NEW
                                    y - (draft.slots[draftHit].start - 1) * rowPx < rowPx * 0.45f ->
                                        ArrangeDragMode.TOP
                                    (draft.slots[draftHit].end * rowPx) - y < rowPx * 0.45f ->
                                        ArrangeDragMode.BOTTOM
                                    else -> ArrangeDragMode.MOVE
                                }
                                draft.onGesture(
                                    GridGesture.Down(
                                        at.first,
                                        at.second,
                                        draftHit.takeIf { it >= 0 },
                                        mode,
                                    )
                                )
                                var moved = false
                                drag(down.id) { change ->
                                    change.consume()
                                    hit(change.position)?.let {
                                        moved = true
                                        draft.onGesture(GridGesture.Drag(it.first, it.second))
                                    }
                                }
                                if (!moved && draftHit < 0) {
                                    // 只是点了一下空白格：按一下的范围当两节连堂；轻点已有草稿块不误改其节次
                                    draft.onGesture(
                                        GridGesture.Drag(at.first, (at.second + 1).coerceAtMost(maxPeriod))
                                    )
                                }
                                draft.onGesture(GridGesture.Up)
                            }
                        }
                )
            }
        }
    }
}

/** 排课草稿卡：半透明底 + 虚线感描边，与真课程明显区分；撞课转红 */
@Composable
private fun GhostCard(
    title: String,
    place: String,
    day: Int,
    start: Int,
    end: Int,
    conflict: Boolean,
    active: Boolean,
    narrow: Boolean,
    modifier: Modifier = Modifier,
) {
    val base = if (conflict) Color(0xFFFFE4E6) else BrandAccentText
    val ink = if (conflict) Color(0xFFBE123C) else BrandAccentText
    Column(
        modifier
            .fillMaxWidth()
            .alpha(if (active) 0.96f else 0.80f)
            .clip(RoundedCornerShape(5.dp))
            .background(base.copy(alpha = if (conflict) 0.92f else 0.14f))
            .border(
                width = if (active) 1.5.dp else 1.dp,
                color = ink.copy(alpha = if (active) 0.95f else 0.45f),
                shape = RoundedCornerShape(5.dp),
            )
            .padding(horizontal = 2.dp, vertical = 3.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            if (conflict) "⚠ 撞课" else title,
            fontSize = if (narrow) 9.sp else 10.5.sp,
            lineHeight = if (narrow) 11.sp else 12.5.sp,
            fontWeight = FontWeight.Bold,
            color = ink,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
        Text(
            "周${DAY_CHARS[(day - 1).coerceIn(0, 6)]} $start-${end}节",
            fontSize = 8.sp,
            lineHeight = 10.sp,
            fontWeight = FontWeight.SemiBold,
            color = ink.copy(alpha = 0.85f),
            maxLines = 1,
        )
        Spacer(Modifier.weight(1f))
        if (place.isNotBlank()) {
            Text(
                place,
                fontSize = 8.sp,
                lineHeight = 10.sp,
                color = ink.copy(alpha = 0.8f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(3.dp))
                    .background(Color.White.copy(alpha = 0.55f))
                    .padding(horizontal = 2.dp, vertical = 1.dp),
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** 马卡龙课程卡：淡色底 + 同色系深色文字；存在冲突时右下露出叠卡底边并在顶部展示红点 ×N */
@Composable
private fun CourseCard(
    group: ScheduleSlotGroup,
    narrow: Boolean,
    paletteMap: Map<String, CoursePalette>,
    selected: Boolean = false,
    displayCourse: CourseBlock = group.primary,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val course = displayCourse
    val conflicted = group.hasConflict
    val visuals = LocalCourseVisuals.current
    val pal = paletteMap[course.name] ?: visuals.paletteFor(course.name)
    val manualIconKey = visuals.iconKeyFor(course.name)
    val manualIcon = remember(manualIconKey) {
        if (manualIconKey != null && manualIconKey != CourseIcons.ICON_MONOGRAM) {
            CourseIcons.presetByKey(manualIconKey)?.icon
        } else {
            null
        }
    }
    val shape = RoundedCornerShape(5.dp)
    val selectionColor = BrandIcon

    Box(modifier.fillMaxWidth()) {
        if (conflicted) {
            val backFill = if (IsDark) Color(0xFF332227) else Color(0xFFF7E2E4)
            val backBorder = TodayAccent.copy(alpha = if (IsDark) 0.45f else 0.35f)
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(start = 3.dp, top = 3.dp)
                    .clip(shape)
                    .background(backFill)
                    .border(0.8.dp, backBorder, shape)
            )
        }
        Column(
            Modifier
                .fillMaxSize()
                .then(if (conflicted) Modifier.padding(end = 3.dp, bottom = 3.dp) else Modifier)
                .shadow(
                    elevation = if (selected) 5.dp else 1.dp,
                    shape = shape,
                    clip = false,
                    ambientColor = if (selected) selectionColor else Color.Black,
                    spotColor = if (selected) selectionColor else Color.Black,
                )
                .clip(shape)
                .background(pal.container)
                .then(
                    when {
                        selected -> Modifier.border(2.dp, selectionColor, shape)
                        conflicted -> Modifier.border(0.8.dp, TodayAccent.copy(alpha = 0.45f), shape)
                        else -> Modifier
                    }
                )
                .liquidPress(pressedScale = 0.96f, pressedAlpha = 0.92f, haptic = HapticType.TAP, onClick = onClick)
        ) {
            if (selected) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .background(selectionColor)
                )
            }
            if (conflicted) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterHorizontally),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 3.dp, start = 3.dp, end = 3.dp),
                ) {
                    Box(
                        Modifier
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(TodayAccent)
                    )
                    Text(
                        text = "×${group.courses.size}",
                        fontSize = 9.sp,
                        lineHeight = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = pal.title,
                        maxLines = 1,
                    )
                }
            }
            // 课程名（一级，顶部居中）
            Text(
                course.name,
                fontSize = if (narrow) 10.sp else 12.sp,
                lineHeight = if (narrow) 12.sp else 14.sp,
                fontWeight = FontWeight.Bold,
                color = pal.title,
                maxLines = if (conflicted) 2 else if (narrow) 3 else 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = if (conflicted) 2.dp else 4.dp),
            )
            Spacer(Modifier.weight(1f).heightIn(min = 2.dp))
            // 底部浅色遮罩：教师 + 教室（居中）
            if (course.teacher.isNotBlank() || course.place.isNotBlank()) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(Color.White.copy(alpha = 0.5f))
                        .padding(horizontal = 3.dp, vertical = 2.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (!conflicted && course.teacher.isNotBlank()) {
                        Text(
                            course.teacher,
                            fontSize = 9.sp,
                            lineHeight = 10.sp,
                            color = pal.body,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                        )
                    }
                    if (course.place.isNotBlank()) {
                        Text(
                            course.place,
                            fontSize = if (narrow) 8.sp else 9.sp,
                            lineHeight = if (narrow) 9.sp else 11.sp,
                            color = pal.body.copy(alpha = 0.85f),
                            maxLines = if (conflicted) 2 else if (narrow) 3 else 2,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
        if (manualIcon != null) {
            Icon(
                imageVector = manualIcon,
                contentDescription = null,
                tint = pal.title.copy(alpha = 0.55f),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(
                        top = if (selected) 5.dp else 3.dp,
                        end = if (conflicted) 5.dp else 3.dp,
                    )
                    .size(if (narrow) 10.dp else 11.dp),
            )
        }
    }
}
