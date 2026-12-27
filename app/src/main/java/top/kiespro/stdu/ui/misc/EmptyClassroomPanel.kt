package top.kiespro.stdu.ui.misc

import top.kiespro.stdu.ui.campusmap.ClassroomDirections

import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.kiespro.stdu.data.academic.EmptyClassroom
import top.kiespro.stdu.data.academic.RoomFreeSpan
import top.kiespro.stdu.data.academic.STDU_ROOM_TYPES
import top.kiespro.stdu.data.academic.TermSpec
import top.kiespro.stdu.data.model.STDU_CAMPUSES
import top.kiespro.stdu.data.model.campusById
import top.kiespro.stdu.ui.adaptive.AdaptivePair
import top.kiespro.stdu.ui.theme.*

private val DAY_LABELS = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")
private val ROOM_NUM_REGEX = Regex("""\d+""")
private const val PERIOD_COLUMNS = 5

internal fun classroomPeriodsLabel(periods: Set<Int>, maxPeriod: Int): String {
    if (periods.isEmpty()) return "未选择"
    if ((1..maxPeriod).all { it in periods } && periods.size == maxPeriod) return "全天"
    if (periods.size == 1) return "第${periods.first()}节"

    val sorted = periods.sorted()
    val ranges = mutableListOf<String>()
    var start = sorted.first()
    sorted.forEachIndexed { index, end ->
        val next = sorted.getOrNull(index + 1)
        if (next != end + 1) {
            ranges += if (start == end) "$end" else "$start-$end"
            if (next != null) start = next
        }
    }
    return ranges.joinToString("、", postfix = "节")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EmptyClassroomPanel(
    state: MiscUiState,
    currentTerm: TermSpec,
    maxWeeks: Int,
    onSelectCampus: (String) -> Unit,
    onSelectBuildingName: (String) -> Unit,
    onSelectRoomType: (String) -> Unit,
    onSelectWeek: (Int) -> Unit,
    onSelectDay: (Int) -> Unit,
    onTogglePeriod: (Int) -> Unit,
    onSetPeriods: (Set<Int>) -> Unit,
    onKeywordChange: (String) -> Unit,
    onToggleSortByFreeDuration: () -> Unit,
    onRetryFreeSpans: () -> Unit,
) {
    var filterExpanded by remember { mutableStateOf(false) }
    var expandCustomPeriods by remember { mutableStateOf(false) }
    var detailRoom by remember { mutableStateOf<EmptyClassroom?>(null) }
    val collapsedBuildings = remember { mutableStateMapOf<String, Boolean>() }

    val buildingCounts = remember(state.rooms) {
        state.rooms.groupingBy { it.building }.eachCount()
    }
    val buildingNames = remember(state.rooms) {
        state.rooms.map { it.building }.distinct()
    }
    val filteredRooms = remember(state.rooms, state.selectedBuildingName, state.roomKeyword) {
        val kw = state.roomKeyword.trim()
        state.rooms.filter { room ->
            val matchBuilding = state.selectedBuildingName.isBlank() || room.building == state.selectedBuildingName
            val matchKw = kw.isBlank() ||
                room.name.contains(kw, ignoreCase = true) ||
                room.building.contains(kw, ignoreCase = true) ||
                room.roomType.contains(kw, ignoreCase = true)
            matchBuilding && matchKw
        }
    }
    val grouped = remember(filteredRooms, state.roomFreeSpans, state.sortRoomsByFreeDuration) {
        val comparator = if (state.sortRoomsByFreeDuration && state.roomFreeSpans.isNotEmpty()) {
            Comparator<EmptyClassroom> { a, b ->
                val sa = state.roomFreeSpans[a.id]
                val sb = state.roomFreeSpans[b.id]
                val countCmp = (sb?.periodCount ?: -1).compareTo(sa?.periodCount ?: -1)
                if (countCmp != 0) return@Comparator countCmp
                val exactCmp = (if (sb?.exact == true) 1 else 0).compareTo(if (sa?.exact == true) 1 else 0)
                if (exactCmp != 0) return@Comparator exactCmp
                ROOM_NATURAL_COMPARATOR.compare(a, b)
            }
        } else {
            ROOM_NATURAL_COMPARATOR
        }
        filteredRooms
            .groupBy { it.building }
            .mapValues { (_, list) -> list.sortedWith(comparator) }
    }

    val campusInfo = campusById(state.campusId)
    val dayLabel = DAY_LABELS.getOrElse(state.dayOfWeek - 1) { "周一" }
    val periodsSummary = remember(state.selectedPeriods, state.maxPeriod) {
        classroomPeriodsLabel(state.selectedPeriods, state.maxPeriod)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 108.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 1) 顶部一体控制卡：校区 + 当前时段 + 快捷节次 + 折叠高级筛选
        item {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(CardWhite)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // 第一行：校区徽标 + 时间摘要 + 筛选按钮
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FlowRow(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(BrandGreenSoft)
                                .clickable { filterExpanded = !filterExpanded }
                                .heightIn(min = 32.dp)
                                .padding(horizontal = 9.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Icon(
                                Icons.Outlined.LocationOn,
                                null,
                                modifier = Modifier.size(13.dp),
                                tint = BrandIcon,
                            )
                            Text(
                                campusInfo.shortName,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = BrandAccentText,
                            )
                        }

                        Text(
                            "第${state.week}周 · $dayLabel · $periodsSummary",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = InkDark,
                            modifier = Modifier.clickable { filterExpanded = !filterExpanded },
                        )
                    }

                    Row(
                        Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(if (filterExpanded) BrandGreen else if (IsDark) Color(0xFF28282F) else Color(0xFFF2F3F7))
                            .clickable { filterExpanded = !filterExpanded }
                            .heightIn(min = 34.dp)
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            Icons.Outlined.Tune,
                            null,
                            modifier = Modifier.size(14.dp),
                            tint = if (filterExpanded) BrandOnColor else InkMid,
                        )
                        Text(
                            if (filterExpanded) "收起" else "筛选",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (filterExpanded) BrandOnColor else InkMid,
                        )
                    }
                }

                // 第二行：快捷时段胶囊
                val presets = listOf(
                    "1-2节" to setOf(1, 2),
                    "3-4节" to setOf(3, 4),
                    "5-6节" to setOf(5, 6),
                    "7-8节" to setOf(7, 8),
                    "9-10节" to setOf(9, 10),
                    "全天" to (1..state.maxPeriod).toSet(),
                )
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    presets.forEach { (label, set) ->
                        SoftPill(
                            label = label,
                            selected = state.selectedPeriods == set,
                            onClick = { onSetPeriods(set) },
                        )
                    }
                }

                // 展开区：校区临时切换 / 周次 / 星期 / 逐节自选 / 教室类型
                AnimatedVisibility(
                    visible = filterExpanded,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically(),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        HorizontalDivider(thickness = 0.5.dp, color = Hairline)

                        // 校区临时切换
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            AdaptivePair(
                                leading = { Text("查询校区", style = MaterialTheme.typography.titleSmall, color = InkMid) },
                            ) {
                                Text(currentTerm.label, style = MaterialTheme.typography.bodySmall, color = InkGray)
                            }
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                STDU_CAMPUSES.forEach { campus ->
                                    SoftPill(
                                        label = campus.shortName,
                                        selected = state.campusId == campus.id,
                                        onClick = { onSelectCampus(campus.id) },
                                    )
                                }
                            }
                            FlowRow {
                                Text("更改默认校区请前往", style = MaterialTheme.typography.bodySmall, color = InkGray)
                                Text("「我的 → 所在校区」", style = MaterialTheme.typography.bodySmall, color = InkGray)
                            }
                        }

                        // 周次与星期
                        AdaptivePair(
                            leading = { Text("周次与星期", style = MaterialTheme.typography.titleSmall, color = InkMid) },
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                StepButton("−") { onSelectWeek(state.week - 1) }
                                Text("第 ${state.week} 周", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = InkDark)
                                StepButton("+") { onSelectWeek((state.week + 1).coerceAtMost(maxWeeks.coerceAtLeast(1))) }
                            }
                        }
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            DAY_LABELS.forEachIndexed { idx, label ->
                                val day = idx + 1
                                val selected = state.dayOfWeek == day
                                val bg = if (selected) BrandGreen else if (IsDark) Color(0xFF28282F) else Color(0xFFF2F3F7)
                                val fg = if (selected) BrandOnColor else InkMid
                                Box(
                                    Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(bg)
                                        .clickable { onSelectDay(day) }
                                        .heightIn(min = 38.dp)
                                        .padding(vertical = 7.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        label.removePrefix("周"),
                                        fontSize = 12.sp,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                        color = fg,
                                    )
                                }
                            }
                        }

                        // 单节自选
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                FlowRow(
                                    modifier = Modifier.weight(1f),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    itemVerticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text("逐节自选", style = MaterialTheme.typography.titleSmall, color = InkMid)
                                    Text("已选 $periodsSummary", style = MaterialTheme.typography.bodySmall, color = InkMid)
                                }
                                Text(
                                    if (expandCustomPeriods) "收起" else "展开",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = BrandAccentText,
                                    modifier = Modifier
                                        .clickable { expandCustomPeriods = !expandCustomPeriods }
                                        .padding(vertical = 6.dp),
                                )
                            }
                            if (expandCustomPeriods) {
                                val rows = remember(state.maxPeriod) {
                                    (1..state.maxPeriod).chunked(PERIOD_COLUMNS)
                                }
                                rows.forEach { periods ->
                                    Row(
                                        Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        periods.forEach { p ->
                                            SoftPill(
                                                label = "${p}节",
                                                selected = p in state.selectedPeriods,
                                                onClick = { onTogglePeriod(p) },
                                                modifier = Modifier.weight(1f),
                                                periodCell = true,
                                            )
                                        }
                                        repeat(PERIOD_COLUMNS - periods.size) {
                                            Spacer(Modifier.weight(1f))
                                        }
                                    }
                                }
                            }
                        }

                        // 教室类型
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("教室类型", style = MaterialTheme.typography.titleSmall, color = InkMid)
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(7.dp),
                            ) {
                                STDU_ROOM_TYPES.forEach { rt ->
                                    SoftPill(
                                        label = rt.name,
                                        selected = state.roomTypeId == rt.id,
                                        onClick = { onSelectRoomType(rt.id) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 2) 错误提示
        state.roomsError?.let { err ->
            item {
                val errBg = if (IsDark) Color(0xFF3A1F1F) else Color(0xFFFDECEC)
                val errFg = if (IsDark) Color(0xFFF19994) else Color(0xFFD43C3C)
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(errBg)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                ) {
                    Text(err, fontSize = 12.sp, color = errFg)
                }
            }
        }

        // 3) 首次加载中 / 空状态 / 规整空教室列表
        if (state.roomsLoading && state.rooms.isEmpty()) {
            item {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(CardWhite)
                        .padding(vertical = 40.dp, horizontal = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(26.dp), strokeWidth = 2.5.dp, color = BrandGreen)
                    Text("正在加载${campusInfo.shortName}全部空教室…", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = InkDark)
                    Text("第${state.week}周 · $dayLabel · $periodsSummary", fontSize = 12.sp, color = InkGray)
                }
            }
        } else if (state.roomsQueried && state.rooms.isEmpty() && state.roomsError == null) {
            item {
                EmptyHintCard(
                    title = "当前时段暂无空闲教室",
                    subtitle = "可以切换上方的节次标签，或点击「筛选」更换周次/星期",
                )
            }
        } else if (state.rooms.isNotEmpty()) {
            // 轻盈胶囊搜索栏 + 久空优先排序切换
            item {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SearchCapsuleBar(
                        keyword = state.roomKeyword,
                        onKeywordChange = onKeywordChange,
                        totalCount = filteredRooms.size,
                        loading = state.roomsLoading,
                        modifier = Modifier.weight(1f),
                    )
                    DurationSortChip(
                        active = state.sortRoomsByFreeDuration,
                        onClick = onToggleSortByFreeDuration,
                    )
                }
            }

            if (state.roomFreeSpansLoading) {
                item(key = "free-spans-loading") {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(12.dp),
                            strokeWidth = 1.8.dp,
                            color = BrandGreen,
                        )
                        Text("正在计算各教室连续空闲时段…", fontSize = 11.sp, color = InkGray)
                    }
                }
            } else if (state.roomFreeSpansError) {
                item(key = "free-spans-error") {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (IsDark) Color(0xFF28282F) else Color(0xFFF0F1F5))
                            .clickable(onClick = onRetryFreeSpans)
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text("未能获取后续节次占用，暂无法标注连续空闲", style = MaterialTheme.typography.bodySmall, color = InkMid, modifier = Modifier.weight(1f))
                        Text("重试", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = BrandAccentText)
                    }
                }
            }

            // 教学楼快捷筛选条（高对比胶囊，本地即时筛选）
            if (buildingNames.size > 1) {
                item {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        BuildingTabChip(
                            label = "全部",
                            count = state.rooms.size,
                            selected = state.selectedBuildingName.isBlank(),
                            onClick = { onSelectBuildingName("") },
                        )
                        buildingNames.forEach { bName ->
                            BuildingTabChip(
                                label = bName,
                                count = buildingCounts[bName] ?: 0,
                                selected = state.selectedBuildingName == bName,
                                onClick = { onSelectBuildingName(bName) },
                            )
                        }
                    }
                }
            }

            if (filteredRooms.isEmpty()) {
                item {
                    EmptyHintCard(
                        title = "没有匹配「${state.roomKeyword.trim()}」的空教室",
                        subtitle = "请检查教室号或清空搜索关键词",
                    )
                }
            } else {
                grouped.forEach { (building, list) ->
                    item(key = "building-$building") {
                        val collapsed = collapsedBuildings[building] == true
                        BuildingGridCard(
                            building = building,
                            rooms = list,
                            freeSpans = state.roomFreeSpans,
                            spansLoading = state.roomFreeSpansLoading,
                            collapsed = collapsed,
                            onToggleCollapse = { collapsedBuildings[building] = !collapsed },
                            onRoomClick = { detailRoom = it },
                        )
                    }
                }
            }
        }
    }

    // 点击教室格子弹出完整信息
    detailRoom?.let { room ->
        ModalBottomSheet(
            onDismissRequest = { detailRoom = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = SheetColor,
        ) {
            RoomDetailSheet(
                room = room,
                timeSummary = "第${state.week}周 · $dayLabel · $periodsSummary",
                span = state.roomFreeSpans[room.id],
                spansLoading = state.roomFreeSpansLoading,
                maxPeriod = state.maxPeriod,
            )
        }
    }
}

@Composable
private fun SearchCapsuleBar(
    keyword: String,
    onKeywordChange: (String) -> Unit,
    totalCount: Int,
    loading: Boolean,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .height(42.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(CardWhite)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(Icons.Outlined.Search, null, tint = InkGray, modifier = Modifier.size(18.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (keyword.isEmpty()) {
                Text("搜索教室号或教学楼，如 201", fontSize = 13.sp, color = InkGray, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            BasicTextField(
                value = keyword,
                onValueChange = onKeywordChange,
                singleLine = true,
                textStyle = TextStyle(fontSize = 14.sp, color = InkDark),
                cursorBrush = SolidColor(BrandGreen),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (keyword.isNotEmpty()) {
            Box(
                Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(if (IsDark) Color(0xFF34343D) else Color(0xFFE7E8EE))
                    .clickable { onKeywordChange("") },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Outlined.Close, "清空", tint = InkMid, modifier = Modifier.size(13.dp))
            }
        }
        if (loading) {
            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = BrandGreen)
        } else {
            Text(
                "$totalCount 间",
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = BrandAccentText,
            )
        }
    }
}

@Composable
private fun DurationSortChip(active: Boolean, onClick: () -> Unit) {
    val bg = if (active) BrandGreen else CardWhite
    val fg = if (active) BrandOnColor else InkMid
    Row(
        Modifier
            .height(42.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            Icons.Outlined.Schedule,
            contentDescription = null,
            tint = fg,
            modifier = Modifier.size(15.dp),
        )
        Text(
            "久空优先",
            fontSize = 12.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
            color = fg,
            maxLines = 1,
        )
    }
}

@Composable
private fun BuildingTabChip(
    label: String,
    count: Int,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val bg = if (selected) BrandGreen else CardWhite
    val textColor = if (selected) BrandOnColor else InkDark
    val countColor = if (selected) BrandOnColor.copy(alpha = 0.80f) else InkGray
    Row(
        Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .heightIn(min = 38.dp)
            .padding(horizontal = 13.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(label, fontSize = 13.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium, color = textColor)
        Text("$count", fontSize = 11.sp, color = countColor)
    }
}

@Composable
private fun SoftPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    periodCell: Boolean = false,
) {
    val bg = if (selected) BrandGreenSoft else if (IsDark) Color(0xFF28282F) else Color(0xFFF2F3F7)
    val fg = if (selected) BrandAccentText else InkMid
    Box(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .heightIn(min = 36.dp)
            .padding(horizontal = if (periodCell) 1.dp else 11.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = fg,
            maxLines = 1,
            autoSize = if (periodCell) TextAutoSize.StepBased(9.sp, 12.sp) else null,
        )
    }
}

@Composable
private fun StepButton(symbol: String, onClick: () -> Unit) {
    Box(
        Modifier
            .sizeIn(minWidth = 32.dp, minHeight = 32.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (IsDark) Color(0xFF28282F) else Color(0xFFF2F3F7))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(symbol, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, color = InkDark)
    }
}

@Composable
private fun BuildingGridCard(
    building: String,
    rooms: List<EmptyClassroom>,
    freeSpans: Map<String, RoomFreeSpan>,
    spansLoading: Boolean,
    collapsed: Boolean,
    onToggleCollapse: () -> Unit,
    onRoomClick: (EmptyClassroom) -> Unit,
) {
    val rows = remember(rooms) { rooms.chunked(3) }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(CardWhite)
            .padding(14.dp),
    ) {
        // 教学楼标题行（支持点击折叠/展开）
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickable(onClick = onToggleCollapse)
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                Modifier
                    .width(3.5.dp)
                    .height(16.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(BrandGreen),
            )
            Text(
                building,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = InkDark,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Box(
                Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(BrandGreenSoft)
                    .padding(horizontal = 9.dp, vertical = 3.dp),
            ) {
                Text("${rooms.size} 间", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = BrandAccentText)
            }
            Icon(
                if (collapsed) Icons.Outlined.ExpandMore else Icons.Outlined.ExpandLess,
                contentDescription = if (collapsed) "展开" else "收起",
                tint = InkGray,
                modifier = Modifier.size(18.dp),
            )
        }

        AnimatedVisibility(
            visible = !collapsed,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically(),
        ) {
            Column(
                Modifier.padding(top = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                rows.forEach { rowRooms ->
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        rowRooms.forEach { room ->
                            RoomGridCell(
                                room = room,
                                building = building,
                                span = freeSpans[room.id],
                                spansLoading = spansLoading,
                                onClick = { onRoomClick(room) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        repeat(3 - rowRooms.size) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RoomGridCell(
    room: EmptyClassroom,
    building: String,
    span: RoomFreeSpan?,
    spansLoading: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isLongFree = span != null && (span.untilDayEnd || span.periodCount >= 4)
    val isShortFree = span != null && span.exact && !span.untilDayEnd && span.periodCount <= 1
    val bg = when {
        isLongFree -> BrandGreenSoft.copy(alpha = if (IsDark) 0.52f else 0.55f)
        else -> if (IsDark) Color(0xFF24242B) else Color(0xFFF6F7FA)
    }
    val spanColor = when {
        isLongFree -> BrandAccentText
        isShortFree -> if (IsDark) Color(0xFFE8B46A) else Color(0xFFB36B00)
        else -> InkMid
    }
    val displayName = remember(room.name, building) {
        if (room.name.length > 7 && room.name.startsWith(building)) {
            val trimmed = room.name.removePrefix(building).trimStart('-', ' ')
            if (trimmed.length >= 2) trimmed else room.name
        } else {
            room.name
        }
    }
    val metaText = remember(room.seats, room.roomType) {
        buildList {
            if (room.seats > 0) add("${room.seats}座")
            val typeShort = room.roomType.removeSuffix("教室").trim()
            if (typeShort.isNotBlank()) add(typeShort)
        }.joinToString(" · ")
    }
    val spanSubMeta = remember(span, room.seats, room.roomType) {
        if (span == null) ""
        else buildList {
            add(span.compactCountLabel())
            when {
                room.seats > 0 -> add("${room.seats}座")
                else -> {
                    val typeShort = room.roomType.removeSuffix("教室").trim()
                    if (typeShort.isNotBlank()) add(typeShort)
                }
            }
        }.joinToString(" · ")
    }

    Column(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 9.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            displayName,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = InkDark,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        when {
            span != null -> {
                Text(
                    span.compactUntilLabel(),
                    fontSize = 11.sp,
                    fontWeight = if (isLongFree) FontWeight.SemiBold else FontWeight.Medium,
                    color = spanColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    spanSubMeta,
                    fontSize = 10.5.sp,
                    color = InkGray,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            spansLoading -> {
                Text(
                    "计算空闲…",
                    fontSize = 11.sp,
                    color = InkGray,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    metaText.ifBlank { "空闲" },
                    fontSize = 10.5.sp,
                    color = InkGray,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            else -> {
                Text(
                    metaText.ifBlank { "空闲" },
                    fontSize = 11.sp,
                    color = InkGray,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RoomDetailSheet(
    room: EmptyClassroom,
    timeSummary: String,
    span: RoomFreeSpan?,
    spansLoading: Boolean,
    maxPeriod: Int,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp)
            .padding(bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(room.name, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = InkDark)
        if (span != null) {
            val effectiveMax = maxOf(maxPeriod, span.endPeriod)
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(BrandGreenSoft)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    span.fullSummaryLabel(),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = BrandAccentText,
                )
                Text(
                    span.detailSubtitle(),
                    fontSize = 12.sp,
                    color = InkMid,
                )
                Spacer(Modifier.height(2.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for (p in span.startPeriod..effectiveMax) {
                        val inContinuous = p in span.startPeriod..span.endPeriod
                        val isLaterFree = !inContinuous && p in span.freePeriodsInRest
                        val isUnknown = p in span.unknownPeriodsInRest
                        val pillBg = when {
                            inContinuous -> BrandGreen
                            isLaterFree -> CardWhite
                            else -> if (IsDark) Color(0xFF282830) else Color(0xFFE7E8EE)
                        }
                        val pillFg = when {
                            inContinuous -> BrandOnColor
                            isLaterFree -> BrandAccentText
                            else -> InkGray
                        }
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(pillBg)
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            Text(
                                if (isUnknown) "${p}?" else "${p}节",
                                fontSize = 11.sp,
                                fontWeight = if (inContinuous || isLaterFree) FontWeight.SemiBold else FontWeight.Normal,
                                color = pillFg,
                            )
                        }
                    }
                }
                Text(
                    "深色为当前连续空闲，亮色为后续仍空，灰色为有课",
                    fontSize = 11.sp,
                    color = InkGray,
                )
            }
        } else {
            Text(
                if (spansLoading) "当前空闲：$timeSummary · 正在计算连续空闲…" else "当前空闲：$timeSummary",
                fontSize = 13.sp,
                color = BrandAccentText,
                fontWeight = FontWeight.Medium,
            )
        }
        HorizontalDivider(thickness = 0.5.dp, color = Hairline)
        RoomDetailRow("查询时段", timeSummary)
        RoomDetailRow("所属校区", room.campus)
        RoomDetailRow("教学楼", room.building)
        ClassroomDirections(room.name, room.campus, room.building)
        if (room.floor.isNotBlank()) RoomDetailRow("楼层", "${room.floor} 楼")
        if (room.roomType.isNotBlank()) RoomDetailRow("教室类型", room.roomType)
        if (room.seats > 0) RoomDetailRow("座位数", "${room.seats} 座")
        if (room.examSeats > 0) RoomDetailRow("考场座位数", "${room.examSeats} 座")
        if (room.department.isNotBlank()) RoomDetailRow("管理部门", room.department)
    }
}

@Composable
private fun RoomDetailRow(label: String, value: String) {
    AdaptivePair(
        leading = { Text(label, style = MaterialTheme.typography.bodyMedium, color = InkGray) },
    ) {
        Text(value.ifBlank { "—" }, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = InkDark)
    }
}

@Composable
private fun EmptyHintCard(title: String, subtitle: String) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(CardWhite)
            .padding(vertical = 36.dp, horizontal = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(Icons.Outlined.MeetingRoom, null, tint = InkGray, modifier = Modifier.size(34.dp))
        Text(title, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = InkDark)
        Text(subtitle, fontSize = 12.sp, color = InkGray)
    }
}

/** 按楼层与教室号自然排序（如 101, 102, ..., 201, 202） */
private val ROOM_NATURAL_COMPARATOR = Comparator<EmptyClassroom> { a, b ->
    val fa = a.floor.toIntOrNull()
    val fb = b.floor.toIntOrNull()
    if (fa != null && fb != null && fa != fb) return@Comparator fa.compareTo(fb)
    val na = ROOM_NUM_REGEX.find(a.name)?.value?.toIntOrNull()
    val nb = ROOM_NUM_REGEX.find(b.name)?.value?.toIntOrNull()
    if (na != null && nb != null && na != nb) return@Comparator na.compareTo(nb)
    a.name.compareTo(b.name)
}
