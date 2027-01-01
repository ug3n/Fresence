package app.fresence.desktop.api

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.LocalSystemTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.SystemTheme
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import app.fresence.card.motion.LocalTileMotion
import app.fresence.card.scene.LivingTiles
import app.fresence.card.scene.LocalLivingTiles
import app.fresence.card.sky.LocalCloudSprites
import app.fresence.card.sky.stillCloudSprites
import app.fresence.card.tile.CardAmbient
import app.fresence.card.tile.LocalCardAmbient
import app.fresence.card.tile.WidgetTile
import app.fresence.card.tile.providesWithMedia
import app.fresence.desktop.ffmpeg.FfmpegClipDecoder
import app.fresence.media.StillDrawing
import app.fresence.uikit.LocalNow
import app.fresence.uikit.theme.FresenceTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.jetbrains.skia.EncodedImageFormat
import java.io.IOException
import kotlin.math.roundToInt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.TimeSource

private const val PIXELS_PER_DP = 3f
private const val QUIET_FRAMES = 3
private val LOAD_WAIT = 10.seconds
private val FRAME_PAUSE = 50.milliseconds

// Animation time between two frames: long enough for an image that has just arrived to finish fading in.
private val FRAME_STEP = 1.seconds

private class ReadClock(private val at: Instant) : State<Instant> {
    var read = false
        private set

    override val value: Instant get() = at.also { read = true }
}

// A scene's surface and fonts and the baked sprites are native memory that closing a scene does not free, and the GC
// sees only their tiny wrappers: every picture of one size goes through one scene.
private class Easel(size: IntSize) {
    val scene = ImageComposeScene(size.width, size.height, Density(PIXELS_PER_DP), coroutineContext = Dispatchers.Main)
    var at = Duration.ZERO
}

private val easels = HashMap<IntSize, Easel>()
private val sprites = stillCloudSprites()
private val painting = Mutex()

// One frame of the tile at rest, taken once its images have loaded or `patience` has passed. On the UI thread:
// Compose's process-wide caches are not safe off it.
@OptIn(ExperimentalComposeUiApi::class)
internal suspend fun drawTile(look: TileLook, now: Instant, patience: Duration = LOAD_WAIT): TileDrawing = withContext(Dispatchers.Main) {
    val clock = ReadClock(now)
    val still = StillDrawing()
    val size = IntSize((look.size.width.value * PIXELS_PER_DP).roundToInt(), (look.size.height.value * PIXELS_PER_DP).roundToInt())
    painting.withLock {
        val easel = easels.remove(size) ?: Easel(size)
        var wiped = false
        try {
            easel.scene.setContent { StillTile(look, clock, still) }
            var quiet = 0
            val began = TimeSource.Monotonic.markNow()
            fun frame() = easel.scene.also { Snapshot.sendApplyNotifications() }.render(easel.at.inWholeNanoseconds)
            while (quiet < QUIET_FRAMES && began.elapsedNow() < patience) {
                frame().close()
                delay(FRAME_PAUSE)
                quiet = if (still.pending == 0) quiet + 1 else 0
                easel.at += FRAME_STEP
            }
            val data = frame().use { it.encodeToData(EncodedImageFormat.PNG) } ?: throw IOException("picture_not_encoded")
            val missing = still.failed > 0 || still.pending > 0
            val drawing = data.use { TileDrawing(it.bytes, size.width, size.height, clock.read, missing) }
            // The surface holds the last frame: a blank one keeps no photo of a withdrawn tile in memory.
            easel.scene.setContent {}
            frame().close()
            wiped = true
            drawing
        } finally {
            if (wiped) easels[size] = easel else easel.scene.close()
        }
    }
}

internal suspend fun putEaselsAway() = withContext(Dispatchers.Main) {
    painting.withLock {
        easels.values.forEach { it.scene.close() }
        easels.clear()
    }
}

@OptIn(InternalComposeUiApi::class)
@Suppress("DEPRECATION")
@Composable
private fun StillTile(look: TileLook, clock: ReadClock, still: StillDrawing) {
    CompositionLocalProvider(LocalSystemTheme provides if (look.dark) SystemTheme.Dark else SystemTheme.Light) {
        FresenceTheme(dynamicColors = null) {
            val ambient = remember { CardAmbient(FfmpegClipDecoder, still = still) }
            val living = remember(look.canvases) { LivingTiles { look.canvases } }
            CompositionLocalProvider(
                LocalNow provides clock,
                LocalLivingTiles provides living,
                *LocalCardAmbient providesWithMedia ambient,
                LocalCloudSprites provides sprites,
                LocalTileMotion provides false,
            ) {
                WidgetTile(look.view, look.photoFile, look.clipFile, look.dimmed, Modifier.size(look.size), liveValues = look.live)
            }
        }
    }
}
