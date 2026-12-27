package top.kiespro.stdu.ui.misc

import top.kiespro.stdu.ui.campusmap.ClassroomDirections

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.EventNote
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import top.kiespro.stdu.data.academic.*
import top.kiespro.stdu.ui.glass.HapticType
import top.kiespro.stdu.ui.glass.liquidPress
import top.kiespro.stdu.ui.profile.SettingsHint
import top.kiespro.stdu.ui.theme.*
import java.time.Instant
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** 只在可见时更新场次状态，跨过考试结束时间不需要重新请求教务。 */
@Composable
private fun examClock(): LocalDateTime {
    val owner = LocalLifecycleOwner.current
    val now by produceState(LocalDateTime.now(EXAM_ZONE), owner) {
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                value = LocalDateTime.now(EXAM_ZONE)
                delay(60_000L - System.currentTimeMillis() % 60_000L)
            }
        }
    }
    return now
}

@Composable
internal fun examEntryText(state: ExamUiState?): String {
    val data = state?.data ?: return if (state?.error != null) "查询失败" else "查询中"
    val now = examClock()
    val text = remember(data, now) { summarizeExams(data.items, now).entryText }
    return if (state.showingCache) "缓存 · $text" else text
}

@Composable
internal fun ExamsPanel(
    state: ExamUiState,
    term: TermSpec,
    currentTerm: TermSpec,
    onSelectTerm: (TermSpec) -> Unit,
) {
    val now = examClock()
    val overview = remember(state.data, now) { state.data?.let { summarizeExams(it.items, now) } }
    val terms = remember(currentTerm) {
        (TermCalculator.selectableTerms(currentTerm) + currentTerm).distinct().sortedByDescending { it.rank }
    }
    var menuOpen by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Box {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(CardWhite)
                    .liquidPress(haptic = HapticType.TICK, onClick = { menuOpen = true })
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(term.label, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = InkDark)
                    val hint = when {
                        state.loading -> "正在查询考试安排…"
                        state.data != null -> {
                            val updated = Instant.ofEpochMilli(state.data.fetchedAt).atZone(EXAM_ZONE)
                                .format(DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.CHINA))
                            "共 ${state.data.items.size} 场 · 更新于 $updated"
                        }
                        else -> "正方教务"
                    }
                    Text(hint, fontSize = 12.sp, color = InkMid, modifier = Modifier.padding(top = 3.dp))
                }
                if (state.loading) {
                    CircularProgressIndicator(Modifier.size(16.dp), color = BrandAccentText, strokeWidth = 2.dp)
                }
                Icon(Icons.Outlined.ExpandMore, "切换学期", tint = InkMid)
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }, containerColor = SheetColor) {
                terms.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(option.label, color = if (option == term) BrandAccentText else InkDark) },
                        trailingIcon = { if (option == term) Icon(Icons.Outlined.Check, null, tint = BrandAccentText) },
                        onClick = {
                            menuOpen = false
                            onSelectTerm(option)
                        },
                    )
                }
            }
        }
        key(term) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = 12.dp, bottom = 112.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                state.error?.let { error ->
                    item { SettingsHint(if (state.showingCache) "$error（显示上次缓存）" else error, error = true) }
                }
                if (overview == null) return@LazyColumn
                if (overview.total == 0 && !state.loading) {
                    item {
                        Column(
                            Modifier.fillMaxWidth().padding(vertical = 48.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.AutoMirrored.Outlined.EventNote, null, tint = InkGray, modifier = Modifier.size(36.dp))
                            Text("该学期暂无考试安排", color = InkDark, fontSize = 15.sp)
                            Text("教务发布后可点右上角刷新", color = InkMid, fontSize = 12.sp)
                        }
                    }
                }
                listOf(
                    "未结束" to overview.remaining,
                    "时间待确认" to overview.pending,
                    "已结束" to overview.ended,
                ).forEach { (title, exams) ->
                    if (exams.isEmpty()) return@forEach
                    item { SettingsHint("$title · ${exams.size} 场") }
                    items(exams) { exam -> ExamCard(exam, now) }
                }
            }
        }
    }
}

@Composable
private fun ExamCard(exam: ExamItem, now: LocalDateTime) {
    val slot = exam.slot
    val status = slot?.statusAt(now)
    val badge = when (status) {
        ExamStatus.IN_PROGRESS -> "进行中"
        ExamStatus.UPCOMING -> when (val days = ChronoUnit.DAYS.between(now.toLocalDate(), slot.date)) {
            0L -> "今天"
            1L -> "明天"
            else -> "$days 天后"
        }
        else -> null
    }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(CardWhite).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                exam.courseName, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                color = if (status == ExamStatus.ENDED) InkMid else InkDark,
                modifier = Modifier.weight(1f),
            )
            if (badge != null) {
                Text(
                    badge, color = BrandAccentText, fontSize = 12.sp, fontWeight = FontWeight.Medium,
                    modifier = Modifier.background(BrandGreenSoft, RoundedCornerShape(8.dp))
                        .padding(horizontal = 9.dp, vertical = 4.dp),
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Schedule, null, tint = InkMid, modifier = Modifier.size(16.dp))
            Text(exam.time.ifBlank { "时间待定" }, fontSize = 14.sp, color = InkDark)
        }
        val venue = buildList {
            if (exam.campus.isNotBlank() && exam.campus !in exam.location) add(exam.campus)
            add(exam.location.ifBlank { "考场待定" })
            if (exam.seat.isNotBlank()) add("座位 ${exam.seat}")
        }.joinToString(" · ")
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.LocationOn, null, tint = InkMid, modifier = Modifier.size(16.dp))
            Text(venue, fontSize = 14.sp, color = InkDark)
        }
        val extra = listOf(exam.examName, exam.method, exam.note).filter { it.isNotBlank() }.joinToString(" · ")
        if (extra.isNotEmpty()) Text(extra, fontSize = 12.sp, color = InkMid)
        ClassroomDirections(exam.location, exam.campus)
    }
}
