package app.fresence.ui.platform

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import app.fresence.ui.clip.ClipCut
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlin.time.Duration

// A session records only while the test's clock runs between start and pause. The fail flags and counters script failures.
class FakeClipSession(private val clock: () -> Duration = { Duration.ZERO }) : ClipSession {
    var opens = true
    var refused: ClipCamera? = null
    var starts = true
    var records = true
    var warmingUp = false
    var broken = false
    var failingPauses = 0
    var failingFinishes = 0
    var takeFile: (Int) -> String = { "take.mp4" }
    var takeLength: Duration? = null
    var sentFile: (Int) -> String = { "clip-sent.mp4" }
    var onFinish: suspend () -> Unit = {}
    var onStart: suspend () -> Unit = {}
    var onShoot: suspend () -> Unit = {}
    var onFirstFrame: suspend () -> Unit = {}
    var onUse: suspend () -> Unit = {}
    var still: ImageBitmap? = null
    var shown: ImageBitmap? = null
    var photoFile = "still.jpg"
    var photographs = true
    var viewfinder: @Composable (Modifier) -> Unit = { Box(it) }
    var onFocus: (Offset) -> Unit = {}

    val used = mutableListOf<ClipCamera>()
    val orders = mutableListOf<String>()
    var live: ClipCamera? = null
        private set
    val asked = mutableListOf<String>()
    var started = 0
        private set
    var paused = 0
        private set
    var detached = 0
        private set
    var photographed = 0
        private set
    var finished = 0
        private set
    val holdsTake: Boolean get() = parts > 0
    var discarded = 0
        private set
    var finishedLength: Duration? = null
        private set
    val cuts = mutableListOf<ClipCut?>()

    private var carried = Duration.ZERO
    private var since: Duration? = null
    private var parts = 0
    private var firstFrame: ImageBitmap? = null

    override var maxZoom = 1f
    override var minZoom = 1f
    override var torch: Boolean? by mutableStateOf(null)

    override fun torch(on: Boolean) {
        torch = on
    }

    override fun focus(fraction: Offset) = onFocus(fraction)
    override var zoomRatio = 1f

    override fun zoomTo(ratio: Float) {
        zoomRatio = ratio
    }

    override fun shownFrame(): ImageBitmap? = shown

    override val capture: ClipCapture
        get() = when {
            broken -> ClipCapture.Failed
            warmingUp -> ClipCapture.Starting
            else -> since?.let { ClipCapture.Recording(carried + clock() - it) } ?: ClipCapture.Idle
        }

    @Composable
    override fun Viewfinder(modifier: Modifier) = viewfinder.invoke(modifier)

    override suspend fun use(camera: ClipCamera): ClipOutcome {
        used += camera
        orders += "use"
        onUse()
        if (!opens || camera == refused) return ClipOutcome.FAILED
        live = camera
        return ClipOutcome.DONE
    }

    override suspend fun start(): ClipOutcome {
        started++
        onStart()
        if (!starts) return ClipOutcome.FAILED
        if (records && since == null) {
            since = clock()
            firstFrame = firstFrame ?: shown
        }
        return ClipOutcome.DONE
    }

    override suspend fun pause(): ClipResult<ClipTake> {
        paused++
        close()
        val length = takeLength ?: carried
        return when {
            parts == 0 && takeLength == null -> ClipResult.Empty
            failingPauses > 0 -> ClipResult.Failed.also { failingPauses-- }
            else -> ClipResult.Done(ClipTake(takeFile(paused), length))
        }
    }

    override fun frames(file: String, times: List<Duration>, side: Int): Flow<ImageBitmap?> {
        asked += file
        return still?.let(::flowOf) ?: emptyFlow()
    }

    override suspend fun finish(cut: ClipCut?): ClipResult<String> {
        val attempt = finished++
        cuts += cut
        onFinish()
        close()
        return when {
            parts == 0 && takeLength == null -> ClipResult.Empty
            failingFinishes > 0 -> ClipResult.Failed.also { failingFinishes-- }
            else -> ClipResult.Done(sentFile(attempt)).also { finishedLength = takeLength ?: carried }
        }
    }

    override suspend fun delivered() = clear()

    override suspend fun discard() {
        discarded++
        clear()
    }

    override suspend fun stop() {
        orders += "stop"
        live = null
    }

    override suspend fun shoot(framed: () -> Unit): StillShot? {
        onFirstFrame()
        framed()
        photographed++
        orders += "shoot"
        onShoot()
        return StillShot(photoFile).takeIf { photographs }
    }

    override suspend fun detach(): DetachedClip? {
        close()
        if (parts == 0) return null
        val cover = firstFrame
        clear()
        detached++
        orders += "detach"
        return FakeDetachedClip(cover)
    }

    private inner class FakeDetachedClip(override val cover: ImageBitmap?) : DetachedClip {
        override suspend fun finish(): ClipResult<String> {
            onFinish()
            return ClipResult.Done(sentFile(finished++))
        }

        override suspend fun delivered() = Unit

        override suspend fun discard() = Unit
    }

    private fun close() {
        broken = false
        val from = since ?: return
        since = null
        carried += clock() - from
        parts++
    }

    private fun clear() {
        broken = false
        since = null
        carried = Duration.ZERO
        parts = 0
        firstFrame = null
    }
}
