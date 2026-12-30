package app.fresence.ui.room.clip

import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.ui.graphics.ImageBitmap
import app.fresence.model.ClientError
import app.fresence.model.LocalFile
import app.fresence.model.RoomId
import app.fresence.model.UploadId
import app.fresence.ui.platform.ClipFrames
import app.fresence.ui.platform.FakeClipSession
import app.fresence.ui.room.ClipSender
import app.fresence.ui.room.SendChoice
import app.fresence.uikit.Answer
import app.fresence.uikit.Haptic
import fresence.media.v1.Kind
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

private object ReviewScreen : ClipScreen {
    override val canFly = false
    override val cover: ImageBitmap? = null

    override suspend fun fly(frames: ClipFrames, still: Pair<String, Duration>?) = Unit

    override suspend fun coverWith(file: String) = Unit

    override suspend fun comeBack() = Unit

    override suspend fun fadeOut() = Unit

    override fun play(haptic: Haptic) = Unit
}

private object ReviewSender : ClipSender {
    override val uiState: StateFlow<SendChoice> get() = error("unused")
    override val sendFailure: Answer<ClientError> get() = error("unused")

    override fun toggle(target: RoomId) = Unit

    override fun resetChoice() = Unit

    override suspend fun deliver(file: LocalFile, kind: Kind, cover: ImageBitmap?, quiet: Boolean): UploadId? = null
}

class ClipRecreationTest {
    private val recording = FakeClipSession()
    private val recreated = FakeClipSession()

    private fun TestScope.follow(control: ClipControl, session: FakeClipSession) {
        control.takeFlow.follow(control.gesture.stage, session, ReviewSender, ReviewScreen)
        runCurrent()
    }

    private fun TestScope.record(control: ClipControl) {
        control.press()
        val clock = BroadcastFrameClock()
        val frames = backgroundScope.launch(clock) { control.capture(recording) }
        repeat(2) {
            runCurrent()
            clock.sendFrame(it.seconds.inWholeNanoseconds)
        }
        runCurrent()
        control.release()
        frames.cancel()
    }

    @Test
    fun aReturningScreenKeepsTheTakeOnTheSessionThatRecordedIt() = runTest {
        val control = ClipControl(scope = backgroundScope)
        record(control)
        recording.start()
        control.background()
        follow(control, recording)

        follow(control, recreated)

        assertEquals(ClipStage.REVIEWING, control.gesture.stage)
        assertEquals(0, recreated.paused)
        assertEquals(0, recreated.discarded)
    }

    @Test
    fun aScreenRecreatedDuringASendShowsNothingUntilTheTakeComesBack() {
        val returned = ShownStage()

        assertNull(returned.of(ClipStage.SENT))
        assertEquals(ClipStage.REVIEWING, returned.of(ClipStage.REVIEWING))
        assertEquals(ClipStage.REVIEWING, returned.of(ClipStage.SENT))
    }
}
