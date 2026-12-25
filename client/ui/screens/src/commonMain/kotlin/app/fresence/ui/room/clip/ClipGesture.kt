package app.fresence.ui.room.clip

import app.fresence.ui.clip.ClipHints
import app.fresence.ui.platform.ClipCamera
import app.fresence.ui.room.ScreenTurn
import kotlin.math.abs
import kotlin.math.sign
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

val ClipStartDelay = 550.milliseconds
val ClipCameraDelay = 150.milliseconds
val ClipMaxLength = 60.seconds
private val ZoomSteps = listOf(1f, 2f, 5f)

enum class ClipStage {
    IDLE,
    HOLDING,
    LOCKED,
    REVIEWING,
    SENT,
    CANCELLED,
    TAPPED,
}

enum class ClipSwipe { FLIP, CANCEL }

val ClipStage.finished: Boolean get() = this == ClipStage.SENT || this == ClipStage.CANCELLED || this == ClipStage.TAPPED

private const val FLIP_REARM_PULL = 0.5f
private const val SWIPE_DISARM_PULL = 0.8f
private const val MAX_OVERSTRETCH = 0.5f
private const val ZOOM_SLOP = 0.6f
private const val FLIP_PULL = 0.45f
private const val FLIP_PULL_FROM_ZOOM = 0.6f
private const val ZOOM_STEP_TOLERANCE = 0.05f

val ClipCamera.flipped: ClipCamera get() = if (this == ClipCamera.FRONT) ClipCamera.BACK else ClipCamera.FRONT

data class ClipGesture(
    val stage: ClipStage = ClipStage.IDLE,
    val camera: ClipCamera = ClipCamera.FRONT,
    val pressedAt: Duration = Duration.ZERO,
    val startedAt: Duration? = null,
    val recorded: Duration = Duration.ZERO,
    val flipArmed: Boolean = true,
    val trashArmed: Boolean = false,
    val fromZoom: Boolean = false,
    val pullX: Float = 0f,
    val pullY: Float = 0f,
    val zoomPull: Float = 0f,
    val warm: Boolean = false,
    val heldAgain: Boolean = false,
) {
    val recording: Boolean get() = startedAt != null

    val resumable: Boolean get() = stage == ClipStage.REVIEWING && recorded < ClipMaxLength

    val capturing: Boolean get() = stage == ClipStage.HOLDING || stage == ClipStage.LOCKED

    val live: Boolean get() = capturing || stage == ClipStage.REVIEWING

    val wantsCamera: Boolean get() = stage == ClipStage.LOCKED || (stage == ClipStage.HOLDING && warm)

    // On Android a turn stops the recording, so a take started on its side turns only at its review.
    val turn: ScreenTurn get() = when (stage) {
        ClipStage.IDLE -> ScreenTurn.FREE
        ClipStage.REVIEWING -> ScreenTurn.PORTRAIT
        ClipStage.HOLDING, ClipStage.LOCKED, ClipStage.SENT, ClipStage.CANCELLED, ClipStage.TAPPED -> ScreenTurn.HELD
    }

    val revealed: Boolean get() = recording || stage == ClipStage.LOCKED || stage == ClipStage.REVIEWING

    fun progress(swipe: ClipSwipe): Float = maxOf(
        0f,
        when (swipe) {
            ClipSwipe.FLIP -> if (zooming) 0f else pullX / flipReach
            ClipSwipe.CANCEL -> if (trashArmed) 1f else -pullX
        }.coerceAtMost(1f),
    )

    val caught: ClipSwipe? get() = when {
        trashArmed -> ClipSwipe.CANCEL
        !flipArmed && !zooming -> ClipSwipe.FLIP
        else -> null
    }

    val approaching: ClipSwipe? get() = ClipSwipe.entries.firstOrNull { progress(it) > 0f }

    val zooming: Boolean get() = zoomPull > 0f

    private val flipReach: Float get() = if (fromZoom) FLIP_PULL_FROM_ZOOM else FLIP_PULL

    val knobX: Float get() = rubberBand(pullX) * if (pullX < 0f) FLIP_PULL else 1f
    val knobY: Float get() = rubberBand(pullY)

    fun withoutPull(): ClipGesture = copy(pullX = 0f, pullY = 0f, zoomPull = 0f, flipArmed = true, trashArmed = false, fromZoom = false)

    fun press(at: Duration, camera: ClipCamera = ClipCamera.FRONT): ClipGesture = when (stage) {
        ClipStage.IDLE -> ClipGesture(ClipStage.HOLDING, camera, pressedAt = at)
        ClipStage.LOCKED -> copy(stage = ClipStage.HOLDING, warm = true, heldAgain = true)
        else -> this
    }

    fun startLocked(at: Duration, camera: ClipCamera = ClipCamera.FRONT): ClipGesture =
        if (stage == ClipStage.IDLE) ClipGesture(ClipStage.LOCKED, camera, pressedAt = at) else this

    fun drag(x: Float, y: Float, threshold: Float): ClipGesture {
        if (stage != ClipStage.HOLDING) return this
        val dx = x / threshold
        val dy = y / threshold
        val right = dx.coerceAtLeast(0f)
        val zoom = (-dy - ZOOM_SLOP).coerceAtLeast(0f)
        val flipRearm = FLIP_PULL * FLIP_REARM_PULL
        val trashReach = if (trashArmed) SWIPE_DISARM_PULL else 1f
        val pulled = copy(
            flipArmed = flipArmed || right <= flipRearm,
            fromZoom = zoom > 0f || (fromZoom && right > flipRearm),
            trashArmed = -dx >= trashReach,
            pullX = dx,
            pullY = dy.coerceAtMost(0f),
            zoomPull = zoom,
        )
        val flipping = pulled.flipArmed && !pulled.zooming && right >= pulled.flipReach
        return if (flipping) pulled.copy(camera = camera.flipped, flipArmed = false) else pulled
    }

    fun flip(): ClipGesture = if (capturing) copy(camera = camera.flipped) else this

    fun release(): ClipGesture = when {
        stage != ClipStage.HOLDING -> this
        trashArmed -> copy(stage = ClipStage.CANCELLED)
        recording -> withoutPull().copy(stage = ClipStage.LOCKED, heldAgain = false)
        else -> copy(stage = ClipStage.TAPPED)
    }

    fun interrupt(elapsed: Duration): ClipGesture = when {
        stage != ClipStage.HOLDING -> this
        heldAgain || elapsed > Duration.ZERO -> handsFree()
        else -> cancel()
    }

    fun send(): ClipGesture = when (stage) {
        ClipStage.LOCKED -> copy(stage = if (recording) ClipStage.SENT else ClipStage.CANCELLED)
        ClipStage.REVIEWING -> copy(stage = ClipStage.SENT)
        else -> this
    }

    fun pause(elapsed: Duration): ClipGesture = when {
        stage != ClipStage.LOCKED -> this
        recording -> reviewing(elapsed)
        else -> copy(stage = ClipStage.CANCELLED)
    }

    // Unlike pause, a take with nothing recorded yet reaches review too: the session there says whether anything is left to keep.
    fun fail(elapsed: Duration): ClipGesture = if (stage == ClipStage.LOCKED) reviewing(elapsed) else this

    fun resume(at: Duration): ClipGesture = if (resumable) copy(stage = ClipStage.LOCKED, startedAt = at) else this

    fun cancel(): ClipGesture = if (live) copy(stage = ClipStage.CANCELLED) else this

    fun background(elapsed: Duration): ClipGesture = when {
        stage == ClipStage.HOLDING && elapsed > Duration.ZERO -> handsFree().pause(elapsed)
        stage == ClipStage.LOCKED -> pause(elapsed)
        stage == ClipStage.REVIEWING -> this
        else -> cancel()
    }

    fun unsent(recorded: Duration): ClipGesture = if (stage == ClipStage.SENT) reviewing(recorded) else this

    fun tick(now: Duration, elapsed: Duration): ClipGesture = when {
        !capturing -> this
        !recording && now - pressedAt >= ClipStartDelay -> copy(startedAt = now, warm = true)
        recording && elapsed >= ClipMaxLength -> withoutPull().copy(stage = ClipStage.LOCKED).pause(elapsed)
        !warm && now - pressedAt >= ClipCameraDelay -> copy(warm = true)
        else -> this
    }

    private fun handsFree(): ClipGesture = withoutPull().copy(stage = ClipStage.LOCKED, heldAgain = false)

    private fun reviewing(length: Duration): ClipGesture = copy(stage = ClipStage.REVIEWING, startedAt = null, recorded = length.coerceAtMost(ClipMaxLength))
}

fun ClipHints.after(next: ClipGesture): ClipHints = if (tried == 0 && next.recording && next.stage != ClipStage.HOLDING) copy(tried = 1) else this

class ClipHintsSync(private var seenInControl: ClipHints, private var seenInRecorder: ClipHints? = null) {
    fun resolve(inControl: ClipHints, inRecorder: ClipHints): ClipHints {
        val winner = if (inControl == seenInControl && inRecorder != seenInRecorder) inRecorder else inControl
        seenInControl = inControl
        seenInRecorder = inRecorder
        return winner
    }
}

fun zoomSteps(minZoom: Float, maxZoom: Float): List<Float> =
    (listOf(minZoom).filter { it < 1f - ZOOM_STEP_TOLERANCE } + ZoomSteps.filter { it <= maxZoom }).takeIf { it.size > 1 }.orEmpty()

fun zoomStepAt(ratio: Float, steps: List<Float>): Float? = steps.lastOrNull { it <= ratio + ZOOM_STEP_TOLERANCE }

private fun rubberBand(pull: Float): Float {
    val excess = abs(pull) - 1f
    if (excess <= 0f) return pull
    return sign(pull) * (1f + MAX_OVERSTRETCH * excess / (1f + excess))
}
