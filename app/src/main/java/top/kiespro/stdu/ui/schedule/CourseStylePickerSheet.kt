package top.kiespro.stdu.ui.schedule

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.Title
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
import top.kiespro.stdu.ui.glass.HapticType
import top.kiespro.stdu.ui.glass.liquidPress
import top.kiespro.stdu.ui.glass.rememberAppHaptics
import top.kiespro.stdu.ui.theme.*

private val StyleChipBg get() = if (IsDark) Color(0xFF34343D) else Color(0xFFEFF0F3)
private val StyleChipText get() = if (IsDark) Color(0xFFE6E6ED) else Color(0xFF3C3C43)

/**
 * 单门课程配色与学科图标自定义弹窗：
 * - 色卡：支持「自动避让」或手动指定 12 套马卡龙色卡（相邻自动课会避开已锁定的颜色）
 * - 图标：支持「自动匹配」、「仅显示首字」或从 4 大类学科图标库中自选
 * - 点击即实时生效并持久化，底部提供「完成」收起
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CourseStylePickerSheet(
    courseName: String,
    autoPalette: CoursePalette,
    currentColorIndex: Int?,
    currentIconKey: String?,
    onSave: (colorIndex: Int?, iconKey: String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val haptics = rememberAppHaptics()
    var pickedColor by remember(courseName, currentColorIndex) { mutableStateOf(currentColorIndex) }
    var pickedIcon by remember(courseName, currentIconKey) { mutableStateOf(currentIconKey) }
    var activeCategory by remember { mutableStateOf(CourseIcons.presetCategories.first().first) }

    val previewPalette = remember(pickedColor, autoPalette) {
        val idx = pickedColor
        if (idx != null && idx in CoursePalettes.indices) CoursePalettes[idx] else autoPalette
    }
    val hasCustom = pickedColor != null || pickedIcon != null

    val colorLabel = pickedColor?.let { CoursePaletteNames.getOrNull(it) } ?: "自动配色"
    val iconLabel = when (pickedIcon) {
        null -> "自动图标"
        CourseIcons.ICON_MONOGRAM -> "首字显示"
        else -> CourseIcons.presetByKey(pickedIcon)?.label?.let { "${it}图标" } ?: "自动图标"
    }

    fun applyStyle(nextColor: Int?, nextIcon: String?) {
        pickedColor = nextColor
        pickedIcon = nextIcon
        onSave(nextColor, nextIcon)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = SheetColor,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp)
                .padding(bottom = 26.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // 顶部实时预览与恢复默认
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CourseMonogram(
                    name = courseName,
                    size = 56.dp,
                    corner = 16.dp,
                    fontSize = 22.sp,
                    paletteOverride = previewPalette,
                    iconKeyOverride = pickedIcon,
                    useOverrideIconKey = true,
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        courseName,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = InkDark,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(3.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(previewPalette.container)
                                .border(0.8.dp, previewPalette.title.copy(alpha = 0.30f), RoundedCornerShape(6.dp))
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                        ) {
                            Text(
                                "$colorLabel · $iconLabel",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = previewPalette.title,
                            )
                        }
                    }
                }
                if (hasCustom) {
                    TextButton(
                        onClick = {
                            haptics.tick()
                            applyStyle(null, null)
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        Icon(Icons.Outlined.RestartAlt, null, Modifier.size(16.dp), tint = InkMid)
                        Spacer(Modifier.width(3.dp))
                        Text("恢复默认", fontSize = 12.sp, color = InkMid)
                    }
                }
            }

            // 区块 1：课程色卡
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(CardWhite)
                    .border(1.dp, Hairline, RoundedCornerShape(16.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("课程色卡", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = InkDark)
                    Spacer(Modifier.weight(1f))
                    // 自动避让芯片
                    val isAutoColor = pickedColor == null
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(if (isAutoColor) BrandGreenSoft else StyleChipBg)
                            .then(
                                if (isAutoColor) Modifier.border(1.dp, BrandAccentText.copy(alpha = 0.45f), RoundedCornerShape(50))
                                else Modifier
                            )
                            .liquidPress(pressedScale = 0.95f, haptic = HapticType.TICK) {
                                applyStyle(null, pickedIcon)
                            }
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Box(
                            Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(autoPalette.dot),
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            "自动避让",
                            fontSize = 11.5.sp,
                            fontWeight = if (isAutoColor) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (isAutoColor) BrandAccentText else StyleChipText,
                        )
                    }
                }

                // 色卡随可用宽度和字号调整列数，选中后不改变位置。
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val minCellWidth = with(LocalDensity.current) { (9.5.sp.toDp() * 3 + 8.dp).coerceAtLeast(42.dp) }
                    val columns = when {
                        maxWidth >= minCellWidth * 6 -> 6
                        maxWidth >= minCellWidth * 4 -> 4
                        maxWidth >= minCellWidth * 3 -> 3
                        else -> 2
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        CoursePalettes.chunked(columns).forEachIndexed { rowIdx, rowPalettes ->
                            Row(Modifier.fillMaxWidth()) {
                                rowPalettes.forEachIndexed { colIdx, pal ->
                                    val idx = rowIdx * columns + colIdx
                                    val selected = pickedColor == idx
                                    val swatchName = CoursePaletteNames.getOrNull(idx).orEmpty()
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(10.dp))
                                            .liquidPress(pressedScale = 0.90f, haptic = HapticType.TICK) {
                                                applyStyle(idx, pickedIcon)
                                            }
                                            .padding(vertical = 3.dp),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(34.dp)
                                                .clip(CircleShape)
                                                .background(pal.container)
                                                .border(
                                                    width = if (selected) 2.2.dp else 1.dp,
                                                    color = if (selected) pal.title else pal.title.copy(alpha = 0.30f),
                                                    shape = CircleShape,
                                                ),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            if (selected) {
                                                Icon(
                                                    Icons.Filled.Check,
                                                    contentDescription = swatchName,
                                                    tint = pal.title,
                                                    modifier = Modifier.size(17.dp),
                                                )
                                            } else {
                                                Box(
                                                    Modifier
                                                        .size(10.dp)
                                                        .clip(CircleShape)
                                                        .background(pal.dot.copy(alpha = 0.75f)),
                                                )
                                            }
                                        }
                                        Spacer(Modifier.height(3.dp))
                                        Text(
                                            swatchName,
                                            fontSize = 9.5.sp,
                                            lineHeight = 13.sp,
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                            color = if (selected) InkDark else InkGray,
                                            maxLines = 1,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 区块 2：学科图标
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(CardWhite)
                    .border(1.dp, Hairline, RoundedCornerShape(16.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("学科图标", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = InkDark)

                // 快捷模式：自动匹配 / 强制首字
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val autoIconSelected = pickedIcon == null
                    val monogramSelected = pickedIcon == CourseIcons.ICON_MONOGRAM
                    StyleModePill(
                        icon = Icons.Outlined.AutoAwesome,
                        label = "按课名自动匹配",
                        selected = autoIconSelected,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            haptics.tick()
                            applyStyle(pickedColor, null)
                        },
                    )
                    StyleModePill(
                        icon = Icons.Outlined.Title,
                        label = "仅显示首字「${monogramOf(courseName)}」",
                        selected = monogramSelected,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            haptics.tick()
                            applyStyle(pickedColor, CourseIcons.ICON_MONOGRAM)
                        },
                    )
                }

                // 学科分类标签
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    CourseIcons.presetCategories.forEach { (cat, _) ->
                        val active = cat == activeCategory
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(9.dp))
                                .background(if (active) BrandGreenSoft else StyleChipBg)
                                .liquidPress(pressedScale = 0.95f, haptic = HapticType.TICK) {
                                    activeCategory = cat
                                }
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                        ) {
                            Text(
                                cat,
                                fontSize = 11.5.sp,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (active) BrandAccentText else StyleChipText,
                            )
                        }
                    }
                }

                // 当前分类图标网格
                val currentIcons = remember(activeCategory) {
                    CourseIcons.presetCategories.firstOrNull { it.first == activeCategory }?.second.orEmpty()
                }
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    currentIcons.forEach { preset ->
                        val selected = pickedIcon == preset.key
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                            modifier = Modifier
                                .widthIn(min = 58.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (selected) previewPalette.container else StyleChipBg.copy(alpha = 0.72f))
                                .border(
                                    width = if (selected) 1.5.dp else 0.6.dp,
                                    color = if (selected) previewPalette.title else Hairline,
                                    shape = RoundedCornerShape(12.dp),
                                )
                                .liquidPress(pressedScale = 0.92f, haptic = HapticType.TICK) {
                                    applyStyle(pickedColor, preset.key)
                                }
                                .padding(vertical = 8.dp, horizontal = 4.dp),
                        ) {
                            Icon(
                                preset.icon,
                                contentDescription = preset.label,
                                tint = if (selected) previewPalette.title else InkMid,
                                modifier = Modifier.size(20.dp),
                            )
                            Spacer(Modifier.height(3.dp))
                            Text(
                                preset.label,
                                fontSize = 10.sp,
                                lineHeight = 14.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (selected) previewPalette.title else InkMid,
                                maxLines = 1,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            }

            Button(
                onClick = {
                    haptics.confirm()
                    onDismiss()
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 46.dp),
                shape = RoundedCornerShape(13.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = BrandGreen,
                    contentColor = BrandOnColor,
                ),
            ) {
                Text("完成", fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun StyleModePill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        modifier = modifier
            .clip(RoundedCornerShape(11.dp))
            .background(if (selected) BrandGreenSoft else StyleChipBg)
            .then(
                if (selected) Modifier.border(1.dp, BrandAccentText.copy(alpha = 0.45f), RoundedCornerShape(11.dp))
                else Modifier
            )
            .liquidPress(pressedScale = 0.96f, haptic = HapticType.TICK, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 8.dp),
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = if (selected) BrandAccentText else InkMid,
            modifier = Modifier.size(15.dp),
        )
        Spacer(Modifier.width(5.dp))
        Text(
            label,
            fontSize = 11.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) BrandAccentText else StyleChipText,
            textAlign = TextAlign.Center,
        )
    }
}
