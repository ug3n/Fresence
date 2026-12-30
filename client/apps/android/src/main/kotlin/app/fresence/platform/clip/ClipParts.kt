package app.fresence.platform.clip

import androidx.camera.video.VideoRecordEvent
import androidx.compose.ui.graphics.ImageBitmap
import app.fresence.client.runtime.Logger
import app.fresence.ui.platform.ClipTake
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

private val WritingTimeout = 2.seconds
private val FinalizeTimeout = 5.seconds

// CameraX leaves a playable file behind each of these.
private val KEPT_FINALIZE_ERRORS = setOf(
    VideoRecordEvent.Finalize.ERROR_NONE,
    VideoRecordEvent.Finalize.ERROR_SOURCE_INACTIVE,
    VideoRecordEvent.Finalize.ERROR_INSUFFICIENT_STORAGE,
    VideoRecordEvent.Finalize.ERROR_FILE_SIZE_LIMIT_REACHED,
    VideoRecordEvent.Finalize.ERROR_DURATION_LIMIT_REACHED,
)

internal class PartEnd(val error: Int, val length: Duration, val cause: Throwable? = null)

internal class Part(val file: File, private val log: Logger) {
    lateinit var recording: AutoCloseable
    var mute: (Boolean) -> Unit = {}
    private var writing = CompletableDeferred<Unit>()
    private var writtenNanos = -1L
    private var writtenBytes = 0L
    private var written = false
    private var closed = false
    private val end = CompletableDeferred<PartEnd>()
    val isEnded: Boolean get() = end.isCompleted

    // Recorder status comes only with a written video frame, or with an audio state change that repeats the duration.
    fun status(bytes: Long, nanos: Long, streaming: Boolean) {
        if (bytes > 0 && nanos > writtenNanos && streaming) writing.complete(Unit)
        writtenNanos = maxOf(writtenNanos, nanos)
        writtenBytes = bytes
    }

    fun switchCamera() {
        writing = CompletableDeferred()
    }

    fun cameraLost() {
        writing.complete(Unit)
    }

    fun finalized(event: PartEnd) {
        writing.complete(Unit)
        end.complete(event)
    }

    // CameraX 1.7.0 persistent recording crashes ("onConfigured() in a STOPPING state") when a stop comes while the
    // next camera's encoder is not writing yet: after a flip a stop waits for the new camera's stream and written frame.
    private suspend fun awaitWriting(): Boolean {
        val written = withTimeoutOrNull(WritingTimeout) { writing.await() } != null
        if (!written) log.warn("clip_recording_writing_timeout")
        return written
    }

    // The recorder takes the next recording from here on, before it ends this one.
    suspend fun close() {
        if (closed) return
        written = awaitWriting()
        recording.close()
        closed = true
    }

    suspend fun ended(): PartEnd? = withTimeoutOrNull(FinalizeTimeout) { end.await() }.also {
        if (it == null) log.error("clip_recording_finalize_timeout", "written" to written, "recorded_nanos" to writtenNanos, "bytes" to writtenBytes)
    }

    suspend fun stop(): PartEnd? {
        close()
        return ended()
    }
}

internal fun interface ClipJoiner {
    // Returns where each part after the first starts.
    suspend fun join(parts: List<File>, target: File): List<Duration>
}

private class Joined(val file: File, val partCount: Int, val marks: List<Duration> = emptyList())

// The recorded parts of one take and their cached join.
internal class ClipParts(
    private val newTarget: () -> File,
    private val joiner: ClipJoiner,
    private val lengthOf: suspend (File) -> Duration?,
    private val log: Logger,
) {
    private val files = mutableListOf<File>()
    private var joined: Joined? = null
    var length = Duration.ZERO
        private set
    val isEmpty: Boolean get() = files.isEmpty()

    suspend fun close(part: Part) {
        // Without a finalize event CameraX may still be writing the file, so the cache sweep takes it later.
        val end = part.stop() ?: return
        val recorded = part.file.length() > 0 && end.error != VideoRecordEvent.Finalize.ERROR_NO_VALID_DATA
        if (end.error !in KEPT_FINALIZE_ERRORS && end.error != VideoRecordEvent.Finalize.ERROR_NO_VALID_DATA) {
            log.error("clip_recording_failed", "code" to end.error, "bytes" to part.file.length(), cause = end.cause)
        }
        if (!recorded) {
            log.debug("clip_part_empty")
            part.file.delete()
            return
        }
        // An unreadable one stays out of the take, where it would fail every join, but stays on disk.
        if (end.error !in KEPT_FINALIZE_ERRORS && lengthOf(part.file) == null) return
        files += part.file
        length += end.length
    }

    suspend fun file(): File? = join()?.file

    suspend fun take(cover: ImageBitmap? = null): ClipTake? {
        val whole = join() ?: return null
        val length = lengthOf(whole.file) ?: return null
        return ClipTake(whole.file.path, length, whole.marks, cover)
    }

    fun deleteUnlessPart(file: File) {
        if (file !in files && file != joined?.file) file.delete()
    }

    fun clear(keep: File? = null) {
        (files + listOfNotNull(joined?.file)).filter { it != keep }.forEach(File::delete)
        files.clear()
        joined = null
        length = Duration.ZERO
    }

    private suspend fun join(): Joined? {
        if (files.size <= 1) return files.firstOrNull()?.let { Joined(it, partCount = 1) }
        joined?.let { if (it.partCount == files.size) return it }
        joined?.file?.delete()
        joined = null
        val target = newTarget()
        return try {
            val marks = joiner.join(files, target)
            checkNotNull(lengthOf(target)) { "the joined clip cannot be read" }
            Joined(target, files.size, marks).also { joined = it }
        } catch (e: CancellationException) {
            target.delete()
            throw e
        } catch (e: Exception) {
            log.error("clip_join_failed", "parts" to files.size, cause = e)
            target.delete()
            null
        }
    }
}
