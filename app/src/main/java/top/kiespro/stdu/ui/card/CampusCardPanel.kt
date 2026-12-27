package top.kiespro.stdu.ui.card

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.kiespro.stdu.data.card.CampusCardMonthlySpend
import top.kiespro.stdu.data.card.CampusCardTransaction
import top.kiespro.stdu.ui.theme.*
import java.text.SimpleDateFormat
import java.util.*
import kotlin.math.abs
import kotlin.math.max

private val CardHeroStart = Color(0xFF159B78)
private val CardHeroEnd = Color(0xFF174B8E)
private val TrendLineColor = Color(0xFF459FFF)
private val SpendColorLight = Color(0xFF1D1D1F)
private val SpendColorDark = Color(0xFFF5F5F7)
private val IncomeColorLight = Color(0xFF149E66)
private val IncomeColorDark = Color(0xFF6FE8B3)

/**
 * 校园卡主面板（位于「杂项 → 校园卡」）：
 * - 一卡通余额与卡号 + 一键调取全屏门禁身份码
 * - 近 3 / 6 / 12 个月消费趋势折线图（默认近 6 月）
 * - 消费流水（7 / 30 / 90 天 + 交易类型筛选 + 分页加载更多）
 */
@Composable
fun CampusCardPanel(
    state: CampusCardUiState,
    onRefresh: () -> Unit,
    onOpenIdentityQr: () -> Unit,
    onOpenPortalVerify: () -> Unit,
    onSelectTrendMonths: (Int) -> Unit,
    onSelectRangeDays: (Int) -> Unit,
    onSelectTransactionType: (String) -> Unit,
    onLoadMoreTransactions: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 108.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 1) 一卡通余额主卡 + 快捷身份码按钮
        item {
            CardBalanceHero(
                state = state,
                onRefresh = onRefresh,
                onOpenIdentityQr = onOpenIdentityQr,
                onOpenPortalVerify = onOpenPortalVerify,
            )
        }

        // 2) 近 6 月消费趋势图（支持 3 / 6 / 12 月切换）
        item {
            MonthlyTrendCard(
                trendMonths = state.trendMonths,
                trend = state.trend,
                loading = state.trendLoading || (state.loading && state.trend.isEmpty()),
                onSelectMonths = onSelectTrendMonths,
            )
        }

        // 3) 消费流水筛选栏 + 列表头
        item {
            TransactionHeaderCard(
                rangeDays = state.rangeDays,
                selectedType = state.selectedType,
                types = state.transactionTypes,
                totalCount = state.transactionsTotal,
                loading = state.transactionsLoading,
                error = state.transactionsError,
                onSelectRangeDays = onSelectRangeDays,
                onSelectType = onSelectTransactionType,
            )
        }

        // 4) 消费流水明细
        if (state.transactions.isEmpty()) {
            item {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(CardWhite)
                        .padding(vertical = 32.dp, horizontal = 20.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (state.loading || state.transactionsLoading) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = BrandAccentText)
                            Text("正在加载消费流水…", fontSize = 13.sp, color = InkMid)
                        }
                    } else {
                        Text(
                            text = if (state.transactionsError != null) "流水加载失败，请点击右上角刷新或完成门户校验"
                            else "近 ${state.rangeDays} 天暂无消费记录",
                            fontSize = 13.sp,
                            color = InkGray,
                        )
                    }
                }
            }
        } else {
            item {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(CardWhite),
                ) {
                    state.transactions.forEachIndexed { idx, tx ->
                        TransactionRow(tx)
                        if (idx < state.transactions.lastIndex) {
                            HorizontalDivider(
                                modifier = Modifier.padding(start = 60.dp, end = 16.dp),
                                thickness = 0.5.dp,
                                color = Hairline,
                            )
                        }
                    }
                    if (state.hasMoreTransactions) {
                        HorizontalDivider(thickness = 0.5.dp, color = Hairline)
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !state.transactionsLoadingMore, onClick = onLoadMoreTransactions)
                                .padding(vertical = 13.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (state.transactionsLoadingMore) {
                                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = BrandAccentText)
                            } else {
                                Text(
                                    "加载更多（已显示 ${state.transactions.size}/${state.transactionsTotal}）",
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
}

@Composable
private fun CardBalanceHero(
    state: CampusCardUiState,
    onRefresh: () -> Unit,
    onOpenIdentityQr: () -> Unit,
    onOpenPortalVerify: () -> Unit,
) {
    val info = state.info
    val balanceText = info?.let { String.format(Locale.US, "%.2f", it.balance) } ?: "--.--"
    val cardNo = info?.cardNo?.ifBlank { state.account } ?: state.account
    val syncLabel = info?.fetchedAt?.takeIf { it > 0L }?.let { formatSyncTime(it) }

    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(Brush.linearGradient(listOf(CardHeroStart, CardHeroEnd)))
            .padding(18.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Outlined.CreditCard,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.9f),
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(6.dp))
            FlowRow(
                modifier = Modifier.weight(1f).padding(end = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "校园一卡通",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White.copy(alpha = 0.92f),
                )
                if (cardNo.isNotBlank()) {
                    Text(
                        cardNo,
                        fontSize = 12.sp,
                        color = Color.White.copy(alpha = 0.74f),
                    )
                }
            }
            if (state.loading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = Color.White,
                )
            } else {
                Icon(
                    Icons.Outlined.Refresh,
                    contentDescription = "刷新",
                    tint = Color.White.copy(alpha = 0.86f),
                    modifier = Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onRefresh),
                )
            }
        }

        Spacer(Modifier.height(14.dp))

        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Bottom,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    "当前余额（元）",
                    fontSize = 12.sp,
                    color = Color.White.copy(alpha = 0.78f),
                )
                Spacer(Modifier.height(4.dp))
                Row {
                    Text(
                        "¥",
                        fontSize = 20.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        modifier = Modifier.alignByBaseline().padding(end = 2.dp),
                    )
                    Text(
                        balanceText,
                        fontSize = 36.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        letterSpacing = (-0.5).sp,
                        modifier = Modifier.alignByBaseline(),
                    )
                }
                if (syncLabel != null) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "更新于 $syncLabel",
                        fontSize = 11.sp,
                        color = Color.White.copy(alpha = 0.68f),
                    )
                }
            }

            // 主快捷按钮：随时出示门禁身份码
            Row(
                Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.White.copy(alpha = 0.20f))
                    .clickable(onClick = onOpenIdentityQr)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Outlined.QrCode2,
                    contentDescription = "门禁身份码",
                    tint = Color.White,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(6.dp))
                Column {
                    Text(
                        "身份码",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                    )
                    Text(
                        if (state.identityProfile != null) "离线秒开" else "点击绑定",
                        fontSize = 10.sp,
                        color = Color.White.copy(alpha = 0.82f),
                    )
                }
            }
        }

        // 错误/人机校验提示条 + 一键门户校验
        val err = state.error
        if (err != null) {
            Spacer(Modifier.height(12.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.Black.copy(alpha = 0.22f))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    err,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = Color.White.copy(alpha = 0.92f),
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "门户校验",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFF9DF7D1),
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.White.copy(alpha = 0.14f))
                        .clickable(onClick = onOpenPortalVerify)
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
        }
    }
}

@Composable
private fun MonthlyTrendCard(
    trendMonths: Int,
    trend: List<CampusCardMonthlySpend>,
    loading: Boolean,
    onSelectMonths: (Int) -> Unit,
) {
    val totalSpend = remember(trend) { trend.sumOf { it.consumption } }
    val avgSpend = remember(trend) { if (trend.isNotEmpty()) totalSpend / trend.size else 0.0 }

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
                    "消费趋势",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = InkDark,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    "合计 ¥${String.format(Locale.US, "%.2f", totalSpend)} · 月均 ¥${String.format(Locale.US, "%.2f", avgSpend)}",
                    fontSize = 12.sp,
                    color = InkMid,
                )
            }
            Row(
                Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (IsDark) Color.White.copy(alpha = 0.08f) else Color(0xFFF1F2F6))
                    .padding(2.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                listOf(3 to "3月", 6 to "6月", 12 to "1年").forEach { (m, label) ->
                    val active = trendMonths == m
                    Text(
                        label,
                        fontSize = 12.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (active) BrandAccentText else InkMid,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (active) CardWhite else Color.Transparent)
                            .clickable { onSelectMonths(m) }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
            }
        }

        Spacer(Modifier.height(14.dp))

        when {
            loading && trend.isEmpty() -> {
                Box(Modifier.fillMaxWidth().height(150.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = TrendLineColor)
                }
            }
            trend.isEmpty() -> {
                Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
                    Text("暂无趋势数据", fontSize = 13.sp, color = InkGray)
                }
            }
            else -> {
                TrendAreaLineChart(
                    points = trend,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(166.dp),
                )
            }
        }
    }
}

@Composable
private fun TrendAreaLineChart(
    points: List<CampusCardMonthlySpend>,
    modifier: Modifier = Modifier,
) {
    val gridColor = Hairline
    val labelColor = InkGray.toArgb()
    val valueColor = InkDark.toArgb()
    val dotCenter = CardWhite

    Canvas(modifier) {
        if (points.isEmpty()) return@Canvas
        val padLeft = 14.dp.toPx()
        val padRight = 14.dp.toPx()
        val padTop = 22.dp.toPx()
        val padBottom = 24.dp.toPx()
        val chartW = (size.width - padLeft - padRight).coerceAtLeast(1f)
        val chartH = (size.height - padTop - padBottom).coerceAtLeast(1f)

        val maxVal = max(points.maxOf { it.consumption }, 1.0)
        // 3 条柔和水平参考线
        for (i in 0..2) {
            val y = padTop + chartH * (i / 2f)
            drawLine(
                color = gridColor,
                start = Offset(padLeft, y),
                end = Offset(size.width - padRight, y),
                strokeWidth = 0.8.dp.toPx(),
            )
        }

        val stepX = if (points.size > 1) chartW / (points.size - 1) else 0f
        val coords = points.mapIndexed { idx, p ->
            val x = if (points.size > 1) padLeft + idx * stepX else padLeft + chartW / 2f
            val ratio = (p.consumption / maxVal).toFloat().coerceIn(0f, 1f)
            val y = padTop + chartH * (1f - ratio)
            Offset(x, y)
        }

        // 渐变面积填充
        if (coords.size >= 2) {
            val fillPath = Path().apply {
                moveTo(coords.first().x, padTop + chartH)
                coords.forEach { lineTo(it.x, it.y) }
                lineTo(coords.last().x, padTop + chartH)
                close()
            }
            drawPath(
                path = fillPath,
                brush = Brush.verticalGradient(
                    colors = listOf(
                        TrendLineColor.copy(alpha = 0.30f),
                        TrendLineColor.copy(alpha = 0.02f),
                    ),
                    startY = padTop,
                    endY = padTop + chartH,
                ),
            )

            // 折线主路径
            val linePath = Path().apply {
                moveTo(coords.first().x, coords.first().y)
                for (i in 1 until coords.size) {
                    lineTo(coords[i].x, coords[i].y)
                }
            }
            drawPath(
                path = linePath,
                color = TrendLineColor,
                style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
        }

        val axisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = labelColor
            textSize = 10.sp.toPx()
            textAlign = Paint.Align.CENTER
        }
        val valPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = valueColor
            textSize = 10.sp.toPx()
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }

        // 12 个月时抽稀横轴标签防止重叠
        val labelStep = if (points.size > 7) 2 else 1
        coords.forEachIndexed { idx, pt ->
            drawCircle(TrendLineColor, radius = 4.dp.toPx(), center = pt)
            drawCircle(dotCenter, radius = 2.dp.toPx(), center = pt)

            val amount = points[idx].consumption
            if (amount > 0.001 && (points.size <= 7 || idx % labelStep == 0 || amount == maxVal)) {
                val label = if (amount >= 100.0) String.format(Locale.US, "%.0f", amount)
                else String.format(Locale.US, "%.1f", amount)
                drawContext.canvas.nativeCanvas.drawText(label, pt.x, pt.y - 8.dp.toPx(), valPaint)
            }

            if (idx % labelStep == 0 || idx == points.lastIndex) {
                val rawMonth = points[idx].month
                val shortMonth = rawMonth.substringAfter("-", rawMonth).trimStart('0').ifBlank { rawMonth } + "月"
                drawContext.canvas.nativeCanvas.drawText(
                    shortMonth,
                    pt.x,
                    padTop + chartH + 16.dp.toPx(),
                    axisPaint,
                )
            }
        }
    }
}

@Composable
private fun TransactionHeaderCard(
    rangeDays: Int,
    selectedType: String,
    types: List<String>,
    totalCount: Int,
    loading: Boolean,
    error: String?,
    onSelectRangeDays: (Int) -> Unit,
    onSelectType: (String) -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(CardWhite)
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "消费流水",
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = InkDark,
                modifier = Modifier.weight(1f),
            )
            if (loading) {
                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = BrandAccentText)
                Spacer(Modifier.width(8.dp))
            }
            if (totalCount > 0) {
                Text("共 $totalCount 笔", fontSize = 12.sp, color = InkGray)
            }
        }

        Spacer(Modifier.height(10.dp))

        // 日期区间快选
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(7 to "近7天", 30 to "近30天", 90 to "近90天").forEach { (days, label) ->
                val active = rangeDays == days
                FilterPill(
                    label = label,
                    selected = active,
                    onClick = { onSelectRangeDays(days) },
                )
            }
        }

        // 消费类型筛选（有字典时展示）
        if (types.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterPill(
                    label = "全部类型",
                    selected = selectedType.isEmpty(),
                    onClick = { onSelectType("") },
                )
                types.forEach { t ->
                    FilterPill(
                        label = t,
                        selected = selectedType == t,
                        onClick = { onSelectType(t) },
                    )
                }
            }
        }

        if (error != null) {
            Spacer(Modifier.height(8.dp))
            Text(error, fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun FilterPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val bg = when {
        selected -> BrandGreenSoft
        IsDark -> Color.White.copy(alpha = 0.08f)
        else -> Color(0xFFF2F3F7)
    }
    val fg = if (selected) BrandAccentText else InkMid
    Text(
        text = label,
        fontSize = 12.sp,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        color = fg,
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    )
}

@Composable
private fun TransactionRow(tx: CampusCardTransaction) {
    val parsedAmount = tx.amount.toDoubleOrNull()
    val isRecharge = tx.type.contains("充") || tx.type.contains("补") || tx.type.contains("退") ||
        (parsedAmount != null && parsedAmount > 0 && tx.amount.startsWith("+"))
    val amountDisplay = when {
        tx.amount.isBlank() -> "--"
        tx.amount.startsWith("+") || tx.amount.startsWith("-") -> "¥${tx.amount}"
        isRecharge -> "+¥${tx.amount}"
        parsedAmount != null && parsedAmount > 0 -> "-¥${String.format(Locale.US, "%.2f", abs(parsedAmount))}"
        else -> "¥${tx.amount}"
    }
    val amountColor = when {
        isRecharge -> if (IsDark) IncomeColorDark else IncomeColorLight
        else -> if (IsDark) SpendColorDark else SpendColorLight
    }
    val icon = when {
        isRecharge -> Icons.Outlined.AccountBalanceWallet
        tx.location.contains("餐") || tx.location.contains("食") || tx.type.contains("餐") -> Icons.Outlined.Restaurant
        tx.location.contains("浴") || tx.location.contains("水") -> Icons.Outlined.WaterDrop
        tx.location.contains("超") || tx.location.contains("商") -> Icons.Outlined.ShoppingBag
        else -> Icons.AutoMirrored.Outlined.ReceiptLong
    }

    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(if (isRecharge) Color(0x1F14B878) else BrandGreenSoft),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                icon,
                contentDescription = null,
                tint = if (isRecharge) Color(0xFF14B878) else BrandIcon,
                modifier = Modifier.size(18.dp),
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = tx.location.ifBlank { tx.type.ifBlank { "校园卡交易" } },
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = InkDark,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(3.dp))
            val subtitle = listOf(tx.type, tx.time).filter { it.isNotBlank() }.joinToString(" · ")
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    fontSize = 12.sp,
                    color = InkGray,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Text(
            text = amountDisplay,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            color = amountColor,
        )
    }
}

private fun formatSyncTime(millis: Long): String =
    runCatching { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(millis)) }.getOrDefault("")
