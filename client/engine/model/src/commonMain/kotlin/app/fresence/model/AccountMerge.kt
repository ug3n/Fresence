package app.fresence.model

import app.fresence.model.scene.ownTileRef
import app.fresence.model.scene.programRef
import app.fresence.model.scene.withProgramRef
import app.fresence.protocol.CARD_DETAIL_GRID_ROWS
import app.fresence.protocol.CARD_GRID_COLS
import app.fresence.protocol.CARD_ROW_GRID_ROWS
import com.squareup.wire.Instant
import com.squareup.wire.ProtoAdapter
import fresence.content.v1.AccountEntry
import fresence.content.v1.Card
import fresence.content.v1.CustomTile
import fresence.content.v1.IntegrationKey
import fresence.content.v1.Layout
import fresence.content.v1.Place
import fresence.content.v1.PrivateContent
import fresence.content.v1.RepeatsDone
import fresence.content.v1.TileGrants
import fresence.content.v1.TileSetup
import fresence.content.v1.TileVersion
import fresence.content.v1.TileZone
import fresence.content.v1.Widget
import okio.ByteString
import fresence.content.v1.AccountContent as ContentBlob

// Three-way merge per top-level field of the "content" blob. A field only one side changed takes that side's value;
// when both changed it, mine (the edit being saved) wins. The entries of room_cards and room_incognito merge per key,
// so two devices editing different room cards both keep their edit. The slot and name secrets are never replaced once stored, so two
// devices that created one at the same time settle on the stored one.
fun mergeContentBlob(base: ContentBlob, mine: ContentBlob, theirs: ContentBlob): ContentBlob = ContentBlob(
    main_card = pick(base.main_card, mine.main_card, theirs.main_card),
    room_cards = pickEntries(base.room_cards, mine.room_cards, theirs.room_cards),
    packs = pick(base.packs, mine.packs, theirs.packs),
    packs_hidden = pick(base.packs_hidden, mine.packs_hidden, theirs.packs_hidden),
    devices = pick(base.devices, mine.devices, theirs.devices),
    incognito = pick(base.incognito, mine.incognito, theirs.incognito),
    room_incognito = pickEntries(base.room_incognito, mine.room_incognito, theirs.room_incognito),
    open_tiles = pickEntries(base.open_tiles, mine.open_tiles, theirs.open_tiles),
    settings = pick(base.settings, mine.settings, theirs.settings),
    hide = pick(base.hide, mine.hide, theirs.hide),
    slot_secret = if (theirs.slot_secret.size != 0) theirs.slot_secret else mine.slot_secret,
    name_secret = if (theirs.name_secret.size != 0) theirs.name_secret else mine.name_secret,
    unknownFields = pick(base.unknownFields, mine.unknownFields, theirs.unknownFields),
)

// The same for the "private" blob. The two feedback maps and the marks merge per key. Own integration keys merge per
// provider; a key removed on either side stays removed. The maps of custom tiles and the zone give the same value whichever
// side is mine: a removal wins, then the later version, and what has no time is settled by its bytes.
fun mergePrivateBlob(base: PrivateContent, mine: PrivateContent, theirs: PrivateContent): PrivateContent = PrivateContent(
    feedback_devices = pickEntries(base.feedback_devices, mine.feedback_devices, theirs.feedback_devices),
    feedback_seen = pickEntries(base.feedback_seen, mine.feedback_seen, theirs.feedback_seen),
    tiles = pickEntries(base.tiles, mine.tiles, theirs.tiles),
    tile_states = pickEntries(base.tile_states, mine.tile_states, theirs.tile_states),
    tile_drafts = pickEntries(base.tile_drafts, mine.tile_drafts, theirs.tile_drafts),
    tile_wishes = pickEntries(base.tile_wishes, mine.tile_wishes, theirs.tile_wishes),
    tile_agent = pick(base.tile_agent, mine.tile_agent, theirs.tile_agent),
    saved_cards = pickEntries(base.saved_cards, mine.saved_cards, theirs.saved_cards),
    sends_readings = pickEntries(base.sends_readings, mine.sends_readings, theirs.sends_readings),
    custom_tiles = pickEntries(base.custom_tiles, mine.custom_tiles, theirs.custom_tiles, settledBy(CustomTile.ADAPTER)),
    tile_versions = pickEntries(base.tile_versions, mine.tile_versions, theirs.tile_versions, settledBy(TileVersion.ADAPTER) { it.put_at }),
    tile_zone = laterUsed(mine.tile_zone, theirs.tile_zone),
    tile_setups = pickEntries(base.tile_setups, mine.tile_setups, theirs.tile_setups, settledBy(TileSetup.ADAPTER)),
    tile_grants = pickEntries(base.tile_grants, mine.tile_grants, theirs.tile_grants, settledBy(TileGrants.ADAPTER)),
    keys = pickList(base.keys, mine.keys, theirs.keys, { it.provider }, ::mergedKey).sortedBy { it.provider },
    unknownFields = pick(base.unknownFields, mine.unknownFields, theirs.unknownFields),
)

fun mergeContent(base: AccountContent, mine: AccountContent, theirs: AccountContent): AccountContent = assembleContent(
    mergeContentBlob(base.contentBlob, mine.contentBlob, theirs.contentBlob),
    mergePrivateBlob(base.privateBlob, mine.privateBlob, theirs.privateBlob),
).copy(foreign = pickEntries(base.foreign, mine.foreign, theirs.foreign, settledBy(AccountEntry.ADAPTER)))

/** The zone the tiles count their days in, of two writes in any order: the later use, then the lower device id. */
fun laterUsed(one: TileZone?, other: TileZone?): TileZone? = listOfNotNull(one, other).maxWithOrNull(
    compareBy<TileZone, Instant?>(byTime) { it.used_at }.thenByDescending { it.device }.thenBy { TileZone.ADAPTER.encodeByteString(it) },
)

/** Of two words that a device added later has everything, that of its last Add: a device removed and added again waits anew. */
fun laterAdd(one: RepeatsDone?, other: RepeatsDone?): RepeatsDone? = listOfNotNull(one, other).maxWithOrNull(
    compareBy<RepeatsDone> { it.added_seq }.thenBy { RepeatsDone.ADAPTER.encodeByteString(it) },
)

internal val byTime: Comparator<Instant?> = compareBy({ it?.getEpochSecond() ?: Long.MIN_VALUE }, { it?.getNano() ?: 0 })

private fun <V : Any> settledBy(adapter: ProtoAdapter<V>, time: (V) -> Instant? = { null }): (V?, V?) -> V? = { one, other ->
    if (one == null || other == null) null else maxOf(one, other, compareBy(byTime, time).thenBy { adapter.encodeByteString(it) })
}

fun mergeCard(base: Card, mine: Card, newest: Card): Card = newest.copy(
    name = pick(base.name, mine.name, newest.name),
    devices = pick(base.devices, mine.devices, newest.devices),
    incognito = pick(base.incognito, mine.incognito, newest.incognito),
    layout = mergeLayout(base.layout, mine.layout, newest.layout),
)

fun takenBack(before: Layout, after: Layout, current: Layout): Layout {
    val all = tilesOf(current)
    val shown = all.fitted()
    val was = tilesOf(before)
    val wrote = tilesOf(after)
    if (!listOf(was, wrote, shown).all(::identified)) return current
    val (old, new, now) = listOf(was, wrote, shown).map { side -> side.associateBy { it.id } }
    val wanted = (now.keys + old.keys).mapNotNull { takenBack(old[it], new[it], now[it]) }
    val targets = wanted.associateBy { it.id }
    val placed = arranged(wanted, now).map { tile ->
        val held = now[tile.id]
        if (held != null && held.slot == tile.slot && targets.getValue(tile.id).slot != tile.slot) held else tile
    }.associateBy { it.id }
    val hidden = all.filter { tile -> shown.none { it === tile } }
    fun grid(detail: Boolean): List<Widget> {
        val grid = all.filter { it.detail == detail }
            .mapNotNull { tile -> placed[tile.id]?.takeIf { it.detail == detail } ?: tile.takeIf { it in hidden && it.id !in placed } }
            .map { it.widget }
            .toMutableList()
        val siblings = was.filter { it.detail == detail }
        siblings.forEachIndexed { index, sibling ->
            val tile = placed[sibling.id]?.takeIf { it.detail == detail } ?: return@forEachIndexed
            if (grid.any { it.id == tile.id }) return@forEachIndexed
            val earlier = siblings.take(index).map { it.id }.toSet()
            grid.add(grid.indexOfLast { it.id in earlier } + 1, tile.widget)
        }
        return grid
    }
    return current.copy(row = grid(false), detail = grid(true))
}

private data class Tile(val detail: Boolean, val widget: Widget) {
    val id get() = widget.id
    val slot get() = detail to widget.place
    val look get() = widget.copy(place = null)
    val gridRows get() = if (detail) CARD_DETAIL_GRID_ROWS else CARD_ROW_GRID_ROWS

    fun at(detail: Boolean, place: Place?) = Tile(detail, widget.copy(place = place))
}

private fun tilesOf(layout: Layout?): List<Tile> = layout?.row.orEmpty().map { Tile(false, it) } +
    layout?.detail.orEmpty().map { Tile(true, it) }

private fun identified(tiles: List<Tile>): Boolean = tiles.none { it.id.isEmpty() } && tiles.distinctBy { it.id }.size == tiles.size

private fun mergeLayout(base: Layout?, mine: Layout?, newest: Layout?): Layout? {
    val sides = listOf(base, mine, newest).map(::tilesOf)
    if (!sides.all(::identified)) return pick(base, mine, newest)
    val (before, edited, latest) = sides
    val merged = arranged(pickList(before, edited, latest, Tile::id, ::mergedTile), latest.associateBy { it.id })
    val (detail, row) = merged.partition { it.detail }
    return (newest ?: Layout())
        .copy(
            row = row.map { it.widget },
            detail = detail.map { it.widget },
            style = pick(base?.style.orEmpty(), mine?.style.orEmpty(), newest?.style.orEmpty()),
        )
        .takeIf { newest != null || merged.isNotEmpty() }
}

private fun mergedTile(base: Tile?, mine: Tile?, theirs: Tile?): Tile? {
    if (mine == null || theirs == null) return null
    val (detail, place) = pick(base?.slot, mine.slot, theirs.slot)
    return Tile(detail, mergedLook(base?.look, mine.look, theirs.look)).at(detail, place)
}

private fun mergedLook(base: Widget?, mine: Widget, theirs: Widget): Widget {
    val kind = mergedKind(base?.copy(drawn = null), mine.copy(drawn = null), theirs.copy(drawn = null))
    return if (kind.ownTileRef != null) kind else kind.copy(drawn = pick(base?.drawn, mine.drawn, theirs.drawn))
}

private fun mergedKind(base: Widget?, mine: Widget, theirs: Widget): Widget {
    val refs = listOfNotNull(base, mine, theirs).mapNotNull { it.scene?.ref }
    if (refs.size < 3 || refs.distinctBy { it.element }.size > 1) return pick(base, mine, theirs)
    val (before, edited, latest) = refs
    val device = pick(before.device, edited.device, latest.device)
    return pick(base?.onDevice(device), mine.onDevice(device), theirs.onDevice(device))
}

private fun Widget.onDevice(device: ByteString): Widget = withProgramRef { it.copy(device = device) }

private val Widget.programElement get() = programRef?.element

private val Widget.programDevice get() = programRef?.device

private fun Widget.sameButDevice(other: Widget) = onDevice(ByteString.EMPTY) == other.onDevice(ByteString.EMPTY)

private fun takenBack(was: Tile?, wrote: Tile?, now: Tile?): Tile? = when {
    was == wrote -> now
    wrote == null -> now ?: was
    was == null -> now?.takeUnless { it.slot == wrote.slot && it.look.sameButDevice(wrote.look) }
    else -> now?.let { restored(was, wrote, it) }
}

private fun restored(was: Tile, wrote: Tile, now: Tile): Tile {
    val rebinds = was.look.programDevice == wrote.look.programDevice
    val written = if (rebinds) now.look.sameButDevice(wrote.look) else now.look == wrote.look
    val moved = was.slot != wrote.slot
    val redrawn = was.look != wrote.look
    if (moved && now.slot != wrote.slot || redrawn && !written) return now
    val (detail, place) = if (moved) was.slot else now.slot
    val device = now.look.programDevice?.takeIf { rebinds && was.look.programElement == wrote.look.programElement }
    val look = when {
        !redrawn -> now.look
        device != null -> was.look.onDevice(device)
        else -> was.look
    }
    return Tile(detail, look).at(detail, place)
}

private fun List<Tile>.fitted(): List<Tile> {
    val taken = mutableSetOf<Pair<Boolean, Int>>()
    return filter { tile ->
        val cells = tile.widget.place?.let { gridCells(tile) }
        cells != null && cells.none { it in taken } && taken.addAll(cells)
    }
}

private fun arranged(tiles: List<Tile>, newest: Map<String, Tile>): List<Tile> {
    val (held, changed) = tiles.partition { it.slot == newest[it.id]?.slot }
    val (moved, added) = changed.partition { it.id in newest }
    val taken = held.flatMapTo(mutableSetOf()) { gridCells(it).orEmpty() }
    fun claim(tile: Tile): Boolean {
        val cells = gridCells(tile)?.takeIf { cells -> cells.none { it in taken } } ?: return false
        return taken.addAll(cells)
    }

    val blocked = moved.firstOrNull { !claim(it) }
    if (blocked != null) {
        val (detail, place) = newest.getValue(blocked.id).slot
        return arranged(tiles.map { if (it.id == blocked.id) it.at(detail, place) else it }, newest)
    }
    val (own, displaced) = added.partition(::claim)
    val relocated = displaced.mapNotNull { tile -> spots(tile).firstOrNull(::claim) }
    val placed = (held + moved + own + relocated).associateBy { it.id }
    return tiles.mapNotNull { placed[it.id] }
}

private fun gridCells(tile: Tile): List<Pair<Boolean, Int>>? = cellsOf(tile.widget, tile.gridRows)?.map { tile.detail to it }

private fun spots(tile: Tile): Sequence<Tile> {
    val size = tile.widget.place ?: Place(cols = 1, rows = 1)
    return (0 until tile.gridRows * CARD_GRID_COLS).asSequence()
        .map { tile.at(tile.detail, size.copy(col = it % CARD_GRID_COLS, row = it / CARD_GRID_COLS)) }
}

private fun <T> pick(base: T?, mine: T, theirs: T): T = if (mine == base) theirs else mine

private fun mergedKey(base: IntegrationKey?, mine: IntegrationKey?, theirs: IntegrationKey?): IntegrationKey? {
    if (mine == null || theirs == null) return null
    return IntegrationKey(
        provider = mine.provider,
        key = pick(base?.key.orEmpty(), mine.key, theirs.key),
        added_at = pick(base?.added_at, mine.added_at, theirs.added_at),
    )
}

private fun <V : Any> pickList(base: List<V>, mine: List<V>, theirs: List<V>, id: (V) -> String, bothChanged: (V?, V?, V?) -> V?): List<V> {
    val (b, m, t) = Triple(base.associateBy(id), mine.associateBy(id), theirs.associateBy(id))
    return (t.keys + m.keys + b.keys).mapNotNull { key ->
        if (m[key] != b[key] && t[key] != b[key]) bothChanged(b[key], m[key], t[key]) else pick(b[key], m[key], t[key])
    }
}

internal fun <V : Any> pickEntries(
    base: Map<String, V>,
    mine: Map<String, V>,
    theirs: Map<String, V>,
    bothChanged: (V?, V?) -> V? = { m, _ -> m },
): Map<String, V> {
    val keys = base.keys + mine.keys + theirs.keys
    return buildMap {
        for (key in keys) {
            val (b, m, t) = Triple(base[key], mine[key], theirs[key])
            val picked = if (m != b && t != b) bothChanged(m, t) else pick(b, m, t)
            if (picked != null) put(key, picked)
        }
    }
}
