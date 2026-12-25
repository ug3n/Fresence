package app.fresence.ui.room.clip

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.foundation.background
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.neverEqualPolicy
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.LayoutCoordinates
import app.fresence.ui.clip.ClipAnswer
import app.fresence.ui.clip.ClipHints
import app.fresence.ui.platform.ClipCamera
import app.fresence.ui.platform.ClipCapture
import app.fresence.ui.platform.ClipSession
import app.fresence.uikit.Answer
import fresence.local.v1.ViewfinderShape
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlin.time.Duration
import kotlin.time.Duration.Companion.nanoseconds

@Stable
class ClipControl(initialCamera: ClipCamera = ClipCamera.FRONT, initialHints: ClipHints = ClipHints.Learned, scope: CoroutineScope = MainScope()) {
    val takeFlow = ClipTakeFlow(this, scope)
    val answer = Answer<ClipAnswer> { it.hold }
    private var current by mutableStateOf(ClipGesture())
    var swiped by mutableStateOf(ClipGesture())
        private set
    var gesture: ClipGesture
        get() = current
        private set(next) {
            hints = hints.after(next)
            if (next.stage == ClipStage.HOLDING || next.stage == ClipStage.IDLE || current.stage == ClipStage.IDLE) swiped = next
            current = next
        }
    val steady: ClipGesture by derivedStateOf { current.withoutPull() }
    var hints by mutableStateOf(initialHints)
    var now by mutableStateOf(Duration.ZERO)
        private set

    // The same instance comes back after a move, and the anchor is computed from it.
    var fab: LayoutCoordinates? by mutableStateOf(null, neverEqualPolicy())
    val pull = Animatable(Offset.Zero, Offset.VectorConverter, Offset.VisibilityThreshold)
    val lag = Animatable(Offset.Zero, Offset.VectorConverter, Offset.VisibilityThreshold)
    val knob: Offset get() = pull.value + lag.value
    var camera by mutableStateOf(initialCamera)
        private set
    var viewfinder by mutableStateOf(ViewfinderShape.VIEWFINDER_SHAPE_UNSPECIFIED)
    var landedCover: ImageBitmap? by mutableStateOf(null)
    var grown by mutableFloatStateOf(0f)

    // What the recorder last said it holds: it binds the camera some time after the tap.
    private var taken by mutableStateOf(Duration.ZERO)
    val elapsed: Duration get() = if (gesture.recording) taken else gesture.recorded

    fun press() {
        gesture = gesture.press(now, camera)
    }

    fun startLocked() {
        gesture = gesture.startLocked(now, camera)
    }

    fun drag(x: Float, y: Float, threshold: Float) {
        gesture = gesture.drag(x, y, threshold)
        if (gesture.capturing) camera = gesture.camera
    }

    fun release() {
        gesture = gesture.release()
    }

    fun send() {
        gesture = gesture.send()
    }

    fun pause() {
        gesture = gesture.pause(elapsed)
    }

    fun resume() {
        if (gesture.resumable) taken = gesture.recorded
        gesture = gesture.resume(now)
    }

    fun flip() {
        gesture = gesture.flip()
        if (gesture.capturing) camera = gesture.camera
    }

    fun revertCamera(previous: ClipCamera) {
        gesture = gesture.copy(camera = previous)
        camera = previous
    }

    fun fail() {
        gesture = gesture.fail(elapsed)
    }

    fun interrupt() {
        gesture = gesture.interrupt(elapsed)
    }

    fun cancel() {
        gesture = gesture.cancel()
    }

    fun background() {
        gesture = gesture.background(elapsed)
    }

    fun unsent(recorded: Duration) {
        gesture = gesture.unsent(recorded)
    }

    suspend fun capture(session: ClipSession): Nothing {
        var last: Long? = null
        while (true) {
            withFrameNanos { frame ->
                last?.let { now += (frame - it).nanoseconds }
                last = frame
                when (val capture = session.capture) {
                    is ClipCapture.Recording -> taken = capture.elapsed.coerceAtMost(ClipMaxLength)
                    ClipCapture.Failed -> fail()
                    ClipCapture.Idle, ClipCapture.Starting -> {}
                }
                gesture = gesture.tick(now, elapsed)
            }
        }
    }

    fun reset() {
        gesture = ClipGesture()
        taken = Duration.ZERO
        grown = 0f
        takeFlow.end()
    }
}
