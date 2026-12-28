package app.fresence.ui.room.clip

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import app.fresence.model.LocalFile
import app.fresence.ui.clip.ClipAnswer
import app.fresence.ui.clip.ClipCut
import app.fresence.ui.platform.ClipCamera
import app.fresence.ui.platform.ClipFrames
import app.fresence.ui.platform.ClipOutcome
import app.fresence.ui.platform.ClipResult
import app.fresence.ui.platform.ClipSession
import app.fresence.ui.room.ClipSender
import app.fresence.uikit.Haptic
import app.fresence.uikit.snapshot.snapshotFlow
import fresence.media.v1.Kind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.Duration

sealed interface ClipTakePhase {
    val overlay: ClipOverlayPhase
    val carried: ClipCut?
    val sent: ClipCut?

    data class Open(override val overlay: ClipOverlayPhase = ClipOverlayPhase.Ready, override val carried: ClipCut? = null) : ClipTakePhase {
        override val sent: ClipCut? get() = carried
    }

    data class Stopped(
        override val overlay: ClipOverlayPhase,
        private val unreviewed: ClipCut?,
        val recordedBy: ClipSession,
        val editor: ClipEditor? = null,
        val send: ClipSendPhase = ClipSendPhase.Idle,
    ) : ClipTakePhase {
        override val carried: ClipCut? get() = if (editor == null) unreviewed else editor.carried
        override val sent: ClipCut? get() = if (editor == null) unreviewed else editor.sent
    }
}

val ClipTakePhase.editor: ClipEditor? get() = (this as? ClipTakePhase.Stopped)?.editor

val ClipTakePhase.send: ClipSendPhase get() = (this as? ClipTakePhase.Stopped)?.send ?: ClipSendPhase.Idle

// What a send does on screen. A call returns early once the overlay that draws it is gone, so the send never waits for it.
interface ClipScreen {
    val canFly: Boolean
    val cover: ImageBitmap?

    suspend fun fly(frames: ClipFrames, still: Pair<String, Duration>?)

    suspend fun coverWith(file: String)

    suspend fun comeBack()

    suspend fun fadeOut()

    fun play(haptic: Haptic)
}

// [scope] must outlive the overlay's composition: a send goes through, and a refused clip stays, after the overlay goes.
@Stable
class ClipTakeFlow(private val control: ClipControl, private val scope: CoroutineScope) {
    var phase by mutableStateOf<ClipTakePhase>(ClipTakePhase.Open())
        private set
    private var followed = ClipStage.IDLE
    private var followedOn: ClipSession? = null
    private var step: Job? = null
    private var entered = false

    // Once a take: an overlay that returns to it keeps the rooms and notify already chosen.
    fun enter(post: ClipSender) {
        if (!entered) post.resetChoice()
        entered = true
    }

    // A returning overlay brings a new session: a finished stage still runs to its end once, a live one starts over on it.
    fun follow(stage: ClipStage, session: ClipSession, post: ClipSender, screen: ClipScreen, quiet: Boolean = false) {
        if (stage == followed && (stage.finished || session === followedOn)) return
        followed = stage
        followedOn = session
        step?.cancel()
        step = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            when (stage) {
                ClipStage.REVIEWING -> review(session, screen)
                ClipStage.SENT -> withContext(NonCancellable) { finishAndDeliver(recorderOr(session), post, screen, quiet) }
                ClipStage.CANCELLED -> {
                    coroutineScope {
                        launch { screen.fadeOut() }
                        recorderOr(session).discard()
                    }
                    control.reset()
                }
                ClipStage.TAPPED -> {
                    session.discard()
                    control.reset()
                }
                ClipStage.LOCKED -> lock()
                ClipStage.IDLE, ClipStage.HOLDING -> {}
            }
        }
    }

    // One call at a time: a flip must neither cancel the first use() nor let start() run before it.
    suspend fun shoot(session: ClipSession) {
        var opened: ClipCamera? = null
        var started = false
        snapshotFlow { control.steady.camera to control.steady.recording }.first { (camera, recording) ->
            if (camera != opened) {
                val previous = opened
                if (session.use(camera) == ClipOutcome.DONE) {
                    opened = camera
                } else if (previous != null && session.use(previous) == ClipOutcome.DONE) {
                    control.revertCamera(previous)
                } else {
                    return@first true
                }
            }
            if (!recording || started) return@first false
            started = true
            session.start() == ClipOutcome.FAILED
        }
        // A hold that may still turn out to be a tap is left alone until the release.
        snapshotFlow { control.steady.stage }.first { it != ClipStage.HOLDING }
        control.fail()
    }

    fun shown(stage: ClipStage) = turn(ClipOverlayEvent.Shown(stage))

    fun toggleEdit() = turn(ClipOverlayEvent.EditToggled)

    fun back() {
        val gesture = control.steady
        when {
            phase.overlay.trimming -> turn(ClipOverlayEvent.EditClosed)
            gesture.stage == ClipStage.REVIEWING -> if (phase.send.kept == null && gesture.resumable) control.resume()
            else -> control.cancel()
        }
    }

    // Started from the tap, not from the next composition: the overlay may be gone by then.
    fun send(session: ClipSession, post: ClipSender, screen: ClipScreen) {
        control.send()
        follow(control.gesture.stage, session, post, screen)
    }

    // Sends a running hands-free take past the send step, to the default rooms. Before the camera records, a send would cancel the take.
    fun sendNow(session: ClipSession, post: ClipSender, screen: ClipScreen) {
        val gesture = control.steady
        if (gesture.stage != ClipStage.LOCKED || !gesture.recording) return
        post.resetChoice()
        control.send()
        follow(control.gesture.stage, session, post, screen, quiet = true)
    }

    fun end() {
        phase = ClipTakePhase.Open()
        followed = ClipStage.IDLE
        followedOn = null
        entered = false
    }

    private fun recorderOr(session: ClipSession) = (phase as? ClipTakePhase.Stopped)?.recordedBy ?: session

    private fun turn(event: ClipOverlayEvent) {
        phase = when (val now = phase) {
            is ClipTakePhase.Open -> now.copy(overlay = now.overlay.on(event))
            is ClipTakePhase.Stopped -> now.copy(overlay = now.overlay.on(event))
        }
    }

    private fun lock() {
        phase = ClipTakePhase.Open(phase.overlay.on(ClipOverlayEvent.Locked), phase.carried)
    }

    private fun stopped(session: ClipSession) = phase as? ClipTakePhase.Stopped ?: ClipTakePhase.Stopped(phase.overlay, phase.carried, session)

    private fun answerFailed(screen: ClipScreen) {
        screen.play(Haptic.SEND_FAILED)
        control.answer.show(ClipAnswer.FAILED)
    }

    private suspend fun review(session: ClipSession, screen: ClipScreen) {
        if (phase.editor != null) return
        val recorder = recorderOr(session)
        when (val paused = recorder.pause()) {
            is ClipResult.Done -> {
                phase = ClipTakePhase.Stopped(phase.overlay, phase.carried, recorder, ClipEditor(paused.value, phase.carried), phase.send)
            }
            ClipResult.Failed -> {
                // A take that is already Stopped had its answer: a refused send comes back through here.
                if (phase !is ClipTakePhase.Stopped) answerFailed(screen)
                phase = stopped(recorder)
            }
            ClipResult.Empty -> if (phase.send.kept == null) {
                phase = ClipTakePhase.Open(phase.overlay, phase.carried)
                answerFailed(screen)
                control.cancel()
            }
        }
    }

    // The clip is finished and delivered after the landing, so the room it changes recomposes under a still picture.
    private suspend fun finishAndDeliver(session: ClipSession, post: ClipSender, screen: ClipScreen, quiet: Boolean) {
        val editor = phase.editor
        val cut = phase.sent
        val flies = screen.canFly
        if (flies) {
            val still = editor?.freeze()
            phase = stopped(session).let { it.copy(send = it.send.on(ClipSendEvent.Departed)) }
            screen.fly(session, still)
        }
        val finished = phase.send.kept?.takeIf { it.cut == cut }
            ?: (session.finish(cut) as? ClipResult.Done)?.let { FinishedClip(it.value, cut) }
        if (finished == null) {
            keepTake(session, screen)
            return
        }
        if (flies) screen.coverWith(finished.file)
        if (post.deliver(LocalFile(finished.file), Kind.KIND_CLIP, screen.cover, quiet) != null) {
            session.delivered()
            if (!flies) screen.fadeOut()
            control.reset()
        } else {
            keepFinished(finished, session, screen)
        }
    }

    private suspend fun keepFinished(finished: FinishedClip, session: ClipSession, screen: ClipScreen) {
        screen.comeBack()
        screen.play(Haptic.SEND_FAILED)
        phase.editor?.frozen = null
        phase = stopped(session).let { it.copy(send = it.send.on(ClipSendEvent.Refused(finished))) }
        control.unsent(control.elapsed)
    }

    private suspend fun keepTake(session: ClipSession, screen: ClipScreen) {
        screen.comeBack()
        phase.editor?.frozen = null
        phase = stopped(session).let { it.copy(send = it.send.on(ClipSendEvent.Refused(null))) }
        answerFailed(screen)
        when (val paused = session.pause()) {
            is ClipResult.Done -> control.unsent(paused.value.length)
            ClipResult.Failed -> control.unsent(control.elapsed)
            ClipResult.Empty -> {
                session.discard()
                control.reset()
            }
        }
    }
}
