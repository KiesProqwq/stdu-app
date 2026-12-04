package top.kiespro.stdu.ui.misc

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.LocalLibrary
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import top.kiespro.stdu.data.model.LibraryBookItem
import top.kiespro.stdu.data.model.LibraryBorrowStats
import top.kiespro.stdu.data.model.LibraryCampusScope
import top.kiespro.stdu.data.model.LibraryDocType
import top.kiespro.stdu.data.model.LibraryHoldingItem
import top.kiespro.stdu.data.model.LibrarySearchField
import top.kiespro.stdu.data.model.LibrarySortField
import top.kiespro.stdu.data.model.libraryLocationsForScope
import top.kiespro.stdu.ui.theme.BrandAccentText
import top.kiespro.stdu.ui.theme.BrandGreen
import top.kiespro.stdu.ui.theme.BrandGreenSoft
import top.kiespro.stdu.ui.theme.CardWhite
import top.kiespro.stdu.ui.theme.Hairline
import top.kiespro.stdu.ui.theme.InkDark
import top.kiespro.stdu.ui.theme.InkGray
import top.kiespro.stdu.ui.theme.InkMid
import top.kiespro.stdu.ui.theme.IsDark
import top.kiespro.stdu.ui.theme.SheetColor
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun LibraryPanel(
    state: MiscUiState,
    onRefreshStats: () -> Unit,
    onKeywordChange: (String) -> Unit,
    onSearch: () -> Unit,
    onSelectField: (LibrarySearchField) -> Unit,
    onSelectCampusScope: (LibraryCampusScope) -> Unit,
    onSelectLocation: (String) -> Unit,
    onSelectDocType: (LibraryDocType) -> Unit,
    onSelectSortField: (LibrarySortField) -> Unit,
    onLoadMore: () -> Unit,
    onOpenBook: (LibraryBookItem) -> Unit,
    onDismissBook: () -> Unit,
) {
    var filterExpanded by remember { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current

    val locationsForScope = remember(state.libraryCampusScope) {
        libraryLocationsForScope(state.libraryCampusScope)
    }
    val facetCountMap = remember(state.libraryLocationFacets) {
        state.libraryLocationFacets.associate { it.code to it.count }
    }
    val selectedLocationLabel = remember(state.librarySelectedLocationCode, locationsForScope) {
        locationsForScope.firstOrNull { it.code == state.librarySelectedLocationCode }?.shortName.orEmpty()
    }
    val hasAdvancedFilter = state.librarySelectedLocationCode.isNotEmpty() ||
        state.libraryDocType != LibraryDocType.ALL ||
        state.librarySortField != LibrarySortField.RELEVANCE

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 108.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 1) 顶部紧凑借阅统计卡（门户接口 + 本地缓存回退）
        item {
            BorrowStatsCard(
                stats = state.libraryStats,
                loading = state.libraryStatsLoading,
                error = state.libraryStatsError,
                humanVerifyBlocked = state.libraryStatsHumanVerifyBlocked,
                onRefresh = onRefreshStats,
            )
        }

        // 2) 馆藏检索一体控制卡：搜索栏 + 校区切换 + 检索字段 + 折叠书库/类型/排序筛选
        item {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(CardWhite)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // 搜索输入行
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(SheetColor)
                            .padding(horizontal = 11.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Outlined.Search, null, tint = InkGray, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Box(Modifier.weight(1f)) {
                            if (state.libraryKeyword.isEmpty()) {
                                Text(
                                    "输入${state.libraryField.label}检索馆藏书目…",
                                    fontSize = 13.sp,
                                    color = InkGray,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            BasicTextField(
                                value = state.libraryKeyword,
                                onValueChange = onKeywordChange,
                                singleLine = true,
                                textStyle = TextStyle(fontSize = 14.sp, color = InkDark),
                                cursorBrush = SolidColor(BrandGreen),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                keyboardActions = KeyboardActions(onSearch = {
                                    keyboard?.hide()
                                    onSearch()
                                }),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        if (state.libraryKeyword.isNotEmpty()) {
                            Icon(
                                Icons.Outlined.Close,
                                contentDescription = "清空",
                                tint = InkGray,
                                modifier = Modifier
                                    .size(18.dp)
                                    .clickable { onKeywordChange("") },
                            )
                        }
                    }

                    Box(
                        Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(BrandGreen)
                            .clickable(enabled = !state.librarySearching) {
                                keyboard?.hide()
                                onSearch()
                            }
                            .padding(horizontal = 14.dp, vertical = 9.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (state.librarySearching) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = Color.White,
                            )
                        } else {
                            Text("检索", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                        }
                    }
                }

                // 校区三选一分段条（默认跟随「我的 → 所在校区」）
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(SheetColor)
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    LibraryCampusScope.entries.forEach { scope ->
                        val active = state.libraryCampusScope == scope
                        Box(
                            Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(9.dp))
                                .background(if (active) BrandGreen else Color.Transparent)
                                .clickable { onSelectCampusScope(scope) }
                                .padding(vertical = 7.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                scope.label,
                                fontSize = 12.sp,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (active) Color.White else InkMid,
                                maxLines = 1,
                            )
                        }
                    }
                }

                // 检索字段快捷条 + 展开更多筛选按钮
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        Modifier
                            .weight(1f)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        LibrarySearchField.entries.forEach { field ->
                            LibChip(
                                label = field.label,
                                selected = state.libraryField == field,
                                onClick = { onSelectField(field) },
                            )
                        }
                    }

                    Row(
                        Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (filterExpanded || hasAdvancedFilter) BrandGreenSoft else SheetColor)
                            .clickable { filterExpanded = !filterExpanded }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            Icons.Outlined.Tune,
                            contentDescription = "更多筛选",
                            tint = if (filterExpanded || hasAdvancedFilter) BrandAccentText else InkMid,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            "书库",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (filterExpanded || hasAdvancedFilter) BrandAccentText else InkMid,
                        )
                        if (hasAdvancedFilter) {
                            Box(
                                Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(BrandGreen)
                            )
                        }
                    }
                }

                // 折叠区：具体楼层书库 + 文献类型 + 排序
                AnimatedVisibility(
                    visible = filterExpanded,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut(),
                ) {
                    Column(
                        Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        HorizontalDivider(thickness = 0.5.dp, color = Hairline)

                        // 具体楼层书库
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                "${state.libraryCampusScope.label} · 楼层 / 书库",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = InkMid,
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                LibChip(
                                    label = "全部${state.libraryCampusScope.shortLabel}",
                                    selected = state.librarySelectedLocationCode.isEmpty(),
                                    onClick = { onSelectLocation("") },
                                )
                                locationsForScope.forEach { loc ->
                                    val count = facetCountMap[loc.code]
                                    val label = if (count != null && count > 0) "${loc.shortName} ($count)" else loc.shortName
                                    LibChip(
                                        label = label,
                                        selected = state.librarySelectedLocationCode == loc.code,
                                        onClick = { onSelectLocation(loc.code) },
                                    )
                                }
                            }
                        }

                        // 文献类型
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("文献类型", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = InkMid)
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                LibraryDocType.entries.forEach { dt ->
                                    LibChip(
                                        label = dt.label,
                                        selected = state.libraryDocType == dt,
                                        onClick = { onSelectDocType(dt) },
                                    )
                                }
                            }
                        }

                        // 排序方式
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("排序方式", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = InkMid)
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                LibrarySortField.entries.forEach { sf ->
                                    LibChip(
                                        label = sf.label,
                                        selected = state.librarySortField == sf,
                                        onClick = { onSelectSortField(sf) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 3) 检索错误提示
        if (state.librarySearchError != null) {
            item {
                val errBg = if (IsDark) Color(0x33C0392B) else Color(0xFFFFF1F0)
                val errFg = if (IsDark) Color(0xFFFF9B95) else Color(0xFFD64541)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(errBg)
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(state.librarySearchError, fontSize = 12.sp, color = errFg, modifier = Modifier.weight(1f))
                    Text(
                        "重试",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = errFg,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onSearch)
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
        }

        // 4) 检索结果区域
        when {
            state.librarySearching && state.libraryBooks.isEmpty() -> {
                item {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(CardWhite)
                            .padding(vertical = 36.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(24.dp),
                                strokeWidth = 2.4.dp,
                                color = BrandGreen,
                            )
                            Spacer(Modifier.height(10.dp))
                            Text(
                                "正在检索${state.libraryCampusScope.label}馆藏…",
                                fontSize = 13.sp,
                                color = InkGray,
                            )
                        }
                    }
                }
            }

            !state.librarySearched -> {
                item {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(CardWhite)
                            .padding(horizontal = 20.dp, vertical = 28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Icon(
                            Icons.Outlined.LocalLibrary,
                            contentDescription = null,
                            tint = BrandGreen.copy(alpha = 0.7f),
                            modifier = Modifier.size(34.dp),
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "搜索馆藏书目",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = InkDark,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "输入书名、作者、ISBN 或索书号查询，点击书目查看馆藏位置",
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                            color = InkGray,
                        )
                    }
                }
            }

            state.libraryBooks.isEmpty() && state.librarySearchError == null -> {
                item {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(CardWhite)
                            .padding(horizontal = 20.dp, vertical = 28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            "未在${selectedLocationLabel.ifBlank { state.libraryCampusScope.label }}找到相关馆藏",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            color = InkDark,
                        )
                        if (state.libraryCampusScope != LibraryCampusScope.ALL || state.librarySelectedLocationCode.isNotEmpty()) {
                            Spacer(Modifier.height(12.dp))
                            Text(
                                "切换到「全部校区」重试",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = BrandAccentText,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(BrandGreenSoft)
                                    .clickable { onSelectCampusScope(LibraryCampusScope.ALL) }
                                    .padding(horizontal = 14.dp, vertical = 7.dp),
                            )
                        }
                    }
                }
            }

            else -> {
                // 结果统计头
                item {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            "共 ${state.libraryTotal} 条馆藏 · ${state.libraryCampusScope.label}",
                            fontSize = 12.sp,
                            color = InkGray,
                            modifier = Modifier.weight(1f),
                        )
                        if (selectedLocationLabel.isNotEmpty()) {
                            Row(
                                Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(BrandGreenSoft)
                                    .clickable { onSelectLocation("") }
                                    .padding(horizontal = 8.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Text(selectedLocationLabel, fontSize = 11.sp, color = BrandAccentText)
                                Icon(Icons.Outlined.Close, "清除书库筛选", tint = BrandAccentText, modifier = Modifier.size(12.dp))
                            }
                        }
                    }
                }

                items(
                    items = state.libraryBooks,
                    key = { it.marcRecNo.ifBlank { "${it.title}|${it.callNo}|${it.pubYear}" } },
                ) { book ->
                    BookResultCard(book = book, onClick = { onOpenBook(book) })
                }

                if (state.libraryBooks.size < state.libraryTotal) {
                    item {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(CardWhite)
                                .clickable(enabled = !state.libraryLoadingMore, onClick = onLoadMore)
                                .padding(vertical = 13.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (state.libraryLoadingMore) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(15.dp),
                                        strokeWidth = 2.dp,
                                        color = BrandGreen,
                                    )
                                    Text("加载中…", fontSize = 13.sp, color = InkMid)
                                }
                            } else {
                                Text(
                                    "加载更多（已显示 ${state.libraryBooks.size} / ${state.libraryTotal}）",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = BrandAccentText,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // 5) 单本馆藏明细 BottomSheet
    val selectedBook = state.librarySelectedBook
    if (selectedBook != null) {
        ModalBottomSheet(
            onDismissRequest = onDismissBook,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = CardWhite,
        ) {
            BookHoldingsSheet(
                book = selectedBook,
                campusScope = state.libraryCampusScope,
                loading = state.libraryHoldingsLoading,
                error = state.libraryHoldingsError,
                holdings = state.libraryHoldings,
                onRetry = { onOpenBook(selectedBook) },
            )
        }
    }
}

@Composable
private fun BorrowStatsCard(
    stats: LibraryBorrowStats?,
    loading: Boolean,
    error: String?,
    humanVerifyBlocked: Boolean,
    onRefresh: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(CardWhite)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    "我的借阅统计",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = InkDark,
                )
                val subtitle = when {
                    stats != null && stats.fetchedAt > 0L -> {
                        val fmt = SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date(stats.fetchedAt))
                        if (humanVerifyBlocked) "更新于 $fmt · 校园网可刷新" else "更新于 $fmt"
                    }
                    loading -> "正在同步…"
                    else -> "暂未同步"
                }
                Text(subtitle, fontSize = 11.sp, color = InkGray, modifier = Modifier.padding(top = 2.dp))
            }

            Row(
                Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(BrandGreenSoft)
                    .clickable(enabled = !loading, onClick = onRefresh)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (loading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(13.dp),
                        strokeWidth = 1.8.dp,
                        color = BrandAccentText,
                    )
                } else {
                    Icon(Icons.Outlined.Refresh, null, tint = BrandAccentText, modifier = Modifier.size(14.dp))
                }
                Spacer(Modifier.width(4.dp))
                Text(
                    if (loading) "同步中" else "刷新",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = BrandAccentText,
                )
            }
        }

        val overdueColor = if ((stats?.expiredCount ?: 0) > 0) {
            if (IsDark) Color(0xFFFF9B95) else Color(0xFFD64541)
        } else InkDark
        val expiringColor = if ((stats?.expiringCount ?: 0) > 0) {
            if (IsDark) Color(0xFFFFC069) else Color(0xFFD48806)
        } else InkDark

        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(SheetColor)
                .padding(vertical = 10.dp, horizontal = 6.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            BorrowStatCell("当前在借", stats?.borrowCount?.toString() ?: "—", BrandAccentText, Modifier.weight(1f))
            BorrowStatCell("即将到期", stats?.expiringCount?.toString() ?: "—", expiringColor, Modifier.weight(1f))
            BorrowStatCell("已逾期", stats?.expiredCount?.toString() ?: "—", overdueColor, Modifier.weight(1f))
            BorrowStatCell("历史借阅", stats?.historyCount?.toString() ?: "—", InkDark, Modifier.weight(1f))
        }

        if (!error.isNullOrBlank()) {
            val bg = if (humanVerifyBlocked) {
                if (IsDark) Color(0x2AD48806) else Color(0xFFFFFBE6)
            } else {
                if (IsDark) Color(0x33C0392B) else Color(0xFFFFF1F0)
            }
            val fg = if (humanVerifyBlocked) {
                if (IsDark) Color(0xFFFFD591) else Color(0xFFAD6800)
            } else {
                if (IsDark) Color(0xFFFF9B95) else Color(0xFFD64541)
            }
            Text(
                error,
                fontSize = 11.sp,
                lineHeight = 16.sp,
                color = fg,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(bg)
                    .padding(horizontal = 10.dp, vertical = 7.dp),
            )
        }
    }
}

@Composable
private fun BorrowStatCell(label: String, value: String, valueColor: Color, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = valueColor)
        Spacer(Modifier.height(2.dp))
        Text(label, fontSize = 11.sp, color = InkGray)
    }
}

@Composable
private fun BookResultCard(
    book: LibraryBookItem,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(CardWhite)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(
                book.title,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = InkDark,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            val metaParts = listOf(book.author, book.publisher, book.pubYear).filter { it.isNotBlank() }
            if (metaParts.isNotEmpty()) {
                Text(
                    metaParts.joinToString(" · "),
                    fontSize = 12.sp,
                    color = InkMid,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (book.callNo.isNotBlank()) {
                    Text(
                        book.callNo,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = BrandAccentText,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(BrandGreenSoft)
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                }
                if (book.docTypeName.isNotBlank()) {
                    Text(
                        book.docTypeName,
                        fontSize = 11.sp,
                        color = InkGray,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(SheetColor)
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                }
            }
        }

        Column(horizontalAlignment = Alignment.End) {
            Icon(
                Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                contentDescription = "查看馆藏",
                tint = InkGray,
                modifier = Modifier.size(20.dp),
            )
            Text("馆藏", fontSize = 11.sp, color = InkGray)
        }
    }
}

@Composable
private fun BookHoldingsSheet(
    book: LibraryBookItem,
    campusScope: LibraryCampusScope,
    loading: Boolean,
    error: String?,
    holdings: List<LibraryHoldingItem>,
    onRetry: () -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1500)
            copied = false
        }
    }

    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(book.title, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = InkDark)

        val meta = listOf(book.author, book.publisher, book.pubYear).filter { it.isNotBlank() }.joinToString(" · ")
        if (meta.isNotBlank()) {
            Text(meta, fontSize = 13.sp, color = InkMid)
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (book.callNo.isNotBlank()) {
                Row(
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(BrandGreenSoft)
                        .clickable {
                            clipboard.setText(AnnotatedString(book.callNo))
                            copied = true
                        }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Text(
                        if (copied) "已复制 ${book.callNo}" else "索书号 ${book.callNo}",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = BrandAccentText,
                    )
                    Icon(Icons.Outlined.ContentCopy, "复制索书号", tint = BrandAccentText, modifier = Modifier.size(13.dp))
                }
            }
            if (book.isbn.isNotBlank()) {
                Text("ISBN ${book.isbn}", fontSize = 12.sp, color = InkGray)
            }
        }

        HorizontalDivider(thickness = 0.5.dp, color = Hairline)

        when {
            loading -> {
                Box(Modifier.fillMaxWidth().padding(vertical = 28.dp), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.2.dp, color = BrandGreen)
                        Spacer(Modifier.height(8.dp))
                        Text("正在加载馆藏分布…", fontSize = 12.sp, color = InkGray)
                    }
                }
            }

            error != null -> {
                Column(
                    Modifier.fillMaxWidth().padding(vertical = 18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(error, fontSize = 13.sp, color = InkMid)
                    Text(
                        "重新加载",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = BrandAccentText,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(BrandGreenSoft)
                            .clickable(onClick = onRetry)
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }

            holdings.isEmpty() -> {
                Text("暂无纸本馆藏明细记录", fontSize = 13.sp, color = InkGray, modifier = Modifier.padding(vertical = 16.dp))
            }

            else -> {
                val availCount = holdings.count { it.available }
                Text(
                    "馆藏复本 ${holdings.size} 册 · 当前可借 $availCount 册",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = InkDark,
                )
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 380.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(holdings) { h ->
                        val matchesCampus = when (campusScope) {
                            LibraryCampusScope.LONGSHAN -> h.isLongshan
                            LibraryCampusScope.BENBU -> !h.isLongshan
                            LibraryCampusScope.ALL -> false
                        }
                        HoldingRowCard(holding = h, highlightCampus = matchesCampus)
                    }
                }
            }
        }
    }
}

@Composable
private fun HoldingRowCard(
    holding: LibraryHoldingItem,
    highlightCampus: Boolean,
) {
    val statusBg = if (holding.available) {
        BrandGreenSoft
    } else {
        if (IsDark) Color(0x2AD48806) else Color(0xFFFFF7E6)
    }
    val statusFg = if (holding.available) {
        BrandAccentText
    } else {
        if (IsDark) Color(0xFFFFD591) else Color(0xFFAD6800)
    }

    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(SheetColor)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    holding.location.ifBlank { "未知馆藏地" },
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = InkDark,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (highlightCampus) {
                    Text(
                        "本校区",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = BrandAccentText,
                        modifier = Modifier
                            .clip(RoundedCornerShape(5.dp))
                            .background(BrandGreenSoft)
                            .padding(horizontal = 5.dp, vertical = 1.dp),
                    )
                }
            }
            val sub = buildList {
                if (holding.callNo.isNotBlank()) add("索书号 ${holding.callNo}")
                if (holding.barcode.isNotBlank()) add("条码 ${holding.barcode}")
                if (holding.volume.isNotBlank()) add(holding.volume)
            }.joinToString(" · ")
            if (sub.isNotBlank()) {
                Text(sub, fontSize = 11.sp, color = InkGray)
            }
        }

        Text(
            holding.status.ifBlank { "状态未知" },
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = statusFg,
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(statusBg)
                .padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun LibChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Text(
        text = label,
        fontSize = 12.sp,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        color = if (selected) Color.White else InkMid,
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) BrandGreen else SheetColor)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    )
}
