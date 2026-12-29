package app.fresence.client.delivery.publish

import app.fresence.client.collect.Placement
import app.fresence.client.crypto.wireOf
import app.fresence.model.RoomId
import app.fresence.model.scene.TileSize
import app.fresence.model.scene.patchedBy
import app.fresence.model.scene.sceneDiff
import fresence.content.v1.Content
import fresence.content.v1.ElementRef
import fresence.content.v1.LookRows
import fresence.content.v1.Scene
import fresence.content.v1.SceneDrawing
import fresence.content.v1.ScenePatch
import fresence.content.v1.Tombstone
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

internal data class Drawn(val scene: Scene, val at: Instant, val state: Long = 0, val look: LookRows? = null) {
    fun drawing(slot: SceneSlot) =
        SceneDrawing(tile = slot.tile, scene = scene, observed_at = wireOf(at), cols = slot.size.cols, rows = slot.size.rows, state = state, look = look)

    fun shows(scene: Scene?, look: LookRows?) = this.scene == scene && this.look == look
}

internal class Drawing(val at: Instant, val state: Long, val look: LookRows?)

internal fun Map<TileSize, Drawn>.shows(sizes: Map<TileSize, Scene>, look: LookRows?) =
    keys == sizes.keys && all { (size, drawn) -> drawn.shows(sizes[size], look) }

/** A size that shows the same keeps its time. */
internal fun Map<TileSize, Drawn>.redrawn(sizes: Map<TileSize, Scene>, now: Drawing): Map<TileSize, Drawn> = sizes.mapValues { (size, scene) ->
    this[size]?.takeIf { it.shows(scene, now.look) }?.copy(state = now.state) ?: Drawn(scene, now.at, now.state, now.look)
}

internal val Content.look: LookRows? get() = scene?.look ?: scene_patch?.look

internal data class SceneSlot(val tile: String, val size: TileSize)

// The two objects of a slot; `logged` says the full drawing is in the room's log and no write of it waits to leave.
internal data class HeldScene(val full: SceneDrawing? = null, val patch: ScenePatch? = null, val logged: Boolean = false) {
    val drawing: SceneDrawing? get() = full?.patchedBy(patch)
}

internal class SceneWrite(val room: RoomId, val content: Content, val charged: SceneSlot? = null)

// What one slot of one room may cost: BURST writes at once, then one per REFILL. Times are of one monotonic clock.
internal class SceneBudget {
    private val spentUntil = HashMap<Pair<RoomId, SceneSlot>, Duration>()

    fun readyAt(room: RoomId, slot: SceneSlot): Duration = (spentUntil[room to slot] ?: Duration.ZERO) - REFILL * (BURST - 1)

    fun spend(room: RoomId, slot: SceneSlot, now: Duration) {
        spentUntil[room to slot] = maxOf(spentUntil[room to slot] ?: now, now) + REFILL
    }

    private companion object {
        const val BURST = 10
        val REFILL = 1.minutes
    }
}

// The scene writes of one pass: `wanted` names the sizes each room's card has each tile at, `held` what its objects hold.
// A changed scene or a forced room is written, as a patch against a logged full drawing when that is small enough. A size
// is withdrawn when the room may no longer see the tile or this run no longer draws it; one that only left the card stays
// until every size the card has now is there to replace it. A write that `allowed` refuses waits for a later pass; a forced
// room and a withdrawal ask nothing.
internal fun planScenes(
    drawn: Map<String, Map<TileSize, Drawn>>,
    wanted: Map<RoomId, Map<String, Set<Placement>>>,
    held: Map<RoomId, Map<SceneSlot, HeldScene>>,
    others: Map<RoomId, List<Map<SceneSlot, SceneDrawing>>> = emptyMap(),
    forced: Set<RoomId> = emptySet(),
    allowed: (RoomId, SceneSlot) -> Boolean = { _, _ -> true },
    rev: () -> Long = Random.Default::nextLong,
    roomDrawn: Map<RoomId, Map<String, Map<TileSize, Drawn>>> = emptyMap(),
): List<SceneWrite> = held.flatMap { (room, objects) ->
    val tiles = wanted[room].orEmpty()
    val here = (drawn + roomDrawn[room].orEmpty()).mapValues { (tile, sizes) -> sizes.filterValues { tiles[tile].drawnFrom(it.look) } }
    val slots = tiles.keys.sorted().flatMap { tile ->
        tiles.getValue(tile).map { it.size }.distinct().sortedWith(compareBy({ it.cols }, { it.rows })).map { SceneSlot(tile, it) }
    }
    val covered = tiles.filter { (tile, placed) ->
        placed.all { it.rows == null } &&
            coveredByAnotherDevice(tile, placed.sizesFor(null), here[tile].orEmpty(), objects, others[room].orEmpty())
    }.keys
    val written = slots.mapNotNull { slot ->
        val next = here[slot.tile]?.get(slot.size)?.takeIf { Placement(slot.size, it.look?.refs) in tiles.getValue(slot.tile) } ?: return@mapNotNull null
        val there = objects[slot]
        if (room !in forced) {
            if (slot.tile in covered || there?.drawing?.let { next.shows(it.scene, it.look) } == true || !allowed(room, slot)) return@mapNotNull null
        }
        val patch = there?.takeIf { it.logged && room !in forced }?.full?.let { patchOf(it, next) }
        slot to if (patch != null) Content(scene_patch = patch) else Content(scene = next.drawing(slot).copy(rev = rev()))
    }
    val replaced = written.mapTo(HashSet()) { it.first }
    val elsewhere = if (room in forced) emptyList() else slots.filter { it.tile in covered }
    val complete = objects.filterValues { it.full != null }.keys + replaced + elsewhere
    val withdrawn = (objects.keys - replaced).filter { slot ->
        val sizes = tiles[slot.tile].orEmpty().sizesFor(objects.getValue(slot).drawing?.look?.refs)
        withdraws(slot, sizes, here[slot.tile], complete)
    }
    written.map { (slot, content) -> SceneWrite(room, content, slot.takeIf { room !in forced }) } +
        withdrawn.flatMap { slot -> withdrawals(slot, objects.getValue(slot)).map { SceneWrite(room, it) } }
}

/** Whether a tile placed here may show a drawing made from `look`: a room never gets one made from other rows than its own. */
internal fun Set<Placement>?.drawnFrom(look: LookRows?): Boolean = orEmpty().any { it.rows == look?.refs }

private fun Set<Placement>.sizesFor(rows: List<ElementRef>?): Set<TileSize> = filter { it.rows == rows }.mapTo(HashSet()) { it.size }

private fun withdraws(slot: SceneSlot, sizes: Set<TileSize>, drawings: Map<TileSize, Drawn>?, complete: Set<SceneSlot>): Boolean = when {
    sizes.isEmpty() || drawings?.isEmpty() == true -> true
    slot !in complete -> true
    slot.size in sizes -> drawings != null && slot.size !in drawings
    else -> sizes.all { SceneSlot(slot.tile, it) in complete }
}

// A viewer takes a tile from one device, the newest. So nothing is written while another device shows every wanted size
// as this run draws it and no older than what this one holds of the tile.
private fun coveredByAnotherDevice(
    tile: String,
    sizes: Set<TileSize>,
    drawn: Map<TileSize, Drawn>,
    held: Map<SceneSlot, HeldScene>,
    others: List<Map<SceneSlot, SceneDrawing>>,
): Boolean {
    val newest = held.filterKeys { it.tile == tile }.values.mapNotNull { it.drawing?.observed_at }.maxOrNull()
    return others.any { theirs ->
        sizes.all { size ->
            val drawing = theirs[SceneSlot(tile, size)] ?: return@all false
            val observed = drawing.observed_at ?: return@all false
            drawing.scene == drawn[size]?.scene && drawing.scene != null && (newest == null || observed >= newest)
        }
    }
}

// A patch over half the size of the full scene costs about as much as the drawing it saves, so the drawing is sent anew.
private fun patchOf(full: SceneDrawing, next: Drawn): ScenePatch? {
    if (full.look?.refs != next.look?.refs) return null
    val changes = sceneDiff(full.scene ?: return null, next.scene) ?: return null
    if (ScenePatch.ADAPTER.encodedSize(changes) * 2 > Scene.ADAPTER.encodedSize(next.scene)) return null
    return changes.copy(
        tile = full.tile,
        cols = full.cols,
        rows = full.rows,
        rev = full.rev,
        observed_at = wireOf(next.at),
        state = next.state,
        look = next.look,
    )
}

private fun withdrawals(slot: SceneSlot, held: HeldScene): List<Content> = listOfNotNull(
    held.full?.let { Content(scene = SceneDrawing(tile = slot.tile, cols = slot.size.cols, rows = slot.size.rows)) },
    held.patch?.let { Content(scene_patch = ScenePatch(tile = slot.tile, cols = slot.size.cols, rows = slot.size.rows)) },
).map { Content(tombstone = Tombstone(removed = it)) }
