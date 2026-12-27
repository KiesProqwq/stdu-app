package top.kiespro.stdu.ui.ekta

import android.app.DatePickerDialog
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.kiespro.stdu.data.ekta.*
import top.kiespro.stdu.ui.adaptive.AdaptivePair
import top.kiespro.stdu.ui.glass.HapticType
import top.kiespro.stdu.ui.glass.liquidPress
import top.kiespro.stdu.ui.theme.*
import java.time.LocalDate
import java.util.Locale

// ============================================================ 活动详情 + 报名/取消（含服务端二次核验）

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EktaActivityDetailSheet(
    state: EktaUiState,
    fallback: EktaActivityItem,
    onRetry: () -> Unit,
    onMaterialChange: (Long, String) -> Unit,
    onEnroll: () -> Unit,
    onOpenCancel: () -> Unit,
    onLaunchQrScan: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val detail = state.selectedActivityDetail
    val loading = state.activityDetailLoading
    val error = state.activityDetailError
    val verification = state.enrollVerification

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = SheetColor,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                detail?.name?.ifBlank { fallback.name } ?: fallback.name,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = InkDark,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val cls = detail?.classifyName?.ifBlank { fallback.classifyName } ?: fallback.classifyName
                if (cls.isNotBlank()) {
                    val (fg, bg) = ektaClassifyPalette(cls)
                    EktaTagBadge(cls, bg, fg)
                }
                EktaTagBadge(detail?.statusLabel ?: fallback.statusLabel, BrandGreenSoft, BrandAccentText)
                EktaTagBadge("活动 ${ektaFormatNumber(detail?.hours ?: fallback.hours)} 学时", EktaSoftGreenBg, EktaSoftGreenFg)
                if (detail != null && (detail.isEnrolled || detail.registrationStatus != null)) {
                    EktaRegistrationBadge(detail.registrationStatus, detail.enrollStatusLabel)
                }
            }

            // 服务端二次核验结果卡
            verification?.let { ver ->
                val (bg, fg, icon) = when {
                    ver.verifiedByServer && ver.enrolled -> Triple(EktaSoftGreenBg, EktaSoftGreenFg, Icons.Outlined.Verified)
                    ver.verifiedByServer && !ver.enrolled -> Triple(BrandGreenSoft, BrandAccentText, Icons.Outlined.CheckCircleOutline)
                    else -> Triple(EktaSoftAmberBg, EktaSoftAmberFg, Icons.Outlined.WarningAmber)
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(bg)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(icon, null, tint = fg, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(ver.message, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = fg, modifier = Modifier.weight(1f))
                }
            }

            if (loading) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 20.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = BrandGreen)
                    Spacer(Modifier.width(8.dp))
                    Text("正在拉取活动详情与实时报名状态…", fontSize = 13.sp, color = InkGray)
                }
            } else if (error != null) {
                EktaErrorBanner(error)
                TextButton(onClick = onRetry) { Text("重试加载详情", color = BrandAccentText) }
            } else if (detail != null) {
                EktaDetailRow("报名状态", detail.enrollStatusLabel)
                EktaDetailRow("报名时间", ektaFormatRange(detail.enrollStartTime, detail.enrollEndTime))
                EktaDetailRow("活动时间", ektaFormatRange(detail.startTime, detail.endTime))
                if (detail.address.isNotBlank()) EktaDetailRow("活动地点", detail.address)
                EktaDetailRow(
                    "名额进度",
                    if (detail.peopleLimit > 0) "${detail.joinMemberCount} / ${detail.peopleLimit} 人" else "不限人数",
                )
                if (detail.organizationName.isNotBlank()) EktaDetailRow("主办组织", detail.organizationName)
                if (detail.managerName.isNotBlank()) {
                    val mgr = listOf(detail.managerName, detail.contact).filter { it.isNotBlank() }.joinToString(" · ")
                    EktaDetailRow("负责人", mgr)
                }
                if (detail.collegeNames.isNotEmpty()) {
                    EktaDetailRow("限定学院", detail.collegeNames.joinToString("、"))
                }
                if (detail.organizationNames.isNotEmpty()) {
                    EktaDetailRow("限定组织", detail.organizationNames.joinToString("、"))
                }
                detail.honestLimit?.takeIf { it > 0 }?.let {
                    EktaDetailRow("诚信分要求", "≥ $it 分")
                }

                // 若未报名且活动需要个人报名材料，展示输入框
                val finished = detail.activityStatus in 8..12
                val personalMaterials = detail.materials.filter { it.isTeam == 0 }
                if (!finished && !detail.isEnrolled && personalMaterials.isNotEmpty()) {
                    HorizontalDivider(color = Hairline, thickness = 0.5.dp)
                    Text("报名需填写信息", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = InkDark)
                    personalMaterials.forEach { field ->
                        OutlinedTextField(
                            value = state.materialInputs[field.fieldId] ?: field.value,
                            onValueChange = { onMaterialChange(field.fieldId, it) },
                            label = { Text(field.fieldName) },
                            singleLine = true,
                            enabled = !state.enrollBusy,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }

                // 报名 / 扫码签到 / 取消报名操作区
                if (detail.canScan || detail.canCancelEnrollment) {
                    HorizontalDivider(color = Hairline, thickness = 0.5.dp)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (detail.canScan) {
                            Button(
                                onClick = onLaunchQrScan,
                                enabled = !state.enrollBusy,
                                modifier = Modifier.weight(1f).height(46.dp),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = BrandGreen,
                                    contentColor = BrandOnColor,
                                ),
                            ) {
                                Icon(Icons.Outlined.QrCodeScanner, null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("扫码签到/签退", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        if (detail.canCancelEnrollment) {
                            OutlinedButton(
                                onClick = onOpenCancel,
                                enabled = !state.enrollBusy,
                                modifier = Modifier.height(46.dp),
                                shape = RoundedCornerShape(12.dp),
                            ) {
                                Text("取消报名", fontSize = 13.sp, color = EktaSoftRedFg, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                    if (detail.canScan && state.reminderEnabled && detail.id !in state.ignoredReminderIds &&
                        state.myActivities.any { it.id == detail.id && it.needsSignReminder(System.currentTimeMillis()) }
                    ) {
                        Text(
                            "已开启签到和签退提醒，活动开始前 15 分钟、开始时和结束前 10 分钟将收到通知。",
                            fontSize = 11.sp,
                            color = InkGray,
                            lineHeight = 16.sp,
                        )
                    }
                } else if (!finished && !detail.isEnrolled) {
                    HorizontalDivider(color = Hairline, thickness = 0.5.dp)
                    val canTryEnroll = detail.activityStatus == 5 || fallback.canEnrollNow
                    Button(
                        onClick = onEnroll,
                        enabled = !state.enrollBusy && canTryEnroll,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = BrandGreen,
                            contentColor = BrandOnColor,
                        ),
                    ) {
                        if (state.enrollBusy) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = BrandOnColor)
                            Spacer(Modifier.width(8.dp))
                            Text("正在提交并向服务端二次核验…", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        } else {
                            Text(
                                if (canTryEnroll) "立即报名（自动服务端二次核验）" else "当前不在报名时段（${detail.statusLabel}）",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                    Text(
                        "点击报名后将向服务端提交并立即回查你的真实报名状态，确认服务端落库成功才会显示已报名。",
                        fontSize = 11.sp,
                        color = InkGray,
                        lineHeight = 16.sp,
                    )
                }

                if (detail.introduce.isNotBlank()) {
                    HorizontalDivider(color = Hairline, thickness = 0.5.dp)
                    Text("活动简介", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = InkDark)
                    Text(detail.introduce, fontSize = 13.sp, lineHeight = 20.sp, color = InkMid)
                }
                if (detail.attachments.isNotEmpty()) {
                    HorizontalDivider(color = Hairline, thickness = 0.5.dp)
                    Text("活动附件", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = InkDark)
                    detail.attachments.forEach { att ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(EktaChipIdleBg)
                                .liquidPress(pressedScale = 0.98f, haptic = HapticType.TAP) {
                                    try {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(att.url)))
                                    } catch (_: Exception) {
                                    }
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Outlined.AttachFile, null, tint = BrandAccentText, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                att.name,
                                fontSize = 12.sp,
                                color = BrandAccentText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
                if (detail.notices.isNotEmpty()) {
                    HorizontalDivider(color = Hairline, thickness = 0.5.dp)
                    Text("活动通知", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = InkDark)
                    detail.notices.forEach { n ->
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(EktaChipIdleBg)
                                .padding(12.dp),
                        ) {
                            if (n.title.isNotBlank()) {
                                Text(n.title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = InkDark)
                            }
                            if (n.content.isNotBlank()) {
                                Text(n.content, fontSize = 12.sp, color = InkMid, modifier = Modifier.padding(top = 2.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun EktaCancelEnrollDialog(
    detail: EktaActivityDetail,
    reason: String,
    busy: Boolean,
    onReasonChange: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val requiresReason = detail.applyStatus == 2
    val tooClose = detail.startTime > 0L && (detail.startTime - System.currentTimeMillis()) in 0L until 3_600_000L
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SheetColor,
        title = { Text("取消报名", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = InkDark) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(detail.name, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = InkMid)
                if (tooClose) {
                    Text(
                        "提醒：距活动开始不足 1 小时，服务端可能拒绝取消报名。",
                        fontSize = 12.sp,
                        color = EktaSoftAmberFg,
                    )
                }
                OutlinedTextField(
                    value = reason,
                    onValueChange = onReasonChange,
                    label = { Text(if (requiresReason) "取消理由（必填）" else "取消理由（选填）") },
                    placeholder = { Text("例如：课程/实验时间冲突") },
                    minLines = 2,
                    maxLines = 4,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                enabled = !busy && (!requiresReason || reason.trim().isNotEmpty()),
                colors = ButtonDefaults.buttonColors(containerColor = EktaSoftRedFg, contentColor = Color.White),
            ) {
                if (busy) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                else Text("确认取消")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) { Text("返回", color = InkMid) }
        },
    )
}

// ============================================================ 未读二课通知弹窗（点开一次全部消红点）

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EktaNoticesSheet(
    state: EktaUiState,
    onLoadMore: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = SheetColor,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.76f)
                .padding(horizontal = 20.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("第二课堂通知", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = InkDark)
                    Text(
                        "已自动清除全部红点提醒 · 共 ${state.noticeTotal} 条通知",
                        fontSize = 11.sp,
                        color = InkGray,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                TextButton(onClick = onDismiss) {
                    Text("关闭", color = BrandAccentText)
                }
            }
            Spacer(Modifier.height(10.dp))

            state.noticesError?.let { err ->
                EktaErrorBanner(err)
                Spacer(Modifier.height(8.dp))
            }

            if (state.noticesLoading && state.notices.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = BrandGreen, strokeWidth = 2.2.dp)
                }
            } else if (state.notices.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("暂无二课通知", fontSize = 14.sp, color = InkGray)
                }
            } else {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(state.notices, key = { "${it.id}-${it.ctime}" }) { item ->
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(CardWhite)
                                .padding(14.dp),
                        ) {
                            AdaptivePair(
                                leading = {
                                    Text(
                                        item.subTypeName.ifBlank { "系统通知" },
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = InkDark,
                                    )
                                },
                            ) {
                                if (item.ctime > 0L) {
                                    Text(ektaFormatDateTime(item.ctime), fontSize = 11.sp, color = InkGray)
                                }
                            }
                            if (item.content.isNotBlank()) {
                                Text(
                                    item.content,
                                    fontSize = 13.sp,
                                    lineHeight = 19.sp,
                                    color = InkMid,
                                    modifier = Modifier.padding(top = 6.dp),
                                )
                            }
                        }
                    }
                    if (state.notices.size < state.noticeTotal) {
                        item {
                            EktaLoadMoreRow(
                                loading = state.noticesLoadingMore,
                                loaded = state.notices.size,
                                total = state.noticeTotal,
                                onClick = onLoadMore,
                            )
                        }
                    }
                }
            }
        }
    }
}

// ============================================================ 奖励在线申报表单弹窗

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EktaRewardApplySheet(
    state: EktaUiState,
    target: EktaDeclarableProject,
    onSelectOption: (Long) -> Unit,
    onStartDateChange: (String) -> Unit,
    onEndDateChange: (String) -> Unit,
    onReportChange: (String) -> Unit,
    onPickProofUri: (Uri) -> Unit,
    onRemoveProof: (String) -> Unit,
    onSubmit: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) onPickProofUri(uri)
    }
    val detail = state.applyProjectDetail

    fun pickDate(current: String, onPicked: (String) -> Unit) {
        val base = runCatching { LocalDate.parse(current) }.getOrElse { LocalDate.now() }
        DatePickerDialog(
            context,
            { _, year, month, day ->
                onPicked(String.format(Locale.US, "%04d-%02d-%02d", year, month + 1, day))
            },
            base.year,
            base.monthValue - 1,
            base.dayOfMonth,
        ).show()
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = SheetColor,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(target.name, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = InkDark)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (target.classifyName.isNotBlank()) {
                    val (fg, bg) = ektaClassifyPalette(target.classifyName)
                    EktaTagBadge(target.classifyName, bg, fg)
                }
                if (target.limitTypeName.isNotBlank()) {
                    EktaTagBadge(target.limitTypeName, EktaChipIdleBg, InkMid)
                }
                if (state.applyTermStartDate.isNotBlank()) {
                    EktaTagBadge("本学期起始 ${state.applyTermStartDate}", BrandGreenSoft, BrandAccentText)
                }
            }

            if (state.applyDetailLoading) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 20.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = BrandGreen)
                    Spacer(Modifier.width(8.dp))
                    Text("正在加载奖项选项…", fontSize = 13.sp, color = InkGray)
                }
            } else if (state.applyDetailError != null) {
                EktaErrorBanner(state.applyDetailError)
            } else if (detail != null) {
                if (detail.explains.isNotBlank()) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(EktaSoftAmberBg)
                            .padding(12.dp),
                    ) {
                        Text("填写说明", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = EktaSoftAmberFg)
                        Text(
                            detail.explains,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                            color = EktaSoftAmberFg,
                            modifier = Modifier.padding(top = 3.dp),
                        )
                    }
                }

                // 1) 选择奖项等级
                Text("选择奖项等级", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = InkDark)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    detail.options.forEach { opt ->
                        val selected = state.applySelectedOptionId == opt.id
                        val borderColor = if (selected) BrandGreen else Hairline
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (selected) BrandGreenSoft else CardWhite)
                                .border(1.dp, borderColor, RoundedCornerShape(12.dp))
                                .liquidPress(
                                    enabled = !opt.exhausted && !state.applySubmitting,
                                    pressedScale = 0.985f,
                                    haptic = HapticType.TICK,
                                ) { onSelectOption(opt.id) }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    opt.name,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (opt.exhausted) InkGray else InkDark,
                                )
                                Text(
                                    if (opt.exhausted) "${opt.quotaHint}（已达上限）" else opt.quotaHint,
                                    fontSize = 11.sp,
                                    color = if (opt.exhausted) EktaSoftRedFg else InkGray,
                                    modifier = Modifier.padding(top = 2.dp),
                                )
                            }
                            Text(
                                "+${ektaFormatNumber(opt.hours)} 学时",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (opt.exhausted) InkGray else BrandAccentText,
                            )
                        }
                    }
                }

                // 2) 起止日期
                Text("项目日期", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = InkDark)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    DatePickCard(
                        label = "开始日期",
                        value = state.applyStartDate,
                        modifier = Modifier.weight(1f),
                        onClick = { pickDate(state.applyStartDate, onStartDateChange) },
                    )
                    DatePickCard(
                        label = "结束日期",
                        value = state.applyEndDate,
                        modifier = Modifier.weight(1f),
                        onClick = { pickDate(state.applyEndDate, onEndDateChange) },
                    )
                }

                // 3) 申报说明
                OutlinedTextField(
                    value = state.applyReport,
                    onValueChange = onReportChange,
                    label = { Text("申报说明 / 获奖描述") },
                    placeholder = { Text("简述比赛/荣誉名称、主办方及获奖情况") },
                    minLines = 2,
                    maxLines = 4,
                    enabled = !state.applySubmitting,
                    modifier = Modifier.fillMaxWidth(),
                )

                // 4) 证明材料上传（必填）
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "证明材料（必填，支持图片/PDF/文档）",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = InkDark,
                        modifier = Modifier.weight(1f),
                    )
                    EktaActionPill(
                        label = if (state.applyUploading) "上传中…" else "添加材料",
                        loading = state.applyUploading,
                        onClick = { filePicker.launch("*/*") },
                    )
                }
                if (state.applyProofs.isEmpty()) {
                    Text(
                        "请上传获奖证书照片或相关证明文件（单文件 ≤ 3MB，大图会自动压缩）",
                        fontSize = 11.sp,
                        color = InkGray,
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        state.applyProofs.forEach { proof ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(EktaChipIdleBg)
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Outlined.CheckCircle, null, tint = EktaSoftGreenFg, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    "${proof.name} (${(proof.size / 1024).coerceAtLeast(1)} KB)",
                                    fontSize = 12.sp,
                                    color = InkDark,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                IconButton(
                                    onClick = { onRemoveProof(proof.url) },
                                    modifier = Modifier.size(26.dp),
                                ) {
                                    Icon(Icons.Outlined.Close, "移除", tint = InkGray, modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                }

                state.applyError?.let { EktaErrorBanner(it) }

                Button(
                    onClick = onSubmit,
                    enabled = !state.applySubmitting && !state.applyUploading && state.applySelectedOptionId > 0L,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = BrandGreen, contentColor = BrandOnColor),
                ) {
                    if (state.applySubmitting) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = BrandOnColor)
                        Spacer(Modifier.width(8.dp))
                        Text("提交申报中…", fontWeight = FontWeight.SemiBold)
                    } else {
                        Text("提交在线申报", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun DatePickCard(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Column(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(CardWhite)
            .border(1.dp, Hairline, RoundedCornerShape(12.dp))
            .liquidPress(pressedScale = 0.98f, haptic = HapticType.TICK, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text(label, fontSize = 11.sp, color = InkGray)
        Spacer(Modifier.height(3.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.CalendarToday, null, tint = BrandAccentText, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(6.dp))
            Text(value, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = InkDark)
        }
    }
}

// ============================================================ 违约申诉弹窗

@Composable
internal fun EktaAppealDialog(
    record: EktaCreditRecord,
    input: String,
    submitting: Boolean,
    error: String?,
    onInputChange: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SheetColor,
        title = {
            Text("违约申诉", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = InkDark)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    record.relationName,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = InkMid,
                )
                OutlinedTextField(
                    value = input,
                    onValueChange = onInputChange,
                    label = { Text("申诉说明") },
                    placeholder = { Text("例如：已到场参加活动，因现场网络/签到码异常未能完成打卡") },
                    minLines = 3,
                    maxLines = 5,
                    enabled = !submitting,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (error != null) {
                    Text(error, fontSize = 12.sp, color = EktaSoftRedFg)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                enabled = !submitting && input.trim().isNotEmpty(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = BrandGreen,
                    contentColor = BrandOnColor,
                ),
            ) {
                if (submitting) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = BrandOnColor)
                } else {
                    Text("提交申诉")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !submitting) {
                Text("取消", color = InkMid)
            }
        },
    )
}
