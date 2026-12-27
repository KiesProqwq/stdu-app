package top.kiespro.stdu.ui.campusmap

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import top.kiespro.stdu.data.campusmap.*
import top.kiespro.stdu.ui.theme.*
import kotlin.math.ceil
import kotlin.math.roundToInt

@Composable
internal fun ClassroomDirections(place: String, campus: String, building: String = "") {
    val query = remember(place, campus, building) { classroomQuery(place, campus, building) } ?: return
    var show by rememberSaveable(query) { mutableStateOf(false) }
    TextButton(onClick = { show = true }) {
        Icon(Icons.Outlined.Map, null, tint = BrandIcon, modifier = Modifier.size(19.dp))
        Spacer(Modifier.width(7.dp))
        Text("去教室", color = BrandAccentText)
    }
    if (show) {
        MapDialog("去教室", { show = false }) { CampusMapPanel(query) }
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
internal fun CampusMapPanel(initialRoom: String? = null) {
    val context = LocalContext.current.applicationContext
    var router by remember { mutableStateOf<CampusRouter?>(null) }
    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(attempt) {
        failed = false
        try {
            router = CampusMapRepository.load(context)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = true
        }
    }
    val ready = router
    if (ready != null) {
        MapContent(ready, initialRoom)
    } else {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (failed) TextButton(onClick = { attempt++ }) { Text("离线地图加载失败，点此重试", color = BrandAccentText) }
            else CircularProgressIndicator(color = BrandIcon)
        }
    }
}

@Composable
private fun MapContent(router: CampusRouter, query: String?) {
    val context = LocalContext.current
    val initial = remember(query) { router.room(query) }
    var fromId by rememberSaveable { mutableStateOf<String?>(null) }
    var toId by rememberSaveable { mutableStateOf(initial?.id) }
    var floor by rememberSaveable { mutableStateOf(initial?.f ?: "${query?.first() ?: 'A'}-F1") }
    var mode by rememberSaveable { mutableStateOf(RouteMode.FASTEST) }
    var signs by rememberSaveable { mutableStateOf(true) }
    var picker by rememberSaveable { mutableStateOf<String?>(null) }
    var web by remember { mutableStateOf(false) }
    var feedback by rememberSaveable { mutableStateOf(if (query != null && initial == null) "地图暂未收录该房号，请手动选择附近地点" else "") }
    val from = router.get(fromId)
    val to = router.get(toId)
    val building = floor.substringBefore("-")
    val data = router.data
    val route = remember(from, to, mode, signs) {
        if (from != null && to != null) router.route(from.id, to.id, mode, signs) else null
    }
    fun select(n: MapNode, start: Boolean) {
        if (start) fromId = n.id else toId = n.id
        floor = if (!start && from != null) from.f else n.f
        feedback = ""
        picker = null
    }
    var pickedFloor by rememberSaveable { mutableStateOf(false) }
    val overview = query == null && from == null && to == null && !pickedFloor
    fun url(embed: Boolean) = CampusMapRepository.webUrl(
        if (embed && overview) null else floor, fromId, toId, mode, signs, embed
    )

    Column(
        Modifier.fillMaxSize().navigationBarsPadding().padding(bottom = if (query == null) 80.dp else 0.dp)
            .verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("校本部 · 离线地图", color = BrandAccentText, fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            IconButton(onClick = {
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, url(false))
                }
                context.startActivity(Intent.createChooser(send, "分享地图"))
            }) { Icon(Icons.Outlined.Share, "分享地图链接", tint = BrandIcon) }
            TextButton(onClick = { web = true }) {
                Icon(Icons.Outlined.ViewInAr, null, tint = BrandIcon, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(5.dp))
                Text(if (overview) "3D 校园总览" else "在线 3D", color = BrandAccentText)
            }
        }
        Column(Modifier.fillMaxWidth().background(CardWhite, RoundedCornerShape(20.dp)).padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    PlaceField(from?.let(router::title), "选择起点", Color(0xFF109571)) { picker = "from" }
                    HorizontalDivider(color = Hairline)
                    PlaceField(to?.let(router::title), "想去哪里？", Color(0xFFE44764)) { picker = "to" }
                }
                IconButton(onClick = {
                    fromId = to?.id
                    toId = from?.id
                    floor = to?.f ?: floor
                    feedback = ""
                }) { Icon(Icons.Outlined.SwapVert, "交换起终点", tint = BrandIcon) }
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                RouteMode.entries.forEach { item ->
                    MapTab(item.title, item == mode) { mode = item; feedback = "" }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                val enabled = mode != RouteMode.STEP_FREE
                Row(Modifier.weight(1f).clickable(enabled) { signs = !signs }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = enabled && signs, enabled = enabled, onCheckedChange = { signs = it },
                        colors = CheckboxDefaults.colors(checkedColor = BrandGreen))
                    Text("遵循楼内指示牌", fontSize = 13.sp, color = InkMid)
                }
                TextButton(onClick = { fromId = null; toId = null; feedback = "" }) {
                    Text("清空", color = BrandAccentText)
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                if (from != null) {
                    Text("最近", color = InkMid, fontSize = 13.sp)
                    for ((kind, name) in listOf("toilet" to "卫生间", "elevator" to "电梯", "exit" to "出口")) {
                        TextButton(onClick = {
                            val n = router.nearest(from.id, kind, mode)
                            if (n == null) feedback = "本楼当前模式下没有可达的$name" else select(n, false)
                        }) { Text(name, color = BrandAccentText) }
                    }
                } else {
                    Text("从${data.buildings.getValue(building).name}出发", color = InkMid, fontSize = 13.sp)
                    router.places.filter { it.kind == "exit" && it.building == building && "内院" !in it.name }.forEach { n ->
                        TextButton(onClick = { select(n, true) }) { Text(n.name, color = BrandAccentText) }
                    }
                }
            }
            if (feedback.isNotBlank()) MapNote(feedback)
            if (mode == RouteMode.STEP_FREE) MapNote("仅排除楼梯，电梯开放情况及无障碍设施请现场确认。")
            if (from != null && to != null && route == null) {
                MapNote(if (mode == RouteMode.STEP_FREE) "未找到全程避开楼梯的路线" else "未找到路线，请调整地点或指示牌选项")
            }
            if (route != null) {
                val time = if (route.seconds < 60) "${ceil(route.seconds).toInt()} 秒" else "${ceil(route.seconds / 60).toInt()} 分钟"
                Text("约 $time  ·  ${route.meters.roundToInt()} 米  ·  换层 ${route.changes} 次",
                    color = BrandAccentText, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                route.hints.forEach { MapNote(it) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            data.buildings.forEach { (id, b) ->
                val shortName = if (id == "A") "基础楼" else b.name
                MapTab("$shortName · ${b.count} 层", id == building) {
                    floor = "$id-F1"
                    pickedFloor = true
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            for (lv in 1..data.buildings.getValue(building).count) {
                val f = "$building-F$lv"
                MapTab("${lv}F", f == floor, route?.path?.any { it.f == f } == true) {
                    floor = f
                    pickedFloor = true
                }
            }
        }
        val mapView = remember { BringIntoViewRequester() }
        val scope = rememberCoroutineScope()
        Box(Modifier.bringIntoViewRequester(mapView)) {
            FloorPlan(data, floor, route, from, to) { n ->
                if (from == null && to != n) select(n, true) else {
                    toId = n.id
                    feedback = ""
                }
            }
        }
        LaunchedEffect(fromId, toId) {
            if (route != null || (initial != null && to == initial)) mapView.bringIntoView()
        }
        Text("点选房间设置起终点 · 双指缩放 · 脱敏结构，无实时定位或人流数据",
            fontSize = 12.sp, color = InkMid)
        if (route != null) {
            Column(Modifier.fillMaxWidth().background(CardWhite, RoundedCornerShape(18.dp)).padding(14.dp)) {
                Text("路线步骤", fontWeight = FontWeight.Bold, color = InkDark)
                route.steps.forEachIndexed { i, step ->
                    Row(Modifier.fillMaxWidth().clickable {
                        floor = step.floor
                        scope.launch { mapView.bringIntoView() }
                    }.padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(26.dp).background(BrandGreenSoft, CircleShape), contentAlignment = Alignment.Center) {
                            Text((i + 1).toString(), color = BrandAccentText, fontSize = 13.sp)
                        }
                        Spacer(Modifier.width(10.dp))
                        Text(step.text, color = if (floor == step.floor) BrandAccentText else InkDark, fontSize = 14.sp)
                    }
                }
            }
        }
        Text("房号和距离部分为推定值，请以现场标识和实际通行条件为准。", fontSize = 12.sp, color = InkMid)
    }
    picker?.let { key ->
        PlacePicker(router, key == "from", building, { picker = null }) { select(it, key == "from") }
    }
    if (web) MapWebDialog(url(true)) { web = false }
}

@Composable
private fun MapNote(message: String) {
    Text(message, fontSize = 13.sp, color = InkMid, modifier = Modifier.padding(vertical = 5.dp))
}

@Composable
private fun PlaceField(name: String?, hint: String, color: Color, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 50.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(13.dp).border(3.dp, color, CircleShape))
        Spacer(Modifier.width(10.dp))
        Text(name ?: hint, color = if (name == null) InkMid else InkDark, fontSize = 15.sp, maxLines = 2,
            overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun RowScope.MapTab(label: String, selected: Boolean, onRoute: Boolean = false, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Box(Modifier.weight(1f).heightIn(min = 44.dp).clip(shape)
        .background(if (selected) BrandGreen else CardWhite)
        .then(if (onRoute) Modifier.border(1.5.dp, Color(0xFFE85984), shape) else Modifier)
        .clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Text(label, fontSize = 14.sp, color = if (selected) BrandOnColor else InkDark, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun PlacePicker(router: CampusRouter, start: Boolean, building: String, close: () -> Unit, select: (MapNode) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    val results = remember(text, building) {
        router.search(text).sortedBy { n ->
            (if (n.building == building) 0 else 3) + when {
                n.kind == "exit" -> 0
                n.name.all(Char::isDigit) -> 1
                else -> 2
            }
        }
    }
    MapDialog(if (start) "选择起点" else "选择终点", close) {
        Column(Modifier.fillMaxSize().imePadding().padding(16.dp)) {
            OutlinedTextField(text, { text = it }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                placeholder = { Text("一教 201、南门、卫生间…", color = InkMid) },
                colors = OutlinedTextFieldDefaults.colors(focusedTextColor = InkDark, unfocusedTextColor = InkDark))
            Spacer(Modifier.height(12.dp))
            if (results.isEmpty()) MapNote("没有匹配的地点，请尝试其他房号或设施名称")
            key(text) {
                LazyColumn {
                    items(results, key = { it.id }) { n ->
                        Row(Modifier.fillMaxWidth().clickable { select(n) }.padding(vertical = 16.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text(router.title(n), modifier = Modifier.weight(1f), color = InkDark, fontSize = 15.sp)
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
