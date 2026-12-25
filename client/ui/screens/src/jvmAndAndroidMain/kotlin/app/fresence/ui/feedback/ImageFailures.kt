package app.fresence.ui.feedback

import app.fresence.ui.report.add
import app.fresence.uikit.now
import coil3.EventListener
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import java.io.File
import java.io.IOException
import java.net.URI
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

internal const val IMAGE_HOST_FAILING_EVENT = "ui_image_host_failing"
internal const val LOCAL_IMAGE_FAILED_EVENT = "ui_local_image_failed"
internal const val IMAGE_HOST_FAILURES = 5
private val IMAGE_HOST_FAILING_SPAN = 1.minutes
private val IMAGE_HOST_STREAK_GAP = 30.minutes

private class HostStreak(val first: Instant, var last: Instant, var failures: Int, var reported: Boolean = false)

class ImageFailureListener(private val now: () -> Instant, private val report: (event: String, fields: Array<Pair<String, Any?>>, cause: Throwable?) -> Unit) :
    EventListener() {
    private val streaks = mutableMapOf<String, HostStreak>()
    private val reportedFiles = mutableSetOf<String>()

    override fun onSuccess(request: ImageRequest, result: SuccessResult) {
        val host = hostOf(request) ?: return
        synchronized(streaks) { streaks.remove(host) }
    }

    override fun onError(request: ImageRequest, result: ErrorResult) {
        val host = hostOf(request)
        if (host == null) return reportLocalFailure(request, result.throwable)
        val error = result.throwable as? IOException ?: return
        val failures = synchronized(streaks) { noteFailure(host, now()) } ?: return
        report(IMAGE_HOST_FAILING_EVENT, arrayOf("host" to host, "failures" to failures), error)
    }

    private fun reportLocalFailure(request: ImageRequest, error: Throwable) {
        val path = (request.data as? String)?.takeIf { File(it).isAbsolute || it.startsWith("file:") } ?: return
        if (!synchronized(reportedFiles) { reportedFiles.add(path) }) return
        report(LOCAL_IMAGE_FAILED_EVENT, arrayOf("file" to path.substringAfterLast('/').substringAfterLast('\\')), error)
    }

    private fun noteFailure(host: String, at: Instant): Int? {
        val current = streaks[host]?.takeIf { at - it.last <= IMAGE_HOST_STREAK_GAP }
        val streak = current ?: HostStreak(at, at, 0).also { streaks[host] = it }
        streak.last = at
        streak.failures++
        if (streak.reported || streak.failures < IMAGE_HOST_FAILURES || at - streak.first < IMAGE_HOST_FAILING_SPAN) return null
        streak.reported = true
        return streak.failures
    }
}

private fun hostOf(request: ImageRequest): String? = (request.data as? String)?.let { runCatching { URI(it).host }.getOrNull() }
