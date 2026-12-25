package app.fresence.platform.qr

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageProxy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.fresence.AndroidPlatform
import app.fresence.R
import app.fresence.app
import app.fresence.card.resources.action_close
import app.fresence.platform.settings.hasCameraHardware
import app.fresence.platform.settings.hasCameraPermission
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.photo_source_gallery
import app.fresence.uikit.FilledTonalButton
import app.fresence.uikit.IconButton
import app.fresence.uikit.Symbol
import app.fresence.uikit.theme.FresenceTheme
import app.fresence.uikit.theme.Motion
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.google.zxing.LuminanceSource
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.RGBLuminanceSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import android.util.Size as PixelSize
import app.fresence.card.resources.Res as CardRes
import org.jetbrains.compose.resources.stringResource as resource

private const val EXTRA_QR_TEXT = "qr_text"
private const val STILL_MAX_PX = 2048
private const val WINDOW_FRACTION = 0.7f
private const val MASK_ALPHA = 0.6f
private val WINDOW_CORNER = 24.dp
private val WINDOW_STROKE = 3.dp
private val ANALYSIS_SIZE = PixelSize(1280, 720)

class ScanQr : ActivityResultContract<Unit, String?>() {
    override fun createIntent(context: Context, input: Unit) = Intent(context, QrScanActivity::class.java)

    override fun parseResult(resultCode: Int, intent: Intent?): String? = intent?.takeIf { resultCode == Activity.RESULT_OK }?.getStringExtra(EXTRA_QR_TEXT)
}

class QrScanActivity : ComponentActivity() {
    private val delivered = AtomicBoolean(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val platform = AndroidPlatform(app)
        setContent {
            FresenceTheme(platform.dynamicColors) {
                QrScanScreen(onText = ::deliver, onClose = ::finish)
            }
        }
    }

    private fun deliver(text: String) {
        if (!delivered.compareAndSet(false, true)) return
        setResult(RESULT_OK, Intent().putExtra(EXTRA_QR_TEXT, text))
        finish()
    }
}

@Composable
private fun QrScanScreen(onText: (String) -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val hasCamera = remember { hasCameraHardware(context) }
    var granted by remember { mutableStateOf(hasCameraPermission(context)) }
    var notFound by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(RequestPermission()) { granted = it }
    val gallery = rememberLauncherForActivityResult(PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val text = decodeImage(context, uri)
            if (text != null) onText(text) else notFound = true
        }
    }
    LaunchedEffect(Unit) {
        if (hasCamera && !granted) permission.launch(Manifest.permission.CAMERA)
    }
    val scanning = hasCamera && granted
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AnimatedVisibility(scanning, Modifier.fillMaxSize(), enter = fadeIn(MaterialTheme.motionScheme.defaultEffectsSpec()), exit = ExitTransition.None) {
            Box(Modifier.fillMaxSize()) {
                Viewfinder(onText, Modifier.fillMaxSize())
                Window(Modifier.fillMaxSize())
            }
        }
        IconButton(onClose, Modifier.windowInsetsPadding(WindowInsets.systemBars).padding(8.dp)) {
            Symbol("close", tint = Color.White, contentDescription = resource(CardRes.string.action_close))
        }
        Column(
            Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.systemBars).padding(horizontal = 24.dp, vertical = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val hint = when {
                notFound -> R.string.qr_scan_not_found
                scanning -> R.string.qr_scan_hint
                else -> R.string.qr_scan_no_camera
            }
            AnimatedContent(hint, transitionSpec = { fadeIn(Motion.swapIn) togetherWith fadeOut(Motion.swapOut) }, label = "qr_hint") { shown ->
                Text(stringResource(shown), color = Color.White, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
            }
            FilledTonalButton({ gallery.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) }) {
                Symbol("photo_library", size = 18.dp)
                Spacer(Modifier.size(8.dp))
                Text(resource(Res.string.photo_source_gallery))
            }
        }
    }
}

@Composable
@Suppress("ktlint:compose:modifier-without-default-check")
internal fun InlineQrScanner(onText: (String) -> Unit, onUnavailable: () -> Unit, modifier: Modifier) {
    val context = LocalContext.current
    val hasCamera = remember { hasCameraHardware(context) }
    var granted by remember { mutableStateOf(hasCameraPermission(context)) }
    val unavailable by rememberUpdatedState(onUnavailable)
    val permission = rememberLauncherForActivityResult(RequestPermission()) { if (it) granted = true else unavailable() }
    LaunchedEffect(Unit) {
        when {
            !hasCamera -> unavailable()
            !granted -> permission.launch(Manifest.permission.CAMERA)
        }
    }
    Box(modifier) {
        if (hasCamera && granted) {
            Viewfinder(onText, Modifier.matchParentSize())
            Window(Modifier.matchParentSize())
        }
    }
}

@Composable
@Suppress("ktlint:compose:modifier-without-default-check")
private fun Window(modifier: Modifier) {
    Canvas(modifier.graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)) {
        val side = size.width * WINDOW_FRACTION
        val window = Rect(Offset((size.width - side) / 2, (size.height - side) / 2), Size(side, side))
        val corner = CornerRadius(WINDOW_CORNER.toPx())
        drawRect(Color.Black.copy(alpha = MASK_ALPHA))
        drawRoundRect(Color.Transparent, window.topLeft, window.size, corner, blendMode = BlendMode.Clear)
        drawRoundRect(Color.White, window.topLeft, window.size, corner, style = Stroke(WINDOW_STROKE.toPx()))
    }
}

@Composable
@Suppress("ktlint:compose:modifier-without-default-check")
private fun Viewfinder(onText: (String) -> Unit, modifier: Modifier) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val latest by rememberUpdatedState(onText)
    val controller = remember {
        LifecycleCameraController(context).apply {
            setEnabledUseCases(CameraController.IMAGE_ANALYSIS)
            imageAnalysisResolutionSelector = ResolutionSelector.Builder()
                .setResolutionStrategy(ResolutionStrategy(ANALYSIS_SIZE, ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
                .build()
        }
    }
    DisposableEffect(controller, owner) {
        val analysis = Executors.newSingleThreadExecutor()
        val main = ContextCompat.getMainExecutor(context)
        controller.setImageAnalysisAnalyzer(analysis) { image ->
            val text = decodeQr(image.use { it.luminance() }, QrEffort.FRAME)
            if (text != null) main.execute { latest(text) }
        }
        controller.initializationFuture.addListener({
            if (!controller.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)) controller.cameraSelector = CameraSelector.DEFAULT_FRONT_CAMERA
        }, main)
        controller.bindToLifecycle(owner)
        onDispose {
            controller.unbind()
            controller.clearImageAnalysisAnalyzer()
            analysis.shutdown()
        }
    }
    AndroidView(
        factory = { viewContext ->
            PreviewView(viewContext).apply {
                scaleType = PreviewView.ScaleType.FILL_CENTER
                this.controller = controller
            }
        },
        modifier = modifier,
    )
}

private fun ImageProxy.luminance(): LuminanceSource {
    val luma = planes[0]
    val data = ByteArray(luma.rowStride * height)
    luma.buffer.get(data, 0, minOf(data.size, luma.buffer.remaining()))
    return PlanarYUVLuminanceSource(data, luma.rowStride, height, 0, 0, width, height, false)
}

private fun Bitmap.luminance(): LuminanceSource {
    val pixels = IntArray(width * height)
    getPixels(pixels, 0, width, 0, 0, width, height)
    return RGBLuminanceSource(width, height, pixels)
}

private suspend fun decodeImage(context: Context, uri: Uri): String? {
    val request = ImageRequest.Builder(context)
        .data(uri)
        .size(STILL_MAX_PX)
        .allowHardware(false)
        .build()
    val bitmap = (SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image?.toBitmap() ?: return null
    return withContext(Dispatchers.Default) { decodeQr(bitmap.luminance(), QrEffort.STILL) }
}
