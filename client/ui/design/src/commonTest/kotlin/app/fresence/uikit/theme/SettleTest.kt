package app.fresence.uikit.theme

import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.TargetBasedAnimation
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

internal class ManualClock : MonotonicFrameClock {
    private class Waiter(val onFrame: (Long) -> Any?, val continuation: CancellableContinuation<Any?>)

    private var waiting = mutableListOf<Waiter>()
    private var now = 0L

    @Suppress("UNCHECKED_CAST")
    override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R = suspendCancellableCoroutine { continuation ->
        waiting += Waiter(onFrame, continuation as CancellableContinuation<Any?>)
    }

    fun tick(nanos: Long) {
        now += nanos
        val due = waiting
        waiting = mutableListOf()
        due.forEach { if (it.continuation.isActive) it.continuation.resume(it.onFrame(now)) }
    }

    fun run(ms: Int, stepNanos: Long = 1_000_000L, each: () -> Unit = {}) {
        repeat(ms) {
            tick(stepNanos)
            each()
        }
    }
}

internal fun testScope(clock: ManualClock, scale: Float = 1f) = CoroutineScope(
    Dispatchers.Unconfined + clock + object : MotionDurationScale {
        override val scaleFactor = scale
    },
)

class SettleTest {
    private val clock = ManualClock()
    private val soft = spring<Float>(dampingRatio = 1f, stiffness = 100f)

    private fun value(spec: SpringSpec<Float> = soft, initial: Float = 0f) = Settle(initial, testScope(clock), spec)

    @Test
    fun theFirstFrameAfterASettleMovesAtTheGivenVelocity() {
        val settle = value()
        settle.settle(1000f, velocity = 500f)
        clock.tick(0)
        clock.tick(100_000)
        assertEquals(500f, settle.velocity, 15f)
    }

    @Test
    fun aSettleAfterAFingerMovesInTheFirstFrameAfterItsStartByTheVelocityTimesTheFramePeriod() {
        val settle = value()
        settle.follow(100f)
        clock.tick(16_000_000)
        settle.settle(200f, velocity = 1000f)
        clock.tick(16_000_000)
        assertEquals(116f, settle.value, 3f)
    }

    @Test
    fun aSettleStartedLongAfterAFingerPlaysFromItsOwnFirstFrame() {
        val settle = value()
        settle.follow(100f)
        clock.run(500, stepNanos = 16_000_000)
        settle.settle(200f)
        clock.tick(5_000_000_000)
        assertEquals(100f, settle.value, 0.5f)
        assertTrue(settle.running)
    }

    @Test
    fun aSettleWhoseFirstFrameComposesForLongStartsWithOneFrameOfMotionNotWithAJump() {
        val slow = value()
        slow.settle(1000f, composesFirst = true)
        clock.tick(1_000_000)
        assertEquals(0f, slow.value)
        clock.tick(90_000_000)
        assertEquals(spring(1_000_000_000L / 60), slow.value, 0.5f)
        clock.tick(16_000_000)
        assertEquals(spring(1_000_000_000L / 60 + 16_000_000), slow.value, 1f)
    }

    private val step = Settle.FIRST_STEP_NANOS

    private fun spring(nanos: Long) = TargetBasedAnimation(soft, Float.VectorConverter, 0f, 1000f).getValueFromNanos(nanos)

    @Test
    fun aSettleStartedAheadHoldsItsFirstStepBeforeAnyFrameAndPlaysOnFromTheFrameThatDrewIt() {
        val settle = value()
        settle.settle(1000f, ahead = step, frameNanos = 0L)
        assertEquals(spring(step), settle.value, 0.01f)
        assertTrue(settle.value > 0f)
        val lead = settle.lead
        assertTrue(lead != null && lead.frameNanos == 0L && lead.from == 0f && lead.drawn == settle.value, "no lead for the frame that drew the step")
        clock.tick(16_000_000)
        assertEquals(spring(step + 16_000_000), settle.value, 0.01f)
        clock.tick(16_000_000)
        assertEquals(spring(step + 32_000_000), settle.value, 0.01f)
        clock.run(3000)
        assertEquals(1000f, settle.value)
        assertNull(settle.lead)
    }

    @Test
    fun aSettleStartedAheadWithNoFrameTimeTakesItsFirstFrameAsOneStepLater() {
        val settle = value()
        settle.settle(1000f, ahead = step, frameNanos = null)
        assertNull(settle.lead)
        clock.tick(16_000_000)
        assertEquals(spring(2 * step), settle.value, 0.01f)
        clock.tick(16_000_000)
        assertEquals(spring(2 * step + 16_000_000), settle.value, 0.01f)
    }

    @Test
    fun aSettleStartedAheadAtScaleZeroLandsAtOnce() {
        val settle = Settle(0f, testScope(clock, scale = 0f), soft)
        settle.settle(1000f, ahead = step, frameNanos = 0L)
        assertEquals(0f, settle.value)
        clock.tick(16_000_000)
        assertEquals(1000f, settle.value)
    }

    @Test
    fun aSettleToTheValueItHoldsDoesNotRun() {
        val settle = value(initial = 1f)
        settle.settle(1f)
        assertTrue(!settle.running)
        settle.settle(0f)
        assertTrue(settle.running)
    }

    @Test
    fun aNewTargetMidFlightStartsFromTheCurrentValueAndVelocity() {
        val settle = value()
        settle.settle(100f)
        clock.tick(0)
        clock.run(100)
        val value = settle.value
        val velocity = settle.velocity
        assertTrue(velocity > 1f, "the first settle is moving")
        settle.settle(0f)
        clock.tick(0)
        assertEquals(value, settle.value, 0.01f)
        clock.tick(100_000)
        assertEquals(velocity, settle.velocity, velocity * 0.05f)
    }

    @Test
    fun aFlickOfAThirdOfTheDistanceCommitsAndASlowDragDoesNot() {
        val settle = value()
        settle.follow(120f)
        val half = 180f
        assertTrue(settle.project(1000f) > half, "a flick of 1000 per second after a third")
        assertTrue(settle.project(200f) < half, "a slow drag after a third")
    }

    @Test
    fun aLargeSurfaceNeverPassesItsTargetAfterAFlingAndItsSpeedHasNoStep() {
        val settle = value(Motion.page(), initial = 340f)
        settle.settle(360f, velocity = 4000f)
        clock.tick(0)
        var peak = settle.value
        var lastSpeed = Float.NaN
        var biggestStep = 0f
        clock.run(1500) {
            peak = maxOf(peak, settle.value)
            val speed = abs(settle.velocity)
            if (!lastSpeed.isNaN()) biggestStep = maxOf(biggestStep, abs(speed - lastSpeed))
            lastSpeed = speed
        }
        assertTrue(peak <= 360.01f, "peak $peak")
        assertEquals(360f, settle.value, 0.01f)
        assertTrue(biggestStep < 40f, "speed step $biggestStep")
    }

    @Test
    fun aSettleAwayFromItsTargetKeepsItsVelocity() {
        val settle = value(Motion.page(), initial = 100f)
        settle.settle(200f, velocity = -300f)
        clock.tick(0)
        clock.tick(100_000)
        assertEquals(-300f, settle.velocity, 30f)
    }

    @Test
    fun theOffsetFormLimitsEachAxisOnItsOwn() {
        val settle = Settle(Offset(340f, 0f), testScope(clock), Motion.page<Offset>())
        settle.settle(Offset(360f, 100f), velocity = Offset(4000f, 100f))
        clock.tick(0)
        var peak = settle.value.x
        clock.run(1500) { peak = maxOf(peak, settle.value.x) }
        assertTrue(peak <= 360.01f, "peak $peak")
        assertEquals(Offset(360f, 100f), settle.value)
    }

    @Test
    fun rubberIsZeroAtZeroAndGrowsSlowerThanTheFinger() {
        assertEquals(0f, rubber(0f, 400f))
        val half = rubber(200f, 400f)
        val full = rubber(400f, 400f)
        assertEquals(86.3f, half, 0.1f)
        assertEquals(141.9f, full, 0.1f)
        assertTrue(rubber(100000f, 400f) < 400f, "bounded by the dimension")
        assertTrue(full - half < 200f && rubber(1f, 400f) < 1f)
        assertEquals(-half, rubber(-200f, 400f), 0.001f)
        assertEquals(Offset(half, -full), rubber(Offset(200f, -400f), Size(400f, 400f)))
    }

    @Test
    fun atScaleZeroASettleEndsOnItsTargetInOneFrame() {
        val settle = Settle(0f, testScope(clock, scale = 0f), Motion.page())
        settle.settle(300f, velocity = 2000f)
        clock.tick(0)
        assertEquals(300f, settle.value)
        assertEquals(false, settle.running)
        val offset = Settle(Offset.Zero, testScope(clock, scale = 0f), Motion.page<Offset>())
        offset.settle(Offset(30f, 40f))
        clock.tick(0)
        assertEquals(Offset(30f, 40f), offset.value)
    }

    private fun launched(scale: Float = 1f, block: suspend () -> SettleEnd): () -> SettleEnd? {
        var end: SettleEnd? = null
        testScope(clock, scale).launch { end = block() }
        return { end }
    }

    @Test
    fun aSettleToReturnsRestOnceTheValueIsOnItsTarget() {
        val settle = value(Motion.page())
        val end = launched { settle.settleTo(100f) }
        clock.tick(0)
        assertNull(end())
        clock.run(2000)
        assertEquals(SettleEnd.Rest, end())
        assertEquals(100f, settle.value, 0.01f)
    }

    @Test
    fun aSettleToReturnsReachedWhenTheValueGetsPastTheMarkAndTheMoveGoesOn() {
        val settle = value(Motion.page())
        val end = launched { settle.settleTo(100f) { it >= 60f } }
        clock.tick(0)
        clock.run(2000, each = { if (end() != null && settle.value < 60f) fail("returned at ${settle.value}") })
        assertEquals(SettleEnd.Reached, end())
        assertEquals(100f, settle.value, 0.01f)
    }

    @Test
    fun aNewTargetEndsTheWaitWithRetargeted() {
        val settle = value(Motion.page())
        val end = launched { settle.settleTo(100f) }
        clock.tick(0)
        clock.run(50)
        settle.settle(0f)
        clock.run(20)
        assertEquals(SettleEnd.Retargeted, end())
    }

    @Test
    fun aFingerEndsTheWaitWithTakenAndAStopWithStopped() {
        val settle = value(Motion.page())
        val taken = launched { settle.settleTo(100f) }
        clock.tick(0)
        clock.run(50)
        settle.follow(10f)
        clock.run(20)
        assertEquals(SettleEnd.Taken, taken())
        val stopped = launched { settle.settleTo(100f) }
        clock.tick(0)
        clock.run(50)
        settle.stop()
        clock.run(20)
        assertEquals(SettleEnd.Stopped, stopped())
    }

    @Test
    fun aWaitStartedAfterANewTargetIsNotEndedByTheOldMove() {
        val settle = value(Motion.page())
        settle.settle(100f)
        clock.tick(0)
        clock.run(50)
        settle.settle(0f)
        val end = launched { settle.await() }
        clock.run(2000)
        assertEquals(SettleEnd.Rest, end())
        assertEquals(0f, settle.value, 0.01f)
    }

    @Test
    fun aLeftScopeEndsTheWaitWithGone() {
        val scope = testScope(clock)
        val settle = Settle(0f, scope, Motion.page())
        val end = launched { settle.settleTo(100f) }
        clock.tick(0)
        clock.run(50)
        scope.cancel()
        clock.run(20)
        assertEquals(SettleEnd.Gone, end())
    }

    @Test
    fun aWaitOnASettleThatIsNotRunningReturnsAtOnce() {
        val settle = value(initial = 5f)
        assertEquals(SettleEnd.Rest, launched { settle.await() }())
        assertEquals(SettleEnd.Reached, launched { settle.await { it >= 5f } }())
        assertEquals(SettleEnd.Rest, launched { settle.settleTo(5f) }())
    }

    @Test
    fun atScaleZeroASettleToReturnsOnTheFirstFrameEvenWithAMarkTheValueNeverShows() {
        val settle = Settle(0f, testScope(clock, scale = 0f), Motion.page())
        val end = launched(scale = 0f) { settle.settleTo(300f) { it >= 200f } }
        assertNull(end())
        clock.tick(0)
        assertTrue(end()?.arrived == true, "ended with ${end()}")
        assertEquals(300f, settle.value)
    }

    @Test
    fun aPullPastTheEndReturnsOnRelease() {
        val settle = value(Motion.page())
        settle.follow(rubber(300f, 400f))
        assertTrue(settle.value > 0f)
        settle.settle(0f)
        clock.tick(0)
        clock.run(1500)
        assertEquals(0f, settle.value, 0.01f)
    }

    @Test
    fun armedCallsBackOncePerCrossingEachWay() {
        val calls = mutableListOf<Boolean>()
        val armed = Armed { calls += it }
        listOf(0f, 20f, 59f, 61f, 80f, 61f, 59f, 30f, 59f, 61f, 120f).forEach { armed.track(it, 60f) }
        assertEquals(listOf(true, false, true), calls)
        armed.track(-70f, 60f)
        assertEquals(listOf(true, false, true), calls)
        armed.reset()
        armed.track(-70f, 60f)
        assertEquals(listOf(true, false, true, true), calls)
    }
}
