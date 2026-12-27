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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import top.kiespro.stdu.data.campusmap.*
import top.kiespro.stdu.ui.theme.BrandIcon
import top.kiespro.stdu.ui.theme.CardWhite
import kotlin.math.min

private class FloorBounds(shapes: List<MapShape>) {
    val left = shapes.minOf { s -> s.p.minOf { it[0] } }
    val right = shapes.maxOf { s -> s.p.maxOf { it[0] } }
    val bottom = shapes.minOf { s -> s.p.minOf { it[1] } }
    val top = shapes.maxOf { s -> s.p.maxOf { it[1] } }
    fun scale(w: Float, h: Float) = min(w / (right - left), h / (top - bottom)) * .91f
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
    data: CampusData, floor: String, route: MapRoute?, from: MapNode?, to: MapNode?, select: (MapNode) -> Unit,
) {
    val shapes = remember(floor) { data.floors.getValue(floor).sortedBy { if (it.kind == "corridor") 0 else 1 } }
    val exits = remember(floor) { data.nodes.filter { it.f == floor && it.kind == "exit" } }
    val bounds = remember(shapes) { FloorBounds(shapes) }
    var zoom by remember(floor) { mutableFloatStateOf(1f) }
    var pan by remember(floor) { mutableStateOf(Offset.Zero) }
    val onSelect by rememberUpdatedState(select)
    val paint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER } }
    fun zoomBy(factor: Float) {
        val next = (zoom * factor).coerceIn(1f, 8f)
        if (next <= 1.05f) pan = Offset.Zero else if (next < zoom) pan *= (next - 1) / (zoom - 1)
        zoom = next
    }

    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(CardWhite)) {
        Canvas(Modifier.fillMaxWidth().height(272.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xFFF1F6F5))
            .semantics { contentDescription = "楼层平面图，可点选房间，双指缩放" }
            .pointerInput(floor) {
                detectTapGestures { tap ->
                    val scale = bounds.scale(size.width.toFloat(), size.height.toFloat()) * zoom
                    val center = Offset(size.width / 2f, size.height / 2f) + pan
                    val exit = exits.firstOrNull { (bounds.project(it.p, center, scale) - tap).getDistance() < 10.dp.toPx() }
                    val x = (tap.x - center.x) / scale + (bounds.left + bounds.right) / 2
                    val y = (center.y - tap.y) / scale + (bounds.top + bounds.bottom) / 2
                    val hit = shapes.lastOrNull { it.node != null && it.containsPoint(x, y) }?.node
                    (exit ?: hit?.let(data.nodes::get))?.let(onSelect)
                }
            }
            .pointerInput(floor) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    var moved = Offset.Zero
                    var dragging = false
                    do {
                        val event = awaitPointerEvent()
                        val count = event.changes.count { it.pressed }
                        val delta = event.calculatePan()
                        moved += delta
                        // Single-finger vertical drags belong to the page until the map is enlarged.
                        if (count >= 2 || (zoom > 1.05f && moved.getDistance() > viewConfiguration.touchSlop)) dragging = true
                        if (dragging && count > 0) {
                            val old = zoom
                            zoom = (zoom * event.calculateZoom()).coerceIn(1f, 8f)
                            val pivot = event.calculateCentroid(useCurrent = false)
                            val offset = if (pivot.isSpecified) pivot - Offset(size.width / 2f, size.height / 2f) else Offset.Zero
                            val next = (pan - offset) * (zoom / old) + offset + delta
                            val limit = .55f * (zoom - 1f)
                            pan = Offset(next.x.coerceIn(-size.width * limit, size.width * limit),
                                next.y.coerceIn(-size.height * limit, size.height * limit))
                            event.changes.forEach { it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
        ) {
            val scale = bounds.scale(size.width, size.height) * zoom
            fun project(p: List<Float>) = bounds.project(p, center + pan, scale)
            val labels = mutableListOf<Label>()
            for (shape in shapes) {
                val n = shape.node?.let(data.nodes::get)
                val active = n != null && (n == from || n == to)
                val transfer = shape.via.isNotEmpty() && route?.connectors?.contains(floor to shape.via) == true
                val fill = when {
                    active -> if (n == from) Color(0xFF88DEC2) else Color(0xFFFFB9C7)
                    transfer -> Color(0xFF93C4FF)
                    shape.kind == "toilet" -> Color(0xFFBFDDFA)
                    shape.kind == "stair" || shape.kind == "elevator" -> Color(0xFFFFD99A)
                    shape.kind == "classroom" || shape.kind == "lecture_hall" -> Color(0xFFC4E7DF)
                    shape.kind == "corridor" || shape.kind == "hall" -> Color.White
                    else -> Color(0xFFE3EBEB)
                }
                val path = Path()
                shape.p.forEachIndexed { i, p ->
                    val v = project(p)
                    if (i == 0) path.moveTo(v.x, v.y) else path.lineTo(v.x, v.y)
                }
                path.close()
                drawPath(path, fill)
                drawPath(path, Color(0xFFA0BAB8), style = androidx.compose.ui.graphics.drawscope.Stroke(.6.dp.toPx()))
                if (shape.name.isEmpty()) continue
                val priority = when {
                    active || transfer -> 0
                    shape.name.all(Char::isDigit) -> 1
                    shape.kind == "elevator" || shape.kind == "toilet" -> 2
                    shape.kind == "stair" -> 3
                    else -> 4
                }
                if (priority == 4 && zoom < 1.85f) continue
                val name = shape.name.substringBefore('（').substringBefore('/').replace("楼梯", "梯")
                    .replace("侧电梯组", "电梯").replace("教师休息室", "休息室")
                val pos = n?.let { project(it.p) } ?: path.getBounds().center
                val lift = when {
                    active -> 16.dp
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
            route?.path?.zipWithNext { a, b ->
                if (a.f == floor && b.f == floor) {
                    drawLine(Color(0xFF1166D7), project(a.p), project(b.p), 4.dp.toPx(), StrokeCap.Round)
                }
            }
            for (n in listOfNotNull(from, to).filter { it.f == floor }) {
                drawCircle(Color.White, 8.dp.toPx(), project(n.p))
                drawCircle(if (n == from) Color(0xFF109571) else Color(0xFFDC445E), 6.dp.toPx(), project(n.p))
            }
            val occupied = mutableListOf<RectF>()
            for ((text, pos, priority) in labels.sortedBy { it.priority }) {
                paint.textSize = (if (priority == 0) 14.dp else 11.dp).toPx()
                paint.isFakeBoldText = priority <= 1
                val hw = paint.measureText(text) / 2 + 2.dp.toPx()
                val hh = paint.textSize * .69f
                val x = pos.x.coerceIn(hw.coerceAtMost(size.width / 2), (size.width - hw).coerceAtLeast(size.width / 2))
                val y = pos.y.coerceIn(hh, size.height - hh)
                if (pos.x !in 0f..size.width || pos.y !in -hh..size.height) continue
                val rect = RectF(x - hw, y - hh, x + hw, y + hh)
                if (occupied.any { RectF.intersects(it, rect) }) continue
                occupied += rect
                val baseline = y - (paint.ascent() + paint.descent()) / 2
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 2.dp.toPx()
                paint.color = android.graphics.Color.WHITE
                drawContext.canvas.nativeCanvas.drawText(text, x, baseline, paint)
                paint.style = Paint.Style.FILL
                paint.color = 0xFF183F40.toInt()
                drawContext.canvas.nativeCanvas.drawText(text, x, baseline, paint)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
            IconButton(onClick = { zoomBy(1.4f) }) { Icon(Icons.Outlined.Add, "放大", tint = BrandIcon) }
            IconButton(onClick = { zoomBy(.71f) }) { Icon(Icons.Outlined.Remove, "缩小", tint = BrandIcon) }
            IconButton(onClick = { zoom = 1f; pan = Offset.Zero }) { Icon(Icons.Outlined.CenterFocusStrong, "复位", tint = BrandIcon) }
        }
    }
}
