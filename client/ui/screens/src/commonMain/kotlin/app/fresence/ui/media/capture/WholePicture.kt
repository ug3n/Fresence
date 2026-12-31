package app.fresence.ui.media.capture

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.ScaleFactor
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.lerp
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.VideoPalette
import kotlin.math.min
import kotlin.math.roundToInt

private val BackdropBlur = 24.dp
private const val BACKDROP_DIM = 0.45f

// `share` runs from the square thumbnail, cropped (0), to the whole picture (1).
@Stable
class WholeShot internal constructor(private val open: () -> Float) {
    private var pictured by mutableStateOf(Size.Unspecified)
    private var late by mutableStateOf(false)
    private var faced = false
    private val reveal = Animatable(0f)
    internal val share get() = (open() * if (late) reveal.value else 1f).coerceIn(0f, 1f)

    internal val shape get() = pictured.takeIf { it.isSpecified }?.let { it.height / it.width }

    internal fun holds(size: Size) {
        pictured = size
    }

    // A face composed without a picture has shown a placeholder's crop, so its picture eases out of it.
    internal fun faced() {
        if (faced) return
        faced = true
        late = !pictured.isSpecified
    }

    internal suspend fun ease() {
        if (open() <= 0f) reveal.snapTo(1f) else reveal.animateTo(1f, Motion.panel(Motion.RestFraction))
    }

    internal fun scale(source: Size, box: Size): ScaleFactor = lerp(
        ContentScale.Crop.computeScaleFactor(source, box),
        ContentScale.Fit.computeScaleFactor(source, box),
        share,
    )

    // What [scale] leaves of the box covered, for a player that crops to its own bounds.
    internal fun covered(box: Size): Size {
        val source = pictured
        if (!source.isSpecified) return box
        val scale = scale(source, box)
        return Size(min(box.width, source.width * scale.scaleX), min(box.height, source.height * scale.scaleY))
    }

    // A box taller than wide has risen above its square: a picture that does not fill it stays on the square's centre.
    internal fun sunk(box: Size, tall: Float): Float = (box.height - tall.coerceIn(min(box.width, box.height), box.height)) / 2
}

// The receiver is the flying shot whose picture is drawn, null where the picture stays cropped.
typealias ShotPictures = @Composable WholeShot?.(item: StripItem, modifier: Modifier) -> Unit

// Lives as long as the composed face: `faced` runs after the effects of the pictures composed inside it.
@Composable
internal fun WholeShotFace(whole: WholeShot, face: @Composable () -> Unit) {
    face()
    SideEffect { whole.faced() }
}

private class WholeScale(private val whole: WholeShot) : ContentScale {
    override fun computeScaleFactor(srcSize: Size, dstSize: Size) = whole.scale(srcSize, dstSize)
}

// [source] is the size of the decoded picture, unspecified until there is one.
@Suppress("ktlint:compose:content-slot-reused")
@Composable
internal fun WholePicture(whole: WholeShot?, source: Size, modifier: Modifier = Modifier, picture: @Composable (Modifier, ContentScale) -> Unit) {
    if (whole == null) {
        picture(modifier, ContentScale.Crop)
        return
    }
    SideEffect { if (source.isSpecified) whole.holds(source) }
    LaunchedEffect(whole, source) { if (source.isSpecified) whole.ease() }
    val bared by remember(whole) { derivedStateOf { whole.share > 0f } }
    Box(modifier) {
        if (bared && source.isSpecified) {
            val dimmed = Modifier.matchParentSize()
                .drawWithContent {
                    drawContent()
                    drawRect(VideoPalette.CameraBackdrop, alpha = BACKDROP_DIM)
                }
                .blur(BackdropBlur)
            picture(dimmed, ContentScale.Crop)
        }
        val scale = remember(whole) { WholeScale(whole) }
        val placed = Modifier.matchParentSize().graphicsLayer {
            if (source.isSpecified) translationY = whole.sunk(size, source.height * whole.scale(source, size).scaleY)
        }
        picture(placed, scale)
    }
}

internal fun Modifier.wholeAt(whole: WholeShot) = layout { measurable, constraints ->
    val box = Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
    val covered = whole.covered(box)
    val placed = measurable.measure(Constraints.fixed(covered.width.roundToInt(), covered.height.roundToInt()))
    layout(constraints.maxWidth, constraints.maxHeight) {
        val sunk = whole.sunk(box, covered.height).roundToInt()
        placed.place((constraints.maxWidth - placed.width) / 2, (constraints.maxHeight - placed.height) / 2 + sunk)
    }
}
