package app.fresence.media

import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MediaZoomStormTest {
    private class Frames : MonotonicFrameClock {
        private class Waiter(val onFrame: (Long) -> Any?, val continuation: CancellableContinuation<Any?>)

        private var waiting = mutableListOf<Waiter>()
        private var now = 0L

        @Suppress("UNCHECKED_CAST")
        override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R = suspendCancellableCoroutine { continuation ->
            waiting += Waiter(onFrame, continuation as CancellableContinuation<Any?>)
        }

        fun tick(frames: Int) = repeat(frames) {
            now += FRAME_NANOS
            val due = waiting
            waiting = mutableListOf()
            due.forEach { if (it.continuation.isActive) it.continuation.resume(it.onFrame(now)) }
        }
    }

    private val frames = Frames()
    private val zoom = MediaZoom(CoroutineScope(Dispatchers.Unconfined + frames))
    private val frame = Rect(0f, 0f, WIDTH, HEIGHT)

    private fun at(random: Random) = Offset(random.nextFloat() * WIDTH, random.nextFloat() * HEIGHT)

    private fun pinch(random: Random) {
        zoom.grab(frame)
        repeat(random.nextInt(1, 8)) {
            zoom.transform(0.5f + random.nextFloat() * 1.5f, Offset(random.nextFloat() * 400f - 200f, random.nextFloat() * 400f - 200f), at(random), frame)
            frames.tick(random.nextInt(0, 3))
        }
        if (random.nextBoolean()) zoom.release(frame)
    }

    private fun assertWithinTheFrame(what: String) {
        val pose = zoom.pose
        assertTrue(pose.scale in 1f..MediaZoom.MaxScale, "$what rests at scale ${pose.scale}")
        assertTrue(abs(pose.offset.x) <= WIDTH * (pose.scale - 1f) / 2f + SLACK, "$what rests past the horizontal edge: $pose")
        assertTrue(abs(pose.offset.y) <= HEIGHT * (pose.scale - 1f) / 2f + SLACK, "$what rests past the vertical edge: $pose")
    }

    @Test
    fun seededPinchesPansAndDoubleTapsAlwaysRestWithinOneToFourTimesCoveringTheirFrame() {
        val random = Random(SEED)
        repeat(OPS) { op ->
            val what = "op $op of seed $SEED"
            when (random.nextInt(4)) {
                0 -> pinch(random)
                1 -> zoom.doubleTap(at(random), frame)
                2 -> zoom.grab(frame)
                else -> zoom.reset()
            }
            frames.tick(random.nextInt(0, 20))
            if (random.nextInt(5) == 0) {
                zoom.grab(frame)
                zoom.release(frame)
                frames.tick(REST_FRAMES)
                assertTrue(!zoom.running, "$what never rests")
                assertWithinTheFrame(what)
            }
        }
        zoom.grab(frame)
        zoom.release(frame)
        frames.tick(REST_FRAMES)
        assertWithinTheFrame("the end of seed $SEED")
    }

    @Test
    fun anOverzoomAndAPanPastTheEdgeSettleBackToFourTimesWithinTheEdges() {
        zoom.grab(frame)
        zoom.transform(7f, Offset.Zero, frame.center, frame)
        assertTrue(zoom.pose.scale > MediaZoom.MaxScale && zoom.pose.scale < 7f, "an overzoom rubber bands: ${zoom.pose.scale}")
        zoom.release(frame)
        frames.tick(REST_FRAMES)
        assertEquals(MediaZoom.MaxScale, zoom.pose.scale, 0.001f)
        zoom.grab(frame)
        zoom.transform(1f, Offset(1500f, 1500f), frame.center, frame)
        assertTrue(zoom.pose.offset.x > WIDTH * (MediaZoom.MaxScale - 1f) / 2f, "a pan past the edge rubber bands: ${zoom.pose.offset}")
        zoom.release(frame)
        frames.tick(REST_FRAMES)
        assertWithinTheFrame("the pan")
    }

    private companion object {
        const val SEED = 20261201
        const val OPS = 300
        const val WIDTH = 400f
        const val HEIGHT = 800f
        const val SLACK = 0.5f
        const val FRAME_NANOS = 16_000_000L
        const val REST_FRAMES = 240
    }
}
