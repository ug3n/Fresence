package app.fresence.ui.editor

import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val FRAME_NANOS = 16_000_000L
private const val SETTLED_FRAMES = 60

private class RefillRig {
    private val ticks = Channel<Long>(Channel.UNLIMITED)
    private val clock = object : MonotonicFrameClock {
        override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R = onFrame(ticks.receive())
    }
    private val scope = CoroutineScope(Job() + Dispatchers.Unconfined + clock)
    private val refill = OfferRefill()
    private val onCard = mutableStateOf<Boolean?>(null)
    private var following: Job? = null
    private var now = 0L
    private var lifted = false

    val shown: Float get() = refill.shown(lifted)

    private fun follow() {
        following?.cancel()
        following = scope.launch { refill.follow(lifted) { onCard.value } }
        Snapshot.sendApplyNotifications()
    }

    fun lift() {
        lifted = true
        carry(false)
        follow()
    }

    fun carry(over: Boolean?) {
        onCard.value = over
        Snapshot.sendApplyNotifications()
    }

    fun refuse() {
        lifted = false
        follow()
    }

    fun drop() {
        refill.drop()
        lifted = false
    }

    fun recompose() = follow()

    fun frames(count: Int): List<Float> = List(count) {
        while (ticks.tryReceive().isSuccess) Unit
        now += FRAME_NANOS
        ticks.trySend(now)
        shown
    }
}

class OfferRefillTest {
    @Test
    fun thePlaceOfALiftedTileIsEmptyUntilItsCopyIsOverTheCard() {
        val rig = RefillRig()
        assertEquals(1f, rig.shown)
        rig.lift()
        assertEquals(0f, rig.shown)
        assertTrue(rig.frames(SETTLED_FRAMES).all { it == 0f }, "a tile grew in under a copy still over the gallery")
        rig.carry(true)
        val grown = rig.frames(SETTLED_FRAMES)
        assertTrue(grown.first() < 0.5f, "the new tile popped in at ${grown.first()}")
        assertEquals(1f, grown.last())
    }

    @Test
    fun aCopyCarriedBackOverTheGalleryEmptiesItsPlaceAgain() {
        val rig = RefillRig()
        rig.lift()
        rig.carry(true)
        rig.frames(SETTLED_FRAMES)
        rig.carry(false)
        assertEquals(0f, rig.frames(SETTLED_FRAMES).last())
        rig.refuse()
        assertEquals(1f, rig.shown, "the place stayed empty after its copy came back")
    }

    @Test
    fun aQuickDropGrowsTheNewTileInAndDoesNotPopIt() {
        val rig = RefillRig()
        rig.lift()
        rig.frames(2)
        rig.carry(true)
        rig.drop()
        assertEquals(0f, rig.shown, "the new tile popped in at the drop")
        rig.recompose()
        assertEquals(1f, rig.frames(SETTLED_FRAMES).last())
    }

    @Test
    fun aSecondLiftWhileTheNewTileGrowsInEndsWithAFullTileWhenRefused() {
        val rig = RefillRig()
        rig.lift()
        rig.carry(true)
        rig.drop()
        rig.recompose()
        rig.frames(3)
        rig.lift()
        assertEquals(0f, rig.frames(SETTLED_FRAMES).last())
        rig.refuse()
        assertEquals(1f, rig.shown)
    }

    @Test
    fun aCopyBetweenTheGridsKeepsTheNewTile() {
        val rig = RefillRig()
        rig.lift()
        rig.carry(true)
        rig.frames(SETTLED_FRAMES)
        rig.carry(null)
        assertTrue(rig.frames(SETTLED_FRAMES).all { it == 1f })
    }
}
