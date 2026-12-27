package top.kiespro.stdu.ui.campusmap

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import top.kiespro.stdu.data.campusmap.*
import top.kiespro.stdu.ui.adaptive.AdaptivePair
import top.kiespro.stdu.ui.glass.rememberAppHaptics
import top.kiespro.stdu.ui.navigation.LocalPageActive
import top.kiespro.stdu.ui.theme.*
import kotlin.math.ceil
import kotlin.math.roundToInt

private enum class MapSheetMode { DETAIL, ROUTE }

@Composable
internal fun ClassroomDirections(place: String, campus: String, building: String = "") {
    val target = remember(place, campus, building) { classroomTarget(place, campus, building) } ?: return
    var show by rememberSaveable(target) { mutableStateOf(false) }
    TextButton(onClick = { show = true }) {
        Icon(Icons.Outlined.Map, null, tint = BrandIcon, modifier = Modifier.size(19.dp))
        Spacer(Modifier.width(7.dp))
        Text("去教室", color = BrandAccentText)
    }
    if (show) {
        Dialog(onDismissRequest = { show = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            CampusMapPanel(target.campus, target.room, onBack = { show = false })
        }
    }
}

@Composable
internal fun MapDialog(title: String, close: () -> Unit, content: @Composable () -> Unit) {
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(appBackground()).safeDrawingPadding()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = close) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回", tint = InkDark)
                }
                Text(title, color = InkDark, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            }
            content()
        }
    }
}

@Composable
internal fun CampusMapPanel(
    defaultCampus: MapCampus,
    initialRoom: String? = null,
    onBack: (() -> Unit)? = null,
) {
    var campus by rememberSaveable(defaultCampus, initialRoom) { mutableStateOf(defaultCampus) }
    var view3d by rememberSaveable(defaultCampus, initialRoom) { mutableStateOf(false) }
    var quality by rememberSaveable { mutableStateOf(MapQuality.HD) }
    var timeMode by rememberSaveable { mutableStateOf(MapTimeMode.AUTO) }
    var environment by rememberSaveable { mutableStateOf(true) }
    val context = LocalContext.current.applicationContext
    val haptics = rememberAppHaptics()

    Column(
        Modifier.fillMaxSize().background(appBackground()).safeDrawingPadding()
            .padding(bottom = if (initialRoom == null) 80.dp else 0.dp),
    ) {
        key(campus, initialRoom) {
            var router by remember { mutableStateOf<CampusRouter?>(null) }
            var failed by remember { mutableStateOf(false) }
            var attempt by remember { mutableIntStateOf(0) }
            LaunchedEffect(attempt) {
                failed = false
                try {
                    router = CampusMapRepository.load(context, campus)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    failed = true
                }
            }
            val active = router
            val switchCampus: (MapCampus) -> Unit = { next ->
                if (next != campus) {
                    haptics.tick()
                    campus = next
                }
            }
            if (active == null) {
                MapHeader(campus, onBack, switchCampus, null)
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    if (failed) TextButton(onClick = { attempt++ }) { Text("离线地图加载失败，点此重试", color = BrandAccentText) }
                    else CircularProgressIndicator(color = BrandIcon)
                }
            } else {
                HybridMapContent(
                    campus = campus,
                    router = active,
                    query = initialRoom.takeIf { campus == defaultCampus },
                    view3d = view3d,
                    setView3d = { view3d = it },
                    quality = quality,
                    setQuality = { quality = it },
                    timeMode = timeMode,
                    setTimeMode = { timeMode = it },
                    environment = environment,
                    setEnvironment = { environment = it },
                    onBack = onBack,
                    switchCampus = switchCampus,
                )
            }
        }
    }
}

@Composable
private fun MapHeader(
    campus: MapCampus,
    back: (() -> Unit)?,
    switch: (MapCampus) -> Unit,
    share: (() -> Unit)?,
) {
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(start = if (back == null) 16.dp else 4.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (back != null) IconButton(onClick = back) {
            Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回", tint = InkDark)
        }
        Text("校园地图", color = InkDark, fontSize = 21.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        Box {
            TextButton(onClick = { menu = true }) {
                Text(campus.title, color = BrandAccentText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Icon(Icons.Outlined.ExpandMore, "切换校区", tint = BrandIcon, modifier = Modifier.size(19.dp))
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = CardWhite) {
                MapCampus.entries.forEach { item ->
                    DropdownMenuItem(
                        text = {
                            Text(
                                item.title,
                                color = if (item == campus) BrandAccentText else InkDark,
                                fontWeight = if (item == campus) FontWeight.SemiBold else FontWeight.Normal,
                            )
                        },
                        onClick = { menu = false; switch(item) },
                    )
                }
            }
        }
        if (share != null) IconButton(onClick = share) { Icon(Icons.Outlined.Share, "分享地图链接", tint = BrandIcon) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HybridMapContent(
    campus: MapCampus,
    router: CampusRouter,
    query: String?,
    view3d: Boolean,
    setView3d: (Boolean) -> Unit,
    quality: MapQuality,
    setQuality: (MapQuality) -> Unit,
    timeMode: MapTimeMode,
    setTimeMode: (MapTimeMode) -> Unit,
    environment: Boolean,
    setEnvironment: (Boolean) -> Unit,
    onBack: (() -> Unit)?,
    switchCampus: (MapCampus) -> Unit,
) {
    val context = LocalContext.current
    val haptics = rememberAppHaptics()
    val data = router.data
    val defaultBuilding = remember(data) { data.buildings.keys.first() }
    val initial = remember(query) { router.room(query) }

    var fromId by rememberSaveable { mutableStateOf<String?>(null) }
    var toId by rememberSaveable { mutableStateOf(initial?.id) }
    var previewId by rememberSaveable { mutableStateOf<String?>(null) }
    var building by rememberSaveable {
        mutableStateOf(initial?.building ?: query?.take(1)?.takeIf { it in data.buildings } ?: defaultBuilding)
    }
    var overview3d by rememberSaveable { mutableStateOf(initial == null) }
    var floorLevel by rememberSaveable { mutableIntStateOf(initial?.level ?: 1) }
    var wing by rememberSaveable { mutableStateOf(initial?.planWing()) }
    var mode by rememberSaveable { mutableStateOf(RouteMode.FASTEST) }
    var signs by rememberSaveable { mutableStateOf(!router.isLongshan) }
    var explode by rememberSaveable { mutableFloatStateOf(0f) }
    var sheetMode by rememberSaveable { mutableStateOf(if (initial != null) MapSheetMode.ROUTE else MapSheetMode.DETAIL) }
    var sheetExpanded by rememberSaveable { mutableStateOf(initial != null) }
    var fullscreen by rememberSaveable { mutableStateOf(false) }
    var pickerTarget by rememberSaveable { mutableStateOf<String?>(null) }
    var showDisplaySheet by remember { mutableStateOf(false) }
    var feedback by rememberSaveable {
        mutableStateOf(if (query != null && initial == null) "地图暂未收录该房号，请手动选择附近地点" else "")
    }

    var legacyWebUi by remember(view3d, campus) { mutableStateOf(false) }
    var solarPhase by remember { mutableStateOf("day") }
    var statusMessage by remember { mutableStateOf("") }
    var statusLoading by remember { mutableStateOf(false) }
    var webShareUrl by remember(view3d, campus) { mutableStateOf<String?>(null) }
    var fitId by remember { mutableIntStateOf(0) }
    var zoomRequest by remember { mutableStateOf<Pair<Int, Float>?>(null) }

    val from = router.get(fromId)
    val to = router.get(toId)
    val preview = router.get(previewId)
    val route = remember(from, to, mode, signs) {
        if (from != null && to != null) router.route(from.id, to.id, mode, signs) else null
    }
    var selectedStep by remember(route) { mutableStateOf<MapStep?>(null) }
    val bridge = remember(campus) { MapBridgeController() }

    val safeBuilding = building.takeIf { it in data.buildings } ?: defaultBuilding
    val floorCount = data.buildings.getValue(safeBuilding).count
    val planFloorLevel = floorLevel.coerceIn(1, floorCount)
    val activePlanFloor = "$safeBuilding-F$planFloorLevel"
    val active3dBuilding = if (overview3d) "all" else safeBuilding
    val showNativeOverlay = !view3d || !legacyWebUi

    val dark = IsDark
    val accentHex = remember(BrandGreen) { formatHexColor(BrandGreen.toArgb()).drop(1) }

    val publicShareLink = remember(campus, view3d, active3dBuilding, floorLevel, activePlanFloor, fromId, toId, mode, signs, quality, timeMode, environment, explode, webShareUrl) {
        webShareUrl ?: CampusMapRepository.shareLink(
            CampusMapRepository.webCanvasUrl(
                campus = campus,
                building = if (view3d) active3dBuilding else safeBuilding,
                floor = if (view3d) floorLevel else planFloorLevel,
                from = fromId,
                to = toId,
                mode = mode,
                signs = signs,
                quality = quality.key,
                time = timeMode.key,
                environment = environment,
                theme = if (dark) "dark" else "light",
                accentHex = accentHex,
                explode = explode,
            ),
        ) ?: CampusMapRepository.webUrl(campus, activePlanFloor, fromId, toId, mode, signs, false)
    }

    // Compute WebView entry URL once per (campus, view3d) activation; all live interactions flow over JS bridge.
    val webEntryUrl = remember(campus, view3d) {
        if (!view3d) "" else CampusMapRepository.webCanvasUrl(
            campus = campus,
            building = if (overview3d && route == null && preview == null) {
                if (router.isLongshan) "T" else "all"
            } else safeBuilding,
            floor = if (overview3d && route == null && preview == null) 0 else floorLevel,
            from = fromId,
            to = toId,
            mode = mode,
            signs = signs,
            quality = quality.key,
            time = timeMode.key,
            environment = environment,
            theme = if (dark) "dark" else "light",
            accentHex = accentHex,
            explode = explode,
        )
    }

    // Keep live theme synchronized without reloading WebView.
    LaunchedEffect(view3d, dark, accentHex) {
        if (view3d && !legacyWebUi) bridge.setTheme(dark, accentHex)
    }

    // Sync route changes to 3D engine without reloading WebView.
    val initialRouteKey = remember(campus, view3d) { listOf(fromId, toId, mode.key, signs).joinToString("|") }
    var lastSyncedRouteKey by remember(campus, view3d) { mutableStateOf(initialRouteKey) }
    LaunchedEffect(view3d, legacyWebUi, fromId, toId, mode, signs) {
        if (!view3d || legacyWebUi) return@LaunchedEffect
        val key = listOf(fromId, toId, mode.key, signs).joinToString("|")
        if (key == lastSyncedRouteKey) return@LaunchedEffect
        lastSyncedRouteKey = key
        if (fromId != null && toId != null) {
            bridge.showRoute(fromId!!, toId!!, mode, signs)
        } else {
            bridge.clearRoute()
        }
    }

    // Keep 2D floor synced when a new route is calculated.
    LaunchedEffect(route) {
        if (route != null) {
            wing = null
            previewId = null
            overview3d = false
            sheetMode = MapSheetMode.ROUTE
            sheetExpanded = false
            if (route.path.none { it.f == activePlanFloor }) {
                val first = route.path.first()
                building = first.building
                floorLevel = first.level
            }
        }
    }

    val showFloorRail = showNativeOverlay && (!view3d || !overview3d)
    val showExplodePill = showNativeOverlay && view3d && !overview3d && floorLevel == 0 && (explode > 0f || route != null)

    // Keep 3D camera framing & tag collision aware of native Compose floating chrome.
    LaunchedEffect(view3d, legacyWebUi, fullscreen, showFloorRail, showExplodePill) {
        if (!view3d || legacyWebUi) return@LaunchedEffect
        bridge.setInsets(
            top = if (fullscreen) 70 else 112,
            bottom = if (showExplodePill) 66 else 22,
            left = if (showFloorRail) 62 else 16,
            right = 62,
        )
    }

    fun selectBuildingOrWing(targetBuilding: String, targetWing: String? = null) {
        haptics.tick()
        previewId = null
        selectedStep = null
        feedback = ""
        if (targetBuilding == "all") {
            if (view3d) {
                overview3d = true
                wing = null
                floorLevel = 0
                explode = 0f
                bridge.setBuilding("all")
            } else {
                overview3d = false
                wing = null
                fitId++
            }
            return
        }
        overview3d = false
        building = targetBuilding
        wing = targetWing
        if (view3d) {
            floorLevel = 0
            explode = 0f
            if (targetWing != null) bridge.focusWing(targetWing)
            else bridge.setBuilding(targetBuilding, null)
        } else {
            floorLevel = floorLevel.coerceIn(1, data.buildings.getValue(targetBuilding).count)
            fitId++
        }
    }

    fun selectFloor(lv: Int) {
        haptics.tick()
        previewId = null
        selectedStep = null
        wing = null
        overview3d = false
        floorLevel = lv
        explode = 0f
        if (view3d) {
            if (lv == 0 && route != null) bridge.fitRoute()
            else bridge.setFloor(lv, safeBuilding)
        } else {
            fitId++
        }
    }

    fun focusPreviewPlace(n: MapNode) {
        haptics.tap()
        previewId = n.id
        selectedStep = null
        overview3d = false
        building = n.building
        floorLevel = n.level
        wing = n.planWing()
        explode = 0f
        fullscreen = false
        sheetMode = MapSheetMode.DETAIL
        feedback = ""
        if (view3d) bridge.focusRoom(n.id) else fitId++
    }

    fun pickRouteEndpoint(n: MapNode, isStart: Boolean) {
        haptics.tap()
        if (isStart) fromId = n.id else toId = n.id
        previewId = null
        selectedStep = null
        overview3d = false
        val anchorNode = if (!isStart && from != null) from else n
        building = anchorNode.building
        floorLevel = anchorNode.level
        wing = anchorNode.planWing()
        sheetMode = MapSheetMode.ROUTE
        sheetExpanded = (if (isStart) toId else fromId) == null
        pickerTarget = null
        feedback = ""
        if (!view3d) fitId++
    }

    fun clearNavigation() {
        haptics.tap()
        fromId = null
        toId = null
        previewId = null
        selectedStep = null
        explode = 0f
        feedback = ""
        sheetExpanded = false
        sheetMode = MapSheetMode.DETAIL
        if (view3d) bridge.clearRoute() else fitId++
    }

    fun locateStep(step: MapStep?) {
        haptics.tick()
        selectedStep = step
        wing = null
        overview3d = false
        if (step == null) {
            route?.path?.firstOrNull()?.let {
                building = it.building
                if (!view3d) floorLevel = it.level
            }
            if (view3d) bridge.fitRoute() else fitId++
        } else {
            building = step.floor.substringBefore("-")
            floorLevel = step.floor.substringAfter("-F").toIntOrNull() ?: 1
            sheetExpanded = false
            if (view3d) bridge.focusStep(step.floor, step.anchor.id) else fitId++
        }
    }

    // Layered BackHandler: dismiss sheets/fullscreen/preview cleanly before exiting map.
    val interceptBack = LocalPageActive.current && (showDisplaySheet || fullscreen || previewId != null || (sheetMode == MapSheetMode.ROUTE && sheetExpanded && route != null))
    BackHandler(enabled = interceptBack) {
        when {
            showDisplaySheet -> showDisplaySheet = false
            fullscreen -> fullscreen = false
            sheetMode == MapSheetMode.ROUTE && sheetExpanded && route != null -> sheetExpanded = false
            previewId != null -> {
                previewId = null
                if (view3d) bridge.setFloor(floorLevel, safeBuilding) else fitId++
            }
        }
    }

    // 1. Native Top Bar
    MapHeader(campus, onBack, switchCampus) {
        haptics.tap()
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, publicShareLink)
        }
        context.startActivity(Intent.createChooser(send, "分享地图"))
    }

    // 2. Unified Hybrid Map Stage + Docked Native Bottom Sheet
    Column(Modifier.fillMaxSize()) {
        Box(
            Modifier.fillMaxWidth()
                .weight(1f)
                .padding(horizontal = if (fullscreen) 0.dp else 12.dp)
                .clip(RoundedCornerShape(if (fullscreen) 0.dp else 22.dp))
                .background(if (dark) Color(0xFF10131A) else Color(0xFFE9EFF7)),
        ) {
            // Layer A: Offline 2D Compose Canvas OR Online Web 3D Canvas
            if (view3d) {
                MapWebView(
                    url = webEntryUrl,
                    controller = bridge,
                    onEvent = { event ->
                        when (event) {
                            is MapWebEvent.Ready -> {
                                legacyWebUi = false
                                solarPhase = event.phase
                                setQuality(event.quality)
                                setTimeMode(event.time)
                                setEnvironment(event.environment)
                                explode = event.explode
                                overview3d = event.building == "all"
                                if (event.building != "all" && event.building in data.buildings) building = event.building
                                floorLevel = event.floor
                                wing = event.wing.ifEmpty { null }
                                event.shareUrl?.let { webShareUrl = it }
                            }
                            is MapWebEvent.State -> {
                                solarPhase = event.phase
                                if (event.quality != quality) setQuality(event.quality)
                                if (event.environment != environment) setEnvironment(event.environment)
                                explode = event.explode
                                overview3d = event.building == "all"
                                if (event.building != "all" && event.building in data.buildings) building = event.building
                                floorLevel = event.floor
                                wing = event.wing.ifEmpty { null }
                                event.shareUrl?.let { webShareUrl = it }
                            }
                            is MapWebEvent.BuildingTap -> {
                                haptics.tap()
                                previewId = null
                                selectedStep = null
                                fullscreen = false
                                sheetMode = MapSheetMode.DETAIL
                                overview3d = event.building == "all"
                                if (event.building != "all" && event.building in data.buildings) building = event.building
                                wing = event.wing.ifEmpty { null }
                                floorLevel = 0
                            }
                            is MapWebEvent.RoomTap -> {
                                val node = router.get(event.nodeId) ?: return@MapWebView
                                haptics.tap()
                                previewId = node.id
                                overview3d = false
                                building = node.building
                                floorLevel = node.level
                                wing = node.planWing()
                                fullscreen = false
                                sheetMode = MapSheetMode.DETAIL
                            }
                            is MapWebEvent.Phase -> solarPhase = event.phase
                            is MapWebEvent.Status -> {
                                statusLoading = event.loading
                                statusMessage = event.message
                            }
                            is MapWebEvent.WebGlFallback -> {
                                haptics.reject()
                                statusLoading = false
                                statusMessage = ""
                                feedback = "三维视图暂不可用，已切换为离线 2D 平面图"
                                setView3d(false)
                            }
                        }
                    },
                    onLegacyDetected = { legacy -> legacyWebUi = legacy },
                    onLink = { webShareUrl = it },
                    onPlan = { url ->
                        router.readMapLink(url, campus)?.let { selected ->
                            fromId = selected.from
                            toId = selected.to
                            mode = selected.mode
                            signs = selected.signs
                            building = selected.floor.substringBefore("-")
                            floorLevel = selected.floor.substringAfter("-F").toIntOrNull() ?: 1
                            wing = listOfNotNull(router.get(fromId), router.get(toId)).firstOrNull { it.f == selected.floor }?.planWing()
                            overview3d = false
                            feedback = ""
                        }
                        setView3d(false)
                    },
                    close = { setView3d(false) },
                )
            } else {
                FloorPlan(
                    data = data,
                    floor = activePlanFloor,
                    route = route,
                    from = from,
                    to = to,
                    wing = wing,
                    fillStage = true,
                    focusNode = preview,
                    anchor = selectedStep?.anchor,
                    fitId = fitId,
                    zoomRequest = zoomRequest,
                    safePadding = PaddingValues(
                        top = if (fullscreen) 66.dp else 106.dp,
                        bottom = 14.dp,
                        start = 58.dp,
                        end = 56.dp,
                    ),
                    select = { n ->
                        if (sheetMode == MapSheetMode.ROUTE) {
                            if (from == null && to != n) pickRouteEndpoint(n, true)
                            else pickRouteEndpoint(n, false)
                        } else {
                            focusPreviewPlace(n)
                        }
                    },
                )
            }

            // Layer B: Floating Top Search Bar + 2D/3D Switch + Building Chips (Native Compose)
            if (showNativeOverlay) {
                Column(
                    Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(horizontal = 10.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FloatingSearchAndModeBar(
                        queryHint = when {
                            route != null -> "${from?.name.orEmpty()} → ${to?.name.orEmpty()}"
                            preview != null -> router.title(preview)
                            else -> "搜索教室、楼栋或设施"
                        },
                        hasActiveText = route != null || preview != null,
                        view3d = view3d,
                        onSearchClick = {
                            haptics.tap()
                            pickerTarget = "browse"
                        },
                        onSelectMode = { target3d ->
                            if (target3d != view3d) {
                                haptics.tick()
                                statusLoading = false
                                statusMessage = ""
                                if (!target3d) {
                                    overview3d = false
                                    floorLevel = floorLevel.coerceIn(1, floorCount)
                                }
                                setView3d(target3d)
                            }
                        },
                    )

                    AnimatedVisibility(visible = !fullscreen && route == null, enter = fadeIn(), exit = fadeOut()) {
                        BuildingChipStrip(
                            router = router,
                            view3d = view3d,
                            overview3d = overview3d,
                            building = safeBuilding,
                            wing = wing,
                            onSelect = ::selectBuildingOrWing,
                        )
                    }
                }
            }

            // Layer C: Left Floating Floor Rail (Native Compose)
            androidx.compose.animation.AnimatedVisibility(
                visible = showFloorRail,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.CenterStart).padding(start = 10.dp, top = 46.dp),
            ) {
                FloatingFloorRail(
                    floorCount = floorCount,
                    selectedLevel = if (view3d) floorLevel else planFloorLevel,
                    includeWhole = view3d,
                    routeLevels = remember(route, safeBuilding) {
                        route?.path.orEmpty().filter { it.building == safeBuilding }.mapTo(mutableSetOf()) { it.level }
                    },
                    onSelect = ::selectFloor,
                )
            }

            // Layer D: Right Floating Tool Column (◈ Display, ◎ Reset/Fit, ⛶ Fullscreen, + 2D Zoom)
            if (showNativeOverlay) {
                Column(
                    Modifier.align(Alignment.BottomEnd).padding(end = 10.dp, bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (!view3d) {
                        MapToolButton(Icons.Outlined.Add, "放大") {
                            haptics.tap()
                            zoomRequest = ((zoomRequest?.first ?: 0) + 1) to 1.38f
                        }
                        MapToolButton(Icons.Outlined.Remove, "缩小") {
                            haptics.tap()
                            zoomRequest = ((zoomRequest?.first ?: 0) + 1) to 0.72f
                        }
                    } else {
                        MapToolButton(Icons.Outlined.Layers, "地图显示设置") {
                            haptics.tap()
                            showDisplaySheet = true
                        }
                    }
                    MapToolButton(Icons.Outlined.MyLocation, if (route != null) "路线总览" else "复位视角") {
                        haptics.tap()
                        if (route != null) locateStep(null)
                        else if (view3d) bridge.resetCamera()
                        else fitId++
                    }
                    MapToolButton(
                        if (fullscreen) Icons.Outlined.FullscreenExit else Icons.Outlined.Fullscreen,
                        if (fullscreen) "退出全屏" else "展开地图",
                    ) {
                        haptics.tick()
                        fullscreen = !fullscreen
                    }
                }
            }

            // Layer E: Floating 3D Status Pill & Explode Slider
            Column(
                Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp, start = 62.dp, end = 62.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                AnimatedVisibility(visible = showNativeOverlay && view3d && statusMessage.isNotBlank(), enter = fadeIn(), exit = fadeOut()) {
                    Row(
                        Modifier.shadow(4.dp, RoundedCornerShape(14.dp))
                            .background(CardWhite.copy(alpha = 0.94f), RoundedCornerShape(14.dp))
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (statusLoading) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = BrandIcon)
                        Text(statusMessage, color = InkDark, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                AnimatedVisibility(visible = showExplodePill, enter = fadeIn(), exit = fadeOut()) {
                    val maxExplode = if (router.isLongshan) 14f else 10f
                    Row(
                        Modifier.shadow(4.dp, RoundedCornerShape(14.dp))
                            .background(CardWhite.copy(alpha = 0.95f), RoundedCornerShape(14.dp))
                            .padding(horizontal = 12.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Outlined.Layers, null, tint = BrandIcon, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("展开", color = InkMid, fontSize = 12.sp)
                        Spacer(Modifier.width(4.dp))
                        Slider(
                            value = explode,
                            onValueChange = { next ->
                                val snapped = (next * 2f).roundToInt() / 2f
                                if (snapped != explode) {
                                    if (snapped.toInt() != explode.toInt()) haptics.tick()
                                    explode = snapped
                                    bridge.setExplode(snapped)
                                }
                            },
                            valueRange = 0f..maxExplode,
                            modifier = Modifier.width(118.dp).height(34.dp),
                            colors = SliderDefaults.colors(thumbColor = BrandGreen, activeTrackColor = BrandGreen),
                        )
                    }
                }
            }
        }

        // Layer F: Docked Native Bottom Card (Spring Animated)
        AnimatedVisibility(visible = showNativeOverlay && !fullscreen) {
            NativeMapBottomCard(
                campus = campus,
                router = router,
                view3d = view3d,
                overview3d = overview3d,
                building = safeBuilding,
                floorLevel = if (view3d) floorLevel else planFloorLevel,
                wing = wing,
                preview = preview,
                from = from,
                to = to,
                route = route,
                mode = mode,
                signs = signs,
                feedback = feedback,
                selectedStep = selectedStep,
                sheetMode = sheetMode,
                sheetExpanded = sheetExpanded,
                onToggleExpanded = {
                    haptics.tap()
                    sheetExpanded = it
                },
                onDismissPreview = {
                    haptics.tap()
                    if (preview != null) {
                        previewId = null
                        if (view3d) bridge.setFloor(floorLevel, safeBuilding) else fitId++
                    } else if (view3d && !overview3d) {
                        selectBuildingOrWing("all")
                    }
                },
                onOpenFloorPlan = {
                    haptics.tick()
                    overview3d = false
                    if (preview != null) {
                        building = preview.building
                        floorLevel = preview.level
                        wing = preview.planWing()
                    } else {
                        floorLevel = floorLevel.coerceIn(1, floorCount)
                    }
                    if (view3d) setView3d(false) else fitId++
                },
                onStartRouting = {
                    haptics.tap()
                    if (preview != null) {
                        toId = preview.id
                        previewId = null
                    }
                    sheetMode = MapSheetMode.ROUTE
                    sheetExpanded = route == null
                },
                onPickFrom = { haptics.tap(); pickerTarget = "from" },
                onPickTo = { haptics.tap(); pickerTarget = "to" },
                onSwap = {
                    haptics.tick()
                    val oldFrom = fromId
                    fromId = toId
                    toId = oldFrom
                    feedback = ""
                },
                onModeChange = { next ->
                    if (next != mode) {
                        haptics.tick()
                        mode = next
                        feedback = ""
                    }
                },
                onSignsChange = {
                    haptics.tick()
                    signs = it
                },
                onClearRoute = ::clearNavigation,
                onLocateStep = ::locateStep,
                onQuickNearest = { kind, label ->
                    val startNode = from ?: return@NativeMapBottomCard
                    val found = router.nearest(startNode.id, kind, mode)
                    if (found == null) {
                        haptics.reject()
                        feedback = "本楼当前模式下没有可达的$label"
                    } else {
                        pickRouteEndpoint(found, false)
                    }
                },
                onQuickStartExit = { n -> pickRouteEndpoint(n, true) },
                onQuickSample = { srcId, dstId, sampleMode ->
                    haptics.confirm()
                    fromId = srcId
                    toId = dstId
                    mode = sampleMode
                    previewId = null
                    selectedStep = null
                    overview3d = false
                    sheetMode = MapSheetMode.ROUTE
                    sheetExpanded = false
                    feedback = ""
                },
                onCollapseToDetail = {
                    haptics.tap()
                    if (route != null) sheetExpanded = false else sheetMode = MapSheetMode.DETAIL
                },
            )
        }
    }

    // Native ModalBottomSheet: 地图显示设置 (画质 / 昼夜光照 / 校园环境 / 楼层展开 / 东门视角)
    if (showDisplaySheet) {
        MapDisplaySettingsSheet(
            router = router,
            quality = quality,
            timeMode = timeMode,
            solarPhase = solarPhase,
            environment = environment,
            showExplode = !overview3d && floorLevel == 0,
            explode = explode,
            onDismiss = { showDisplaySheet = false },
            onQualityChange = { next ->
                haptics.tick()
                setQuality(next)
                bridge.setQuality(next)
            },
            onTimeChange = { next ->
                haptics.tick()
                setTimeMode(next)
                bridge.setTime(next)
            },
            onEnvironmentChange = { next ->
                haptics.tick()
                setEnvironment(next)
                bridge.setEnvironment(next)
            },
            onExplodeChange = { next ->
                explode = next
                bridge.setExplode(next)
            },
            onFocusGate = {
                haptics.tap()
                showDisplaySheet = false
                overview3d = true
                wing = null
                floorLevel = 0
                explode = 0f
                bridge.focusGate()
            },
            onOverview = {
                haptics.tap()
                showDisplaySheet = false
                selectBuildingOrWing("all")
            },
        )
    }

    // Native Search / PlacePicker Dialog
    pickerTarget?.let { target ->
        PlacePicker(
            router = router,
            title = when (target) {
                "from" -> "选择起点"
                "to" -> "选择终点"
                else -> "搜索地点"
            },
            building = safeBuilding,
            close = { pickerTarget = null },
        ) { picked ->
            pickerTarget = null
            when (target) {
                "from" -> pickRouteEndpoint(picked, true)
                "to" -> pickRouteEndpoint(picked, false)
                else -> focusPreviewPlace(picked)
            }
        }
    }
}

@Composable
private fun FloatingSearchAndModeBar(
    queryHint: String,
    hasActiveText: Boolean,
    view3d: Boolean,
    onSearchClick: () -> Unit,
    onSelectMode: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth()
            .shadow(6.dp, RoundedCornerShape(16.dp))
            .background(CardWhite, RoundedCornerShape(16.dp))
            .border(0.5.dp, Hairline, RoundedCornerShape(16.dp))
            .height(48.dp)
            .padding(start = 12.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f).fillMaxHeight().clickable(onClick = onSearchClick),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.Search, "搜索", tint = InkMid, modifier = Modifier.size(19.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                queryHint,
                color = if (hasActiveText) InkDark else InkMid,
                fontSize = 14.sp,
                fontWeight = if (hasActiveText) FontWeight.Medium else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(6.dp))
        Row(
            Modifier.background(SageBg, RoundedCornerShape(11.dp)).padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            ModeSegment("2D", !view3d) { onSelectMode(false) }
            ModeSegment("3D", view3d) { onSelectMode(true) }
        }
    }
}

@Composable
private fun ModeSegment(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(9.dp))
            .background(if (selected) BrandGreen else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (selected) BrandOnColor else InkMid,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun BuildingChipStrip(
    router: CampusRouter,
    view3d: Boolean,
    overview3d: Boolean,
    building: String,
    wing: String?,
    onSelect: (String, String?) -> Unit,
) {
    val chips = remember(router, view3d) {
        buildList {
            if (view3d) add(Triple("总览", "all", null as String?))
            if (router.isLongshan) {
                add(Triple("教学楼", "T", null))
                listOf("A", "B", "C", "D").forEach { w -> add(Triple("${w}栋", "T", w)) }
            } else {
                router.data.buildings.forEach { (id, b) ->
                    add(Triple(if (id == "A") "基础楼" else b.name, id, null))
                }
            }
        }
    }
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        chips.forEach { (label, targetB, targetW) ->
            val selected = when {
                targetB == "all" -> view3d && overview3d
                router.isLongshan -> (!view3d || !overview3d) && building == "T" && wing == targetW
                else -> (!view3d || !overview3d) && building == targetB
            }
            Box(
                Modifier.shadow(if (selected) 3.dp else 1.dp, RoundedCornerShape(12.dp))
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (selected) BrandGreen else CardWhite.copy(alpha = 0.94f))
                    .clickable { onSelect(targetB, targetW) }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Text(
                    label,
                    color = if (selected) BrandOnColor else InkDark,
                    fontSize = 13.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                )
            }
        }
    }
}

@Composable
private fun FloatingFloorRail(
    floorCount: Int,
    selectedLevel: Int,
    includeWhole: Boolean,
    routeLevels: Set<Int>,
    onSelect: (Int) -> Unit,
) {
    val items = remember(floorCount, includeWhole) {
        buildList {
            if (includeWhole) add(0 to "整栋")
            for (lv in floorCount downTo 1) add(lv to "${lv}F")
        }
    }
    Column(
        Modifier.shadow(6.dp, RoundedCornerShape(14.dp))
            .clip(RoundedCornerShape(14.dp))
            .background(CardWhite.copy(alpha = 0.95f))
            .border(0.5.dp, Hairline, RoundedCornerShape(14.dp))
            .padding(3.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        items.forEach { (lv, label) ->
            val active = selectedLevel == lv
            val onRoute = lv > 0 && lv in routeLevels
            Box(
                Modifier.width(42.dp).height(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (active) BrandGreen else if (onRoute) BrandGreenSoft else Color.Transparent)
                    .clickable { onSelect(lv) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    color = if (active) BrandOnColor else if (onRoute) BrandAccentText else InkDark,
                    fontSize = if (lv == 0) 11.sp else 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                if (onRoute && !active) {
                    Box(Modifier.align(Alignment.TopEnd).padding(4.dp).size(5.dp).background(BrandIcon, CircleShape))
                }
            }
        }
    }
}

@Composable
private fun MapToolButton(icon: ImageVector, description: String, onClick: () -> Unit) {
    Box(
        Modifier.size(40.dp)
            .shadow(5.dp, RoundedCornerShape(13.dp))
            .clip(RoundedCornerShape(13.dp))
            .background(CardWhite.copy(alpha = 0.95f))
            .border(0.5.dp, Hairline, RoundedCornerShape(13.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, description, tint = BrandIcon, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun NativeMapBottomCard(
    campus: MapCampus,
    router: CampusRouter,
    view3d: Boolean,
    overview3d: Boolean,
    building: String,
    floorLevel: Int,
    wing: String?,
    preview: MapNode?,
    from: MapNode?,
    to: MapNode?,
    route: MapRoute?,
    mode: RouteMode,
    signs: Boolean,
    feedback: String,
    selectedStep: MapStep?,
    sheetMode: MapSheetMode,
    sheetExpanded: Boolean,
    onToggleExpanded: (Boolean) -> Unit,
    onDismissPreview: () -> Unit,
    onOpenFloorPlan: () -> Unit,
    onStartRouting: () -> Unit,
    onPickFrom: () -> Unit,
    onPickTo: () -> Unit,
    onSwap: () -> Unit,
    onModeChange: (RouteMode) -> Unit,
    onSignsChange: (Boolean) -> Unit,
    onClearRoute: () -> Unit,
    onLocateStep: (MapStep?) -> Unit,
    onQuickNearest: (String, String) -> Unit,
    onQuickStartExit: (MapNode) -> Unit,
    onQuickSample: (String, String, RouteMode) -> Unit,
    onCollapseToDetail: () -> Unit,
) {
    val buildingInfo = router.data.buildings.getValue(building)
    val dragMod = Modifier.pointerInput(sheetMode, route, sheetExpanded) {
        var deltaY = 0f
        detectVerticalDragGestures(
            onDragStart = { deltaY = 0f },
            onDragEnd = {
                if (sheetMode == MapSheetMode.ROUTE) {
                    if (deltaY < -20.dp.toPx()) onToggleExpanded(true)
                    else if (deltaY > 20.dp.toPx()) onToggleExpanded(false)
                }
            },
        ) { _, dragAmount -> deltaY += dragAmount }
    }

    Surface(
        modifier = Modifier.fillMaxWidth()
            .padding(top = 8.dp)
            .animateContentSize(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)),
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        color = CardWhite,
        shadowElevation = 10.dp,
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 14.dp)) {
            // Drag Handle
            Box(
                Modifier.fillMaxWidth().then(dragMod)
                    .clickable {
                        if (sheetMode == MapSheetMode.ROUTE) onToggleExpanded(!sheetExpanded)
                    }
                    .padding(vertical = 9.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.width(38.dp).height(4.dp).clip(CircleShape).background(Hairline))
            }

            if (sheetMode == MapSheetMode.DETAIL) {
                val placeTitle = when {
                    preview != null -> if (router.isLongshan) preview.name else "${buildingInfo.name} ${preview.name}"
                    router.isLongshan -> wing?.let { "教学楼 $it 栋" } ?: "教学楼 A–D 栋"
                    overview3d && view3d -> "${campus.title} · 校园总览"
                    else -> buildingInfo.name
                }
                val placeSubtitle = when {
                    preview != null -> {
                        val fn = preview.fn.ifBlank {
                            when (preview.kind) {
                                "classroom" -> "教室"
                                "exit" -> "出入口"
                                "elevator" -> "电梯"
                                "toilet" -> "卫生间"
                                "lecture_hall" -> "报告厅"
                                else -> "室内地点"
                            }
                        }
                        "${campus.title} · ${preview.level} 层 · $fn" + if (preview.inferred) "（推定）" else ""
                    }
                    else -> {
                        val lvText = if (!overview3d && floorLevel > 0) "$floorLevel 层" else "1–${buildingInfo.count} 层"
                        "${campus.title} · $lvText · ${if (view3d) "在线三维模型" else "离线平面图"}"
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(44.dp).clip(RoundedCornerShape(13.dp)).background(BrandGreenSoft),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            if (preview != null) Icons.Outlined.Place else Icons.Outlined.Apartment,
                            null,
                            tint = BrandIcon,
                            modifier = Modifier.size(23.dp),
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(placeTitle, color = InkDark, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.height(2.dp))
                        Text(placeSubtitle, color = InkMid, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (preview != null || (view3d && !overview3d)) {
                        IconButton(onClick = onDismissPreview, modifier = Modifier.size(34.dp)) {
                            Icon(Icons.Outlined.Close, "返回", tint = InkMid, modifier = Modifier.size(18.dp))
                        }
                    }
                }
                if (feedback.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    MapNote(feedback)
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = onOpenFloorPlan,
                        modifier = Modifier.weight(1f).height(44.dp),
                        shape = RoundedCornerShape(13.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = BrandGreenSoft, contentColor = BrandAccentText),
                        elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp),
                    ) {
                        Icon(Icons.Outlined.GridView, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (view3d) "楼层平面图" else "查看楼层", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Button(
                        onClick = onStartRouting,
                        modifier = Modifier.weight(1f).height(44.dp),
                        shape = RoundedCornerShape(13.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = BrandGreen, contentColor = BrandOnColor),
                        elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp),
                    ) {
                        Icon(Icons.Outlined.NearMe, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (preview != null) "去这里" else "规划路线", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            } else if (!sheetExpanded && route != null) {
                // Compact Route Brief Bar (Maximizes Map Visibility!)
                val eta = if (route.seconds < 60) "${ceil(route.seconds).toInt()} 秒" else "${ceil(route.seconds / 60).toInt()} 分钟"
                Row(Modifier.fillMaxWidth().then(dragMod), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).clickable { onToggleExpanded(true) }) {
                        Text(
                            "约 $eta · ${route.meters.roundToInt()} 米 · ${if (route.changes > 0) "换层 ${route.changes} 次" else "同层"}",
                            color = InkDark,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            "${from?.name.orEmpty()} → ${to?.name.orEmpty()} · 上滑查看 ${route.steps.size} 步 ↑",
                            color = InkMid,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    TextButton(
                        onClick = { onLocateStep(null) },
                        contentPadding = PaddingValues(horizontal = 10.dp),
                    ) {
                        Text("总览", color = BrandAccentText, fontWeight = FontWeight.SemiBold)
                    }
                    IconButton(onClick = onClearRoute, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Outlined.Close, "结束导航", tint = InkMid, modifier = Modifier.size(18.dp))
                    }
                }
            } else {
                // Expanded Native Route Planner & Step List
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 330.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("路线规划", color = InkDark, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        if (from != null || to != null) {
                            TextButton(onClick = onClearRoute, contentPadding = PaddingValues(horizontal = 8.dp)) {
                                Text("清空", color = BrandAccentText, fontSize = 13.sp)
                            }
                        }
                        IconButton(onClick = onCollapseToDetail, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Outlined.ExpandMore, "收起", tint = InkMid)
                        }
                    }

                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(15.dp)).background(SageBg).padding(horizontal = 12.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            PlaceField(from?.let(router::title), "选择起点", Color(0xFF109571), onPickFrom)
                            HorizontalDivider(color = Hairline)
                            PlaceField(to?.let(router::title), "想去哪里？", Color(0xFFE44764), onPickTo)
                        }
                        Spacer(Modifier.width(6.dp))
                        IconButton(onClick = onSwap) {
                            Box(Modifier.size(36.dp).background(BrandGreenSoft, CircleShape), contentAlignment = Alignment.Center) {
                                Icon(Icons.Outlined.SwapVert, "交换起终点", tint = BrandIcon, modifier = Modifier.size(20.dp))
                            }
                        }
                    }

                    Row(Modifier.fillMaxWidth().background(SageBg, RoundedCornerShape(13.dp)).padding(3.dp)) {
                        RouteMode.entries.forEach { item ->
                            MapTab(item.title, item == mode, segment = true) { onModeChange(item) }
                        }
                    }

                    if (!router.isLongshan) {
                        val enabled = mode != RouteMode.STEP_FREE
                        Row(
                            Modifier.fillMaxWidth().clickable(enabled) { onSignsChange(!signs) },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = enabled && signs,
                                enabled = enabled,
                                onCheckedChange = onSignsChange,
                                colors = CheckboxDefaults.colors(checkedColor = BrandGreen),
                                modifier = Modifier.size(34.dp),
                            )
                            Text("遵循楼内指示牌", fontSize = 13.sp, color = InkMid)
                        }
                    }

                    if (feedback.isNotBlank()) MapNote(feedback)
                    if (mode == RouteMode.STEP_FREE) MapNote("仅排除楼梯，电梯开放情况及无障碍设施请现场确认。")
                    if (from != null && to != null && route == null) {
                        MapNote(if (mode == RouteMode.STEP_FREE) "未找到全程避开楼梯的路线" else "未找到路线，请调整地点或指示牌选项")
                    }

                    if (route != null) {
                        val eta = if (route.seconds < 60) "${ceil(route.seconds).toInt()} 秒" else "${ceil(route.seconds / 60).toInt()} 分钟"
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("约 $eta", color = BrandAccentText, fontWeight = FontWeight.Bold, fontSize = 19.sp)
                            Text("  ${route.meters.roundToInt()} 米 · 换层 ${route.changes} 次", color = InkMid, fontSize = 13.sp, modifier = Modifier.weight(1f))
                            TextButton(onClick = { onLocateStep(null) }) { Text("路线总览", color = BrandAccentText, fontSize = 13.sp) }
                        }
                        route.hints.forEach { hint ->
                            Row(
                                Modifier.fillMaxWidth().background(BrandGreenSoft, RoundedCornerShape(11.dp)).padding(9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Outlined.Info, null, tint = BrandIcon, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(hint, color = BrandAccentText, fontSize = 12.sp)
                            }
                        }
                        route.steps.forEachIndexed { idx, step ->
                            val active = selectedStep == step
                            Row(
                                Modifier.fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (active) BrandGreenSoft else Color.Transparent)
                                    .clickable { onLocateStep(step) }
                                    .padding(horizontal = 6.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    Modifier.size(22.dp).background(if (active || idx == 0) BrandGreen else BrandGreenSoft, CircleShape),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text((idx + 1).toString(), color = if (active || idx == 0) BrandOnColor else BrandAccentText, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                                Spacer(Modifier.width(9.dp))
                                Text(step.text, color = if (active) BrandAccentText else InkDark, fontSize = 13.sp, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal)
                            }
                        }
                    }

                    // Nearby shortcuts or Quick Exits & Sample Routes
                    if (from != null) {
                        Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                            Text("附近", color = InkMid, fontSize = 12.sp)
                            Spacer(Modifier.width(4.dp))
                            listOf("toilet" to "卫生间", "elevator" to "电梯", "exit" to "出口").forEach { (kind, label) ->
                                TextButton(onClick = { onQuickNearest(kind, label) }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                                    Text(label, color = BrandAccentText, fontSize = 13.sp)
                                }
                            }
                        }
                    } else {
                        Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                            Text("从入口出发", color = InkMid, fontSize = 12.sp)
                            Spacer(Modifier.width(4.dp))
                            router.places.filter { it.kind == "exit" && it.building == building && "内院" !in it.name }.forEach { n ->
                                TextButton(onClick = { onQuickStartExit(n) }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                                    Text(n.name, color = BrandAccentText, fontSize = 13.sp)
                                }
                            }
                        }
                        val samples = remember(router.isLongshan) {
                            if (router.isLongshan) listOf(
                                Triple("T-F5-C501" to "T-F5-D501", "C501 → D501 · 5F绕行", RouteMode.FASTEST),
                                Triple("T-F1-AUD" to "T-F5-D505", "报告厅 → D505 · 跨层", RouteMode.FASTEST),
                                Triple("T-F1-B102" to "T-F3-C304", "B102 → C304 · 电梯无障碍", RouteMode.STEP_FREE),
                                Triple("T-F3-D308" to "T-F3-B307", "D308 → B307 · 东连廊", RouteMode.FASTEST),
                            ) else listOf(
                                Triple("A-F1-ENTS" to "A-F4-R05", "基础楼南门 → 405 · 跨层", RouteMode.FASTEST),
                                Triple("B-F2-R01" to "C-F3-R02", "一教 201 → 二教 302 · 跨楼", RouteMode.FASTEST),
                            )
                        }
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            samples.forEach { (pair, label, sampleMode) ->
                                Box(
                                    Modifier.clip(RoundedCornerShape(10.dp))
                                        .background(BrandGreenSoft)
                                        .clickable { onQuickSample(pair.first, pair.second, sampleMode) }
                                        .padding(horizontal = 10.dp, vertical = 7.dp),
                                ) {
                                    Text(label, color = BrandAccentText, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                }
                            }
                        }
                    }
                    Text("部分房号和室外距离为推定值，请以现场标识及实际通行条件为准。", fontSize = 11.sp, color = InkMid)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MapDisplaySettingsSheet(
    router: CampusRouter,
    quality: MapQuality,
    timeMode: MapTimeMode,
    solarPhase: String,
    environment: Boolean,
    showExplode: Boolean,
    explode: Float,
    onDismiss: () -> Unit,
    onQualityChange: (MapQuality) -> Unit,
    onTimeChange: (MapTimeMode) -> Unit,
    onEnvironmentChange: (Boolean) -> Unit,
    onExplodeChange: (Float) -> Unit,
    onFocusGate: () -> Unit,
    onOverview: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = CardWhite,
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("地图显示", color = InkDark, fontSize = 19.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(onClick = onDismiss) { Text("完成", color = BrandAccentText, fontWeight = FontWeight.SemiBold) }
            }

            // 1. 3D Quality
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("三维画质", color = InkMid, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                Row(Modifier.fillMaxWidth().background(SageBg, RoundedCornerShape(14.dp)).padding(3.dp)) {
                    MapQuality.entries.forEach { q ->
                        MapTab(q.label, q == quality, segment = true) { onQualityChange(q) }
                    }
                }
                Text(quality.summary, color = InkMid, fontSize = 12.sp)
            }

            // 2. Day/Night Lighting
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val phaseLabel = MapPhaseShort[solarPhase] ?: "昼"
                Text("昼夜光照", color = InkMid, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    MapTimeMode.entries.forEach { t ->
                        val active = t == timeMode
                        val icon = when (t) {
                            MapTimeMode.AUTO -> Icons.Outlined.Schedule
                            MapTimeMode.DAWN -> Icons.Outlined.WbTwilight
                            MapTimeMode.DAY -> Icons.Outlined.WbSunny
                            MapTimeMode.DUSK -> Icons.Outlined.WbTwilight
                            MapTimeMode.NIGHT -> Icons.Outlined.DarkMode
                        }
                        val title = if (t == MapTimeMode.AUTO) "实时·$phaseLabel" else t.label
                        Column(
                            Modifier.weight(1f)
                                .clip(RoundedCornerShape(13.dp))
                                .background(if (active) BrandGreenSoft else SageBg)
                                .border(if (active) 1.5.dp else 0.dp, if (active) BrandGreen else Color.Transparent, RoundedCornerShape(13.dp))
                                .clickable { onTimeChange(t) }
                                .padding(vertical = 10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(icon, null, tint = if (active) BrandIcon else InkMid, modifier = Modifier.size(19.dp))
                            Text(title, color = if (active) BrandAccentText else InkDark, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                        }
                    }
                }
            }

            // 3. Campus Environment Switch
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(SageBg).padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.Park, null, tint = BrandIcon, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("校园环境", color = InkDark, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text("周边楼群、绿化树木与道路", color = InkMid, fontSize = 12.sp)
                }
                Switch(
                    checked = environment,
                    onCheckedChange = onEnvironmentChange,
                    colors = SwitchDefaults.colors(checkedThumbColor = BrandOnColor, checkedTrackColor = BrandGreen),
                )
            }

            // 4. Floor Explode Slider (when whole building selected)
            if (showExplode) {
                val maxExp = if (router.isLongshan) 14f else 10f
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("楼层展开间距", color = InkMid, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        Text(if (explode <= 0f) "合拢" else "${explode.roundToInt()} m", color = BrandAccentText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Slider(
                        value = explode,
                        onValueChange = { onExplodeChange((it * 2f).roundToInt() / 2f) },
                        valueRange = 0f..maxExp,
                        colors = SliderDefaults.colors(thumbColor = BrandGreen, activeTrackColor = BrandGreen),
                    )
                }
            }

            // 5. Camera Quick Actions
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = onOverview, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp)) {
                    Icon(Icons.Outlined.Public, null, tint = BrandIcon, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("校园总览", color = BrandAccentText)
                }
                if (router.isLongshan) {
                    OutlinedButton(onClick = onFocusGate, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp)) {
                        Icon(Icons.Outlined.DoorFront, null, tint = BrandIcon, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("东门视角", color = BrandAccentText)
                    }
                }
            }
        }
    }
}

private fun MapNode.planWing(): String? = wing.takeIf { it in listOf("A", "B", "C", "D") }

@Composable
private fun MapNote(message: String) {
    Text(message, fontSize = 12.sp, color = InkMid, modifier = Modifier.padding(vertical = 3.dp))
}

@Composable
private fun PlaceField(name: String?, hint: String, color: Color, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 42.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(12.dp).border(3.dp, color, CircleShape))
        Spacer(Modifier.width(10.dp))
        Text(
            name ?: hint,
            color = if (name == null) InkMid else InkDark,
            fontSize = 14.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun RowScope.MapTab(
    label: String,
    selected: Boolean,
    onRoute: Boolean = false,
    segment: Boolean = false,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(10.dp)
    val bg = when {
        segment && selected -> CardWhite
        segment -> Color.Transparent
        selected -> BrandGreen
        onRoute -> BrandGreenSoft
        else -> SageBg
    }
    val ink = when {
        selected && !segment -> BrandOnColor
        selected || onRoute -> BrandAccentText
        else -> InkMid
    }
    Box(
        Modifier.weight(1f).heightIn(min = if (segment) 34.dp else 38.dp).clip(shape)
            .background(bg).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, fontSize = 13.sp, color = ink, fontWeight = FontWeight.SemiBold)
        if (onRoute && !selected) Box(
            Modifier.align(Alignment.TopEnd).padding(6.dp).size(5.dp).background(BrandIcon, CircleShape),
        )
    }
}

@Composable
private fun PlacePicker(
    router: CampusRouter,
    title: String,
    building: String,
    close: () -> Unit,
    select: (MapNode) -> Unit,
) {
    var text by rememberSaveable { mutableStateOf("") }
    val results = remember(text, building) {
        router.search(text).sortedBy { n ->
            (if (n.building == building) 0 else 3) + when {
                n.kind == "exit" -> 0
                n.numberedRoom -> 1
                else -> 2
            }
        }
    }
    MapDialog(title, close) {
        Column(Modifier.fillMaxSize().imePadding().padding(16.dp)) {
            OutlinedTextField(
                text,
                { text = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                leadingIcon = { Icon(Icons.Outlined.Search, null, tint = InkMid) },
                placeholder = { Text(if (router.isLongshan) "新教 A203、C 栋、报告厅…" else "一教 201、南门、卫生间…", color = InkMid) },
                colors = OutlinedTextFieldDefaults.colors(focusedTextColor = InkDark, unfocusedTextColor = InkDark),
            )
            Spacer(Modifier.height(12.dp))
            if (results.isEmpty()) MapNote("没有匹配的地点，请尝试其他房号或设施名称")
            key(text) {
                LazyColumn {
                    items(results, key = { it.id }) { n ->
                        AdaptivePair(
                            modifier = Modifier.clickable { select(n) }.padding(vertical = 15.dp),
                            leading = { Text(router.title(n), color = InkDark, fontSize = 15.sp) },
                        ) {
                            val detail = when (n.kind) {
                                "classroom" -> n.fn.ifBlank { "教室" }
                                "exit" -> "出入口"
                                "elevator" -> "电梯"
                                else -> n.fn.ifBlank { n.id.substringAfterLast('-') }
                            }
                            Text(detail, fontSize = 12.sp, color = InkMid)
                        }
                        HorizontalDivider(color = Hairline)
                    }
                }
            }
        }
    }
}
