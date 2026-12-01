package top.kiespro.stdu.ui.scanner

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.util.Size
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas as ComposeCanvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.FlashlightOff
import androidx.compose.material.icons.outlined.FlashlightOn
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import top.kiespro.stdu.ui.theme.TimetableTheme
import com.google.mlkit.vision.barcode.BarcodeScanner
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.ZoomSuggestionOptions
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume

/**
 * Drop-in ActivityResultContract for high-sensitivity WeChat-style QR scanning:
 * - Bundled ML Kit Barhopper CNN engine (offline, no Google Play Services required)
 * - Full-screen 720p/1080p frame detection (no center crop box limitation)
 * - Automatic lens zoom onto distant/small QR codes + pinch/double-tap zoom + tap-to-focus
 * - Gallery photo/screenshot QR recognition with quiet-zone & color-inversion fallback
 */
class QrScannerContract : ActivityResultContract<String, String?>() {
    override fun createIntent(context: Context, input: String): Intent =
        Intent(context, QrScannerActivity::class.java).putExtra(EXTRA_PROMPT, input)

    override fun parseResult(resultCode: Int, intent: Intent?): String? =
        if (resultCode == Activity.RESULT_OK) intent?.getStringExtra(EXTRA_RESULT) else null

    companion object {
        const val EXTRA_PROMPT = "prompt"
        const val EXTRA_RESULT = "qr_result"
    }
}

class QrScannerActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val prompt = intent.getStringExtra(QrScannerContract.EXTRA_PROMPT).orEmpty().ifBlank { "将二维码放入视野即可自动识别" }
        setContent {
            TimetableTheme {
                QrScannerScreen(
                    prompt = prompt,
                    onResult = { value ->
                        setResult(RESULT_OK, Intent().putExtra(QrScannerContract.EXTRA_RESULT, value))
                        finish()
                    },
                    onClose = ::finish,
                )
            }
        }
    }
}

@SuppressLint("ClickableViewAccessibility")
@Composable
private fun QrScannerScreen(
    prompt: String,
    onResult: (String) -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED,
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        hasCameraPermission = it
    }
    LaunchedEffect(Unit) {
        if (!hasCameraPermission) permissionLauncher.launch(Manifest.permission.CAMERA)
    }

    val cameraRef = remember { AtomicReference<Camera?>(null) }
    val lastAutoZoomMs = remember { AtomicLong(0L) }
    val completed = remember { AtomicBoolean(false) }

    var torchEnabled by remember { mutableStateOf(false) }
    var hasFlash by remember { mutableStateOf(false) }
    var decodingImage by remember { mutableStateOf(false) }
    var hintMessage by remember { mutableStateOf<String?>(null) }
    var hitDetected by remember { mutableStateOf(false) }
    var focusRingPoint by remember { mutableStateOf<Offset?>(null) }

    fun deliverResult(raw: String) {
        if (raw.isBlank() || !completed.compareAndSet(false, true)) return
        hitDetected = true
        view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        scope.launch {
            delay(90)
            onResult(raw)
        }
    }

    val galleryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null || completed.get()) return@rememberLauncherForActivityResult
        decodingImage = true
        hintMessage = null
        scope.launch {
            val decoded = withContext(Dispatchers.Default) { decodeQrFromUri(context, uri) }
            decodingImage = false
            if (!decoded.isNullOrBlank()) {
                deliverResult(decoded)
            } else {
                hintMessage = "未在所选图片中识别到二维码，请换一张清晰的截图或原图"
            }
        }
    }

    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.PERFORMANCE
        }
    }

    // Pinch-to-zoom + double-tap quick zoom + single-tap focus metering.
    DisposableEffect(previewView) {
        val scaleDetector = ScaleGestureDetector(
            context,
            object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScale(detector: ScaleGestureDetector): Boolean {
                    val cam = cameraRef.get() ?: return false
                    val state = cam.cameraInfo.zoomState.value ?: return false
                    val next = (state.zoomRatio * detector.scaleFactor)
                        .coerceIn(state.minZoomRatio, state.maxZoomRatio.coerceAtMost(6f))
                    cam.cameraControl.setZoomRatio(next)
                    return true
                }
            },
        )
        val gestureDetector = GestureDetector(
            context,
            object : GestureDetector.SimpleOnGestureListener() {
                override fun onDoubleTap(e: MotionEvent): Boolean {
                    val cam = cameraRef.get() ?: return false
                    val state = cam.cameraInfo.zoomState.value ?: return false
                    val target = if (state.zoomRatio > 1.5f) 1.0f else 2.5f.coerceAtMost(state.maxZoomRatio)
                    cam.cameraControl.setZoomRatio(target)
                    return true
                }

                override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                    val cam = cameraRef.get() ?: return false
                    val point = previewView.meteringPointFactory.createPoint(e.x, e.y)
                    val action = FocusMeteringAction.Builder(
                        point,
                        FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE,
                    ).setAutoCancelDuration(3, TimeUnit.SECONDS).build()
                    cam.cameraControl.startFocusAndMetering(action)
                    focusRingPoint = Offset(e.x, e.y)
                    scope.launch {
                        delay(700)
                        focusRingPoint = null
                    }
                    return true
                }
            },
        )
        previewView.setOnTouchListener { _, event ->
            scaleDetector.onTouchEvent(event)
            gestureDetector.onTouchEvent(event)
            true
        }
        onDispose { previewView.setOnTouchListener(null) }
    }

    DisposableEffect(hasCameraPermission) {
        if (!hasCameraPermission) return@DisposableEffect onDispose { }
        val executor = Executors.newSingleThreadExecutor()
        val disposed = AtomicBoolean(false)

        val scannerOptions = BarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
            .setZoomSuggestionOptions(
                ZoomSuggestionOptions.Builder { suggestedRatio ->
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastAutoZoomMs.get() < 180L) return@Builder false
                    val cam = cameraRef.get() ?: return@Builder false
                    val maxZoom = cam.cameraInfo.zoomState.value?.maxZoomRatio?.coerceAtMost(5f) ?: 4f
                    val target = suggestedRatio.coerceIn(1f, maxZoom)
                    lastAutoZoomMs.set(now)
                    cam.cameraControl.setZoomRatio(target)
                    true
                }.setMaxSupportedZoomRatio(5f).build(),
            )
            .build()
        val scanner = BarcodeScanning.getClient(scannerOptions)

        val mainExecutor = ContextCompat.getMainExecutor(context)
        val providerFuture = ProcessCameraProvider.getInstance(context)
        providerFuture.addListener({
            if (disposed.get()) return@addListener
            val provider = runCatching { providerFuture.get() }.getOrNull() ?: return@addListener

            val resolutionSelector = ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
                .setResolutionStrategy(
                    ResolutionStrategy(
                        Size(1280, 720),
                        ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                    ),
                )
                .build()

            val preview = Preview.Builder()
                .setResolutionSelector(resolutionSelector)
                .build()
                .also { it.surfaceProvider = previewView.surfaceProvider }

            val analysis = ImageAnalysis.Builder()
                .setResolutionSelector(resolutionSelector)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()

            analysis.setAnalyzer(executor) { proxy ->
                processCameraFrame(proxy, scanner, completed) { raw ->
                    mainExecutor.execute { if (!disposed.get()) deliverResult(raw) }
                }
            }

            runCatching {
                provider.unbindAll()
                val cam = provider.bindToLifecycle(
                    lifecycleOwner,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    analysis,
                )
                cameraRef.set(cam)
                hasFlash = cam.cameraInfo.hasFlashUnit()
            }
        }, mainExecutor)

        onDispose {
            disposed.set(true)
            cameraRef.set(null)
            runCatching { if (providerFuture.isDone) providerFuture.get().unbindAll() }
            runCatching { scanner.close() }
            executor.shutdownNow()
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (hasCameraPermission) {
            AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
            ScannerOverlay(hitDetected = hitDetected, focusPoint = focusRingPoint)
        } else {
            Column(
                modifier = Modifier.align(Alignment.Center).padding(horizontal = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text("需要相机权限才能实时扫码，你也可以直接从相册选图识别", color = Color.White, fontSize = 14.sp)
                Button(onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) }) {
                    Text("开启相机权限")
                }
            }
        }

        // Top Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = onClose,
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.42f)),
            ) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回", tint = Color.White)
            }
            Text(
                text = prompt,
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 12.dp),
            )
        }

        // Bottom Controls (Torch + Gallery + Hint)
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 28.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            hintMessage?.let { msg ->
                Text(
                    text = msg,
                    color = Color(0xFFFFD54F),
                    fontSize = 13.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.Black.copy(alpha = 0.68f))
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                )
            }
            Text(
                text = "全屏自动识别 · 远距自动放大 · 双击变焦",
                color = Color.White.copy(alpha = 0.78f),
                fontSize = 12.sp,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (hasFlash) {
                    ScannerActionPill(
                        icon = if (torchEnabled) Icons.Outlined.FlashlightOn else Icons.Outlined.FlashlightOff,
                        label = if (torchEnabled) "已开灯" else "手电筒",
                        active = torchEnabled,
                        onClick = {
                            val next = !torchEnabled
                            torchEnabled = next
                            cameraRef.get()?.cameraControl?.enableTorch(next)
                        },
                    )
                }
                ScannerActionPill(
                    icon = Icons.Outlined.PhotoLibrary,
                    label = "相册识图",
                    active = false,
                    onClick = { galleryLauncher.launch("image/*") },
                )
            }
        }

        if (decodingImage) {
            Box(
                modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = Color(0xFF07C160))
                    Spacer(Modifier.height(12.dp))
                    Text("正在识别图中二维码…", color = Color.White, fontSize = 14.sp)
                }
            }
        }
    }
}

@Composable
private fun ScannerOverlay(hitDetected: Boolean, focusPoint: Offset?) {
    val transition = rememberInfiniteTransition(label = "scanLine")
    val progress by transition.animateFloat(
        initialValue = 0.22f,
        targetValue = 0.68f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2100, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "scanY",
    )
    ComposeCanvas(Modifier.fillMaxSize()) {
        val lineY = size.height * progress
        val lineBrush = Brush.horizontalGradient(
            colors = listOf(
                Color.Transparent,
                Color(0xFF07C160).copy(alpha = 0.85f),
                Color(0xFF5CE69C),
                Color(0xFF07C160).copy(alpha = 0.85f),
                Color.Transparent,
            ),
            startX = size.width * 0.08f,
            endX = size.width * 0.92f,
        )
        if (!hitDetected) {
            drawLine(
                brush = lineBrush,
                start = Offset(size.width * 0.08f, lineY),
                end = Offset(size.width * 0.92f, lineY),
                strokeWidth = 3.dp.toPx(),
            )
        } else {
            drawCircle(
                color = Color.White,
                radius = 22.dp.toPx(),
                center = center,
            )
            drawCircle(
                color = Color(0xFF07C160),
                radius = 18.dp.toPx(),
                center = center,
            )
        }
        focusPoint?.let { pt ->
            drawCircle(
                color = Color.White.copy(alpha = 0.85f),
                radius = 26.dp.toPx(),
                center = pt,
                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.5.dp.toPx()),
            )
        }
    }
}

@Composable
private fun ScannerActionPill(
    icon: ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(CircleShape)
                .background(if (active) Color(0xFF07C160) else Color.Black.copy(alpha = 0.52f))
                .border(1.dp, Color.White.copy(alpha = 0.24f), CircleShape)
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = label, tint = Color.White, modifier = Modifier.size(26.dp))
        }
        Text(label, color = Color.White, fontSize = 12.sp)
    }
}

@androidx.annotation.OptIn(androidx.camera.core.ExperimentalGetImage::class)
private fun processCameraFrame(
    proxy: ImageProxy,
    scanner: BarcodeScanner,
    completed: AtomicBoolean,
    onFound: (String) -> Unit,
) {
    if (completed.get()) {
        proxy.close()
        return
    }
    val mediaImage = proxy.image
    if (mediaImage == null) {
        proxy.close()
        return
    }
    val image = InputImage.fromMediaImage(mediaImage, proxy.imageInfo.rotationDegrees)
    scanner.process(image)
        .addOnSuccessListener { barcodes ->
            val raw = barcodes.firstNotNullOfOrNull { it.rawValue?.trim()?.takeIf(String::isNotEmpty) }
            if (raw != null) onFound(raw)
        }
        .addOnCompleteListener {
            proxy.close()
        }
}

/**
 * Multi-pass gallery image QR decoder:
 * 1. Direct InputImage.fromFilePath
 * 2. Downsampled Bitmap + 48px white quiet-zone border (fixes tight screenshot crops with no margin)
 * 3. Color-inverted Bitmap + quiet-zone border (fixes dark-mode / white-on-black QR codes)
 */
private suspend fun decodeQrFromUri(context: Context, uri: Uri): String? {
    val scanner = BarcodeScanning.getClient(
        BarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build(),
    )
    try {
        runCatching { InputImage.fromFilePath(context, uri) }.getOrNull()?.let { direct ->
            scanSingleImage(scanner, direct)?.let { return it }
        }
        val bitmap = loadSampledBitmap(context, uri, maxSide = 1600) ?: return null
        try {
            val padded = padWithWhiteBorder(bitmap, borderPx = 48)
            try {
                scanSingleImage(scanner, InputImage.fromBitmap(padded, 0))?.let { return it }
            } finally {
                if (padded !== bitmap) padded.recycle()
            }
            val inverted = invertWithWhiteBorder(bitmap, borderPx = 48)
            try {
                scanSingleImage(scanner, InputImage.fromBitmap(inverted, 0))?.let { return it }
            } finally {
                inverted.recycle()
            }
        } finally {
            bitmap.recycle()
        }
        return null
    } finally {
        runCatching { scanner.close() }
    }
}

private suspend fun scanSingleImage(scanner: BarcodeScanner, image: InputImage): String? =
    suspendCancellableCoroutine { cont ->
        scanner.process(image)
            .addOnSuccessListener { list ->
                val hit = list.firstNotNullOfOrNull { it.rawValue?.trim()?.takeIf(String::isNotEmpty) }
                if (cont.isActive) cont.resume(hit)
            }
            .addOnFailureListener {
                if (cont.isActive) cont.resume(null)
            }
    }

private fun loadSampledBitmap(context: Context, uri: Uri, maxSide: Int): Bitmap? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (bounds.outWidth / sample > maxSide || bounds.outHeight / sample > maxSide) {
        sample *= 2
    }
    val opts = BitmapFactory.Options().apply {
        inSampleSize = sample
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
}.getOrNull()

private fun padWithWhiteBorder(src: Bitmap, borderPx: Int): Bitmap {
    val out = Bitmap.createBitmap(src.width + borderPx * 2, src.height + borderPx * 2, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    canvas.drawColor(android.graphics.Color.WHITE)
    canvas.drawBitmap(src, borderPx.toFloat(), borderPx.toFloat(), null)
    return out
}

private fun invertWithWhiteBorder(src: Bitmap, borderPx: Int): Bitmap {
    val out = Bitmap.createBitmap(src.width + borderPx * 2, src.height + borderPx * 2, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    canvas.drawColor(android.graphics.Color.WHITE)
    val invertMatrix = ColorMatrix(
        floatArrayOf(
            -1f, 0f, 0f, 0f, 255f,
            0f, -1f, 0f, 0f, 255f,
            0f, 0f, -1f, 0f, 255f,
            0f, 0f, 0f, 1f, 0f,
        ),
    )
    val paint = Paint().apply { colorFilter = ColorMatrixColorFilter(invertMatrix) }
    canvas.drawBitmap(src, borderPx.toFloat(), borderPx.toFloat(), paint)
    return out
}
