package top.kiespro.stdu.ui.outing

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.kiespro.stdu.data.outing.OutingFormDraft
import top.kiespro.stdu.data.outing.OutingPreset
import top.kiespro.stdu.data.outing.OutingRecord
import top.kiespro.stdu.ui.adaptive.AdaptivePair
import top.kiespro.stdu.ui.glass.rememberAppHaptics
import top.kiespro.stdu.ui.theme.*
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private val WarnBgLight = Color(0xFFFFF5E5)
private val WarnBgDark = Color(0xFF3A2D17)
private val WarnFgLight = Color(0xFFB26A00)
private val WarnFgDark = Color(0xFFFFCA74)

/**
 * 龙山校区外出快速登记面板（位于「杂项 → 龙山外出登记」）：
 * - 一键套用常用外出模板（事由 + 地点 + 时长）
 * - 智能时间段（默认当前时刻起 + 30分 / 1小时 / 2小时 / 21:50 快选 + 精确时钟选择器）
 * - 自动预填并脱敏展示学工个人档案（不手动重输基础信息）
 * - 一键提交 `POST /zftal-xgxt-web/form-manage/add/wcdj.zf`，成功后直达「门禁身份码」
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun OutingPanel(
    state: OutingUiState,
    onRefresh: () -> Unit,
    onOpenXgxtVerify: () -> Unit,
    onOpenLeaveApply: (String) -> Unit,
    onOpenIdentityQr: () -> Unit,
    onSelectPreset: (OutingPreset) -> Unit,
    onSavePreset: () -> Unit,
    onDeletePreset: (String) -> Unit,
    onDepartTimeChange: (String) -> Unit,
    onReturnTimeChange: (String) -> Unit,
    onQuickDuration: (Int) -> Unit,
    onReturnBeforeCurfew: () -> Unit,
    onReasonChange: (String) -> Unit,
    onDestinationChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onDismissSubmitSuccess: () -> Unit,
) {
    var pickingField by remember { mutableStateOf<String?>(null) } // "depart" | "return"
    var showStudentDetails by remember { mutableStateOf(false) }
    val haptics = rememberAppHaptics()

    LaunchedEffect(state.submitSuccessMessage) {
        if (state.submitSuccessMessage != null) {
            haptics.confirm()
        }
    }

    val nowTime = remember { LocalTime.now() }
    val outsideCurfewWindow = nowTime.isBefore(LocalTime.of(6, 0)) || nowTime.isAfter(LocalTime.of(21, 55))

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 108.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 1) 状态提示 / 学工校验 / 晚间请假提醒
        if (state.error != null) {
            item {
                AuthErrorBanner(
                    message = state.error,
                    onVerify = onOpenXgxtVerify,
                    onRetry = onRefresh,
                )
            }
        }

        if (outsideCurfewWindow) {
            item {
                CurfewWarningCard(
                    onOpenLeaveApply = {
                        onOpenLeaveApply(state.draft?.leaveApplyUrl ?: OutingFormDraft.DEFAULT_LEAVE_APPLY_URL)
                    },
                )
            }
        }

        // 2) 一键常用模板（点击即填事由 + 地点 + 时长；长按可删除自定义项）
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
                    Icon(Icons.Outlined.Bolt, null, tint = BrandIcon, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("常用快速模板", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = InkDark, modifier = Modifier.weight(1f))
                    Text("长按移除", fontSize = 11.sp, color = InkGray)
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    state.presets.forEach { preset ->
                        val active = state.reason.trim() == preset.reason && state.destination.trim() == preset.destination
                        val bg = when {
                            active -> BrandGreenSoft
                            IsDark -> Color.White.copy(alpha = 0.08f)
                            else -> Color(0xFFF2F3F7)
                        }
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(bg)
                                .combinedClickable(
                                    onClick = { onSelectPreset(preset) },
                                    onLongClick = { onDeletePreset(preset.id) },
                                )
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                        ) {
                            Text(
                                preset.label,
                                fontSize = 13.sp,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (active) BrandAccentText else InkDark,
                            )
                        }
                    }
                }
            }
        }

        // 3) 核心快速登记表单（仅需 4 项：外出时间、返回时间、事由、地点）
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
                    Text(
                        "外出信息",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = InkDark,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        "仅限 06:00–21:59",
                        fontSize = 11.sp,
                        color = InkGray,
                    )
                }

                Spacer(Modifier.height(12.dp))

                // 外出时间 & 预计返回时间双卡片
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    TimeFieldTile(
                        label = "外出时间",
                        value = state.departTime.take(5),
                        fullValue = state.departTime,
                        modifier = Modifier.weight(1f),
                        onClick = { pickingField = "depart" },
                    )
                    TimeFieldTile(
                        label = "预计返回时间",
                        value = state.returnTime.take(5),
                        fullValue = state.returnTime,
                        modifier = Modifier.weight(1f),
                        onClick = { pickingField = "return" },
                    )
                }

                Spacer(Modifier.height(10.dp))

                // 快捷时长 chips
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    QuickChip("+30分钟") { onQuickDuration(30) }
                    QuickChip("+1小时") { onQuickDuration(60) }
                    QuickChip("+2小时") { onQuickDuration(120) }
                    QuickChip("21:50返校", onReturnBeforeCurfew)
                }

                Spacer(Modifier.height(14.dp))

                OutlinedTextField(
                    value = state.reason,
                    onValueChange = onReasonChange,
                    label = { Text("外出事由") },
                    placeholder = { Text("例如：买饭、购买生活用品、外出办事") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                )

                Spacer(Modifier.height(10.dp))

                OutlinedTextField(
                    value = state.destination,
                    onValueChange = onDestinationChange,
                    label = { Text("外出地点") },
                    placeholder = { Text("例如：学校门口、周边商超") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                )

                state.submitError?.let { err ->
                    Spacer(Modifier.height(10.dp))
                    Text(
                        err,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                Spacer(Modifier.height(14.dp))

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(
                        onClick = onSavePreset,
                        enabled = !state.submitting,
                        modifier = Modifier.height(48.dp),
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp),
                    ) {
                        Icon(Icons.Outlined.BookmarkAdd, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("存模板", fontSize = 13.sp)
                    }

                    Button(
                        onClick = onSubmit,
                        enabled = !state.submitting && !state.loading,
                        modifier = Modifier.weight(1f).height(48.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = BrandGreen,
                            contentColor = BrandOnColor,
                        ),
                    ) {
                        if (state.submitting) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
                            Spacer(Modifier.width(8.dp))
                            Text("正在报备…", fontWeight = FontWeight.SemiBold)
                        } else {
                            Icon(Icons.AutoMirrored.Outlined.Send, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("立即快速登记", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                        }
                    }
                }
            }
        }

        // 4) 自动预填学生档案（折叠展开，身份证/手机脱敏展示）
        item {
            PrefilledStudentCard(
                draft = state.draft,
                loading = state.loading,
                expanded = showStudentDetails,
                onToggle = { showStudentDetails = !showStudentDetails },
                onRefresh = onRefresh,
                onOpenLeaveApply = {
                    onOpenLeaveApply(state.draft?.leaveApplyUrl ?: OutingFormDraft.DEFAULT_LEAVE_APPLY_URL)
                },
            )
        }

        // 5) 最近外出登记记录
        item {
            RecentOutingRecordsCard(records = state.records)
        }
    }

    // 提交成功确认弹窗（明确告知已发送，并支持直接出示门禁码）
    state.submitSuccessMessage?.let { okMsg ->
        AlertDialog(
            onDismissRequest = onDismissSubmitSuccess,
            containerColor = CardWhite,
            icon = {
                Icon(
                    Icons.Outlined.CheckCircle,
                    contentDescription = null,
                    tint = Color(0xFF15B879),
                    modifier = Modifier.size(34.dp),
                )
            },
            title = {
                Text(
                    "外出登记已发送",
                    fontWeight = FontWeight.Bold,
                    color = InkDark,
                )
            },
            text = {
                Text(
                    okMsg,
                    fontSize = 14.sp,
                    lineHeight = 21.sp,
                    color = InkMid,
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDismissSubmitSuccess()
                        onOpenIdentityQr()
                    },
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF15B879),
                        contentColor = Color.White,
                    ),
                ) {
                    Icon(Icons.Outlined.QrCode2, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("出示门禁码", fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissSubmitSuccess) {
                    Text("知道了", color = InkMid)
                }
            },
        )
    }

    // Material 3 精确时间选择弹窗
    pickingField?.let { field ->
        val currentStr = if (field == "depart") state.departTime else state.returnTime
        val parsed = runCatching { LocalTime.parse(currentStr, DateTimeFormatter.ofPattern("HH:mm:ss")) }
            .getOrDefault(LocalTime.of(12, 0))
        val pickerState = rememberTimePickerState(
            initialHour = parsed.hour,
            initialMinute = parsed.minute,
            is24Hour = true,
        )
        AlertDialog(
            onDismissRequest = { pickingField = null },
            title = {
                Text(
                    if (field == "depart") "选择外出时间" else "选择预计返回时间",
                    fontWeight = FontWeight.SemiBold,
                )
            },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                    TimePicker(state = pickerState)
                    Text("仅允许 06:00–21:59，超过 22:00 请走请假申请", fontSize = 11.sp, color = InkGray)
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val formatted = String.format(Locale.US, "%02d:%02d:00", pickerState.hour, pickerState.minute)
                        if (field == "depart") onDepartTimeChange(formatted) else onReturnTimeChange(formatted)
                        pickingField = null
                    },
                ) {
                    Text("确定", fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pickingField = null }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun AuthErrorBanner(
    message: String,
    onVerify: () -> Unit,
    onRetry: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(if (IsDark) Color(0xFF3A1F21) else Color(0xFFFDECEC))
            .padding(14.dp),
    ) {
        Text(
            message,
            fontSize = 13.sp,
            lineHeight = 18.sp,
            color = if (IsDark) Color(0xFFFFB4AB) else Color(0xFFB3261E),
        )
        Spacer(Modifier.height(10.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Button(
                onClick = onVerify,
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                colors = ButtonDefaults.buttonColors(containerColor = BrandGreen, contentColor = BrandOnColor),
            ) {
                Text("学工登录校验", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
            OutlinedButton(
                onClick = onRetry,
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
            ) {
                Text("重试加载", fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun CurfewWarningCard(onOpenLeaveApply: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(if (IsDark) WarnBgDark else WarnBgLight)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Outlined.Schedule,
            contentDescription = null,
            tint = if (IsDark) WarnFgDark else WarnFgLight,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(10.dp))
        Text(
            "外出登记仅支持 06:00–21:59 返回，超时请走请假申请",
            fontSize = 12.sp,
            lineHeight = 17.sp,
            color = if (IsDark) WarnFgDark else WarnFgLight,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            "请假申请",
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (IsDark) WarnFgDark else WarnFgLight,
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background((if (IsDark) WarnFgDark else WarnFgLight).copy(alpha = 0.14f))
                .clickable(onClick = onOpenLeaveApply)
                .padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}

@Composable
private fun TimeFieldTile(
    label: String,
    value: String,
    fullValue: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Column(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(if (IsDark) Color.White.copy(alpha = 0.07f) else Color(0xFFF3F5FA))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Text(label, fontSize = 11.sp, color = InkMid)
        Spacer(Modifier.height(4.dp))
        Row {
            Text(
                value,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                color = InkDark,
                modifier = Modifier.alignByBaseline(),
            )
            Spacer(Modifier.width(4.dp))
            Text(
                fullValue.substringAfterLast(":", "00").let { ":$it" },
                fontSize = 11.sp,
                color = InkGray,
                modifier = Modifier.alignByBaseline(),
            )
        }
    }
}

@Composable
private fun QuickChip(label: String, onClick: () -> Unit) {
    Text(
        text = label,
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        color = BrandAccentText,
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(BrandGreenSoft)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    )
}

@Composable
private fun PrefilledStudentCard(
    draft: OutingFormDraft?,
    loading: Boolean,
    expanded: Boolean,
    onToggle: () -> Unit,
    onRefresh: () -> Unit,
    onOpenLeaveApply: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(CardWhite)
            .padding(16.dp),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(enabled = draft != null, onClick = onToggle),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(BrandGreenSoft),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Outlined.Badge, null, tint = BrandIcon, modifier = Modifier.size(18.dp))
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = if (draft != null) {
                        "${draft.name.ifBlank { "学生信息" }} · ${draft.studentId}"
                    } else if (loading) {
                        "正在自动拉取学工预填信息…"
                    } else {
                        "尚未加载学工预填信息"
                    },
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = InkDark,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = if (draft != null) {
                        listOf(draft.classLabel, draft.buildingLabel, draft.roomNo.takeIf { it.isNotBlank() }?.let { "${it}室" })
                            .filter { !it.isNullOrBlank() }
                            .joinToString(" · ")
                            .ifBlank { "${draft.schoolYear} ${draft.termLabel}" }
                    } else {
                        "点击右侧刷新同步学号、班级、宿舍等自动预填字段"
                    },
                    fontSize = 12.sp,
                    color = InkGray,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (loading) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = BrandAccentText)
            } else if (draft != null) {
                Icon(
                    if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    contentDescription = "展开预填信息",
                    tint = InkGray,
                )
            } else {
                IconButton(onClick = onRefresh, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Outlined.Refresh, "刷新", tint = BrandIcon, modifier = Modifier.size(18.dp))
                }
            }
        }

        AnimatedVisibility(visible = expanded && draft != null) {
            if (draft != null) {
                Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    HorizontalDivider(thickness = 0.5.dp, color = Hairline)
                    Spacer(Modifier.height(4.dp))
                    InfoRow("学号 / 姓名", "${draft.studentId} · ${draft.name}（${draft.genderLabel}）")
                    InfoRow("身份证号", draft.idCardMasked)
                    InfoRow("联系电话", draft.phoneMasked)
                    InfoRow("学院 / 专业", listOf(draft.collegeLabel, draft.majorLabel).filter { it.isNotBlank() }.joinToString(" · "))
                    InfoRow("年级 / 班级", listOf(draft.grade, draft.classLabel).filter { it.isNotBlank() }.joinToString(" · "))
                    InfoRow("政治面貌", draft.politicalLabel)
                    InfoRow("楼栋 / 寝室", listOf(draft.buildingLabel, draft.roomNo).filter { it.isNotBlank() }.joinToString(" · "))
                    InfoRow("学年 / 学期", "${draft.schoolYear} ${draft.termLabel}".trim())
                    if (draft.applyTime.isNotBlank()) {
                        InfoRow("表单申请时间", draft.applyTime)
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        HorizontalDivider(thickness = 0.5.dp, color = Hairline)
        Spacer(Modifier.height(10.dp))
        Text(
            "提示：当日外出报备成功后自动获得龙山及校本部门禁权限；超过 22:00 返回请使用请假申请，请假日期请勿与当日外出登记重叠。",
            fontSize = 11.sp,
            lineHeight = 16.sp,
            color = InkGray,
        )
        Spacer(Modifier.height(6.dp))
        Row(
            Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onOpenLeaveApply)
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "返回晚于 22:00？前往请假申请（qjsq）",
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = BrandAccentText,
            )
            Spacer(Modifier.width(4.dp))
            Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, tint = BrandAccentText, modifier = Modifier.size(14.dp))
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    if (value.isBlank()) return
    AdaptivePair(
        leading = { Text(label, style = MaterialTheme.typography.bodySmall, color = InkGray) },
    ) {
        Text(value, style = MaterialTheme.typography.bodySmall, color = InkDark)
    }
}

@Composable
private fun RecentOutingRecordsCard(records: List<OutingRecord>) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(CardWhite)
            .padding(16.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("最近外出记录", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = InkDark, modifier = Modifier.weight(1f))
            if (records.isNotEmpty()) {
                Text("${records.size} 条", fontSize = 12.sp, color = InkGray)
            }
        }
        Spacer(Modifier.height(10.dp))
        if (records.isEmpty()) {
            Text("暂无记录，提交快速登记后会自动显示在这里", fontSize = 12.sp, color = InkGray)
        } else {
            records.take(10).forEachIndexed { idx, rec ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = listOf(rec.reason, rec.destination).filter { it.isNotBlank() }.joinToString(" · ")
                                .ifBlank { "外出登记" },
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            color = InkDark,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(2.dp))
                        val datePart = rec.createTime.ifBlank { rec.applyTime }.take(16)
                        if (datePart.isNotBlank()) {
                            Text(datePart, fontSize = 11.sp, color = InkGray)
                        }
                    }
                    Spacer(Modifier.width(10.dp))
                    val timeSpan = listOf(rec.departTime.take(5), rec.returnTime.take(5))
                        .filter { it.isNotBlank() }
                        .joinToString("–")
                    if (timeSpan.isNotBlank()) {
                        Text(
                            timeSpan,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = BrandAccentText,
                        )
                    }
                }
                if (idx < minOf(records.size, 10) - 1) {
                    HorizontalDivider(thickness = 0.5.dp, color = Hairline)
                }
            }
        }
    }
}
