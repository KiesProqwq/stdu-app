package top.kiespro.stdu.ui.schedule

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.kiespro.stdu.data.academic.CalendarExportScope
import top.kiespro.stdu.data.academic.DeviceCalendar
import top.kiespro.stdu.data.academic.ScheduleCalendarBuilder
import top.kiespro.stdu.data.academic.SyncedTermRecord
import top.kiespro.stdu.data.academic.SystemCalendarSync
import top.kiespro.stdu.data.academic.TermSpec
import top.kiespro.stdu.data.model.CourseBlock
import top.kiespro.stdu.data.model.PeriodTime
import top.kiespro.stdu.ui.adaptive.AdaptivePair
import top.kiespro.stdu.ui.glass.HapticType
import top.kiespro.stdu.ui.glass.liquidPress
import top.kiespro.stdu.ui.glass.rememberAppHaptics
import top.kiespro.stdu.ui.theme.*
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter

enum class ScheduleExportTab(val label: String) {
    IMAGE("高清长图"),
    CALENDAR("日历同步 (.ics)"),
}

private val PillTrackBg get() = if (IsDark) Color(0xFF23232A) else Color(0xFFEFF0F3)
private val ExportChipBg get() = if (IsDark) Color(0xFF34343D) else Color(0xFFEFF0F3)
private val ExportChipText get() = if (IsDark) Color(0xFFE6E6ED) else Color(0xFF3C3C43)
private val SuccessFg get() = if (IsDark) Color(0xFF6EE7B7) else Color(0xFF15803D)
private val SuccessBg get() = if (IsDark) Color(0xFF132E24) else Color(0xFFECFDF5)
private val ErrorFg get() = if (IsDark) Color(0xFFFF8A80) else Color(0xFFC62828)
private val ErrorBg get() = if (IsDark) Color(0xFF3A1F21) else Color(0xFFFDECEC)
private val SYNC_TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm")
private val REMINDER_OPTIONS = listOf(0 to "不提醒", 10 to "提前 10 分", 15 to "提前 15 分", 20 to "提前 20 分", 30 to "提前 30 分")

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ScheduleExportSheet(
    initialTab: ScheduleExportTab,
    courses: List<CourseBlock>,
    hiddenCourses: Set<String>,
    paletteMap: Map<String, CoursePalette>,
    term: TermSpec,
    termStart: LocalDate,
    termWeeks: Int,
    week: Int,
    periodTimes: List<PeriodTime>,
    defaultShowWeekend: Boolean,
    campusName: String,
    periodProfileName: String,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptics = rememberAppHaptics()
    val accentArgb = BrandGreen.toArgb()

    var activeTab by remember(initialTab) { mutableStateOf(initialTab) }
    val initialTheme = if (IsDark) ScheduleImageTheme.DARK else ScheduleImageTheme.LIGHT

    // ---- 高清长图状态 ----
    var imageOptions by remember(defaultShowWeekend, initialTheme) {
        mutableStateOf(
            ScheduleImageOptions(
                scope = ScheduleImageScope.CURRENT_WEEK,
                layoutMode = ScheduleImageLayoutMode.LONG_IMAGE,
                theme = initialTheme,
                showWeekend = defaultShowWeekend,
                showTeacher = true,
            )
        )
    }
    var previewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var previewMetrics by remember { mutableStateOf<ScheduleImageMetrics?>(null) }
    var imageBusy by remember { mutableStateOf(false) }
    var imageMessage by remember { mutableStateOf<Pair<String, Boolean>?>(null) }

    // 异步生成实时预览图（半分辨率 720px，快速且内存占用低；正式导出渲染全尺寸 1440px）
    LaunchedEffect(
        activeTab,
        imageOptions,
        courses,
        hiddenCourses,
        term,
        termStart,
        termWeeks,
        week,
        periodTimes,
        accentArgb,
    ) {
        if (activeTab != ScheduleExportTab.IMAGE) return@LaunchedEffect
        val (bmp, metrics) = withContext(Dispatchers.Default) {
            val visible = ScheduleImageLayout.filterCourses(
                allCourses = courses,
                hiddenCourseKeys = hiddenCourses,
                scope = imageOptions.scope,
                week = week,
                termWeeks = termWeeks,
            )
            val fullMetrics = ScheduleImageLayout.computeMetrics(
                width = ScheduleImageLayout.FULL_HD_WIDTH,
                layoutMode = imageOptions.layoutMode,
                periodTimes = periodTimes,
                courses = visible,
            )
            val rendered = ScheduleImageExporter.renderBitmap(
                allCourses = courses,
                hiddenCourseKeys = hiddenCourses,
                paletteMap = paletteMap,
                term = term,
                termStart = termStart,
                termWeeks = termWeeks,
                week = week,
                periodTimes = periodTimes,
                campusName = campusName,
                periodProfileName = periodProfileName,
                accentColorArgb = accentArgb,
                options = imageOptions,
                width = ScheduleImageLayout.PREVIEW_WIDTH,
            )
            rendered to fullMetrics
        }
        previewBitmap = bmp
        previewMetrics = metrics
    }

    fun executeSaveImage() {
        if (imageBusy) return
        imageBusy = true
        imageMessage = null
        scope.launch {
            val fileName = ScheduleImageExporter.buildImageFileName(term, imageOptions, week)
            val result = withContext(Dispatchers.Default) {
                val hd = ScheduleImageExporter.renderBitmap(
                    allCourses = courses,
                    hiddenCourseKeys = hiddenCourses,
                    paletteMap = paletteMap,
                    term = term,
                    termStart = termStart,
                    termWeeks = termWeeks,
                    week = week,
                    periodTimes = periodTimes,
                    campusName = campusName,
                    periodProfileName = periodProfileName,
                    accentColorArgb = accentArgb,
                    options = imageOptions,
                    width = ScheduleImageLayout.FULL_HD_WIDTH,
                )
                try {
                    ScheduleImageExporter.saveBitmapToGallery(context, hd, fileName)
                } finally {
                    hd.recycle()
                }
            }
            imageBusy = false
            result.fold(
                onSuccess = { path ->
                    haptics.confirm()
                    imageMessage = "已保存到相册：$path" to false
                    Toast.makeText(context, "高清课表图已保存到相册", Toast.LENGTH_SHORT).show()
                },
                onFailure = { err ->
                    haptics.reject()
                    imageMessage = "保存失败：${err.message ?: "请检查存储空间或改用分享图片"}" to true
                },
            )
        }
    }

    fun executeExportImageAction(asWallpaper: Boolean) {
        if (imageBusy) return
        imageBusy = true
        imageMessage = null
        scope.launch {
            val fileName = ScheduleImageExporter.buildImageFileName(term, imageOptions, week)
            val fileResult = withContext(Dispatchers.Default) {
                runCatching {
                    val hd = ScheduleImageExporter.renderBitmap(
                        allCourses = courses,
                        hiddenCourseKeys = hiddenCourses,
                        paletteMap = paletteMap,
                        term = term,
                        termStart = termStart,
                        termWeeks = termWeeks,
                        week = week,
                        periodTimes = periodTimes,
                        campusName = campusName,
                        periodProfileName = periodProfileName,
                        accentColorArgb = accentArgb,
                        options = imageOptions,
                        width = ScheduleImageLayout.FULL_HD_WIDTH,
                    )
                    try {
                        ScheduleImageExporter.writeBitmapToCache(context, hd, fileName)
                    } finally {
                        hd.recycle()
                    }
                }
            }
            imageBusy = false
            fileResult.fold(
                onSuccess = { file ->
                    val ok = if (asWallpaper) {
                        ScheduleImageExporter.launchSetWallpaper(context, file)
                    } else {
                        ScheduleImageExporter.shareImage(context, file)
                    }
                    if (ok) {
                        haptics.confirm()
                        if (asWallpaper) {
                            imageMessage = "已打开系统壁纸设置，可选择设为锁屏壁纸" to false
                        }
                    } else {
                        haptics.reject()
                        imageMessage = (if (asWallpaper) "未能拉起系统壁纸设置，请先保存相册后手动设置" else "未能拉起系统分享面板") to true
                    }
                },
                onFailure = { err ->
                    haptics.reject()
                    imageMessage = "生成图片失败：${err.message ?: "未知错误"}" to true
                },
            )
        }
    }

    val legacyStoragePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            executeSaveImage()
        } else {
            imageMessage = "未授予存储权限，可直接点击「分享图片」保存或发送" to true
        }
    }

    fun onTapSaveImage() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            legacyStoragePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        } else {
            executeSaveImage()
        }
    }

    // ---- 日历同步 & .ics 状态 ----
    var calScope by remember { mutableStateOf(CalendarExportScope.FULL_TERM) }
    var reminderMinutes by remember { mutableIntStateOf(15) }
    var calPermissionGranted by remember { mutableStateOf(SystemCalendarSync.hasCalendarPermissions(context)) }
    var deviceCalendars by remember { mutableStateOf<List<DeviceCalendar>>(emptyList()) }
    var selectedCalendarId by remember { mutableStateOf<Long?>(null) }
    var preferDedicatedStduCal by remember { mutableStateOf(false) }
    var lastSyncRecord by remember(term) { mutableStateOf<SyncedTermRecord?>(SystemCalendarSync.lastSyncRecord(context, term)) }
    var calBusy by remember { mutableStateOf(false) }
    var calMessage by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var pendingSyncAfterPermission by remember { mutableStateOf(false) }
    var pendingClearAfterPermission by remember { mutableStateOf(false) }
    var pendingSafIcsContent by remember { mutableStateOf<String?>(null) }

    val sessions = remember(courses, hiddenCourses, term, termStart, termWeeks, week, periodTimes, calScope) {
        ScheduleCalendarBuilder.buildSessions(
            courses = courses,
            hiddenCourseKeys = hiddenCourses,
            term = term,
            termStart = termStart,
            termWeeks = termWeeks,
            currentWeek = week,
            periodTimes = periodTimes,
            scope = calScope,
        )
    }

    suspend fun reloadDeviceCalendars() {
        val list = withContext(Dispatchers.IO) { SystemCalendarSync.listWritableCalendars(context) }
        deviceCalendars = list
        val currentValid = selectedCalendarId?.takeIf { id -> list.any { it.id == id } }
        val prevSynced = lastSyncRecord?.calendarId?.takeIf { id -> list.any { it.id == id } }
        selectedCalendarId = currentValid ?: prevSynced ?: list.firstOrNull()?.id
    }

    LaunchedEffect(activeTab, calPermissionGranted) {
        if (activeTab == ScheduleExportTab.CALENDAR && calPermissionGranted) {
            reloadDeviceCalendars()
        }
    }

    fun executeSystemCalendarSync() {
        if (calBusy) return
        if (sessions.isEmpty()) {
            calMessage = "当前范围暂无课程可同步" to true
            return
        }
        calBusy = true
        calMessage = null
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                val calendars = SystemCalendarSync.listWritableCalendars(context)
                val targetPair: Pair<Long, String> = if (preferDedicatedStduCal || calendars.isEmpty()) {
                    val createdId = SystemCalendarSync.ensureStduLocalCalendar(context, accentArgb)
                    if (createdId != null) {
                        createdId to SystemCalendarSync.STDU_CALENDAR_DISPLAY_NAME
                    } else {
                        val fallback = calendars.firstOrNull()
                            ?: return@withContext Result.failure(IllegalStateException("未找到可写入的系统日历，请改用下方 .ics 导出"))
                        fallback.id to fallback.displayName
                    }
                } else {
                    val picked = calendars.firstOrNull { it.id == selectedCalendarId } ?: calendars.first()
                    picked.id to picked.displayName
                }

                SystemCalendarSync.syncToSystemCalendar(
                    context = context,
                    calendarId = targetPair.first,
                    calendarName = targetPair.second,
                    term = term,
                    sessions = sessions,
                    reminderMinutes = reminderMinutes,
                )
            }
            calBusy = false
            reloadDeviceCalendars()
            lastSyncRecord = SystemCalendarSync.lastSyncRecord(context, term)
            result.fold(
                onSuccess = { res ->
                    haptics.confirm()
                    preferDedicatedStduCal = false
                    selectedCalendarId = lastSyncRecord?.calendarId ?: selectedCalendarId
                    val replaceHint = if (res.removedOldCount > 0) "（已替换旧日程 ${res.removedOldCount} 条）" else ""
                    calMessage = "已同步 ${res.insertedCount} 节课程至「${res.calendarName}」$replaceHint" to false
                    Toast.makeText(context, "已写入系统日历（${res.insertedCount} 节）", Toast.LENGTH_SHORT).show()
                },
                onFailure = { err ->
                    haptics.reject()
                    calMessage = "写入失败：${err.message ?: "请改用下方 .ics 文件导入"}" to true
                },
            )
        }
    }

    fun executeClearSyncedCalendar() {
        if (calBusy) return
        calBusy = true
        calMessage = null
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                SystemCalendarSync.clearSyncedEvents(context, term)
            }
            calBusy = false
            lastSyncRecord = SystemCalendarSync.lastSyncRecord(context, term)
            result.fold(
                onSuccess = { count ->
                    haptics.confirm()
                    calMessage = (if (count > 0) "已清除本学期 $count 条已同步日程" else "未发现本学期已同步的日程") to false
                },
                onFailure = { err ->
                    haptics.reject()
                    calMessage = "清除失败：${err.message ?: "未知错误"}" to true
                },
            )
        }
    }

    val calendarPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        val ok = grants[Manifest.permission.READ_CALENDAR] == true &&
            grants[Manifest.permission.WRITE_CALENDAR] == true
        calPermissionGranted = ok
        val doSync = pendingSyncAfterPermission
        val doClear = pendingClearAfterPermission
        pendingSyncAfterPermission = false
        pendingClearAfterPermission = false
        if (ok) {
            when {
                doSync -> executeSystemCalendarSync()
                doClear -> executeClearSyncedCalendar()
            }
        } else {
            calMessage = "未授予日历权限，可使用下方「导出 .ics」免权限导入任意日历" to true
        }
    }

    fun requestOrRunCalendarSync() {
        if (SystemCalendarSync.hasCalendarPermissions(context)) {
            calPermissionGranted = true
            executeSystemCalendarSync()
        } else {
            pendingSyncAfterPermission = true
            pendingClearAfterPermission = false
            calendarPermLauncher.launch(arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR))
        }
    }

    fun requestOrRunCalendarClear() {
        if (SystemCalendarSync.hasCalendarPermissions(context)) {
            calPermissionGranted = true
            executeClearSyncedCalendar()
        } else {
            pendingClearAfterPermission = true
            pendingSyncAfterPermission = false
            calendarPermLauncher.launch(arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR))
        }
    }

    val safCreateIcsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/calendar"),
    ) { uri ->
        val content = pendingSafIcsContent
        pendingSafIcsContent = null
        if (uri == null || content == null) return@rememberLauncherForActivityResult
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(content.toByteArray(Charsets.UTF_8))
                        out.flush()
                    } ?: error("无法写入所选位置")
                }
            }
            res.fold(
                onSuccess = {
                    haptics.confirm()
                    calMessage = "已导出 .ics 日历文件到所选位置" to false
                },
                onFailure = { err ->
                    haptics.reject()
                    calMessage = "保存失败：${err.message ?: "未知错误"}" to true
                },
            )
        }
    }

    fun executeIcsAction(mode: String) {
        if (calBusy) return
        if (sessions.isEmpty()) {
            calMessage = "当前范围暂无课程可导出" to true
            return
        }
        calBusy = true
        calMessage = null
        scope.launch {
            val fileName = ScheduleCalendarBuilder.buildExportFileName(term, calScope, week)
            val icsText = withContext(Dispatchers.Default) {
                ScheduleCalendarBuilder.buildIcs(
                    sessions = sessions,
                    termLabel = term.label,
                    reminderMinutes = reminderMinutes,
                )
            }
            when (mode) {
                "save" -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        val res = withContext(Dispatchers.IO) {
                            SystemCalendarSync.saveIcsToDownloads(context, icsText, fileName)
                        }
                        calBusy = false
                        res.fold(
                            onSuccess = { path ->
                                haptics.confirm()
                                calMessage = "已保存 .ics 文件：$path" to false
                                Toast.makeText(context, "已保存到下载目录", Toast.LENGTH_SHORT).show()
                            },
                            onFailure = { err ->
                                haptics.reject()
                                calMessage = "保存失败：${err.message ?: "未知错误"}" to true
                            },
                        )
                    } else {
                        calBusy = false
                        pendingSafIcsContent = icsText
                        safCreateIcsLauncher.launch(fileName)
                    }
                }
                else -> {
                    val fileRes = withContext(Dispatchers.IO) {
                        runCatching { SystemCalendarSync.writeIcsToCache(context, icsText, fileName) }
                    }
                    calBusy = false
                    fileRes.fold(
                        onSuccess = { file ->
                            val ok = if (mode == "open") {
                                SystemCalendarSync.openIcsInCalendar(context, file)
                            } else {
                                SystemCalendarSync.shareIcs(context, file)
                            }
                            if (ok) {
                                haptics.confirm()
                                if (mode == "open") {
                                    calMessage = "已生成 .ics（${sessions.size} 节），请在系统日历中确认导入" to false
                                }
                            } else {
                                haptics.reject()
                                calMessage = "未找到可处理 .ics 的应用，请先保存或分享文件" to true
                            }
                        },
                        onFailure = { err ->
                            haptics.reject()
                            calMessage = "生成 .ics 失败：${err.message ?: "未知错误"}" to true
                        },
                    )
                }
            }
        }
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
                .padding(horizontal = 16.dp)
                .padding(bottom = 28.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 顶部标题与分段切换
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "导出与日历同步",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = InkDark,
                    )
                    Text(
                        "${term.label} · 第 $week 周",
                        fontSize = 12.sp,
                        color = InkGray,
                    )
                }
            }

            ExportSegmentedTabs(
                activeTab = activeTab,
                onSelect = {
                    haptics.tick()
                    activeTab = it
                },
            )

            if (activeTab == ScheduleExportTab.IMAGE) {
                // ---- Tab 1: 高清长图 & 锁屏壁纸 ----
                ImagePreviewCard(
                    bitmap = previewBitmap,
                    metrics = previewMetrics,
                    options = imageOptions,
                )

                OptionCard {
                    OptionLabel("导出范围")
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        ExportChip(
                            label = "本周 (第 $week 周)",
                            selected = imageOptions.scope == ScheduleImageScope.CURRENT_WEEK,
                            onClick = {
                                haptics.tick()
                                imageOptions = imageOptions.copy(scope = ScheduleImageScope.CURRENT_WEEK)
                            },
                        )
                        ExportChip(
                            label = "整学期总课表",
                            selected = imageOptions.scope == ScheduleImageScope.FULL_TERM,
                            onClick = {
                                haptics.tick()
                                imageOptions = imageOptions.copy(scope = ScheduleImageScope.FULL_TERM)
                            },
                        )
                    }

                    Spacer(Modifier.height(10.dp))
                    OptionLabel("版式与配色")
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        ScheduleImageLayoutMode.entries.forEach { mode ->
                            ExportChip(
                                label = mode.label,
                                selected = imageOptions.layoutMode == mode,
                                onClick = {
                                    haptics.tick()
                                    imageOptions = imageOptions.copy(layoutMode = mode)
                                },
                            )
                        }
                        ScheduleImageTheme.entries.forEach { theme ->
                            ExportChip(
                                label = theme.label,
                                selected = imageOptions.theme == theme,
                                onClick = {
                                    haptics.tick()
                                    imageOptions = imageOptions.copy(theme = theme)
                                },
                            )
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    OptionLabel("显示细节")
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        ExportChip(
                            label = if (imageOptions.showWeekend) "显示周末：开" else "显示周末：关",
                            selected = imageOptions.showWeekend,
                            onClick = {
                                haptics.tick()
                                imageOptions = imageOptions.copy(showWeekend = !imageOptions.showWeekend)
                            },
                        )
                        ExportChip(
                            label = if (imageOptions.showTeacher) "显示教师：开" else "显示教师：关",
                            selected = imageOptions.showTeacher,
                            onClick = {
                                haptics.tick()
                                imageOptions = imageOptions.copy(showTeacher = !imageOptions.showTeacher)
                            },
                        )
                    }
                }

                Button(
                    onClick = ::onTapSaveImage,
                    enabled = !imageBusy,
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = BrandGreen,
                        contentColor = BrandOnColor,
                    ),
                ) {
                    if (imageBusy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = BrandOnColor,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("正在渲染高清图…", fontWeight = FontWeight.SemiBold)
                    } else {
                        Icon(Icons.Outlined.Download, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("保存高清图到相册", fontWeight = FontWeight.SemiBold)
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SecondaryActionButton(
                        icon = Icons.Outlined.Share,
                        label = "分享图片",
                        enabled = !imageBusy,
                        modifier = Modifier.weight(1f),
                        onClick = { executeExportImageAction(asWallpaper = false) },
                    )
                    SecondaryActionButton(
                        icon = Icons.Outlined.Wallpaper,
                        label = "设为壁纸",
                        enabled = !imageBusy,
                        modifier = Modifier.weight(1f),
                        onClick = { executeExportImageAction(asWallpaper = true) },
                    )
                }

                imageMessage?.let { (msg, isError) ->
                    StatusBanner(msg, isError)
                }
            } else {
                // ---- Tab 2: 系统日历同步与 .ics ----
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(BrandGreenSoft)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(Icons.Outlined.Watch, null, tint = BrandAccentText, modifier = Modifier.size(20.dp))
                    Text(
                        "写入系统日历后，小米/华为/OPPO/vivo/三星/Apple 等手环手表开启日历同步，即可抬腕看下节课与教室。",
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        color = BrandAccentText,
                    )
                }

                OptionCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OptionLabel("同步范围")
                        Spacer(Modifier.weight(1f))
                        Text(
                            "共 ${sessions.size} 节日程",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = BrandAccentText,
                        )
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        CalendarExportScope.entries.forEach { sc ->
                            val label = when (sc) {
                                CalendarExportScope.FULL_TERM -> "整学期 (1-${termWeeks}周)"
                                CalendarExportScope.FROM_CURRENT_WEEK -> "第${week}周起"
                                CalendarExportScope.CURRENT_WEEK -> "仅第${week}周"
                            }
                            ExportChip(
                                label = label,
                                selected = calScope == sc,
                                onClick = {
                                    haptics.tick()
                                    calScope = sc
                                },
                            )
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    OptionLabel("课前提醒")
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        REMINDER_OPTIONS.forEach { (mins, label) ->
                            ExportChip(
                                label = label,
                                selected = reminderMinutes == mins,
                                onClick = {
                                    haptics.tick()
                                    reminderMinutes = mins
                                },
                            )
                        }
                    }
                }

                // 卡片 A：直写 Android 系统日历
                OptionCard {
                    AdaptivePair(
                        leading = {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(Icons.Outlined.EventAvailable, null, tint = BrandIcon, modifier = Modifier.size(19.dp))
                                Text("写入手机系统日历", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = InkDark)
                            }
                        },
                    ) {
                        Text("穿戴同步推荐", fontSize = 11.sp, color = BrandAccentText, fontWeight = FontWeight.Medium)
                    }

                    lastSyncRecord?.let { rec ->
                        val timeText = Instant.ofEpochMilli(rec.syncedAt)
                            .atZone(ScheduleCalendarBuilder.ZONE_SHANGHAI)
                            .format(SYNC_TIME_FMT)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "上次已同步 ${rec.eventIds.size} 节至「${rec.calendarName}」· $timeText（重新写入自动覆盖，不重复）",
                            fontSize = 11.5.sp,
                            lineHeight = 16.sp,
                            color = InkGray,
                        )
                    }

                    if (calPermissionGranted) {
                        Spacer(Modifier.height(10.dp))
                        OptionLabel("目标日历账户")
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            deviceCalendars.forEach { cal ->
                                val tag = when {
                                    cal.isStduManaged -> "${cal.displayName} (独立)"
                                    cal.isPrimary -> "${cal.displayName} (主日历)"
                                    else -> cal.displayName
                                }
                                ExportChip(
                                    label = tag,
                                    selected = !preferDedicatedStduCal && selectedCalendarId == cal.id,
                                    onClick = {
                                        haptics.tick()
                                        preferDedicatedStduCal = false
                                        selectedCalendarId = cal.id
                                    },
                                )
                            }
                            if (deviceCalendars.none { it.isStduManaged }) {
                                ExportChip(
                                    label = "+ 独立「铁大通课表」日历",
                                    selected = preferDedicatedStduCal,
                                    onClick = {
                                        haptics.tick()
                                        preferDedicatedStduCal = true
                                    },
                                )
                            }
                        }
                    } else {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "点击下方按钮时按需申请系统日历读写权限，只管理铁大通写入的课程日程，不影响你的个人日程。",
                            fontSize = 11.5.sp,
                            lineHeight = 16.sp,
                            color = InkGray,
                        )
                    }

                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = ::requestOrRunCalendarSync,
                        enabled = !calBusy && sessions.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth().height(46.dp),
                        shape = RoundedCornerShape(13.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = BrandGreen,
                            contentColor = BrandOnColor,
                        ),
                    ) {
                        if (calBusy) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = BrandOnColor,
                            )
                            Spacer(Modifier.width(8.dp))
                            Text("正在写入系统日历…", fontWeight = FontWeight.SemiBold)
                        } else {
                            Icon(Icons.Outlined.Sync, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                if (lastSyncRecord != null) "重新写入系统日历 (${sessions.size} 节)" else "一键写入系统日历 (${sessions.size} 节)",
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }

                    if (lastSyncRecord != null || calPermissionGranted) {
                        Spacer(Modifier.height(6.dp))
                        TextButton(
                            onClick = ::requestOrRunCalendarClear,
                            enabled = !calBusy,
                            modifier = Modifier.align(Alignment.End),
                        ) {
                            Icon(Icons.Outlined.DeleteOutline, null, Modifier.size(16.dp), tint = ErrorFg)
                            Spacer(Modifier.width(4.dp))
                            Text("清除本学期已同步日程", fontSize = 12.5.sp, color = ErrorFg)
                        }
                    }
                }

                // 卡片 B：导出标准 .ics 日历文件（免权限）
                OptionCard {
                    AdaptivePair(
                        leading = {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(Icons.Outlined.CalendarMonth, null, tint = BrandIcon, modifier = Modifier.size(19.dp))
                                Text("导出标准 .ics 文件", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = InkDark)
                            }
                        },
                    ) {
                        Text("免权限 · 跨设备", fontSize = 11.sp, color = InkGray)
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "无需日历权限，可由系统/第三方日历直接导入，或分享给家长、iPhone / Mac / 电脑日历。",
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp,
                        color = InkGray,
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SecondaryActionButton(
                            icon = Icons.AutoMirrored.Outlined.OpenInNew,
                            label = "日历打开",
                            enabled = !calBusy && sessions.isNotEmpty(),
                            modifier = Modifier.weight(1f),
                            onClick = { executeIcsAction("open") },
                        )
                        SecondaryActionButton(
                            icon = Icons.Outlined.Share,
                            label = "分享 .ics",
                            enabled = !calBusy && sessions.isNotEmpty(),
                            modifier = Modifier.weight(1f),
                            onClick = { executeIcsAction("share") },
                        )
                        SecondaryActionButton(
                            icon = Icons.Outlined.Download,
                            label = "保存文件",
                            enabled = !calBusy && sessions.isNotEmpty(),
                            modifier = Modifier.weight(1f),
                            onClick = { executeIcsAction("save") },
                        )
                    }
                }

                calMessage?.let { (msg, isError) ->
                    StatusBanner(msg, isError)
                }
            }
        }
    }
}

@Composable
private fun ExportSegmentedTabs(
    activeTab: ScheduleExportTab,
    onSelect: (ScheduleExportTab) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(PillTrackBg)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        ScheduleExportTab.entries.forEach { tab ->
            val selected = tab == activeTab
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (selected) CardWhite else Color.Transparent)
                    .liquidPress(pressedScale = 0.97f, haptic = HapticType.TICK) { onSelect(tab) }
                    .padding(vertical = 9.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    tab.label,
                    fontSize = 13.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (selected) BrandAccentText else InkMid,
                )
            }
        }
    }
}

@Composable
private fun ImagePreviewCard(
    bitmap: Bitmap?,
    metrics: ScheduleImageMetrics?,
    options: ScheduleImageOptions,
) {
    val frameBg = if (options.theme == ScheduleImageTheme.DARK) Color(0xFF101116) else Color(0xFFF0F2F6)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(276.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(frameBg)
            .border(1.dp, Hairline, RoundedCornerShape(18.dp))
            .padding(10.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            val imageBitmap = remember(bitmap) { bitmap.asImageBitmap() }
            val aspect = bitmap.width.toFloat() / bitmap.height.coerceAtLeast(1).toFloat()
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .aspectRatio(aspect.coerceIn(0.38f, 1.2f))
                    .clip(RoundedCornerShape(12.dp))
                    .border(1.dp, Hairline, RoundedCornerShape(12.dp)),
            ) {
                Image(
                    bitmap = imageBitmap,
                    contentDescription = "课表长图预览",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
                if (options.layoutMode == ScheduleImageLayoutMode.WALLPAPER) {
                    // 仅在预览层提示锁屏时钟留白区，实际导出图片纯净无遮挡
                    Column(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .padding(top = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        val hintColor = if (options.theme == ScheduleImageTheme.DARK) {
                            Color.White.copy(alpha = 0.55f)
                        } else {
                            Color(0xFF1D1D1F).copy(alpha = 0.42f)
                        }
                        Text("08:00", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = hintColor)
                        Text("锁屏时钟留白", fontSize = 8.sp, color = hintColor)
                    }
                }
            }
        } else {
            CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp, color = BrandGreen)
        }

        metrics?.let { m ->
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.Black.copy(alpha = 0.56f))
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            ) {
                Text(
                    "${m.width}×${m.height} PNG",
                    fontSize = 10.sp,
                    color = Color.White,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}

@Composable
private fun OptionCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(CardWhite)
            .border(1.dp, Hairline, RoundedCornerShape(16.dp))
            .padding(14.dp),
        content = content,
    )
}

@Composable
private fun OptionLabel(text: String) {
    Text(
        text,
        fontSize = 12.5.sp,
        fontWeight = FontWeight.SemiBold,
        color = InkMid,
        modifier = Modifier.padding(bottom = 6.dp),
    )
}

@Composable
private fun ExportChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) BrandGreenSoft else ExportChipBg)
            .then(
                if (selected) Modifier.border(1.dp, BrandAccentText.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                else Modifier
            )
            .liquidPress(pressedScale = 0.96f, haptic = HapticType.TICK, onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 6.dp),
    ) {
        Text(
            label,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) BrandAccentText else ExportChipText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SecondaryActionButton(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(42.dp),
        shape = RoundedCornerShape(12.dp),
        contentPadding = PaddingValues(horizontal = 8.dp),
        border = ButtonDefaults.outlinedButtonBorder(enabled = enabled),
    ) {
        Icon(icon, null, Modifier.size(16.dp), tint = if (enabled) BrandIcon else InkGray)
        Spacer(Modifier.width(5.dp))
        Text(
            label,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            color = if (enabled) InkDark else InkGray,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun StatusBanner(message: String, isError: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (isError) ErrorBg else SuccessBg)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            if (isError) Icons.Outlined.ErrorOutline else Icons.Outlined.CheckCircleOutline,
            null,
            tint = if (isError) ErrorFg else SuccessFg,
            modifier = Modifier.size(17.dp),
        )
        Text(
            message,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            color = if (isError) ErrorFg else SuccessFg,
        )
    }
}
