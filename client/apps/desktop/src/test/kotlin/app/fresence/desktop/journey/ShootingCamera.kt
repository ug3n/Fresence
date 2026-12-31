package app.fresence.desktop.journey

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import app.fresence.desktop.tempDir
import app.fresence.ui.clip.ClipCut
import app.fresence.ui.platform.ClipCamera
import app.fresence.ui.platform.ClipCapture
import app.fresence.ui.platform.ClipOutcome
import app.fresence.ui.platform.ClipRecorder
import app.fresence.ui.platform.ClipResult
import app.fresence.ui.platform.ClipSession
import app.fresence.ui.platform.ClipTake
import app.fresence.ui.platform.DetachedClip
import app.fresence.ui.platform.StillShot
import kotlinx.coroutines.CompletableDeferred
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration
import kotlin.time.Duration.Companion.ZERO

private const val BOX_HEADER = 8

// A player skips a `free` box, so an MP4 grows to a chosen size and stays playable.
private fun ByteArray.paddedTo(size: Int, number: Int): ByteArray {
    val free = ByteBuffer.allocate((size - this.size).coerceAtLeast(BOX_HEADER + Int.SIZE_BYTES))
    free.putInt(free.capacity()).put("free".toByteArray()).putInt(number)
    return this + free.array()
}

// A phone's camera: every clip it finishes is a real MP4 with bytes of its own.
internal class ShootingCamera(private val clipSize: Int = 0) : ClipRecorder {
    var elapsed: () -> Duration = { ZERO }
    val clips = CopyOnWriteArrayList<ByteString>()
    val stills = AtomicInteger()
    var on = false
        private set
    val mutes = CopyOnWriteArrayList<Boolean>()
    private var written = CompletableDeferred(Unit)
    var zoom = 1f
        private set
    val focused = CopyOnWriteArrayList<Offset>()
    private val template by lazy { File(someVideo()).readBytes() }
    private val folder = tempDir("fresence-camera")
    private val session = Session()

    override val permitted = true

    override suspend fun requestPermissions() = true

    @Composable
    override fun rememberSession(): ClipSession = session

    fun holdsBackItsFiles() {
        written = CompletableDeferred()
    }

    fun writesItsFiles() {
        written.complete(Unit)
    }

    private fun finishedClip(): File {
        val number = clips.size + 1
        val bytes = template.paddedTo(clipSize, number)
        clips += bytes.toByteString()
        return folder.resolve("clip-$number.mp4").toFile().apply { writeBytes(bytes) }
    }

    private inner class Session : ClipSession {
        private var since: Duration? = null

        override val capture: ClipCapture get() = since?.let { ClipCapture.Recording(elapsed() - it) } ?: ClipCapture.Idle

        @Composable
        override fun Viewfinder(modifier: Modifier) = Box(modifier.background(Color.DarkGray))

        override suspend fun use(camera: ClipCamera) = ClipOutcome.DONE.also { on = true }

        override suspend fun stop() {
            on = false
        }

        override val maxZoom = 5f

        override fun zoomTo(ratio: Float) {
            zoom = ratio
        }

        override fun focus(fraction: Offset) {
            focused += fraction
        }

        override fun mute(on: Boolean) {
            if (mutes.lastOrNull() != on) mutes += on
        }

        override suspend fun start(): ClipOutcome {
            since = elapsed()
            return ClipOutcome.DONE
        }

        override suspend fun pause(): ClipResult<ClipTake> = ClipResult.Empty

        override suspend fun finish(cut: ClipCut?): ClipResult<String> = ClipResult.Empty

        override suspend fun delivered() {
            since = null
        }

        override suspend fun discard() {
            since = null
        }

        override suspend fun shoot(framed: () -> Unit): StillShot {
            framed()
            return StillShot(somePhoto(shotColor(stills.incrementAndGet())))
        }

        override suspend fun detach(): DetachedClip? {
            since ?: return null
            since = null
            return Take()
        }
    }

    private inner class Take : DetachedClip {
        private var file: File? = null

        override suspend fun finish(): ClipResult<String> {
            written.await()
            return ClipResult.Done((file ?: finishedClip().also { file = it }).absolutePath)
        }

        override suspend fun delivered() = Unit

        override suspend fun discard() {
            file?.delete()
        }
    }
}
