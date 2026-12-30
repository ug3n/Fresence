package app.fresence.ui.media.capture

import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import app.fresence.model.RoomId
import app.fresence.ui.platform.ClipCamera
import app.fresence.ui.room.clip.flipped
import kotlin.math.pow
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

val CaptureHoldDelay = 180.milliseconds
private val PullSlop = 10.dp
private val PullArmed = 70.dp
private const val DISCARD_DISARMS_AT = 0.8f
private const val FLIP_REARMS_AT = 0.5f

enum class CaptureMode { PHOTO, VIDEO }

enum class CaptureBlock { DENIED, FULL }

enum class CaptureOrder { PHOTO, RECORD, SEND, DISCARD }

sealed interface CaptureStage {
    data object Closed : CaptureStage

    data class Pressed(val at: Duration, val fromRoom: Boolean, val pull: DpOffset = DpOffset.Zero) : CaptureStage

    data object Rest : CaptureStage

    data class Holding(
        val pull: DpOffset = DpOffset.Zero,
        val wasHandsFree: Boolean = false,
        val flipArmed: Boolean = true,
        val discardArmed: Boolean = false,
    ) : CaptureStage

    data object HandsFree : CaptureStage

    data object Looking : CaptureStage
}

@Immutable
data class CaptureStep(val state: CaptureState, val order: CaptureOrder? = null)

@Immutable
data class CaptureState(
    val room: RoomId,
    val stage: CaptureStage = CaptureStage.Closed,
    val mode: CaptureMode = CaptureMode.PHOTO,
    val camera: ClipCamera = ClipCamera.BACK,
    val lens: Float = 1f,
    val flash: Boolean = false,
    val muted: Boolean = false,
    val blocked: CaptureBlock? = null,
    val startedByTap: Boolean = false,
    val pinching: Boolean = false,
) {
    private val holding get() = stage as? CaptureStage.Holding

    val open: Boolean get() = stage != CaptureStage.Closed && (stage as? CaptureStage.Pressed)?.fromRoom != true

    val recording: Boolean get() = stage is CaptureStage.Holding || stage == CaptureStage.HandsFree

    val fingerDown: Boolean get() = stage is CaptureStage.Pressed || holding != null

    val deletable: Boolean get() = recording && !fingerDown

    val filming: Boolean
        get() = when (blocked) {
            null -> true
            CaptureBlock.FULL -> recording
            // A clip shortcut is already recording when the refusal arrives.
            CaptureBlock.DENIED -> false
        }

    fun movesCamera(was: CaptureState): Boolean = open && (!was.open || camera != was.camera || filming != was.filming)

    val showsStop: Boolean get() = stage == CaptureStage.HandsFree || holding?.wasHandsFree == true

    val zooming: Boolean get() = holding?.zooming == true

    val discardReach: Float get() = holding?.let { if (it.discardArmed) 1f else reach(-it.pull.x) } ?: 0f

    val flipReach: Float get() = holding?.let { if (it.zooming) 0f else reach(it.pull.x) } ?: 0f

    fun zoom(doubling: Dp, range: ClosedFloatingPointRange<Float>): Float {
        val climb = holding?.climb ?: 0.dp
        return (lens * 2f.pow(climb / doubling)).coerceIn(range)
    }

    fun press(at: Duration): CaptureState = when (stage) {
        CaptureStage.Closed -> copy(stage = CaptureStage.Pressed(at, fromRoom = true))
        CaptureStage.Rest -> if (blocked == null) copy(stage = CaptureStage.Pressed(at, fromRoom = false)) else this
        CaptureStage.HandsFree -> copy(stage = CaptureStage.Holding(wasHandsFree = true))
        is CaptureStage.Pressed, is CaptureStage.Holding, CaptureStage.Looking -> this
    }

    // Asked from outside the app: no finger is down, so a clip starts as a tapped one and stops by a tap.
    fun openFor(asked: CaptureMode): CaptureStep = when {
        recording || fingerDown -> CaptureStep(this)
        asked == CaptureMode.VIDEO && blocked == null ->
            CaptureStep(copy(stage = CaptureStage.HandsFree, mode = asked, startedByTap = true), CaptureOrder.RECORD)
        else -> rest().let { CaptureStep(it.state.copy(mode = asked)) }
    }

    fun drag(pull: DpOffset): CaptureState = when (stage) {
        is CaptureStage.Pressed -> copy(stage = stage.copy(pull = pull))
        is CaptureStage.Holding -> pulled(stage, pull)
        CaptureStage.Closed, CaptureStage.Rest, CaptureStage.HandsFree, CaptureStage.Looking -> this
    }

    fun tick(now: Duration): CaptureStep {
        val press = stage as? CaptureStage.Pressed
        if (press == null || now - press.at < CaptureHoldDelay) return CaptureStep(this)
        return if (blocked == null) CaptureStep(copy(startedByTap = false).pulled(CaptureStage.Holding(), press.pull), CaptureOrder.RECORD) else rest()
    }

    fun release(): CaptureStep = when (stage) {
        is CaptureStage.Pressed -> tapped(stage)
        is CaptureStage.Holding -> rest(if (stage.discardArmed) CaptureOrder.DISCARD else CaptureOrder.SEND)
        CaptureStage.Closed, CaptureStage.Rest, CaptureStage.HandsFree, CaptureStage.Looking -> CaptureStep(this)
    }

    // The system took the touch: nobody released, so nothing is sent and nothing recorded is lost.
    fun interrupt(): CaptureState = when (stage) {
        is CaptureStage.Pressed -> copy(stage = if (stage.fromRoom) CaptureStage.Closed else CaptureStage.Rest)
        is CaptureStage.Holding -> copy(stage = CaptureStage.HandsFree)
        CaptureStage.Closed, CaptureStage.Rest, CaptureStage.HandsFree, CaptureStage.Looking -> this
    }

    fun limitReached(): CaptureStep = if (recording) rest(CaptureOrder.SEND) else CaptureStep(this)

    fun cutShort(): CaptureStep = if (recording) rest(if (startedByTap) CaptureOrder.SEND else CaptureOrder.DISCARD) else CaptureStep(this)

    fun discard(): CaptureStep = if (recording) rest(CaptureOrder.DISCARD) else CaptureStep(this)

    fun background(): CaptureStep = if (recording) cutShort() else CaptureStep(interrupt())

    fun back(): CaptureStep = when (stage) {
        is CaptureStage.Holding, CaptureStage.HandsFree -> cutShort()
        CaptureStage.Looking -> rest()
        CaptureStage.Rest -> CaptureStep(copy(stage = CaptureStage.Closed, muted = false))
        is CaptureStage.Pressed -> CaptureStep(copy(stage = CaptureStage.Closed, muted = false))
        CaptureStage.Closed -> CaptureStep(this)
    }

    fun look(): CaptureState = if (stage == CaptureStage.Rest) copy(stage = CaptureStage.Looking) else this

    fun returnToCamera(): CaptureState = if (stage == CaptureStage.Looking) copy(stage = CaptureStage.Rest) else this

    fun choose(mode: CaptureMode): CaptureState = if (stage == CaptureStage.Rest) copy(mode = mode) else this

    fun choose(lens: Float): CaptureState = if (takesSettings) copy(lens = lens) else this

    fun flip(): CaptureState = if (takesSettings) copy(camera = camera.flipped) else this

    fun toggleFlash(): CaptureState = if (takesSettings) copy(flash = !flash) else this

    // Holds for the clips after this one too, until the camera closes.
    fun toggleSound(): CaptureState = if (recording) copy(muted = !muted) else this

    val takesFrameTouch: Boolean
        get() = recording || blocked == null && (stage == CaptureStage.Rest || (stage as? CaptureStage.Pressed)?.fromRoom == false)

    // A pull of the shutter still multiplies the lens, so the pinch writes the lens that gives the zoom under the fingers.
    fun pinch(factor: Float, doubling: Dp, range: ClosedFloatingPointRange<Float>): CaptureState {
        if (factor == 1f || !takesFrameTouch) return this
        val pulled = 2f.pow((holding?.climb ?: 0.dp) / doubling)
        return copy(lens = (zoom(doubling, range) * factor).coerceIn(range) / pulled, pinching = true)
    }

    fun unpinch(): CaptureState = if (pinching) copy(pinching = false) else this

    fun fitTo(range: ClosedFloatingPointRange<Float>): CaptureState = if (lens in range) this else copy(lens = 1f)

    private val takesSettings get() = stage == CaptureStage.HandsFree || stage == CaptureStage.Rest && blocked == null

    private fun rest(order: CaptureOrder? = null) = CaptureStep(copy(stage = CaptureStage.Rest), order)

    private fun tapped(press: CaptureStage.Pressed): CaptureStep = when {
        press.fromRoom || blocked != null || press.slidOff -> rest()
        mode == CaptureMode.PHOTO -> rest(CaptureOrder.PHOTO)
        else -> CaptureStep(copy(stage = CaptureStage.HandsFree, startedByTap = true), CaptureOrder.RECORD)
    }

    private fun pulled(from: CaptureStage.Holding, pull: DpOffset): CaptureState {
        val aside = reach(pull.x)
        val moved = from.copy(pull = pull, discardArmed = reach(-pull.x) >= if (from.discardArmed) DISCARD_DISARMS_AT else 1f)
        val armed = if (moved.zooming) from.flipArmed && aside <= FLIP_REARMS_AT else from.flipArmed || aside <= FLIP_REARMS_AT
        val flips = armed && !moved.zooming && aside >= 1f
        return copy(stage = moved.copy(flipArmed = armed && !flips), camera = if (flips) camera.flipped else camera)
    }
}

private val CaptureStage.Holding.climb: Dp get() = (-pull.y - ZoomSlop).coerceAtLeast(0.dp)

private val CaptureStage.Holding.zooming: Boolean get() = climb > 0.dp

private val CaptureStage.Pressed.slidOff: Boolean get() = maxOf(pull.x.value, -pull.x.value, pull.y.value, -pull.y.value) > ZoomSlop.value

private fun reach(pull: Dp): Float = ((pull - PullSlop) / (PullArmed - PullSlop)).coerceIn(0f, 1f)
