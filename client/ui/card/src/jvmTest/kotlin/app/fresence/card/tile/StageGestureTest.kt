package app.fresence.card.tile

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.Velocity
import app.fresence.card.media.PINCH_OPENS
import app.fresence.card.sky.at
import app.fresence.media.ViewerEvent
import app.fresence.media.ViewerPhase
import app.fresence.media.on
import app.fresence.uikit.theme.Armed
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StageGestureTest {
    private fun after(travel: Offset, zoomed: Boolean = false, paged: Boolean = true, dismissible: Boolean = true): StageGesture =
        stageGestureAfter(travel, SLOP, zoomed, paged, dismissible)

    @Test
    fun aTravelWithinTheSlopIsStillATap() {
        assertEquals(StageGesture.TAP, after(Offset(SLOP, 0f)))
        assertEquals(StageGesture.TAP, after(Offset(0f, SLOP - 1f)))
    }

    @Test
    fun aSidewaysTravelPagesASeriesAndPassesOnASingleItem() {
        assertEquals(StageGesture.SWIPE, after(Offset(-SLOP - 1f, 3f)))
        assertEquals(StageGesture.PASS, after(Offset(-SLOP - 1f, 3f), paged = false))
    }

    @Test
    fun aTravelUpOrDownDismissesOnlyTheFullScreenViewer() {
        for (travel in listOf(Offset(3f, SLOP + 1f), Offset(3f, -SLOP - 1f))) {
            assertEquals(StageGesture.DISMISS, after(travel), "$travel")
            assertEquals(StageGesture.PASS, after(travel, dismissible = false), "$travel")
        }
    }

    @Test
    fun aZoomedPhotoPansWhicheverWayTheTravelGoes() {
        listOf(Offset(SLOP + 1f, 0f), Offset(0f, SLOP + 1f), Offset(0f, -SLOP - 1f)).forEach {
            assertEquals(StageGesture.PAN, after(it, zoomed = true), "$it")
        }
    }

    @Test
    fun theFirstFrameAfterTheSlopFollowsOnlyWhatWentPastIt() {
        val random = Random(SEED)
        repeat(TRAVELS) {
            val angle = random.nextDouble(-PI, PI)
            val past = random.nextFloat() * 3f + 0.1f
            val travel = Offset(cos(angle).toFloat(), sin(angle).toFloat()) * (SLOP + past)
            val lead = travel.slopShare(SLOP)
            val moved = travel - lead
            assertEquals(past, moved.getDistance(), 0.01f, "travel $travel crossing the slop jumps by the whole accumulated travel")
        }
    }

    @Test
    fun aSwipeStartedJustPastTheSlopMovesThePagerByAtMostThePixelsPastIt() {
        val travel = Offset(-(SLOP + 1f), 0f)
        assertEquals(-1f, travel.x - travel.slopShare(SLOP).x, 0.001f)
    }

    @Test
    fun aDragPastTheCommitDistanceCarriesOnWhenItEndsSlow() {
        assertEquals(FLING, committedFling(velocity = 10f, travel = COMMITS + 1f, commits = COMMITS, fling = FLING))
        assertEquals(-FLING, committedFling(velocity = -10f, travel = -COMMITS - 1f, commits = COMMITS, fling = FLING))
    }

    @Test
    fun aDragShortOfTheCommitDistanceOrAlreadyFastKeepsItsVelocity() {
        assertEquals(10f, committedFling(velocity = 10f, travel = COMMITS - 1f, commits = COMMITS, fling = FLING))
        assertEquals(FLING * 2, committedFling(velocity = FLING * 2, travel = COMMITS + 1f, commits = COMMITS, fling = FLING))
        assertEquals(-FLING * 2, committedFling(velocity = -FLING * 2, travel = -COMMITS - 1f, commits = COMMITS, fling = FLING))
    }

    @Test
    fun aSecondFingerOnADragPastTheDismissDistanceDisarmsItSoTheNextShortDragMakesNoTick() {
        val ticks = mutableListOf<Boolean>()
        val armed = Armed { ticks += it }
        (1..PULL_STEPS).forEach { armed.track(PAST_REACH * it / PULL_STEPS, REACH) }
        assertEquals(listOf(true), ticks, "the long pull armed once")
        armed.reset()
        (1..PULL_STEPS).forEach { armed.track(SHORT_PULL * it / PULL_STEPS, REACH) }
        assertEquals(listOf(true), ticks, "the short pull ticks nothing")
    }

    @Test
    fun aTouchThatNeverLeavesTheSlopTapsOnce() {
        val trace = Trace()
        trace.move(3f, 2f, 10)
        trace.up(60)
        assertEquals(1, trace.effects.count { it is StageEffect.Tap })
        assertEquals(ViewerPhase.Open(0), trace.phase)
    }

    @Test
    fun aTapOutsideTheRimClosesInsteadOfToggling() {
        val trace = Trace(outsideRim = true)
        trace.up(40)
        assertEquals(ViewerPhase.Closing(0, dragged = false), trace.phase)
        assertTrue(trace.effects.none { it is StageEffect.Tap })
    }

    @Test
    fun twoTapsOnAPhotoWithinTheWindowZoomAndAThirdTapsAgain() {
        var memory = TapMemory()
        val outcomes = mutableListOf<String>()
        listOf(0L, 150L, 2000L).forEach { at ->
            val trace = Trace(memory = memory, photo = true, at = at)
            trace.up(at + 40)
            memory = trace.touch.memory
            outcomes += trace.effects.filter { it is StageEffect.Tap || it is StageEffect.DoubleTap }.map { it::class.simpleName!! }
        }
        assertEquals(listOf("Tap", "DoubleTap", "Tap"), outcomes)
    }

    @Test
    fun aPressHeldPastTheTimeoutPausesAndResumesAndIsNoTap() {
        val trace = Trace()
        trace.feed(StageInput.Held)
        trace.up(900)
        assertEquals(listOf(true, false), trace.effects.filterIsInstance<StageEffect.Pause>().map { it.paused })
        assertTrue(trace.effects.none { it is StageEffect.Tap })
    }

    @Test
    fun aHoldThatFiresAfterAMoveCrossedTheSlopIsIgnored() {
        val trace = Trace()
        trace.move(0f, SLOP + 5f, 20)
        trace.feed(StageInput.Held)
        trace.up(900)
        assertTrue(trace.effects.none { it is StageEffect.Pause })
    }

    @Test
    fun aSidewaysDragOnASeriesGrabsOncePagesAndReleasesCarriedOn() {
        val trace = Trace()
        trace.move(-(SLOP + 1f), 0f, 10)
        trace.move(-(SLOP + 60f), 0f, 20)
        trace.move(-COMMITS - SLOP - 5f, 0f, 30)
        trace.up(40, velocity = Velocity(-10f, 0f))
        assertEquals(1, trace.effects.count { it is StageEffect.Grab })
        val drags = trace.effects.filterIsInstance<StageEffect.SwipeBy>().map { it.dx }
        assertEquals(-1f, drags.first(), 0.001f, "the first frame follows only what went past the slop")
        assertEquals(-FLING, trace.effects.filterIsInstance<StageEffect.Release>().single().velocity, "a slow release past the commit distance carries on")
        assertEquals(ViewerPhase.Open(0), trace.phase)
        assertTrue(trace.effects.none { it is StageEffect.Follow || it is StageEffect.DragAway })
    }

    @Test
    fun aDownwardDragFollowsTheFingerAndLeavesThePagerToItsOwnSettle() {
        val trace = Trace()
        trace.move(0f, SLOP + 1f, 10)
        trace.move(0f, SLOP + 80f, 20)
        assertTrue(trace.effects.any { it is StageEffect.Follow })
        assertTrue(trace.effects.none { it is StageEffect.Grab || it is StageEffect.SwipeBy })
    }

    @Test
    fun aSidewaysDragOnASingleItemPassesAndEndsTheTouch() {
        val trace = Trace()
        trace.move(-(SLOP + 1f), 2f, 10, paged = false)
        assertTrue(trace.touch.over)
        assertEquals(StageGesture.PASS, trace.touch.gesture)
    }

    @Test
    fun aDownwardPullPastTheReachClosesDraggedAndAShortOneSettlesBack() {
        val far = Trace()
        far.pull(PAST_REACH)
        far.up(500, velocity = Velocity(0f, FLY_SPEED + 1f))
        assertEquals(ViewerPhase.Closing(0, dragged = true), far.phase)
        assertEquals(listOf(true), far.ticks, "armed once at the reach")
        val short = Trace()
        short.pull(SHORT_PULL)
        short.up(500, velocity = Velocity(0f, 50f))
        assertEquals(ViewerPhase.Open(0), short.phase)
        assertTrue(short.ticks.isEmpty())
        assertEquals(1, short.effects.count { it is StageEffect.SettleDismiss })
    }

    @Test
    fun aSystemCancelMidSwipeLetsTheTrackedDragGoAndLeavesThePageOpen() {
        val trace = Trace()
        trace.move(-(SLOP + 1f), 0f, 10)
        trace.move(-(SLOP + 80f), 0f, 20)
        trace.cancel()
        trace.up(30)
        assertEquals(1, trace.effects.count { it is StageEffect.Grab })
        assertEquals(1, trace.effects.count { it is StageEffect.Release })
        assertTrue(trace.effects.none { it is StageEffect.Tap || it is StageEffect.Close })
        assertEquals(ViewerPhase.Open(0), trace.phase)
    }

    @Test
    fun aSystemCancelMidDismissSettlesBackAndDoesNotCloseOnASlowPull() {
        val trace = Trace()
        trace.pull(SHORT_PULL)
        trace.cancel()
        trace.up(200, velocity = Velocity(0f, 10f))
        assertEquals(1, trace.effects.count { it is StageEffect.SettleDismiss })
        assertTrue(trace.effects.none { it is StageEffect.DragAway })
        assertEquals(ViewerPhase.Open(0), trace.phase)
        assertTrue(trace.ticks.isEmpty())
    }

    @Test
    fun aCancelledTouchCommitsNothingWhereverItStood() {
        val farPull = Trace()
        farPull.pull(PAST_REACH)
        farPull.cancel()
        assertTrue(farPull.effects.none { it is StageEffect.DragAway })
        assertEquals(ViewerPhase.Open(0), farPull.phase)
        val farSwipe = Trace()
        farSwipe.move(-(SLOP + 1f), 0f, 10)
        farSwipe.move(-(SLOP + COMMITS * 2), 0f, 20)
        farSwipe.cancel()
        assertEquals(listOf(true), farSwipe.effects.filterIsInstance<StageEffect.Release>().map { it.turnsBack })
        val press = Trace(outsideRim = true)
        press.move(0f, 0f, 10)
        press.cancel()
        assertTrue(press.effects.none { it is StageEffect.Tap || it is StageEffect.Close })
        val pinchIn = Trace(hasZoom = true)
        pinchIn.move(0f, 0f, 10, fingers = 2, span = 100f)
        pinchIn.cancel()
        assertTrue(pinchIn.effects.none { it is StageEffect.CloseFullscreen })
    }

    @Test
    fun aSecondFingerOnAPullPastTheReachDisarmsItSoTheNextShortPullMakesNoTick() {
        val trace = Trace()
        trace.pull(PAST_REACH)
        trace.move(0f, PAST_REACH, 400, fingers = 2, span = 80f)
        trace.up(450)
        val next = Trace(armed = trace.armed, ticks = trace.ticks)
        next.pull(SHORT_PULL)
        next.up(900, velocity = Velocity(0f, 10f))
        assertEquals(listOf(true), trace.ticks, "the long pull armed once and the short one ticks nothing")
        assertEquals(ViewerPhase.Open(0), next.phase)
    }

    @Test
    fun aPinchOutOpensTheStageFullScreenAndAPinchInOnAnUnzoomedPhotoClosesIt() {
        val opens = Trace(fullscreen = false)
        opens.move(0f, 0f, 10, fingers = 2, span = 100f)
        opens.move(0f, 0f, 20, fingers = 2, span = 100f * (PINCH_OPENS + 0.1f))
        assertEquals(1, opens.effects.count { it is StageEffect.OpenFullscreen })
        val closes = Trace(hasZoom = true)
        closes.scale = 0.5f
        closes.move(0f, 0f, 10, fingers = 2, span = 100f)
        closes.move(0f, 0f, 20, fingers = 2, span = 50f)
        closes.up(30)
        assertEquals(ViewerPhase.Closing(0, dragged = false), closes.phase)
    }

    @Test
    fun aPinchOfAZoomedPhotoOrOneThatOnceZoomedInDoesNotCloseOnAShrinkingRelease() {
        val zoomedFirst = Trace(hasZoom = true, pinchCloses = false)
        zoomedFirst.scale = 0.5f
        zoomedFirst.move(0f, 0f, 10, fingers = 2, span = 100f)
        zoomedFirst.up(30)
        assertEquals(ViewerPhase.Open(0), zoomedFirst.phase)
        val zoomedIn = Trace(hasZoom = true)
        zoomedIn.scale = PINCH_OPENS + 0.5f
        zoomedIn.move(0f, 0f, 10, fingers = 2, span = 100f)
        zoomedIn.scale = 0.5f
        zoomedIn.move(0f, 0f, 20, fingers = 2, span = 40f)
        zoomedIn.up(30)
        assertEquals(ViewerPhase.Open(0), zoomedIn.phase)
    }

    @Test
    fun aZoomedPhotoPansAndNeverPagesOrDismisses() {
        val trace = Trace(hasZoom = true)
        trace.move(0f, SLOP + 20f, 10, zoomed = true)
        trace.move(0f, SLOP + 90f, 20, zoomed = true)
        trace.up(30)
        assertTrue(trace.effects.none { it is StageEffect.Grab || it is StageEffect.SwipeBy || it is StageEffect.Follow || it is StageEffect.DragAway })
        assertEquals(ViewerPhase.Open(0), trace.phase)
    }

    @Test
    fun seededTracesOfFingersEndWithOneOutcomeAndNeverLeaveThePhaseHalfDismissed() {
        val random = Random(SEED)
        repeat(TRACES) { number ->
            val trace = Trace(fullscreen = random.nextInt(5) > 0, hasZoom = random.nextBoolean(), hasDismiss = random.nextInt(4) > 0)
            val what = "trace $number of seed $SEED"
            var at = 0L
            var finger = Offset.Zero
            while (!trace.touch.over) {
                at += random.nextLong(5, 120)
                when (random.nextInt(10)) {
                    0 -> trace.feed(StageInput.Held)
                    1 -> trace.move(finger.x, finger.y, at, fingers = 2, span = random.nextFloat() * 300f)
                    2 -> trace.lift(at, fingers = random.nextInt(0, 2))
                    3 -> trace.cancel()
                    else -> {
                        finger += Offset(random.nextFloat() * 60f - 30f, random.nextFloat() * 60f - 30f)
                        trace.move(finger.x, finger.y, at, zoomed = random.nextInt(6) == 0, paged = random.nextInt(4) > 0)
                    }
                }
            }
            trace.up(at + 10)
            val grabs = trace.effects.count { it is StageEffect.Grab }
            val releases = trace.effects.count { it is StageEffect.Release }
            val pauses = trace.effects.filterIsInstance<StageEffect.Pause>().map { it.paused }
            val outcomes = trace.effects.count {
                it is StageEffect.DragAway || it is StageEffect.SettleDismiss || it is StageEffect.Tap || it is StageEffect.DoubleTap || it is StageEffect.Close
            }
            assertTrue(grabs <= 1, "$what grabs the pager $grabs times")
            assertTrue(releases >= grabs, "$what grabs the pager and never lets go")
            assertTrue(grabs == 0 || trace.effects.none { it is StageEffect.Follow }, "$what pages and dismisses in one touch")
            assertTrue(outcomes <= 1, "$what has $outcomes outcomes")
            assertTrue(pauses.isEmpty() || pauses == listOf(true, false), "$what pauses $pauses")
            assertTrue(trace.phase is ViewerPhase.Open || trace.phase is ViewerPhase.Closing, "$what leaves the phase ${trace.phase}")
            assertTrue(trace.ticks.zipWithNext().all { (a, b) -> a != b }, "$what ticks ${trace.ticks} out of turn")
        }
    }

    private class Trace(
        fullscreen: Boolean = true,
        hasZoom: Boolean = false,
        hasDismiss: Boolean = true,
        memory: TapMemory = TapMemory(),
        val outsideRim: Boolean = false,
        val photo: Boolean = false,
        pinchCloses: Boolean = hasZoom,
        at: Long = 0L,
        val ticks: MutableList<Boolean> = mutableListOf(),
        val armed: Armed = Armed { ticks += it },
    ) {
        val effects = mutableListOf<StageEffect>()
        private var cancelled = false
        var phase: ViewerPhase = ViewerPhase.Open(0)
        var scale = 1f
        var touch = StageTouch(
            StageConfig(SLOP, REACH, COMMITS, FLING, DOUBLE_MIN, DOUBLE_MAX, fullscreen, hasZoom, hasDismiss),
            Offset.Zero,
            at,
            memory,
            holding = fullscreen,
            pinchCloses = pinchCloses,
        )

        fun feed(input: StageInput) {
            val reduced = touch.on(input)
            touch = reduced.touch
            reduced.effects.forEach { effect ->
                effects += effect
                when (effect) {
                    is StageEffect.Follow -> armed.track(effect.pulled.getDistance(), REACH)
                    StageEffect.ResetArmed -> armed.reset()
                    is StageEffect.Transform -> if (effect.withZoom) feed(StageInput.Scaled(scale))
                    is StageEffect.SwipeBy -> phase = phase.on(ViewerEvent.PageMoving(1))
                    is StageEffect.Release -> phase = phase.on(ViewerEvent.PageSettled(0))
                    is StageEffect.DragAway -> phase = phase.on(ViewerEvent.CloseAsked(dragged = true))
                    StageEffect.Close, StageEffect.CloseFullscreen -> phase = phase.on(ViewerEvent.CloseAsked(dragged = false))
                    else -> Unit
                }
            }
        }

        fun move(x: Float, y: Float, at: Long, fingers: Int = 1, span: Float = 0f, zoomed: Boolean = false, paged: Boolean = true) {
            if (touch.over) return
            feed(StageInput.Move(StageFacts(fingers, span, StageFinger(Offset(x, y), true, at), zoomed, paged)))
        }

        fun lift(at: Long, fingers: Int = 0) {
            if (touch.over) return
            feed(StageInput.Move(StageFacts(fingers, 0f, StageFinger(touch.started + touch.travel, false, at), zoomed = false, paged = true)))
        }

        fun cancel() {
            if (touch.over) return
            cancelled = true
            feed(StageInput.Cancel)
        }

        fun pull(distance: Float) {
            (1..PULL_STEPS).forEach { move(0f, SLOP + 1f + distance * it / PULL_STEPS, it * 10L) }
        }

        fun up(at: Long, velocity: Velocity = Velocity.Zero) {
            if (cancelled) return
            lift(at)
            feed(
                StageInput.End(
                    StageEnd(
                        outsideRim = { outsideRim },
                        photo = { photo },
                        scale = { scale },
                        pastReach = { speed -> speed.y > FLY_SPEED },
                        velocity = { velocity },
                    ),
                ),
            )
        }
    }

    private companion object {
        const val SLOP = 8f
        const val SEED = 20261216
        const val TRAVELS = 500
        const val COMMITS = 194f
        const val FLING = 400f
        const val REACH = 96f
        const val PAST_REACH = 160f
        const val SHORT_PULL = 40f
        const val PULL_STEPS = 12
        const val FLY_SPEED = 500f
        const val DOUBLE_MIN = 40L
        const val DOUBLE_MAX = 300L
        const val TRACES = 400
    }
}
