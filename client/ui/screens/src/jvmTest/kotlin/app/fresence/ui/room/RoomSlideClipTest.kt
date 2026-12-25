package app.fresence.ui.room

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import app.fresence.ui.app.TileTime
import app.fresence.uikit.captureToImage
import app.fresence.uikit.runSkikoComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

private val Header = Color.Green
private val RingAboveTheRoom = 12.dp
private const val HEADER_TAG = "header"
private const val MID_SLIDE_MS = 150L

@OptIn(ExperimentalTestApi::class)
class RoomSlideClipTest {
    private lateinit var swipe: RoomSwipe

    private fun ComposeUiTest.twoRooms(room: Modifier) {
        val rooms = listOf("a", "b")
        var selected by mutableStateOf("a")
        setContent {
            swipe = rememberRoomSwipe()
            SideEffect {
                swipe.sync(rooms, selected)
                swipe.onSelect = { selected = it }
            }
            TileTime(mutableStateOf(Instant.parse("2026-10-06T12:00:00Z"))) {
                Column(Modifier.size(360.dp, 640.dp)) {
                    Box(Modifier.fillMaxWidth().height(64.dp).testTag(HEADER_TAG).background(Header))
                    CompositionLocalProvider(LocalRoomSwipe provides swipe) {
                        RoomPager(rooms, { selected }) { _, _ -> Box(Modifier.fillMaxSize().then(room)) }
                    }
                }
            }
        }
        waitForIdle()
    }

    private fun ComposeUiTest.slide() {
        mainClock.autoAdvance = false
        swipe.step(1)
        mainClock.advanceTimeBy(MID_SLIDE_MS)
        waitForIdle()
        assertTrue(swipe.offset != 0f, "the room did not move")
    }

    private fun ComposeUiTest.paintedOverTheHeader(): Int {
        val pixels = onNodeWithTag(HEADER_TAG).captureToImage().toPixelMap()
        return (0 until pixels.width).flatMap { x -> (0 until pixels.height).map { y -> pixels[x, y] } }.count { it != Header }
    }

    @Test
    fun aRoomLeavingUpDoesNotPaintOverTheHeader() = runSkikoComposeUiTest(Size(360f, 640f)) {
        twoRooms(Modifier.background(Color.Red))
        slide()

        assertEquals(0, paintedOverTheHeader(), "header pixels painted over by the sliding room")
    }

    @Test
    fun aRingAroundTheTopCardIsWholeAtRestAndStaysUnderTheHeaderInASlide() = runSkikoComposeUiTest(Size(360f, 640f)) {
        twoRooms(
            Modifier.drawBehind {
                val above = RingAboveTheRoom.toPx()
                drawRect(Color.Red, Offset(0f, -above), Size(size.width, above))
            },
        )
        assertEquals(
            with(density) {
                (360.dp.roundToPx() * RingAboveTheRoom.roundToPx())
            },
            paintedOverTheHeader(),
            "the room at rest cuts what it draws above its edge",
        )

        slide()
        assertEquals(0, paintedOverTheHeader(), "header pixels painted over by the sliding room")
    }
}
