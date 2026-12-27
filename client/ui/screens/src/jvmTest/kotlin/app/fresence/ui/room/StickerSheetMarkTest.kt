package app.fresence.ui.room

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import app.fresence.card.tile.CardAmbient
import app.fresence.card.tile.LocalCardAmbient
import app.fresence.card.tile.providesWithMedia
import app.fresence.ui.app.SheetMarkProbe
import app.fresence.ui.app.TestBack
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.WithRunner
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.room.sticker.StickerDraft
import app.fresence.ui.room.sticker.StickerDraftLayers
import app.fresence.uikit.FrameAction
import app.fresence.uikit.LocalFrameMarks
import app.fresence.uikit.runComposeUiTest
import kotlin.test.Test
import kotlin.time.Instant

@OptIn(ExperimentalTestApi::class)
class StickerSheetMarkTest {
    private val probe = SheetMarkProbe(FrameAction.EDITOR_SHEET)

    private val input = TestBack()

    private fun ComposeUiTest.frames(count: Int) = repeat(count) {
        mainClock.advanceTimeByFrame()
        waitForIdle()
        probe.frame(onNodeWithTag("sticker-area").fetchSemanticsNode().positionInRoot.y)
    }

    private fun ComposeUiTest.editor() {
        val draft = StickerDraft(Sample.friends, Sample.theo, "Theo")
        mainClock.autoAdvance = false
        setContent {
            val dispatcher = checkNotNull(LocalNavigationEventDispatcherOwner.current).navigationEventDispatcher
            DisposableEffect(dispatcher) {
                dispatcher.addInput(input)
                onDispose { dispatcher.removeInput(input) }
            }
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
    }

    @Test
    fun theRiseOfTheStickerEditorIsMarkedFromItsFirstMovingFrameToRest() = runComposeUiTest {
        editor()
        frames(SETTLE_FRAMES)
        probe.assertBracketsTheMove()
    }

    @Test
    fun aStickerEditorAtRestEmitsNoMark() = runComposeUiTest {
        editor()
        frames(SETTLE_FRAMES)
        probe.restart()
        frames(SETTLE_FRAMES)
        probe.assertQuiet()
    }

    @Test
    fun theBackOutOfTheStickerEditorIsMarkedFromItsFirstMovingFrameToRest() = runComposeUiTest {
        editor()
        frames(SETTLE_FRAMES)
        probe.restart()
        runOnUiThread { input.back() }
        frames(SETTLE_FRAMES)
        probe.assertBracketsTheMove()
    }

    private companion object {
        const val WIDTH = 360
        const val HEIGHT = 760
        const val SETTLE_FRAMES = 120
    }
}
