package top.kiespro.stdu.ui.profile

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.kiespro.stdu.data.local.AppSettings
import top.kiespro.stdu.data.model.PROFILE_SHIFT_810
import top.kiespro.stdu.data.model.PeriodProfile
import top.kiespro.stdu.data.model.PeriodTime
import top.kiespro.stdu.data.model.STDU_CAMPUSES
import top.kiespro.stdu.data.model.benbuPeriodTimes
import top.kiespro.stdu.data.model.defaultPeriodProfileIdForCampus
import top.kiespro.stdu.data.model.longshanPeriodTimes
import top.kiespro.stdu.ui.MainViewModel
import top.kiespro.stdu.ui.theme.*
import java.time.LocalDate

private val TIME_REGEX = Regex("""^([01]?\d|2[0-3]):([0-5]\d)$""")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ProfileEditors(
    editor: String?,
    settings: AppSettings,
    start: LocalDate,
    model: MainViewModel,
    effectiveCampusId: String = settings.effectiveCampusId(),
    fallbackGreetingName: String = "",
    dismiss: () -> Unit,
) {
    if (editor == "date") {
        val picker = rememberDatePickerState(initialSelectedDateMillis = start.toEpochDay() * 86_400_000L)
        DatePickerDialog(onDismissRequest = dismiss, confirmButton = {
            TextButton(onClick = { picker.selectedDateMillis?.let { model.setTermStartEpochDay(it / 86_400_000L) }; dismiss() }) { Text("确定") }
        }, dismissButton = { TextButton(onClick = dismiss) { Text("取消") } }) {
            DatePicker(picker, title = { Text("第一周第一天", modifier = Modifier.padding(16.dp), color = InkDark) })
        }
    }
    if (editor == "periods") PeriodProfileManagerDialog(settings, model, dismiss)
    if (editor == "edit-active-period") {
        val active = settings.activePeriodProfile()
        PeriodEditorDialog(active, onDismiss = dismiss) { model.savePeriodProfile(it); dismiss() }
    }
    if (editor == "weeks") {
        var value by rememberSaveable { mutableStateOf(settings.termWeeks.toString()) }
        var error by remember { mutableStateOf(false) }
        AlertDialog(onDismissRequest = dismiss, title = { Text("学期周数") }, text = {
            OutlinedTextField(value, { value = it; error = false }, singleLine = true, label = { Text("4–30 周") }, isError = error,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), supportingText = { if (error) Text("请输入 4–30 的整数") })
        }, confirmButton = { TextButton(onClick = { val weeks = value.toIntOrNull(); if (weeks != null && weeks in 4..30) { model.setTermWeeks(weeks); dismiss() } else error = true }) { Text("保存") } },
            dismissButton = { TextButton(onClick = dismiss) { Text("取消") } }, containerColor = CardWhite)
    }
    if (editor == "campus") {
        val profilesById = remember(settings.periodProfilesJson) {
            settings.periodProfiles().associateBy { it.id }
        }
        AlertDialog(onDismissRequest = dismiss, title = { Text("所在校区") }, text = {
            Column {
                Text(
                    "选择校区将同步切换对应作息方案，并作为空教室、天气等功能的默认校区；后续可在「作息方案」中单独修改。",
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = InkMid,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                STDU_CAMPUSES.forEach { campus ->
                    val boundProfile = defaultPeriodProfileIdForCampus(campus.id)?.let { profilesById[it] }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { model.setCampusId(campus.id); dismiss() }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = effectiveCampusId == campus.id,
                            onClick = { model.setCampusId(campus.id); dismiss() },
                        )
                        Column(Modifier.weight(1f)) {
                            Text(campus.name, fontSize = 15.sp, color = InkDark)
                            if (boundProfile != null) {
                                Text(
                                    "同步切换：${boundProfile.name} · ${boundProfile.periods.size}节",
                                    fontSize = 11.sp,
                                    color = InkGray,
                                )
                            }
                        }
                    }
                }
            }
        }, confirmButton = { TextButton(onClick = dismiss) { Text("关闭") } }, containerColor = CardWhite)
    }
    if (editor == "url") {
        var url by rememberSaveable { mutableStateOf(settings.baseUrl) }
        AlertDialog(onDismissRequest = dismiss, title = { Text("教务系统地址") }, text = {
            OutlinedTextField(url, { url = it }, singleLine = true, placeholder = { Text("https://jw.stdu.edu.cn") })
        }, confirmButton = { TextButton(onClick = { model.setBaseUrl(url.trim().removeSuffix("/")); dismiss() }) { Text("保存") } },
            dismissButton = { TextButton(onClick = dismiss) { Text("取消") } }, containerColor = CardWhite)
    }
    if (editor == "greeting-name") {
        var nameInput by rememberSaveable { mutableStateOf(settings.greetingName) }
        val previewName = nameInput.trim().ifEmpty { fallbackGreetingName.trim().ifEmpty { "同学" } }
        AlertDialog(
            onDismissRequest = dismiss,
            title = { Text("自定义首页称呼", fontWeight = FontWeight.SemiBold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = nameInput,
                        onValueChange = { if (it.length <= 20) nameInput = it },
                        singleLine = true,
                        label = { Text("称呼（最多 20 字）") },
                        placeholder = { Text("留空默认使用教务姓名") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = "预览：午安，$previewName",
                        fontSize = 12.sp,
                        color = BrandAccentText,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = "保存自定义称呼后将自动开启「问候语显示称呼」；留空则恢复默认。",
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        color = InkGray,
                    )
                }
            },
            confirmButton = {
                Row {
                    if (nameInput.isNotEmpty()) {
                        TextButton(onClick = { nameInput = "" }) { Text("清空", color = InkMid) }
                    }
                    TextButton(onClick = {
                        model.setGreetingName(nameInput.trim().take(20), enableShowIfNonBlank = true)
                        dismiss()
                    }) { Text("保存", color = BrandAccentText) }
                }
            },
            dismissButton = { TextButton(onClick = dismiss) { Text("取消") } },
            containerColor = CardWhite,
            shape = RoundedCornerShape(20.dp),
        )
    }
}

@Composable
internal fun PeriodProfileManagerDialog(
    settings: AppSettings,
    model: MainViewModel,
    onDismiss: () -> Unit,
) {
    val profiles = settings.periodProfiles()
    val activeId = settings.activePeriodProfile().id
    var editing by remember { mutableStateOf<PeriodProfile?>(null) }

    editing?.let { target ->
        PeriodEditorDialog(
            initial = target,
            onDismiss = { editing = null },
            onSave = { updated ->
                model.savePeriodProfile(updated)
                editing = null
            },
        )
        return
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("作息方案", fontWeight = FontWeight.SemiBold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    "不同学院上课时间不同，可一键切换或新建专属方案（修改作息不影响所在校区）：",
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = InkMid,
                )
                Spacer(Modifier.height(10.dp))
                profiles.forEach { profile ->
                    val selected = profile.id == activeId
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { model.selectPeriodProfile(profile.id) }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = selected,
                            onClick = { model.selectPeriodProfile(profile.id) },
                        )
                        Column(Modifier.weight(1f)) {
                            Text(
                                profile.name,
                                fontSize = 14.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                color = InkDark,
                            )
                            Text(
                                "第1节 ${profile.firstStartText()} · 共 ${profile.periods.size} 节",
                                fontSize = 11.sp,
                                color = InkGray,
                            )
                        }
                        IconButton(onClick = { editing = profile }, modifier = Modifier.size(34.dp)) {
                            Icon(Icons.Outlined.Edit, "编辑", tint = InkMid, modifier = Modifier.size(18.dp))
                        }
                        if (!profile.builtin) {
                            IconButton(onClick = { model.deletePeriodProfile(profile.id) }, modifier = Modifier.size(34.dp)) {
                                Icon(Icons.Outlined.DeleteOutline, "删除", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Row {
                TextButton(onClick = {
                    editing = PeriodProfile(
                        id = "custom_${System.currentTimeMillis()}",
                        name = "",
                        periods = settings.periodTimes(),
                        builtin = false,
                    )
                }) { Text("新建方案", color = BrandAccentText) }
                TextButton(onClick = onDismiss) { Text("完成") }
            }
        },
        containerColor = CardWhite,
        shape = RoundedCornerShape(20.dp),
    )
}

@Composable
internal fun PeriodEditorDialog(
    initial: PeriodProfile,
    onDismiss: () -> Unit,
    onSave: (PeriodProfile) -> Unit,
) {
    var profileName by rememberSaveable(initial.id) { mutableStateOf(initial.name) }
    val periods = remember(initial.id) { initial.periods.sortedBy { it.period } }
    val starts = remember(initial.id) { periods.map { it.startText() }.toMutableStateList() }
    val ends = remember(initial.id) { periods.map { it.endText() }.toMutableStateList() }
    var error by remember { mutableStateOf<String?>(null) }

    val morningRange = if (periods.size >= 13) 1..5 else 1..4

    fun shiftMorning(deltaMinutes: Int) {
        for (i in periods.indices) {
            if (periods[i].period !in morningRange) continue
            val sm = TIME_REGEX.matchEntire(starts[i].trim()) ?: continue
            val em = TIME_REGEX.matchEntire(ends[i].trim()) ?: continue
            val sTotal = (sm.groupValues[1].toInt() * 60 + sm.groupValues[2].toInt() + deltaMinutes).coerceIn(0, 23 * 60 + 59)
            val eTotal = (em.groupValues[1].toInt() * 60 + em.groupValues[2].toInt() + deltaMinutes).coerceIn(0, 23 * 60 + 59)
            starts[i] = "%02d:%02d".format(sTotal / 60, sTotal % 60)
            ends[i] = "%02d:%02d".format(eTotal / 60, eTotal % 60)
        }
        error = null
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial.name.isBlank()) "新建作息方案" else "编辑作息时间", fontWeight = FontWeight.SemiBold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (!initial.builtin) {
                    OutlinedTextField(
                        value = profileName,
                        onValueChange = { profileName = it; error = null },
                        singleLine = true,
                        label = { Text("方案名称（如：土木学院 08:10）") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(10.dp))
                } else {
                    Text(initial.name, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = BrandAccentText)
                    Spacer(Modifier.height(6.dp))
                }
                Text(
                    "可快捷微调上午（${morningRange.first}–${morningRange.last} 节）或逐节编辑：",
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = InkMid,
                )
                Spacer(Modifier.height(8.dp))
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    PeriodQuickChip("恢复预设") {
                        val defaults = if (initial.id == PROFILE_SHIFT_810 || periods.size == 11) {
                            longshanPeriodTimes()
                        } else {
                            benbuPeriodTimes()
                        }
                        defaults.forEachIndexed { idx, d ->
                            if (idx < starts.size) starts[idx] = d.startText()
                            if (idx < ends.size) ends[idx] = d.endText()
                        }
                        error = null
                    }
                    PeriodQuickChip("上午 +10分") { shiftMorning(10) }
                    PeriodQuickChip("上午 -10分") { shiftMorning(-10) }
                }
                Spacer(Modifier.height(10.dp))
                periods.forEachIndexed { i, p ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("第${p.period}节", fontSize = 13.sp, color = InkMid, modifier = Modifier.widthIn(min = 50.dp).padding(end = 6.dp))
                        OutlinedTextField(
                            value = starts[i],
                            onValueChange = { starts[i] = it },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                            textStyle = MaterialTheme.typography.bodySmall,
                        )
                        Text(" – ", fontSize = 13.sp, color = InkGray)
                        OutlinedTextField(
                            value = ends[i],
                            onValueChange = { ends[i] = it },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                            textStyle = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                error?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            Row {
                TextButton(onClick = {
                    val base = if (initial.id == PROFILE_SHIFT_810 || periods.size == 11) {
                        longshanPeriodTimes()
                    } else {
                        benbuPeriodTimes()
                    }
                    base.forEachIndexed { idx, d ->
                        if (idx < starts.size) starts[idx] = d.startText()
                        if (idx < ends.size) ends[idx] = d.endText()
                    }
                    error = null
                }) { Text("恢复默认", color = InkMid) }
                TextButton(onClick = {
                    val cleanName = if (initial.builtin) initial.name else profileName.trim()
                    if (cleanName.isBlank()) {
                        error = "请输入方案名称"
                        return@TextButton
                    }
                    val parsed = mutableListOf<PeriodTime>()
                    for ((i, p) in periods.withIndex()) {
                        val sm = TIME_REGEX.matchEntire(starts[i].trim())
                        val em = TIME_REGEX.matchEntire(ends[i].trim())
                        if (sm == null || em == null) {
                            error = "时间格式应为 HH:mm，如 08:00"
                            return@TextButton
                        }
                        val sh = sm.groupValues[1].toInt()
                        val smin = sm.groupValues[2].toInt()
                        val eh = em.groupValues[1].toInt()
                        val emin = em.groupValues[2].toInt()
                        if (sh * 60 + smin >= eh * 60 + emin) {
                            error = "第${p.period}节的下课时间应晚于上课时间"
                            return@TextButton
                        }
                        parsed += PeriodTime(
                            period = p.period,
                            startHour = sh,
                            startMinute = smin,
                            endHour = eh,
                            endMinute = emin,
                        )
                    }
                    onSave(initial.copy(name = cleanName, periods = parsed))
                }) { Text("保存", color = BrandAccentText) }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
        containerColor = CardWhite,
        shape = RoundedCornerShape(20.dp),
    )
}

@Composable
private fun PeriodQuickChip(label: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier.heightIn(min = 36.dp),
        shape = RoundedCornerShape(10.dp),
        color = BrandGreenSoft,
    ) {
        Box(Modifier.padding(vertical = 7.dp, horizontal = 8.dp), contentAlignment = Alignment.Center) {
            Text(label, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = BrandAccentText, textAlign = TextAlign.Center)
        }
    }
}
