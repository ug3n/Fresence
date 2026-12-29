package app.fresence.platform.clip

import app.fresence.client.runtime.Logger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class ClipStillTest {
    private val refusals = mutableListOf<String>()
    private val log = object : Logger by SilentLog {
        override fun warn(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) {
            refusals += event
        }
    }
    private val joining = StillJoining<String>(log)
    private val binds = mutableListOf<Pair<String, Boolean>>()

    private fun open(camera: String, refuses: Boolean = false, broken: Boolean = false) = joining.open(camera) { joined ->
        binds += camera to joined
        require(!broken) { "no camera" }
        require(!(joined && refuses)) { "no supported surface combination" }
    }

    @Test
    fun aCameraThatTakesThreeUseCasesOpensWithThePhoto() {
        open("back")

        assertTrue(joining.joined)
        assertEquals(listOf("back" to true), binds)
    }

    @Test
    fun aRefusingCameraOpensWithoutThePhotoAndIsAskedAndLoggedOnce() {
        repeat(3) { open("front", refuses = true) }

        assertFalse(joining.joined)
        assertEquals(listOf("front" to true, "front" to false, "front" to false, "front" to false), binds)
        assertEquals(listOf("clip_still_refused"), refusals)
    }

    @Test
    fun aRefusalOfOneCameraLeavesThePhotoToTheOther() {
        open("front", refuses = true)
        open("back")

        assertTrue(joining.joined)
    }

    @Test
    fun aCameraThatDoesNotOpenAtAllIsNoRefusalOfThePhoto() {
        assertFailsWith<IllegalArgumentException> { open("back", broken = true) }
        open("back")

        assertTrue(joining.joined)
        assertEquals(emptyList(), refusals)
    }

    @Test
    fun aFlipWaitsForTheShotButNotForeverForAStuckOne() = runTest {
        val turns = ShotTurns()
        val written = CompletableDeferred<Unit>()
        launch { turns.take { written.await() } }
        runCurrent()
        val flip = launch { turns.await(4.seconds) }
        runCurrent()
        assertTrue(flip.isActive)

        written.complete(Unit)
        flip.join()
        assertEquals(0, currentTime)

        val stuck = launch { turns.take { CompletableDeferred<Unit>().await() } }
        runCurrent()
        turns.await(4.seconds)

        assertEquals(4000, currentTime)
        stuck.cancel()
    }
}
