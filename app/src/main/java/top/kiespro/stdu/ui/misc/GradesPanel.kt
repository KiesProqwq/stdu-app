package top.kiespro.stdu.ui.misc

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.School
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.kiespro.stdu.data.academic.GradeItem
import top.kiespro.stdu.data.academic.summarizeGrades
import top.kiespro.stdu.ui.adaptive.AdaptivePair
import top.kiespro.stdu.ui.glass.HapticType
import top.kiespro.stdu.ui.glass.liquidPress
import top.kiespro.stdu.ui.theme.*
import java.text.SimpleDateFormat
import java.util.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GradesPanel(
    state: MiscUiState,
    onRefresh: () -> Unit,
    onSelectTerm: (String) -> Unit,
) {
    var detailItem by remember { mutableStateOf<GradeItem?>(null) }

    val termOptions = remember(state.grades) {
        state.grades.map { it.termLabel }.filter { it.isNotBlank() }.distinct()
    }
    val filtered = remember(state.grades, state.selectedGradeTerm) {
        if (state.selectedGradeTerm.isBlank()) state.grades
        else state.grades.filter { it.termLabel == state.selectedGradeTerm }
    }
    val summary = remember(filtered) { summarizeGrades(filtered) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 104.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 1) 汇总与同步卡片
        item {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(CardWhite)
                    .padding(16.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (state.selectedGradeTerm.isBlank()) "全部学期成绩概览" else state.selectedGradeTerm,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = InkDark,
                        )
                        val syncHint = if (state.gradesFetchedAt > 0L) {
                            val fmt = SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date(state.gradesFetchedAt))
                            "正方教务 · 更新于 $fmt"
                        } else {
                            "正方教务 · 尚未同步"
                        }
                        Text(syncHint, fontSize = 11.sp, color = InkGray, modifier = Modifier.padding(top = 2.dp))
                    }
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(BrandGreenSoft)
                            .liquidPress(enabled = !state.gradesLoading, pressedScale = 0.94f, haptic = HapticType.CONFIRM, onClick = onRefresh)
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (state.gradesLoading) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(13.dp),
                                strokeWidth = 1.8.dp,
                                color = BrandAccentText,
                            )
                        } else {
                            Icon(Icons.Filled.Refresh, null, tint = BrandAccentText, modifier = Modifier.size(14.dp))
                        }
                        Spacer(Modifier.width(5.dp))
                        Text(
                            if (state.gradesLoading) "同步中" else "同步成绩",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = BrandAccentText,
                        )
                    }
                }

                Spacer(Modifier.height(14.dp))
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val minCellWidth = with(LocalDensity.current) { 12.sp.toDp() * 5 }
                    val columns = if (maxWidth >= minCellWidth * 4) 4 else 2
                    val metrics = listOf(
                        "加权绩点" to (summary.weightedGpa?.let { "%.2f".format(it) } ?: "—"),
                        "加权均分" to (summary.weightedAvgScore?.let { "%.1f".format(it) } ?: "—"),
                        "已获学分" to "%.1f".format(summary.totalCredits),
                        "通过门数" to "${summary.passedCount}/${summary.totalCount}",
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        metrics.chunked(columns).forEach { row ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                row.forEach { (label, value) ->
                                    GradeStatCell(label, value, Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }

                if (termOptions.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        TermChip("全部学期", state.selectedGradeTerm.isBlank()) { onSelectTerm("") }
                        termOptions.forEach { label ->
                            TermChip(label, state.selectedGradeTerm == label) { onSelectTerm(label) }
                        }
                    }
                }
            }
        }

        // 2) 错误提示
        state.gradesError?.let { err ->
            item {
                val errBg = if (IsDark) Color(0xFF3A1F1F) else Color(0xFFFDECEC)
                val errFg = if (IsDark) Color(0xFFF19994) else Color(0xFFD43C3C)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(errBg)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(err, fontSize = 12.sp, color = errFg, modifier = Modifier.weight(1f))
                }
            }
        }

        // 3) 空态或成绩列表
        if (filtered.isEmpty()) {
            item {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(CardWhite)
                        .padding(vertical = 36.dp, horizontal = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(Icons.Outlined.School, null, tint = InkGray, modifier = Modifier.size(36.dp))
                    Spacer(Modifier.height(10.dp))
                    Text(
                        if (state.gradesLoading) "正在从正方教务拉取成绩…" else "暂无已发布的成绩记录",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        color = InkDark,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "课程出分后点击右上角「同步成绩」即可获取最新结果",
                        fontSize = 12.sp,
                        color = InkGray,
                    )
                }
            }
        } else {
            items(filtered, key = { "${it.xnm}-${it.term}-${it.courseCode}-${it.courseName}-${it.examNature}" }) { item ->
                GradeRowCard(item = item, onClick = { detailItem = item })
            }
        }
    }

    detailItem?.let { item ->
        ModalBottomSheet(
            onDismissRequest = { detailItem = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = SheetColor,
        ) {
            Column(Modifier.padding(horizontal = 22.dp).padding(bottom = 32.dp)) {
                Text(item.courseName, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = InkDark)
                if (item.termLabel.isNotBlank()) {
                    Text(item.termLabel, fontSize = 12.sp, color = InkGray, modifier = Modifier.padding(top = 3.dp))
                }
                Spacer(Modifier.height(14.dp))
                GradeDetailLine("总评成绩", item.scoreText)
                item.numericScore?.let { GradeDetailLine("百分制成绩", "%.1f".format(it).removeSuffix(".0")) }
                item.gpa?.let { GradeDetailLine("课程绩点", "%.2f".format(it)) }
                GradeDetailLine("学分", "%.1f".format(item.credit))
                if (item.courseNature.isNotBlank()) GradeDetailLine("课程性质", item.courseNature)
                if (item.examMethod.isNotBlank()) GradeDetailLine("考核方式", item.examMethod)
                if (item.examNature.isNotBlank()) GradeDetailLine("考试性质", item.examNature)
                if (item.teacher.isNotBlank()) GradeDetailLine("任课教师", item.teacher)
                if (item.department.isNotBlank()) GradeDetailLine("开课学院", item.department)
                if (item.courseCode.isNotBlank()) GradeDetailLine("课程代码", item.courseCode)
                if (item.submittedAt.isNotBlank()) GradeDetailLine("提交时间", item.submittedAt)
            }
        }
    }
}

@Composable
private fun GradeStatCell(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            value,
            fontSize = 19.sp,
            lineHeight = 26.sp,
            fontWeight = FontWeight.Bold,
            color = InkDark,
            maxLines = 1,
            autoSize = TextAutoSize.StepBased(12.sp, 19.sp, 1.sp),
        )
        Spacer(Modifier.height(2.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center, color = InkGray)
    }
}

@Composable
private fun TermChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val bg = if (selected) BrandGreenSoft else if (IsDark) Color(0xFF28282F) else Color(0xFFF1F2F6)
    val fg = if (selected) BrandAccentText else InkMid
    Box(
        Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .liquidPress(pressedScale = 0.95f, haptic = HapticType.TICK, onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 6.dp),
    ) {
        Text(label, fontSize = 12.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal, color = fg)
    }
}

@Composable
private fun GradeRowCard(item: GradeItem, onClick: () -> Unit) {
    val highScore = (item.numericScore != null && item.numericScore >= 85.0) || item.scoreText in setOf("优秀", "优")
    val (pillBg, pillFg) = when {
        !item.passed -> (if (IsDark) Color(0xFF3A1F1F) else Color(0xFFFDECEC)) to (if (IsDark) Color(0xFFF19994) else Color(0xFFD43C3C))
        highScore -> (if (IsDark) Color(0xFF173428) else Color(0xFFE4F7EF)) to (if (IsDark) Color(0xFF7FDCA8) else Color(0xFF179669))
        else -> BrandGreenSoft to BrandAccentText
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(CardWhite)
            .liquidPress(pressedScale = 0.985f, pressedAlpha = 0.92f, haptic = HapticType.TAP, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                item.courseName,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = InkDark,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val metaParts = buildList {
                if (item.courseNature.isNotBlank()) add(item.courseNature)
                add("${"%.1f".format(item.credit).removeSuffix(".0")} 学分")
                if (item.gpa != null) add("绩点 ${"%.2f".format(item.gpa)}")
                if (item.examNature.isNotBlank() && item.examNature != "正常考试") add(item.examNature)
            }
            Text(
                metaParts.joinToString(" · "),
                fontSize = 12.sp,
                color = InkGray,
                modifier = Modifier.padding(top = 3.dp),
            )
        }
        Spacer(Modifier.width(12.dp))
        Box(
            Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(pillBg)
                .padding(horizontal = 11.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(item.scoreText, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = pillFg)
        }
    }
}

@Composable
private fun GradeDetailLine(label: String, value: String) {
    Column {
        AdaptivePair(
            modifier = Modifier.padding(vertical = 9.dp),
            leading = { Text(label, fontSize = 13.sp, color = InkGray) },
        ) {
            Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = InkDark)
        }
        HorizontalDivider(color = Hairline)
    }
}
