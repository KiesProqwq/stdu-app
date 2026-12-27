package top.kiespro.stdu.ui.campusmap

import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CenterFocusStrong
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import top.kiespro.stdu.data.campusmap.*
import top.kiespro.stdu.ui.theme.BrandGreen
import top.kiespro.stdu.ui.theme.BrandIcon
import top.kiespro.stdu.ui.theme.CardWhite
import top.kiespro.stdu.ui.theme.IsDark
import kotlin.math.min

private class FloorBounds(shapes: List<MapShape>) {
    val left = shapes.minOf { s -> s.p.minOf { it[0] } }
    val right = shapes.maxOf { s -> s.p.maxOf { it[0] } }
    val bottom = shapes.minOf { s -> s.p.minOf { it[1] } }
    val top = shapes.maxOf { s -> s.p.maxOf { it[1] } }
    fun scale(w: Float, h: Float) = min(w / (right - left).coerceAtLeast(1f), h / (top - bottom).coerceAtLeast(1f)) * .88f
    fun project(p: List<Float>, center: Offset, scale: Float) =
        center + Offset(p[0] - (left + right) / 2, (top + bottom) / 2 - p[1]) * scale
}

private fun MapShape.containsPoint(x: Float, y: Float): Boolean {
    var inside = false
    var prev = p.last()
    for (curr in p) {
        if ((prev[1] > y) != (curr[1] > y) &&
            x < (curr[0] - prev[0]) * (y - prev[1]) / (curr[1] - prev[1]) + prev[0]
        ) inside = !inside
        prev = curr
    }
    return inside
}

private data class Label(val text: String, val center: Offset, val priority: Int)

@Composable
internal fun FloorPlan(
    data: CampusData,
    floor: String,
    route: MapRoute?,
    from: MapNode?,
    to: MapNode?,
    wing: String? = null,
    large: Boolean = false,
    fillStage: Boolean = false,
    focusNode: MapNode? = null,
    anchor: MapNode? = null,
    fitId: Int = 0,
    zoomRequest: Pair<Int, Float>? = null,
    safePadding: PaddingValues = PaddingValues(0.dp),
    modifier: Modifier = Modifier,
    select: (MapNode) -> Unit,
) {
    val dark = IsDark
    val brandColor = BrandGreen
    val density = LocalDensity.current
    val padTop = with(density) { safePadding.calculateTopPadding().toPx() }
    val padBottom = with(density) { safePadding.calculateBottomPadding().toPx() }
    val padLeft = with(density) { safePadding.calculateLeftPadding(androidx.compose.ui.unit.LayoutDirection.Ltr).toPx() }
    val padRight = with(density) { safePadding.calculateRightPadding(androidx.compose.ui.unit.LayoutDirection.Ltr).toPx() }

    val shapes = remember(floor) { data.floors.getValue(floor).sortedBy { if (it.kind == "corridor") 0 else 1 } }
    val exits = remember(floor) { data.nodes.filter { it.f == floor && it.kind == "exit" } }
    // Focus one wing without changing the underlying graph or floor coordinates.
    val bounds = remember(shapes, wing) {
        val subset = if (wing == null) shapes else shapes.filter { shape ->
            shape.node?.let { data.nodes[it].wing == wing } == true ||
                (shape.kind == "stair" && shape.name.startsWith(wing))
        }
        FloorBounds(subset.ifEmpty { shapes })
    }
    var zoom by remember(floor, wing) { mutableFloatStateOf(1f) }
    var pan by remember(floor, wing) { mutableStateOf(Offset.Zero) }
    var viewport by remember { mutableStateOf(IntSize.Zero) }

    fun safeCenter(w: Float, h: Float): Offset =
        Offset((w + padLeft - padRight) / 2f, (h + padTop - padBottom) / 2f)

    fun safeSize(w: Float, h: Float): Pair<Float, Float> =
        (w - padLeft - padRight).coerceAtLeast(120f) to (h - padTop - padBottom).coerceAtLeast(120f)

    fun frameRoute() {
        zoom = 1f
        pan = Offset.Zero
        if (viewport == IntSize.Zero || wing != null) return
        val points = when {
            route != null -> (anchor?.let { listOf(it) } ?: route.path).filter { it.f == floor }
            focusNode != null && focusNode.f == floor -> listOf(focusNode)
            else -> emptyList()
        }
        if (points.isEmpty()) return
        val x0 = points.minOf { it.p[0] }
        val x1 = points.maxOf { it.p[0] }
        val y0 = points.minOf { it.p[1] }
        val y1 = points.maxOf { it.p[1] }
        val (width, height) = safeSize(viewport.width.toFloat(), viewport.height.toFloat())
        val base = bounds.scale(width, height)
        val margin = if (anchor != null || route == null) 26f else 14f
        zoom = (min(width / (x1 - x0 + margin), height / (y1 - y0 + margin)) * .80f / base).coerceIn(1f, 8f)
        pan = Offset(bounds.left + bounds.right - x0 - x1, y0 + y1 - bounds.bottom - bounds.top) * (.5f * base * zoom)
    }

    LaunchedEffect(viewport, floor, wing, route, anchor, focusNode, fitId) { frameRoute() }
    val onSelect by rememberUpdatedState(select)
    val paint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER } }

    fun zoomBy(factor: Float) {
        val next = (zoom * factor).coerceIn(1f, 8f)
        if (next <= 1.05f) pan = Offset.Zero else if (next < zoom) pan *= (next - 1) / (zoom - 1)
        zoom = next
    }

    LaunchedEffect(zoomRequest?.first) {
        zoomRequest?.second?.let(::zoomBy)
    }

    val canvasBg = if (dark) Color(0xFF10131A) else Color(0xFFF3F6FB)
    val strokeColor = if (dark) Color(0xFF334156) else Color(0xFFA8B9CB)
    val labelStroke = if (dark) 0xFF10131A.toInt() else android.graphics.Color.WHITE
    val labelFill = if (dark) 0xFFE6EDF7.toInt() else 0xFF273F63.toInt()

    val canvasModifier = if (fillStage) {
        Modifier.fillMaxSize().background(canvasBg)
    } else {
        Modifier.fillMaxWidth()
            .height(when { large -> 420.dp; wing != null -> 167.dp; else -> 198.dp })
            .clip(RoundedCornerShape(16.dp))
            .background(canvasBg)
    }

    val containerMod = if (fillStage) modifier.fillMaxSize() else modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(CardWhite)

    Column(containerMod) {
        Canvas(
            canvasModifier
                .onSizeChanged { viewport = it }
                .semantics { contentDescription = "楼层平面图，可点选房间，双指缩放" }
                .pointerInput(floor, wing, route, padLeft, padRight, padTop, padBottom) {
                    detectTapGestures { tap ->
                        val (availW, availH) = safeSize(size.width.toFloat(), size.height.toFloat())
                        val scale = bounds.scale(availW, availH) * zoom
                        val center = safeCenter(size.width.toFloat(), size.height.toFloat()) + pan
                        val exit = exits.firstOrNull { (bounds.project(it.p, center, scale) - tap).getDistance() < 12.dp.toPx() }
                        val x = (tap.x - center.x) / scale + (bounds.left + bounds.right) / 2
                        val y = (center.y - tap.y) / scale + (bounds.top + bounds.bottom) / 2
                        val hit = shapes.lastOrNull { it.node != null && it.containsPoint(x, y) }?.node
                        (exit ?: hit?.let(data.nodes::get))?.let(onSelect)
                    }
                }
                .pointerInput(floor, wing, route, fillStage) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        var moved = Offset.Zero
                        var dragging = false
                        do {
                            val event = awaitPointerEvent()
                            val count = event.changes.count { it.pressed }
                            val delta = event.calculatePan()
                            moved += delta
                            if (count >= 2 || ((fillStage || zoom > 1.05f) && moved.getDistance() > viewConfiguration.touchSlop)) {
                                dragging = true
                            }
                            if (dragging && count > 0) {
                                val old = zoom
                                zoom = (zoom * event.calculateZoom()).coerceIn(1f, 8f)
                                val pivot = event.calculateCentroid(useCurrent = false)
                                val baseCenter = safeCenter(size.width.toFloat(), size.height.toFloat())
                                val offset = if (pivot.isSpecified) pivot - baseCenter else Offset.Zero
                                val next = (pan - offset) * (zoom / old) + offset + delta
                                val limit = if (route != null || fillStage) .55f * zoom else .55f * (zoom - 1f)
                                pan = Offset(
                                    next.x.coerceIn(-size.width * limit, size.width * limit),
                                    next.y.coerceIn(-size.height * limit, size.height * limit),
                                )
                                event.changes.forEach { it.consume() }
                            }
                        } while (event.changes.any { it.pressed })
                    }
                },
        ) {
            val (availW, availH) = safeSize(size.width, size.height)
            val scale = bounds.scale(availW, availH) * zoom
            val originCenter = safeCenter(size.width, size.height) + pan
            fun project(p: List<Float>) = bounds.project(p, originCenter, scale)
            val labels = mutableListOf<Label>()
            for (shape in shapes) {
                val n = shape.node?.let(data.nodes::get)
                val active = n != null && (n == from || n == to)
                val focused = n != null && n == focusNode && !active
                val transfer = shape.via.isNotEmpty() && route?.connectors?.contains(floor to shape.via) == true
                val fill = when {
                    active -> if (n == from) Color(0xFF88DEC2) else Color(0xFFFFB9C7)
                    focused -> brandColor.copy(alpha = if (dark) 0.55f else 0.34f)
                    transfer -> if (dark) Color(0xFF28559A) else Color(0xFF93C4FF)
                    shape.kind == "toilet" -> if (dark) Color(0xFF1F3854) else Color(0xFFBFDDFA)
                    shape.kind == "stair" || shape.kind == "elevator" -> if (dark) Color(0xFF4D3B1F) else Color(0xFFFFD99A)
                    shape.kind == "classroom" || shape.kind == "lecture_hall" -> if (dark) Color(0xFF1F2B3F) else Color(0xFFD7E6FC)
                    shape.kind == "corridor" || shape.kind == "hall" -> if (dark) Color(0xFF171C26) else Color.White
                    else -> if (dark) Color(0xFF222938) else Color(0xFFE1E8F2)
                }
                val path = Path()
                shape.p.forEachIndexed { i, p ->
                    val v = project(p)
                    if (i == 0) path.moveTo(v.x, v.y) else path.lineTo(v.x, v.y)
                }
                path.close()
                drawPath(path, fill)
                drawPath(path, strokeColor, style = Stroke(.65.dp.toPx()))
                if (shape.name.isEmpty()) continue
                val priority = when {
                    active || focused || transfer -> 0
                    n?.numberedRoom == true || shape.name.all(Char::isDigit) -> 1
                    shape.kind == "elevator" || shape.kind == "toilet" -> 2
                    shape.kind == "stair" -> 3
                    else -> 4
                }
                if (priority == 4 && zoom < 1.85f) continue
                val name = shape.name.substringBefore('（').substringBefore('/').replace("楼梯", "梯")
                    .replace("侧电梯组", "电梯").replace("教师休息室", "休息室")
                val pos = n?.let { project(it.p) } ?: path.getBounds().center
                val lift = when {
                    active || focused -> 16.dp
                    transfer -> 6.dp
                    else -> 0.dp
                }
                labels += Label(name, pos - Offset(0f, lift.toPx()), priority)
            }
            for (exit in exits) {
                val pos = project(exit.p)
                drawCircle(Color(0xFF116551), 3.dp.toPx(), pos)
                labels += Label(exit.name, pos - Offset(0f, 13.dp.toPx()), 2)
            }
            val routePath = route?.path
            if (routePath != null) {
                for (i in 0 until routePath.lastIndex) {
                    val a = routePath[i]
                    val b = routePath[i + 1]
                    if (a.f == floor && b.f == floor) {
                        val start = project(a.p)
                        val end = project(b.p)
                        drawLine(Color(0xFF2B68DD), start, end, 4.dp.toPx(), StrokeCap.Round)
                        val delta = end - start
                        if (delta.getDistance() > 28.dp.toPx()) {
                            val tip = (start + end) * .5f
                            val u = delta / delta.getDistance()
                            val side = Offset(-u.y, u.x) * 4.dp.toPx()
                            for (sign in listOf(-1f, 1f)) {
                                drawLine(Color(0xFF103F84), tip - u * 6.dp.toPx() + side * sign, tip, 2.6.dp.toPx(), StrokeCap.Round)
                            }
                        }
                    } else if (a.f == floor || b.f == floor) {
                        val where = project(if (a.f == floor) a.p else b.p)
                        drawCircle(Color.White, 6.dp.toPx(), where)
                        drawCircle(Color(0xFFDD7900), 4.dp.toPx(), where)
                    }
                }
            }
            for (n in listOfNotNull(from, to).filter { it.f == floor }) {
                drawCircle(Color.White, 8.dp.toPx(), project(n.p))
                drawCircle(if (n == from) Color(0xFF109571) else Color(0xFFDC445E), 6.dp.toPx(), project(n.p))
            }
            if (focusNode != null && focusNode.f == floor && focusNode != from && focusNode != to) {
                val pos = project(focusNode.p)
                drawCircle(Color.White, 8.dp.toPx(), pos)
                drawCircle(brandColor, 5.5.dp.toPx(), pos)
            }
            val occupied = mutableListOf<RectF>()
            val clipMinX = padLeft + 6.dp.toPx()
            val clipMaxX = (size.width - padRight - 6.dp.toPx()).coerceAtLeast(clipMinX + 40f)
            val clipMinY = padTop + 6.dp.toPx()
            val clipMaxY = (size.height - padBottom - 6.dp.toPx()).coerceAtLeast(clipMinY + 40f)
            for ((text, pos, priority) in labels.sortedBy { it.priority }) {
                paint.textSize = (if (priority == 0) 14.dp else 11.dp).toPx()
                paint.isFakeBoldText = priority <= 1
                val hw = paint.measureText(text) / 2 + 2.dp.toPx()
                val hh = paint.textSize * .69f
                if (pos.x !in clipMinX..clipMaxX || pos.y !in clipMinY..clipMaxY) continue
                val x = pos.x.coerceIn((clipMinX + hw).coerceAtMost(size.width / 2), (clipMaxX - hw).coerceAtLeast(size.width / 2))
                val y = pos.y.coerceIn(clipMinY + hh, (clipMaxY - hh).coerceAtLeast(clipMinY + hh))
                val rect = RectF(x - hw, y - hh, x + hw, y + hh)
                if (occupied.any { RectF.intersects(it, rect) }) continue
                occupied += rect
                val baseline = y - (paint.ascent() + paint.descent()) / 2
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 2.dp.toPx()
                paint.color = labelStroke
                drawContext.canvas.nativeCanvas.drawText(text, x, baseline, paint)
                paint.style = Paint.Style.FILL
                paint.color = labelFill
                drawContext.canvas.nativeCanvas.drawText(text, x, baseline, paint)
            }
        }
        if (large && !fillStage) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
            IconButton(onClick = { zoomBy(1.4f) }) { Icon(Icons.Outlined.Add, "放大", tint = BrandIcon) }
            IconButton(onClick = { zoomBy(.71f) }) { Icon(Icons.Outlined.Remove, "缩小", tint = BrandIcon) }
            IconButton(onClick = { frameRoute() }) { Icon(Icons.Outlined.CenterFocusStrong, "复位", tint = BrandIcon) }
        }
    }
}
