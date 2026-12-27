package top.kiespro.stdu.ui.gym

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.kiespro.stdu.data.gym.GymBookingLogic
import top.kiespro.stdu.data.gym.GymSportType
import top.kiespro.stdu.data.gym.GymVenueEvaluation
import top.kiespro.stdu.data.gym.GymVenueWindowState
import top.kiespro.stdu.ui.glass.HapticType
import top.kiespro.stdu.ui.glass.liquidPress
import top.kiespro.stdu.ui.theme.BrandAccentText
import top.kiespro.stdu.ui.theme.BrandGreen
import top.kiespro.stdu.ui.theme.BrandGreenSoft
import top.kiespro.stdu.ui.theme.BrandOnColor
import top.kiespro.stdu.ui.theme.CardWhite
import top.kiespro.stdu.ui.theme.Hairline
import top.kiespro.stdu.ui.theme.InkDark
import top.kiespro.stdu.ui.theme.InkGray
import top.kiespro.stdu.ui.theme.InkMid
import top.kiespro.stdu.ui.theme.IsDark

/**
 * 校本部羽毛球室 / 乒乓球室极简建筑线框平面图（无位图/插图）：
 * - 羽毛球室：上排 6–10，下排 1–5；
 * - 乒乓球室：四排共 22 台，与馆内实测排位一致；
 * - 任意不可选状态同时用图标/文字标明，不只靠颜色区分。
 */
@Composable
internal fun GymFloorPlanCard(
    sport: GymSportType,
    evaluations: List<GymVenueEvaluation>,
    selectedVenueId: Int?,
    footnote: String?,
    onSelectVenue: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val byNumber = evaluations.mapNotNull { eval -> eval.venue.number?.let { it to eval } }.toMap()
    val hasStudentPriority = evaluations.any { it.state == GymVenueWindowState.PRIORITY_STUDENT }
    val layoutRows = GymBookingLogic.layoutRowsFor(sport)
    val mappedNumbers = layoutRows.flatten().toSet()
    val extraEvaluations = evaluations.filter { eval -> eval.venue.number == null || eval.venue.number !in mappedNumbers }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(CardWhite)
            .padding(horizontal = 14.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        GymFloorLegendRow(showStudentPriority = hasStudentPriority)

        FloorRoomFrame(sport = sport) {
            if (sport == GymSportType.BADMINTON) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    layoutRows.forEach { rowNumbers ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            rowNumbers.forEach { num ->
                                val eval = byNumber[num]
                                BadmintonCourtTile(
                                    number = num,
                                    evaluation = eval,
                                    selected = eval != null && eval.venue.id == selectedVenueId,
                                    onClick = { eval?.let { onSelectVenue(it.venue.id) } },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
            } else {
                // 乒乓球室 4 排：第 1、4 排 4 台，第 2、3 排 7 台（按真实 7 列槽位对齐）
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    layoutRows.forEachIndexed { rowIdx, rowNumbers ->
                        val paddedSlots: List<Int?> = when (rowIdx) {
                            0 -> listOf(rowNumbers[0], null, rowNumbers[1], null, rowNumbers[2], null, rowNumbers[3])
                            3 -> listOf(null, rowNumbers[0], rowNumbers[1], rowNumbers[2], rowNumbers[3], null, null)
                            else -> rowNumbers.map { it }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            paddedSlots.forEach { num ->
                                if (num == null) {
                                    Spacer(Modifier.weight(1f))
                                } else {
                                    val eval = byNumber[num]
                                    TableTennisTile(
                                        number = num,
                                        evaluation = eval,
                                        selected = eval != null && eval.venue.id == selectedVenueId,
                                        onClick = { eval?.let { onSelectVenue(it.venue.id) } },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 若后端新增未编排场号，自动兜底展示，避免丢场
        if (extraEvaluations.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("其他场地", color = InkGray, fontSize = 12.sp)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    extraEvaluations.forEach { eval ->
                        BadmintonCourtTile(
                            number = eval.venue.number ?: eval.venue.id,
                            evaluation = eval,
                            selected = eval.venue.id == selectedVenueId,
                            onClick = { onSelectVenue(eval.venue.id) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }

        if (!footnote.isNullOrBlank()) {
            HorizontalDivider(thickness = 0.5.dp, color = Hairline)
            Text(
                text = footnote,
                color = InkMid,
                fontSize = 12.sp,
                lineHeight = 17.sp,
            )
        }
    }
}

/** 只读位置高亮图：供「我的预约 → 查看位置」快速确认场地所在排位。 */
@Composable
internal fun GymLocationPreviewPlan(
    sport: GymSportType,
    highlightNumber: Int,
    modifier: Modifier = Modifier,
) {
    val layoutRows = GymBookingLogic.layoutRowsFor(sport)
    val inactiveBg = if (IsDark) Color(0xFF28282E) else Color(0xFFF0F1F4)

    FloorRoomFrame(sport = sport, modifier = modifier) {
        if (sport == GymSportType.BADMINTON) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                layoutRows.forEach { rowNumbers ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        rowNumbers.forEach { num ->
                            val active = num == highlightNumber
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(64.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (active) BrandGreen else inactiveBg),
                                contentAlignment = Alignment.Center,
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(
                                        text = "$num",
                                        color = if (active) BrandOnColor else InkGray,
                                        fontSize = 16.sp,
                                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                    )
                                    if (active) {
                                        Text(
                                            text = "你的场",
                                            color = BrandOnColor.copy(alpha = 0.9f),
                                            fontSize = 10.sp,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                layoutRows.forEachIndexed { rowIdx, rowNumbers ->
                    val paddedSlots: List<Int?> = when (rowIdx) {
                        0 -> listOf(rowNumbers[0], null, rowNumbers[1], null, rowNumbers[2], null, rowNumbers[3])
                        3 -> listOf(null, rowNumbers[0], rowNumbers[1], rowNumbers[2], rowNumbers[3], null, null)
                        else -> rowNumbers.map { it }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        paddedSlots.forEach { num ->
                            if (num == null) {
                                Spacer(Modifier.weight(1f))
                            } else {
                                val active = num == highlightNumber
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(42.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (active) BrandGreen else inactiveBg),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = "$num",
                                        color = if (active) BrandOnColor else InkGray,
                                        fontSize = 13.sp,
                                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GymFloorLegendRow(showStudentPriority: Boolean) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        LegendChip(label = "可选") {
            Box(
                Modifier
                    .size(14.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(CardWhite)
                    .border(1.2.dp, BrandAccentText.copy(alpha = 0.7f), RoundedCornerShape(4.dp)),
            )
        }
        LegendChip(label = "已选") {
            Box(
                Modifier
                    .size(14.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(BrandGreen),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Outlined.Check, contentDescription = null, tint = BrandOnColor, modifier = Modifier.size(10.dp))
            }
        }
        LegendChip(label = "已约") {
            Box(
                Modifier
                    .size(14.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(if (IsDark) Color(0xFF2C2C32) else Color(0xFFEAECEF)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Outlined.Remove, contentDescription = null, tint = InkGray, modifier = Modifier.size(10.dp))
            }
        }
        LegendChip(label = "锁定") {
            Box(
                Modifier
                    .size(14.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(if (IsDark) Color(0xFF2C2C32) else Color(0xFFEAECEF)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Outlined.Lock, contentDescription = null, tint = InkGray, modifier = Modifier.size(9.dp))
            }
        }
        LegendChip(label = if (showStudentPriority) "优先" else "教优") {
            Box(
                Modifier
                    .size(14.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(if (IsDark) Color(0xFF2C2C32) else Color(0xFFEAECEF)),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .size(5.dp)
                        .clip(CircleShape)
                        .background(InkMid),
                )
            }
        }
    }
}

@Composable
private fun LegendChip(
    label: String,
    indicator: @Composable () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        indicator()
        Text(label, color = InkMid, fontSize = 11.sp)
    }
}

/** 淡灰建筑外墙线框（带出入口弧形门示意，复刻图 2 极简线稿风格）。 */
@Composable
private fun FloorRoomFrame(
    sport: GymSportType,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val wallColor = if (IsDark) Color(0x38FFFFFF) else Color(0xFFC8CDD6)
    Box(modifier = modifier.fillMaxWidth()) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val inset = 5.dp.toPx()
            val stroke = 1.2.dp.toPx()
            val radius = 10.dp.toPx()
            drawRoundRect(
                color = wallColor,
                topLeft = Offset(inset, inset),
                size = Size(size.width - inset * 2, size.height - inset * 2),
                cornerRadius = CornerRadius(radius, radius),
                style = Stroke(width = stroke),
            )
            // 出入口双扇弧门示意（羽毛球室与图 2 对齐：顶部两侧、左侧两门、右侧一门）
            val doorR = 7.dp.toPx()
            if (sport == GymSportType.BADMINTON) {
                // 顶边左/右双门
                drawDoorArc(wallColor, Offset(size.width * 0.20f, inset), doorR, stroke, topWall = true)
                drawDoorArc(wallColor, Offset(size.width * 0.88f, inset), doorR, stroke, topWall = true)
                // 左边双门
                drawSideDoorArc(wallColor, Offset(inset, size.height * 0.56f), doorR, stroke, leftWall = true)
                drawSideDoorArc(wallColor, Offset(inset, size.height * 0.84f), doorR, stroke, leftWall = true)
                // 右边单门
                drawSideDoorArc(wallColor, Offset(size.width - inset, size.height * 0.28f), doorR, stroke, leftWall = false)
            } else {
                // 乒乓球室右侧入口
                drawSideDoorArc(wallColor, Offset(size.width - inset, size.height * 0.82f), doorR, stroke, leftWall = false)
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 18.dp),
            content = content,
        )
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawDoorArc(
    color: Color,
    center: Offset,
    radius: Float,
    strokeWidth: Float,
    topWall: Boolean,
) {
    val startY = if (topWall) center.y - radius else center.y
    drawArc(
        color = color,
        startAngle = 180f,
        sweepAngle = 180f,
        useCenter = false,
        topLeft = Offset(center.x - radius, startY),
        size = Size(radius, radius * 2),
        style = Stroke(width = strokeWidth),
    )
    drawArc(
        color = color,
        startAngle = 180f,
        sweepAngle = 180f,
        useCenter = false,
        topLeft = Offset(center.x, startY),
        size = Size(radius, radius * 2),
        style = Stroke(width = strokeWidth),
    )
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawSideDoorArc(
    color: Color,
    center: Offset,
    radius: Float,
    strokeWidth: Float,
    leftWall: Boolean,
) {
    val leftX = if (leftWall) center.x - radius else center.x
    val startAngle = if (leftWall) 90f else 270f
    drawArc(
        color = color,
        startAngle = startAngle,
        sweepAngle = 180f,
        useCenter = false,
        topLeft = Offset(leftX, center.y - radius),
        size = Size(radius, radius),
        style = Stroke(width = strokeWidth),
    )
    drawArc(
        color = color,
        startAngle = startAngle,
        sweepAngle = 180f,
        useCenter = false,
        topLeft = Offset(leftX, center.y),
        size = Size(radius, radius),
        style = Stroke(width = strokeWidth),
    )
}

@Composable
private fun BadmintonCourtTile(
    number: Int,
    evaluation: GymVenueEvaluation?,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state = evaluation?.state ?: GymVenueWindowState.UNAVAILABLE
    val isAvailable = state == GymVenueWindowState.AVAILABLE
    val disabledBg = if (IsDark) Color(0xFF28282E) else Color(0xFFF0F1F4)
    val bgColor = when {
        selected -> BrandGreen
        isAvailable -> CardWhite
        else -> disabledBg
    }
    val borderStroke = when {
        selected -> null
        isAvailable -> BorderStroke(1.2.dp, BrandAccentText.copy(alpha = 0.55f))
        state == GymVenueWindowState.MINE -> BorderStroke(1.dp, BrandAccentText.copy(alpha = 0.35f))
        else -> null
    }
    val numberColor = when {
        selected -> BrandOnColor
        isAvailable -> BrandAccentText
        else -> InkGray
    }

    Box(
        modifier = modifier
            .height(92.dp)
            .clip(RoundedCornerShape(11.dp))
            .background(bgColor)
            .then(if (borderStroke != null) Modifier.border(borderStroke, RoundedCornerShape(11.dp)) else Modifier)
            .liquidPress(
                pressedScale = if (isAvailable || selected) 0.96f else 0.99f,
                pressedAlpha = 0.92f,
                haptic = if (isAvailable || selected) HapticType.TICK else HapticType.NONE,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = "$number",
                color = numberColor,
                fontSize = 18.sp,
                fontWeight = if (selected || isAvailable) FontWeight.SemiBold else FontWeight.Medium,
            )
            when {
                selected -> Icon(
                    Icons.Outlined.Check,
                    contentDescription = "已选",
                    tint = BrandOnColor,
                    modifier = Modifier.size(16.dp),
                )
                isAvailable -> Text("可选", color = BrandAccentText, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                state == GymVenueWindowState.LOCKED -> Icon(
                    Icons.Outlined.Lock,
                    contentDescription = "锁定",
                    tint = InkGray,
                    modifier = Modifier.size(14.dp),
                )
                state == GymVenueWindowState.PRIORITY_STAFF -> Text("教优", color = InkGray, fontSize = 11.sp)
                state == GymVenueWindowState.PRIORITY_STUDENT -> Text("学优", color = InkGray, fontSize = 11.sp)
                state == GymVenueWindowState.MINE -> Text("已约", color = BrandAccentText, fontSize = 11.sp)
                state == GymVenueWindowState.BOOKED -> Text("已约", color = InkGray, fontSize = 11.sp)
                else -> Text("不可约", color = InkGray, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Clip)
            }
        }
    }
}

@Composable
private fun TableTennisTile(
    number: Int,
    evaluation: GymVenueEvaluation?,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state = evaluation?.state ?: GymVenueWindowState.UNAVAILABLE
    val isAvailable = state == GymVenueWindowState.AVAILABLE
    val disabledBg = if (IsDark) Color(0xFF28282E) else Color(0xFFF0F1F4)
    val bgColor = when {
        selected -> BrandGreen
        isAvailable -> CardWhite
        else -> disabledBg
    }
    val borderStroke = when {
        selected -> null
        isAvailable -> BorderStroke(1.2.dp, BrandAccentText.copy(alpha = 0.55f))
        state == GymVenueWindowState.MINE -> BorderStroke(1.dp, BrandAccentText.copy(alpha = 0.35f))
        else -> null
    }
    val numColor = when {
        selected -> BrandOnColor
        isAvailable -> BrandAccentText
        else -> InkGray
    }

    Box(
        modifier = modifier
            .height(54.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(bgColor)
            .then(if (borderStroke != null) Modifier.border(borderStroke, RoundedCornerShape(9.dp)) else Modifier)
            .liquidPress(
                pressedScale = if (isAvailable || selected) 0.95f else 0.99f,
                pressedAlpha = 0.92f,
                haptic = if (isAvailable || selected) HapticType.TICK else HapticType.NONE,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = "$number",
                color = numColor,
                fontSize = 13.sp,
                fontWeight = if (selected || isAvailable) FontWeight.SemiBold else FontWeight.Medium,
                textAlign = TextAlign.Center,
            )
            when {
                selected -> Icon(
                    Icons.Outlined.Check,
                    contentDescription = "已选",
                    tint = BrandOnColor,
                    modifier = Modifier.size(12.dp),
                )
                isAvailable -> Box(
                    Modifier
                        .size(5.dp)
                        .clip(CircleShape)
                        .background(BrandAccentText.copy(alpha = 0.7f)),
                )
                state == GymVenueWindowState.LOCKED -> Icon(
                    Icons.Outlined.Lock,
                    contentDescription = "锁定",
                    tint = InkGray,
                    modifier = Modifier.size(11.dp),
                )
                state == GymVenueWindowState.PRIORITY_STAFF -> Text("教", color = InkGray, fontSize = 9.sp)
                state == GymVenueWindowState.PRIORITY_STUDENT -> Text("学", color = InkGray, fontSize = 9.sp)
                state == GymVenueWindowState.MINE -> Text("我", color = BrandAccentText, fontSize = 9.sp)
                else -> Text("约", color = InkGray.copy(alpha = 0.75f), fontSize = 9.sp)
            }
        }
    }
}
