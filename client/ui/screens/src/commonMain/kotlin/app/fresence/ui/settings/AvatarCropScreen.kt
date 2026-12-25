package app.fresence.ui.settings

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.fresence.model.CropRect
import app.fresence.ui.RetryAction
import app.fresence.ui.avatar.Avatar
import app.fresence.ui.model.Presence
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.avatar_crop_hint
import app.fresence.ui.resources.avatar_crop_save
import app.fresence.ui.resources.avatar_crop_title
import app.fresence.ui.resources.avatar_rotate
import app.fresence.ui.resources.avatar_save_failed
import app.fresence.ui.resources.avatar_save_too_large
import app.fresence.ui.resources.status_online
import app.fresence.uikit.BackHandler
import app.fresence.uikit.Button
import app.fresence.uikit.FilledTonalIconButton
import app.fresence.uikit.FresenceTopBar
import app.fresence.uikit.NoticeAnchor
import app.fresence.uikit.ScreenColumnWidth
import app.fresence.uikit.Symbol
import app.fresence.uikit.Tooltip
import app.fresence.uikit.failedTint
import app.fresence.uikit.scroll.wheelNotches
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.cardSurface
import org.jetbrains.compose.resources.stringResource
import kotlin.math.pow
import androidx.compose.ui.graphics.Canvas as BitmapCanvas

private const val WHEEL_ZOOM_STEP = 1.1f
private const val MAX_CROP_ZOOM = 32f
private const val QUARTER_TURN_DEGREES = 90f
private const val QUARTER_TURNS = 4
private const val PREVIEW_PIXELS = 160
private const val SCRIM_ALPHA = 0.6f

@Composable
fun AvatarCropScreen(
    preview: ImageBitmap,
    previewToSourceScale: Float,
    onSave: (CropRect) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    working: Boolean = false,
    saveFailure: AvatarSaveFailure? = null,
    name: String = "",
) {
    BackHandler { if (!working) onCancel() }
    require(previewToSourceScale.isFinite() && previewToSourceScale > 0f)
    var turns by remember(preview) { mutableIntStateOf(0) }
    val imageSize = IntSize(preview.width, preview.height).turned(turns)
    var viewSize by remember { mutableStateOf(IntSize.Zero) }
    val density = LocalDensity.current
    val diameter = minOf(minOf(viewSize.width, viewSize.height) * 0.85f, with(density) { 360.dp.toPx() }).coerceAtLeast(1f)
    var crop by remember(preview, diameter, turns) { mutableStateOf(clampCrop(imageSize, diameter)) }
    val viewCenter = Offset(viewSize.width / 2f, viewSize.height / 2f)
    fun transform(centroid: Offset, zoom: Float, pan: Offset) {
        val cover = diameter / minOf(imageSize.width, imageSize.height)
        val next = (crop.scale * zoom).coerceIn(cover, cover * MAX_CROP_ZOOM)
        crop = transformCrop(imageSize, diameter, crop, centroid - viewCenter, pan, next / crop.scale)
    }
    val gestures = rememberTransformableState { centroid, zoom, pan, _ ->
        transform(if (centroid.isSpecified) centroid else viewCenter, zoom, pan)
    }
    val save = { onSave(cropRect(imageSize, diameter, crop.offset, crop.scale, previewToSourceScale).copy(quarterTurns = turns)) }
    val hint = stringResource(Res.string.avatar_crop_hint)
    val scrim = MaterialTheme.colorScheme.scrim
    val result = remember(preview, crop, turns, diameter) { croppedBitmap(preview, crop, turns, diameter) }
    Scaffold(
        modifier = modifier,
        topBar = { FresenceTopBar({ if (!working) onCancel() }) { Text(stringResource(Res.string.avatar_crop_title)) } },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding), horizontalAlignment = Alignment.CenterHorizontally) {
            Canvas(
                Modifier.weight(1f).fillMaxWidth().background(scrim).clipToBounds()
                    .semantics { contentDescription = hint }
                    .onSizeChanged { viewSize = it }
                    .pointerInput(preview, viewSize, diameter) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent()
                                if (event.type != PointerEventType.Scroll) continue
                                val change = event.changes.firstOrNull() ?: continue
                                if (change.isConsumed || change.wheelNotches.y == 0f) continue
                                transform(change.position, WHEEL_ZOOM_STEP.pow(-change.wheelNotches.y), Offset.Zero)
                                event.changes.forEach { it.consume() }
                            }
                        }
                    }
                    .transformable(gestures),
            ) {
                withTransform({
                    translate(center.x + crop.offset.x, center.y + crop.offset.y)
                    scale(crop.scale, crop.scale, Offset.Zero)
                    rotate(turns * QUARTER_TURN_DEGREES, Offset.Zero)
                }) {
                    drawImage(preview, topLeft = Offset(-preview.width / 2f, -preview.height / 2f))
                }
                val radius = diameter / 2f
                val mask = Path().apply {
                    fillType = PathFillType.EvenOdd
                    addRect(Rect(Offset.Zero, size))
                    addOval(Rect(center - Offset(radius, radius), center + Offset(radius, radius)))
                }
                drawPath(mask, scrim.copy(alpha = SCRIM_ALPHA))
                drawCircle(Color.White, radius, style = Stroke(1.dp.toPx()))
            }
            NoticeAnchor(Modifier.widthIn(max = ScreenColumnWidth).fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    val scheme = MaterialTheme.colorScheme
                    val plate by animateColorAsState(
                        if (saveFailure != null) scheme.failedTint(scheme.cardSurface) else scheme.cardSurface,
                        MaterialTheme.motionScheme.defaultEffectsSpec(),
                    )
                    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge, color = plate) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Avatar(name, Presence.Online, 40.dp, image = result)
                            Column(Modifier.weight(1f)) {
                                Text(name, style = MaterialTheme.typography.bodyLarge, maxLines = 1)
                                Crossfade(saveFailure, animationSpec = Motion.crossfade()) { failure ->
                                    Text(
                                        stringResource(if (failure != null) failureText(failure) else Res.string.status_online),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (failure != null) scheme.onSurface else scheme.onSurfaceVariant,
                                    )
                                }
                            }
                            if (saveFailure == AvatarSaveFailure.RETRY) RetryAction(save)
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        val rotate = stringResource(Res.string.avatar_rotate)
                        Tooltip(rotate) {
                            FilledTonalIconButton(
                                onClick = { turns = (turns + 1) % QUARTER_TURNS },
                                modifier = Modifier.size(56.dp),
                                enabled = !working,
                                shapes = IconButtonDefaults.shapes(),
                            ) { Symbol("rotate_right", contentDescription = rotate) }
                        }
                        Button(
                            onClick = save,
                            modifier = Modifier.weight(1f).height(56.dp),
                            enabled = !working && viewSize.width > 0 && viewSize.height > 0,
                            shapes = ButtonDefaults.shapes(),
                        ) { Text(stringResource(Res.string.avatar_crop_save), maxLines = 1) }
                    }
                }
            }
        }
    }
}

private fun croppedBitmap(image: ImageBitmap, crop: CropTransform, turns: Int, diameter: Float): ImageBitmap {
    val result = ImageBitmap(PREVIEW_PIXELS, PREVIEW_PIXELS)
    val canvas = BitmapCanvas(result)
    val k = PREVIEW_PIXELS / diameter
    canvas.translate(PREVIEW_PIXELS / 2f + crop.offset.x * k, PREVIEW_PIXELS / 2f + crop.offset.y * k)
    canvas.scale(crop.scale * k, crop.scale * k)
    canvas.rotate(turns * QUARTER_TURN_DEGREES)
    canvas.drawImage(image, Offset(-image.width / 2f, -image.height / 2f), Paint().apply { filterQuality = FilterQuality.Medium })
    return result
}

private fun failureText(failure: AvatarSaveFailure) = when (failure) {
    AvatarSaveFailure.RETRY -> Res.string.avatar_save_failed
    AvatarSaveFailure.TOO_LARGE -> Res.string.avatar_save_too_large
}
