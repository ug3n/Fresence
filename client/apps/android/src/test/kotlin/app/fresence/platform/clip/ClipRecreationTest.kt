package app.fresence.platform.clip

import app.fresence.platform.photo.Waiting
import app.fresence.ui.platform.ClipHeld
import app.fresence.ui.platform.ClipSlot
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame

private class Session : ClipHeld {
    var recorded = false
    var stopped = 0

    override val holdsTake get() = recorded

    override suspend fun stop() {
        stopped++
    }
}

class ClipRecreationTest {
    private val slot = ClipSlot(::Session)

    @Test
    fun aRecreatedScreenGetsTheSessionThatHoldsTheTake() {
        val recording = slot.forScreen()
        recording.recorded = true

        assertSame(recording, slot.forScreen())
    }

    @Test
    fun aReleasedTakeIsStoppedAndNotCarriedIntoTheNext() = runBlocking {
        val recording = slot.forScreen()
        recording.recorded = true

        slot.release(this)

        assertEquals(1, recording.stopped)
        assertNotSame(recording, slot.forScreen())
    }

    @Test
    fun aPermissionAnsweredAfterRecreationReachesTheRequest() = runBlocking {
        val answers = Waiting<Boolean>()
        val request = async(start = CoroutineStart.UNDISPATCHED) { answers.await {} }

        answers.answer(true)

        assertEquals(true, request.await())
    }
}
