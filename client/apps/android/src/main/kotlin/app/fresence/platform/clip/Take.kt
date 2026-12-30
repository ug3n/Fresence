package app.fresence.platform.clip

import androidx.compose.ui.graphics.ImageBitmap
import app.fresence.ui.clip.ClipCut
import app.fresence.ui.platform.ClipResult
import app.fresence.ui.platform.ClipTake
import app.fresence.ui.platform.DetachedClip
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import kotlin.time.Duration

// One clip from its recorded parts to the file that is sent.
internal class Take(private val parts: ClipParts, private val fit: suspend (File, ClipCut?) -> File?) {
    private var sent: File? = null
    val isEmpty: Boolean get() = parts.isEmpty
    val length: Duration get() = parts.length
    var cover: ImageBitmap? = null
        private set

    fun coverWith(frame: () -> ImageBitmap?) {
        if (cover == null) cover = frame()
    }

    suspend fun close(part: Part) {
        parts.close(part)
        if (parts.isEmpty) cover = null
    }

    suspend fun whole(): ClipResult<ClipTake> = parts.take(cover)?.let { ClipResult.Done(it) } ?: lost()

    suspend fun finish(cut: ClipCut?): ClipResult<String> {
        val recorded = parts.file() ?: return lost()
        val fitted = fit(recorded, cut) ?: return ClipResult.Failed
        sent?.let(parts::deleteUnlessPart)
        sent = fitted
        return ClipResult.Done(fitted.path)
    }

    fun delivered() {
        parts.clear(keep = sent)
        sent = null
        cover = null
    }

    fun discard() {
        parts.clear()
        sent?.delete()
        sent = null
        cover = null
    }

    private fun lost(): ClipResult<Nothing> = if (parts.isEmpty) ClipResult.Empty else ClipResult.Failed
}

internal class DetachedTake(private var closing: Part?, private val take: Take) : DetachedClip {
    private val mutex = Mutex()
    private var finished: File? = null
    override val cover: ImageBitmap? get() = take.cover

    override suspend fun finish(): ClipResult<String> = mutex.withLock {
        closing?.let {
            it.ended() ?: return@withLock ClipResult.Failed
            take.close(it)
            closing = null
        }
        take.finish(cut = null).also { if (it is ClipResult.Done) finished = File(it.value) }
    }

    override suspend fun delivered() = mutex.withLock { take.delivered() }

    override suspend fun discard() = mutex.withLock {
        closing?.let {
            it.ended()
            it.file.delete()
        }
        closing = null
        take.discard()
        finished?.delete()
        finished = null
    }
}
