package app.fresence.ui.room

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import app.fresence.model.LocalFile
import app.fresence.model.UploadId
import app.fresence.ui.app.runEagerOnMainClock
import app.fresence.ui.app.runSkikoOnMainClock
import app.fresence.ui.media.ARRIVAL_FAB_TAG
import app.fresence.ui.media.ArrivalFab
import app.fresence.ui.media.MediaEvent
import app.fresence.ui.media.PendingMedia
import app.fresence.uikit.captureToImage
import fresence.media.v1.Kind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val FRAME_MS = 16L
private const val LARGEST_STEP = 0.02f
private const val BUTTON = "button"

@OptIn(ExperimentalTestApi::class)
class UploadRingTest {
    @Test
    fun theUploadLineMovesWithoutStopsFallsOrJumpsBetweenUnevenUpdates() = runEagerOnMainClock {
        mainClock.autoAdvance = false
        var sent by mutableFloatStateOf(0f)
        setContent {
            MaterialTheme { FabOutboxMark(sending = true, sendingProgress = sent, waiting = false, modifier = Modifier.size(80.dp)) }
        }
        fun drawn() = onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
            .fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current
        val frames = mutableListOf<Float>()
        fun advance(ms: Long) = repeat((ms / FRAME_MS).toInt()) {
            mainClock.advanceTimeByFrame()
            frames += drawn()
        }

        advance(100)
        listOf(0.08f to 100L, 0.1f to 200L, 0.45f to 700L, 0.4f to 100L, 0.6f to 500L, 0.62f to 300L, 0.9f to 700L)
            .forEach { (update, gap) ->
                sent = update
                advance(gap)
            }
        val whileUpdating = frames.dropWhile { it == 0f }
        advance(1500)

        val steps = frames.zipWithNext { a, b -> b - a }
        assertTrue(steps.all { it >= 0f }, "the line fell: $frames")
        assertTrue(steps.all { it <= LARGEST_STEP }, "the line jumped by ${steps.max()}: $frames")
        val stood = whileUpdating.zipWithNext().count { (a, b) -> a == b }
        assertTrue(stood <= 1, "the line stood for $stood frames: $whileUpdating")
        assertTrue(frames.last() == 0.9f, "the line ended at ${frames.last()}")
    }

    @Test
    fun theFullRingDoesNotDropToEmptyInOneFrameWhenTheNextOneStarts() = runEagerOnMainClock {
        mainClock.autoAdvance = false
        var send by mutableStateOf("first")
        var sent by mutableFloatStateOf(1f)
        setContent { MaterialTheme { FabOutboxMark(sending = true, sent, waiting = false, Modifier.size(80.dp), send = send) } }
        fun lines() = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
            .fetchSemanticsNodes().map { it.config[SemanticsProperties.ProgressBarRangeInfo].current }
        repeat((1_500 / FRAME_MS).toInt()) { mainClock.advanceTimeByFrame() }
        assertEquals(listOf(1f), lines(), "the ring was not full before")

        send = "next"
        sent = 0f
        repeat(3) { mainClock.advanceTimeByFrame() }
        val crossing = lines()

        assertTrue(1f in crossing && crossing.size == 2, "the full ring was gone at once: $crossing")
        repeat((1_000 / FRAME_MS).toInt()) { mainClock.advanceTimeByFrame() }
        assertEquals(listOf(0f), lines(), "the old ring stayed")
    }

    @Test
    fun aCheckedArrivalLeavesTheButtonInsideItsRingAndStaysOff() = runSkikoOnMainClock {
        mainClock.autoAdvance = false
        val sent = MediaEvent.Sent(PendingMedia(LocalFile("/tmp/checked.jpg"), Kind.KIND_PHOTO), emptyList(), UploadId("checked"))
        var checked by mutableStateOf(false)
        setContent {
            MaterialTheme {
                Box(Modifier.size(80.dp).testTag(BUTTON).background(Color.White), contentAlignment = Alignment.Center) {
                    FabGlyph(checked, { Color.Black }) { Box(Modifier.size(24.dp).background(Color.Red)) }
                    ArrivalFab(sent, landed = true, leaving = false, Modifier.matchParentSize(), flown = true, checked = checked)
                }
            }
        }
        fun pixels() = onNodeWithTag(BUTTON).captureToImage().toPixelMap()
        fun settle() = repeat((1_500 / FRAME_MS).toInt()) { mainClock.advanceTimeByFrame() }
        settle()
        val (width, height) = pixels().let { it.width to it.height }
        fun off() = pixels().let { it[width / 2 - width / 5, height / 2] }
        fun ring() = pixels().let { image -> (0 until height / 2).map { image[width / 2, it] }.first { it != Color.White } }
        val covered = off()
        val arc = ring()
        assertTrue(covered != Color.White, "the picture was not on the button")

        checked = true
        settle()
        assertEquals(Color.White, off(), "the picture still covers the button")
        assertEquals(arc, ring(), "the ring left with the picture")

        checked = false
        settle()
        assertEquals(Color.White, off(), "the picture came back when the batch ended")
    }

    @Test
    fun theArrivalRingStartsWhereTheUploadLineWasDrawnNotWhereTheServerWas() = runEagerOnMainClock {
        mainClock.autoAdvance = false
        val upload = UploadId("clip")
        val sent = MediaEvent.Sent(PendingMedia(LocalFile("/tmp/ring.jpg"), Kind.KIND_PHOTO), emptyList(), upload)
        val ring = UploadRing()
        var sending by mutableStateOf(true)
        var landed by mutableStateOf(false)
        setContent {
            MaterialTheme {
                Box(Modifier.size(80.dp)) {
                    FabOutboxMark(sending, 0.9f, waiting = false, Modifier.matchParentSize(), setOf(upload), ring)
                    if (landed) {
                        val uploaded = { ring.takeOver(upload, 0.9f) }
                        ArrivalFab(sent, landed = true, leaving = false, Modifier.matchParentSize(), flown = true, uploaded = uploaded)
                    }
                }
            }
        }
        repeat(12) { mainClock.advanceTimeByFrame() }
        val drawn = ring.takeOver(upload, 0.9f)
        assertTrue(drawn in 0.05f..0.5f, "the line was not mid move: $drawn")

        sending = false
        landed = true
        mainClock.advanceTimeByFrame()
        val start = onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo) and hasAnyAncestor(hasTestTag(ARRIVAL_FAB_TAG)))
            .fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current

        assertTrue(start in drawn..drawn + LARGEST_STEP, "the arrival started at $start, the line was at $drawn")
        assertTrue(ring.takeOver(UploadId("other"), 0.9f) == 0.9f, "another upload took this line")
    }
}
