package app.fresence.card.tile

import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composition
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import app.fresence.card.motion.LocalAnimationLimit
import app.fresence.card.motion.withinAnimationLimit
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

private object UnitApplier : AbstractApplier<Unit>(Unit) {
    override fun insertTopDown(index: Int, instance: Unit) = Unit
    override fun insertBottomUp(index: Int, instance: Unit) = Unit
    override fun remove(index: Int, count: Int) = Unit
    override fun move(from: Int, to: Int, count: Int) = Unit
    override fun onClear() = Unit
}

@OptIn(ExperimentalCoroutinesApi::class)
private class Harness(private val scope: TestScope, limit: Duration?, wants: Boolean) {
    val wants = mutableStateOf(wants)
    var allowed = false
        private set
    private val frames = BroadcastFrameClock()
    private val recomposer = Recomposer(scope.coroutineContext + frames)
    private val composition = Composition(UnitApplier, recomposer)
    private var frame = 0L

    init {
        scope.launch(frames, start = CoroutineStart.UNDISPATCHED) { recomposer.runRecomposeAndApplyChanges() }
        composition.setContent {
            CompositionLocalProvider(LocalAnimationLimit provides limit) { allowed = withinAnimationLimit(this.wants.value) }
        }
        scope.runCurrent()
    }

    fun elapse(time: Duration) {
        scope.advanceTimeBy(time)
        scope.runCurrent()
        Snapshot.sendApplyNotifications()
        scope.runCurrent()
        frames.sendFrame(frame++)
        scope.runCurrent()
    }

    fun close() {
        composition.dispose()
        recomposer.cancel()
    }
}

class AnimationLimitTest {
    private val limit = 5.seconds

    @Test
    fun motionStopsAfterLimit() = runTest {
        val h = Harness(this, limit, wants = true)
        assertTrue(h.allowed)
        h.elapse(limit - 1.seconds)
        assertTrue(h.allowed)
        h.elapse(2.seconds)
        assertFalse(h.allowed)
        h.close()
    }

    @Test
    fun motionRestartsWhenItIsWantedAgain() = runTest {
        val h = Harness(this, limit, wants = true)
        h.elapse(limit + 1.seconds)
        h.wants.value = false
        h.elapse(1.seconds)
        h.wants.value = true
        h.elapse(1.seconds)
        assertTrue(h.allowed)
        h.close()
    }

    @Test
    fun noLimitKeepsMotionGoing() = runTest {
        val h = Harness(this, null, wants = true)
        h.elapse(3600.seconds)
        assertTrue(h.allowed)
        h.close()
    }

    @Test
    fun motionIsOffWhenNotWanted() = runTest {
        val h = Harness(this, limit, wants = false)
        assertFalse(h.allowed)
        h.close()
    }
}
