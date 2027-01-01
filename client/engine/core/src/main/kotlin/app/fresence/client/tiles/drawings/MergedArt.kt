package app.fresence.client.tiles.drawings

import app.fresence.model.factsAt
import app.fresence.model.scene.scenePatched
import fresence.content.v1.CanvasClip
import fresence.content.v1.CanvasOp
import fresence.content.v1.FactSet
import fresence.content.v1.GlyphSet
import fresence.content.v1.Scene
import fresence.content.v1.SceneNode
import fresence.content.v1.ScenePatch
import fresence.content.v1.TileArt
import fresence.content.v1.TileSize as ArtSize

/** The sizes of one tile as one art. An op names its outline by the place in the pool, so the pools are joined and the ops renumbered. */
internal fun merged(arts: List<TileArt>): TileArt {
    val outlines = arts.flatMap { it.outlines }.distinct()
    val glyphs = mutableListOf<GlyphSet>()
    val sizes = arts.flatMap { art ->
        val places = art.outlines.map(outlines::indexOf)
        val names = art.glyphs.associate { set -> set.name to glyphs.named(set.copy(glyphs = set.glyphs.map { it.copy(ops = it.ops.moved(places)) })) }
        art.sizes.map { size -> size.copy(scene = size.scene?.moved(places, names)) }
    }
    val said = arts.firstOrNull { it.facts.isNotEmpty() }
    return TileArt(
        sizes = sizes,
        outlines = outlines,
        glyphs = glyphs,
        pictures = arts.flatMap { it.pictures }.distinct(),
        facts = said?.facts.orEmpty(),
        fact_sets = said?.fact_sets.orEmpty(),
    )
}

private fun MutableList<GlyphSet>.named(set: GlyphSet): String {
    val free = generateSequence(0) { it + 1 }.map { if (it == 0) set.name else "${set.name}~$it" }
    val name = free.first { candidate -> none { it.name == candidate && it != set.copy(name = candidate) } }
    if (none { it.name == name }) add(set.copy(name = name))
    return name
}

/** The scene from `start` on; it names the outlines of the whole art. */
internal fun ArtSize.sceneAt(start: Int): Scene {
    val first = checkNotNull(scene)
    val step = later.getOrNull(start - 1) ?: return first
    return scenePatched(first, ScenePatch(plate = step.plate, removed = step.removed, nodes = step.nodes, tap = step.tap, back = step.back))
}

/** What is shown from `start` on as an art of its own, with only the outlines it names, in the order it names them. */
internal fun TileArt.shownAt(start: Int): TileArt {
    val used = mutableListOf<Int>()
    val places = object : AbstractList<Int>() {
        override val size get() = outlines.size

        override fun get(index: Int): Int {
            if (index !in used) used += index
            return used.indexOf(index)
        }
    }
    val alone = sizes.map { size -> size.copy(scene = size.sceneAt(start).moved(places, emptyMap()), later = emptyList()) }
    return copy(
        sizes = alone,
        outlines = used.map(outlines::get),
        facts = facts.map { it.copy(at = null) },
        fact_sets = if (facts.isEmpty()) emptyList() else listOf(FactSet(factsAt(start))),
    )
}

private fun Scene.moved(places: List<Int>, names: Map<String, String>): Scene = copy(
    nodes = nodes.map { it.moved(places, names) },
    back = back?.let { back -> back.copy(nodes = back.nodes.map { it.moved(places, names) }) },
)

private fun SceneNode.moved(places: List<Int>, names: Map<String, String>): SceneNode = copy(
    canvas = canvas?.let { it.copy(ops = it.ops.moved(places)) },
    text = text?.let { it.copy(glyphs = names[it.glyphs] ?: it.glyphs) },
    clip = clip?.moved(places, names),
    group = group?.let { group -> group.copy(children = group.children.map { it.moved(places, names) }) },
)

private fun List<CanvasOp>.moved(places: List<Int>): List<CanvasOp> = map { op ->
    op.copy(
        group = op.group?.let { it.copy(clip = it.clip?.moved(places), ops = it.ops.moved(places)) },
        layer = op.layer?.let { it.copy(clip = it.clip?.moved(places), ops = it.ops.moved(places)) },
        mask = op.mask?.let { it.copy(content = it.content.moved(places), mask = it.mask.moved(places)) },
        fill = op.fill?.let { it.copy(outline = places[it.outline]) },
        stroke = op.stroke?.let { it.copy(outline = places[it.outline]) },
        ribbon = op.ribbon?.let { it.copy(outline = places[it.outline]) },
        shade = op.shade?.let { it.copy(outline = places[it.outline]) },
        text = op.text?.let { text -> text.copy(path = text.path?.let { it.copy(outline = places[it.outline]) }) },
    )
}

private fun CanvasClip.moved(places: List<Int>): CanvasClip = copy(outline = places[outline])
