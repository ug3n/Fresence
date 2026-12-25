package app.fresence.ui.room

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import app.fresence.card.tile.CardAmbient
import app.fresence.card.tile.LocalCardAmbient
import app.fresence.card.tile.providesWithMedia
import app.fresence.ui.app.SheetMarkProbe
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.WithRunner
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.room.sticker.StickerDraft
import app.fresence.ui.room.sticker.StickerDraftLayers
import app.fresence.ui.room.sticker.StickerStage
import app.fresence.uikit.FrameAction
import app.fresence.uikit.LocalFrameMarks
import app.fresence.uikit.runComposeUiTest
import kotlin.test.Test
import kotlin.time.Instant

@OptIn(ExperimentalTestApi::class)
class StickerSheetMarkTest {
    private val probe = SheetMarkProbe(FrameAction.EDITOR_SHEET)

    private fun ComposeUiTest.handleTop() = onNodeWithTag(HANDLE).fetchSemanticsNode().boundsInRoot.top

    private fun ComposeUiTest.frames(count: Int) = repeat(count) {
        mainClock.advanceTimeByFrame()
        probe.frame(handleTop())
    }

    private fun ComposeUiTest.pad() {
        val draft = StickerDraft(Sample.friends, Sample.theo, "Theo", stage = StickerStage.PAD)
        mainClock.autoAdvance = false
        setContent {
            TileTime(Instant.fromEpochSeconds(1_800_000_120), *LocalCardAmbient providesWithMedia CardAmbient()) {
                MaterialTheme(motionScheme = MotionScheme.expressive()) {
                    CompositionLocalProvider(LocalFrameMarks provides probe.marks) {
                        WithRunner {
                            Box(Modifier.wrapContentSize(Alignment.TopStart, unbounded = true).size(WIDTH.dp, HEIGHT.dp)) {
                                StickerDraftLayers(draft, onStick = { _, _ -> true }, onClose = {})
                            }
                        }
                    }
                }
            }
        }
        mainClock.advanceTimeBy(SETUP_MS)
    }

    private fun ComposeUiTest.openEditor() {
        val at = onNodeWithContentDescription(PAPER).fetchSemanticsNode().boundsInRoot.center
        onRoot().performTouchInput {
            down(at)
            up()
        }
        frames(SETTLE_FRAMES)
    }

    @Test
    fun aTrayAtRestEmitsNoMark() = runComposeUiTest {
        pad()
        frames(SETTLE_FRAMES)
        probe.assertQuiet()
    }

    @Test
    fun theRiseOfTheEditorSheetIsMarkedFromItsFirstMovingFrameToRest() = runComposeUiTest {
        pad()
        openEditor()
        probe.assertBracketsTheMove()
    }

    @Test
    fun aPullDownOfTheEditorSheetIsMarkedFromTheFirstMovingFrameToRest() = runComposeUiTest {
        pad()
        openEditor()
        probe.restart()
        val handle = onNodeWithTag(HANDLE).fetchSemanticsNode().boundsInRoot.center
        onRoot().performTouchInput { down(handle) }
        repeat(PULL_STEPS) {
            onRoot().performTouchInput { moveBy(Offset(0f, PULL_PX / PULL_STEPS)) }
            frames(1)
        }
        onRoot().performTouchInput { up() }
        frames(SETTLE_FRAMES)
        probe.assertBracketsTheMove()
    }

    private companion object {
        const val HANDLE = "sticker-handle"
        const val PAPER = "Pink paper"
        const val WIDTH = 360
        const val HEIGHT = 760
        const val SETUP_MS = 1500L
        const val SETTLE_FRAMES = 120
        const val PULL_STEPS = 6
        const val PULL_PX = 60f
    }
}
