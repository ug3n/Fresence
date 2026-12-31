@file:Suppress("ktlint:compose:multiple-emitters-check")

package app.fresence.desktop.explore

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.fresence.card.resources.demo_ferris_wheel
import app.fresence.card.tile.CardAmbient
import app.fresence.card.tile.LocalCardAmbient
import app.fresence.card.tile.providesWithMedia
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.desktop.SceneClock
import app.fresence.desktop.exact
import app.fresence.media.ClipDecoder
import app.fresence.ui.clip.ClipCut
import app.fresence.ui.clip.ClipHints
import app.fresence.ui.media.PostState
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.platform.ClipCamera
import app.fresence.ui.platform.ClipCapture
import app.fresence.ui.platform.ClipOutcome
import app.fresence.ui.platform.ClipRecorder
import app.fresence.ui.platform.ClipResult
import app.fresence.ui.platform.ClipSession
import app.fresence.ui.platform.ClipTake
import app.fresence.ui.platform.DetachedClip
import app.fresence.ui.platform.StillShot
import app.fresence.ui.room.clip.ClipControl
import app.fresence.ui.room.clip.ClipFab
import app.fresence.ui.room.clip.ClipOverlay
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.theme.fallbackColorScheme
import app.fresence.uikit.theme.fresenceTypography
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asFlow
import org.jetbrains.compose.resources.painterResource
import java.io.File
import java.util.Locale
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import androidx.compose.ui.graphics.Canvas as ComposeCanvas
import androidx.compose.ui.graphics.Paint as ComposePaint
import app.fresence.card.resources.Res as CardRes
import org.jetbrains.skia.Image as SkiaImage

internal const val CUE_PHONE_W = 360
internal const val CUE_PHONE_H = 760
internal const val CUE_SCALE = 2f
internal const val CUE_PREVIEW_TAG = "cue-preview"
internal const val CUE_FRAME_NANOS = 50_000_000L
internal const val CUE_BIG_FONT = 1.3f
private const val CUE_SWIPE_DP = 72f
private const val CUE_RESOURCE_WAIT_MS = 700L
private val CueFabBottom = 24.dp

internal class CueTake(private val now: () -> Duration) {
    private var carried = Duration.ZERO
    private var since: Duration? = null
    val capture: ClipCapture get() = since?.let { ClipCapture.Recording(carried + now() - it) } ?: ClipCapture.Idle

    fun start() {
        since = now()
    }

    fun pause() {
        since?.let { carried += now() - it }
        since = null
    }

    fun clear() {
        since = null
        carried = Duration.ZERO
    }
}

private class CueSession(hasTorch: Boolean, private val levelAt: (() -> Float)?, now: () -> Duration) : ClipSession {
    private val take = CueTake(now)
    private var lamp by mutableStateOf<Boolean?>(if (hasTorch) false else null)
    override val torch: Boolean? get() = lamp
    override val level: Float? get() = levelAt?.invoke()

    override fun torch(on: Boolean) {
        lamp = on
    }

    override var zoomRatio by mutableFloatStateOf(1f)
        private set
    override val maxZoom: Float get() = 30f

    @Composable
    override fun Viewfinder(modifier: Modifier) {
        Image(painterResource(CardRes.drawable.demo_ferris_wheel), null, modifier.testTag(CUE_PREVIEW_TAG), contentScale = ContentScale.Crop)
    }

    override fun zoom(scale: Float) = zoomTo(zoomRatio * scale)

    override fun zoomTo(ratio: Float) {
        zoomRatio = ratio.coerceIn(1f, maxZoom)
    }

    override val capture: ClipCapture get() = take.capture

    override suspend fun use(camera: ClipCamera) = ClipOutcome.DONE

    override suspend fun start() = ClipOutcome.DONE.also { take.start() }

    override suspend fun pause() = ClipResult.Done(ClipTake(CUE_CLIP, CueClipLength, listOf(CueFlipAt))).also { take.pause() }

    override fun frames(file: String, times: List<Duration>, side: Int): Flow<ImageBitmap?> = times.map { cueFrame(it, side) }.asFlow()

    override suspend fun finish(cut: ClipCut?) = ClipResult.Done(CUE_CLIP).also { take.clear() }

    override suspend fun delivered() {}

    override suspend fun stop() = Unit

    override suspend fun discard() = take.clear()

    override suspend fun shoot(framed: () -> Unit): StillShot? = null

    override suspend fun detach(): DetachedClip? = null
}

private const val CUE_CLIP = "scene-clip.mp4"
private const val CUE_FRAME_SIDE = 480
private val CueClipLength = 23.4.seconds
private val CueFlipAt = 9.seconds
private val CueSources by lazy {
    listOf(
        "../../ui/screens/src/commonMain/composeResources/drawable/demo_cat.jpg",
        "../../ui/card/src/commonMain/composeResources/drawable/demo_ferris_wheel.jpg",
    ).map { path ->
        SkiaImage.makeFromEncoded(File(path).readBytes()).toComposeImageBitmap()
    }
}

private fun cueFrame(at: Duration, side: Int): ImageBitmap {
    val selfie = at < CueFlipAt
    val source = CueSources[if (selfie) 0 else 1]
    val progress = if (selfie) at / CueFlipAt else (at - CueFlipAt) / (CueClipLength - CueFlipAt)
    val crop = minOf(source.width, source.height)
    val left = ((source.width - crop) * progress.coerceIn(0.0, 1.0)).toInt()
    val top = (source.height - crop) / 2
    return ImageBitmap(side, side).also {
        ComposeCanvas(it).drawImageRect(source, IntOffset(left, top), IntSize(crop, crop), IntOffset.Zero, IntSize(side, side), ComposePaint())
    }
}

private object CueDecoder : ClipDecoder {
    override fun firstFrame(file: String): ImageBitmap = cueFrame(Duration.ZERO, CUE_FRAME_SIDE)

    override fun hasSound(file: String) = true

    override suspend fun play(file: String, sound: Boolean, limit: Duration?, pausedAt: StateFlow<Duration?>, show: (ImageBitmap, Duration, Duration) -> Unit) {
        val at = pausedAt.value ?: 6.2.seconds
        show(cueFrame(at, CUE_FRAME_SIDE), at, CueClipLength)
        awaitCancellation()
    }
}

private class CueRecorder(override var hints: ClipHints, override val permitted: Boolean, private val session: () -> CueSession) : ClipRecorder {
    override suspend fun requestPermissions() = true

    @Composable
    override fun rememberSession(): ClipSession = remember { session() }
}

internal class CueRig(val scene: ImageComposeScene, val control: ClipControl, private val clock: SceneClock) {
    private var frame = 0L
    private val threshold = CUE_SWIPE_DP * CUE_SCALE

    fun advance(ms: Int) = repeat(ms / (CUE_FRAME_NANOS / NANOS_PER_MS).toInt()) { shot().close() }

    fun shot(): SkiaImage {
        val at = frame++ * CUE_FRAME_NANOS
        clock.advanceTo((at / NANOS_PER_MS).toInt())
        return scene.render(at)
    }

    fun skip(ms: Int) {
        frame += ms * NANOS_PER_MS / CUE_FRAME_NANOS
        shot().close()
    }

    fun nowNanos() = frame * CUE_FRAME_NANOS

    fun advanceClock(videoMs: Int) = clock.advanceTo((nowNanos() / NANOS_PER_MS).toInt() + videoMs)

    fun pull(share: Float) = control.drag(threshold * share, 0f, threshold)

    fun flip(share: Float) = control.drag(threshold * share, 0f, threshold)

    fun settle() {
        advance(1000)
        Thread.sleep(CUE_RESOURCE_WAIT_MS)
        advance(1000)
    }
}

private const val NANOS_PER_MS = 1_000_000L

internal fun <T> cueRig(
    lang: String,
    hints: ClipHints,
    permitted: Boolean = true,
    origin: ClipCamera = ClipCamera.FRONT,
    hasTorch: Boolean = false,
    level: ((ClipControl) -> Float)? = null,
    dark: Boolean = true,
    fontScale: Float = CUE_BIG_FONT,
    layer: @Composable (ClipControl) -> Unit = {},
    block: (CueRig) -> T,
): T {
    val previous = Locale.getDefault()
    Locale.setDefault(Locale.forLanguageTag(lang))
    val control = ClipControl(origin)
    val clock = SceneClock()
    val ambient = CardAmbient(CueDecoder)
    val recorder = CueRecorder(hints, permitted) { CueSession(hasTorch, level?.let { read -> { read(control) } }) { control.now } }
    val postClock = DemoClock()
    val post = PostState(SampleAgent(postClock), Sample.friends, postClock, null)
    try {
        val width = (CUE_PHONE_W * CUE_SCALE).toInt()
        val height = (CUE_PHONE_H * CUE_SCALE).toInt()

        @Suppress("ktlint:standard:max-line-length")
        val scene = ImageComposeScene(width, height, Density(CUE_SCALE, fontScale), coroutineContext = clock) {
            val colors = fallbackColorScheme(dark = dark)
            MaterialTheme(colorScheme = colors, typography = fresenceTypography()) {
                CompositionLocalProvider(
                    LocalRunner provides rememberRunner(rememberCoroutineScope()),
                    LocalContentColor provides colors.onSurface,
                    *
                    LocalCardAmbient providesWithMedia ambient,
                ) {
                    Box(Modifier.fillMaxSize().background(colors.surface)) {
                        Box(Modifier.align(Alignment.BottomCenter).padding(bottom = CueFabBottom)) {
                            ClipFab(recorder, control, menuOpen = false, onTap = {})
                        }
                        ClipOverlay(recorder, control, post)
                        layer(control)
                    }
                }
            }
        }.exact()
        try {
            return block(CueRig(scene, control, clock).also { it.advance(1000) })
        } finally {
            runCatching { scene.close() }
        }
    } finally {
        Locale.setDefault(previous)
    }
}
