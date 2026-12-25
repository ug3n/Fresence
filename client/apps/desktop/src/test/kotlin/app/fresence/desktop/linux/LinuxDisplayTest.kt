package app.fresence.desktop.linux

import app.fresence.ui.feedback.scrub
import java.awt.AWTError
import java.util.concurrent.CountDownLatch
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

class LinuxDisplayTest {
    @Test
    fun aDisplayThatOpensIsNoProblem() {
        assertNull(linuxDisplayProblem(":0", 1.minutes) {})
    }

    @Test
    fun withoutDisplayNothingIsOpened() {
        var opened = false

        val problem = linuxDisplayProblem(null, 1.minutes) { opened = true }

        assertEquals(false, opened)
        assertContains(message(problem?.message), "DISPLAY is not set")
    }

    @Test
    fun aDisplayThatNeverAnswersIsGivenUp() {
        val never = CountDownLatch(1)

        val problem = linuxDisplayProblem(":7", Duration.ZERO) { never.await() }

        assertContains(message(problem?.message), ":7 did not answer")
        never.countDown()
    }

    @Test
    fun aMissingLibraryIsNamed() {
        val link = UnsatisfiedLinkError("/opt/app/lib/libawt_xawt.so: libX11.so.6: cannot open shared object file: No such file or directory")

        val problem = linuxDisplayProblem(":0", 1.minutes) { throw link }

        assertContains(message(problem?.message), "library libX11.so.6 is missing")
    }

    @Test
    fun aDisplayThatRefusesIsNamed() {
        val problem = linuxDisplayProblem(":4242", 1.minutes) { throw AWTError("Can't connect to X11 window server") }

        assertContains(message(problem?.message), ":4242 cannot be opened")
    }

    private fun message(text: String?): String = scrub(text.orEmpty()).also { assertEquals(text, it) }
}
