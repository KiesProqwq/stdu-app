package top.kiespro.stdu.ui.schedule

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.kiespro.stdu.data.model.CourseNote
import top.kiespro.stdu.ui.glass.HapticType
import top.kiespro.stdu.ui.glass.liquidPress
import top.kiespro.stdu.ui.theme.*

/**
 * 课程笔记的「查看页」。
 *
 * 之前点列表直接进编辑器，图片只能看到 72dp 的缩略图、正文被输入框挤成三行，
 * 记录变成「自己的东西都看不全」。查看页只负责读：大图、全文、提醒时间，
 * 想改再点右上角的笔。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NoteViewSheet(
    courseName: String,
    note: CourseNote,
    onDismiss: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = SheetColor,
    ) {
        NoteViewContent(
            courseName = courseName,
            note = note,
            onEdit = onEdit,
            onDelete = onDelete,
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp)
                .padding(bottom = 26.dp),
        )
    }
}

/** 可复用的课程笔记只读查看内容（供底部抽屉与宽屏侧栏内联查看共用）。 */
@Composable
internal fun NoteViewContent(
    courseName: String,
    note: CourseNote,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    onToggleDone: (() -> Unit)? = null,
    onCourseClick: (() -> Unit)? = null,
) {
    var viewerPath by remember(note.id) { mutableStateOf<String?>(null) }
    Column(modifier = modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (onBack != null) {
                Icon(
                    Icons.AutoMirrored.Outlined.ArrowBack,
                    "返回",
                    tint = InkDark,
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .liquidPress(pressedScale = 0.9f, onClick = onBack)
                        .padding(7.dp),
                )
                Spacer(Modifier.width(4.dp))
            }
            CourseMonogram(courseName, size = 34.dp, corner = 11.dp, fontSize = 15.sp)
            Spacer(Modifier.width(9.dp))
            Column(Modifier.weight(1f)) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    NoteKindChip(note.kind)
                    Text(
                        courseName,
                        fontSize = 11.5.sp,
                        lineHeight = 15.sp,
                        color = if (onCourseClick != null) BrandAccentText else InkGray,
                        fontWeight = if (onCourseClick != null) FontWeight.Medium else FontWeight.Normal,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .then(
                                if (onCourseClick != null) {
                                    Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .liquidPress(pressedScale = 0.95f, haptic = HapticType.TICK, onClick = onCourseClick)
                                        .padding(horizontal = 3.dp, vertical = 1.dp)
                                } else {
                                    Modifier
                                }
                            ),
                    )
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    if (note.done) "已完成" else "未完成",
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (note.done) InkGray else InkDark,
                    modifier = Modifier.then(
                        if (onToggleDone != null) {
                            Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .liquidPress(pressedScale = 0.94f, haptic = HapticType.TICK, onClick = onToggleDone)
                                .padding(horizontal = 3.dp, vertical = 1.dp)
                        } else {
                            Modifier
                        }
                    ),
                )
            }
            Icon(
                Icons.Outlined.EditNote,
                "编辑",
                tint = InkDark,
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .liquidPress(pressedScale = 0.9f, onClick = onEdit)
                    .padding(8.dp),
            )
            Icon(
                Icons.Outlined.DeleteOutline,
                "删除",
                tint = InkGray,
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .liquidPress(pressedScale = 0.9f, haptic = HapticType.REJECT, onClick = onDelete)
                    .padding(8.dp),
            )
        }

        if (note.remindAt != null) {
            Spacer(Modifier.height(12.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(GlassControlColor)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.NotificationsNone, null, Modifier.size(15.dp), tint = InkMid)
                Spacer(Modifier.width(8.dp))
                Text(
                    "提醒 ${formatRemind(note.remindAt)}" +
                        note.remindText.takeIf { it.isNotBlank() && it != "自定义" }?.let { " · $it" }.orEmpty(),
                    fontSize = 12.5.sp,
                    lineHeight = 17.sp,
                    color = InkDark,
                )
            }
        }

        Spacer(Modifier.height(14.dp))
        Text(
            note.content.ifBlank { if (note.images.isNotEmpty()) "（只有图片）" else "（空）" },
            fontSize = 14.5.sp,
            lineHeight = 22.sp,
            color = if (note.done) InkMid else InkDark,
        )

        if (note.images.isNotEmpty()) {
            Spacer(Modifier.height(14.dp))
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                note.images.forEach { path ->
                    NoteBigImage(path) { viewerPath = path }
                }
            }
            Spacer(Modifier.height(6.dp))
            Text("点图片看大图", fontSize = 11.sp, lineHeight = 15.sp, color = InkGray)
        }
    }
    viewerPath?.let { path ->
        FullScreenImage(path, onDismiss = { viewerPath = null })
    }
}

/**
 * 图片预览：铺满宽度，高度封顶 220dp。
 *
 * 长截图（手机竖屏整页）按原比例铺满后能占满两三屏，一条笔记要滑很久；
 * 缩到高度上限又会只剩窄窄一条、右边一大片空白。所以长图统一「铺满宽 + 从顶部裁」，
 * 看起来像一页纸的开头，想看全就点开全屏。
 */
/** 笔记图片降采样解码与内存 LRU 缓存（按目标边长采样，避免主线程 I/O 与高像素 OOM）。 */
internal object NoteBitmapCache {
    private const val MAX_CACHE_BYTES = 16 * 1024 * 1024
    private val cache = object : LruCache<String, ImageBitmap>(MAX_CACHE_BYTES) {
        override fun sizeOf(key: String, value: ImageBitmap): Int =
            (value.width.toLong() * value.height.toLong() * 4L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    fun get(path: String, maxSidePx: Int): ImageBitmap? = cache.get("$path@$maxSidePx")

    internal fun computeInSampleSize(rawWidth: Int, rawHeight: Int, maxSidePx: Int): Int {
        if (rawWidth <= 0 || rawHeight <= 0 || maxSidePx <= 0) return 1
        var sample = 1
        while (rawWidth / (sample * 2) >= maxSidePx || rawHeight / (sample * 2) >= maxSidePx) {
            sample *= 2
        }
        return sample
    }

    fun decode(path: String, maxSidePx: Int): ImageBitmap? {
        val key = "$path@$maxSidePx"
        cache.get(key)?.let { return it }
        val decoded = runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            val opts = BitmapFactory.Options().apply {
                inSampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, maxSidePx)
            }
            BitmapFactory.decodeFile(path, opts)?.asImageBitmap()
        }.getOrNull() ?: return null
        cache.put(key, decoded)
        return decoded
    }
}

@Composable
internal fun rememberNoteImageBitmap(path: String, maxSidePx: Int): ImageBitmap? {
    val cached = remember(path, maxSidePx) { NoteBitmapCache.get(path, maxSidePx) }
    val loaded by produceState<ImageBitmap?>(initialValue = cached, key1 = path, key2 = maxSidePx) {
        if (value == null) {
            value = withContext(Dispatchers.IO) { NoteBitmapCache.decode(path, maxSidePx) }
        }
    }
    return loaded
}

@Composable
private fun NoteBigImage(path: String, onClick: () -> Unit) {
    val bitmap = rememberNoteImageBitmap(path, maxSidePx = 1080)
    if (bitmap == null) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(120.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(GlassControlColor)
                .border(1.dp, GlassEdge, RoundedCornerShape(14.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Outlined.Image, null, Modifier.size(22.dp), tint = InkGray)
        }
        return
    }
    val ratio = bitmap.width.toFloat() / bitmap.height.toFloat().coerceAtLeast(1f)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val cap = 220.dp
        val natural = maxWidth / ratio
        val tall = natural > cap
        val h = if (tall) cap else natural
        Box(
            Modifier
                .fillMaxWidth()
                .height(h)
                .clip(RoundedCornerShape(14.dp))
                .background(Color.Black.copy(alpha = 0.04f))
                .border(1.dp, GlassEdge, RoundedCornerShape(14.dp))
                .clickable(onClick = onClick),
        ) {
            Image(
                bitmap,
                contentDescription = "笔记图片",
                modifier = Modifier.fillMaxSize(),
                // 长图从顶部裁：笔记重点通常在第一行
                contentScale = if (tall) ContentScale.Crop else ContentScale.Fit,
                alignment = Alignment.TopCenter,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FullScreenImage(path: String, onDismiss: () -> Unit) {
    val bitmap = rememberNoteImageBitmap(path, maxSidePx = 1920)
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black)
                .clickable(onClick = onDismiss),
        ) {
            if (bitmap != null) {
                Image(
                    bitmap,
                    contentDescription = "笔记图片",
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(vertical = 40.dp),
                    contentScale = ContentScale.Fit,
                )
            }
            Icon(
                Icons.Outlined.Close,
                "关闭",
                tint = Color.White,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(18.dp)
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.14f))
                    .liquidPress(pressedScale = 0.9f, onClick = onDismiss)
                    .padding(9.dp),
            )
        }
    }
}
