package app.fresence.desktop.start

import app.fresence.desktop.notifyOverDbus
import app.fresence.desktop.os.DisplayProblem
import app.fresence.desktop.os.WindowStartup
import app.fresence.desktop.printForUser
import app.fresence.ui.feedback.LogFile
import app.fresence.ui.feedback.LogLevel
import java.io.OutputStream
import java.io.PrintStream
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

private const val CANNOT_START = "Fresence cannot start"
private val NOTICE_LIMIT = 5.seconds

// The thread is a daemon and is left behind on a timeout: a native connect cannot be interrupted.
internal fun <T> runWithin(limit: Duration, name: String, block: () -> T): Result<T>? {
    val task = FutureTask(block)
    Thread(task, name).apply { isDaemon = true }.start()
    return try {
        Result.success(task.get(limit.inWholeNanoseconds, TimeUnit.NANOSECONDS))
    } catch (e: ExecutionException) {
        Result.failure(e.cause ?: e)
    } catch (_: TimeoutException) {
        null
    }
}

internal fun prepareFirstWindow(startup: WindowStartup, log: LogFile, release: () -> Unit) {
    val problem = startup.displayProblem() ?: return startup.beforeFirstWindow()
    reportDisplayProblem(problem, log)
    release()
    // exitProcess would run shutdown hooks while a thread is still stuck inside AWT.
    Runtime.getRuntime().halt(1)
}

internal fun reportDisplayProblem(
    problem: DisplayProblem,
    log: LogFile,
    stderr: PrintStream = System.err,
    noticeWithin: Duration = NOTICE_LIMIT,
    notify: (summary: String, body: String) -> Unit = ::notifyOverDbus,
) {
    printForUser(stderr, "$CANNOT_START. ${problem.message}")
    log.append(LogLevel.ERROR, "desktop_display_unavailable", arrayOf("problem" to problem.message), problem.cause)
    val sent = runWithin(noticeWithin, "fresence-notice") { notify(CANNOT_START, problem.message) }
    if (sent?.isSuccess != true) {
        log.append(LogLevel.WARN, "desktop_display_notice_failed", emptyArray(), sent?.exceptionOrNull())
    }
    // LogFile writes on a background thread and the process halts next: export returns after the queued lines are written.
    log.export(OutputStream.nullOutputStream())
}
