package app.fresence.platform

import java.io.File
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OutgoingSweepTest {
    private val dir = File.createTempFile("outgoing", "").apply {
        delete()
        mkdirs()
        deleteOnExit()
    }

    private fun File.age() = apply { setLastModified(0) }

    @Test
    fun aTakeHeldForDaysSurvivesTheSweep() {
        val held = createOutgoingFile(dir, "clip", ".mp4").age()

        createOutgoingFile(dir, "photo", "")

        assertTrue(held.exists())
    }

    @Test
    fun anOldFileOfAnEarlierProcessIsSwept() {
        val orphan = File(dir, "clip-orphan.mp4").apply { writeText("frames") }.age()

        createOutgoingFile(dir, "photo", "")

        assertFalse(orphan.exists())
    }
}
