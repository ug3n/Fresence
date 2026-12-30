package app.fresence.ui.room.sticker

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.uikit.captureToImage
import app.fresence.uikit.channelDistance
import app.fresence.uikit.runComposeUiTest
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class FlyingPaperTest {
    @Test
    fun theLandedPaperDoesNotChangeItsFaceWhenTheNoteTakesOver() = runComposeUiTest {
        val draft = StickerDraft(Sample.friends, Sample.theo, "Theo", shots = AskFiles()).apply {
            step(camera = true)
            ask.write("where are you?")
        }
        var flying by mutableStateOf(true)
        var landing = Rect.Zero
        setContent {
            MaterialTheme(motionScheme = MotionScheme.expressive()) {
                val density = LocalDensity.current
                val scope = rememberCoroutineScope()
                val spec = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
                val flight = remember {
                    Flight(scope, density, spec).also {
                        it.slot = Rect(0f, 0f, 300f, 300f)
                        it.card = { Rect(0f, 0f, 320f, 320f) }
                        scope.launch {
                            it.bounds.snapTo(it.slot)
                            it.travel.snapTo(1f)
                        }
                    }
                }
                landing = checkNotNull(flight.landing)
                Box(Modifier.size(400.dp)) {
                    if (flying) {
                        FlyingPaper(draft, flight)
                    } else {
                        val side = with(density) { landing.width.toDp() }
                        NotePaper(draft.art(), Modifier.offset { IntOffset(landing.left.roundToInt(), landing.top.roundToInt()) }.size(side))
                    }
                }
            }
        }
        waitForIdle()
        val flown = onRoot().captureToImage()
        flying = false
        waitForIdle()
        val stuck = onRoot().captureToImage()

        val changed = changedInside(flown, stuck, landing)

        assertTrue(changed < 0.02f, "the face changed at the hand-over: ${(changed * 100).roundToInt()}% of the paper's middle")
    }

    private fun changedInside(before: ImageBitmap, after: ImageBitmap, paper: Rect): Float {
        val inner = paper.deflate(paper.width * 0.2f)
        val from: PixelMap = before.toPixelMap()
        val to: PixelMap = after.toPixelMap()
        var pixels = 0
        var changed = 0
        for (y in inner.top.toInt() until inner.bottom.toInt()) {
            for (x in inner.left.toInt() until inner.right.toInt()) {
                pixels++
                if (channelDistance(from[x, y].toArgb(), to[x, y].toArgb()) > 24f / 255) changed++
            }
        }
        return changed.toFloat() / pixels
    }
}
