package app.fresence.card.tile

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import app.fresence.card.geometry.GridSize
import app.fresence.card.geometry.size
import app.fresence.card.geometry.span
import app.fresence.card.media.MediaTile
import app.fresence.card.media.VinylBlack
import app.fresence.model.WidgetState
import app.fresence.model.WidgetView
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalZone
import app.fresence.uikit.captureToImage
import app.fresence.uikit.runComposeUiTest
import fresence.content.v1.ElementRef
import fresence.content.v1.Form
import fresence.content.v1.MediaTile
import fresence.content.v1.Place
import fresence.content.v1.Widget
import kotlinx.datetime.TimeZone
import java.util.Locale
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private val Now = Instant.parse("2026-12-01T12:00:00Z")
private val Cell = 80.dp
private val VinylSizes = listOf(GridSize(1, 1), GridSize(2, 1), GridSize(2, 2))
private val PlayerSizes = VinylSizes + GridSize(4, 1)

@OptIn(ExperimentalTestApi::class)
class IdleMusicLookTest {
    @BeforeTest
    fun english() = Locale.setDefault(Locale.ENGLISH)

    private class Shot(val pixels: IntArray, val width: Int, val text: Rect?)

    private fun ComposeUiTest.idleTile(form: Form, size: GridSize): Shot {
        val ref = ElementRef(element = MEDIA_ELEMENT)
        val widget = Widget(place = Place(cols = size.cols, rows = size.rows), forms = listOf(form), media = MediaTile(ref = ref))
        val view = WidgetView(widget, WidgetState.Shown(emptyMap(), null, offline = false), null)
        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(LocalNow provides mutableStateOf(Now), LocalZone provides TimeZone.UTC) {
                MaterialTheme {
                    BoxWithConstraints(Modifier.size(span(size.cols, Cell), span(size.rows, Cell))) { MediaTile(view) }
                }
            }
        }
        mainClock.advanceTimeBy(SETTLE_MS)
        val map = onRoot().captureToImage().toPixelMap()
        val pixels = IntArray(map.width * map.height) { map[it % map.width, it / map.width].toArgb() }
        return Shot(pixels, map.width, onAllNodesWithText(NOTHING_PLAYING).fetchSemanticsNodes().firstOrNull()?.boundsInRoot)
    }

    @Test
    fun anIdleMusicTileLooksDifferentAsVinylThanAsPlayer() {
        VinylSizes.forEach { size ->
            runComposeUiTest {
                val player = idleTile(Form.FORM_PLAYER, size)
                val vinyl = idleTile(Form.FORM_VINYL, size)
                assertFalse(player.pixels.contentEquals(vinyl.pixels), "an idle ${size.cols}x${size.rows} tile looks the same as Player and as Vinyl")
            }
        }
    }

    @Test
    fun anIdleVinylTileHasNoRecordOnItsPlatter() {
        VinylSizes.forEach { size ->
            runComposeUiTest {
                val drawsRecord = idleTile(Form.FORM_VINYL, size).pixels.any { it == VinylBlack.toArgb() }
                assertFalse(drawsRecord, "an idle ${size.cols}x${size.rows} Vinyl tile draws a record")
            }
        }
    }

    @Test
    fun anIdlePlayerTileShowsNoRecord() {
        PlayerSizes.forEach { size ->
            runComposeUiTest {
                val shot = idleTile(Form.FORM_PLAYER, size)
                assertFalse(shot.pixels.any { it == VinylBlack.toArgb() }, "an idle ${size.cols}x${size.rows} Player tile still draws a record")
            }
        }
    }

    @Test
    fun anIdleWidePlayerTileSetsItsCoverSlotInFromTheEdge() {
        listOf(GridSize(4, 2), GridSize(4, 1), GridSize(3, 1), GridSize(2, 1)).forEach { size ->
            runComposeUiTest {
                val shot = idleTile(Form.FORM_PLAYER, size)
                val height = shot.pixels.size / shot.width
                val row = height / 2
                val background = shot.pixels[row * shot.width]
                val firstInk = (0 until shot.width).first { x -> shot.pixels[row * shot.width + x] != background }
                assertTrue(firstInk >= MIN_COVER_INSET_PX, "an idle ${size.cols}x${size.rows} Player cover slot starts $firstInk px from the tile edge")
            }
        }
    }

    @Test
    fun anIdleVinylStripKeepsItsTextClearOfThePlatter() {
        runComposeUiTest {
            val shot = idleTile(Form.FORM_VINYL, GridSize(2, 1))
            val box = assertNotNull(shot.text, "no text in an idle 2x1 Vinyl tile")
            val background = shot.pixels[0]
            val height = shot.pixels.size / shot.width
            val platterEdge = (box.right.toInt() until shot.width).first { x -> (0 until height).any { y -> shot.pixels[y * shot.width + x] != background } }
            val gap = platterEdge - box.right
            assertTrue(gap >= MIN_PLATTER_CLEARANCE_PX, "an idle 2x1 Vinyl text ends $gap px from the platter")
        }
    }

    private companion object {
        const val MIN_PLATTER_CLEARANCE_PX = 8f
        const val MIN_COVER_INSET_PX = 8
        const val SETTLE_MS = 1_000L
        const val NOTHING_PLAYING = "Nothing playing"
    }
}
