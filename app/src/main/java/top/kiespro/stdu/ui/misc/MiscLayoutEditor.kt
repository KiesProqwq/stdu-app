package top.kiespro.stdu.ui.misc

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.DirectionsWalk
import androidx.compose.material.icons.automirrored.outlined.EventNote
import androidx.compose.material.icons.outlined.Casino
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.DragHandle
import androidx.compose.material.icons.outlined.DragIndicator
import androidx.compose.material.icons.outlined.LocalActivity
import androidx.compose.material.icons.outlined.LocalLibrary
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.MeetingRoom
import androidx.compose.material.icons.outlined.Newspaper
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material.icons.outlined.School
import androidx.compose.material.icons.outlined.SportsTennis
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import top.kiespro.stdu.data.model.CAMPUS_LONGSHAN
import top.kiespro.stdu.data.model.MiscEntryId
import top.kiespro.stdu.data.model.MiscEntrySection
import top.kiespro.stdu.data.model.MiscLayoutPolicy
import top.kiespro.stdu.ui.glass.AppHaptics
import top.kiespro.stdu.ui.glass.rememberAppHaptics
import top.kiespro.stdu.ui.theme.BrandAccentText
import top.kiespro.stdu.ui.theme.BrandGreen
import top.kiespro.stdu.ui.theme.BrandIcon
import top.kiespro.stdu.ui.theme.BrandOnColor
import top.kiespro.stdu.ui.theme.CardWhite
import top.kiespro.stdu.ui.theme.Hairline
import top.kiespro.stdu.ui.theme.InkDark
import top.kiespro.stdu.ui.theme.InkGray
import top.kiespro.stdu.ui.theme.appBackground
import kotlin.math.abs

internal fun miscEntryIcon(entry: MiscEntryId): ImageVector = when (entry) {
    MiscEntryId.EMPTY_CLASSROOM -> Icons.Outlined.MeetingRoom
    MiscEntryId.GRADES -> Icons.Outlined.School
    MiscEntryId.EXAMS -> Icons.AutoMirrored.Outlined.EventNote
    MiscEntryId.EKTA -> Icons.Outlined.LocalActivity
    MiscEntryId.JWC_INFO -> Icons.Outlined.Newspaper
    MiscEntryId.OUTING -> Icons.AutoMirrored.Outlined.DirectionsWalk
    MiscEntryId.CAMPUS_NET -> Icons.Outlined.Wifi
    MiscEntryId.CAMPUS_MAP -> Icons.Outlined.Map
    MiscEntryId.GYM_BOOKING -> Icons.Outlined.SportsTennis
    MiscEntryId.FOOD_WHEEL -> Icons.Outlined.Casino
    MiscEntryId.LIBRARY -> Icons.Outlined.LocalLibrary
    MiscEntryId.CAMPUS_CARD -> Icons.Outlined.CreditCard
    MiscEntryId.IDENTITY_QR -> Icons.Outlined.QrCode2
}

private fun buildEntriesBySection(
    customEntryOrder: List<String>,
    campusId: String,
): Map<MiscEntrySection, List<MiscEntryId>> =
    MiscEntrySection.entries.associateWith { section ->
        MiscLayoutPolicy.orderedEntriesInSection(section, customEntryOrder)
            .filter { MiscLayoutPolicy.isEligibleForCampus(it, campusId) }
    }

@Composable
fun MiscLayoutEditorPage(
    customSectionOrder: List<String>,
    customEntryOrder: List<String>,
    visibilityOverrides: Map<String, Boolean>,
    campusId: String,
    onBack: () -> Unit,
    onSectionOrderChange: (List<MiscEntrySection>) -> Unit,
    onEntryOrderChange: (Map<MiscEntrySection, List<MiscEntryId>>) -> Unit,
    onToggleVisible: (MiscEntryId, Boolean) -> Unit,
    onReset: () -> Unit,
) {
    val haptics = rememberAppHaptics()
    val density = LocalDensity.current
    val listState = rememberLazyListState()

    var workingSections by remember { mutableStateOf(MiscLayoutPolicy.orderedSections(customSectionOrder)) }
    var workingEntriesBySection by remember(campusId) { mutableStateOf(buildEntriesBySection(customEntryOrder, campusId)) }

    var draggedSection by remember { mutableStateOf<MiscEntrySection?>(null) }
    var draggedSubEntry by remember { mutableStateOf<MiscEntryId?>(null) }
    var sectionFingerContentY by remember { mutableFloatStateOf(0f) }
    var sectionFingerOffset by remember { mutableFloatStateOf(0f) }
    var sectionDragViewportY by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(customSectionOrder) {
        if (draggedSection == null) {
            workingSections = MiscLayoutPolicy.orderedSections(customSectionOrder)
        }
    }
    LaunchedEffect(customEntryOrder, campusId) {
        if (draggedSubEntry == null) {
            workingEntriesBySection = buildEntriesBySection(customEntryOrder, campusId)
        }
    }

    val latestOnSectionOrderChange by rememberUpdatedState(onSectionOrderChange)
    val latestOnEntryOrderChange by rememberUpdatedState(onEntryOrderChange)
    val latestDraggedSubEntry by rememberUpdatedState(draggedSubEntry)

    val hasLocalSectionChange = workingSections != MiscEntrySection.defaultOrder
    val hasLocalEntryChange = MiscEntrySection.entries.any { section ->
        val defaultEligible = MiscLayoutPolicy.defaultEntriesInSection(section)
            .filter { MiscLayoutPolicy.isEligibleForCampus(it, campusId) }
        workingEntriesBySection[section] != defaultEligible
    }
    val hasCustomization = hasLocalSectionChange ||
        hasLocalEntryChange ||
        MiscLayoutPolicy.hasCustomization(customSectionOrder, customEntryOrder, visibilityOverrides)

    val visibleCount = remember(visibilityOverrides, campusId) {
        MiscLayoutPolicy.visibleEntryCount(campusId, visibilityOverrides)
    }
    val eligibleTotalCount = remember(campusId) {
        MiscLayoutPolicy.eligibleEntryCount(campusId)
    }

    fun performSectionSwapIfNeeded() {
        val active = draggedSection ?: return
        val currentIndex = workingSections.indexOf(active)
        if (currentIndex < 0) return
        val visible = listState.layoutInfo.visibleItemsInfo
        val activeInfo = visible.firstOrNull { it.key == active.id } ?: return
        val desiredTop = sectionFingerContentY - sectionFingerOffset
        val draggedCenterY = desiredTop + activeInfo.size / 2f

        val sectionVisible = visible.mapNotNull { info ->
            val id = info.key as? String ?: return@mapNotNull null
            val section = MiscEntrySection.fromId(id) ?: return@mapNotNull null
            val idx = workingSections.indexOf(section)
            if (idx < 0) null else idx to info
        }

        val targetIndex = sectionVisible
            .filter { (idx, info) -> idx > currentIndex && draggedCenterY > info.offset + info.size * 0.5f }
            .maxByOrNull { it.first }?.first
            ?: sectionVisible
                .filter { (idx, info) -> idx < currentIndex && draggedCenterY < info.offset + info.size * 0.5f }
                .minByOrNull { it.first }?.first

        if (targetIndex != null && targetIndex != currentIndex) {
            val firstIdx = listState.firstVisibleItemIndex
            val firstOff = listState.firstVisibleItemScrollOffset
            workingSections = MiscLayoutPolicy.moveItem(workingSections, currentIndex, targetIndex)
            if (firstIdx > 0 && (currentIndex + 1 == firstIdx || targetIndex + 1 == firstIdx)) {
                listState.requestScrollToItem(firstIdx, firstOff)
            }
            haptics.tick()
        }
    }

    // 拖拽大分类接近视口上下边缘时自动滚动
    LaunchedEffect(draggedSection) {
        if (draggedSection == null) return@LaunchedEffect
        val edgePx = with(density) { 56.dp.toPx() }
        val maxStepPx = with(density) { 10.dp.toPx() }
        while (isActive && draggedSection != null) {
            val viewportHeight = listState.layoutInfo.viewportSize.height.toFloat()
            val y = sectionDragViewportY
            val scrollDelta = when {
                viewportHeight <= 0f -> 0f
                y < edgePx -> -maxStepPx * ((edgePx - y) / edgePx).coerceIn(0f, 1f)
                y > viewportHeight - edgePx -> maxStepPx * ((y - (viewportHeight - edgePx)) / edgePx).coerceIn(0f, 1f)
                else -> 0f
            }
            if (scrollDelta != 0f) {
                val scrolled = listState.scrollBy(scrollDelta)
                if (scrolled != 0f) {
                    performSectionSwapIfNeeded()
                }
            }
            delay(16L)
        }
    }

    val sectionHeaderHeightPx = with(density) { 46.dp.toPx() }
    val sectionHandleZonePx = with(density) { 72.dp.toPx() }
    val isLongshan = campusId == CAMPUS_LONGSHAN

    Column(
        Modifier
            .fillMaxSize()
            .background(appBackground())
            .statusBarsPadding(),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { haptics.tap(); onBack() }) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回", tint = InkDark, modifier = Modifier.size(24.dp))
            }
            Text(
                "杂项入口与排序",
                color = InkDark,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                enabled = hasCustomization,
                onClick = {
                    haptics.confirm()
                    workingSections = MiscEntrySection.defaultOrder
                    workingEntriesBySection = buildEntriesBySection(emptyList(), campusId)
                    onReset()
                },
            ) {
                Text(
                    "恢复默认",
                    color = if (hasCustomization) BrandAccentText else InkGray.copy(alpha = 0.45f),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }

        LazyColumn(
            state = listState,
            userScrollEnabled = draggedSection == null && draggedSubEntry == null,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 120.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .pointerInput(Unit) {
                    val touchSlop = viewConfiguration.touchSlop
                    val longPressTimeout = viewConfiguration.longPressTimeoutMillis
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        if (latestDraggedSubEntry != null) return@awaitEachGesture
                        val beforePad = listState.layoutInfo.beforeContentPadding
                        val contentDownY = down.position.y - beforePad
                        val hitInfo = listState.layoutInfo.visibleItemsInfo.firstOrNull { info ->
                            val id = info.key as? String ?: return@firstOrNull false
                            MiscEntrySection.fromId(id) != null &&
                                contentDownY >= info.offset &&
                                contentDownY <= info.offset + sectionHeaderHeightPx
                        } ?: return@awaitEachGesture
                        val section = MiscEntrySection.fromId(hitInfo.key as String) ?: return@awaitEachGesture

                        val startedByHandle = down.position.x <= sectionHandleZonePx
                        var dragStarted = false
                        var startPointerY = down.position.y

                        if (startedByHandle) {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                val change = event.changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                                if (!change.pressed) return@awaitEachGesture
                                val dx = change.position.x - down.position.x
                                val dy = change.position.y - down.position.y
                                if (abs(dx) > touchSlop && abs(dx) > abs(dy)) return@awaitEachGesture
                                if (abs(dy) > touchSlop) {
                                    change.consume()
                                    startPointerY = change.position.y
                                    dragStarted = true
                                    break
                                }
                            }
                        } else {
                            val cancelledEarly = withTimeoutOrNull(longPressTimeout) {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull true
                                    if (!change.pressed) return@withTimeoutOrNull true
                                    val distSq = (change.position - down.position).getDistanceSquared()
                                    if (distSq > touchSlop * touchSlop) return@withTimeoutOrNull true
                                }
                            }
                            if (cancelledEarly == null) {
                                dragStarted = true
                                startPointerY = down.position.y
                            }
                        }

                        if (!dragStarted) return@awaitEachGesture

                        val latestBeforePad = listState.layoutInfo.beforeContentPadding
                        val currentInfo = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == section.id } ?: hitInfo
                        val initialContentY = down.position.y - latestBeforePad
                        sectionFingerOffset = (initialContentY - currentInfo.offset).coerceIn(0f, currentInfo.size.toFloat())
                        sectionDragViewportY = startPointerY
                        sectionFingerContentY = startPointerY - latestBeforePad
                        draggedSection = section
                        if (startedByHandle) haptics.tap() else haptics.confirm()

                        try {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) {
                                    change.consume()
                                    break
                                }
                                change.consume()
                                sectionDragViewportY = change.position.y
                                sectionFingerContentY = change.position.y - listState.layoutInfo.beforeContentPadding
                                performSectionSwapIfNeeded()
                            }
                        } finally {
                            val finalSections = workingSections
                            draggedSection = null
                            latestOnSectionOrderChange(finalSections)
                        }
                    }
                },
        ) {
            item(key = "summary") {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp)
                        .padding(bottom = 2.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "已显示 $visibleCount/$eligibleTotalCount 项 · 大分类与分类内均可拖拽排序",
                        color = BrandAccentText,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = if (isLongshan) {
                            "拖动分类标题左侧「≡」调整大分类顺序，拖动子项左侧「⋮⋮」调整分类内顺序；右侧开关控制显隐。"
                        } else {
                            "拖动「≡」调大分类顺序、拖动「⋮⋮」调分类内顺序；当前本部校区默认隐藏龙山专属入口，可在此手动开启。"
                        },
                        color = InkGray,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                    )
                }
            }

            items(workingSections, key = { it.id }) { section ->
                val isDraggingSection = draggedSection == section
                val sectionEntries = workingEntriesBySection[section]
                    ?: MiscLayoutPolicy.defaultEntriesInSection(section)
                        .filter { MiscLayoutPolicy.isEligibleForCampus(it, campusId) }
                val visibleInSection = sectionEntries.count {
                    MiscLayoutPolicy.isVisible(it, campusId, visibilityOverrides)
                }
                val scale by animateFloatAsState(
                    targetValue = if (isDraggingSection) 1.02f else 1f,
                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                    label = "section-drag-scale",
                )
                val elevationPx by animateFloatAsState(
                    targetValue = if (isDraggingSection) with(density) { 10.dp.toPx() } else 0f,
                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                    label = "section-drag-elevation",
                )
                val cardShape = RoundedCornerShape(16.dp)

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .zIndex(if (isDraggingSection) 2f else 0f)
                        .animateItem(
                            placementSpec = if (isDraggingSection) {
                                null
                            } else {
                                spring(
                                    stiffness = Spring.StiffnessMediumLow,
                                    visibilityThreshold = IntOffset.VisibilityThreshold,
                                )
                            },
                        )
                        .graphicsLayer {
                            translationY = if (isDraggingSection) {
                                val info = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == section.id }
                                if (info != null) (sectionFingerContentY - sectionFingerOffset) - info.offset.toFloat() else 0f
                            } else {
                                0f
                            }
                            scaleX = scale
                            scaleY = scale
                            shadowElevation = elevationPx
                            shape = cardShape
                            clip = false
                        }
                        .clip(cardShape)
                        .background(CardWhite)
                        .border(
                            border = BorderStroke(
                                width = if (isDraggingSection) 1.dp else 0.dp,
                                color = if (isDraggingSection) BrandAccentText.copy(alpha = 0.45f) else Color.Transparent,
                            ),
                            shape = cardShape,
                        ),
                ) {
                    // 大分类标题栏：拖住左侧 ≡ 或长按标题栏拖拽整组大分类
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 44.dp)
                            .background(
                                if (isDraggingSection) BrandAccentText.copy(alpha = 0.08f)
                                else InkGray.copy(alpha = 0.05f),
                            )
                            .padding(start = 6.dp, end = 14.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier.size(width = 38.dp, height = 36.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Outlined.DragHandle,
                                contentDescription = "拖拽调整大分类顺序",
                                tint = if (isDraggingSection) BrandAccentText else InkGray,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        Text(
                            text = section.title,
                            color = if (visibleInSection > 0) InkDark else InkGray,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = if (visibleInSection == 0) "整组已隐藏" else "$visibleInSection/${sectionEntries.size}",
                            color = InkGray,
                            fontSize = 11.sp,
                        )
                    }

                    HorizontalDivider(thickness = 0.5.dp, color = Hairline)

                    SectionSubEntriesColumn(
                        section = section,
                        entries = sectionEntries,
                        campusId = campusId,
                        isLongshan = isLongshan,
                        visibilityOverrides = visibilityOverrides,
                        activeSubEntry = draggedSubEntry,
                        sectionDragActive = draggedSection != null,
                        haptics = haptics,
                        onDragActiveChange = { draggedSubEntry = it },
                        onReorderInSection = { nextEntries ->
                            workingEntriesBySection = workingEntriesBySection + (section to nextEntries)
                        },
                        onCommitOrder = {
                            latestOnEntryOrderChange(workingEntriesBySection)
                        },
                        onToggleVisible = onToggleVisible,
                    )
                }
            }
        }
    }
}

@Composable
private fun SectionSubEntriesColumn(
    section: MiscEntrySection,
    entries: List<MiscEntryId>,
    campusId: String,
    isLongshan: Boolean,
    visibilityOverrides: Map<String, Boolean>,
    activeSubEntry: MiscEntryId?,
    sectionDragActive: Boolean,
    haptics: AppHaptics,
    onDragActiveChange: (MiscEntryId?) -> Unit,
    onReorderInSection: (List<MiscEntryId>) -> Unit,
    onCommitOrder: () -> Unit,
    onToggleVisible: (MiscEntryId, Boolean) -> Unit,
) {
    val density = LocalDensity.current
    val canReorderSub = entries.size > 1
    val defaultRowHeightPx = with(density) { 54.dp.toPx() }
    val subHandleZonePx = with(density) { 52.dp.toPx() }
    val subSwitchZonePx = with(density) { 74.dp.toPx() }

    val rowHeights = remember(section) { HashMap<MiscEntryId, Float>() }
    var colHeightPx by remember(section) { mutableFloatStateOf(0f) }
    var subFingerY by remember(section) { mutableFloatStateOf(0f) }
    var subFingerOffset by remember(section) { mutableFloatStateOf(0f) }

    val latestEntries by rememberUpdatedState(entries)
    val latestSectionDragActive by rememberUpdatedState(sectionDragActive)
    val latestOnReorder by rememberUpdatedState(onReorderInSection)
    val latestOnCommit by rememberUpdatedState(onCommitOrder)

    fun rowHeightOf(entry: MiscEntryId): Float = rowHeights[entry] ?: defaultRowHeightPx

    fun rowTopOf(list: List<MiscEntryId>, targetIndex: Int): Float {
        var y = 0f
        for (i in 0 until targetIndex) {
            y += rowHeightOf(list[i])
        }
        return y
    }

    val dragModifier = if (!canReorderSub) {
        Modifier
    } else {
        Modifier.pointerInput(section) {
            val touchSlop = viewConfiguration.touchSlop
            val longPressTimeout = viewConfiguration.longPressTimeoutMillis
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                if (latestSectionDragActive) return@awaitEachGesture
                if (down.position.x >= size.width - subSwitchZonePx) return@awaitEachGesture

                val snapshot = latestEntries
                var hitIndex = -1
                var hitTop = 0f
                var hitHeight = 0f
                var cursorY = 0f
                for (i in snapshot.indices) {
                    val h = rowHeightOf(snapshot[i])
                    if (down.position.y >= cursorY && down.position.y <= cursorY + h) {
                        hitIndex = i
                        hitTop = cursorY
                        hitHeight = h
                        break
                    }
                    cursorY += h
                }
                if (hitIndex < 0) return@awaitEachGesture
                val entry = snapshot[hitIndex]

                val startedByHandle = down.position.x <= subHandleZonePx
                var dragStarted = false
                var startPointerY = down.position.y

                if (startedByHandle) {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                        if (!change.pressed) return@awaitEachGesture
                        val dx = change.position.x - down.position.x
                        val dy = change.position.y - down.position.y
                        if (abs(dx) > touchSlop && abs(dx) > abs(dy)) return@awaitEachGesture
                        if (abs(dy) > touchSlop) {
                            change.consume()
                            startPointerY = change.position.y
                            dragStarted = true
                            break
                        }
                    }
                } else {
                    val cancelledEarly = withTimeoutOrNull(longPressTimeout) {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val change = event.changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull true
                            if (!change.pressed) return@withTimeoutOrNull true
                            val distSq = (change.position - down.position).getDistanceSquared()
                            if (distSq > touchSlop * touchSlop) return@withTimeoutOrNull true
                        }
                    }
                    if (cancelledEarly == null) {
                        dragStarted = true
                        startPointerY = down.position.y
                    }
                }

                if (!dragStarted) return@awaitEachGesture

                subFingerOffset = (down.position.y - hitTop).coerceIn(0f, hitHeight)
                subFingerY = startPointerY
                onDragActiveChange(entry)
                if (startedByHandle) haptics.tap() else haptics.confirm()

                try {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            change.consume()
                            break
                        }
                        change.consume()
                        subFingerY = change.position.y

                        val curList = latestEntries
                        val curIdx = curList.indexOf(entry)
                        if (curIdx >= 0) {
                            val curH = rowHeightOf(entry)
                            val maxTop = (colHeightPx - curH).coerceAtLeast(0f)
                            val desiredTop = (subFingerY - subFingerOffset).coerceIn(0f, maxTop)
                            val centerY = desiredTop + curH * 0.5f

                            var targetIdx = curIdx
                            var scanY = 0f
                            for (i in curList.indices) {
                                val h = rowHeightOf(curList[i])
                                val mid = scanY + h * 0.5f
                                if (i > curIdx && centerY > mid) {
                                    targetIdx = i
                                } else if (i < curIdx && centerY < mid && targetIdx == curIdx) {
                                    targetIdx = i
                                    break
                                }
                                scanY += h
                            }
                            if (targetIdx != curIdx) {
                                latestOnReorder(MiscLayoutPolicy.moveItem(curList, curIdx, targetIdx))
                                haptics.tick()
                            }
                        }
                    }
                } finally {
                    onDragActiveChange(null)
                    latestOnCommit()
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .onSizeChanged { colHeightPx = it.height.toFloat() }
            .then(dragModifier),
    ) {
        entries.forEachIndexed { index, entry ->
            key(entry.id) {
                val isDragging = activeSubEntry == entry
                val visible = MiscLayoutPolicy.isVisible(entry, campusId, visibilityOverrides)

                val shiftAnim = remember(entry) { Animatable(0f) }
                var lastIndex by remember(entry) { mutableIntStateOf(index) }
                LaunchedEffect(index) {
                    if (index != lastIndex && !isDragging) {
                        val delta = (lastIndex - index) * rowHeightOf(entry)
                        shiftAnim.snapTo(shiftAnim.value + delta)
                        shiftAnim.animateTo(0f, spring(stiffness = Spring.StiffnessMediumLow))
                    }
                    lastIndex = index
                }

                val subScale by animateFloatAsState(
                    targetValue = if (isDragging) 1.02f else 1f,
                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                    label = "sub-drag-scale",
                )
                val subElevation by animateFloatAsState(
                    targetValue = if (isDragging) with(density) { 6.dp.toPx() } else 0f,
                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                    label = "sub-drag-elevation",
                )

                val statusText = when {
                    entry.longshanOnlyByDefault && !isLongshan && !visible -> "本部默认隐藏"
                    entry.longshanOnlyByDefault && !isLongshan && visible -> "本部默认隐藏（已手动开启）"
                    !visible -> "已隐藏"
                    else -> null
                }
                val alpha = if (visible) 1f else 0.48f

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .zIndex(if (isDragging) 1f else 0f)
                        .onSizeChanged { rowHeights[entry] = it.height.toFloat() }
                        .graphicsLayer {
                            translationY = if (isDragging) {
                                val curList = latestEntries
                                val curIdx = curList.indexOf(entry)
                                if (curIdx >= 0) {
                                    val curH = rowHeightOf(entry)
                                    val maxTop = (colHeightPx - curH).coerceAtLeast(0f)
                                    val desiredTop = (subFingerY - subFingerOffset).coerceIn(0f, maxTop)
                                    desiredTop - rowTopOf(curList, curIdx)
                                } else {
                                    0f
                                }
                            } else {
                                shiftAnim.value
                            }
                            scaleX = subScale
                            scaleY = subScale
                            shadowElevation = subElevation
                            shape = RoundedCornerShape(10.dp)
                            clip = false
                        }
                        .background(if (isDragging) CardWhite else Color.Transparent),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                            .padding(
                                start = if (canReorderSub) 6.dp else 14.dp,
                                end = 14.dp,
                                top = 4.dp,
                                bottom = 4.dp,
                            ),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (canReorderSub) {
                            Box(
                                Modifier.size(width = 36.dp, height = 40.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    Icons.Outlined.DragIndicator,
                                    contentDescription = "拖拽调整分类内顺序",
                                    tint = if (isDragging) BrandAccentText else InkGray.copy(alpha = 0.65f),
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                        Icon(
                            miscEntryIcon(entry),
                            contentDescription = null,
                            tint = BrandIcon.copy(alpha = alpha),
                            modifier = Modifier.size(21.dp),
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = entry.title,
                                color = InkDark.copy(alpha = alpha),
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                            )
                            if (statusText != null) {
                                Text(
                                    text = statusText,
                                    color = InkGray.copy(alpha = if (visible) 0.9f else 0.72f),
                                    fontSize = 11.sp,
                                    modifier = Modifier.padding(top = 2.dp),
                                )
                            }
                        }
                        Switch(
                            checked = visible,
                            onCheckedChange = { checked ->
                                haptics.confirm()
                                onToggleVisible(entry, checked)
                            },
                            colors = SwitchDefaults.colors(
                                checkedTrackColor = BrandGreen,
                                checkedThumbColor = BrandOnColor,
                            ),
                        )
                    }
                    if (index < entries.lastIndex && !isDragging) {
                        HorizontalDivider(
                            Modifier.padding(start = if (canReorderSub) 48.dp else 46.dp),
                            thickness = 0.5.dp,
                            color = Hairline,
                        )
                    }
                }
            }
        }
    }
}
