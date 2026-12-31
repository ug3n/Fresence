package app.fresence.ui.media.capture

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.fresence.model.RoomId
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.runOnMainClock
import app.fresence.uikit.captureToImage
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

private const val SETTLED_MS = 1500L

@OptIn(ExperimentalTestApi::class)
class CaptureZoomFillTest : MainClockTest() {
    private val geometry = CaptureGeometry(DpSize(390.dp, 844.dp), 24.dp, zoom = 1f..20f, lenses = 2)
    private val rest = CaptureState(RoomId("friends".encodeUtf8()), CaptureStage.Rest)
    private val column = geometry.lensColumn

    @Test
    fun theZoomFillReachesTheTopOfItsTileAtTheLastStop() = runOnMainClock {
        show(zoom = 20f)
        val colors = colorsAt(listOf(column.top + 4.dp, column.bottom - 4.dp))
        assertEquals(colors.last(), colors.first(), "the top of the zoom tile is not filled at the last stop")
    }

    @Test
    fun theZoomFillAtTheFirstStopStandsJustOverItsFigure() = runOnMainClock {
        show(zoom = 1f)
        val (above, under, bottom) = colorsAt(listOf(column.bottom - 50.dp, column.bottom - 45.dp, column.bottom - 4.dp))
        assertEquals(bottom, under, "the fill no longer reaches over the figure")
        assertNotEquals(bottom, above, "the fill at the first stop grew")
    }

    private fun ComposeUiTest.show(zoom: Float) {
        mainClock.autoAdvance = false
        setContent {
            MaterialTheme {
                Box(Modifier.size(390.dp, 844.dp)) {
                    CaptureTiles(
                        rest,
                        CaptureShotsUi(),
                        geometry,
                        CaptureMeter(zoom = zoom),
                        listOf(1f, 2f),
                        "Friends",
                        CaptureActions(),
                        picture = { _, modifier -> Box(modifier) },
                        preview = { Box(it) },
                    )
                }
            }
        }
        mainClock.advanceTimeBy(SETTLED_MS)
    }

    private fun ComposeUiTest.colorsAt(heights: List<Dp>): List<Color> {
        val image = onRoot().captureToImage().toPixelMap()
        val x = ((column.left + 10.dp).value * density.density).toInt()
        return heights.map { image[x, (it.value * density.density).toInt()] }
    }
}
