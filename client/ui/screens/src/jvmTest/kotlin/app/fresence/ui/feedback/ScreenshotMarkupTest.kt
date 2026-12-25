package app.fresence.ui.feedback

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import app.fresence.uikit.InspectedTile
import app.fresence.uikit.runComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val SHOT_PX = 240
private const val CHECKER_PX = 4

@OptIn(ExperimentalTestApi::class)
class ScreenshotMarkupTest {
    private fun checkerboard() = ImageBitmap(SHOT_PX, SHOT_PX).also { image ->
        val canvas = Canvas(image)
        val white = Paint().apply { color = Color.White }
        val black = Paint().apply { color = Color.Black }
        for (x in 0 until SHOT_PX step CHECKER_PX) {
            for (y in 0 until SHOT_PX step CHECKER_PX) {
                val paint = if ((x + y) / CHECKER_PX % 2 == 0) white else black
                canvas.drawRect(x.toFloat(), y.toFloat(), (x + CHECKER_PX).toFloat(), (y + CHECKER_PX).toFloat(), paint)
            }
        }
    }

    @Test
    fun ctrlZUndoesTheLastMark() = runComposeUiTest {
        val line = ScreenshotMark.Line(listOf(Offset(10f, 10f), Offset(50f, 50f)))
        val cover = ScreenshotMark.Cover(Offset(60f, 60f), Offset(120f, 120f))
        var done: MarkedScreenshot? = null
        setContent { MaterialTheme { ScreenshotMarkup(checkerboard(), listOf(line, cover), onDone = { done = it }, onClose = {}) } }
        onRoot().performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Z) } }
        onNodeWithText("Done").performClick()
        waitForIdle()
        assertEquals(listOf<ScreenshotMark>(line), done?.marks)
    }

    @Test
    fun hiddenAreaDoesNotDependOnWhatIsUnderIt() {
        val cover = ScreenshotMark.Cover(Offset(60f, 60f), Offset(180f, 180f))

        @Suppress("ktlint:standard:max-line-length")
        fun hiddenPixels(shot: ImageBitmap): List<Int> {
            var done: MarkedScreenshot? = null
            runComposeUiTest {
                setContent { MaterialTheme { ScreenshotMarkup(shot, listOf(cover), onDone = { done = it }, onClose = {}) } }
                onNodeWithText("Done").performClick()
                waitForIdle()
            }
            val pixels = done!!.image.toPixelMap()
            return (cover.from.y.toInt() until cover.to.y.toInt()).flatMap { y ->
                (cover.from.x.toInt() until cover.to.x.toInt()).map { x -> pixels[x, y].toArgb() }
            }
        }

        @Suppress("ktlint:standard:max-line-length")
        val white = ImageBitmap(SHOT_PX, SHOT_PX).also {
            Canvas(it).drawRect(0f, 0f, SHOT_PX.toFloat(), SHOT_PX.toFloat(), Paint().apply { color = Color.White })
        }
        assertEquals(hiddenPixels(white), hiddenPixels(checkerboard()))
    }

    @Test
    fun aMousePenDrawsFromTheFirstPixelOfMovement() = runComposeUiTest {
        var done: MarkedScreenshot? = null
        setContent { MaterialTheme { ScreenshotMarkup(checkerboard(), emptyList(), onDone = { done = it }, onClose = {}) } }
        onRoot().performMouseInput {
            moveTo(center)
            press()
            moveBy(Offset(2f, 0f))
            release()
        }
        onNodeWithText("Done").performClick()
        waitForIdle()
        assertTrue(done!!.marks.single() is ScreenshotMark.Line)
    }

    private fun tile(index: Int, left: Int, top: Int, right: Int, bottom: Int) =
        InspectedTile(grid = "detail", index = index, type = "photo", place = "0,0 1x1", bounds = listOf(left, top, right, bottom))

    @Test
    @Suppress("ktlint:standard:max-line-length")
    fun tappingATileWithTheFrameFramesItAndASecondTapTakesTheFrameBack() = runComposeUiTest {
        val whole = tile(0, 0, 0, SHOT_PX, SHOT_PX)
        var done: MarkedScreenshot? = null
        setContent {
            MaterialTheme {
                ScreenshotMarkup(checkerboard(), emptyList(), onDone = { done = it }, onClose = {}, initialTool = MarkupTool.FRAME, tiles = listOf(whole))
            }
        }
        onRoot().performTouchInput { click(center) }
        onNodeWithText("Done").performClick()
        waitForIdle()
        assertEquals(listOf<ScreenshotMark>(ScreenshotMark.Frame(Offset.Zero, Offset(SHOT_PX.toFloat(), SHOT_PX.toFloat()), 0)), done?.marks)
        onRoot().performTouchInput { click(center) }
        onNodeWithText("Done").performClick()
        waitForIdle()
        assertTrue(done!!.marks.isEmpty())
    }

    @Test
    fun marksPointAtTheTileTheyCircleFrameOrAimAt() {
        val tiles = listOf(tile(0, 0, 0, 100, 100), tile(1, 100, 0, 200, 100), tile(2, 0, 100, 200, 200), tile(3, 10, 110, 40, 140))
        val circleAroundSecond = ScreenshotMark.Line(listOf(Offset(95f, 50f), Offset(150f, -5f), Offset(205f, 50f), Offset(150f, 105f), Offset(95f, 50f)))
        val arrowIntoSmallInsideBig = ScreenshotMark.Arrow(Offset(150f, 190f), Offset(20f, 120f))
        val freeFrameOverFirst = ScreenshotMark.Frame(Offset(10f, 10f), Offset(80f, 80f))
        val cover = ScreenshotMark.Cover(Offset(110f, 110f), Offset(190f, 190f))
        assertEquals(setOf(1, 3, 0), pointedTiles(listOf(circleAroundSecond, arrowIntoSmallInsideBig, freeFrameOverFirst, cover), tiles))
    }
}
