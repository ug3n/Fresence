package app.fresence.ui.media.capture

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.fresence.model.RoomId
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.runOnMainClock
import okio.ByteString.Companion.encodeUtf8
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val SETTLED_MS = 1500L

@OptIn(ExperimentalTestApi::class)
class CaptureRoomNameTest : MainClockTest() {
    private val geometry = CaptureGeometry(DpSize(390.dp, 844.dp), 24.dp, zoom = 1f..2f, lenses = 2)
    private val rest = CaptureState(RoomId("friends".encodeUtf8()), CaptureStage.Rest)

    @Test
    fun aTwoWordRoomNameOnTheTallTileWrapsCentredUnderItsIcon() = check("Fresence forever", cut = false)

    @Test
    fun aLongSingleWordRoomNameEndsInAnEllipsisOnTheSecondLine() = check("Supercalifragilisticexpialidocious", cut = true)

    @Test
    fun aLongCyrillicRoomNameAtABigFontStaysCentredInTwoLines() = check("Наша общая комната навсегда", cut = true, fontScale = 1.3f)

    private fun check(name: String, cut: Boolean, fontScale: Float = 1f) = runOnMainClock {
        mainClock.autoAdvance = false
        setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                    Box(Modifier.size(390.dp, 844.dp)) {
                        CaptureTiles(
                            rest,
                            CaptureShotsUi(),
                            geometry,
                            CaptureMeter(),
                            listOf(1f, 2f),
                            name,
                            CaptureActions(),
                            picture = { _, modifier -> Box(modifier) },
                            preview = { Box(it) },
                        )
                    }
                }
            }
        }
        mainClock.advanceTimeBy(SETTLED_MS)
        val node = onNode(hasText(name), useUnmergedTree = true).fetchSemanticsNode()
        val layouts = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        val layout = layouts.single()
        assertEquals(2, layout.lineCount, "$name takes ${layout.lineCount} lines")
        assertEquals(cut, layout.multiParagraph.didExceedMaxLines, "$name cut")
        assertEquals(TextOverflow.Ellipsis, layout.layoutInput.overflow)
        if (!cut) assertEquals(name.length, layout.getLineEnd(1, visibleEnd = true), "$name is shown only in part")
        val tileLeft = geometry.sent.left.value * density.density
        val tileRight = geometry.sent.right.value * density.density
        // Skiko measures an ellipsized line without its ellipsis.
        for (line in 0 until if (cut) 1 else 2) {
            val left = node.boundsInRoot.left + layout.getLineLeft(line)
            val right = node.boundsInRoot.left + layout.getLineRight(line)
            val off = abs((left + right) / 2 - (tileLeft + tileRight) / 2)
            assertTrue(off <= 2f * density.density, "line $line of $name is $off px off the middle of its tile")
            assertTrue(left > tileLeft && right < tileRight, "line $line of $name runs from $left to $right, the tile from $tileLeft to $tileRight")
        }
    }
}
