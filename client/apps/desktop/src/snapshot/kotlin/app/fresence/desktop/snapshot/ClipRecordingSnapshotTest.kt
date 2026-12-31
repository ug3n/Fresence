package app.fresence.desktop.snapshot

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.ClientError
import app.fresence.ui.clip.ClipAnswer
import app.fresence.ui.clip.ClipCut
import app.fresence.ui.media.PostState
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.platform.ClipCamera
import app.fresence.ui.platform.ClipCapture
import app.fresence.ui.platform.ClipOutcome
import app.fresence.ui.platform.ClipRecorder
import app.fresence.ui.platform.ClipResult
import app.fresence.ui.platform.ClipSession
import app.fresence.ui.platform.ClipTake
import app.fresence.ui.platform.DetachedClip
import app.fresence.ui.platform.StillShot
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.flyout_drop_not_photo
import app.fresence.ui.room.PhotoFab
import app.fresence.ui.room.clip.ClipControl
import app.fresence.ui.room.clip.ClipFab
import app.fresence.ui.room.clip.ClipFabSize
import app.fresence.ui.room.clip.ClipOverlay
import fresence.local.v1.ViewfinderShape
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import java.io.File
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import org.jetbrains.skia.Image as SkiaImage

private const val PHONE_WIDTH = 360
private const val PHONE_HEIGHT = 760
private const val FRAME_MS = 16L
private const val LEVEL_STEP_MS = 240L
private const val FAB_BOTTOM = 56
private const val ROOM_LEVEL = 0.0015f
private const val SPEECH_LEVEL = 0.06f
private const val PAUSE_MS = 3000L
private const val DIES_AT_MS = 9000L
private const val LARGE_FONT = 1.3f
private const val CAT = "../../ui/screens/src/commonMain/composeResources/drawable/demo_cat.jpg"
private const val SPEC = "clip-recording"
private val Cat by lazy { SkiaImage.makeFromEncoded(File(CAT).readBytes()).toComposeImageBitmap() }

internal class SnapshotClipSession(torchUnit: Boolean, private val now: () -> Duration) : ClipSession {
    private var carried = Duration.ZERO
    private var since: Duration? = null
    override var torch: Boolean? by mutableStateOf(if (torchUnit) false else null)
    override val maxZoom = 5f
    override var level: Float? by mutableStateOf(null)
    private var ratio by mutableFloatStateOf(1f)
    override val zoomRatio: Float get() = ratio

    override fun torch(on: Boolean) {
        torch = on
    }

    @Composable
    override fun Viewfinder(modifier: Modifier) {
        Image(Cat, null, modifier, contentScale = ContentScale.Crop)
    }

    override val capture: ClipCapture get() = since?.let { ClipCapture.Recording(carried + now() - it) } ?: ClipCapture.Idle

    override suspend fun use(camera: ClipCamera) = ClipOutcome.DONE

    override suspend fun start() = ClipOutcome.DONE.also { since = now() }

    override suspend fun pause(): ClipResult<ClipTake> {
        since?.let { carried += now() - it }
        since = null
        return ClipResult.Done(ClipTake("snapshot-clip.mp4", 7.seconds))
    }

    override suspend fun finish(cut: ClipCut?) = ClipResult.Done("snapshot-clip.mp4").also { discard() }

    override suspend fun delivered() {}

    override suspend fun stop() = Unit

    override suspend fun discard() {
        since = null
        carried = Duration.ZERO
    }

    override suspend fun shoot(framed: () -> Unit): StillShot? = null

    override suspend fun detach(): DetachedClip? = null
}

internal class SnapshotClipRecorder(val session: ClipSession) : ClipRecorder {
    override val permitted = true

    override suspend fun requestPermissions() = true

    @Composable
    override fun rememberSession(): ClipSession = session
}

internal class Take(val control: ClipControl, val session: SnapshotClipSession, val recorder: SnapshotClipRecorder, val post: PostState)

@OptIn(ExperimentalTestApi::class)
abstract class ClipRecordingSnapshotBase {
    @get:Rule
    val rule = SnapshotRule("ClipRecordingSnapshotTest")

    internal lateinit var test: DesktopComposeUiTest
    internal lateinit var take: Take

    internal val control get() = take.control
    internal val session get() = take.session

    internal fun shot(
        dark: Boolean,
        torch: Boolean = true,
        realFab: Boolean = false,
        fontScale: Float = 1f,
        viewfinder: ViewfinderShape = ViewfinderShape.VIEWFINDER_SHAPE_UNSPECIFIED,
        check: DesktopComposeUiTest.() -> Unit = TextsLaidOut,
        act: ClipRecordingSnapshotBase.() -> Unit,
    ) = rule.screen(
        PHONE_WIDTH,
        PHONE_HEIGHT,
        dark,
        make = { scope ->
            val control = ClipControl()
            control.viewfinder = viewfinder
            val session = SnapshotClipSession(torch) { control.now }
            val clock = DemoClock()
            val agent = SampleAgent(clock)
            runBlocking { agent.setRoomName(Sample.weekend, "Saturday football and beers") }
            Take(control, session, SnapshotClipRecorder(session), PostState(agent, Sample.friends, clock, null)).also { take = it }
        },
        act = {
            test = this
            mainClock.autoAdvance = false
            act()
        },
        fontScale = fontScale,
        check = check,
    ) { held ->
        Box(Modifier.fillMaxSize()) {
            if (realFab) {
                Box(Modifier.align(Alignment.BottomCenter).padding(bottom = FAB_BOTTOM.dp)) {
                    ClipFab(held.recorder, held.control, menuOpen = false, onTap = {})
                }
            } else {
                Box(Modifier.align(Alignment.BottomCenter).padding(bottom = FAB_BOTTOM.dp).size(ClipFabSize).onGloballyPositioned { held.control.fab = it })
            }
            ClipOverlay(held.recorder, held.control, held.post)
        }
    }

    internal fun frames(ms: Long) = test.mainClock.advanceTimeBy((ms / FRAME_MS) * FRAME_MS)

    internal enum class Voice { Speech, Pause, Dies, Silent, None }

    internal fun sendStep() {
        handsFree(7.seconds, Voice.Speech)
        control.pause()
        frames(1500)
    }

    internal fun handsFree(length: Duration, voice: Voice) {
        frames(FRAME_MS * 2)
        control.press()
        frames(700)
        control.release()
        val total = length.inWholeMilliseconds
        var at = 0L
        while (at < total) {
            session.level = when {
                voice == Voice.None -> null
                voice == Voice.Silent -> 0f
                voice == Voice.Pause && at >= total - PAUSE_MS -> ROOM_LEVEL
                voice == Voice.Dies && at >= DIES_AT_MS -> 0f
                else -> ROOM_LEVEL + SPEECH_LEVEL * abs(sin(at / 380f)) * maxOf(0f, sin(at / 1100f + 1f))
            }
            frames(LEVEL_STEP_MS)
            at += LEVEL_STEP_MS
        }
    }
}

@OptIn(ExperimentalTestApi::class)
class ClipRecordingTroubleSnapshotTest : ClipRecordingSnapshotBase() {
    @Test
    @Snapshot("$SPEC#recording-top-area/muted-mic")
    fun micDiesMidTakeDark() = shot(dark = true) { handsFree(15.seconds, Voice.Dies) }

    @Test
    @Snapshot("$SPEC#recording-top-area")
    fun warnLight() = shot(dark = false) { handsFree(55.seconds, Voice.Speech) }

    @Test
    @Snapshot("$SPEC#recording-top-area")
    fun noLevelSourceDark() = shot(dark = true) { handsFree(12.seconds, Voice.None) }

    @Test
    @Snapshot("$SPEC#stop-opens-the-send-step")
    fun sendFailedNotSentDark() = shot(dark = true, check = SendStepTextsLaidOut) {
        sendStep()
        take.post.sendFailure.show(ClientError.Failed("media_rejected"))
        frames(600)
    }
}

@OptIn(ExperimentalTestApi::class)
class ClipRecordingHoldSnapshotTest : ClipRecordingSnapshotBase() {
    @Test
    @Snapshot("$SPEC#recording-top-area/quiet-pause")
    fun quietPauseDark() = shot(dark = true) { handsFree(15.seconds, Voice.Pause) }

    @Test
    @Snapshot("$SPEC#recording-top-area")
    fun warnDark() = shot(dark = true) { handsFree(55.seconds, Voice.Speech) }

    @Test
    @Snapshot("$SPEC#release-keeps-recording/short-clip")
    fun handsFreeLight() = shot(dark = false) { handsFree(7.seconds, Voice.Speech) }

    @Test
    @Snapshot("$SPEC#release-keeps-recording/hold-again")
    fun heldAgainDark() = shot(dark = true) {
        handsFree(7.seconds, Voice.Speech)
        control.press()
        frames(1000)
    }

    @Test
    @Snapshot("$SPEC#flash")
    fun flashOnFrontLight() = shot(dark = false) {
        handsFree(7.seconds, Voice.Speech)
        session.torch(true)
        frames(1000)
    }

    @Test
    @Snapshot("$SPEC#viewfinder-shape")
    fun viewfinderCircleFlashTapped() = shaped(ViewfinderShape.VIEWFINDER_SHAPE_CIRCLE)

    @Test
    @Snapshot("$SPEC#viewfinder-shape")
    fun viewfinderCookieFlashTapped() = shaped(ViewfinderShape.VIEWFINDER_SHAPE_COOKIE)

    @Test
    @Snapshot("$SPEC#viewfinder-shape")
    fun viewfinderCloverFlashTapped() = shaped(ViewfinderShape.VIEWFINDER_SHAPE_CLOVER)

    private fun shaped(shape: ViewfinderShape) = shot(dark = true, viewfinder = shape) {
        handsFree(7.seconds, Voice.Speech)
        test.onNodeWithContentDescription("Flash").performTouchInput { click(centerRight - Offset(2f, 0f)) }
        frames(1000)
        assertEquals(true, session.torch)
    }
}

@OptIn(ExperimentalTestApi::class)
class ClipRecordingSendSnapshotTest : ClipRecordingSnapshotBase() {
    @Test
    @Snapshot("$SPEC#release-keeps-recording/short-clip")
    fun handsFreeDark() = shot(dark = true) { handsFree(7.seconds, Voice.Speech) }

    @Test
    @Snapshot("$SPEC#recording-top-area/muted-mic")
    fun mutedDark() = shot(dark = true) { handsFree(7.seconds, Voice.Silent) }

    @Test
    @Snapshot("$SPEC#recording-top-area/muted-mic")
    fun mutedLight() = shot(dark = false) { handsFree(7.seconds, Voice.Silent) }

    @Test
    @Snapshot("$SPEC#release-keeps-recording/hold-again")
    fun heldAgainLight() = shot(dark = false) {
        handsFree(7.seconds, Voice.Speech)
        control.press()
        frames(1000)
    }

    @Test
    @Snapshot("$SPEC#flash")
    fun flashOnFrontDark() = shot(dark = true) {
        handsFree(7.seconds, Voice.Speech)
        session.torch(true)
        frames(1000)
    }

    @Test
    @Snapshot("$SPEC#flash/back-camera")
    fun flashOnBackDark() = shot(dark = true) {
        handsFree(7.seconds, Voice.Speech)
        control.flip()
        session.torch(true)
        frames(1000)
    }

    @Test
    @Snapshot("$SPEC#stop-opens-the-send-step/record-more")
    fun sendStepDark() = shot(dark = true, check = SendStepTextsLaidOut) { sendStep() }

    @Test
    @Snapshot("$SPEC#stop-opens-the-send-step/record-more")
    fun sendStepLight() = shot(dark = false, check = SendStepTextsLaidOut) { sendStep() }

    @Test
    @Snapshot("$SPEC#flash")
    fun noFlashOnDesktopDark() = shot(dark = true, torch = false) { handsFree(7.seconds, Voice.None) }

    @Test
    @Snapshot("$SPEC#stop-opens-the-send-step")
    fun sendFailedOfflineLight() = shot(dark = false, check = SendStepTextsLaidOut) {
        sendStep()
        take.post.sendFailure.show(ClientError.Offline)
        frames(600)
    }

    @Test
    @Snapshot("$SPEC#stop-opens-the-send-step")
    fun sendFailedAtLargeFontDark() = shot(dark = true, fontScale = LARGE_FONT, check = SendStepTextsLaidOut) {
        sendStep()
        take.post.sendFailure.show(ClientError.Offline)
        frames(600)
    }

    @Test
    @Snapshot("$SPEC#release-keeps-recording")
    fun clipButtonFailedDark() = shot(dark = true, realFab = true) {
        control.answer.show(ClipAnswer.FAILED)
        frames(900)
    }

    @Test
    @Snapshot("$SPEC#release-keeps-recording")
    fun clipButtonDeniedLight() = shot(dark = false, realFab = true) {
        control.answer.show(ClipAnswer.DENIED)
        frames(900)
    }

    @Test
    @Snapshot("$SPEC#release-keeps-recording")
    fun clipButtonDeniedAtLargeFontDark() = shot(dark = true, realFab = true, fontScale = LARGE_FONT) {
        control.answer.show(ClipAnswer.DENIED)
        frames(900)
    }

    @Test
    @Snapshot("$SPEC#release-keeps-recording")
    fun clipButtonPickFailedLight() = shot(dark = false, realFab = true) {
        control.answer.show(ClipAnswer.PICK_FAILED)
        frames(900)
    }

    @Test
    @Snapshot("$SPEC#release-keeps-recording")
    fun clipButtonVideoUnreadableDark() = shot(dark = true, realFab = true) {
        control.answer.show(ClipAnswer.VIDEO_UNREADABLE)
        frames(900)
    }

    @Test
    @Snapshot("$SPEC#release-keeps-recording")
    fun clipButtonRefusedFileLight() = shot(dark = false, realFab = true) {
        control.answer.show(ClipAnswer.refused(Res.string.flyout_drop_not_photo))
        frames(900)
    }

    @Test
    @Snapshot("$SPEC#release-keeps-recording")
    fun clipButtonRefusedFileAtLargeFontDark() = shot(dark = true, realFab = true, fontScale = LARGE_FONT) {
        control.answer.show(ClipAnswer.refused(Res.string.flyout_drop_not_photo))
        frames(900)
    }

    @Test
    @Snapshot("$SPEC#release-keeps-recording")
    fun photoButtonPickFailedLight() = photoButton(dark = false, ClipAnswer.PICK_FAILED)

    @Test
    @Snapshot("$SPEC#release-keeps-recording")
    fun photoButtonRefusedFileAtLargeFontDark() = photoButton(dark = true, ClipAnswer.refused(Res.string.flyout_drop_not_photo), LARGE_FONT)

    private fun photoButton(dark: Boolean, answer: ClipAnswer, fontScale: Float = 1f) = rule.screen(
        PHONE_WIDTH,
        PHONE_HEIGHT,
        dark,
        make = { ClipControl() },
        act = { control ->
            mainClock.autoAdvance = false
            control.answer.show(answer)
            mainClock.advanceTimeBy((900 / FRAME_MS) * FRAME_MS)
        },
        fontScale = fontScale,
        check = TextsLaidOut,
    ) { control ->
        Box(Modifier.fillMaxSize()) {
            Box(Modifier.align(Alignment.BottomCenter).padding(bottom = FAB_BOTTOM.dp)) { PhotoFab(control.answer) {} }
        }
    }
}
