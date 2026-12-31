package app.fresence.platform.clip

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ClipBindingTest {
    private val broken = mutableSetOf<String>()
    private var covers = 0
    private var recorders = 0
    private val opened = mutableListOf<String>()
    private val binding = ClipBinding<String, String>(release = {}, renewRecorder = { recorders++ })

    private fun bind(facing: String, recording: Boolean = false): String = binding.bind(facing, cover = { covers++ }, recording) {
        check(it !in broken) { "cannot open $it" }
        opened += it
        it
    }

    @Test
    fun aFailedFlipGoesBackToThePreviousCamera() {
        bind("front")
        broken += "back"

        assertFailsWith<IllegalStateException> { bind("back") }

        assertEquals(listOf("front", "front"), opened)
        assertEquals("front", binding.camera)
    }

    @Test
    fun aFailedBindLeavesNoBlurAndNoStaleCamera() {
        bind("front")
        broken += listOf("front", "back")

        assertFailsWith<IllegalStateException> { bind("back") }

        assertNull(binding.camera)
        assertFalse(binding.switching)
    }

    @Test
    fun theUseAfterAFailedBindOpensAfresh() {
        bind("front")
        broken += listOf("front", "back")
        assertFailsWith<IllegalStateException> { bind("back") }
        broken.clear()
        covers = 0

        bind("back")

        assertEquals("back", binding.camera)
        assertEquals(0, covers)
    }

    @Test
    fun recordMoreAfterACameraClosedWhileOpeningGetsItsOwnRecorder() {
        bind("front")
        binding.unbind()
        bind("front")
        binding.unbind()

        bind("front")

        assertEquals(3, recorders)
    }

    @Test
    fun aFlipDuringARecordingKeepsItsRecorderAlsoWhenItFails() {
        bind("front")

        bind("back", recording = true)
        broken += "front"
        assertFailsWith<IllegalStateException> { bind("front", recording = true) }

        assertEquals(1, recorders)
    }

    @Test
    fun aShotTappedRightAfterABindWaitsForTheFirstFrame() = runTest(UnconfinedTestDispatcher()) {
        bind("front")
        binding.streaming()
        binding.unbind()
        bind("front")
        var taken = false
        launch {
            binding.firstFrame()
            taken = true
        }
        assertFalse(taken)

        binding.streaming()

        assertTrue(taken)
    }
}
