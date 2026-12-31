package app.fresence.ui.media.capture

import androidx.compose.animation.core.animate
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import app.fresence.model.RoomId
import app.fresence.ui.platform.ClipCamera
import app.fresence.ui.platform.ClipCapture
import app.fresence.ui.platform.ClipOutcome
import app.fresence.ui.platform.ClipSession
import app.fresence.ui.room.clip.ClipMaxLength
import app.fresence.ui.room.clip.zoomStepAt
import app.fresence.ui.room.clip.zoomSteps
import app.fresence.uikit.Haptic
import app.fresence.uikit.Haptics
import app.fresence.uikit.theme.Motion
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.DurationUnit

private val LongestTouch = 1.hours

// The clock of a recording is not an animation: with animations switched off it still runs.
private object RealTime : MotionDurationScale {
    override val scaleFactor = 1f
}

// [scope] outlives the camera's screen: a clip let go right before the screen closes is still handed over.
@Stable
class CaptureControl(
    initial: CaptureState,
    private val shots: CaptureShots,
    private val haptics: Haptics,
    private val scope: CoroutineScope,
    private val deleteFile: suspend (String) -> Unit,
) {
    var state by mutableStateOf(initial)
        private set
    var chosen by mutableStateOf<Any?>(null)
        private set
    private var listed = emptySet<Any>()

    // Counts shots ordered and thumbnails picked: a clip still on its way is shown only if neither came after it.
    private var pins = 0
    var thrown by mutableIntStateOf(0)
        private set
    var snapped by mutableIntStateOf(0)
        private set
    private var heard by mutableStateOf(CaptureMeter())
    private var doubling by mutableStateOf(1.dp)

    // Mutex is fair, so the camera gets its orders in the order they were given.
    private val turns = Mutex()
    private var attached: ClipSession? = null

    // Answers the orders given with no session: the next one to attach, or none once the camera closes.
    private var attaching = CompletableDeferred<ClipSession?>()
    private var opened: ClipCamera? = null
    private var now = Duration.ZERO

    // The room button and the shutter both hold the one recording; only the finger that began it may pull or end it.
    private var holder: PointerId? = null

    // The session may still tell of the take before while the next one waits for its turn.
    private var lastTake = 0
    private var runningTake = 0

    val timed: Boolean get() = state.recording || state.stage is CaptureStage.Pressed

    val meter: CaptureMeter get() = heard.copy(zoom = zoom, silent = heard.silent || state.muted)

    var lenses by mutableStateOf(listOf(1f))
        private set
    var zoomRange by mutableStateOf(1f..1f)
        private set

    fun enter(room: RoomId) {
        if (state.stage == CaptureStage.Closed && state.room != room) state = state.copy(room = room)
    }

    private val cameraRange: ClosedFloatingPointRange<Float>
        get() = attached?.let { it.minZoom..it.maxZoom } ?: 1f..1f

    private val zoom: Float
        get() = state.zoom(doubling, cameraRange)

    fun attach(session: ClipSession, zoomDoubling: Dp) {
        doubling = zoomDoubling
        if (session === attached) return
        val replaced = attached != null
        if (replaced && state.recording) go(state.background(), quiet = true)
        attached = session
        opened = null
        // On the main thread the waiting orders run inside complete(), up to a finished open.
        attaching.complete(session)
        foreground()
    }

    fun openFor(mode: CaptureMode) {
        // On a cold start the request comes before watch() has told whether the camera is full.
        seen(shots.ui)
        go(state.openFor(mode))
    }

    fun press(finger: PointerId? = null) {
        val pressed = state.press(now)
        if (pressed != state) holder = finger
        go(CaptureStep(pressed))
    }

    fun drag(pull: DpOffset, finger: PointerId? = null) {
        if (finger == holder) go(CaptureStep(state.drag(pull)))
    }

    fun release(finger: PointerId? = null) {
        if (finger == holder) go(state.release())
    }

    fun interrupt(finger: PointerId? = null) {
        if (finger != holder) return
        val held = state.stage is CaptureStage.Holding
        go(CaptureStep(state.interrupt()))
        if (held) haptics.play(Haptic.CLIP_RELEASED)
    }

    // Back on the clip editor closes the editor, not the camera.
    fun back() {
        if (!shots.keepEdit()) go(state.back())
    }

    fun background() {
        go(state.background(), quiet = true)
        opened = null
    }

    fun foreground() {
        if (state.open) aim()
    }

    fun deny(refused: Boolean) {
        seen(shots.ui, refused)
        foreground()
    }

    suspend fun watch(): Nothing = shots.uiState.collect { seen(it) }

    suspend fun follow() {
        val from = now
        val length = LongestTouch.toDouble(DurationUnit.SECONDS).toFloat()
        withContext(RealTime) {
            animate(0f, length, animationSpec = Motion.constantPace(LongestTouch.inWholeMilliseconds.toInt())) { passed, _ ->
                frame(from + passed.toDouble().seconds)
            }
        }
    }

    fun actions(outside: CaptureActions): CaptureActions = outside.copy(
        look = {
            chosen = shots.ui.onScreen().items.firstOrNull()?.id
            go(CaptureStep(state.look()))
        },
        undo = shots::undo,
        retry = shots::retry,
        mode = { choose(state.choose(it), Haptic.CHOICE_PICKED) },
        lens = { choose(state.choose(it), Haptic.ZOOM_STEP) },
        zoomBy = ::pinch,
        zoomed = ::pinchEnded,
        flash = {
            choose(state.toggleFlash(), Haptic.CHOICE_PICKED)
            onCamera(work = ::light)
        },
        sound = {
            choose(state.toggleSound(), Haptic.CHOICE_PICKED)
            onCamera { it.mute(state.muted) }
        },
        flip = { go(CaptureStep(state.flip())) },
        gallery = { if (!state.fingerDown && !shots.ui.full) outside.gallery() },
        discard = { if (state.deletable) go(state.discard()) },
        select = {
            pins++
            chosen = it.id
        },
        toggleRoom = { item, room ->
            if (item is StripItem.Shot) shots.setRooms(item.shot.key, item.rooms.toggled(room)) else outside.toggleRoom(item, room)
        },
        delete = { if (it is StripItem.Shot) shots.undo(it.shot.key) else outside.delete(it) },
        camera = { go(CaptureStep(state.returnToCamera())) },
    )

    fun pinch(factor: Float) {
        val zoomWas = zoom
        val held = state.stage is CaptureStage.Holding
        go(CaptureStep(state.pinch(factor, doubling, cameraRange)))
        // A held shutter ticks through [feel].
        if (!held) tickOnLens(zoomWas)
    }

    fun pinchEnded() = go(CaptureStep(state.unpinch()))

    fun focus(fraction: Offset): Boolean {
        val session = attached?.takeIf { state.takesFrameTouch } ?: return false
        session.focus(fraction)
        return true
    }

    private fun tickOnLens(zoomWas: Float) {
        if (zoomStepAt(zoom, lenses) != zoomStepAt(zoomWas, lenses)) haptics.play(Haptic.ZOOM_STEP)
    }

    internal fun frame(at: Duration) {
        now = at
        go(state.tick(at))
        val session = attached ?: return
        if (!state.recording || runningTake != lastTake) return
        when (val capture = session.capture) {
            is ClipCapture.Recording -> {
                heard = CaptureMeter(elapsed = capture.elapsed.coerceAtMost(ClipMaxLength), voice = session.level ?: 0f, silent = session.micBlocked)
                if (capture.elapsed >= ClipMaxLength) end(state.limitReached(), Haptic.CLIP_FULL)
            }
            ClipCapture.Failed -> stoppedByItself()
            ClipCapture.Idle, ClipCapture.Starting -> Unit
        }
    }

    private fun stoppedByItself() {
        val cut = state.cutShort()
        end(cut, if (cut.order == CaptureOrder.SEND) Haptic.CLIP_SENT else Haptic.SEND_FAILED)
    }

    private fun end(step: CaptureStep, haptic: Haptic) {
        haptics.play(haptic)
        go(step, quiet = true, throws = false)
    }

    private fun seen(ui: CaptureShotsUi, refused: Boolean = state.blocked == CaptureBlock.DENIED) {
        val blocked = when {
            refused -> CaptureBlock.DENIED
            ui.full -> CaptureBlock.FULL
            else -> null
        }
        val items = ui.onScreen().items.map { it.id }
        val shown = if (items.isEmpty()) state.returnToCamera() else state
        go(CaptureStep(shown.copy(blocked = blocked)))
        if (chosen in listed && chosen !in items) chosen = items.firstOrNull()
        listed = items.toSet()
    }

    private fun choose(next: CaptureState, haptic: Haptic) {
        if (next != state) haptics.play(haptic)
        go(CaptureStep(next))
    }

    private fun go(step: CaptureStep, quiet: Boolean = false, throws: Boolean = true) {
        val was = state
        val zoomWas = zoom
        state = step.state
        if (!quiet) feel(was, zoomWas, step.order)
        val moved = state.movesCamera(was)
        // A recording needs the camera opened before it, a send or a discard has to be in line before the stop.
        if (moved && state.filming) aim()
        if (zoom != zoomWas) attached?.zoomTo(zoom)
        carryOut(step.order, throws)
        if (moved && !state.filming) aim()
        if (was.open && state.stage == CaptureStage.Closed) {
            shots.endVisit()
            onCamera { opened = null }
            // The screen disposes its session here: the next hold must wait for the new one.
            attached = null
            attaching.complete(null)
            attaching = CompletableDeferred()
        }
    }

    private fun carryOut(order: CaptureOrder?, throws: Boolean) {
        when (order) {
            CaptureOrder.PHOTO -> {
                snapped++
                pins++
                photo()
            }
            CaptureOrder.RECORD -> record()
            CaptureOrder.SEND -> send()
            CaptureOrder.DISCARD -> {
                if (throws) thrown++
                discard()
            }
            null -> Unit
        }
    }

    private fun feel(was: CaptureState, zoomWas: Float, order: CaptureOrder?) {
        when (order) {
            CaptureOrder.PHOTO -> haptics.play(Haptic.SENT)
            CaptureOrder.RECORD -> haptics.play(Haptic.CLIP_STARTED)
            CaptureOrder.SEND -> haptics.play(Haptic.CLIP_SENT)
            CaptureOrder.DISCARD -> haptics.play(Haptic.CLIP_CANCELLED)
            null -> Unit
        }
        if (state.camera != was.camera) haptics.play(Haptic.CAMERA_FLIPPED)
        val holds = state.stage as? CaptureStage.Holding ?: return
        val wasArmed = (was.stage as? CaptureStage.Holding)?.discardArmed == true
        if (holds.discardArmed != wasArmed) haptics.play(if (holds.discardArmed) Haptic.SWIPE_ARMED else Haptic.SWIPE_DISARMED)
        tickOnLens(zoomWas)
    }

    private fun aim() = onCamera(capture = true) { session ->
        if (state.filming) {
            open(session)
        } else {
            session.stop()
            opened = null
        }
    }

    private suspend fun open(session: ClipSession) {
        val wanted = state.camera
        val before = opened
        if (wanted == before) return
        if (session.use(wanted) == ClipOutcome.DONE) {
            opened = wanted
        } else {
            opened = before?.takeIf { session.use(it) == ClipOutcome.DONE }
            opened?.let { state = state.copy(camera = it) }
        }
        lenses = zoomSteps(session.minZoom, session.maxZoom).ifEmpty { listOf(1f) }
        zoomRange = session.minZoom..session.maxZoom
        state = state.fitTo(zoomRange)
        session.zoomTo(zoom)
        light(session)
    }

    private fun light(session: ClipSession) {
        if (session.torch != null && session.torch != state.flash) session.torch(state.flash)
    }

    private fun record() {
        val take = ++lastTake
        heard = CaptureMeter()
        onCamera(capture = true) { session ->
            session.mute(state.muted)
            if (opened != null && session.start() == ClipOutcome.DONE) {
                runningTake = take
            } else if (take == lastTake && state.recording) {
                haptics.play(Haptic.SEND_FAILED)
                go(state.discard(), quiet = true, throws = false)
            }
        }
    }

    private fun send() {
        val room = state.room
        val visit = shots.visit
        val takenAt = shots.now()
        val order = ++pins
        onCamera(dropped = { haptics.play(Haptic.SEND_FAILED) }) { session ->
            val clip = session.detach()
            if (clip == null) {
                haptics.play(Haptic.SEND_FAILED)
                return@onCamera
            }
            val key = shots.add(ClipShot(clip), room, clip.cover, visit, takenAt)
            if (order == pins) chosen = key
        }
    }

    private fun discard() = onCamera { session ->
        session.discard()
        light(session)
    }

    // Waits for the camera to open but not in its turn: the next shot starts while this photo is still being written.
    private fun photo() {
        val room = state.room
        // Until a flip ordered before this tap is carried out, the viewfinder shows the other camera.
        val picture = attached?.takeIf { opened == state.camera }?.shownFrame()
        val given = attached
        val next = attaching
        val visit = shots.visit
        val takenAt = shots.now()
        val framed = CompletableDeferred<ImageBitmap?>()
        val still = scope.async(start = CoroutineStart.UNDISPATCHED) {
            // The shot starts inside the turn, so a stop ordered after it finds it under way.
            val shot = turns.withLock {
                sessionFor(given, next, visit, capture = true)?.let { session ->
                    async(start = CoroutineStart.UNDISPATCHED) { session.shoot { if (picture == null) framed.complete(session.shownFrame()) } }
                }
            }
            val written = shot?.await()
            framed.complete(null)
            if (written == null) haptics.play(Haptic.SEND_FAILED)
            written
        }
        val key = shots.add(PhotoShot(still, deleteFile), room, picture, visit, takenAt)
        if (picture == null) scope.launch(start = CoroutineStart.UNDISPATCHED) { framed.await()?.let { shots.cover(key, it) } }
    }

    private fun onCamera(capture: Boolean = false, dropped: () -> Unit = {}, work: suspend (ClipSession) -> Unit) {
        val given = attached
        val next = attaching
        val visit = shots.visit
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            turns.withLock {
                val session = sessionFor(given, next, visit, capture)
                if (session == null) dropped() else work(session)
            }
        }
    }

    // A capture dies with its visit. Any other order outlives it, but only on the camera it was given to.
    private suspend fun sessionFor(given: ClipSession?, next: Deferred<ClipSession?>, visit: Int, capture: Boolean): ClipSession? {
        val session = given ?: next.await() ?: return null
        return session.takeIf { visit == shots.visit || given != null && !capture }
    }
}

private fun Set<RoomId>.toggled(room: RoomId) = if (room in this) this - room else this + room
