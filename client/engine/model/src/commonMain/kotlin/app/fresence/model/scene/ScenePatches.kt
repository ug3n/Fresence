package app.fresence.model.scene

import fresence.content.v1.Scene
import fresence.content.v1.SceneBack
import fresence.content.v1.SceneChange
import fresence.content.v1.SceneDrawing
import fresence.content.v1.SceneNode
import fresence.content.v1.ScenePatch
import fresence.content.v1.Tap

/** The changes from `full` to `next`, without the header; null when only a full drawing can say them. */
fun sceneDiff(full: Scene, next: Scene): ScenePatch? {
    if (full == next) return ScenePatch()
    if (full.version != next.version || full.width != next.width || full.height != next.height) return null
    if (!full.nodes.named() || !next.nodes.named()) return null
    val before = full.nodes.associateBy { it.id }
    val order = full.nodes.withIndex().associate { (i, node) -> node.id to i }
    val staying = longestRising(next.nodes.filter { before[it.id] == it }.map { it.id to order.getValue(it.id) })
    val kept = next.nodes.mapTo(HashSet()) { it.id }
    return ScenePatch(
        plate = next.plate.takeIf { it != full.plate },
        tap = if (next.tap == full.tap) null else next.tap ?: Tap(),
        back = if (next.back == full.back) null else next.back ?: SceneBack(),
        removed = full.nodes.map { it.id }.filterNot { it in kept },
        nodes = next.nodes.mapIndexedNotNull { i, node ->
            if (node.id in staying) null else SceneChange(after = if (i == 0) "" else next.nodes[i - 1].id, node = node)
        },
    )
}

fun scenePatched(full: Scene, patch: ScenePatch): Scene {
    val gone = patch.removed.toHashSet()
    patch.nodes.forEach { change -> change.node?.let { gone += it.id } }
    val nodes = full.nodes.filterNot { it.id in gone }.toMutableList()
    for (change in patch.nodes) {
        val node = change.node ?: continue
        val before = nodes.indexOfFirst { it.id == change.after }
        val at = when {
            change.after.isEmpty() -> 0
            before < 0 -> nodes.size
            else -> before + 1
        }
        nodes.add(at, node)
    }
    return full.copy(
        plate = patch.plate ?: full.plate,
        nodes = nodes,
        tap = if (patch.tap == null) full.tap else patch.tap.takeUnless { it == Tap() },
        back = if (patch.back == null) full.back else patch.back.takeUnless { it == SceneBack() },
    )
}

/** The drawing as `patch` leaves it, or as it is when the patch was made against another one. */
fun SceneDrawing.patchedBy(patch: ScenePatch?): SceneDrawing {
    val full = scene
    if (full == null || patch == null || patch.tile != tile || patch.cols != cols || patch.rows != rows || patch.rev != rev) return this
    return copy(
        scene = scenePatched(full, patch),
        observed_at = patch.observed_at ?: observed_at,
        state = patch.state,
        look = patch.look,
        valid_until = patch.valid_until,
    )
}

private fun List<SceneNode>.named(): Boolean = all { it.id.isNotEmpty() } && distinctBy { it.id }.size == size

private fun longestRising(held: List<Pair<String, Int>>): Set<String> {
    val ends = mutableListOf<Int>()
    val previous = IntArray(held.size) { -1 }
    held.forEachIndexed { i, (_, position) ->
        var low = 0
        var high = ends.size
        while (low < high) {
            val middle = (low + high) / 2
            if (held[ends[middle]].second < position) low = middle + 1 else high = middle
        }
        if (low > 0) previous[i] = ends[low - 1]
        if (low == ends.size) ends.add(i) else ends[low] = i
    }
    return generateSequence(ends.lastOrNull()) { previous[it].takeIf { at -> at >= 0 } }.mapTo(HashSet()) { held[it].first }
}
