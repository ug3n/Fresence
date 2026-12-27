package app.fresence.card.media.dust

import androidx.compose.animation.core.animate
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.round
import app.fresence.media.MediaZoomPose
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.Motion
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.milliseconds

const val VIEWER_DUST = "viewer_dust"

private val CaptureWait = 250.milliseconds
private val DoubleTap = 500.milliseconds
private const val HALF_ARRIVED = 0.5f

@Stable
internal class ViewerDust(private val scope: CoroutineScope) {
    @Stable
    internal class Cloud(val image: ImageBitmap, val grains: DustGrains, val at: IntOffset, val pose: MediaZoomPose) {
        var progress by mutableFloatStateOf(0f)
        var nextArrived by mutableFloatStateOf(0f)
    }

    private var drawn by mutableStateOf<CompletableDeferred<Unit>?>(null)
    private var held = false
    internal var layer: GraphicsLayer? = null
    internal var space: LayoutCoordinates? = null
    internal val clouds = mutableStateListOf<Cloud>()

    val nextArrived: Float get() = clouds.lastOrNull()?.nextArrived ?: 1f

    private val busy: Boolean get() = held || drawn != null || nextArrived < HALF_ARRIVED

    fun scatter(media: LayoutCoordinates?, pose: MediaZoomPose, density: Float, seed: Int, gone: () -> Unit) {
        if (busy) return
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                val image = capture()
                val at = topLeftOf(media)
                if (image != null && at != null) {
                    clouds += Cloud(image, DustGrains(image.width, image.height, density, seed), at, pose)
                }
            } finally {
                drawn = null
                gone()
            }
        }
    }

    fun cut(gone: () -> Unit) {
        if (busy) return
        held = true
        gone()
        scope.launch {
            delay(DoubleTap)
            held = false
        }
    }

    private fun topLeftOf(media: LayoutCoordinates?): IntOffset? {
        val space = space?.takeIf { it.isAttached } ?: return null
        return media?.takeIf { it.isAttached }?.let { space.localPositionOf(it, Offset.Zero).round() }
    }

    private suspend fun capture(): ImageBitmap? {
        val asked = CompletableDeferred<Unit>().also { drawn = it }
        withTimeoutOrNull(CaptureWait) { asked.await() } ?: return null
        return layer?.takeIf { it.size.width > 0 && it.size.height > 0 }?.toImageBitmap()
    }

    internal fun settled(cloud: Cloud) {
        clouds -= cloud
    }

    internal fun Modifier.capturedInto(layer: GraphicsLayer): Modifier = drawWithContent {
        val asked = drawn
        if (asked == null) {
            drawContent()
        } else {
            layer.record { this@drawWithContent.drawContent() }
            drawLayer(layer)
            asked.complete(Unit)
        }
    }
}

@Composable
internal fun Modifier.turnsToDust(dust: ViewerDust): Modifier {
    val layer = rememberGraphicsLayer()
    DisposableEffect(dust, layer) {
        dust.layer = layer
        onDispose { if (dust.layer === layer) dust.layer = null }
    }
    return with(dust) { capturedInto(layer) }
}

@Composable
internal fun ViewerClouds(dust: ViewerDust, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize().onPlaced { dust.space = it }) {
        for (cloud in dust.clouds) key(cloud) { ViewerCloud(dust, cloud) }
    }
}

@Composable
private fun ViewerCloud(dust: ViewerDust, cloud: ViewerDust.Cloud) {
    val renderer = rememberDustRenderer(warm = true)
    var gpuShown by remember { mutableStateOf(false) }
    val onGpu = renderer != null && !renderer.failed
    DisposableEffect(dust, cloud) { onDispose { dust.settled(cloud) } }
    LaunchedEffect(renderer) { renderer?.load(cloud.image, cloud.grains) }
    LaunchedEffect(dust, cloud) {
        if (renderer != null) snapshotFlow { gpuShown || renderer.failed }.first { it }
        coroutineScope {
            launch { animate(0f, 1f, animationSpec = Motion.afterDust) { value, _ -> cloud.nextArrived = value } }
            animate(0f, 1f, animationSpec = Motion.deletedExit) { value, _ -> cloud.progress = value }
        }
        dust.settled(cloud)
    }
    Box(
        Modifier.placedAt(cloud.at, cloud.image.width, cloud.image.height).testTag(VIEWER_DUST).graphicsLayer {
            scaleX = cloud.pose.scale
            scaleY = cloud.pose.scale
            translationX = cloud.pose.offset.x
            translationY = cloud.pose.offset.y
        },
    ) {
        if (renderer == null || !onGpu) {
            val grains = remember(cloud) { Dust(cloud.image, cloud.grains) }
            Canvas(Modifier.matchParentSize()) { with(grains) { draw(cloud.progress) } }
        } else {
            if (!gpuShown) Image(cloud.image, null, Modifier.matchParentSize())
            val reach = cloud.grains.reach
            renderer.Show(
                { cloud.progress },
                onFirstFrame = { gpuShown = true },
                Modifier.placedAt(reach.offset, cloud.image.width + reach.left + reach.right, cloud.image.height + reach.top + reach.bottom),
            )
        }
    }
}

private fun Modifier.placedAt(at: IntOffset, width: Int, height: Int): Modifier = layout { measurable, _ ->
    val placeable = measurable.measure(Constraints.fixed(width, height))
    layout(0, 0) { placeable.place(at) }
}
