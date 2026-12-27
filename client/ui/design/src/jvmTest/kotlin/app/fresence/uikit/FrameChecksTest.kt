package app.fresence.uikit

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.fresence.uikit.captureToImage
import app.fresence.uikit.runSkikoComposeUiTest
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class FrameChecksTest {
    private val window = androidx.compose.ui.geometry.Size(360f, 640f)

    private fun run(block: ComposeUiTest.() -> Unit) = runSkikoComposeUiTest(window) { block() }

    private fun ComposeUiTest.visibility(enter: EnterTransition, exit: ExitTransition, onFrames: Int = 30): Pair<FrameTrace, FrameTrace> {
        var shown by mutableStateOf(false)
        mainClock.autoAdvance = false
        setContent {
            Box(Modifier.fillMaxSize().background(Color.White)) {
                AnimatedVisibility(shown, enter = enter, exit = exit) { Box(Modifier.testTag(BOX).size(100.dp).background(Color.Black)) }
            }
        }
        mainClock.advanceTimeByFrame()
        val appearing = traceFrames(onFrames, tags = listOf(BOX), pixels = true) { if (it == 0) shown = true }
        val disappearing = traceFrames(onFrames, tags = listOf(BOX), pixels = true) { if (it == 0) shown = false }
        return appearing to disappearing
    }

    @Test
    fun aFadeIsNotAPop() = run {
        val (appearing, disappearing) = visibility(fadeIn(tween(300)), fadeOut(tween(300)))
        appearing.assertNoPop(BOX)
        disappearing.assertNoPop(BOX, disappearing.regionOf(BOX))
    }

    @Test
    fun aNodeThatAppearsWithNoEnterTransitionIsAPop() = run {
        val (appearing, _) = visibility(EnterTransition.None, ExitTransition.None)
        val failure = assertFailsWith<AssertionError> { appearing.assertNoPop(BOX) }
        assertTrue("popped between frames" in failure.message.orEmpty(), failure.message)
    }

    @Test
    fun aNodeThatLeavesWithNoExitTransitionIsAPop() = run {
        val (_, disappearing) = visibility(fadeIn(tween(300)), ExitTransition.None)
        val failure = assertFailsWith<AssertionError> { disappearing.assertNoPop(BOX, disappearing.regionOf(BOX)) }
        assertTrue("popped between frames" in failure.message.orEmpty(), failure.message)
    }

    @Test
    fun aRegionThatNeverChangesIsReportedInsteadOfPassing() = run {
        mainClock.autoAdvance = false
        setContent { Box(Modifier.fillMaxSize().background(Color.White).testTag(BOX)) }
        val trace = traceFrames(5, tags = listOf(BOX), pixels = true)
        val failure = assertFailsWith<AssertionError> { trace.assertNoPop(BOX) }
        assertTrue("nothing changed" in failure.message.orEmpty(), failure.message)
    }

    private fun ComposeUiTest.slide(vararg legs: Pair<Float, FiniteAnimationSpec<Float>>, snapAt: Long? = null, snap: Float = 0f): FrameTrace {
        val x = Animatable(0f)
        mainClock.autoAdvance = false
        setContent {
            LaunchedEffect(Unit) {
                for ((to, spec) in legs) x.animateTo(to, spec)
            }
            if (snapAt != null) {
                LaunchedEffect(Unit) {
                    delay(snapAt)
                    x.snapTo(x.value + snap)
                }
            }
            Box(Modifier.fillMaxSize()) {
                Box(Modifier.offset { IntOffset(x.value.toInt(), 0) }.testTag(MOVER).size(40.dp).background(Color.Red))
                Box(Modifier.offset { IntOffset(0, 300) }.testTag(BYSTANDER).size(40.dp).background(Color.Blue))
            }
        }
        return traceFrames(40, tags = listOf(MOVER, BYSTANDER))
    }

    @Test
    fun aTweenIsContinuous() = run {
        slide(300f to tween(400)).assertContinuous(MOVER, bystanders = listOf(BYSTANDER))
    }

    @Test
    fun aCriticallyDampedSpringIsContinuous() = run {
        slide(300f to spring(1f)).assertContinuous(MOVER, bystanders = listOf(BYSTANDER))
    }

    @Test
    fun aSnapInTheMiddleOfAMoveIsAJump() = run {
        val trace = slide(300f to tween(600), snapAt = 250, snap = 300f)
        val failure = assertFailsWith<AssertionError> { trace.assertContinuous(MOVER) }
        assertTrue("jumped" in failure.message.orEmpty(), failure.message)
    }

    @Test
    fun aMoveThatGoesTheWrongWayAndComesBackIsAReversal() = run {
        val trace = slide(300f to tween(200), 100f to tween(200))
        val failure = assertFailsWith<AssertionError> { trace.assertContinuous(MOVER) }
        assertTrue("went back" in failure.message.orEmpty(), failure.message)
    }

    @Test
    fun aBouncySpringOvershootsTheTolerance() = run {
        val trace = slide(300f to spring(0.4f))
        assertFailsWith<AssertionError> { trace.assertContinuous(MOVER) }
    }

    @Test
    fun aBystanderThatMovesFails() = run {
        val trace = slide(300f to tween(400))
        val failure = assertFailsWith<AssertionError> { trace.assertContinuous(BYSTANDER, bystanders = listOf(MOVER)) }
        assertTrue("bystander \"$MOVER\" moved" in failure.message.orEmpty(), failure.message)
    }

    @Test
    fun aValueThatStepsAfterAGlideIsAJump() {
        val glide = List(20) { it * 1f } + List(10) { 40f + it }
        assertTrue("jumped" in jumpProblem("width", glide.zipWithNext { a, b -> kotlin.math.abs(b - a) }).orEmpty())
        assertNull(jumpProblem("width", glide.take(20).zipWithNext { a, b -> kotlin.math.abs(b - a) }))
    }

    @Test
    fun aStepThatIsSmallInDpIsNotAJump() {
        assertNull(jumpProblem("width", listOf(0f, 0f, 3f, 0f, 0f)))
        assertEquals(null, retreatProblem("width", listOf(0f, 5f, 10f, 10.5f, 10f, 10f)))
    }

    @Test
    fun aClipThatShowsAnEarlierFrameOrItsFirstAfterPlayingGoesBack() {
        assertNull(playheadProblem("clip", listOf(null, 40, 40, 41, null, 43), playedTo = 40))
        assertTrue("position 0 at frame 1 after it played to 40" in playheadProblem("clip", listOf(null, 0, 41), playedTo = 40).orEmpty())
        assertTrue("position 37 at frame 2 after 42 at frame 1" in playheadProblem("clip", listOf(41, 42, 37, 43)).orEmpty())
    }

    @Test
    fun aPlayingClipThatHoldsOnePositionPastTheLimitStalls() {
        assertNull(playheadStallProblem("clip", listOf(40, 40, null, 40, 41, 42), limit = 2))
        val stalled = playheadStallProblem("clip", listOf(39, 40, 40, null, 40, 40, 41), limit = 2)
        assertTrue("held position 40 for over 2 shown frames up to frame 5" in stalled.orEmpty())
    }

    @Test
    fun anElementThatDimsAndComesBackIsABlink() {
        val dip = listOf(0f, 0f, 0.1f, 0.2f, 0.1f, 0f, 0f)
        assertTrue("blinked" in blinkProblem("ring", dip).orEmpty())
    }

    @Test
    fun anElementThatFadesAwayOrStaysIsNotABlink() {
        assertNull(blinkProblem("ring", listOf(0f, 0.1f, 0.2f, 0.3f, 0.3f)))
        assertNull(blinkProblem("ring", listOf(0f, 0f, 0f, 0f)))
        assertNull(blinkProblem("ring", listOf(0f, 0.01f, 0.02f, 0.01f, 0f)))
    }

    @Test
    fun aRegionThatShowsWhatIsBehindItForMoreThanTheCrossoverIsBlank() {
        val behind = List(9) { Color.White }
        val face = List(9) { Color.Red }
        assertNull(blankProblem("cell", listOf(face, behind, behind, face), behind))
        assertTrue("3 frames" in blankProblem("cell", listOf(face, behind, behind, behind, face), behind).orEmpty())
        assertNull(blankProblem("cell", listOf(face, behind, face), behind, maxFrames = 1))
    }

    private fun roundedRect(width: Int, height: Int, radius: Float): (Int, Int) -> Boolean = { x, y ->
        val dx = maxOf(radius - (x + 0.5f), (x + 0.5f) - (width - radius), 0f)
        val dy = maxOf(radius - (y + 0.5f), (y + 0.5f) - (height - radius), 0f)
        dx * dx + dy * dy <= radius * radius
    }

    @Test
    fun theCornerRadiusOfARoundedRectIsMeasuredWithinAPixel() {
        for (radius in listOf(0f, 10f, 42f, 60f)) {
            val measured = checkNotNull(cornerRadiusPx(300, 200, roundedRect(300, 200, radius)))
            assertTrue(abs(measured - radius) < 1f, "radius $radius measured as $measured")
        }
    }

    @Test
    fun aCircleMeasuresAsHalfItsSide() {
        val measured = checkNotNull(cornerRadiusPx(72, 72, roundedRect(72, 72, 36f)))
        assertTrue(abs(measured - 36f) < 1f, "measured $measured")
    }

    @Test
    fun aCornerThatChangesByMoreThanTheMeasurerBiasPlusADpIsAJump() {
        assertTrue("jumped" in cornerProblem("tile open", 42f, 48f, density = 2.625f).orEmpty())
        assertNull(cornerProblem("tile open", 42f, 44f, density = 2.625f))
        assertNull(cornerProblem("tile open", null, 44f, density = 2.625f))
    }

    private fun ComposeUiTest.measuredRadii(radiusDp: Float, offsetDp: Float, clipsWith: (Float) -> Modifier): Pair<Float, Float> {
        mainClock.autoAdvance = false
        setContent {
            Box(Modifier.fillMaxSize().background(Color.White)) {
                Box(
                    Modifier.offset(offsetDp.dp, offsetDp.dp).size(CALIBRATION_WIDTH_DP.dp, CALIBRATION_HEIGHT_DP.dp)
                        .then(clipsWith(radiusDp)).background(Color.Red),
                )
            }
        }
        mainClock.advanceTimeByFrame()
        val pixels = onRoot().captureToImage().toPixelMap()
        fun red(x: Int, y: Int) = pixels[x, y].let { it.red > 0.94f && it.green < 0.06f && it.blue < 0.06f }
        fun eroded(x: Int, y: Int) = red(x, y) && red((x - 1).coerceAtLeast(0), y) && red((x + 1).coerceAtMost(pixels.width - 1), y) &&
            red(x, (y - 1).coerceAtLeast(0)) && red(x, (y + 1).coerceAtMost(pixels.height - 1))
        val plain = checkNotNull(cornerRadiusPx(pixels.width, pixels.height, ::red))
        val thin = checkNotNull(cornerRadiusPx(pixels.width, pixels.height, ::eroded))
        return plain to thin
    }

    private val layerClip = { radius: Float ->
        Modifier.graphicsLayer {
            shape = RoundedCornerShape(radius.dp)
            clip = true
        }
    }

    private val pathClip = { radius: Float ->
        Modifier.drawWithContent {
            val path = Path().apply { addRoundRect(RoundRect(Rect(Offset.Zero, size), CornerRadius(radius.dp.toPx()))) }
            clipPath(path) { this@drawWithContent.drawContent() }
        }
    }

    @Test
    fun theCornerJumpLimitCoversTheMeasurerBiasOfBothClipPathsByOneDp() {
        val density = 2.625f
        val biases = mutableListOf<String>()
        var worst = 0f
        for ((name, clipsWith) in listOf("graphicsLayer" to layerClip, "clipPath" to pathClip)) {
            for (radius in listOf(0f, 8f, 16f, 28f, 40f)) {
                for (offset in listOf(20f, 20.3f, 20.5f, 20.8f)) {
                    var measured = 0f to 0f
                    val phone = androidx.compose.ui.geometry.Size(360f * density, 640f * density)
                    runSkikoComposeUiTest(phone, Density(density)) { measured = measuredRadii(radius, offset, clipsWith) }
                    val (plain, thin) = measured
                    val plainBias = (plain / density - radius)
                    val thinBias = (thin / density - radius)
                    worst = maxOf(worst, abs(plainBias), abs(thinBias))
                    biases += "$name r=$radius offset=$offset plain=${"%.2f".format(plainBias)} eroded=${"%.2f".format(thinBias)} dp"
                }
            }
        }
        println("measurer bias, dp\n" + biases.joinToString("\n") + "\nworst ${"%.2f".format(worst)} dp, limit $CORNER_JUMP_DP dp")
        assertTrue(worst + 1f <= CORNER_JUMP_DP, "worst bias $worst dp, limit $CORNER_JUMP_DP dp\n" + biases.joinToString("\n"))
        assertTrue(CORNER_JUMP_DP <= worst + 1.05f, "the limit $CORNER_JUMP_DP dp is looser than the worst bias $worst dp plus 1 dp")
    }

    private val photo = List(9) { Color(0.8f, 0.2f, 0.1f) }
    private val pillColour = Color(0.1f, 0.1f, 0.4f)
    private val thumbRegion = Rect(100f, 100f, 156f, 156f)

    @Test
    fun aThumbThatShowsTheFlyingPictureWhileTheFlightIsElsewhereIsDrawnTwice() {
        val thumb = listOf(photo, photo, photo)
        val flight = listOf<Rect?>(Rect(0f, 0f, 300f, 300f), Rect(0f, 0f, 200f, 200f), Rect(0f, 0f, 90f, 90f))
        assertTrue("drawn twice at frame 2" in drawnOnceProblem("street", thumb, photo, flight, thumbRegion).orEmpty())
    }

    @Test
    fun aThumbUnderTheFlightOrWithAnotherPictureIsNotDrawnTwice() {
        val other = List(9) { Color(0.1f, 0.7f, 0.2f) }
        val flight = listOf<Rect?>(Rect(0f, 0f, 300f, 300f), Rect(90f, 90f, 170f, 170f))
        assertNull(drawnOnceProblem("street", listOf(photo, photo), photo, flight, thumbRegion))
        assertNull(drawnOnceProblem("city", listOf(other, other), photo, flight, thumbRegion))
    }

    @Test
    fun aThumbRegionThatShowsOnlyThePillColourLostItsPicture() {
        val bare = List(9) { pillColour }
        assertTrue("lost its picture at frame 1" in lostInkProblem("cat", listOf(photo, bare, photo), pillColour).orEmpty())
        assertNull(lostInkProblem("cat", listOf(photo, photo), pillColour))
    }

    private val landing = Rect(100f, 100f, 156f, 156f)

    private fun glide(from: Rect, to: Rect, frames: Int) = List<Rect?>(frames + 1) { i ->
        val t = i / frames.toFloat()
        Rect(
            from.left + (to.left - from.left) * t,
            from.top + (to.top - from.top) * t,
            from.right + (to.right - from.right) * t,
            from.bottom + (to.bottom - from.bottom) * t,
        )
    }

    @Test
    fun aFlightThatShrinksFromTheScreenToTheThumbLands() {
        val bounds = glide(Rect(0f, 0f, 360f, 640f), landing, 20)
        assertNull(flightLandsProblem("close", bounds, landing, 1f, screenWidth = 360f, landedCornerPx = 28f))
    }

    @Test
    fun aFlightThatSnapsToAThumbSizedCircleBelowThePillJumps() {
        val bounds = glide(Rect(0f, 0f, 360f, 640f), Rect(0f, 0f, 360f, 640f), 3) + glide(Rect(100f, 270f, 156f, 326f), landing, 5)
        assertTrue("jumped" in flightLandsProblem("close", bounds, landing, 1f).orEmpty())
    }

    @Test
    fun aFlightThatStartsSmallDoesNotLeaveTheFullScreenPhoto() {
        val bounds = glide(Rect(100f, 270f, 156f, 326f), landing, 5)
        assertTrue("full-screen" in flightLandsProblem("close", bounds, landing, 1f, screenWidth = 360f).orEmpty())
    }

    @Test
    fun aFlightThatEndsOffTheThumbOrWithSquareCornersDoesNotLand() {
        val off = glide(Rect(0f, 0f, 360f, 640f), Rect(114f, 100f, 170f, 156f), 20)
        assertTrue("off the picture" in flightLandsProblem("close", off, landing, 1f).orEmpty())
        val square = glide(Rect(0f, 0f, 360f, 640f), landing, 20)
        assertTrue("not a circle" in flightLandsProblem("close", square, landing, 1f, landedCornerPx = 0f).orEmpty())
    }

    private val cardColors = listOf(Color(0xFFFFF8E1), Color(0xFFE3F2FD), Color(0xFFC8E6C9))

    private fun cardMap(): PixelMap = paint { x, y -> cardColors[(x / 40 + y / 40) % cardColors.size] }

    private fun paint(color: (Int, Int) -> Color): PixelMap {
        val side = 160
        return PixelMap(IntArray(side * side) { color(it % side, it / side).toArgb() }, side, side, 0, side)
    }

    private fun dimmed(card: PixelMap, share: Float, ghost: Rect? = null, ghostColor: Color = Color(0xFFE53935), ghostAlpha: Float = 1f) = paint { x, y ->
        val base = lerp(card[x, y], Color.Black, share)
        if (ghost != null && x >= ghost.left && x < ghost.right && y >= ghost.top && y < ghost.bottom) lerp(base, ghostColor, ghostAlpha) else base
    }

    private val flyingPage = Rect(40f, 40f, 100f, 100f)

    @Test
    fun theCardUnderAnyShareOfBackdropIsNoGhost() {
        val card = cardMap()
        for (share in listOf(0f, 0.2f, 0.55f, 1f)) {
            assertNull(ghostProblem("dim", card, dimmed(card, share), listOf(flyingPage)), "share $share")
        }
    }

    @Test
    fun whatTheFlyingPageAndTheNamedPlacesDrawIsNoGhost() {
        val card = cardMap()
        val frame = dimmed(card, 0.3f, ghost = Rect(44f, 44f, 96f, 96f))
        assertNull(ghostProblem("page", card, frame, listOf(flyingPage)))
    }

    @Test
    fun aPageDrawnBesideTheFlyingOneIsRedAtAnyAlphaAboveTheTolerance() {
        val card = cardMap()
        val beside = Rect(110f, 40f, 160f, 100f)
        for (alpha in listOf(1f, 0.5f, 0.15f)) {
            val problem = ghostProblem("beside", card, dimmed(card, 0.3f, ghost = beside, ghostAlpha = alpha), listOf(flyingPage))
            assertTrue("differ from the card" in problem.orEmpty(), "alpha $alpha: $problem")
        }
    }

    @Test
    fun aGhostOverTheSameColourAsItsCardIsNotMistakenForADim() {
        val card = cardMap()
        val over = Rect(0f, 0f, 160f, 160f)
        val tinted = dimmed(card, 0.3f, ghost = over, ghostColor = Color(0xFF1E88E5), ghostAlpha = 0.4f)
        assertTrue(ghostProblem("everywhere", card, tinted, listOf(flyingPage)) != null)
    }

    private val pageWindow = Rect(0f, 0f, 400f, 800f)

    private val pictureAtRest = Rect(0f, 200f, 400f, 600f)

    @Test
    fun aPagePictureCarriedByItsOffsetAndCutOnlyByTheWindowIsDrawnWhole() {
        assertNull(pageDrawnProblem("left", pictureAtRest, -150f, Rect(0f, 200f, 250f, 600f), pageWindow))
        assertNull(pageDrawnProblem("right", pictureAtRest, 260f, Rect(260f, 200f, 400f, 600f), pageWindow))
        assertNull(pageDrawnProblem("away", pictureAtRest, 410f, null, pageWindow))
    }

    @Test
    fun aPageLeftBlankForAFrameOfASwipeIsRed() {
        assertTrue("blank" in pageDrawnProblem("left", pictureAtRest, -150f, null, pageWindow).orEmpty())
    }

    @Test
    fun aPagePictureStartingRightOfItsPageEdgeIsRed() {
        val cut = pageDrawnProblem("right", pictureAtRest, 260f, Rect(290f, 200f, 400f, 600f), pageWindow)
        assertTrue("drawn at" in cut.orEmpty(), "$cut")
    }

    @Test
    fun aSliverOfARoundedPageIsShorterByItsCornerAndNoMore() {
        val rounded = Rect(0f, 204f, 6f, 596f)
        assertNull(pageDrawnProblem("sliver", pictureAtRest, -394f, rounded, pageWindow, corner = 16f))
        assertTrue(pageDrawnProblem("sliver", pictureAtRest, -394f, rounded, pageWindow) != null)
        assertTrue(pageDrawnProblem("sliver", pictureAtRest, -394f, Rect(0f, 220f, 6f, 580f), pageWindow, corner = 16f) != null)
        assertTrue(pageDrawnProblem("page", pictureAtRest, -150f, Rect(0f, 204f, 250f, 596f), pageWindow, corner = 16f) != null)
    }

    private companion object {
        const val CALIBRATION_WIDTH_DP = 200
        const val CALIBRATION_HEIGHT_DP = 120
        const val BOX = "box"
        const val MOVER = "mover"
        const val BYSTANDER = "bystander"
    }
}
