package app.fresence.desktop.explore

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import app.fresence.card.media.PlaybackFailedPill
import app.fresence.card.resources.clip_playback_failed
import app.fresence.card.resources.demo_ferris_wheel
import app.fresence.desktop.RenderSeed
import app.fresence.desktop.saveVideo
import app.fresence.desktop.settle
import app.fresence.uikit.theme.fresenceTypography
import com.materialkolor.material3.dynamicColorScheme
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import kotlin.test.Test
import app.fresence.card.resources.Res as CardRes

private const val WIDTH_DP = 390
private const val HEIGHT_DP = 420
private const val SCALE = 2f
private const val FAIL_AT_MS = 400
private const val RECOVER_AT_MS = 1600
private const val DURATION_MS = 2600
private const val SLOWDOWN = 3
private const val WARM_FRAMES = 40
private const val WARM_FRAME_NANOS = 50_000_000L
private const val VIDEO_START_NANOS = 10_000_000_000L

private enum class FailedLook { BEFORE, AFTER }

// A clip stage shows "Could not play this clip" at 400 ms and drops it at 1600 ms.
// `before` is the old box that pops in and out in one frame, `after` is the shipped pill (`clip-failed/<look>.mp4`, `<look>-slow.mp4`).
class ClipFailedMockups {
    private val failed = mutableStateOf(false)

    private fun scene(look: FailedLook) = ImageComposeScene((WIDTH_DP * SCALE).toInt(), (HEIGHT_DP * SCALE).toInt(), Density(SCALE)) {
        val scheme = dynamicColorScheme(seedColor = RenderSeed, isDark = true)
        MaterialTheme(colorScheme = scheme, typography = fresenceTypography()) {
            Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
                Image(painterResource(CardRes.drawable.demo_ferris_wheel), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                when (look) {
                    FailedLook.BEFORE -> if (failed.value) PoppedText()
                    FailedLook.AFTER -> PlaybackFailedPill(failed.value, Modifier)
                }
            }
        }
    }

    @Composable
    private fun PoppedText() = Text(
        stringResource(CardRes.string.clip_playback_failed),
        Modifier.padding(24.dp).background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(12.dp)).padding(16.dp),
        color = Color.White,
        style = MaterialTheme.typography.bodyMedium,
    )

    private fun record(look: FailedLook, slowdown: Int, name: String) = scene(look).use { scene ->
        failed.value = true
        scene.settle(waitMs = 500).close()
        failed.value = false
        repeat(WARM_FRAMES) { scene.render(2_000_000_000L + it * WARM_FRAME_NANOS).close() }
        saveVideo("clip-failed/$name", scene, DURATION_MS, slowdown = slowdown, startNanos = VIDEO_START_NANOS) { ms ->
            failed.value = ms in FAIL_AT_MS until RECOVER_AT_MS
        }
    }

    @Test
    fun before() {
        record(FailedLook.BEFORE, 1, "before")
        record(FailedLook.BEFORE, SLOWDOWN, "before-slow")
    }

    @Test
    fun after() {
        record(FailedLook.AFTER, 1, "after")
        record(FailedLook.AFTER, SLOWDOWN, "after-slow")
    }
}
