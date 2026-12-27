package top.kiespro.stdu.ui.schedule

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import top.kiespro.stdu.data.model.CourseBlock
import top.kiespro.stdu.data.model.PeriodTime
import top.kiespro.stdu.data.model.STDU_CAMPUSES
import top.kiespro.stdu.data.model.campusById
import top.kiespro.stdu.data.weather.*
import top.kiespro.stdu.ui.adaptive.AdaptivePair
import top.kiespro.stdu.ui.glass.HapticType
import top.kiespro.stdu.ui.glass.liquidPress
import top.kiespro.stdu.ui.theme.*
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private val WeatherEmojiFont by lazy {
    FontFamily(android.graphics.Typeface.create("sans-serif-emoji", android.graphics.Typeface.NORMAL))
}

private val RainBlue get() = if (IsDark) Color(0xFF64B5F6) else Color(0xFF1D6CE0)
private val RainBannerBg get() = if (IsDark) Color(0xFF162B45) else Color(0xFFEAF3FF)
private val AlertAmber get() = if (IsDark) Color(0xFFFFB74D) else Color(0xFFD97706)
private val AlertAmberBg get() = if (IsDark) Color(0xFF3A2A12) else Color(0xFFFFF5E6)
private val PillTrackBg get() = if (IsDark) Color(0xFF23232A) else Color(0xFFEFF0F3)

private val TIME_ONLY_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
private val DATE_TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm")
private val WEEKDAY_CN = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WeatherDetailSheet(
    effectiveCampusId: String,
    initialSnapshot: CampusWeatherSnapshot?,
    todayCourses: List<CourseBlock>,
    periodTimes: List<PeriodTime>,
    nowMillis: Long,
    today: LocalDate,
    onSnapshotUpdated: (CampusWeatherSnapshot) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var previewCampusId by remember(effectiveCampusId) { mutableStateOf(effectiveCampusId) }
    var snapshot by remember { mutableStateOf(initialSnapshot) }
    var loading by remember { mutableStateOf(false) }
    var offlineFallback by remember { mutableStateOf(false) }

    LaunchedEffect(previewCampusId) {
        val local = CampusWeatherRepository.cached(context, previewCampusId)
            ?: if (previewCampusId == effectiveCampusId) initialSnapshot else null
        snapshot = local
        offlineFallback = false
        val fresh = local != null && CampusWeatherRepository.isFresh(context, previewCampusId, System.currentTimeMillis())
        if (!fresh) {
            loading = true
            val targetId = previewCampusId
            val outcome = CampusWeatherRepository.fetchWithStatus(context, targetId, force = false)
            if (previewCampusId == targetId) {
                if (outcome.snapshot != null) snapshot = outcome.snapshot
                offlineFallback = outcome.offlineFallback
                if (outcome.snapshot != null && !outcome.offlineFallback && targetId == effectiveCampusId) {
                    onSnapshotUpdated(outcome.snapshot)
                }
                loading = false
            }
        }
    }

    fun triggerManualRefresh() {
        if (loading) return
        val targetId = previewCampusId
        scope.launch {
            loading = true
            val outcome = CampusWeatherRepository.fetchWithStatus(context, targetId, force = true)
            if (previewCampusId == targetId) {
                if (outcome.snapshot != null) snapshot = outcome.snapshot
                offlineFallback = outcome.offlineFallback
                if (outcome.snapshot != null && !outcome.offlineFallback && targetId == effectiveCampusId) {
                    onSnapshotUpdated(outcome.snapshot)
                }
                loading = false
            }
        }
    }

    val advice = remember(snapshot, todayCourses, periodTimes, nowMillis, today) {
        snapshot?.let { snap ->
            WeatherAdviceEngine.analyze(
                snapshot = snap,
                todayCourses = todayCourses,
                periodTimes = periodTimes,
                nowMillis = nowMillis,
                today = today,
            )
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
            // 1. 顶栏与跨校区快速对比
            WeatherTopBar(
                selectedCampusId = previewCampusId,
                effectiveCampusId = effectiveCampusId,
                snapshot = snapshot,
                offlineFallback = offlineFallback,
                loading = loading,
                nowMillis = nowMillis,
                today = today,
                onSelectCampus = { previewCampusId = it },
                onRefresh = ::triggerManualRefresh,
            )

            val snap = snapshot
            val adv = advice
            if (snap == null || adv == null) {
                WeatherEmptyCard(
                    campusName = campusById(previewCampusId).shortName,
                    loading = loading,
                    onRetry = ::triggerManualRefresh,
                )
            } else {
                val todayDaily = snap.daily.firstOrNull { it.dateIso == today.toString() }
                    ?: snap.daily.firstOrNull()

                // 2. 实时主视觉卡片
                WeatherHeroCard(
                    snapshot = snap,
                    advice = adv,
                    todayDaily = todayDaily,
                )

                // 3. 课表联动出行与穿衣建议卡
                WeatherAdviceCard(advice = adv)

                // 4. 核心指标 2×2 宫格
                WeatherMetricsGrid(
                    snapshot = snap,
                    advice = adv,
                    todayDaily = todayDaily,
                )

                // 5. 未来 24 小时逐时预报（含课表联动标记）
                if (snap.hourly.isNotEmpty()) {
                    WeatherHourlyCard(
                        hourly = snap.hourly,
                        markers = adv.hourlyMarkers,
                        nowMillis = nowMillis,
                    )
                }

                // 6. 未来 4 天预报列表
                if (snap.daily.isNotEmpty()) {
                    WeatherDailyCard(
                        daily = snap.daily.take(4),
                        today = today,
                    )
                }
            }

            Text(
                text = "气象原始数据来自 Open-Meteo，AQI / 风力 / 紫外线按中国国标实时计算（仅按校区坐标查询，不获取定位）",
                fontSize = 11.sp,
                color = InkGray,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp, bottom = 4.dp),
            )
        }
    }
}

@Composable
private fun WeatherTopBar(
    selectedCampusId: String,
    effectiveCampusId: String,
    snapshot: CampusWeatherSnapshot?,
    offlineFallback: Boolean,
    loading: Boolean,
    nowMillis: Long,
    today: LocalDate,
    onSelectCampus: (String) -> Unit,
    onRefresh: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(PillTrackBg)
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                STDU_CAMPUSES.forEach { campus ->
                    val selected = campus.id == selectedCampusId
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(if (selected) BrandGreenSoft else Color.Transparent)
                            .liquidPress(pressedScale = 0.96f, haptic = HapticType.TICK) {
                                onSelectCampus(campus.id)
                            }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = campus.shortName,
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (selected) BrandAccentText else InkMid,
                            maxLines = 1,
                        )
                    }
                }
            }

            Spacer(Modifier.weight(1f))

            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(PillTrackBg)
                    .liquidPress(enabled = !loading, pressedScale = 0.92f, haptic = HapticType.TICK) {
                        onRefresh()
                    },
                contentAlignment = Alignment.Center,
            ) {
                if (loading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(15.dp),
                        strokeWidth = 2.dp,
                        color = BrandAccentText,
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "刷新天气",
                        tint = InkMid,
                        modifier = Modifier.size(17.dp),
                    )
                }
            }
        }

        val timeText = formatUpdateStatus(snapshot, offlineFallback, nowMillis, today)
        if (selectedCampusId != effectiveCampusId || timeText.isNotEmpty()) {
            AdaptivePair(
                leading = {
                    if (selectedCampusId != effectiveCampusId) {
                        Text(
                            text = "跨校区对比预览（不更改全局校区设置）",
                            style = MaterialTheme.typography.labelSmall,
                            color = BrandAccentText,
                        )
                    }
                },
            ) {
                if (timeText.isNotEmpty()) {
                    Text(
                        text = timeText,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (offlineFallback) AlertAmber else InkGray,
                    )
                }
            }
        }
    }
}

@Composable
private fun WeatherHeroCard(
    snapshot: CampusWeatherSnapshot,
    advice: WeatherAdvice,
    todayDaily: DailyWeather?,
) {
    val cur = snapshot.current
    WeatherSectionCard {
        AdaptivePair(
            leading = {
                FlowRow(
                    itemVerticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "${cur.temp}°",
                        fontSize = 44.sp,
                        fontWeight = FontWeight.Bold,
                        color = InkDark,
                        lineHeight = 48.sp,
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = advice.presentation.emoji,
                            fontSize = 24.sp,
                            fontFamily = WeatherEmojiFont,
                        )
                        Text(
                            text = advice.presentation.label,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = InkDark,
                        )
                    }
                }
            },
        ) {
            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                if (todayDaily != null) {
                    Text(
                        text = "${todayDaily.tempMin}° / ${todayDaily.tempMax}°",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = InkDark,
                    )
                }
                Text(
                    text = "体感 ${cur.apparentTemp}°",
                    fontSize = 12.sp,
                    color = InkMid,
                )
                Text(
                    text = "湿度 ${cur.humidity}%",
                    fontSize = 12.sp,
                    color = InkMid,
                )
            }
        }
    }
}

@Composable
private fun WeatherAdviceCard(advice: WeatherAdvice) {
    WeatherSectionCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = "课表出行与穿衣建议",
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = InkDark,
            )

            // 带伞 / 下课降雨条
            val rainHighlightText = when {
                advice.isCurrentlyRaining && advice.commuteRain != null ->
                    "${if (advice.isCurrentlySnowing) "当前正在降雪" else "当前正在降雨"}；${advice.commuteRain.detailText}"
                advice.isCurrentlyRaining ->
                    if (advice.isCurrentlySnowing) "当前正在降雪，出门注意保暖防滑" else "当前正在降雨，出门记得带伞"
                advice.commuteRain != null -> advice.commuteRain.detailText
                advice.soonRainMinutes != null -> "约 ${advice.soonRainMinutes} 分钟后有雨，出门记得带伞"
                else -> null
            }

            if (rainHighlightText != null) {
                AdviceHighlightRow(
                    icon = Icons.Outlined.Umbrella,
                    text = rainHighlightText,
                    bgColor = RainBannerBg,
                    accentColor = RainBlue,
                )
            } else {
                AdvicePlainRow(
                    icon = Icons.Outlined.WbSunny,
                    text = if (advice.hasTodayClasses) "今日上下课时段暂无明显降雨" else "今日无课，出行前可留意实时天气变化",
                    iconTint = BrandIcon,
                )
            }

            // 晚课 / 返程降温条
            advice.eveningCooling?.let { cooling ->
                AdviceHighlightRow(
                    icon = Icons.Outlined.NightsStay,
                    text = cooling.detailText,
                    bgColor = BrandGreenSoft,
                    accentColor = BrandAccentText,
                )
            }

            // 穿衣建议
            AdvicePlainRow(
                icon = Icons.Outlined.Checkroom,
                text = advice.clothingAdvice,
                iconTint = BrandIcon,
            )

            // 浮尘 / 强风提示
            val dustAndWind = listOfNotNull(advice.dustAdvice, advice.wind.alertText)
                .joinToString("；")
            if (dustAndWind.isNotEmpty()) {
                AdviceHighlightRow(
                    icon = Icons.Outlined.Air,
                    text = dustAndWind,
                    bgColor = AlertAmberBg,
                    accentColor = AlertAmber,
                )
            }
        }
    }
}

@Composable
private fun AdviceHighlightRow(
    icon: ImageVector,
    text: String,
    bgColor: Color,
    accentColor: Color,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(bgColor)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = accentColor,
            modifier = Modifier.size(17.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = text,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = accentColor,
            lineHeight = 18.sp,
        )
    }
}

@Composable
private fun AdvicePlainRow(
    icon: ImageVector,
    text: String,
    iconTint: Color,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(17.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = text,
            fontSize = 13.sp,
            color = InkDark,
            lineHeight = 18.sp,
        )
    }
}

@Composable
private fun WeatherMetricsGrid(
    snapshot: CampusWeatherSnapshot,
    advice: WeatherAdvice,
    todayDaily: DailyWeather?,
) {
    val air = snapshot.airQuality
    val wind = advice.wind
    val cur = snapshot.current

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // 空气质量（国标实时）
            MetricCard(
                title = "空气质量（国标）",
                modifier = Modifier.weight(1f),
            ) {
                if (air != null && advice.aqiGrade != null) {
                    val (pillBg, pillText) = aqiColors(advice.aqiGrade)
                    FlowRow(
                        itemVerticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "${air.displayAqi}",
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            color = InkDark,
                        )
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(pillBg)
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = advice.aqiGrade.label,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = pillText,
                                maxLines = 1,
                            )
                        }
                    }
                    Text(
                        text = "PM2.5 ${formatOneDecimal(air.pm25)} · PM10 ${formatOneDecimal(air.pm10)}",
                        fontSize = 11.sp,
                        color = InkMid,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    Text(
                        text = "暂不可用",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = InkGray,
                    )
                    Text(
                        text = "空气质量暂缺",
                        fontSize = 11.sp,
                        color = InkGray,
                        maxLines = 1,
                    )
                }
            }

            // 风力与阵风（GB/T 28591-2012）
            MetricCard(
                title = "风力与阵风",
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    text = "${wind.sustained.levelText} ${wind.sustained.desc}",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (wind.isStrongWindWarning) AlertAmber else InkDark,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "风速 ${formatOneDecimal(wind.speedMs)} · 阵风 ${formatOneDecimal(wind.gustsMs)} m/s",
                    fontSize = 11.sp,
                    color = InkMid,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // 紫外线 / 湿度
            MetricCard(
                title = "紫外线 / 湿度",
                modifier = Modifier.weight(1f),
            ) {
                if (todayDaily != null) {
                    Text(
                        text = "UV ${formatOneDecimal(todayDaily.uvIndexMax)} ${advice.uvLevelText.orEmpty()}",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = InkDark,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "湿度 ${cur.humidity}% · ${advice.uvTip.orEmpty()}",
                        fontSize = 11.sp,
                        color = InkMid,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    Text(
                        text = "湿度 ${cur.humidity}%",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = InkDark,
                    )
                    Text(
                        text = "紫外线数据暂缺",
                        fontSize = 11.sp,
                        color = InkGray,
                    )
                }
            }

            // 浮尘 / 温差
            MetricCard(
                title = "浮尘 / 温差",
                modifier = Modifier.weight(1f),
            ) {
                val mainText = when {
                    advice.isDusty -> "扬沙 / 浮尘"
                    advice.tempSpread != null -> "温差 ${advice.tempSpread}°C"
                    else -> "正常"
                }
                val subText = when {
                    advice.isDusty && air != null ->
                        "浮尘 ${air.dust.roundToInt()} µg/m³ · 建议戴口罩"
                    advice.isDusty ->
                        "注意防尘 · 建议戴口罩"
                    air != null ->
                        "浮尘 ${air.dust.roundToInt()} µg/m³ · 正常"
                    advice.tempSpread != null && advice.tempSpread >= 10 ->
                        "昼夜温差较大，注意叠穿"
                    else ->
                        "今日温差平稳"
                }
                Text(
                    text = mainText,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (advice.isDusty) AlertAmber else InkDark,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subText,
                    fontSize = 11.sp,
                    color = if (advice.isDusty) AlertAmber else InkMid,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun MetricCard(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(CardWhite)
            .border(0.5.dp, Hairline, RoundedCornerShape(16.dp))
            .padding(horizontal = 13.dp, vertical = 11.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = title,
            fontSize = 11.sp,
            color = InkGray,
            maxLines = 1,
        )
        content()
    }
}

@Composable
private fun WeatherHourlyCard(
    hourly: List<HourlyWeather>,
    markers: Map<Long, HourlyClassMarker>,
    nowMillis: Long,
) {
    val upcoming = remember(hourly, nowMillis) {
        val cutoff = nowMillis - 59 * 60_000L
        hourly.filter { it.epochMillis >= cutoff }.ifEmpty { hourly }.take(24)
    }
    val hasMarkers = remember(upcoming, markers) {
        upcoming.any { it.epochMillis in markers }
    }

    WeatherSectionCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "未来 24 小时",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = InkDark,
                )
                Spacer(Modifier.weight(1f))
                if (hasMarkers) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(BrandGreen),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "今日课表时段",
                            fontSize = 11.sp,
                            color = InkGray,
                        )
                    }
                }
            }

            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                itemsIndexed(upcoming, key = { _, item -> item.epochMillis }) { index, item ->
                    val marker = markers[item.epochMillis]
                    val isNow = index == 0 && abs(nowMillis - item.epochMillis) < 60 * 60_000L
                    val hourRain = item.precipMm >= 0.1 || item.precipProb >= 45 || isPrecipitationWeatherCode(item.code)
                    val timeLabel = if (isNow) "现在" else item.timeIso.substringAfter('T', item.timeIso)
                    val pres = weatherPresentation(item.code)

                    Column(
                        modifier = Modifier
                            .width(54.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                if (isNow) BrandGreenSoft.copy(alpha = 0.65f) else Color.Transparent,
                            )
                            .padding(vertical = 7.dp, horizontal = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = timeLabel,
                            fontSize = 11.sp,
                            fontWeight = if (isNow) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (isNow) BrandAccentText else InkMid,
                            maxLines = 1,
                        )
                        Text(
                            text = pres.emoji,
                            fontSize = 19.sp,
                            fontFamily = WeatherEmojiFont,
                        )
                        Box(
                            modifier = Modifier.height(14.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (item.precipProb >= 20) {
                                Text(
                                    text = "${item.precipProb}%",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = RainBlue,
                                    maxLines = 1,
                                )
                            }
                        }
                        Text(
                            text = "${item.temp}°",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = InkDark,
                            maxLines = 1,
                        )
                        Box(
                            modifier = Modifier.height(18.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            when (marker) {
                                HourlyClassMarker.DISMISSAL, HourlyClassMarker.START -> {
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(50))
                                            .background(if (hourRain) AlertAmberBg else BrandGreenSoft)
                                            .padding(horizontal = 5.dp, vertical = 1.dp),
                                    ) {
                                        Text(
                                            text = marker.label,
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (hourRain) AlertAmber else BrandAccentText,
                                            maxLines = 1,
                                        )
                                    }
                                }
                                HourlyClassMarker.IN_CLASS -> {
                                    Box(
                                        modifier = Modifier
                                            .size(5.dp)
                                            .clip(CircleShape)
                                            .background(if (hourRain) AlertAmber else BrandGreen),
                                    )
                                }
                                null -> Unit
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WeatherDailyCard(
    daily: List<DailyWeather>,
    today: LocalDate,
) {
    val weekMin = remember(daily) { daily.minOf { it.tempMin } }
    val weekMax = remember(daily) { daily.maxOf { it.tempMax } }
    val span = (weekMax - weekMin).coerceAtLeast(1)

    WeatherSectionCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = "未来 ${daily.size} 天",
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = InkDark,
            )

            daily.forEachIndexed { idx, day ->
                val pres = weatherPresentation(day.code)
                val startFrac = ((day.tempMin - weekMin).toFloat() / span).coerceIn(0f, 1f)
                val endFrac = ((day.tempMax - weekMin).toFloat() / span).coerceIn(startFrac, 1f)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = formatDailyLabel(day.dateIso, today, idx),
                        fontSize = 13.sp,
                        fontWeight = if (idx == 0) FontWeight.SemiBold else FontWeight.Normal,
                        color = InkDark,
                        modifier = Modifier.width(42.dp),
                    )
                    Text(
                        text = pres.emoji,
                        fontSize = 18.sp,
                        fontFamily = WeatherEmojiFont,
                        modifier = Modifier.width(26.dp),
                    )
                    Text(
                        text = if (day.precipProbMax >= 20) "${day.precipProbMax}%" else "",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = RainBlue,
                        textAlign = TextAlign.End,
                        modifier = Modifier.width(34.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "${day.tempMin}°",
                        fontSize = 13.sp,
                        color = InkMid,
                        textAlign = TextAlign.End,
                        modifier = Modifier.width(30.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    TempRangeBar(
                        startFrac = startFrac,
                        endFrac = endFrac,
                        modifier = Modifier
                            .weight(1f)
                            .height(6.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "${day.tempMax}°",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = InkDark,
                        modifier = Modifier.width(30.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun TempRangeBar(
    startFrac: Float,
    endFrac: Float,
    modifier: Modifier = Modifier,
) {
    val trackColor = Hairline
    val coolColor = if (IsDark) Color(0xFF60A5FA) else Color(0xFF3B82F6)
    val warmColor = if (IsDark) Color(0xFFFFB74D) else Color(0xFFF59E0B)
    Canvas(modifier = modifier) {
        val radius = CornerRadius(size.height / 2f, size.height / 2f)
        drawRoundRect(
            color = trackColor,
            topLeft = Offset.Zero,
            size = size,
            cornerRadius = radius,
        )
        val left = size.width * startFrac
        val minWidth = size.height.coerceAtMost(size.width)
        val barWidth = (size.width * (endFrac - startFrac)).coerceAtLeast(minWidth)
        val clampedLeft = left.coerceAtMost((size.width - barWidth).coerceAtLeast(0f))
        drawRoundRect(
            brush = Brush.horizontalGradient(
                colors = listOf(coolColor, warmColor),
                startX = 0f,
                endX = size.width,
            ),
            topLeft = Offset(clampedLeft, 0f),
            size = Size(barWidth, size.height),
            cornerRadius = radius,
        )
    }
}

@Composable
private fun WeatherEmptyCard(
    campusName: String,
    loading: Boolean,
    onRetry: () -> Unit,
) {
    WeatherSectionCard {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (loading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(24.dp),
                    strokeWidth = 2.5.dp,
                    color = BrandAccentText,
                )
                Text(
                    text = "正在获取${campusName}天气...",
                    fontSize = 13.sp,
                    color = InkMid,
                )
            } else {
                Icon(
                    imageVector = Icons.Outlined.CloudOff,
                    contentDescription = null,
                    tint = InkGray,
                    modifier = Modifier.size(28.dp),
                )
                Text(
                    text = "暂时无法获取${campusName}天气",
                    fontSize = 13.sp,
                    color = InkMid,
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(BrandGreenSoft)
                        .liquidPress(pressedScale = 0.95f, haptic = HapticType.TICK) { onRetry() }
                        .padding(horizontal = 16.dp, vertical = 7.dp),
                ) {
                    Text(
                        text = "重试",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = BrandAccentText,
                    )
                }
            }
        }
    }
}

@Composable
private fun WeatherSectionCard(content: @Composable BoxScope.() -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(CardWhite)
            .border(0.5.dp, Hairline, RoundedCornerShape(18.dp))
            .padding(horizontal = 14.dp, vertical = 13.dp),
        content = content,
    )
}

private fun aqiColors(grade: AqiGrade): Pair<Color, Color> = when (grade) {
    AqiGrade.GOOD -> if (IsDark) Color(0xFF173A26) to Color(0xFF69DB7C) else Color(0xFFE6F6EC) to Color(0xFF1E8E3E)
    AqiGrade.MODERATE -> if (IsDark) Color(0xFF183148) to Color(0xFF74C0FC) else Color(0xFFE6F2FF) to Color(0xFF1D6CE0)
    AqiGrade.LIGHT_POLLUTION -> if (IsDark) Color(0xFF3E2B12) to Color(0xFFFFB74D) else Color(0xFFFFF3E0) to Color(0xFFD97706)
    AqiGrade.MODERATE_POLLUTION -> if (IsDark) Color(0xFF441F1A) to Color(0xFFFF8A80) else Color(0xFFFDECEB) to Color(0xFFD93829)
    AqiGrade.HEAVY_POLLUTION -> if (IsDark) Color(0xFF3A1628) to Color(0xFFF48FB1) else Color(0xFFF9E5EE) to Color(0xFFA61E4D)
    AqiGrade.SEVERE_POLLUTION -> if (IsDark) Color(0xFF35132F) to Color(0xFFEA80FC) else Color(0xFFF3E5F5) to Color(0xFF6A1B9A)
}

private fun formatUpdateStatus(
    snapshot: CampusWeatherSnapshot?,
    offlineFallback: Boolean,
    nowMillis: Long,
    today: LocalDate,
): String {
    if (snapshot == null || snapshot.fetchedAt <= 0L) return ""
    val zoned = Instant.ofEpochMilli(snapshot.fetchedAt).atZone(WeatherParser.SHANGHAI_ZONE)
    val stale = nowMillis - snapshot.fetchedAt >= 60 * 60_000L
    return if (offlineFallback || stale) {
        "离线缓存 · 更新于 ${zoned.format(DATE_TIME_FMT)}"
    } else if (zoned.toLocalDate() == today) {
        "更新于 ${zoned.format(TIME_ONLY_FMT)}"
    } else {
        "更新于 ${zoned.format(DATE_TIME_FMT)}"
    }
}

private fun formatDailyLabel(dateIso: String, today: LocalDate, index: Int): String {
    val parsed = runCatching { LocalDate.parse(dateIso) }.getOrNull()
        ?: return if (index == 0) "今天" else if (index == 1) "明天" else dateIso.takeLast(5)
    return when (parsed) {
        today -> "今天"
        today.plusDays(1) -> "明天"
        else -> WEEKDAY_CN[(parsed.dayOfWeek.value - 1).coerceIn(0, 6)]
    }
}

private fun formatOneDecimal(value: Double): String =
    String.format(Locale.US, "%.1f", value)
