package app.fresence.ui.room.clip

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TestBack
import app.fresence.ui.app.WithRunner
import app.fresence.ui.app.runOnMainClock
import app.fresence.ui.app.showsText
import app.fresence.ui.app.testPost
import app.fresence.ui.platform.ClipCamera
import app.fresence.ui.platform.ClipRecorder
import app.fresence.ui.platform.ClipSession
import app.fresence.ui.platform.FakeClipSession
import app.fresence.ui.room.NoMotion
import app.fresence.uikit.BackHandler
import app.fresence.uikit.captureToImage
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

private const val FRAME_MS = 16L
private const val DELETE = "Delete"
private const val FLIP = "Flip"
private const val FLASH = "Flash"
private const val STOP = "Stop"
private const val SEND = "Send"
private const val RECORD_MORE = "Record more"
private const val HOLD_HINT = "Hold to zoom or switch"
private const val FAB = "fab"
private const val VIEWFINDER = "viewfinder"
private const val CORNER = 4
private const val LIT = 0.9f
private val ClipStopTapWindow = 300L
private const val GRAB_RISE = 110
private const val GRAB_FRAMES = 30
private const val ONE_DISC_SLACK = 1.3f
private const val REDDISH = 0.1f
private const val NEAR_TRASH_DP = 75
private const val ON_TRASH_DP = 110
private const val SHORT_OF_TRASH_DP = 36
private const val ROUND_SLACK_PX = 2f
private const val WINDOW_DP = 200
private const val DISC_FROM_TRASH_DP = 104f
private const val DISC_SAMPLE_DP = 25f
private const val IDLE_HINT_RADIUS_DP = 29f
private const val SOLID_SLACK = 0.03f
private const val CATCH_FRAMES = 40
private const val MAX_GROW_STEP_DP = 4f

@OptIn(ExperimentalTestApi::class)
class ClipOverlayLeaveTest : MainClockTest() {
    private val control = ClipControl()
    private val post by lazy { testPost() }

    private var finishing = 0L

    private val back = TestBack()
    private var pageBacks = 0

    private val session = FakeClipSession { control.now }.apply {
        torch = false
        viewfinder = { Box(it.testTag(VIEWFINDER).background(Color.White)) }
        takeFile = { "clip.mp4" }
        takeLength = 3.seconds
        sentFile = { "clip.mp4" }
        onFinish = { delay(finishing) }
    }

    private val recorder = object : ClipRecorder {
        override val permitted = true

        override suspend fun requestPermissions() = true

        @Composable
        override fun rememberSession(): ClipSession = session
    }

    private fun ComposeUiTest.overlay(realFab: Boolean = false) {
        mainClock.autoAdvance = false
        setContent {
            val dispatcher = checkNotNull(LocalNavigationEventDispatcherOwner.current).navigationEventDispatcher
            DisposableEffect(dispatcher) {
                dispatcher.addInput(back)
                onDispose { dispatcher.removeInput(back) }
            }
            MaterialTheme(colorScheme = darkColorScheme()) {
                WithRunner {
                    BackHandler { pageBacks++ }
                    Box(Modifier.size(360.dp, 760.dp)) {
                        if (realFab) {
                            Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 120.dp)) { ClipFab(recorder, control, menuOpen = false, onTap = {}) }
                        } else {
                            val fab = Modifier.align(Alignment.BottomCenter).padding(bottom = 120.dp).size(ClipFabSize).testTag(FAB)
                            Box(fab.onGloballyPositioned { control.fab = it })
                        }
                        ClipOverlay(recorder, control, post)
                    }
                }
            }
        }
    }

    private fun ComposeUiTest.frames(ms: Long) = repeat((ms / FRAME_MS).toInt()) { mainClock.advanceTimeBy(FRAME_MS) }

    @Test
    fun theRecordingStartsAfterTheStartDelayOfFrameTime() = runOnMainClock {
        overlay()
        control.press()
        frames(ClipStartDelay.inWholeMilliseconds - 100)
        assertFalse(control.gesture.recording, "recording before the start delay of frame time passed")
        frames(200)
        assertTrue(control.gesture.recording, "not recording after the start delay of frame time passed")
    }

    @Test
    fun aHeldClipButtonGrowsIntoTheRecordDiscInsteadOfFadingInABiggerOneOverIt() = runOnMainClock {
        overlay(realFab = true)
        val fab = control.fab!!.boundsInRoot()
        val disc = darkColorScheme().primaryContainer
        val radii = mutableListOf<Float>()
        control.press()
        repeat((ClipStartDelay.inWholeMilliseconds / FRAME_MS - 1).toInt()) {
            mainClock.advanceTimeBy(FRAME_MS)
            radii += discRadius(fab.center, disc) / density.density
        }
        assertTrue(radii.zipWithNext().all { (a, b) -> abs(b - a) < MAX_GROW_STEP_DP }, "the disc edge jumps: $radii")
        assertTrue(radii.last() > ClipRecordSize.value / 2 - MAX_GROW_STEP_DP, "the disc is not near the record size before the recording starts: $radii")
    }

    private fun ComposeUiTest.discRadius(center: Offset, disc: Color): Float {
        val pixels = onRoot().captureToImage().toPixelMap()
        val y = center.y.toInt()
        return (center.x.toInt() until (center.x + ClipRecordSize.value * density.density).toInt()).lastOrNull { x ->
            val c = pixels[x, y]
            abs(c.red - disc.red) < SOLID_SLACK && abs(c.green - disc.green) < SOLID_SLACK && abs(c.blue - disc.blue) < SOLID_SLACK
        }?.let { it - center.x } ?: 0f
    }

    @Test
    fun theLiftPostsNothingAndStopThenSendLeavesTheOverlayWithNoRecordControlsDrawn() = runOnMainClock {
        overlay()
        val before = post.ui.posts.size
        control.press()
        frames(1500)
        assertTrue(control.gesture.recording)
        control.release()
        frames(FRAME_MS)
        assertEquals(before, post.ui.posts.size, "the lift sent the clip")
        assertEquals(ClipStage.LOCKED, control.gesture.stage)
        frames(1000)
        onNode(hasContentDescription(STOP)).performTouchInput { click() }
        frames(1000)
        assertEquals(ClipStage.REVIEWING, control.gesture.stage)
        onNode(hasText(SEND) and hasClickAction()).performClick()
        frames(2000)
        assertEquals(before + 1, post.ui.posts.size, "Send did not post the clip")
        assertEquals(ClipStage.IDLE, control.gesture.stage)
        assertFalse(trashHintShown(), "the record controls stay after the overlay left")
        onAllNodes(hasContentDescription(STOP)).assertCountEquals(0)
    }

    @Test
    fun sendNarrowsThePillIntoTheRecordButtonAndFliesThePreviewIntoItInsteadOfSwitchingTheScreen() = runOnMainClock {
        overlay()
        control.press()
        frames(1500)
        control.release()
        frames(1000)
        onNode(hasContentDescription(STOP)).performTouchInput { click() }
        frames(1000)
        val pill = onNodeWithTag(CLIP_SEND_TAG).fetchSemanticsNode().boundsInRoot
        val fab = onNodeWithTag(FAB).fetchSemanticsNode().boundsInRoot
        onNode(hasText(SEND) and hasClickAction()).performClick()
        val shapes = mutableListOf<Rect>()
        val previews = mutableListOf<Rect>()
        repeat((1500 / FRAME_MS).toInt()) {
            mainClock.advanceTimeBy(FRAME_MS)
            onAllNodesWithTag(CLIP_LANDING_TAG).fetchSemanticsNodes().firstOrNull()?.let { shapes += it.boundsInRoot }
            onAllNodesWithTag(VIEWFINDER).fetchSemanticsNodes().firstOrNull()?.let { previews += it.boundsInRoot }
        }
        assertEquals(ClipStage.IDLE, control.gesture.stage)
        assertTrue(shapes.size > 10, "Send drew no pill moving to the record button: ${shapes.size} frames")
        assertTrue(abs(shapes.first().width - pill.width) < pill.width / 4, "the moving pill did not start as the Send pill: ${shapes.first()} vs $pill")
        assertTrue(shapes.zipWithNext().all { (a, b) -> b.width <= a.width + 1f }, "the pill widened on its way: ${shapes.map { it.width }}")
        val landed = shapes.last()
        assertTrue(near(landed.center, fab.center, 1f) && abs(landed.width - fab.width) <= 1f, "the pill ended at $landed, not on the record button $fab")
        val preview = previews.last()
        assertTrue(near(preview.center, fab.center, 2f) && preview.width < fab.width, "the preview ended at $preview, not inside the record button $fab")
    }

    @Test
    fun sendStartsTheFlightInTheNextFramesWhileTheClipIsStillFinishing() = runOnMainClock {
        finishing = 400L
        overlay()
        val before = post.ui.posts.size
        control.press()
        frames(1500)
        control.release()
        frames(1000)
        onNode(hasContentDescription(STOP)).performTouchInput { click() }
        frames(1000)
        val home = onNodeWithTag(VIEWFINDER).fetchSemanticsNode().boundsInRoot
        onNode(hasText(SEND) and hasClickAction()).performClick()
        frames(FRAME_MS * 4)
        val moved = onNodeWithTag(VIEWFINDER).fetchSemanticsNode().boundsInRoot
        assertEquals(before, post.ui.posts.size, "the clip finished before the test could look at the flight")
        assertTrue(moved.center.y > home.center.y + 4f || moved.width < home.width - 4f, "the preview waited for the clip to finish: $home then $moved")
        frames(1500)
        assertEquals(ClipStage.IDLE, control.gesture.stage)
    }

    @Test
    fun backWhileTheSendFliesStaysInTheAppInsteadOfReachingThePageUnderTheOverlay() = runOnMainClock {
        finishing = 1200L
        overlay()
        val before = post.ui.posts.size
        holdRecording()
        control.release()
        frames(1000)
        onNode(hasContentDescription(STOP)).performTouchInput { click() }
        frames(1000)
        onNode(hasText(SEND) and hasClickAction()).performClick()
        frames(150)
        runOnIdle { back.back() }
        frames(850)
        assertEquals(ClipStage.SENT, control.gesture.stage)
        runOnIdle { back.back() }
        frames(1500)
        assertEquals(0, pageBacks, "Back went past the overlay to the page under it, which closes the app")
        assertEquals(before + 1, post.ui.posts.size, "Back during the send dropped the clip")
        assertEquals(ClipStage.IDLE, control.gesture.stage)
        runOnIdle { back.back() }
        assertEquals(1, pageBacks, "the overlay keeps Back after it left")
    }

    @Test
    fun theLandedPreviewStaysOnTheRecordButtonWhileTheClipIsStillFinishingInsteadOfFadingOut() = runOnMainClock {
        finishing = 1200L
        overlay()
        control.press()
        frames(1500)
        control.release()
        frames(1000)
        onNode(hasContentDescription(STOP)).performTouchInput { click() }
        frames(1000)
        val fab = onNodeWithTag(FAB).fetchSemanticsNode().boundsInRoot
        onNode(hasText(SEND) and hasClickAction()).performClick()
        frames(1000)
        assertEquals(ClipStage.SENT, control.gesture.stage)
        val lit = brightest(Rect(fab.center - Offset(4f, 4f), fab.center + Offset(4f, 4f)))
        assertTrue(lit > 0.9f, "the landed preview faded to $lit before the clip was posted")
    }

    @Test
    fun recordMoreAndEditFadeWithTheOverlayAtSendInsteadOfStayingGreyOverTheRoom() = runOnMainClock {
        overlay()
        control.press()
        frames(1500)
        control.release()
        frames(1000)
        onNode(hasContentDescription(STOP)).performTouchInput { click() }
        frames(1000)
        val actions = onNode(hasText(RECORD_MORE)).fetchSemanticsNode().boundsInRoot
        onNode(hasText(SEND) and hasClickAction()).performClick()
        var lastLit = 0f
        repeat((1500 / FRAME_MS).toInt()) {
            mainClock.advanceTimeBy(FRAME_MS)
            if (control.gesture.stage == ClipStage.SENT) lastLit = brightest(actions)
        }
        assertEquals(ClipStage.IDLE, control.gesture.stage)
        assertTrue(lastLit < 0.05f, "Record more and Edit still drawn at brightness $lastLit in the last frame of the leave")
    }

    private fun ComposeUiTest.brightest(area: Rect): Float {
        val pixels = onRoot().captureToImage().toPixelMap()
        var top = 0f
        for (x in area.left.toInt() until area.right.toInt()) {
            for (y in area.top.toInt() until area.bottom.toInt()) {
                val c = pixels[x, y]
                top = maxOf(top, (c.red + c.green + c.blue) / 3 * c.alpha)
            }
        }
        return top
    }

    private fun near(a: Offset, b: Offset, slack: Float) = abs(a.x - b.x) <= slack && abs(a.y - b.y) <= slack

    private fun ComposeUiTest.holdRecording() {
        control.press()
        frames(1900)
    }

    private fun ComposeUiTest.node(description: String) = onNode(hasContentDescription(description)).fetchSemanticsNode()

    @Test
    fun theSwipeControlsFadeOutAtTheLiftInsteadOfVanishing() = runOnMainClock {
        overlay()
        holdRecording()
        assertTrue(trashHintShown())
        control.release()
        assertEquals(ClipStage.LOCKED, control.gesture.stage)
        repeat(3) {
            frames(FRAME_MS)
            assertTrue(trashHintShown(), "the swipe controls are gone ${it + 1} frames after the lift")
        }
        frames(1000)
        assertFalse(trashHintShown(), "the swipe controls stay after the lift")
    }

    @Test
    fun handsFreeShowsDeleteStopAndSwitchWithTheHoldHintAndFlashOnThePreview() = runOnMainClock {
        overlay()
        holdRecording()
        control.release()
        frames(1000)
        assertEquals(ClipStage.LOCKED, control.gesture.stage)
        val delete = node(DELETE).positionInRoot.x
        val stop = node(STOP).positionInRoot.x
        val switch = node(FLIP).positionInRoot.x
        assertTrue(delete < stop && stop < switch, "the thumb row is not Delete, Stop, Switch: $delete $stop $switch")
        assertTrue(showsText(HOLD_HINT), "no hold hint by the disc")
        val hint = onNode(hasText(HOLD_HINT)).fetchSemanticsNode().boundsInRoot
        assertTrue(hint.bottom < node(STOP).boundsInRoot.top, "the hold hint is not above the thumb row: $hint")
        val flash = node(FLASH).boundsInRoot
        val timer = onNodeWithTag(CLIP_TIMER_TAG).fetchSemanticsNode().boundsInRoot
        val onPreview = flash.top > timer.bottom && flash.bottom < hint.top && flash.left > node(STOP).boundsInRoot.right
        assertTrue(onPreview, "Flash is not on the preview's top right: $flash")
    }

    @Test
    fun deleteStaysInTheThumbRowSlotWhenTheDiscIsHeldAgain() = runOnMainClock {
        overlay()
        holdRecording()
        control.release()
        frames(1000)
        val delete = node(DELETE).boundsInRoot.center
        control.press()
        frames(1000)
        val trash = onNodeWithTag(CLIP_TRASH_HINT_TAG).fetchSemanticsNode().boundsInRoot.center
        assertTrue((trash - delete).getDistance() < 2f, "the trash target moved from $delete to $trash when the disc was held again")
    }

    @Test
    fun aHoldShowsOnlyTheSwipeTrashNotTheDeleteButton() = runOnMainClock {
        overlay()
        holdRecording()
        frames(1000)
        assertTrue(trashHintShown())
        onAllNodes(hasContentDescription(DELETE)).assertCountEquals(0)
        control.release()
        frames(1000)
        onAllNodes(hasContentDescription(DELETE)).assertCountEquals(1)
    }

    @Test
    fun deleteOnTheSendStepDiscardsTheTakeWithoutSending() = runOnMainClock {
        overlay()
        val before = post.ui.posts.size
        holdRecording()
        control.release()
        frames(1000)
        onNode(hasContentDescription(STOP)).performTouchInput { click() }
        frames(1000)
        assertEquals(ClipStage.REVIEWING, control.gesture.stage)
        onNode(hasContentDescription(DELETE)).performClick()
        frames(1000)
        assertEquals(ClipStage.IDLE, control.gesture.stage)
        frames(2000)
        assertEquals(before, post.ui.posts.size, "Delete sent the clip")
    }

    @Test
    fun noFlashButtonWithoutATorch() = runOnMainClock {
        session.torch = null
        overlay()
        holdRecording()
        control.release()
        frames(1000)
        onAllNodes(hasContentDescription(FLASH)).assertCountEquals(0)
        onAllNodes(hasContentDescription(STOP)).assertCountEquals(1)
    }

    @Test
    fun flashTogglesTheTorchAndOnTheFrontCameraLightsTheScreenWhite() = runOnMainClock {
        overlay()
        holdRecording()
        control.release()
        frames(1000)
        assertFalse(corner() > LIT, "the screen is bright before Flash")
        onNode(hasContentDescription(FLASH)).performClick()
        frames(1000)
        assertEquals(true, session.torch)
        assertTrue(corner() > LIT, "the front camera Flash did not light the screen")
        onNode(hasContentDescription(FLASH)).performClick()
        frames(1000)
        assertEquals(false, session.torch)
        assertFalse(corner() > LIT, "the screen stays bright after Flash went off")
    }

    @Test
    fun theBackCameraFlashLeavesTheScreenAsItIs() = runOnMainClock {
        overlay()
        holdRecording()
        control.release()
        control.flip()
        frames(1000)
        assertEquals(ClipCamera.BACK, control.gesture.camera)
        onNode(hasContentDescription(FLASH)).performClick()
        frames(1000)
        assertEquals(true, session.torch)
        assertFalse(corner() > LIT, "the back camera Flash lit the screen")
    }

    @Test
    fun aTapOnTheStopDiscStopsTheRecording() = runOnMainClock {
        overlay()
        holdRecording()
        control.release()
        frames(1000)
        onNode(hasContentDescription(STOP)).performTouchInput { click() }
        frames(FRAME_MS * 3)
        assertEquals(ClipStage.REVIEWING, control.gesture.stage)
    }

    @Test
    fun aPressOnTheStopDiscHoldsAgainAndLettingGoKeepsRecording() = runOnMainClock {
        overlay()
        holdRecording()
        control.release()
        frames(1000)
        val disc = stopCenter()
        onRoot().performTouchInput { down(disc) }
        frames(ClipStopTapWindow + FRAME_MS * 2)
        assertEquals(ClipStage.HOLDING, control.gesture.stage, "a press on the disc did not hold again")
        assertTrue(control.gesture.recording, "the recording broke on the second press")
        onRoot().performTouchInput { up() }
        frames(FRAME_MS * 3)
        assertEquals(ClipStage.LOCKED, control.gesture.stage)
        assertTrue(control.gesture.recording)
    }

    @Test
    fun grabbingTheStopDiscAndLettingGoAboveItDrawsOneDiscNotTwo() = runOnMainClock {
        overlay(realFab = true)
        holdRecording()
        control.release()
        frames(1000)
        val disc = stopCenter()
        val one = discArea()
        onRoot().performTouchInput {
            down(disc)
            advanceEventTime(FRAME_MS)
            moveBy(Offset(0f, -GRAB_RISE.dp.toPx()))
            advanceEventTime(FRAME_MS)
            moveBy(Offset(0f, -FRAME_MS.toFloat()))
        }
        repeat(GRAB_FRAMES) {
            mainClock.advanceTimeBy(FRAME_MS)
            assertTrue(discArea() < one * ONE_DISC_SLACK, "two discs ${it + 1} frames into the grab: ${discArea()} px against $one")
        }
        assertEquals(ClipStage.HOLDING, control.gesture.stage)
        onRoot().performTouchInput { up() }
        repeat(GRAB_FRAMES) {
            mainClock.advanceTimeBy(FRAME_MS)
            assertTrue(discArea() < one * ONE_DISC_SLACK, "two discs ${it + 1} frames after the lift: ${discArea()} px against $one")
        }
        assertEquals(ClipStage.LOCKED, control.gesture.stage)
    }

    @Test
    fun theHeldDiscNearTheTrashSnapsUnderItInsteadOfOverlappingIntoOneLumpyShape() = runOnMainClock {
        overlay(realFab = true)
        holdRecording()
        val threshold = with(density) { ClipSwipeThreshold.toPx() }
        for (pull in listOf(NEAR_TRASH_DP, ON_TRASH_DP)) {
            control.drag(-with(density) { pull.dp.toPx() }, 0f, threshold)
            frames(600)
            val trash = onNodeWithTag(CLIP_TRASH_HINT_TAG).fetchSemanticsNode().boundsInRoot.center
            val red = redBounds(Rect(trash, with(density) { WINDOW_DP.dp.toPx() } / 2))
            assertTrue(
                abs(red.width - red.height) <= ROUND_SLACK_PX,
                "the disc and the trash at $pull dp draw a ${red.width}x${red.height} shape, not one round disc",
            )
        }
    }

    @Test
    fun theHeldDiscFadesWhileTheTrashCatchesItInsteadOfSlidingInSolid() = runOnMainClock {
        overlay(realFab = true)
        holdRecording()
        val px = { dp: Float -> with(density) { dp.dp.toPx() } }
        val trash = onNodeWithTag(CLIP_TRASH_HINT_TAG).fetchSemanticsNode().boundsInRoot.center
        val solid = onRoot().captureToImage().toPixelMap()[(trash.x + px(DISC_FROM_TRASH_DP + DISC_SAMPLE_DP)).toInt(), trash.y.toInt()]
        control.drag(-px(ON_TRASH_DP.toFloat()), 0f, with(density) { ClipSwipeThreshold.toPx() })
        repeat(CATCH_FRAMES) { frame ->
            mainClock.advanceTimeBy(FRAME_MS)
            val pixels = onRoot().captureToImage().toPixelMap()
            val y = trash.y.toInt()
            val reddish = { x: Int -> pixels[x, y].let { it.red > it.green + REDDISH && it.red > it.blue + REDDISH } }
            val hint = (trash.x.toInt() downTo 0).takeWhile(reddish).count()
            if (hint <= px(IDLE_HINT_RADIUS_DP)) return@repeat
            val solidBeside = (trash.x.toInt() + hint + 2 until pixels.width).count { x ->
                val c = pixels[x, y]
                abs(c.red - solid.red) < SOLID_SLACK && abs(c.green - solid.green) < SOLID_SLACK && abs(c.blue - solid.blue) < SOLID_SLACK
            }
            assertEquals(0, solidBeside, "frame ${frame + 1} of the catch: the disc is still solid beside the grown trash")
        }
    }

    @Test
    fun theHaloMovesIntoTheTrashWithTheCaughtDiscInsteadOfStayingUnderTheFinger() = runOnMainClock {
        overlay(realFab = true)
        holdRecording()
        control.drag(-with(density) { ON_TRASH_DP.dp.toPx() }, 0f, with(density) { ClipSwipeThreshold.toPx() })
        frames(600)
        val trash = onNodeWithTag(CLIP_TRASH_HINT_TAG).fetchSemanticsNode().boundsInRoot.center
        val halo = onNodeWithTag(CLIP_HALO_TAG).fetchSemanticsNode().boundsInRoot.center
        assertTrue((halo - trash).getDistance() <= 1f, "the halo is centred at $halo, the trash that caught the disc at $trash")
    }

    @Test
    fun theTrashCatchesTheDiscOnlyWhereLiftingItDeletesTheClip() = runOnMainClock {
        overlay(realFab = true)
        holdRecording()
        for (pull in listOf(SHORT_OF_TRASH_DP, ON_TRASH_DP)) {
            if (control.gesture.stage == ClipStage.LOCKED) control.press()
            control.drag(-with(density) { pull.dp.toPx() }, 0f, with(density) { ClipSwipeThreshold.toPx() })
            frames(600)
            val trash = onNodeWithTag(CLIP_TRASH_HINT_TAG).fetchSemanticsNode().boundsInRoot.center
            val red = redBounds(Rect(trash, with(density) { WINDOW_DP.dp.toPx() } / 2))
            val caught = abs(red.width - red.height) <= ROUND_SLACK_PX
            control.release()
            frames(FRAME_MS)
            val landed = control.gesture.stage
            assertEquals(caught, landed == ClipStage.CANCELLED, "at $pull dp the trash caught the disc: $caught, the lift gave $landed")
        }
        assertEquals(ClipStage.CANCELLED, control.gesture.stage)
    }

    private fun ComposeUiTest.redBounds(window: Rect): Rect {
        val pixels = onRoot().captureToImage().toPixelMap()
        var box: Rect? = null
        for (x in window.left.toInt().coerceAtLeast(0) until window.right.toInt().coerceAtMost(pixels.width)) {
            for (y in window.top.toInt().coerceAtLeast(0) until window.bottom.toInt().coerceAtMost(pixels.height)) {
                val c = pixels[x, y]
                if (c.red > c.green + REDDISH && c.red > c.blue + REDDISH) {
                    val dot = Rect(x.toFloat(), y.toFloat(), x + 1f, y + 1f)
                    box = box?.let {
                        Rect(minOf(it.left, dot.left), minOf(it.top, dot.top), maxOf(it.right, dot.right), maxOf(it.bottom, dot.bottom))
                    } ?: dot
                }
            }
        }
        return box ?: error("nothing red is drawn")
    }

    private fun ComposeUiTest.discArea(): Int {
        val pixels = onRoot().captureToImage().toPixelMap()
        var red = 0
        for (x in 0 until pixels.width) {
            for (y in 0 until pixels.height) {
                val c = pixels[x, y]
                if (c.red > c.green + REDDISH && c.red > c.blue + REDDISH) red++
            }
        }
        return red
    }

    @Test
    fun slidingRightWhileHeldAgainSwitchesTheCamera() = runOnMainClock {
        overlay()
        holdRecording()
        control.release()
        frames(1000)
        val before = control.gesture.camera
        val disc = stopCenter()
        onRoot().performTouchInput {
            down(disc)
            advanceEventTime(ClipStopTapWindow + FRAME_MS)
            moveBy(Offset(ClipSwipeThreshold.toPx() / 4, 0f))
            advanceEventTime(FRAME_MS)
            moveBy(Offset(ClipSwipeThreshold.toPx(), 0f))
        }
        frames(FRAME_MS * 3)
        assertEquals(before.flipped, control.gesture.camera, "sliding right did not switch the camera")
        onRoot().performTouchInput { up() }
        frames(FRAME_MS * 3)
        assertEquals(ClipStage.LOCKED, control.gesture.stage)
    }

    @Test
    fun theDeleteButtonInTheThumbRowDeletesTheTake() = runOnMainClock {
        overlay()
        holdRecording()
        control.release()
        frames(1000)
        onNode(hasContentDescription(DELETE)).performClick()
        frames(FRAME_MS * 3)
        assertEquals(ClipStage.CANCELLED, control.gesture.stage)
    }

    @Test
    fun theTimerShowsTheElapsedTimeAboveThePreview() = runOnMainClock {
        overlay()
        holdRecording()
        control.release()
        frames(1000)
        assertTrue(showsText("0:02") || showsText("0:03"), "no timer in the top area")
        onNodeWithTag(CLIP_HALO_TAG).assertExists()
    }

    @Test
    fun atScaleZeroTheLiftShowsTheHandsFreeRowAtOnce() = runOnMainClock(effectContext = NoMotion) {
        overlay()
        holdRecording()
        control.release()
        frames(FRAME_MS * 3)
        assertFalse(trashHintShown(), "the swipe controls stay after the lift at scale 0")
        val delete = node(DELETE).positionInRoot.x
        frames(1000)
        assertEquals(node(DELETE).positionInRoot.x, delete, "the hands-free row is not at its place at scale 0")
    }

    private fun ComposeUiTest.trashHintShown() = onAllNodesWithTag(CLIP_TRASH_HINT_TAG).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.stopCenter() = node(STOP).let { it.positionInRoot + Offset(it.size.width / 2f, it.size.height / 2f) }

    private fun ComposeUiTest.corner(): Float = onRoot().captureToImage().toPixelMap()[CORNER, CORNER].let { (it.red + it.green + it.blue) / 3 }
}
