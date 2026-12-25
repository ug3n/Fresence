package app.fresence.client.delivery.publish

import app.fresence.client.crypto.wireOf
import app.fresence.model.RoomId
import app.fresence.model.scene.TileSize
import app.fresence.model.scene.patchedBy
import app.fresence.model.scene.sceneDiff
import fresence.content.v1.Content
import fresence.content.v1.Scene
import fresence.content.v1.SceneDrawing
import fresence.content.v1.ScenePatch
import fresence.content.v1.Tombstone
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

internal data class Drawn(val scene: Scene, val at: Instant, val state: Long = 0) {
    fun drawing(slot: SceneSlot) =
        SceneDrawing(tile = slot.tile, scene = scene, observed_at = wireOf(at), cols = slot.size.cols, rows = slot.size.rows, state = state)
}

internal data class SceneSlot(val tile: String, val size: TileSize)

// The two objects of a slot; `logged` says the full drawing is in the room's log and no write of it waits to leave.
internal data class HeldScene(val full: SceneDrawing? = null, val patch: ScenePatch? = null, val logged: Boolean = false) {
    val drawing: SceneDrawing? get() = full?.patchedBy(patch)
    val shown: Scene? get() = drawing?.scene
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
    wanted: Map<RoomId, Map<String, Set<TileSize>>>,
    held: Map<RoomId, Map<SceneSlot, HeldScene>>,
    others: Map<RoomId, List<Map<SceneSlot, SceneDrawing>>> = emptyMap(),
    forced: Set<RoomId> = emptySet(),
    allowed: (RoomId, SceneSlot) -> Boolean = { _, _ -> true },
    rev: () -> Long = Random.Default::nextLong,
    roomDrawn: Map<RoomId, Map<String, Map<TileSize, Drawn>>> = emptyMap(),
): List<SceneWrite> = held.flatMap { (room, objects) ->
    val tiles = wanted[room].orEmpty()
    val here = drawn + roomDrawn[room].orEmpty()
    val slots = tiles.keys.sorted().flatMap { tile ->
        tiles.getValue(tile).sortedWith(compareBy({ it.cols }, { it.rows })).map { SceneSlot(tile, it) }
    }
    val covered = tiles.filter { (tile, sizes) -> coveredByAnotherDevice(tile, sizes, here[tile].orEmpty(), objects, others[room].orEmpty()) }.keys
    val written = slots.mapNotNull { slot ->
        val next = here[slot.tile]?.get(slot.size) ?: return@mapNotNull null
        val there = objects[slot]
        if (room !in forced) {
            if (slot.tile in covered || there?.shown == next.scene || !allowed(room, slot)) return@mapNotNull null
        }
        val patch = there?.takeIf { it.logged && room !in forced }?.full?.let { patchOf(it, next) }
        slot to if (patch != null) Content(scene_patch = patch) else Content(scene = next.drawing(slot).copy(rev = rev()))
    }
    val replaced = written.mapTo(HashSet()) { it.first }
    val elsewhere = if (room in forced) emptyList() else slots.filter { it.tile in covered }
    val complete = objects.filterValues { it.full != null }.keys + replaced + elsewhere
    val withdrawn = objects.keys.filter { withdraws(it, tiles[it.tile].orEmpty(), here[it.tile], complete) }
    written.map { (slot, content) -> SceneWrite(room, content, slot.takeIf { room !in forced }) } +
        withdrawn.flatMap { slot -> withdrawals(slot, objects.getValue(slot)).map { SceneWrite(room, it) } }
}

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
    val changes = sceneDiff(full.scene ?: return null, next.scene) ?: return null
    if (ScenePatch.ADAPTER.encodedSize(changes) * 2 > Scene.ADAPTER.encodedSize(next.scene)) return null
    return changes.copy(tile = full.tile, cols = full.cols, rows = full.rows, rev = full.rev, observed_at = wireOf(next.at), state = next.state)
}

private fun withdrawals(slot: SceneSlot, held: HeldScene): List<Content> = listOfNotNull(
    held.full?.let { Content(scene = SceneDrawing(tile = slot.tile, cols = slot.size.cols, rows = slot.size.rows)) },
    held.patch?.let { Content(scene_patch = ScenePatch(tile = slot.tile, cols = slot.size.cols, rows = slot.size.rows)) },
).map { Content(tombstone = Tombstone(removed = it)) }
