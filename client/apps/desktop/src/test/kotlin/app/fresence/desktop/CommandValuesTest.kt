package app.fresence.desktop

import app.fresence.client.RecordingLog
import app.fresence.client.readVectors
import app.fresence.desktop.linux.PosixShell
import app.fresence.desktop.windows.CmdShell
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

@Serializable
private class CommandOutputVector(val name: String, val output: String, val value: CommandValue? = null, val reason: CommandFailureReason? = null)

class CommandValuesTest {
    private val scope = CheckedScope()
    private val log = RecordingLog("commands")
    private val changes = AtomicInteger()

    @AfterTest
    fun stop() {
        scope.finish()
    }

    private fun waitForChanges(count: Int) = runBlocking {
        withTimeout(10.seconds) { while (changes.get() < count) delay(10) }
    }

    @Test
    fun `output parsing matches Go`() {
        val differing = readVectors<List<CommandOutputVector>>("collect_command_output").filter { v ->
            val parsed = try {
                parseCommandOutput(v.output) to null
            } catch (e: CommandFailure) {
                null to e.reason
            }
            parsed != (v.value to v.reason)
        }
        assertEquals(emptyList(), differing.map { it.name }, "vectors where the Kotlin port disagrees with Go")
    }

    @Test
    fun `a command value comes from a background run and then refreshes the collect`() {
        val runs = AtomicInteger()
        val commands = CommandValues(scope, log, onChanged = { changes.incrementAndGet() }) { command, _ ->
            runs.incrementAndGet()
            CommandValue(text = command)
        }

        assertNull(commands.value("greet", "hi", intervalS = 60, timeoutS = null))
        waitForChanges(1)
        assertEquals(CommandValue(text = "hi"), commands.value("greet", "hi", intervalS = 60, timeoutS = null))
        assertEquals(CommandValue(text = "hi"), commands.value("greet", "hi", intervalS = 60, timeoutS = null))
        assertEquals(1, runs.get(), "the interval keeps the cached value")
    }

    @Test
    fun `without an interval every collect runs the command but an unchanged value does not refresh`() {
        val runs = AtomicInteger()
        val commands = CommandValues(scope, log, onChanged = { changes.incrementAndGet() }) { _, _ ->
            runs.incrementAndGet()
            CommandValue(text = "same")
        }
        commands.value("v", "same", intervalS = null, timeoutS = null)
        waitForChanges(1)
        commands.value("v", "same", intervalS = null, timeoutS = null)
        runBlocking { withTimeout(10.seconds) { while (runs.get() < 2) delay(10) } }
        Thread.sleep(50)

        assertEquals(1, changes.get())
    }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun `a failed command is logged once across repeated collects`() = runTest {
        var runs = 0
        val commands = CommandValues(this, log, onChanged = { changes.incrementAndGet() }) { _, _ ->
            runs++
            throw CommandFailure(CommandFailureReason.FAILED, "boom")
        }
        repeat(3) {
            assertNull(commands.value("broken", "exit 3", intervalS = null, timeoutS = null))
            runCurrent()
        }
        assertEquals(3, runs)
        assertEquals(1, log.count("collect_command_failed"))
        assertEquals(0, changes.get())
    }

    @Test
    fun `a change callback that throws is logged and does not escape the scope`() {
        val commands = CommandValues(scope, log, onChanged = {
            changes.incrementAndGet()
            error("push failed")
        }) { _, _ -> CommandValue(text = "x") }
        commands.value("push", "x", intervalS = null, timeoutS = null)
        waitForChanges(1)

        scope.finish()

        assertEquals(1, log.count("collect_command_changed_failed"))
    }

    @Test
    fun `a timeout is passed to the run and defaults to five seconds`() {
        val timeouts = mutableListOf<Duration>()
        val commands = CommandValues(scope, log, onChanged = { changes.incrementAndGet() }) { _, timeout ->
            synchronized(timeouts) { timeouts += timeout }
            CommandValue(text = "x")
        }
        commands.value("a", "a", intervalS = null, timeoutS = null)
        commands.value("b", "b", intervalS = null, timeoutS = 2)
        waitForChanges(2)

        assertEquals(setOf(5.seconds, 2.seconds), synchronized(timeouts) { timeouts.toSet() })
    }

    @Test
    fun `a shell command prints its value`() = runBlocking {
        assertEquals(CommandValue(text = "sunny", fill = 0.5), runCommandValue("""echo '{"text":"sunny","fill":0.5}'""", 5.seconds))
    }

    @Test
    fun `a failed command reports the last stderr line`() = runBlocking {
        val failure = assertFailsWith<CommandFailure> { runCommandValue("echo first >&2; echo last >&2; exit 3", 5.seconds) }

        assertEquals(CommandFailureReason.FAILED, failure.reason)
        assertEquals("last", failure.message)
    }

    @Test
    fun `a silent failure reports the exit status`() = runBlocking {
        assertEquals("exit status 3", assertFailsWith<CommandFailure> { runCommandValue("exit 3", 5.seconds) }.message)
    }

    @Test
    fun `a slow command times out and its children are killed`() = runBlocking {
        val pidFile = Files.createTempFile("command", ".pid").toFile()
        try {
            val failure = assertFailsWith<CommandFailure> {
                runCommandValue("sleep 30 & echo \$! > ${pidFile.path}; wait", 300.milliseconds)
            }
            assertEquals(CommandFailureReason.TIMEOUT, failure.reason)
            val child = ProcessHandle.of(pidFile.readText().trim().toLong())
            withTimeout(5.seconds) { while (child.map { it.isAlive }.orElse(false)) delay(20) }
            assertFalse(child.map { it.isAlive }.orElse(false))
        } finally {
            pidFile.delete()
        }
    }

    @Test
    fun `a background child holding the output does not hold the value`() = runBlocking {
        val value = withTimeout(5.seconds) { runCommandValue("sleep 3 & echo ready", 10.seconds) }

        assertEquals(CommandValue(text = "ready"), value)
    }

    @Test
    fun `windows commands go through cmd as typed`() {
        assertEquals(listOf("cmd.exe", "/d", "/s", "/c", "\"echo \"a b\" & ver\""), CmdShell.command("echo \"a b\" & ver"))
        assertEquals(listOf("sh", "-c", "echo hi"), PosixShell.command("echo hi"))
    }

    @Test
    fun `cyrillic output reads in utf-8 and in the oem code page`() {
        val oem = charset("cp866")

        assertEquals("привет", commandOutputText("привет".toByteArray(Charsets.UTF_8), oem))
        assertEquals("привет", commandOutputText("привет".toByteArray(oem), oem))
    }
}
