package app.fresence.ui.editor

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.round
import androidx.compose.ui.unit.toOffset
import app.fresence.card.geometry.GRID_COLUMNS
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.Place
import app.fresence.card.geometry.size
import app.fresence.card.tile.ValueShape
import app.fresence.card.tile.gridPlace
import app.fresence.card.tile.kind
import app.fresence.card.tile.source
import app.fresence.ui.factory.TileDrop
import app.fresence.uikit.Haptic
import app.fresence.uikit.Haptics
import app.fresence.uikit.now
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.Flight
import app.fresence.uikit.theme.FlightOrigin
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.Settle
import fresence.content.v1.Layout
import fresence.content.v1.Widget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlin.jvm.JvmInline
import kotlin.math.roundToInt

private val CENTER = Offset(0.5f, 0.5f)

internal class CarryCell(val topLeft: Offset, val place: Place)

internal fun Place.center(step: Float, cell: Float) = Offset(step * cols - (step - cell), step * rows - (step - cell)) / 2f

internal fun Place.carriedTo(finger: Offset, rows: Int, step: Float, cell: Float): CarryCell {
    val half = center(step, cell)
    val farthest = Offset(step * GRID_COLUMNS, step * rows) - Offset(step - cell, step - cell) - half * 2f
    val at = finger - half
    val topLeft = Offset(at.x.coerceIn(0f, farthest.x), at.y.coerceIn(0f, farthest.y))
    return CarryCell(topLeft, copy(col = (topLeft.x / step).roundToInt(), row = (topLeft.y / step).roundToInt()))
}

internal fun Layout.carryPlan(source: DragSource.Placed, into: GridKind, cell: Pair<Int, Int>): DropPlan? = dropPlan(this, source, into, cell)

@JvmInline
internal value class VisibleBounds(private val rect: Rect) {
    operator fun contains(at: Offset) = at in rect
}

internal data class GridFrame(val laid: Rect, val visible: VisibleBounds)

internal fun LayoutCoordinates.laidInWindow(): Rect {
    val root = findRootCoordinates()
    return root.localBoundingBoxOf(this, clipBounds = false).translate(root.positionInWindow())
}

internal interface DragHost {
    val gridFrames: MutableMap<GridKind, GridFrame>

    fun resting(): SheetHold

    fun sheetTop(): Float?

    fun overGallery(at: Offset): Boolean

    fun holdEnded(held: SheetHold, how: HoldEnd)

    fun replan(source: DragSource, target: Target, lifted: CarryFlight?): DropPlan?
}

private class Lifted(val flight: CarryFlight, val commit: (TileDrop) -> Unit)

private class Grip(val by: PointerId, at: Offset?) {
    var at by mutableStateOf(at)
    var last = at
    var lift by mutableStateOf<Lifted?>(null)
    var letGo: () -> Unit = {}
}

private class Held(val phase: EditorPhase, val grip: Grip)

@Stable
internal interface DragOwner {
    val heldId: String?

    val follows: PointerId?

    fun dragOf(id: String): Drag?

    fun move(id: String, from: GridKind, by: PointerId, letGo: () -> Unit): Boolean

    fun resize(id: String, edge: TileEdge, by: PointerId, letGo: () -> Unit): Boolean

    fun end(id: String, released: Boolean): Boolean
}

@Stable
internal class EditorDrag(private val selection: EditorSelection, private val scope: CoroutineScope, private val host: DragHost) : DragOwner {
    private var held by mutableStateOf<Held?>(null)
    val pointer: State<Offset?> = derivedStateOf { held?.grip?.at }
    val gridFrames get() = host.gridFrames
    val flights = mutableStateListOf<CarryFlight>()
    val faces: TileFaces = mutableStateMapOf()

    private val fetched = derivedStateOf { held?.grip?.lift?.flight }

    val fetch: CarryFlight? get() = fetched.value

    val phase: EditorPhase get() = held?.phase ?: EditorPhase.Idle

    private val phaseResizing = derivedStateOf { phase is EditorPhase.Resizing }

    private val phaseSource = derivedStateOf { phase.source }

    private val phaseHold = derivedStateOf { phase.hold }

    private val phaseCarrying = derivedStateOf { phase is EditorPhase.Carrying }

    val carrying: Boolean get() = phaseCarrying.value

    val hold: SheetHold? get() = phaseHold.value

    val lifting: Boolean get() = phaseSource.value is DragSource.Catalog

    val reordering: Boolean get() = phaseSource.value is DragSource.Placed

    val dragging: Boolean get() = reordering || phaseResizing.value

    private val acrossSource = derivedStateOf { (phase as? EditorPhase.Carrying)?.takeIf { it.across }?.source as? DragSource.Placed }

    private val heldTile = derivedStateOf { (phaseSource.value as? DragSource.Placed)?.id ?: (phase as? EditorPhase.Resizing)?.id }

    val across: DragSource.Placed? get() = acrossSource.value

    override val heldId: String? get() = heldTile.value

    fun holds(id: String) = (phase.source as? DragSource.Placed)?.id == id

    override fun dragOf(id: String): Drag? = when (val now = phase) {
        is EditorPhase.Resizing -> Drag.Resize(now.edge).takeIf { now.id == id }
        is EditorPhase.Carrying -> Drag.Move.takeIf { !now.across && holds(id) }
        EditorPhase.Idle, is EditorPhase.Pressing -> null
    }

    val touches = mutableMapOf<PointerId, Offset>()

    override val follows: PointerId? get() = held?.grip?.by

    fun press(source: DragSource, at: Offset, by: PointerId, start: PhaseEvent) =
        take(by, PhaseEvent.Down(source, at, host.resting())).also { if (it) step(start) }

    private fun take(by: PointerId, start: PhaseEvent): Boolean {
        if (held != null) return false
        held = Held(EditorPhase.Idle.on(start), Grip(by, touches[by]))
        return true
    }

    fun step(event: PhaseEvent) {
        val now = held ?: return
        val next = now.phase.on(event)
        if (next === now.phase) return
        held = if (next == EditorPhase.Idle) null else Held(next, now.grip)
    }

    fun follow(at: Offset?) {
        val grip = held?.grip ?: return
        grip.at = at
        if (at == null) return
        grip.last = at
        moveLift(at)
    }

    private fun end(event: PhaseEvent, how: HoldEnd) {
        val hold = phase.hold ?: return
        step(event)
        if (held == null) host.holdEnded(hold, how)
    }

    override fun move(id: String, from: GridKind, by: PointerId, letGo: () -> Unit) =
        press(DragSource.Placed(from, id), touches[by] ?: Offset.Zero, by, PhaseEvent.DragStart).also {
            if (it) {
                held?.grip?.letGo = letGo
                selection.activate(from)
            }
        }

    override fun resize(id: String, edge: TileEdge, by: PointerId, letGo: () -> Unit) =
        take(by, PhaseEvent.ResizeStart(id, edge, host.resting())).also { if (it) held?.grip?.letGo = letGo }

    override fun end(id: String, released: Boolean): Boolean {
        val resizing = (phase as? EditorPhase.Resizing)?.id == id
        if (!resizing && (!holds(id) || across != null)) return false
        val lands = released && (resizing || !releasedOverSheet())
        end(if (resizing) PhaseEvent.ResizeEnd else PhaseEvent.Up, if (released) HoldEnd.Kept else HoldEnd.Restored)
        return lands
    }

    fun over(grid: GridKind, place: Place?, plan: DropPlan?, made: Layout) {
        val now = phase as? EditorPhase.Carrying ?: return
        when {
            place != null -> step(PhaseEvent.Over(Target(grid, place.col to place.row, plan, made)))
            now.target?.grid == grid -> step(PhaseEvent.Over(null))
        }
    }

    private fun planned(source: DragSource, target: Target, base: Layout) = if (target.made === base) target.plan else host.replan(source, target, fetch)

    fun overSheet(at: Offset) = host.sheetTop()?.let { at.y >= it } == true

    private fun releasedOverSheet() = held?.grip?.last?.let(::overSheet) == true

    private fun gridAt(at: Offset): GridKind? = if (overSheet(at)) null else gridFrames.entries.firstOrNull { at in it.value.visible }?.key

    private val overGrid = derivedStateOf { pointer.value?.takeIf { lifting }?.let(::gridAt) }

    val fetchOver: GridKind? get() = overGrid.value

    var cellPx = 0f
    var gapPx = 0f
    var overhangPx = 0f

    private fun sized(carry: CarryFlight) = carry.also {
        it.cellPx = cellPx
        it.gapPx = gapPx
    }

    private fun cellRect(grid: Rect, place: Place): Rect {
        val step = cellPx + gapPx
        fun span(n: Int) = (cellPx * n + gapPx * (n - 1)).roundToInt().toFloat()
        val left = grid.left + (place.col * step).roundToInt()
        val top = grid.top + overhangPx.roundToInt() + (place.row * step).roundToInt()
        return Rect(Offset(left, top), Size(span(place.cols), span(place.rows)))
    }

    private fun copyRect(widget: Widget, over: GridKind, finger: Offset): Rect? {
        val grid = gridFrames[over]?.laid ?: return null
        val place = widget.gridPlace.let { it.copy(rows = it.rows.coerceAtMost(over.rows)) }
        val topLeft = grid.topLeft + Offset(0f, overhangPx.roundToInt().toFloat())
        val at = topLeft + place.carriedTo(finger - topLeft, over.rows, cellPx + gapPx, cellPx).topLeft.round().toOffset()
        val size = cellRect(grid, place).size
        return Rect(at - (size * (LIFT_SCALE - 1f)).center, size * LIFT_SCALE)
    }

    private fun cellOf(grid: GridKind, place: Place) = FlightOrigin { gridFrames[grid]?.let { cellRect(it.laid, place) } }

    private fun fly(widget: Widget, from: Rect, grid: GridKind) {
        val leg = CarryLeg.ToCell(grid to widget.id, from, raised = 0f, cellOf(grid, widget.gridPlace))
        flights += sized(CarryFlight(widget, ValueShape.FILL, CENTER, { null }, from.center, scope, leg))
    }

    private fun CarryFlight.sentBack() {
        sendBack()
        flights += this
    }

    fun flown(carry: CarryFlight) {
        flights.remove(carry)
    }

    fun moveLift(at: Offset) {
        if (!lifting) return
        fetch?.finger = at
        step(PhaseEvent.Move(at))
    }

    fun lift(haptics: Haptics) = TileLift(
        start = { widget, shape, from, at, by, commit ->
            val addition = Addition(widget.kind, widget.source, widget.label, open = false, shape = shape)
            val variant = TileVariant(widget.forms.firstOrNull(), widget.gridPlace.size, widget.source)
            val taken = press(DragSource.Catalog(addition, variant, widget.id), at, by, PhaseEvent.LongPress)
            val thumbnail = from.rect()
            if (taken && thumbnail != null) {
                val grab = Offset((at.x - thumbnail.left) / thumbnail.width, (at.y - thumbnail.top) / thumbnail.height)
                held?.grip?.lift = Lifted(sized(CarryFlight(widget, shape, grab, from, at, scope)), commit)
                haptics.play(Haptic.TILE_LIFTED)
            }
        },
        held = { slot -> fetch?.widget?.id == slot || fliesHome(slot) },
        onCard = ::copyOnCard,
    )

    private fun fliesHome(slot: String) = flights.any { it.returning && it.widget.id == slot }

    private fun copyOnCard(slot: String): Boolean? = when {
        fliesHome(slot) -> false
        fetchOver != null -> true
        pointer.value?.let(host::overGallery) == true -> false
        else -> null
    }

    fun cancel(at: Offset?, base: Layout, haptics: Haptics) {
        when {
            lifting -> cancelLift()
            dragging -> cancelDrag(at, base, haptics)
        }
    }

    private fun cancelLift() {
        fetch?.sentBack()
        end(PhaseEvent.Cancel, HoldEnd.Restored)
    }

    fun back(base: Layout, haptics: Haptics) {
        if (dragging && across == null) haptics.play(Haptic.DROP_REFUSED)
        cancel(pointer.value, base, haptics)
    }

    fun release(at: Offset?, base: Layout, haptics: Haptics, onEdit: (EditorEdit) -> Unit) {
        if (lifting) releaseLift(at, base, haptics) else releaseCarry(at, base, haptics, onEdit)
    }

    private fun releaseLift(at: Offset?, base: Layout, haptics: Haptics) {
        val now = phase as? EditorPhase.Carrying
        val source = now?.source as? DragSource.Catalog
        val lifted = fetch
        val commit = held?.grip?.lift?.commit
        if (now == null || source == null || lifted == null) return end(PhaseEvent.Cancel, HoldEnd.Restored)
        val over = at?.let(::gridAt)
        val target = now.target?.takeIf { it.grid == over }
        val plan = target?.let { planned(source, it, base) }
        if (target == null || plan == null || at == null) {
            if (over != null) haptics.play(Haptic.DROP_REFUSED)
            lifted.sentBack()
            return end(PhaseEvent.Up, HoldEnd.Restored)
        }
        commit?.invoke(TileDrop(target.grid, target.cell.first, target.cell.second, lifted.widget.id))
        plan.layout.widgets(plan.grid).firstOrNull { it.id == plan.id }?.let {
            lifted.landOn(plan.grid to plan.id, cellOf(plan.grid, it.gridPlace))
            flights += lifted
        }
        haptics.play(Haptic.DROPPED)
        end(PhaseEvent.Up, HoldEnd.Dropped)
    }

    private fun releaseCarry(at: Offset?, base: Layout, haptics: Haptics, onEdit: (EditorEdit) -> Unit) {
        val source = across ?: return
        val target = (phase as EditorPhase.Carrying).target?.takeIf { it.grid == selection.tab }
        end(PhaseEvent.Up, HoldEnd.Kept)
        val plan = target?.let { planned(source, it, base) } ?: return refuse(source, at, base, haptics)
        onEdit(EditorEdit.Tiles(base, plan.layout, PushOutOffer(PushedOut(0, PlacedChange.MOVED))))
        val landed = plan.layout.widgets(plan.grid).first { it.id == source.id }
        val crossed = base.widgets(plan.grid).associateBy { it.id }.takeIf { source.from != plan.grid }.orEmpty()
        val into = gridFrames[plan.grid]?.laid
        at?.let { copyRect(landed, plan.grid, it) }?.let { fly(landed, it, plan.grid) }
        if (into != null) {
            plan.layout.widgets(source.from).forEach { w ->
                val old = crossed[w.id] ?: return@forEach
                fly(w, cellRect(into, old.gridPlace), source.from)
            }
        }
        selection.select(landed.id)
        haptics.play(Haptic.DROPPED)
    }

    private fun refuse(source: DragSource.Placed, at: Offset?, base: Layout, haptics: Haptics) {
        val over = selection.tab
        selection.activate(source.from)
        val widget = base.widgets(source.from).firstOrNull { it.id == source.id }
        if (widget != null && at != null) copyRect(widget, over, at)?.let { fly(widget, it, source.from) }
        haptics.play(Haptic.DROP_REFUSED)
    }

    suspend fun carryAcrossOnHover(haptics: Haptics) {
        snapshotFlow {
            pointer.value
                ?.takeIf { reordering }
                ?.let(::gridAt)?.takeIf { it != selection.tab }
        }.collectLatest { over ->
            if (over == null) return@collectLatest
            step(PhaseEvent.Crossed)
            selection.activate(over)
            haptics.play(Haptic.TILE_CARRIED)
        }
    }

    private fun cancelDrag(at: Offset?, base: Layout, haptics: Haptics) {
        val crossed = across
        held?.grip?.letGo?.invoke()
        end(PhaseEvent.Cancel, HoldEnd.Restored)
        if (crossed != null) refuse(crossed, at, base, haptics)
    }
}

internal class SheetHold(
    val stop: SheetStop?,
    val anchors: SheetAnchors,
    val peek: Float,
    val pan: Float,
    val carry: Float? = null,
    val shown: Boolean = stop != null,
) {
    val height: Float? get() = carry ?: stop?.let(anchors::height)

    fun lowered(to: Float) = if (carry != null) this else SheetHold(stop, anchors, peek, pan, to, shown)
}

internal enum class HoldEnd { Kept, Restored, Dropped }

internal class Target(val grid: GridKind, val cell: Pair<Int, Int>, val plan: DropPlan?, val made: Layout? = null)

internal sealed interface EditorPhase {
    data object Idle : EditorPhase

    class Pressing(val source: DragSource, val at: Offset, val held: SheetHold) : EditorPhase

    class Carrying(val source: DragSource, val pointer: Offset, val target: Target?, val held: SheetHold, val across: Boolean = false) : EditorPhase

    class Resizing(val id: String, val edge: TileEdge, val held: SheetHold) : EditorPhase
}

internal val EditorPhase.hold: SheetHold?
    get() = when (this) {
        EditorPhase.Idle -> null
        is EditorPhase.Pressing -> held
        is EditorPhase.Carrying -> held
        is EditorPhase.Resizing -> held
    }

internal val EditorPhase.source: DragSource?
    get() = when (this) {
        is EditorPhase.Pressing -> source
        is EditorPhase.Carrying -> source
        EditorPhase.Idle, is EditorPhase.Resizing -> null
    }

internal sealed interface PhaseEvent {
    class Down(val source: DragSource, val at: Offset, val held: SheetHold) : PhaseEvent

    data object LongPress : PhaseEvent

    data object DragStart : PhaseEvent

    class Move(val at: Offset) : PhaseEvent

    class Over(val target: Target?) : PhaseEvent

    data object Crossed : PhaseEvent

    class NearSheet(val carryHeight: Float) : PhaseEvent

    data object Up : PhaseEvent

    data object Cancel : PhaseEvent

    class ResizeStart(val id: String, val edge: TileEdge, val held: SheetHold) : PhaseEvent

    data object ResizeEnd : PhaseEvent
}

internal fun EditorPhase.on(event: PhaseEvent): EditorPhase = when (event) {
    PhaseEvent.Cancel -> EditorPhase.Idle
    is PhaseEvent.Down -> pressed(event)
    is PhaseEvent.ResizeStart -> resizeStarted(event)
    PhaseEvent.ResizeEnd -> resizeEnded()
    PhaseEvent.Up -> released()
    PhaseEvent.LongPress, PhaseEvent.DragStart -> carried()
    is PhaseEvent.Move -> moved(event)
    is PhaseEvent.Over -> over(event)
    PhaseEvent.Crossed -> crossed()
    is PhaseEvent.NearSheet -> nearSheet(event)
}

private fun EditorPhase.pressed(event: PhaseEvent.Down) = if (this == EditorPhase.Idle) EditorPhase.Pressing(event.source, event.at, event.held) else this

private fun EditorPhase.resizeStarted(event: PhaseEvent.ResizeStart) = if (this ==
    EditorPhase.Idle
) {
    EditorPhase.Resizing(event.id, event.edge, event.held)
} else {
    this
}

private fun EditorPhase.resizeEnded() = if (this is EditorPhase.Resizing) EditorPhase.Idle else this

private fun EditorPhase.released() = if (this is EditorPhase.Pressing || this is EditorPhase.Carrying) EditorPhase.Idle else this

private fun EditorPhase.carried() = if (this is EditorPhase.Pressing) EditorPhase.Carrying(source, at, null, held) else this

private fun EditorPhase.moved(event: PhaseEvent.Move) = when (this) {
    is EditorPhase.Pressing -> EditorPhase.Pressing(source, event.at, held)
    is EditorPhase.Carrying -> EditorPhase.Carrying(source, event.at, target, held, across)
    is EditorPhase.Resizing, EditorPhase.Idle -> this
}

private fun EditorPhase.over(event: PhaseEvent.Over) =
    if (this is EditorPhase.Carrying) EditorPhase.Carrying(source, pointer, event.target, held, across) else this

private fun EditorPhase.crossed() =
    if (this is EditorPhase.Carrying && source is DragSource.Placed && !across) EditorPhase.Carrying(source, pointer, target, held, across = true) else this

private fun EditorPhase.nearSheet(event: PhaseEvent.NearSheet) = when (this) {
    is EditorPhase.Carrying -> EditorPhase.Carrying(source, pointer, target, held.lowered(event.carryHeight), across)
    is EditorPhase.Resizing -> EditorPhase.Resizing(id, edge, held.lowered(event.carryHeight))
    is EditorPhase.Pressing, EditorPhase.Idle -> this
}

const val LIFTED_TILE_TAG = "lifted_tile"
internal const val LIFT_SCALE = 1.03f

internal typealias FaceSlot = Pair<GridKind, String>
internal typealias TileFaces = SnapshotStateMap<FaceSlot, GraphicsLayer>

internal sealed interface CarryLeg {
    data object Held : CarryLeg

    data object Returning : CarryLeg

    class ToCell(val slot: FaceSlot, val from: Rect, val raised: Float, val cell: FlightOrigin) : CarryLeg
}

@Stable
internal class CarryFlight(
    val widget: Widget,
    val shape: ValueShape,
    val grab: Offset,
    private val thumbnail: FlightOrigin,
    finger: Offset,
    scope: CoroutineScope,
    leg: CarryLeg = CarryLeg.Held,
) {
    var finger by mutableStateOf(finger)
    var leg by mutableStateOf(leg)
        private set
    val offered = leg == CarryLeg.Held
    val flight = Flight(scope, Motion.panel(Motion.RestFraction), initial = if (offered) 0f else 1f)
    val landing get() = leg as? CarryLeg.ToCell
    val returning get() = leg == CarryLeg.Returning
    private val offer = Settle(if (offered) 1f else 0f, scope, Motion.panel(Motion.RestFraction))
    val offerShown get() = offer.value
    val raised get() = flight.p * (landing?.raised ?: 1f)

    var cellPx = 0f
    var gapPx = 0f

    private var lastOrigin: Rect? = null

    private val origin = FlightOrigin {
        (landing?.cell ?: thumbnail).rect()?.takeIf { !it.isEmpty }?.also { lastOrigin = it } ?: lastOrigin
    }

    fun rect() = flight.place(origin, landing?.from ?: held(), Rect.Zero)

    fun landOn(slot: FaceSlot, cell: FlightOrigin) {
        leg = CarryLeg.ToCell(slot, rect(), flight.p, cell)
        flight.follow(1f)
    }

    fun sendBack() {
        leg = CarryLeg.Returning
    }

    suspend fun dissolveOffer() {
        if (offer.target != 0f) offer.settle(0f)
        offer.await()
    }

    fun span(n: Int) = cellPx * n + gapPx * (n - 1)

    fun size(place: Place) = Size(span(place.cols), span(place.rows))

    fun topLeft(at: Offset) = at - Offset(grab.x * span(widget.gridPlace.cols), grab.y * span(widget.gridPlace.rows))

    fun center(at: Offset) = landing(at, widget.gridPlace)

    fun landing(at: Offset, place: Place) = topLeft(at) + size(place).center

    private fun held(): Rect {
        val size = size(widget.gridPlace) * LIFT_SCALE
        return Rect(finger - Offset(grab.x * size.width, grab.y * size.height), size)
    }
}
