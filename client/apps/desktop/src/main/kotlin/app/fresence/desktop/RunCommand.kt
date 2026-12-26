package app.fresence.desktop

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toJavaDuration

private val DEFAULT_COMMAND_TIMEOUT = 10.seconds
private val OUTPUT_DRAIN_GRACE = 1.seconds
private val KILL_GRACE = 500.milliseconds

internal class CommandResult(val exitCode: Int, val output: String) {
    val succeeded: Boolean get() = exitCode == 0
}

internal fun runCommand(vararg args: String, timeout: Duration = DEFAULT_COMMAND_TIMEOUT): CommandResult? {
    val process = try {
        ProcessBuilder(*args).redirectErrorStream(true).start()
    } catch (_: IOException) {
        return null
    }
    var output = ""
    val reader = thread(isDaemon = true, name = "command-output") {
        output = runCatching { commandOutputText(process.inputStream.use { it.readBytes() }) }.getOrDefault("")
    }
    if (!process.waitFor(timeout.toJavaDuration())) {
        killTree(process)
        reader.join(OUTPUT_DRAIN_GRACE.toJavaDuration())
        ProcessLog.warn("desktop_command_timeout", "command" to args.first())
        return null
    }
    reader.join()
    return CommandResult(process.exitValue(), output)
}

internal fun killTree(process: ProcessHandle) {
    process.descendants().forEach { it.destroyForcibly() }
    process.destroyForcibly()
}

internal fun killTree(process: Process) {
    process.descendants().forEach { it.destroyForcibly() }
    if (process.isAlive) {
        process.destroyForcibly()
        process.waitFor(KILL_GRACE.inWholeMilliseconds, TimeUnit.MILLISECONDS)
    }
}
