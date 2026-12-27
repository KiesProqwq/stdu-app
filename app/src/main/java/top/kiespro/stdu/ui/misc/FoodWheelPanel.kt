package top.kiespro.stdu.ui.misc

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import top.kiespro.stdu.data.food.FoodShop
import top.kiespro.stdu.data.food.FoodWheelMath
import top.kiespro.stdu.data.food.FoodWheelScope
import top.kiespro.stdu.data.food.LongshanFoodRules
import top.kiespro.stdu.ui.glass.AppSprings
import top.kiespro.stdu.ui.glass.HapticType
import top.kiespro.stdu.ui.glass.liquidPress
import top.kiespro.stdu.ui.glass.rememberAppHaptics
import top.kiespro.stdu.ui.theme.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.*
import kotlin.random.Random

/** 爆发快、减速绵长有悬念的机械阻尼曲线 */
private val WheelSpinEasing = CubicBezierEasing(0.06f, 0.94f, 0.14f, 1.0f)

private val TIME_FMT = DateTimeFormatter.ofPattern("HH:mm", Locale.CHINA)
private val DATE_TIME_FMT = DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.CHINA)

private data class SlicePalette(
    val fill: Color,
    val fillOuter: Color,
    val text: Color,
)

private val LightWheelPalettes = listOf(
    SlicePalette(Color(0xFFFF6B57), Color(0xFFFF8875), Color.White),
    SlicePalette(Color(0xFFFF9F2E), Color(0xFFFFB75E), Color.White),
    SlicePalette(Color(0xFF2BB673), Color(0xFF4CD090), Color.White),
    SlicePalette(Color(0xFF2D8CF0), Color(0xFF5CA8FA), Color.White),
    SlicePalette(Color(0xFF8A5CF6), Color(0xFFA784FA), Color.White),
    SlicePalette(Color(0xFFEC4899), Color(0xFFF472B6), Color.White),
    SlicePalette(Color(0xFF14B8A6), Color(0xFF3CD1BF), Color.White),
    SlicePalette(Color(0xFFF59E0B), Color(0xFFFBBF24), Color(0xFF261800)),
    SlicePalette(Color(0xFF4F6DF5), Color(0xFF778FF8), Color.White),
    SlicePalette(Color(0xFFE1526F), Color(0xFFEF7A91), Color.White),
)

private val DarkWheelPalettes = listOf(
    SlicePalette(Color(0xFFD94F3D), Color(0xFFED6D5B), Color.White),
    SlicePalette(Color(0xFFD97E18), Color(0xFFEE9A3B), Color.White),
    SlicePalette(Color(0xFF1E935A), Color(0xFF35B275), Color.White),
    SlicePalette(Color(0xFF226EC4), Color(0xFF448EE0), Color.White),
    SlicePalette(Color(0xFF6E43D6), Color(0xFF8C66EA), Color.White),
    SlicePalette(Color(0xFFC23078), Color(0xFFDF5297), Color.White),
    SlicePalette(Color(0xFF0E9082), Color(0xFF28B0A1), Color.White),
    SlicePalette(Color(0xFFC9800A), Color(0xFFE39E2A), Color.White),
    SlicePalette(Color(0xFF3D57C9), Color(0xFF6079E0), Color.White),
    SlicePalette(Color(0xFFBC3C57), Color(0xFFD95E78), Color.White),
)

private fun wheelPaletteFor(index: Int, total: Int, dark: Boolean): SlicePalette {
    val list = if (dark) DarkWheelPalettes else LightWheelPalettes
    val raw = index % list.size
    // 防止首尾相邻撞色（当 total % list.size == 1 时，最后一个改取中间色）
    val resolved = if (total > 1 && index == total - 1 && raw == 0) 2 % list.size else raw
    return list[resolved]
}

private data class ConfettiPiece(
    val originX: Float,
    val originY: Float,
    val vx: Float,
    val vy: Float,
    val size: Float,
    val aspect: Float,
    val color: Color,
    val spinSpeed: Float,
    val initialAngle: Float,
    val isCircle: Boolean,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FoodWheelPanel(
    state: MiscUiState,
    onRefresh: () -> Unit,
    onSelectScope: (FoodWheelScope) -> Unit,
    onToggleExclude: (Int) -> Unit,
    onExcludeAndRespin: (Int) -> Unit,
    onClearExclusions: () -> Unit,
    onRecordWin: (FoodShop) -> Unit,
) {
    val haptics = rememberAppHaptics()
    val scope = rememberCoroutineScope()

    val openInScope = remember(state.foodWheelAllShops, state.foodWheelScope) {
        LongshanFoodRules.filterEligibleShops(state.foodWheelAllShops, state.foodWheelScope)
    }
    val eligibleShops = remember(state.foodWheelAllShops, state.foodWheelScope, state.foodWheelExcludedIds) {
        LongshanFoodRules.filterEligibleShops(
            shops = state.foodWheelAllShops,
            scope = state.foodWheelScope,
            excludedIds = state.foodWheelExcludedIds,
        )
    }
    val scopeCounts = remember(state.foodWheelAllShops) {
        FoodWheelScope.entries.associateWith { LongshanFoodRules.countOpenShops(state.foodWheelAllShops, it) }
    }

    val wheelRotation = remember { Animatable(0f) }
    val wheelPunchScale = remember { Animatable(1f) }
    var isSpinning by remember { mutableStateOf(false) }
    var spinSpeedRatio by remember { mutableFloatStateOf(0f) }
    var pointerAngle by remember { mutableFloatStateOf(0f) }
    var pegFlashAlpha by remember { mutableFloatStateOf(0f) }
    var wonShop by remember { mutableStateOf<FoodShop?>(null) }
    var lockedDecision by remember { mutableStateOf(false) }
    var showPoolSheet by remember { mutableStateOf(false) }
    var confettiPieces by remember { mutableStateOf<List<ConfettiPiece>>(emptyList()) }
    val confettiProgress = remember { Animatable(1f) }
    var spinJob by remember { mutableStateOf<Job?>(null) }
    var pendingAutoRespin by remember { mutableStateOf(false) }

    // 当前指针下方的扇区与店名（随旋转每帧实时更新）
    val currentSliceIndex = remember(wheelRotation.value, eligibleShops.size) {
        FoodWheelMath.sliceIndexAtRotation(wheelRotation.value, eligibleShops.size)
    }
    val currentShop = eligibleShops.getOrNull(currentSliceIndex)
    val wonIndex = remember(wonShop, eligibleShops) {
        val id = wonShop?.id ?: return@remember -1
        eligibleShops.indexOfFirst { it.id == id }
    }

    // 候选列表变化且未在旋转时清理已失效的中奖态
    LaunchedEffect(eligibleShops) {
        if (!isSpinning && wonShop != null && eligibleShops.none { it.id == wonShop?.id }) {
            wonShop = null
            lockedDecision = false
        }
    }

    // 棘轮拨片二阶弹簧回弹（空闲/拖拽后自动平滑归零）
    LaunchedEffect(isSpinning) {
        if (!isSpinning) {
            var vel = 0f
            var lastNs = System.nanoTime()
            while (abs(pointerAngle) > 0.15f || abs(vel) > 0.5f || pegFlashAlpha > 0.01f) {
                withFrameNanos { now ->
                    val dt = ((now - lastNs) / 1_000_000_000f).coerceIn(0.001f, 0.032f)
                    lastNs = now
                    val acc = -380f * pointerAngle - 16f * vel
                    vel += acc * dt
                    pointerAngle += vel * dt
                    pegFlashAlpha = (pegFlashAlpha - dt * 5f).coerceAtLeast(0f)
                }
            }
            pointerAngle = 0f
            pegFlashAlpha = 0f
        }
    }

    fun triggerConfetti() {
        val colors = listOf(
            Color(0xFFFF6B57),
            Color(0xFFFFB703),
            Color(0xFF2BB673),
            Color(0xFF2D8CF0),
            Color(0xFFA784FA),
            Color(0xFFEC4899),
            Color(0xFF14B8A6),
        )
        val rng = Random.Default
        confettiPieces = List(54) { idx ->
            val fromTop = idx < 18
            val angleRad = if (fromTop) {
                Math.toRadians(rng.nextDouble(25.0, 155.0))
            } else {
                Math.toRadians(rng.nextDouble(0.0, 360.0))
            }
            val speed = if (fromTop) rng.nextFloat() * 0.65f + 0.35f else rng.nextFloat() * 0.95f + 0.35f
            ConfettiPiece(
                originX = 0.5f,
                originY = if (fromTop) 0.12f else 0.48f,
                vx = cos(angleRad).toFloat() * speed,
                vy = (sin(angleRad).toFloat() * speed) - (if (fromTop) 0.18f else 0.48f),
                size = rng.nextFloat() * 6f + 5f,
                aspect = rng.nextFloat() * 1.1f + 0.5f,
                color = colors[idx % colors.size],
                spinSpeed = (rng.nextFloat() * 540f + 180f) * if (rng.nextBoolean()) 1f else -1f,
                initialAngle = rng.nextFloat() * 360f,
                isCircle = idx % 5 == 0,
            )
        }
        scope.launch {
            confettiProgress.snapTo(0f)
            confettiProgress.animateTo(1f, tween(durationMillis = 1650, easing = LinearEasing))
        }
    }

    fun launchSpin(
        clockwise: Boolean = true,
        flickVelocityDegPerSec: Float = 0f,
        skipWindup: Boolean = false,
    ) {
        val shops = eligibleShops
        if (shops.isEmpty() || isSpinning) return
        spinJob?.cancel()
        spinJob = scope.launch {
            isSpinning = true
            wonShop = null
            lockedDecision = false
            spinSpeedRatio = 0f
            try {
                val targetIndex = FoodWheelMath.pickRandomTarget(shops.size)
                val rng = Random.Default
                // 根据手势拨动力度决定圈数与时长，让猛划一指更有爆发力
                val powerBoost = ((abs(flickVelocityDegPerSec) - 180f) / 1400f).coerceIn(0f, 1f)
                val extraTurns = (7 + (powerBoost * 4f).roundToInt() + rng.nextInt(0, 2)).coerceIn(7, 12)
                val durationMs = (4200 + (powerBoost * 700f).roundToInt() + rng.nextInt(-200, 350)).coerceIn(3900, 5100)
                // 30% 概率落在靠近分割线 0.16..0.28 或 0.72..0.84 的悬念位置
                val innerFrac = if (rng.nextFloat() < 0.35f) {
                    if (rng.nextBoolean()) rng.nextFloat() * 0.12f + 0.16f else rng.nextFloat() * 0.12f + 0.72f
                } else {
                    rng.nextFloat() * 0.44f + 0.28f
                }

                // 阶段 1：按钮启动时做一次短促有力的蓄力回拉
                if (!skipWindup) {
                    haptics.tap()
                    val windupDir = if (clockwise) -1f else 1f
                    launch {
                        wheelPunchScale.animateTo(0.968f, tween(130, easing = FastOutSlowInEasing))
                    }
                    pointerAngle = -windupDir * 10f
                    wheelRotation.animateTo(
                        targetValue = wheelRotation.value + windupDir * 14f,
                        animationSpec = tween(durationMillis = 135, easing = FastOutSlowInEasing),
                    )
                }

                // 阶段 2：爆发发射 + 机械阻尼减速 + 逐帧棘轮碰撞物理 & 分级触感
                haptics.confirm()
                launch {
                    wheelPunchScale.animateTo(1.028f, tween(110, easing = FastOutSlowInEasing))
                    wheelPunchScale.animateTo(1f, AppSprings.BouncePress)
                }

                val targetDeg = FoodWheelMath.computeSpinTargetDegrees(
                    currentRotation = wheelRotation.value,
                    targetIndex = targetIndex,
                    sliceCount = shops.size,
                    extraTurns = extraTurns,
                    clockwise = clockwise,
                    innerFraction = innerFrac,
                )

                var lastIdxSeen = FoodWheelMath.sliceIndexAtRotation(wheelRotation.value, shops.size)
                var lastDeg = wheelRotation.value
                var lastFrameNs = System.nanoTime()
                var lastHapticMs = 0L
                var clapperVel = 0f
                val dirSign = if (clockwise) 1f else -1f

                wheelRotation.animateTo(
                    targetValue = targetDeg,
                    animationSpec = tween(durationMillis = durationMs, easing = WheelSpinEasing),
                ) {
                    val nowNs = System.nanoTime()
                    val dt = ((nowNs - lastFrameNs) / 1_000_000_000f).coerceIn(0.001f, 0.032f)
                    lastFrameNs = nowNs

                    val degDelta = value - lastDeg
                    lastDeg = value
                    val degPerSec = abs(degDelta) / dt
                    val speedNorm = (degPerSec / 1800f).coerceIn(0f, 1f)
                    spinSpeedRatio = speedNorm

                    val idxNow = FoodWheelMath.sliceIndexAtRotation(value, shops.size)
                    if (idxNow != lastIdxSeen) {
                        lastIdxSeen = idxNow
                        // 拨片被柱钉撞开，速度越快摆幅越猛
                        val kickDeg = 14f + speedNorm * 18f
                        pointerAngle = -dirSign * kickDeg
                        clapperVel = -dirSign * (45f + speedNorm * 95f)
                        pegFlashAlpha = 0.55f + speedNorm * 0.45f

                        val nowMs = nowNs / 1_000_000L
                        val minGapMs = if (speedNorm > 0.6f) 34L else 22L
                        if (nowMs - lastHapticMs >= minGapMs) {
                            haptics.tick()
                            lastHapticMs = nowMs
                        }
                    } else {
                        // 欠阻尼弹簧让拨片在两根柱钉间真实回弹颤动
                        val acc = -420f * pointerAngle - 16f * clapperVel
                        clapperVel += acc * dt
                        pointerAngle += clapperVel * dt
                        pegFlashAlpha = (pegFlashAlpha - dt * 6.5f).coerceAtLeast(0f)
                    }
                }

                // 阶段 3：落定定格冲击 + 礼花爆发 + 双脉冲确认触感
                spinSpeedRatio = 0f
                val finalIndex = FoodWheelMath.sliceIndexAtRotation(wheelRotation.value, shops.size)
                val landed = shops.getOrNull(finalIndex)
                if (landed != null) {
                    wonShop = landed
                    onRecordWin(landed)
                    triggerConfetti()
                    haptics.confirm()
                    launch {
                        wheelPunchScale.animateTo(1.036f, tween(95, easing = FastOutSlowInEasing))
                        wheelPunchScale.animateTo(1f, AppSprings.BouncePress)
                    }
                    delay(95)
                    haptics.tap()
                }
            } catch (e: CancellationException) {
                throw e
            } finally {
                spinSpeedRatio = 0f
                isSpinning = false
            }
        }
    }

    // 点击「换一家（本次排除）」后等新候选列表生效立即开转
    LaunchedEffect(pendingAutoRespin, eligibleShops) {
        if (pendingAutoRespin && !isSpinning) {
            pendingAutoRespin = false
            if (eligibleShops.isNotEmpty()) {
                launchSpin(clockwise = true, skipWindup = false)
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(top = 4.dp, bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 1) 顶部范围切换 + 实时/缓存状态条
        FoodScopeControlCard(
            selectedScope = state.foodWheelScope,
            scopeCounts = scopeCounts,
            eligibleCount = eligibleShops.size,
            excludedCount = state.foodWheelExcludedIds.count { id -> openInScope.any { it.id == id } },
            loading = state.foodWheelLoading,
            fromCache = state.foodWheelFromCache,
            fetchedAt = state.foodWheelFetchedAt,
            errorText = state.foodWheelError,
            spinning = isSpinning,
            onSelectScope = { next ->
                if (!isSpinning) onSelectScope(next)
            },
            onOpenPoolSheet = { if (!isSpinning) showPoolSheet = true },
        )

        // 2) 转盘核心舞台（或加载/空态卡片）
        if (eligibleShops.isEmpty()) {
            FoodWheelEmptyCard(
                loading = state.foodWheelLoading,
                hasRawShops = state.foodWheelAllShops.isNotEmpty(),
                hasOpenInScope = openInScope.isNotEmpty(),
                currentScope = state.foodWheelScope,
                allOpenCount = scopeCounts[FoodWheelScope.ALL] ?: 0,
                errorText = state.foodWheelError,
                onRefresh = onRefresh,
                onClearExclusions = onClearExclusions,
                onSwitchToAll = { onSelectScope(FoodWheelScope.ALL) },
            )
        } else {
            // 实时掠过店名悬念指示条
            LiveTickerBanner(
                shop = if (isSpinning) currentShop else (wonShop ?: currentShop),
                isSpinning = isSpinning,
                hasWon = wonShop != null && !isSpinning,
                lockedDecision = lockedDecision,
                speedRatio = spinSpeedRatio,
            )

            // 机械转盘本体 + 手势拨动 + 礼花层
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .padding(horizontal = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                FoodWheelCanvas(
                    shops = eligibleShops,
                    rotationDeg = wheelRotation.value,
                    punchScale = wheelPunchScale.value,
                    pointerAngleDeg = pointerAngle,
                    pegFlashAlpha = pegFlashAlpha,
                    speedRatio = spinSpeedRatio,
                    isSpinning = isSpinning,
                    wonIndex = if (!isSpinning) wonIndex else -1,
                    onManualDragDelta = { deltaDeg, dirSign ->
                        if (!isSpinning) {
                            scope.launch {
                                val prevIdx = FoodWheelMath.sliceIndexAtRotation(wheelRotation.value, eligibleShops.size)
                                val nextDeg = wheelRotation.value + deltaDeg
                                wheelRotation.snapTo(nextDeg)
                                val nextIdx = FoodWheelMath.sliceIndexAtRotation(nextDeg, eligibleShops.size)
                                if (nextIdx != prevIdx) {
                                    pointerAngle = -dirSign * 18f
                                    pegFlashAlpha = 0.7f
                                    haptics.tick()
                                }
                            }
                        }
                    },
                    onFlickRelease = { angularVelDegPerSec ->
                        if (!isSpinning) {
                            if (abs(angularVelDegPerSec) >= 120f) {
                                launchSpin(
                                    clockwise = angularVelDegPerSec > 0f,
                                    flickVelocityDegPerSec = angularVelDegPerSec,
                                    skipWindup = true,
                                )
                            }
                        }
                    },
                    onTapWheel = {
                        if (!isSpinning) launchSpin(clockwise = true)
                    },
                )

                // 中心物理回弹「开转」按钮
                CenterSpinHubButton(
                    isSpinning = isSpinning,
                    hasWon = wonShop != null,
                    speedRatio = spinSpeedRatio,
                    onClick = { launchSpin(clockwise = true) },
                )

                // 中奖爆发物理礼花层
                if (confettiPieces.isNotEmpty() && confettiProgress.value < 1f) {
                    ConfettiBurstOverlay(
                        pieces = confettiPieces,
                        progress = confettiProgress.value,
                    )
                }
            }

            // 底部大力开转主按钮
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(52.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(
                            if (isSpinning) BrandGreen.copy(alpha = 0.65f) else BrandGreen,
                        )
                        .liquidPress(
                            enabled = !isSpinning,
                            pressedScale = 0.955f,
                            pressedAlpha = 0.90f,
                            haptic = HapticType.TAP,
                            onClick = { launchSpin(clockwise = true) },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = if (isSpinning) Icons.Outlined.Autorenew else Icons.Outlined.Bolt,
                            contentDescription = null,
                            tint = BrandOnColor,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            text = when {
                                isSpinning -> "全力旋转中…"
                                wonShop != null -> "不服，再转一次"
                                else -> "开转！帮我选一家"
                            },
                            color = BrandOnColor,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }

            // 3) 中奖结果弹跳卡片
            AnimatedVisibility(
                visible = wonShop != null && !isSpinning,
                enter = fadeIn(tween(220)) +
                    scaleIn(initialScale = 0.90f, animationSpec = AppSprings.BouncePress) +
                    expandVertically(animationSpec = spring(dampingRatio = 0.85f, stiffness = 430f)),
                exit = fadeOut(tween(140)) + shrinkVertically(tween(140)),
            ) {
                wonShop?.let { winner ->
                    WinnerShopCard(
                        shop = winner,
                        canExcludeAndRespin = eligibleShops.size > 1,
                        lockedDecision = lockedDecision,
                        onLockDecision = {
                            lockedDecision = true
                            haptics.confirm()
                            triggerConfetti()
                        },
                        onExcludeAndRespin = {
                            haptics.tap()
                            onExcludeAndRespin(winner.id)
                            pendingAutoRespin = true
                        },
                    )
                }
            }

            // 4) 本次记录条
            if (state.foodWheelHistory.isNotEmpty()) {
                RecentHistoryStrip(history = state.foodWheelHistory)
            }
        }

        // 公平性说明
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.Info,
                contentDescription = null,
                tint = InkGray,
                modifier = Modifier
                    .padding(top = 2.dp)
                    .size(14.dp),
            )
            Text(
                text = "说明：本工具未与校内食堂或任何餐饮商家有合作，所有候选店铺的抽取概率完全平等。",
                color = InkGray,
                fontSize = 12.sp,
                lineHeight = 18.sp,
            )
        }
    }

    if (showPoolSheet) {
        FoodPoolBottomSheet(
            scopeLabel = state.foodWheelScope.label,
            openShops = openInScope,
            excludedIds = state.foodWheelExcludedIds,
            onToggleExclude = { id ->
                haptics.tick()
                onToggleExclude(id)
            },
            onClearExclusions = {
                haptics.confirm()
                onClearExclusions()
            },
            onDismiss = { showPoolSheet = false },
        )
    }
}

@Composable
private fun FoodScopeControlCard(
    selectedScope: FoodWheelScope,
    scopeCounts: Map<FoodWheelScope, Int>,
    eligibleCount: Int,
    excludedCount: Int,
    loading: Boolean,
    fromCache: Boolean,
    fetchedAt: Long,
    errorText: String?,
    spinning: Boolean,
    onSelectScope: (FoodWheelScope) -> Unit,
    onOpenPoolSheet: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(CardWhite)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // 范围四选一：默认食堂一二楼，不默认选全量商户
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            FoodWheelScope.entries.forEach { item ->
                val selected = item == selectedScope
                val count = scopeCounts[item] ?: 0
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (selected) BrandGreen else BrandGreenSoft.copy(alpha = 0.6f))
                        .liquidPress(
                            enabled = !spinning,
                            pressedScale = 0.95f,
                            haptic = HapticType.TICK,
                            onClick = { onSelectScope(item) },
                        )
                        .padding(vertical = 8.dp, horizontal = 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = item.shortLabel,
                            color = if (selected) BrandOnColor else InkDark,
                            fontSize = 13.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                        )
                        Text(
                            text = if (count > 0) "${count}家" else "—",
                            color = if (selected) BrandOnColor.copy(alpha = 0.85f) else InkGray,
                            fontSize = 10.sp,
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        // 状态与候选池入口
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (loading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(12.dp),
                        strokeWidth = 1.8.dp,
                        color = BrandAccentText,
                    )
                } else {
                    val dotColor = when {
                        errorText != null && !fromCache -> Color(0xFFE5484D)
                        fromCache -> Color(0xFFE59500)
                        else -> Color(0xFF2BB673)
                    }
                    Box(
                        Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(dotColor),
                    )
                }
                val statusLabel = when {
                    loading && fetchedAt > 0L -> "正在更新最新营业状态…"
                    loading -> "正在抓取龙山营业商户…"
                    fromCache && fetchedAt > 0L -> "已用上次缓存 (${formatTimestamp(fetchedAt, includeDate = true)})"
                    fromCache -> "网络异常，已使用缓存"
                    errorText != null -> errorText
                    fetchedAt > 0L -> "实时营业 · ${formatTimestamp(fetchedAt, includeDate = false)} 同步"
                    else -> "仅含营业中餐厅"
                }
                Text(
                    text = statusLabel,
                    color = InkGray,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(BrandGreenSoft)
                    .liquidPress(
                        enabled = !spinning,
                        pressedScale = 0.94f,
                        haptic = HapticType.TAP,
                        onClick = onOpenPoolSheet,
                    )
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    Icons.Outlined.Tune,
                    contentDescription = null,
                    tint = BrandAccentText,
                    modifier = Modifier.size(13.dp),
                )
                Text(
                    text = if (excludedCount > 0) "候选 $eligibleCount（排$excludedCount）" else "候选 $eligibleCount 家",
                    color = BrandAccentText,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
private fun LiveTickerBanner(
    shop: FoodShop?,
    isSpinning: Boolean,
    hasWon: Boolean,
    lockedDecision: Boolean,
    speedRatio: Float,
) {
    val bannerScale by animateFloatAsState(
        targetValue = if (hasWon) 1.02f else 1f,
        animationSpec = AppSprings.BouncePress,
        label = "tickerScale",
    )
    val borderColor = when {
        hasWon -> BrandGreen.copy(alpha = 0.65f)
        isSpinning -> BrandGreen.copy(alpha = 0.25f + speedRatio * 0.45f)
        else -> Hairline
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = bannerScale
                scaleY = bannerScale
            }
            .clip(RoundedCornerShape(16.dp))
            .background(CardWhite)
            .border(1.dp, borderColor, RoundedCornerShape(16.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val tagBg = if (hasWon) BrandGreen else BrandGreenSoft
        val tagFg = if (hasWon) BrandOnColor else BrandAccentText
        Text(
            text = when {
                lockedDecision -> "已锁定"
                hasWon -> "就吃这家"
                isSpinning -> "飞速筛选"
                else -> "当前指向"
            },
            color = tagFg,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(tagBg)
                .padding(horizontal = 8.dp, vertical = 3.dp),
        )
        Text(
            text = shop?.title ?: "准备就绪，拨动或点击开转",
            color = InkDark,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        shop?.let {
            Text(
                text = it.locationBadge.removeSuffix("美食"),
                color = InkGray,
                fontSize = 11.sp,
            )
        }
    }
}

@Composable
private fun FoodWheelCanvas(
    shops: List<FoodShop>,
    rotationDeg: Float,
    punchScale: Float,
    pointerAngleDeg: Float,
    pegFlashAlpha: Float,
    speedRatio: Float,
    isSpinning: Boolean,
    wonIndex: Int,
    onManualDragDelta: (deltaDeg: Float, dirSign: Float) -> Unit,
    onFlickRelease: (angularVelDegPerSec: Float) -> Unit,
    onTapWheel: () -> Unit,
) {
    val dark = IsDark
    val brandColor = BrandGreen
    val cardBg = CardWhite
    val sliceLabels = remember(shops) {
        shops.map { FoodWheelMath.formatSliceLabel(it.title, shops.size) }
    }

    // 仅在中奖瞬间做有限次庆贺脉冲，空闲静置时保持 0 帧重绘，避免 GPU 与外层 backdrop 持续空转
    val wonPulseAnim = remember { Animatable(0f) }
    LaunchedEffect(wonIndex, isSpinning) {
        if (!isSpinning && wonIndex >= 0) {
            wonPulseAnim.snapTo(0f)
            repeat(3) {
                wonPulseAnim.animateTo(1f, tween(420, easing = FastOutSlowInEasing))
                wonPulseAnim.animateTo(0.25f, tween(420, easing = FastOutSlowInEasing))
            }
        } else {
            wonPulseAnim.snapTo(0f)
        }
    }
    val idlePulse = wonPulseAnim.value

    val textPaint = remember {
        Paint().apply {
            isAntiAlias = true
            textAlign = Paint.Align.RIGHT
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
    }

    val dragCallbacks by rememberUpdatedState(Triple(onManualDragDelta, onFlickRelease, onTapWheel))

    Canvas(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                scaleX = punchScale
                scaleY = punchScale
            }
            .pointerInput(shops.size, isSpinning) {
                if (isSpinning || shops.isEmpty()) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val cx = size.width / 2f
                    val cy = size.height / 2f
                    val distFromCenter = hypot(down.position.x - cx, down.position.y - cy)
                    val hubRadius = min(size.width, size.height) * 0.145f
                    if (distFromCenter < hubRadius) return@awaitEachGesture

                    var prevAngle = Math.toDegrees(atan2((down.position.y - cy).toDouble(), (down.position.x - cx).toDouble())).toFloat()
                    var prevTimeMs = down.uptimeMillis
                    var totalMovedDeg = 0f
                    var smoothedVel = 0f

                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            if (totalMovedDeg < 6f) {
                                dragCallbacks.third()
                            } else {
                                dragCallbacks.second(smoothedVel)
                            }
                            break
                        }
                        val curAngle = Math.toDegrees(atan2((change.position.y - cy).toDouble(), (change.position.x - cx).toDouble())).toFloat()
                        var delta = curAngle - prevAngle
                        if (delta > 180f) delta -= 360f
                        if (delta < -180f) delta += 360f
                        val dtMs = (change.uptimeMillis - prevTimeMs).coerceAtLeast(1L)
                        if (abs(delta) > 0.2f) {
                            change.consume()
                            val instantVel = delta / (dtMs / 1000f)
                            smoothedVel = smoothedVel * 0.55f + instantVel * 0.45f
                            totalMovedDeg += abs(delta)
                            dragCallbacks.first(delta, if (delta >= 0f) 1f else -1f)
                            prevAngle = curAngle
                            prevTimeMs = change.uptimeMillis
                        }
                    }
                }
            },
    ) {
        val diameter = min(size.width, size.height)
        val cx = size.width / 2f
        val cy = size.height / 2f + 6.dp.toPx()
        val center = Offset(cx, cy)
        val outerRadius = diameter * 0.465f
        val bezelWidth = diameter * 0.044f
        val rotorRadius = outerRadius - bezelWidth

        // 1. 能量环境光晕（随转速增强，中奖时点亮）
        val auraAlpha = when {
            isSpinning -> 0.14f + speedRatio * 0.24f
            wonIndex >= 0 -> 0.18f + idlePulse * 0.12f
            else -> 0.08f + idlePulse * 0.06f
        }
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    brandColor.copy(alpha = auraAlpha),
                    Color(0xFFFF9F2E).copy(alpha = auraAlpha * 0.55f),
                    Color.Transparent,
                ),
                center = center,
                radius = outerRadius * (1.12f + speedRatio * 0.08f),
            ),
            radius = outerRadius * 1.18f,
            center = center,
        )

        // 2. 转盘底部立体投影
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Color.Black.copy(alpha = if (dark) 0.50f else 0.22f), Color.Transparent),
                center = Offset(cx, cy + 8.dp.toPx()),
                radius = outerRadius * 1.06f,
            ),
            radius = outerRadius * 1.06f,
            center = Offset(cx, cy + 8.dp.toPx()),
        )

        // 3. 金属质感外框
        drawCircle(
            brush = Brush.sweepGradient(
                colors = listOf(
                    brandColor.copy(alpha = 0.92f),
                    Color(0xFF2E3748),
                    brandColor,
                    Color(0xFF475569),
                    brandColor.copy(alpha = 0.92f),
                ),
                center = center,
            ),
            radius = outerRadius,
            center = center,
        )
        drawCircle(
            color = Color.White.copy(alpha = if (dark) 0.18f else 0.35f),
            radius = outerRadius - 1.dp.toPx(),
            center = center,
            style = Stroke(width = 1.5.dp.toPx()),
        )

        // 4. 外圈 24 颗跑马灯珠（旋转时高速追逐，静止时呼吸闪烁）
        val bulbCount = 24
        val bulbRingRadius = outerRadius - bezelWidth * 0.5f
        val chasePhase = if (isSpinning) {
            floor(FoodWheelMath.normalizeAngle(rotationDeg) / (360f / bulbCount)).toInt()
        } else {
            if (idlePulse > 0.5f) 0 else 1
        }
        for (b in 0 until bulbCount) {
            val rad = Math.toRadians((b * (360.0 / bulbCount)) - 90.0)
            val bx = cx + cos(rad).toFloat() * bulbRingRadius
            val by = cy + sin(rad).toFloat() * bulbRingRadius
            val lit = if (isSpinning) {
                ((b - chasePhase) % 3 + 3) % 3 == 0
            } else if (wonIndex >= 0) {
                (b + chasePhase) % 2 == 0
            } else {
                b % 2 == chasePhase
            }
            val bulbColor = when {
                lit && wonIndex >= 0 -> Color(0xFFFFDF6B)
                lit -> Color(0xFFFFF4C2)
                else -> Color.White.copy(alpha = 0.25f)
            }
            if (lit) {
                drawCircle(
                    color = Color(0xFFFFC83D).copy(alpha = if (isSpinning) 0.50f else 0.32f),
                    radius = 4.6.dp.toPx(),
                    center = Offset(bx, by),
                )
            }
            drawCircle(
                color = bulbColor,
                radius = 2.4.dp.toPx(),
                center = Offset(bx, by),
            )
        }

        // 5. 旋转盘面扇区
        val n = shops.size
        val sliceAngle = 360f / n
        val arcTopLeft = Offset(cx - rotorRadius, cy - rotorRadius)
        val arcSize = Size(rotorRadius * 2f, rotorRadius * 2f)

        rotate(degrees = rotationDeg, pivot = center) {
            for (i in 0 until n) {
                val pal = wheelPaletteFor(i, n, dark)
                val startAngle = i * sliceAngle
                drawArc(
                    brush = Brush.radialGradient(
                        colors = listOf(pal.fill, pal.fillOuter),
                        center = center,
                        radius = rotorRadius,
                    ),
                    startAngle = startAngle,
                    sweepAngle = sliceAngle + 0.35f,
                    useCenter = true,
                    topLeft = arcTopLeft,
                    size = arcSize,
                )

                // 中奖聚光灯：未中奖扇区轻柔压暗，中奖扇区呼吸提亮
                if (wonIndex >= 0 && i != wonIndex) {
                    drawArc(
                        color = Color.Black.copy(alpha = 0.26f),
                        startAngle = startAngle,
                        sweepAngle = sliceAngle + 0.35f,
                        useCenter = true,
                        topLeft = arcTopLeft,
                        size = arcSize,
                    )
                } else if (wonIndex == i) {
                    drawArc(
                        color = Color.White.copy(alpha = 0.14f + idlePulse * 0.14f),
                        startAngle = startAngle,
                        sweepAngle = sliceAngle,
                        useCenter = true,
                        topLeft = arcTopLeft,
                        size = arcSize,
                    )
                }
            }

            // 扇区分隔线与外缘金属撞钉
            if (n > 1) {
                val dividerWidth = if (n > 24) 1.0.dp.toPx() else 1.4.dp.toPx()
                for (i in 0 until n) {
                    val rad = Math.toRadians((i * sliceAngle).toDouble())
                    val ex = cx + cos(rad).toFloat() * rotorRadius
                    val ey = cy + sin(rad).toFloat() * rotorRadius
                    drawLine(
                        color = Color.White.copy(alpha = if (dark) 0.34f else 0.60f),
                        start = center,
                        end = Offset(ex, ey),
                        strokeWidth = dividerWidth,
                    )
                    // 撞钉点
                    val pegX = cx + cos(rad).toFloat() * (rotorRadius - 3.dp.toPx())
                    val pegY = cy + sin(rad).toFloat() * (rotorRadius - 3.dp.toPx())
                    drawCircle(
                        color = Color.White.copy(alpha = 0.92f),
                        radius = if (n > 28) 1.6.dp.toPx() else 2.2.dp.toPx(),
                        center = Offset(pegX, pegY),
                    )
                }
            }

            // 中奖扇区金色高亮描边
            if (wonIndex in 0 until n) {
                drawArc(
                    color = Color(0xFFFFE066),
                    startAngle = wonIndex * sliceAngle,
                    sweepAngle = sliceAngle,
                    useCenter = true,
                    topLeft = arcTopLeft,
                    size = arcSize,
                    style = Stroke(width = 3.dp.toPx()),
                )
            }

            // 径向清晰店名标签
            val fontSp = when {
                n <= 10 -> 13.5f
                n <= 16 -> 11.8f
                n <= 24 -> 10.2f
                n <= 32 -> 9.0f
                else -> 8.0f
            }
            textPaint.textSize = fontSp.sp.toPx()
            val textRadius = rotorRadius - 12.dp.toPx()
            val textVerticalOffset = (textPaint.descent() + textPaint.ascent()) / 2f

            val nativeCanvas = drawContext.canvas.nativeCanvas
            for (i in 0 until n) {
                val pal = wheelPaletteFor(i, n, dark)
                val midAngle = i * sliceAngle + sliceAngle / 2f
                textPaint.color = pal.text.toArgb()
                textPaint.setShadowLayer(2.5f, 0f, 1f, android.graphics.Color.argb(115, 0, 0, 0))
                nativeCanvas.save()
                nativeCanvas.rotate(midAngle, cx, cy)
                nativeCanvas.drawText(
                    sliceLabels[i],
                    cx + textRadius,
                    cy - textVerticalOffset,
                    textPaint,
                )
                nativeCanvas.restore()
            }
            textPaint.clearShadowLayer()
        }

        // 6. 高速旋转时的动态速度流线层
        if (speedRatio > 0.25f) {
            val streakAlpha = ((speedRatio - 0.25f) / 0.75f).coerceIn(0f, 1f) * 0.28f
            val sweepBase = FoodWheelMath.normalizeAngle(rotationDeg * 1.35f)
            for (k in 0 until 3) {
                drawArc(
                    color = Color.White.copy(alpha = streakAlpha),
                    startAngle = sweepBase + k * 120f,
                    sweepAngle = 42f,
                    useCenter = false,
                    topLeft = Offset(cx - rotorRadius * 0.86f, cy - rotorRadius * 0.86f),
                    size = Size(rotorRadius * 1.72f, rotorRadius * 1.72f),
                    style = Stroke(width = 3.5.dp.toPx(), cap = StrokeCap.Round),
                )
            }
        }

        // 7. 内圈精致亮边（与中心按钮衔接）
        drawCircle(
            color = cardBg.copy(alpha = 0.9f),
            radius = diameter * 0.145f,
            center = center,
        )
        drawCircle(
            color = Color(0xFFFFD166).copy(alpha = 0.85f),
            radius = diameter * 0.145f,
            center = center,
            style = Stroke(width = 2.5.dp.toPx()),
        )

        // 8. 顶部 12 点撞钉瞬时闪光
        val pointerTipY = cy - rotorRadius + 15.dp.toPx()
        if (pegFlashAlpha > 0.02f) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0xFFFFF3B0).copy(alpha = pegFlashAlpha * 0.9f),
                        Color.Transparent,
                    ),
                    center = Offset(cx, cy - rotorRadius),
                    radius = 16.dp.toPx(),
                ),
                radius = 16.dp.toPx(),
                center = Offset(cx, cy - rotorRadius),
            )
        }

        // 9. 机械棘轮拨片指针（随柱钉碰撞实时弹性偏转回弹）
        val pivot = Offset(cx, cy - outerRadius - 2.dp.toPx())
        rotate(degrees = pointerAngleDeg, pivot = pivot) {
            val halfW = 12.dp.toPx()
            val pointerPath = Path().apply {
                moveTo(pivot.x, pointerTipY + 4.dp.toPx())
                lineTo(pivot.x - halfW, pivot.y + 4.dp.toPx())
                quadraticTo(pivot.x, pivot.y - 10.dp.toPx(), pivot.x + halfW, pivot.y + 4.dp.toPx())
                close()
            }
            // 投影
            drawPath(
                path = Path().apply {
                    addPath(pointerPath, Offset(0f, 3.dp.toPx()))
                },
                color = Color.Black.copy(alpha = 0.28f),
            )
            // 金属红金渐变指针主体
            drawPath(
                path = pointerPath,
                brush = Brush.verticalGradient(
                    colors = listOf(Color(0xFFFF5A4F), Color(0xFFD92D20)),
                    startY = pivot.y - 6.dp.toPx(),
                    endY = pointerTipY + 4.dp.toPx(),
                ),
            )
            drawPath(
                path = pointerPath,
                color = Color.White.copy(alpha = 0.85f),
                style = Stroke(width = 1.6.dp.toPx(), join = StrokeJoin.Round),
            )
            // 金属铆钉转轴
            drawCircle(
                color = Color(0xFFFFE599),
                radius = 4.2.dp.toPx(),
                center = Offset(pivot.x, pivot.y + 3.dp.toPx()),
            )
            drawCircle(
                color = Color.White,
                radius = 1.8.dp.toPx(),
                center = Offset(pivot.x - 1.dp.toPx(), pivot.y + 2.dp.toPx()),
            )
        }
    }
}

@Composable
private fun CenterSpinHubButton(
    isSpinning: Boolean,
    hasWon: Boolean,
    speedRatio: Float,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .offset(y = 6.dp)
            .size(72.dp)
            .clip(CircleShape)
            .background(
                Brush.radialGradient(
                    colors = if (isSpinning) {
                        listOf(Color(0xFFFF9F2E), BrandGreen)
                    } else {
                        listOf(BrandGreen.copy(alpha = 0.95f), BrandGreen)
                    },
                ),
            )
            .border(3.dp, Color.White.copy(alpha = 0.92f), CircleShape)
            .liquidPress(
                enabled = !isSpinning,
                pressedScale = 0.86f,
                pressedAlpha = 0.92f,
                haptic = HapticType.TAP,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (isSpinning) {
            SpinningHubArc(speedRatio = speedRatio)
            Text(
                text = "GO",
                color = BrandOnColor,
                fontSize = 15.sp,
                fontWeight = FontWeight.Black,
            )
        } else {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = if (hasWon) "再来" else "开转",
                    color = BrandOnColor,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.ExtraBold,
                    lineHeight = 17.sp,
                )
                Text(
                    text = "可拨动",
                    color = BrandOnColor.copy(alpha = 0.82f),
                    fontSize = 9.sp,
                    lineHeight = 10.sp,
                )
            }
        }
    }
}

@Composable
private fun SpinningHubArc(speedRatio: Float) {
    val hubSpin by rememberInfiniteTransition(label = "hubSpin").animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(720, easing = LinearEasing)),
        label = "hubSpinAngle",
    )
    Canvas(Modifier.fillMaxSize().padding(6.dp)) {
        drawArc(
            color = Color.White.copy(alpha = 0.55f + speedRatio * 0.4f),
            startAngle = hubSpin,
            sweepAngle = 110f,
            useCenter = false,
            style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round),
        )
    }
}

@Composable
private fun ConfettiBurstOverlay(
    pieces: List<ConfettiPiece>,
    progress: Float,
) {
    Canvas(Modifier.fillMaxSize()) {
        val alpha = ((1f - progress) / 0.35f).coerceIn(0f, 1f)
        val t = progress * 1.65f
        val gravity = 0.85f
        for (p in pieces) {
            // 空气阻力近似 + 重力抛物线
            val drag = 1f - exp(-2.2f * t)
            val x = (p.originX + p.vx * drag * 0.55f) * size.width
            val y = (p.originY + p.vy * drag * 0.55f + 0.5f * gravity * t * t * 0.65f) * size.height
            if (x < -40f || x > size.width + 40f || y > size.height + 40f) continue
            val angle = p.initialAngle + p.spinSpeed * t
            val tumble = abs(cos(Math.toRadians(angle * 1.4))).toFloat().coerceAtLeast(0.25f)
            val pieceColor = p.color.copy(alpha = alpha)
            rotate(degrees = angle, pivot = Offset(x, y)) {
                if (p.isCircle) {
                    drawCircle(
                        color = pieceColor,
                        radius = p.size.dp.toPx() * 0.45f,
                        center = Offset(x, y),
                    )
                } else {
                    val w = p.size.dp.toPx()
                    val h = (p.size * p.aspect * tumble).dp.toPx()
                    drawRect(
                        color = pieceColor,
                        topLeft = Offset(x - w / 2f, y - h / 2f),
                        size = Size(w, h),
                    )
                }
            }
        }
    }
}

@Composable
private fun WinnerShopCard(
    shop: FoodShop,
    canExcludeAndRespin: Boolean,
    lockedDecision: Boolean,
    onLockDecision: () -> Unit,
    onExcludeAndRespin: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(CardWhite)
            .border(1.5.dp, BrandGreen.copy(alpha = if (lockedDecision) 0.75f else 0.35f), RoundedCornerShape(20.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = shop.locationBadge,
                color = BrandAccentText,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(BrandGreenSoft)
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            )
            if (shop.score.isNotBlank()) {
                Text(
                    text = "★ ${shop.score}",
                    color = Color(0xFFE08E00),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            if (shop.sailed.isNotBlank()) {
                Text(
                    text = "月售 ${shop.sailed}",
                    color = InkGray,
                    fontSize = 12.sp,
                )
            }
            Spacer(Modifier.weight(1f))
            if (lockedDecision) {
                Text(
                    text = "已定!",
                    color = Color(0xFF2BB673),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.ExtraBold,
                )
            }
        }

        Text(
            text = shop.title,
            color = InkDark,
            fontSize = 21.sp,
            fontWeight = FontWeight.ExtraBold,
            lineHeight = 27.sp,
        )

        val metaParts = buildList {
            if (shop.sendPrice.isNotBlank()) add("起送 ¥${shop.sendPrice.removeSuffix(".0")}")
            if (shop.deliveryPrice == "0" || shop.deliveryPrice == "0.0") add("免配送费")
            else if (shop.deliveryPrice.isNotBlank()) add("配送 ¥${shop.deliveryPrice}")
            if (shop.businessHours.isNotBlank()) add("营业 ${shop.businessHours}")
        }
        if (metaParts.isNotEmpty()) {
            Text(
                text = metaParts.joinToString("  ·  "),
                color = InkMid,
                fontSize = 12.sp,
                lineHeight = 18.sp,
            )
        }
        if (shop.address.isNotBlank()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    Icons.Outlined.LocationOn,
                    contentDescription = null,
                    tint = InkGray,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = shop.address,
                    color = InkGray,
                    fontSize = 12.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(42.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(BrandGreenSoft)
                    .liquidPress(
                        enabled = canExcludeAndRespin,
                        pressedScale = 0.96f,
                        haptic = HapticType.TAP,
                        onClick = onExcludeAndRespin,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "不想吃，排除重转",
                    color = if (canExcludeAndRespin) BrandAccentText else InkGray,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(42.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (lockedDecision) Color(0xFF2BB673) else BrandGreen)
                    .liquidPress(
                        pressedScale = 0.96f,
                        haptic = HapticType.CONFIRM,
                        onClick = onLockDecision,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (lockedDecision) "出发干饭！" else "就吃这家",
                    color = BrandOnColor,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

@Composable
private fun RecentHistoryStrip(history: List<FoodShop>) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(CardWhite)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = "最近转到",
            color = InkGray,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            history.forEach { item ->
                Text(
                    text = item.title,
                    color = InkDark,
                    fontSize = 12.sp,
                    maxLines = 1,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(BrandGreenSoft.copy(alpha = 0.7f))
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
        }
    }
}

@Composable
private fun FoodWheelEmptyCard(
    loading: Boolean,
    hasRawShops: Boolean,
    hasOpenInScope: Boolean,
    currentScope: FoodWheelScope,
    allOpenCount: Int,
    errorText: String?,
    onRefresh: () -> Unit,
    onClearExclusions: () -> Unit,
    onSwitchToAll: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(CardWhite)
            .padding(horizontal = 24.dp, vertical = 44.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (loading) {
            CircularProgressIndicator(
                modifier = Modifier.size(34.dp),
                strokeWidth = 3.dp,
                color = BrandGreen,
            )
            Text(
                text = "正在获取龙山校区营业餐厅…",
                color = InkDark,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "自动过滤休息中商户，若网络不可用将回退上次缓存",
                color = InkGray,
                fontSize = 12.sp,
            )
        } else {
            Icon(
                imageVector = Icons.Outlined.RestaurantMenu,
                contentDescription = null,
                tint = BrandIcon,
                modifier = Modifier.size(40.dp),
            )
            val title = when {
                hasOpenInScope -> "候选店铺已全部手动排除"
                hasRawShops -> "${currentScope.label}当前暂无营业中餐厅"
                else -> "暂未获取到商户数据"
            }
            val desc = when {
                hasOpenInScope -> "点击下方恢复本范围全部营业商户"
                hasRawShops -> "休息中的餐厅已自动排除，可切换其他范围或稍后刷新"
                else -> errorText ?: "请检查网络连接后重试"
            }
            Text(
                text = title,
                color = InkDark,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = desc,
                color = InkGray,
                fontSize = 13.sp,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.padding(top = 4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (hasOpenInScope) {
                    FilledTonalButton(onClick = onClearExclusions) {
                        Text("恢复全部")
                    }
                } else if (hasRawShops && currentScope != FoodWheelScope.ALL && allOpenCount > 0) {
                    FilledTonalButton(onClick = onSwitchToAll) {
                        Text("看看全量商户 ($allOpenCount)")
                    }
                }
                Button(
                    onClick = onRefresh,
                    colors = ButtonDefaults.buttonColors(containerColor = BrandGreen, contentColor = BrandOnColor),
                ) {
                    Text("重新抓取")
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FoodPoolBottomSheet(
    scopeLabel: String,
    openShops: List<FoodShop>,
    excludedIds: Set<Int>,
    onToggleExclude: (Int) -> Unit,
    onClearExclusions: () -> Unit,
    onDismiss: () -> Unit,
) {
    val activeExcluded = remember(openShops, excludedIds) {
        openShops.count { it.id in excludedIds }
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = SheetColor,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "$scopeLabel · 营业中候选 (${openShops.size - activeExcluded}/${openShops.size})",
                    color = InkDark,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                if (activeExcluded > 0) {
                    TextButton(onClick = onClearExclusions) {
                        Text("恢复全部", color = BrandAccentText, fontSize = 13.sp)
                    }
                }
            }
            Text(
                text = "取消勾选可临时排除不想吃的店，已自动过滤休息中商户",
                color = InkGray,
                style = MaterialTheme.typography.bodySmall,
            )

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(openShops, key = { it.id }) { shop ->
                    val included = shop.id !in excludedIds
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (included) CardWhite else CardWhite.copy(alpha = 0.45f))
                            .liquidPress(
                                pressedScale = 0.985f,
                                haptic = HapticType.TICK,
                                onClick = { onToggleExclude(shop.id) },
                            )
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Checkbox(
                            checked = included,
                            onCheckedChange = { onToggleExclude(shop.id) },
                            colors = CheckboxDefaults.colors(
                                checkedColor = BrandGreen,
                                checkmarkColor = BrandOnColor,
                            ),
                        )
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = shop.title,
                                color = if (included) InkDark else InkGray,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val sub = listOfNotNull(
                                shop.locationBadge,
                                shop.score.takeIf { it.isNotBlank() }?.let { "★$it" },
                                shop.sailed.takeIf { it.isNotBlank() }?.let { "月售$it" },
                            ).joinToString(" · ")
                            Text(
                                text = sub,
                                color = InkGray,
                                fontSize = 11.sp,
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun formatTimestamp(epochMs: Long, includeDate: Boolean): String = runCatching {
    val zdt = Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault())
    (if (includeDate) DATE_TIME_FMT else TIME_FMT).format(zdt)
}.getOrDefault("")
