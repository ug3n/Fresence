package app.fresence.desktop

import app.fresence.desktop.os.HostOs
import org.junit.Assume.assumeTrue
import kotlin.io.path.readText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

class RunCommandTest {
    private val dir = tempDir("fresence-command")

    @Test
    fun anExitCodeAndTheMergedOutputComeBack() {
        assumeTrue(HostOs.current != HostOs.WINDOWS)

        val result = assertNotNull(runCommand("sh", "-c", "echo out; echo err >&2; exit 3"))

        assertEquals(3, result.exitCode)
        assertFalse(result.succeeded)
        assertEquals(setOf("out", "err"), result.output.lines().filter { it.isNotEmpty() }.toSet())
    }

    @Test
    fun aCommandThatIsNotThereGivesNothing() {
        assertNull(runCommand("fresence-no-such-command"))
    }

    @Test
    fun outputLargerThanThePipeIsDrainedWhileWaiting() {
        assumeTrue(HostOs.current != HostOs.WINDOWS)

        val result = assertNotNull(runCommand("sh", "-c", "head -c $LARGE_OUTPUT /dev/zero | tr '\\0' a", timeout = 20.seconds))

        assertTrue(result.succeeded)
        assertEquals(LARGE_OUTPUT, result.output.length)
    }

    @Test
    fun aCommandThatRunsPastTheTimeoutGivesNothingAndIsKilledWithItsChildren() {
        assumeTrue(HostOs.current != HostOs.WINDOWS)
        val childPid = dir.resolve("child.pid")
        val script = "sleep 60 & echo \$! > \"\$0\"; wait"
        val started = TimeSource.Monotonic.markNow()

        val result = runCommand("sh", "-c", script, childPid.toString(), timeout = 500.milliseconds)

        assertNull(result)
        assertTrue(started.elapsedNow() < 10.seconds, "returned after ${started.elapsedNow()}")
        val child = ProcessHandle.of(childPid.readText().trim().toLong()).orElse(null)
        assertTrue(child == null || waitUntilDead(child), "the background child survived the timeout")
    }

    private fun waitUntilDead(process: ProcessHandle): Boolean {
        val deadline = TimeSource.Monotonic.markNow() + 5.seconds
        while (process.isAlive && deadline.hasNotPassedNow()) Thread.sleep(50)
        return !process.isAlive
    }

    private companion object {
        const val LARGE_OUTPUT = 1_000_000
    }
}
