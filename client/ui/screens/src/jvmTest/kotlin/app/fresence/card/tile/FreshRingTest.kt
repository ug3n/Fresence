package app.fresence.card.tile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.fresence.card.geometry.Place
import app.fresence.ui.app.TileTime
import app.fresence.ui.editor.height
import app.fresence.uikit.captureToImage
import app.fresence.uikit.runComposeUiTest
import coil3.ImageLoader
import coil3.SingletonImageLoader
import kotlinx.coroutines.Dispatchers
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Surface
import java.io.File
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@OptIn(ExperimentalTestApi::class)
class FreshRingTest {
    private val now = Instant.parse("2026-10-01T12:00:00Z")
    private val scheme = lightColorScheme()
    private val side = 80.dp
    private val photo = photoOf("p", now + 23.hours)
    private val tile = tile(WidgetKind.PHOTOS, Place(col = 0, row = 0, cols = 1, rows = 1))
    private val redPicture = File.createTempFile("red", ".jpg").apply {
        deleteOnExit()
        Surface.makeRasterN32Premul(64, 64).use {
            it.canvas.clear(0xFFFF0000.toInt())
            writeBytes(it.makeImageSnapshot().encodeToData(EncodedImageFormat.JPEG)!!.bytes)
        }
    }.path

    @BeforeTest
    fun decodePicturesOnTheTestThread() {
        SingletonImageLoader.setUnsafe { context ->
            ImageLoader.Builder(context).fetcherCoroutineContext(Dispatchers.Unconfined).decoderCoroutineContext(Dispatchers.Unconfined).build()
        }
    }

    @AfterTest
    fun dropTheImageLoader() = SingletonImageLoader.reset()

    private fun ComposeUiTest.showTile(rim: TileRim): PixelMap = showTile(mutableStateOf(rim))

    private fun ComposeUiTest.showTile(rim: MutableState<TileRim>, drawingFor: Duration = 2.seconds): PixelMap {
        mainClock.autoAdvance = false
        setContent {
            MaterialTheme(scheme) {
                TileTime(now) {
                    WidgetTile(shown(tile, elements { photo(photo) }), redPicture, null, dimmed = false, Modifier.size(side).testTag(TILE), rim = rim.value)
                }
            }
        }
        mainClock.advanceTimeBy(drawingFor.inWholeMilliseconds)
        waitForIdle()
        return onNodeWithTag(TILE).captureToImage().toPixelMap()
    }

    private fun PixelMap.atLeftEdge(inset: Dp): Color = this[(width * (inset / side)).toInt(), height / 2]

    private fun PixelMap.atRightEdge(inset: Dp): Color = this[width - 1 - (width * (inset / side)).toInt(), height / 2]

    private fun Color.near(other: Color) = abs(red - other.red) + abs(green - other.green) + abs(blue - other.blue) < 0.1f

    private fun Color.isRed() = red > 0.8f && green < 0.2f && blue < 0.2f

    @Test
    fun anUnseenItemDrawsTheRingAroundTheInsetFrame() = runComposeUiTest {
        val frame = showTile(TileRim(fresh = setOf("unseen")))
        assertTrue(frame.atLeftEdge(1.5.dp).near(scheme.primary), "no ring in the band: ${frame.atLeftEdge(1.5.dp)}")
        assertFalse(frame.atLeftEdge(4.dp).isRed(), "the frame reaches into the gap")
        assertTrue(frame[frame.width / 2, frame.height / 2].isRed(), "the frame is missing")
    }

    @Test
    fun aRingStillDrawingInFinishesWhenOneOfItsItemsIsSeen() = runComposeUiTest {
        val rim = mutableStateOf(TileRim(fresh = setOf("drawing-a", "drawing-b")))
        val drawing = showTile(rim, drawingFor = 150.milliseconds)
        assertFalse(drawing.atRightEdge(1.5.dp).near(scheme.primary), "the ring reached the right edge before the item was seen")
        rim.value = TileRim(fresh = setOf("drawing-b"))
        mainClock.advanceTimeBy(2.seconds.inWholeMilliseconds)
        waitForIdle()
        val frame = onNodeWithTag(TILE).captureToImage().toPixelMap()
        assertTrue(frame.atRightEdge(1.5.dp).near(scheme.primary), "the ring stopped drawing in: ${frame.atRightEdge(1.5.dp)}")
    }

    @Test
    fun aRingDrawsInOnceForANewItemAndNotAgainWhenTheTileIsShownAgain() = runComposeUiTest {
        val rim = TileRim(fresh = setOf("shown-again"), drawnRims = DrawnRims())
        val shown = mutableStateOf(true)
        mainClock.autoAdvance = false
        setContent {
            MaterialTheme(scheme) {
                TileTime(now) {
                    if (shown.value) {
                        WidgetTile(shown(tile, elements { photo(photo) }), redPicture, null, dimmed = false, Modifier.size(side).testTag(TILE), rim = rim)
                    }
                }
            }
        }
        mainClock.advanceTimeBy(2.seconds.inWholeMilliseconds)
        shown.value = false
        mainClock.advanceTimeBy(100)
        shown.value = true
        mainClock.advanceTimeBy(300)
        waitForIdle()
        val frame = onNodeWithTag(TILE).captureToImage().toPixelMap()
        assertTrue(frame.atRightEdge(1.5.dp).near(scheme.primary), "the ring drew in again: ${frame.atRightEdge(1.5.dp)}")
    }

    @Test
    fun theSecondPhotoTileOfACardDrawsInItsRingToo() = runComposeUiTest {
        val rim = TileRim(fresh = setOf("on-both"), drawnRims = DrawnRims())
        mainClock.autoAdvance = false
        setContent {
            MaterialTheme(scheme) {
                TileTime(now) {
                    Row {
                        for (id in listOf("first", "second")) {
                            val view = shown(tile.copy(id = id), elements { photo(photo) })
                            WidgetTile(view, redPicture, null, dimmed = false, Modifier.size(side).testTag(id), rim = rim)
                        }
                    }
                }
            }
        }
        fun ringedAtTheRight(id: String) = onNodeWithTag(id).captureToImage().toPixelMap().atRightEdge(1.5.dp).near(scheme.primary)
        mainClock.advanceTimeBy(150)
        waitForIdle()
        assertFalse(ringedAtTheRight("second"), "the second ring popped in whole")
        mainClock.advanceTimeBy(2.seconds.inWholeMilliseconds)
        waitForIdle()
        assertTrue(ringedAtTheRight("first"), "the first tile has no ring")
        assertTrue(ringedAtTheRight("second"), "the second tile has no ring")
    }

    @Test
    fun aRingCutShortByTheWindowLosingFocusIsWholeWhenFocusReturns() = runComposeUiTest {
        val window = object : WindowInfo {
            override var isWindowFocused by mutableStateOf(true)
        }
        val rim = TileRim(fresh = setOf("cut-short"), drawnRims = DrawnRims())
        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(LocalWindowInfo provides window) {
                MaterialTheme(scheme) {
                    TileTime(now) {
                        WidgetTile(shown(tile, elements { photo(photo) }), redPicture, null, dimmed = false, Modifier.size(side).testTag(TILE), rim = rim)
                    }
                }
            }
        }
        mainClock.advanceTimeBy(150)
        window.isWindowFocused = false
        mainClock.advanceTimeBy(100)
        window.isWindowFocused = true
        mainClock.advanceTimeBy(2.seconds.inWholeMilliseconds)
        waitForIdle()
        val frame = onNodeWithTag(TILE).captureToImage().toPixelMap()
        assertTrue(frame.atRightEdge(1.5.dp).near(scheme.primary), "the ring stayed half drawn: ${frame.atRightEdge(1.5.dp)}")
    }

    @Test
    fun aSeenPhotoFillsItsTileWithTheCornersOfEveryOtherTile() = runComposeUiTest {
        val frame = showTile(TileRim(fresh = emptySet()))
        assertTrue(frame.atLeftEdge(1.dp).isRed(), "a seen photo sits inset in a mat: ${frame.atLeftEdge(1.dp)}")
        assertFalse(frame.at(SharpCornerProbe).isRed(), "the photo corner is sharper than the tile radius")
        assertTrue(frame.at(RoundCornerProbe).isRed(), "the photo corner is rounder than the tile radius")
    }

    @Test
    fun aPhotoWhoseLastItemIsSeenGrowsToItsTileInsteadOfJumping() = runComposeUiTest {
        val rim = mutableStateOf(TileRim(fresh = setOf("unseen")))
        showTile(rim)
        rim.value = TileRim(fresh = emptySet())
        mainClock.advanceTimeByFrame()
        mainClock.advanceTimeByFrame()
        waitForIdle()
        val growing = onNodeWithTag(TILE).captureToImage().toPixelMap()
        assertFalse(growing.atLeftEdge(1.dp).isRed(), "the photo jumped to the tile edge on the frame its item was seen")
        mainClock.advanceTimeBy(2.seconds.inWholeMilliseconds)
        waitForIdle()
        assertTrue(onNodeWithTag(TILE).captureToImage().toPixelMap().atLeftEdge(1.dp).isRed(), "the photo did not grow to the tile edge")
    }

    @Test
    fun aRingedRoundedPhotoKeepsTheTileRadiusInsteadOfASmallerConcentricOne() = runComposeUiTest {
        val frame = showTile(TileRim(fresh = setOf("unseen")))
        assertFalse(frame.at(8.8.dp).isRed(), "the photo corner is sharper than the tile radius")
        assertTrue(frame.at(11.dp).isRed(), "the photo corner is rounder than the tile radius")
    }

    private fun ComposeUiTest.showEnding(rim: TileRim?, at: MutableState<Instant>): PixelMap {
        mainClock.autoAdvance = false
        val posted = photoOf("p", now + 24.hours, now)
        setContent {
            MaterialTheme(scheme) {
                TileTime(at) {
                    val onSurface = Modifier.size(side).testTag(TILE).background(scheme.surface)
                    WidgetTile(shown(tile, elements { photo(posted) }), redPicture, null, dimmed = false, onSurface, rim = rim)
                }
            }
        }
        mainClock.advanceTimeBy(2.seconds.inWholeMilliseconds)
        waitForIdle()
        return onNodeWithTag(TILE).captureToImage().toPixelMap()
    }

    @Test
    fun anOwnOrSeenPhotoNearItsEndDrainsAnErrorRim() = runComposeUiTest {
        val frame = showEnding(rim = null, at = mutableStateOf(now + 24.hours - 20.minutes))
        assertTrue(frame.atRightEdge(1.5.dp).near(scheme.error), "20 min left do not reach the right side: ${frame.atRightEdge(1.5.dp)}")
        assertFalse(frame.atLeftEdge(1.5.dp).near(scheme.error), "the drained part is not faint")
        assertFalse(frame.atLeftEdge(1.5.dp).near(scheme.surface), "the drained part has no track")
        assertFalse(frame.atLeftEdge(4.dp).isRed(), "the photo covers the gap")
    }

    @Test
    fun aSeenPhotoEnteringItsLastHoursShrinksIntoTheRimInsteadOfJumping() = runComposeUiTest {
        val at = mutableStateOf(now + 20.hours)
        assertTrue(showEnding(rim = TileRim(emptySet()), at).atLeftEdge(1.dp).isRed(), "a seen photo far from its end has a rim")
        at.value = now + 21.hours
        val gapReached = generateSequence(0) { it + 1 }.first {
            mainClock.advanceTimeByFrame()
            it == 120 || !onNodeWithTag(TILE).captureToImage().toPixelMap().atLeftEdge(4.dp).isRed()
        }
        assertTrue(gapReached in 4..60, "the photo took $gapReached frames to leave the band")
        mainClock.advanceTimeBy(2.seconds.inWholeMilliseconds)
        assertTrue(onNodeWithTag(TILE).captureToImage().toPixelMap().atLeftEdge(1.5.dp).near(scheme.error), "a full window is not a full rim")
    }

    @Test
    fun aRimGoingOutFadesInItsOwnColour() = runComposeUiTest {
        val rim = mutableStateOf(TileRim(fresh = setOf("going-a", "going-b")))
        showTile(rim)
        rim.value = TileRim(fresh = emptySet())
        val fading = List(6) {
            mainClock.advanceTimeByFrame()
            onNodeWithTag(TILE).captureToImage().toPixelMap().atLeftEdge(1.5.dp)
        }
        assertTrue(fading.first().alpha > 0.5f, "the rim vanished on the frame its last post was seen: $fading")
        assertTrue(fading.first().near(scheme.primary), "the rim changed colour as it went out: $fading")
    }

    private fun PixelMap.at(probe: Dp): Color = (width * (probe / side)).toInt().let { this[it, it] }

    private companion object {
        const val TILE = "tile"
        val SharpCornerProbe = 3.dp
        val RoundCornerProbe = 6.dp
    }
}
