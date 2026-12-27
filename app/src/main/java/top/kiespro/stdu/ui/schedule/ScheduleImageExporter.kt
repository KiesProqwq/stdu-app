package top.kiespro.stdu.ui.schedule

import android.app.WallpaperManager
import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.FileProvider
import top.kiespro.stdu.data.academic.ScheduleCalendarBuilder
import top.kiespro.stdu.data.academic.TermCalculator
import top.kiespro.stdu.data.academic.TermSpec
import top.kiespro.stdu.data.model.CourseBlock
import top.kiespro.stdu.data.model.PeriodTime
import top.kiespro.stdu.ui.theme.CoursePalette
import top.kiespro.stdu.ui.theme.argbToHsl
import top.kiespro.stdu.ui.theme.paletteFor
import java.io.File
import java.io.FileOutputStream
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

enum class ScheduleImageScope(val label: String) {
    CURRENT_WEEK("本周课表"),
    FULL_TERM("整学期"),
}

enum class ScheduleImageLayoutMode(val label: String) {
    LONG_IMAGE("高清长图"),
    WALLPAPER("锁屏壁纸"),
}

enum class ScheduleImageTheme(val label: String) {
    LIGHT("浅色纯净"),
    DARK("深色护眼"),
}

data class ScheduleImageOptions(
    val scope: ScheduleImageScope = ScheduleImageScope.CURRENT_WEEK,
    val layoutMode: ScheduleImageLayoutMode = ScheduleImageLayoutMode.LONG_IMAGE,
    val theme: ScheduleImageTheme = ScheduleImageTheme.LIGHT,
    val showWeekend: Boolean = true,
    val showTeacher: Boolean = true,
)

/** 单个课程卡在一天网格内的归一化布局坐标（纯 Kotlin，便于 JVM 单测） */
internal data class PlacedCourseCard(
    val course: CourseBlock,
    /** 0f..1f 相对该天列的左边缘比例 */
    val colFractionStart: Float,
    /** 0f..1f 相对该天列的右边缘比例 */
    val colFractionEnd: Float,
    /** 以单节行高为单位的顶部起点（0f = 第 1 节顶部） */
    val rowStart: Float,
    /** 以单节行高为单位的底部终点 */
    val rowEnd: Float,
    val compact: Boolean,
)

internal data class ScheduleImageMetrics(
    val width: Int,
    val height: Int,
    val sidePadding: Float,
    val topSafePadding: Float,
    val headerHeight: Float,
    val dayHeaderHeight: Float,
    val leftColWidth: Float,
    val rowHeight: Float,
    val footerHeight: Float,
    val bottomSafePadding: Float,
    val maxPeriod: Int,
)

/** 纯 Kotlin 课表导出排版引擎：筛选范围、拆分冲突卡、计算高清长图与锁屏壁纸画布尺寸 */
internal object ScheduleImageLayout {

    const val FULL_HD_WIDTH = 1440
    const val PREVIEW_WIDTH = 720
    private const val WALLPAPER_BASE_HEIGHT = 3200 // 9:20 标准现代全面屏比例

    fun filterCourses(
        allCourses: List<CourseBlock>,
        hiddenCourseKeys: Set<String>,
        scope: ScheduleImageScope,
        week: Int,
        termWeeks: Int,
    ): List<CourseBlock> {
        val safeTermWeeks = termWeeks.coerceAtLeast(1)
        return allCourses.filter { course ->
            if (course.stableKey in hiddenCourseKeys) return@filter false
            if (course.dayOfWeek !in 1..7) return@filter false
            when (scope) {
                ScheduleImageScope.CURRENT_WEEK -> course.coversWeek(week)
                ScheduleImageScope.FULL_TERM -> course.weeks.any { it in 1..safeTermWeeks }
            }
        }
    }

    /**
     * 将同一天的所有课程展开为互不遮挡的卡片坐标（静态图无法点击 ×2 叠卡，必须全部可见）：
     * - 无冲突课程：占满整列与对应节次高度；
     * - 完全同节次重叠的 2 门课（如整学期课表中 1-8 周与 9-16 周共用 1-2 节）且跨 >= 2 节：纵向均分，保留完整列宽供中文换行；
     * - 其他重叠情况（交错重叠或 >=3 门同格）：按贪心泳道横向切分，准确表达起止节次。
     */
    fun layoutDayCourses(dayCourses: List<CourseBlock>): List<PlacedCourseCard> {
        if (dayCourses.isEmpty()) return emptyList()
        val groups = groupDayConflicts(dayCourses)
        val placed = ArrayList<PlacedCourseCard>(dayCourses.size)

        for (group in groups) {
            val list = group.courses
            if (list.size == 1) {
                val c = list.first()
                placed += PlacedCourseCard(
                    course = c,
                    colFractionStart = 0f,
                    colFractionEnd = 1f,
                    rowStart = (c.startPeriod - 1).toFloat(),
                    rowEnd = c.endPeriod.toFloat(),
                    compact = false,
                )
                continue
            }

            val allSameSpan = list.all { it.startPeriod == group.startPeriod && it.endPeriod == group.endPeriod }
            val spanRows = (group.endPeriod - group.startPeriod + 1).coerceAtLeast(1)
            if (allSameSpan && list.size == 2 && spanRows >= 2) {
                val topRow = (group.startPeriod - 1).toFloat()
                val midRow = topRow + spanRows / 2f
                val bottomRow = group.endPeriod.toFloat()
                placed += PlacedCourseCard(
                    course = list[0],
                    colFractionStart = 0f,
                    colFractionEnd = 1f,
                    rowStart = topRow,
                    rowEnd = midRow,
                    compact = true,
                )
                placed += PlacedCourseCard(
                    course = list[1],
                    colFractionStart = 0f,
                    colFractionEnd = 1f,
                    rowStart = midRow,
                    rowEnd = bottomRow,
                    compact = true,
                )
                continue
            }

            // 贪心分配泳道：同一泳道内时间不重叠
            val sorted = list.sortedWith(compareBy({ it.startPeriod }, { it.endPeriod }, { it.weeks.minOrNull() ?: 99 }, { it.name }))
            val laneEnds = mutableListOf<Int>()
            val assigned = ArrayList<Pair<CourseBlock, Int>>(sorted.size)
            for (c in sorted) {
                val freeLane = laneEnds.indexOfFirst { it < c.startPeriod }
                if (freeLane >= 0) {
                    laneEnds[freeLane] = c.endPeriod
                    assigned += c to freeLane
                } else {
                    laneEnds += c.endPeriod
                    assigned += c to (laneEnds.size - 1)
                }
            }
            val laneCount = laneEnds.size.coerceAtLeast(1)
            for ((c, lane) in assigned) {
                placed += PlacedCourseCard(
                    course = c,
                    colFractionStart = lane.toFloat() / laneCount,
                    colFractionEnd = (lane + 1).toFloat() / laneCount,
                    rowStart = (c.startPeriod - 1).toFloat(),
                    rowEnd = c.endPeriod.toFloat(),
                    compact = laneCount > 1,
                )
            }
        }
        return placed
    }

    fun computeMetrics(
        width: Int,
        layoutMode: ScheduleImageLayoutMode,
        periodTimes: List<PeriodTime>,
        courses: List<CourseBlock>,
    ): ScheduleImageMetrics {
        val scale = width / FULL_HD_WIDTH.toFloat()
        val maxPeriod = maxOf(
            8,
            periodTimes.size,
            courses.maxOfOrNull { it.endPeriod } ?: 0,
        )
        return when (layoutMode) {
            ScheduleImageLayoutMode.LONG_IMAGE -> {
                val sidePad = 44f * scale
                val topPad = 48f * scale
                val headerH = 148f * scale
                val dayHeaderH = 104f * scale
                val leftColW = 112f * scale
                val rowH = 160f * scale
                val footerH = 76f * scale
                val bottomPad = 36f * scale
                val totalH = (topPad + headerH + dayHeaderH + rowH * maxPeriod + footerH + bottomPad).roundToInt()
                ScheduleImageMetrics(
                    width = width,
                    height = totalH,
                    sidePadding = sidePad,
                    topSafePadding = topPad,
                    headerHeight = headerH,
                    dayHeaderHeight = dayHeaderH,
                    leftColWidth = leftColW,
                    rowHeight = rowH,
                    footerHeight = footerH,
                    bottomSafePadding = bottomPad,
                    maxPeriod = maxPeriod,
                )
            }
            ScheduleImageLayoutMode.WALLPAPER -> {
                val targetHeight = (WALLPAPER_BASE_HEIGHT * scale).roundToInt()
                val sidePad = 36f * scale
                // 顶部留出约 23% 空间给锁屏时间与日期，避免表头与前两节课被时钟遮挡
                val topSafe = 740f * scale
                val headerH = 88f * scale
                val dayHeaderH = 92f * scale
                val leftColW = 104f * scale
                val footerH = 56f * scale
                val bottomSafe = 188f * scale
                val availableGridH = targetHeight - topSafe - headerH - dayHeaderH - footerH - bottomSafe
                val rowH = max(136f * scale, availableGridH / maxPeriod.toFloat())
                val finalHeight = max(
                    targetHeight,
                    (topSafe + headerH + dayHeaderH + rowH * maxPeriod + footerH + bottomSafe).roundToInt(),
                )
                ScheduleImageMetrics(
                    width = width,
                    height = finalHeight,
                    sidePadding = sidePad,
                    topSafePadding = topSafe,
                    headerHeight = headerH,
                    dayHeaderHeight = dayHeaderH,
                    leftColWidth = leftColW,
                    rowHeight = rowH,
                    footerHeight = footerH,
                    bottomSafePadding = bottomSafe,
                    maxPeriod = maxPeriod,
                )
            }
        }
    }
}

/** 课表高清长图 / 锁屏壁纸渲染器与相册保存、分享、壁纸设置操作 */
object ScheduleImageExporter {

    private val DAY_NAMES = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")
    private val MONTH_EN = listOf("JAN", "FEB", "MAR", "APR", "MAY", "JUN", "JUL", "AUG", "SEP", "OCT", "NOV", "DEC")
    private val SHORT_DATE_FMT = DateTimeFormatter.ofPattern("MM.dd")
    private const val EXPORT_DIR = "exports"

    fun renderBitmap(
        allCourses: List<CourseBlock>,
        hiddenCourseKeys: Set<String>,
        paletteMap: Map<String, CoursePalette>,
        term: TermSpec,
        termStart: LocalDate,
        termWeeks: Int,
        week: Int,
        periodTimes: List<PeriodTime>,
        campusName: String,
        periodProfileName: String,
        accentColorArgb: Int,
        options: ScheduleImageOptions,
        width: Int = ScheduleImageLayout.FULL_HD_WIDTH,
    ): Bitmap {
        val visibleCourses = ScheduleImageLayout.filterCourses(
            allCourses = allCourses,
            hiddenCourseKeys = hiddenCourseKeys,
            scope = options.scope,
            week = week,
            termWeeks = termWeeks,
        )
        val showWeekend = options.showWeekend
        val shownDays = if (showWeekend) 1..7 else 1..5
        val dayCount = shownDays.count()
        val weekStart = TermCalculator.weekStart(termStart, week)
        val metrics = ScheduleImageLayout.computeMetrics(
            width = width,
            layoutMode = options.layoutMode,
            periodTimes = periodTimes,
            courses = visibleCourses,
        )
        val s = width / ScheduleImageLayout.FULL_HD_WIDTH.toFloat()
        val dark = options.theme == ScheduleImageTheme.DARK

        val bitmap = Bitmap.createBitmap(metrics.width, metrics.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        // 1) 背景画布（壁纸模式下顶部加入柔和品牌光晕，衬托系统锁屏时钟）
        val bgTopColor = if (dark) blendColor(0xFF0B0D14.toInt(), accentColorArgb, 0.14f)
        else blendColor(0xFFF3F5FA.toInt(), accentColorArgb, 0.08f)
        val bgBottomColor = if (dark) 0xFF0A0B10.toInt() else 0xFFF5F6F9.toInt()
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, 0f, metrics.height.toFloat(),
                bgTopColor, bgBottomColor, Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, metrics.width.toFloat(), metrics.height.toFloat(), bgPaint)

        val inkPrimary = if (dark) 0xF5FFFFFF.toInt() else 0xFF1D1D1F.toInt()
        val inkSecondary = if (dark) 0xB8EBEBF5.toInt() else 0xFF5C5C66.toInt()
        val inkMuted = if (dark) 0x7AEBEBF5.toInt() else 0xFF8E8E98.toInt()
        val cardSurface = if (dark) 0xFF161820.toInt() else 0xFFFFFFFF.toInt()
        val cardBorder = if (dark) 0x26FFFFFF else 0x14000000
        val gridLineColor = if (dark) 0x16FFFFFF else 0xFFECEEF2.toInt()
        val headerRowBg = if (dark) 0xFF1B1E28.toInt() else 0xFFFAFBFD.toInt()
        val accentTint = if (dark) lightenForDark(accentColorArgb) else accentColorArgb
        val accentSoftBg = if (dark) blendColor(0xFF161820.toInt(), accentTint, 0.24f)
        else blendColor(0xFFFFFFFF.toInt(), accentTint, 0.12f)

        val contentLeft = metrics.sidePadding
        val contentRight = metrics.width - metrics.sidePadding
        val contentWidth = contentRight - contentLeft

        // 2) 标题区
        val headerTop = metrics.topSafePadding
        val titleText = when (options.scope) {
            ScheduleImageScope.CURRENT_WEEK -> "第 $week 周课表"
            ScheduleImageScope.FULL_TERM -> "本学期总课表"
        }
        val subtitleText = buildString {
            append(term.label)
            if (options.scope == ScheduleImageScope.CURRENT_WEEK) {
                val end = weekStart.plusDays((dayCount - 1).toLong())
                append("  ·  ").append(weekStart.format(SHORT_DATE_FMT)).append(" – ").append(end.format(SHORT_DATE_FMT))
            } else {
                append("  ·  共 ").append(termWeeks).append(" 周")
            }
            if (campusName.isNotBlank()) append("  ·  ").append(campusName)
        }

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = inkPrimary
            textSize = (if (options.layoutMode == ScheduleImageLayoutMode.WALLPAPER) 42f else 54f) * s
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val subtitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = inkSecondary
            textSize = (if (options.layoutMode == ScheduleImageLayoutMode.WALLPAPER) 24f else 28f) * s
            typeface = Typeface.DEFAULT
        }
        val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accentTint
            textSize = 23f * s
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }

        if (options.layoutMode == ScheduleImageLayoutMode.WALLPAPER) {
            val titleY = headerTop + 44f * s
            canvas.drawText(titleText, contentLeft + 8f * s, titleY, titlePaint)
            val titleW = titlePaint.measureText(titleText)
            val maxSubW = (contentWidth - titleW - 32f * s).coerceAtLeast(80f * s)
            val ellipsizedSub = TextUtils.ellipsize(subtitleText, TextPaint(subtitlePaint), maxSubW, TextUtils.TruncateAt.END).toString()
            val subW = subtitlePaint.measureText(ellipsizedSub)
            canvas.drawText(ellipsizedSub, contentRight - subW - 8f * s, titleY - 2f * s, subtitlePaint)
        } else {
            val titleY = headerTop + 62f * s
            canvas.drawText(titleText, contentLeft + 4f * s, titleY, titlePaint)
            canvas.drawText(subtitleText, contentLeft + 4f * s, titleY + 46f * s, subtitlePaint)

            // 右上角简洁徽章：铁大通
            val badgeLabel = "铁大通"
            val badgePadH = 22f * s
            val badgeW = badgeTextPaint.measureText(badgeLabel) + badgePadH * 2f
            val badgeH = 48f * s
            val badgeRect = RectF(
                contentRight - badgeW,
                headerTop + 18f * s,
                contentRight,
                headerTop + 18f * s + badgeH,
            )
            val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accentSoftBg }
            canvas.drawRoundRect(badgeRect, badgeH / 2f, badgeH / 2f, badgeBgPaint)
            val fm = badgeTextPaint.fontMetrics
            val badgeTextY = badgeRect.centerY() - (fm.ascent + fm.descent) / 2f
            canvas.drawText(badgeLabel, badgeRect.left + badgePadH, badgeTextY, badgeTextPaint)
        }

        // 3) 主课表圆角卡片容器
        val gridCardTop = headerTop + metrics.headerHeight
        val gridBodyTop = gridCardTop + metrics.dayHeaderHeight
        val gridCardBottom = gridBodyTop + metrics.rowHeight * metrics.maxPeriod
        val cardRadius = 32f * s
        val cardRect = RectF(contentLeft, gridCardTop, contentRight, gridCardBottom)

        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = cardSurface
            if (!dark) {
                setShadowLayer(20f * s, 0f, 8f * s, 0x12000000)
            }
        }
        canvas.drawRoundRect(cardRect, cardRadius, cardRadius, shadowPaint)

        // 裁切至卡片圆角内部绘制表头、网格与课程卡
        val saveCount = canvas.save()
        val clipPath = android.graphics.Path().apply {
            addRoundRect(cardRect, cardRadius, cardRadius, android.graphics.Path.Direction.CW)
        }
        canvas.clipPath(clipPath)

        // 表头底色
        val headerBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = headerRowBg }
        canvas.drawRect(contentLeft, gridCardTop, contentRight, gridBodyTop, headerBgPaint)

        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = gridLineColor
            strokeWidth = max(1f, 1.5f * s)
        }
        val colWidth = (contentWidth - metrics.leftColWidth) / dayCount.toFloat()

        // 左上角交叉格：当前周显示月份，整学期显示「节次」
        val cornerCenterX = contentLeft + metrics.leftColWidth / 2f
        val cornerCenterY = gridCardTop + metrics.dayHeaderHeight / 2f
        if (options.scope == ScheduleImageScope.CURRENT_WEEK) {
            val monthPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = accentTint
                textSize = 38f * s
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
            }
            val monthEnPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = withAlpha(accentTint, 0.72f)
                textSize = 16f * s
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
                letterSpacing = 0.08f
            }
            canvas.drawText("${weekStart.monthValue}", cornerCenterX, cornerCenterY + 4f * s, monthPaint)
            canvas.drawText(MONTH_EN[weekStart.monthValue - 1], cornerCenterX, cornerCenterY + 26f * s, monthEnPaint)
        } else {
            val cornerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = accentTint
                textSize = 24f * s
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
            }
            val fm = cornerPaint.fontMetrics
            canvas.drawText("节次", cornerCenterX, cornerCenterY - (fm.ascent + fm.descent) / 2f, cornerPaint)
        }

        // 横轴：周一..周日（当前周附具体日期）
        val dayNamePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 26f * s
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val dayDatePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 19f * s
            typeface = Typeface.DEFAULT
            textAlign = Paint.Align.CENTER
        }
        shownDays.forEachIndexed { idx, day ->
            val colCenterX = contentLeft + metrics.leftColWidth + (idx + 0.5f) * colWidth
            val isWeekend = day >= 6
            dayNamePaint.color = if (isWeekend) accentTint else inkPrimary
            if (options.scope == ScheduleImageScope.CURRENT_WEEK) {
                val date = weekStart.plusDays((day - 1).toLong())
                dayDatePaint.color = if (isWeekend) withAlpha(accentTint, 0.78f) else inkMuted
                canvas.drawText(DAY_NAMES[day - 1], colCenterX, gridCardTop + metrics.dayHeaderHeight * 0.45f, dayNamePaint)
                canvas.drawText("${date.monthValue}/${date.dayOfMonth}", colCenterX, gridCardTop + metrics.dayHeaderHeight * 0.78f, dayDatePaint)
            } else {
                val fm = dayNamePaint.fontMetrics
                canvas.drawText(
                    DAY_NAMES[day - 1],
                    colCenterX,
                    cornerCenterY - (fm.ascent + fm.descent) / 2f,
                    dayNamePaint,
                )
            }
        }

        // 网格横线与左侧时间轴
        canvas.drawLine(contentLeft, gridBodyTop, contentRight, gridBodyTop, linePaint)
        val periodNumPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = inkPrimary
            textSize = 30f * s
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val periodTimePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = inkMuted
            textSize = 18f * s
            typeface = Typeface.DEFAULT
            textAlign = Paint.Align.CENTER
        }
        val periodByNum = periodTimes.associateBy { it.period }
        for (p in 1..metrics.maxPeriod) {
            val rowTop = gridBodyTop + (p - 1) * metrics.rowHeight
            if (p > 1) {
                canvas.drawLine(contentLeft, rowTop, contentRight, rowTop, linePaint)
            }
            val pt = periodByNum[p] ?: periodTimes.getOrNull(p - 1)
            val centerY = rowTop + metrics.rowHeight / 2f
            canvas.drawText("$p", cornerCenterX, centerY - 12f * s, periodNumPaint)
            if (pt != null) {
                canvas.drawText(pt.startText(), cornerCenterX, centerY + 14f * s, periodTimePaint)
                canvas.drawText(pt.endText(), cornerCenterX, centerY + 35f * s, periodTimePaint)
            }
        }

        // 网格竖线
        for (idx in 0 until dayCount) {
            val x = contentLeft + metrics.leftColWidth + idx * colWidth
            canvas.drawLine(x, gridBodyTop, x, gridCardBottom, linePaint)
        }

        // 4) 绘制课程卡片
        val byDay = visibleCourses.groupBy { it.dayOfWeek }
        val narrow = dayCount > 5
        val showWeeksTag = options.scope == ScheduleImageScope.FULL_TERM

        shownDays.forEachIndexed { idx, day ->
            val colLeft = contentLeft + metrics.leftColWidth + idx * colWidth
            val placedCards = ScheduleImageLayout.layoutDayCourses(byDay[day].orEmpty())
            for (card in placedCards) {
                val padX = (if (card.compact) 3.5f else 5f) * s
                val padY = (if (card.compact) 3.5f else 5f) * s
                val left = colLeft + colWidth * card.colFractionStart + padX
                val right = colLeft + colWidth * card.colFractionEnd - padX
                val top = gridBodyTop + card.rowStart * metrics.rowHeight + padY
                val bottom = gridBodyTop + card.rowEnd * metrics.rowHeight - padY
                if (right - left < 12f || bottom - top < 12f) continue

                val pal = paletteMap[card.course.name] ?: paletteFor(card.course.name)
                drawCourseCard(
                    canvas = canvas,
                    rect = RectF(left, top, right, bottom),
                    course = card.course,
                    palette = pal,
                    dark = dark,
                    narrow = narrow || (card.colFractionEnd - card.colFractionStart) < 0.7f,
                    compact = card.compact,
                    showWeeksTag = showWeeksTag,
                    showTeacher = options.showTeacher,
                    scale = s,
                )
            }
        }

        // 空课表提示
        if (visibleCourses.isEmpty()) {
            val emptyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = inkMuted
                textSize = 32f * s
                textAlign = Paint.Align.CENTER
            }
            val cx = contentLeft + metrics.leftColWidth + (contentWidth - metrics.leftColWidth) / 2f
            val cy = gridBodyTop + (metrics.rowHeight * metrics.maxPeriod) / 2f
            canvas.drawText("当前范围暂无课程", cx, cy, emptyPaint)
        }

        canvas.restoreToCount(saveCount)

        // 卡片细描边
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = max(1f, 2f * s)
            color = cardBorder
        }
        canvas.drawRoundRect(cardRect, cardRadius, cardRadius, borderPaint)

        // 5) 页脚水印（作息方案与生成日期）
        val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = inkMuted
            textSize = 21f * s
            textAlign = Paint.Align.CENTER
        }
        val footerText = buildString {
            append("铁大通  ·  ")
            if (periodProfileName.isNotBlank()) append(periodProfileName).append("  ·  ")
            append(LocalDate.now().toString())
        }
        val footerY = gridCardBottom + metrics.footerHeight * 0.62f
        canvas.drawText(footerText, metrics.width / 2f, footerY, footerPaint)

        return bitmap
    }

    private fun drawCourseCard(
        canvas: Canvas,
        rect: RectF,
        course: CourseBlock,
        palette: CoursePalette,
        dark: Boolean,
        narrow: Boolean,
        compact: Boolean,
        showWeeksTag: Boolean,
        showTeacher: Boolean,
        scale: Float,
    ) {
        val radius = (if (compact) 11f else 14f) * scale
        val (bgArgb, titleArgb, bodyArgb, badgeBgArgb, strokeArgb) = resolveCardColors(palette, dark)

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = bgArgb }
        canvas.drawRoundRect(rect, radius, radius, bgPaint)

        if (strokeArgb != 0) {
            val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = max(1f, 1.5f * scale)
                color = strokeArgb
            }
            canvas.drawRoundRect(rect, radius, radius, borderPaint)
        }

        val padH = (if (narrow) 7f else 10f) * scale
        val padV = (if (compact) 6f else 9f) * scale
        val innerW = (rect.width() - padH * 2f).toInt().coerceAtLeast(1)

        // 计算底部徽章文本（地点 + 教师 + 整学期周次）
        val metaLines = mutableListOf<String>()
        if (showWeeksTag) {
            val wt = course.weeksText.trim().ifEmpty { ScheduleCalendarBuilder.formatWeeksCompact(course.weeks) }
            if (wt.isNotEmpty()) metaLines += wt
        }
        if (showTeacher && !compact && course.teacher.isNotBlank()) {
            metaLines += course.teacher.trim()
        }
        if (course.place.isNotBlank()) {
            metaLines += course.place.trim()
        }

        val metaSize = (when {
            compact -> 15.5f
            narrow -> 17f
            else -> 19.5f
        }) * scale
        val metaPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = bodyArgb
            textSize = metaSize
        }

        var metaLayout: StaticLayout? = null
        var badgeHeight = 0f
        if (metaLines.isNotEmpty()) {
            val maxMetaLines = when {
                rect.height() < 120f * scale -> 1
                compact -> 2
                else -> 3
            }
            val metaText = metaLines.joinToString("\n")
            val candidate = StaticLayout.Builder.obtain(metaText, 0, metaText.length, metaPaint, innerW)
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .setMaxLines(maxMetaLines)
                .setEllipsize(TextUtils.TruncateAt.END)
                .setLineSpacing(2f * scale, 1f)
                .setIncludePad(false)
                .build()
            val candidateBadgeH = candidate.height + padV * 1.1f
            if (candidateBadgeH < rect.height() * 0.58f) {
                metaLayout = candidate
                badgeHeight = candidateBadgeH
            }
        }

        // 绘制课程名（顶部居中，根据剩余空间动态分配最大行数）
        val titleSize = (when {
            compact -> 19f
            narrow -> 21.5f
            else -> 24.5f
        }) * scale
        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = titleArgb
            textSize = titleSize
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val availTitleH = (rect.height() - padV * 2f - badgeHeight).coerceAtLeast(titleSize)
        val lineStep = titleSize * 1.18f
        val maxTitleLines = (availTitleH / lineStep).toInt().coerceIn(1, if (compact) 2 else 4)
        val titleLayout = StaticLayout.Builder.obtain(course.name, 0, course.name.length, titlePaint, innerW)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setMaxLines(maxTitleLines)
            .setEllipsize(TextUtils.TruncateAt.END)
            .setLineSpacing(2f * scale, 1f)
            .setIncludePad(false)
            .build()

        val cardClip = canvas.save()
        val cardPath = android.graphics.Path().apply {
            addRoundRect(rect, radius, radius, android.graphics.Path.Direction.CW)
        }
        canvas.clipPath(cardPath)

        canvas.save()
        canvas.translate(rect.left + padH, rect.top + padV)
        titleLayout.draw(canvas)
        canvas.restore()

        if (metaLayout != null) {
            val badgeTop = rect.bottom - badgeHeight
            val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = badgeBgArgb }
            canvas.drawRect(rect.left, badgeTop, rect.right, rect.bottom, badgePaint)
            val textTop = badgeTop + (badgeHeight - metaLayout.height) / 2f
            canvas.save()
            canvas.translate(rect.left + padH, textTop)
            metaLayout.draw(canvas)
            canvas.restore()
        }

        canvas.restoreToCount(cardClip)
    }

    private data class CardColors(
        val bg: Int,
        val title: Int,
        val body: Int,
        val badgeBg: Int,
        val stroke: Int,
    )

    private fun resolveCardColors(palette: CoursePalette, dark: Boolean): CardColors {
        if (!dark) {
            return CardColors(
                bg = palette.container.toArgb(),
                title = palette.title.toArgb(),
                body = palette.body.toArgb(),
                badgeBg = 0x80FFFFFF.toInt(),
                stroke = withAlpha(palette.title.toArgb(), 0.12f),
            )
        }
        val (h, _, _) = argbToHsl(palette.container.toArgb())
        val bg = hslToArgb(h, 0.40f, 0.21f)
        val title = hslToArgb(h, 0.78f, 0.86f)
        val body = hslToArgb(h, 0.48f, 0.74f)
        val badgeBg = 0x33000000
        val stroke = withAlpha(hslToArgb(h, 0.56f, 0.44f), 0.50f)
        return CardColors(bg, title, body, badgeBg, stroke)
    }

    private fun lightenForDark(argb: Int): Int {
        val (h, s, l) = argbToHsl(argb)
        return if (l >= 0.62f) argb else hslToArgb(h, s.coerceIn(0.45f, 0.85f), 0.74f)
    }

    private fun blendColor(base: Int, overlay: Int, ratio: Float): Int {
        val t = ratio.coerceIn(0f, 1f)
        val r = (((base ushr 16) and 0xFF) * (1f - t) + ((overlay ushr 16) and 0xFF) * t).roundToInt()
        val g = (((base ushr 8) and 0xFF) * (1f - t) + ((overlay ushr 8) and 0xFF) * t).roundToInt()
        val b = ((base and 0xFF) * (1f - t) + (overlay and 0xFF) * t).roundToInt()
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun withAlpha(argb: Int, alpha: Float): Int {
        val a = (alpha.coerceIn(0f, 1f) * 255f).roundToInt()
        return (a shl 24) or (argb and 0x00FFFFFF)
    }

    private fun hslToArgb(hue: Float, sat: Float, light: Float): Int {
        val h = ((hue % 360f) + 360f) % 360f
        val s = sat.coerceIn(0f, 1f)
        val l = light.coerceIn(0f, 1f)
        val c = (1f - abs(2f * l - 1f)) * s
        val x = c * (1f - abs((h / 60f) % 2f - 1f))
        val m = l - c / 2f
        val (r1, g1, b1) = when {
            h < 60f -> Triple(c, x, 0f)
            h < 120f -> Triple(x, c, 0f)
            h < 180f -> Triple(0f, c, x)
            h < 240f -> Triple(0f, x, c)
            h < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        val r = ((r1 + m) * 255f).roundToInt().coerceIn(0, 255)
        val g = ((g1 + m) * 255f).roundToInt().coerceIn(0, 255)
        val b = ((b1 + m) * 255f).roundToInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    fun buildImageFileName(term: TermSpec, options: ScheduleImageOptions, week: Int): String {
        val scopePart = when (options.scope) {
            ScheduleImageScope.CURRENT_WEEK -> "第${week}周"
            ScheduleImageScope.FULL_TERM -> "整学期"
        }
        val modePart = if (options.layoutMode == ScheduleImageLayoutMode.WALLPAPER) "壁纸" else "长图"
        return "铁大通课表_${term.xnm}-${term.xnm + 1}_第${term.term}学期_${scopePart}_${modePart}.png"
    }

    /** 保存高清课表 PNG 到系统相册（Android 10+ 免权限走 MediaStore；Android 8–9 写入 Pictures/铁大通 并刷新媒体库） */
    fun saveBitmapToGallery(context: Context, bitmap: Bitmap, fileName: String): Result<String> = runCatching {
        val safeName = sanitizePngName(fileName)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, safeName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/铁大通")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: error("无法写入系统相册")
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) { "PNG 编码失败" }
                    out.flush()
                } ?: error("无法打开相册输出流")
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            } catch (e: Throwable) {
                try {
                    resolver.delete(uri, null, null)
                } catch (_: Exception) {
                }
                throw e
            }
            "Pictures/铁大通/$safeName"
        } else {
            @Suppress("DEPRECATION")
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                "铁大通",
            ).apply { mkdirs() }
            val outFile = File(dir, safeName)
            FileOutputStream(outFile).use { out ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) { "PNG 编码失败" }
                out.flush()
            }
            MediaScannerConnection.scanFile(
                context.applicationContext,
                arrayOf(outFile.absolutePath),
                arrayOf("image/png"),
                null,
            )
            "Pictures/铁大通/$safeName"
        }
    }

    fun writeBitmapToCache(context: Context, bitmap: Bitmap, fileName: String): File {
        val dir = File(context.cacheDir, EXPORT_DIR).apply { mkdirs() }
        val cutoff = System.currentTimeMillis() - 24 * 60 * 60_000L
        dir.listFiles()?.forEach { f ->
            if (f.isFile && f.lastModified() < cutoff) {
                try {
                    f.delete()
                } catch (_: Exception) {
                }
            }
        }
        val file = File(dir, sanitizePngName(fileName))
        FileOutputStream(file).use { out ->
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) { "PNG 编码失败" }
            out.flush()
        }
        return file
    }

    private fun fileProviderUri(context: Context, file: File): Uri =
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)

    fun shareImage(context: Context, file: File): Boolean = runCatching {
        val uri = fileProviderUri(context, file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, file.nameWithoutExtension)
            clipData = ClipData.newRawUri(file.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(send, "分享课表图片").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(chooser)
        true
    }.getOrDefault(false)

    /** 调用系统壁纸裁剪/设置器（免 SET_WALLPAPER 权限，可由用户选择设为锁屏/主屏壁纸） */
    fun launchSetWallpaper(context: Context, file: File): Boolean = runCatching {
        val uri = fileProviderUri(context, file)
        val cropIntent = runCatching {
            WallpaperManager.getInstance(context).getCropAndSetWallpaperIntent(uri).apply {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }.getOrNull()
        if (cropIntent != null) {
            val started = runCatching { context.startActivity(cropIntent); true }.getOrDefault(false)
            if (started) return@runCatching true
        }
        val attach = Intent(Intent.ACTION_ATTACH_DATA).apply {
            setDataAndType(uri, "image/png")
            putExtra("mimeType", "image/png")
            clipData = ClipData.newRawUri(file.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(attach, "设为壁纸").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(chooser)
        true
    }.getOrDefault(false)

    private fun sanitizePngName(raw: String): String {
        val cleaned = raw.replace(Regex("""[\\/:*?"<>|]"""), "_").trim().ifBlank { "铁大通课表" }
        return if (cleaned.endsWith(".png", ignoreCase = true)) cleaned else "$cleaned.png"
    }
}
