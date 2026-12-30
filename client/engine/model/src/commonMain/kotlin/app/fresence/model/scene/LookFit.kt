package app.fresence.model.scene

import app.fresence.model.DeviceId
import app.fresence.model.ElementId
import app.fresence.model.toInstant
import fresence.content.v1.Card
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.LookRows
import fresence.content.v1.Scene
import fresence.content.v1.SceneDrawing
import fresence.content.v1.Widget
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** How long a look stays while its values differ from the readings, so that a change shows as a new drawing. */
val LOOK_GRACE: Duration = 2.minutes

private typealias DeviceElements = Map<DeviceId, Map<ElementId, Element>>

private fun DeviceElements.of(ref: ElementRef): Element? = this[DeviceId(ref.device)]?.get(ElementId(ref.element))

private val Widget.lookRef: ElementRef? get() = drawn?.ref?.takeIf { hasLook }

/** One way in which a drawing of a look differs from the tile it is on. */
sealed interface LookLapse

/** The values a drawing of a look was made from. */
data class LookValues(val device: DeviceId, val element: ElementId, val values: Long) : LookLapse

/** A drawing made with the label and colour `drawn`, on a tile that has `worn`. */
data class LookDress(val device: DeviceId, val element: ElementId, val drawn: TileDress, val worn: TileDress) : LookLapse

private fun ElementRef.valuesOf(look: LookRows) = LookValues(DeviceId(device), ElementId(element), look.values)

private fun Widget.dressUnder(ref: ElementRef, look: LookRows) = LookDress(DeviceId(ref.device), ElementId(ref.element), look.dress, dress)

/**
 * The drawing to show instead of the built-in tile, null for the built-in tile. `rows` name the devices this viewer would
 * show: a drawing of another device is no look of the tile, from the first moment on. Only `behind`, from [LookLag], judges
 * the values, the label and the colour: a viewer whose clock is off would call a device off, and drop the look, at another
 * moment than the others.
 */
fun Widget.lookScene(rows: List<ElementRef>?, elements: Map<DeviceId, Map<ElementId, Element>>, now: Instant, behind: Set<LookLapse>): Scene? {
    val drawing = lookRef?.let(elements::of)?.scene?.drawingFor(TileSize(place?.cols ?: 1, place?.rows ?: 1)) ?: return null
    return drawing.scene.takeIf { drawing in fittingDrawings(rows, elements, now, behind) }
}

/** The drawings of a look at every size that [lookScene] would show, for a place that picks a size of its own. */
fun Widget.lookScenes(rows: List<ElementRef>?, elements: Map<DeviceId, Map<ElementId, Element>>, now: Instant, behind: Set<LookLapse>): List<Scene> =
    fittingDrawings(rows, elements, now, behind).mapNotNull { it.scene }

private fun Widget.fittingDrawings(rows: List<ElementRef>?, elements: DeviceElements, now: Instant, behind: Set<LookLapse>): List<SceneDrawing> {
    val ref = lookRef ?: return emptyList()
    val held = lookRows(rows ?: return emptyList(), now, elements::of) ?: return emptyList()
    return elements.of(ref)?.scene?.drawings.orEmpty().filter { drawing ->
        val look = drawing.look
        look?.refs == held.refs && ref.valuesOf(look) !in behind && dressUnder(ref, look) !in behind
    }
}

/** Whether a drawing of any look on the card has arrived. */
fun Card.holdsLook(elements: Map<DeviceId, Map<ElementId, Element>>): Boolean = widgets.any { widget -> widget.lookRef?.let(elements::of)?.scene != null }

/** Since when the drawings on a card differ from its readings and its tiles; `nextAt` is when that can change with no new element. */
data class LookLag(val since: Map<LookLapse, Instant> = emptyMap(), val nextAt: Instant? = null) {
    fun behind(now: Instant): Set<LookLapse> = since.filterValues { now - it >= LOOK_GRACE }.keys
}

/**
 * The lag at `now` after `before`. A difference counts from the moment it is first seen here. With no `before`, after a
 * start, it counts from the newest reading, else a process that lives for less than [LOOK_GRACE] would never see it end;
 * nothing tells how old another label or colour is, so the grace of that one is over.
 */
fun lookLag(before: LookLag?, card: Card, elements: Map<DeviceId, Map<ElementId, Element>>, now: Instant): LookLag {
    val since = mutableMapOf<LookLapse, Instant>()
    val dresses = card.otherDresses(elements)
    dresses.associateWithTo(since) { before?.replacedBy(it, dresses) ?: before.sinceOf(it, now, atStart = now - LOOK_GRACE) }
    val moments = mutableListOf<Instant>()
    for (widget in card.widgets) {
        val ref = widget.lookRef ?: continue
        for (drawing in widget.coveredDrawings(elements)) {
            val look = drawing.look ?: continue
            val drawnFrom = look.refs
            val held = lookRows(drawnFrom, now, elements::of) ?: continue
            val changes = drawnFrom.mapNotNull(elements::of).flatMap { it.changes() }
            moments += changes
            val values = ref.valuesOf(look).takeIf { it.values != held.values } ?: continue
            since[values] = before.sinceOf(values, now, atStart = changes.lastBy(now))
        }
    }
    moments += since.values.map { it + LOOK_GRACE }
    return LookLag(since, moments.filter { it > now }.minOrNull())
}

private fun LookLag?.sinceOf(lapse: LookLapse, now: Instant, atStart: Instant): Instant = if (this == null) atStart else since[lapse] ?: now

/** Since when a tile differs from its drawing that has got one more label or colour. */
private fun LookLag.replacedBy(next: LookDress, shown: List<LookDress>): Instant? {
    if (next in since) return null
    return since.filterKeys { it is LookDress && it !in shown && it.copy(worn = next.worn) == next }.values.minOrNull()
}

private val Card.widgets: List<Widget> get() = layout?.let { it.row + it.detail }.orEmpty()

private fun Card.otherDresses(elements: DeviceElements): List<LookDress> = widgets.flatMap { widget ->
    widget.coveredDrawings(elements).mapNotNull { drawing ->
        val look = drawing.look ?: return@mapNotNull null
        widget.lookRef?.let { widget.dressUnder(it, look) }?.takeIf { it.drawn != it.worn }
    }
}

private fun Widget.coveredDrawings(elements: DeviceElements): List<SceneDrawing> {
    val rows = lookRefs ?: return emptyList()
    return lookRef?.let(elements::of)?.scene?.drawings.orEmpty().filter { rows.covers(it.look?.refs) }
}

private fun List<Instant>.lastBy(now: Instant): Instant = filter { it <= now }.maxOrNull() ?: now

private fun Element.changes(): List<Instant> {
    val observed = observed_at?.toInstant() ?: return emptyList()
    return turns + observed
}
