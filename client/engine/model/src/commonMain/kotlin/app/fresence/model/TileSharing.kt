package app.fresence.model

import app.fresence.protocol.OFF_CARD_TILES_MAX
import app.fresence.protocol.TILES_PLACED_MAX
import app.fresence.protocol.TILE_FACTS_MAX
import app.fresence.protocol.TILE_FACTS_MAX_BYTES
import app.fresence.protocol.TILE_FACT_TEXT_MAX_CHARS
import fresence.content.v1.BatteryTile
import fresence.content.v1.Card
import fresence.content.v1.ElementRef
import fresence.content.v1.FactSet
import fresence.content.v1.FactValue
import fresence.content.v1.Layout
import fresence.content.v1.OpenTile
import fresence.content.v1.PlacedTile
import fresence.content.v1.SavedCard
import fresence.content.v1.TileArt
import fresence.content.v1.TileFact
import fresence.content.v1.TilesPlaced
import fresence.content.v1.Widget
import okio.ByteString
import kotlin.time.Instant
import com.squareup.wire.Instant as WireInstant

/** Asked apart from [TileArt.fits]: a drawing stands without facts that are over their bounds. */
fun TileArt.factsFit(starts: Int): Boolean {
    if (facts.isEmpty()) return fact_sets.isEmpty()
    return facts.size <= TILE_FACTS_MAX && facts.distinctBy { it.name }.size == facts.size &&
        facts.all { it.label.fitsFact() && it.unit.fitsFact() } &&
        fact_sets.size == starts && fact_sets.first().values.isNotEmpty() && fact_sets.all { it.fits(facts.size) }
}

private fun FactSet.fits(facts: Int): Boolean = (values.isEmpty() || values.size == facts) &&
    FactSet.ADAPTER.encodedSize(this) <= TILE_FACTS_MAX_BYTES &&
    values.mapNotNull { it.value_ }.all { it.key == null && it.text.orEmpty().fitsFact() && it.choice.orEmpty().fitsFact() }

private fun String.fitsFact() = codePointLength() <= TILE_FACT_TEXT_MAX_CHARS

/** What the facts say at a moment of the drawing, one value per fact. */
fun TileArt.factsAt(moment: Int): List<FactValue> = fact_sets.take(moment + 1).lastOrNull { it.values.isNotEmpty() }?.values.orEmpty()

/** The facts with the ages a renewal of their drawing gave them ([ShownDrawing.factsAt]). */
fun List<TileFact>.renewed(factsAt: Map<String, WireInstant>): List<TileFact> = map { it.copy(at = factsAt[it.name] ?: it.at) }

/** The part of a room's card that is open and not on show. */
fun offCard(open: Map<String, OpenTile>, room: ByteString, card: Layout?): List<Widget> {
    val shown = card?.let { it.row + it.detail }.orEmpty()
    val ids = shown.map { it.id }.toSet()
    val programs = shown.mapNotNull { it.program?.tile }.toSet()
    return open.entries
        .filter { (id, tile) -> room in tile.rooms && id !in ids && tile.widget?.program?.tile !in programs }
        .sortedWith(compareBy<Map.Entry<String, OpenTile>, WireInstant?>(byTime) { it.value.opened_at }.thenBy { it.key })
        .mapNotNull { it.value.widget }
        .take(OFF_CARD_TILES_MAX)
}

/** All a room gets of the owner: the tiles on show and those open beside them. */
val Layout.openTiles: List<Widget> get() = row + detail + off_card.take(OFF_CARD_TILES_MAX)

val Card.openTiles: List<Widget> get() = layout?.openTiles.orEmpty()

/** As the account keeps a layout: [Layout.off_card] is only in the card a room gets. */
fun Layout.onCard(): Layout = if (off_card.isEmpty()) this else copy(off_card = emptyList())

fun Card.onCard(): Card = if (layout?.off_card.isNullOrEmpty()) this else copy(layout = layout.onCard())

fun SavedCard.onCard(): SavedCard = copy(layout = layout?.onCard(), used = used?.onCard())

/** The cards of the account, the main one first, and after them the tiles open to a room, as cards that show nothing. */
val AccountContent.openCards: List<Card>
    get() = listOfNotNull(main_card) + room_cards.entries.sortedBy { it.key }.map { it.value } +
        open_tiles.values.filter { it.rooms.isNotEmpty() }.mapNotNull { it.widget }.chunked(OFF_CARD_TILES_MAX).map { Card(layout = Layout(off_card = it)) }

/** Opens the tile to `rooms` and no others; to none closes it. A tile that is open already keeps its place among the open ones. */
fun AccountContent.openedTo(rooms: Collection<RoomId>, tile: Widget, now: Instant): AccountContent {
    val held = open_tiles.filter { (id, open) -> id == tile.id || tile.program != null && open.widget?.program?.tile == tile.program.tile }
    val closed = open_tiles - held.keys
    if (rooms.isEmpty()) return copy(open_tiles = closed)
    val openedAt = held.values.mapNotNull { it.opened_at }.minWithOrNull(byTime) ?: now.toWire()
    return copy(open_tiles = closed + (tile.id to OpenTile(widget = tile, rooms = rooms.map { it.bytes }.distinct(), opened_at = openedAt)))
}

fun TilesPlaced.fits(): Boolean = tiles.size <= TILES_PLACED_MAX

/** What a tile placed from this widget holds on to; null for a kind this app does not know. */
fun Widget.placedOf(owner: ByteString): PlacedTile? {
    program?.let { return PlacedTile(owner = owner, tile = it.tile) }
    return PlacedKind.entries.firstNotNullOfOrNull { kind ->
        kind.readings(this)?.let { from -> PlacedTile(owner = owner, kind = kind.number, from = from.map { it.source() }, widget = id) }
    }
}

private fun ElementRef.source() = if (element in PER_DEVICE) this else ElementRef(element = element)

/** The numbers of the fields of Widget.kind. [readings] gives null for a widget of another kind. */
private enum class PlacedKind(val number: Int, val readings: (Widget) -> List<ElementRef>?) {
    MEASURE(10, { widget -> widget.measure?.let { named(it.ref) } }),
    BATTERY(11, { it.battery?.readings() }),
    COMPUTER(12, { widget -> widget.computer?.let { tile -> tile.elements.map { ElementRef(element = it, device = tile.device) } } }),
    MEDIA(13, { widget -> widget.media?.let { named(it.ref) } }),
    GAME(14, { widget -> widget.game?.let { named(it.ref) } }),
    WEATHER(15, { widget -> widget.weather?.let { named(it.ref) } }),
    CHESS(16, { widget -> widget.chess?.let { named(it.ref) } }),
    CLOCK(17, { widget -> widget.clock?.let { named(it.ref) } }),
    PHOTOS(18, { widget -> widget.photos?.let { emptyList() } }),
    IMAGE(20, { widget -> widget.image?.let { emptyList() } }),
    TEXT(21, { widget -> widget.text?.let { emptyList() } }),
    AIR(22, { widget -> widget.air?.let { named(it.ref) } }),
    FLIGHT(23, { widget -> widget.flight?.let { named(it.ref) } }),
    SEASON(24, { widget -> widget.season?.let { emptyList() } }),
    SCENE(26, { widget -> widget.scene?.let { named(it.ref) } }),
    ;

    val single get() = this == PHOTOS || this == SEASON
}

private fun named(ref: ElementRef?) = listOfNotNull(ref?.takeIf { it.element.isNotEmpty() })

private fun BatteryTile.readings() = devices.map { ElementRef(element = "battery", device = it) } + accessories

/** The tile of the owner's card in a room that `placed` means, null when the room gets it no more. */
fun Layout.tileOf(placed: PlacedTile): Widget? {
    val shown = openTiles.mapNotNull { widget -> widget.placedOf(placed.owner)?.let { widget to it } }
    return shown.getOrNull(placedAmong(placed, shown.map { it.second }))?.first
}

/** The index in [shown] of the tile [placed] means, or -1. */
fun placedAmong(placed: PlacedTile, shown: List<PlacedTile>): Int {
    val alike = shown.map(placed::likeness)
    val most = alike.maxOrNull() ?: 0
    return if (most == 0) -1 else alike.indexOf(most)
}

private fun PlacedTile.likeness(shown: PlacedTile): Int {
    if (tile.isNotEmpty() || shown.tile.isNotEmpty()) return if (tile == shown.tile) 1 else 0
    if (kind == 0 || kind != shown.kind) return 0
    val sameWidget = widget.isNotEmpty() && widget == shown.widget
    val shared = from.count { ref -> shown.from.any(ref::reads) }
    val bare = from.isEmpty() && shown.from.isEmpty()
    val known = shared > 0 || bare && (sameWidget || PlacedKind.entries.any { it.number == kind && it.single })
    return when {
        !known -> 0
        sameWidget -> from.size + 2
        else -> shared + 1
    }
}

private fun ElementRef.reads(other: ElementRef) = element == other.element && (device.size == 0 || other.device.size == 0 || device == other.device)
