package app.fresence.platform.clip

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull

class ClipBindingTest {
    private val broken = mutableSetOf<String>()
    private var covers = 0
    private val opened = mutableListOf<String>()
    private val binding = ClipBinding<String, String> {}

    private fun bind(facing: String): String = binding.bind(facing, cover = { covers++ }) {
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
}
