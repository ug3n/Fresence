package app.fresence.model

import app.fresence.model.scene.TILE_PREFIX
import app.fresence.model.scene.programTile
import app.fresence.model.scene.withRef
import app.fresence.protocol.SAVED_CARDS_MAX
import app.fresence.protocol.SAVED_CARD_MAX_BYTES
import app.fresence.protocol.SAVED_CARD_NAME_MAX_CHARS
import app.fresence.protocol.SAVED_CARD_PLAN_MAX_CHARS
import app.fresence.protocol.SAVED_CARD_TILES_MAX
import fresence.content.v1.Card
import fresence.content.v1.CardMakeup
import fresence.content.v1.ElementRef
import fresence.content.v1.Layout
import fresence.content.v1.SavedCard
import fresence.content.v1.TileProgram
import fresence.content.v1.TileSetup
import fresence.content.v1.Widget
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import kotlin.time.Instant

val Layout.customTiles: Set<String>
    get() = (row + detail).mapNotNull { it.programTile }.toSet()

private const val COPY_MARK = '~'
private const val COPY_HASH_CHARS = 8

/** The tile a copy was made of; a tile that is no copy is its own origin. */
val String.tileOrigin: String get() = substringBefore(COPY_MARK)

// Named by the program, so a second run of the same edit makes the same copy.
private fun copyId(tile: String, stored: StoredTile): String {
    val program = when (stored) {
        is StoredTile.Old -> "${stored.program.code}\u0000${stored.program.source}".encodeUtf8()
        is StoredTile.New -> "${stored.tile.code.hex()}\u0000${stored.tile.source}".encodeUtf8()
    }
    return "${tile.tileOrigin}$COPY_MARK${program.sha256().hex().take(COPY_HASH_CHARS)}"
}

/** True when a saved card holds the tile or the one it is a copy of. */
fun AccountContent.heldBySet(tile: String): Boolean =
    saved_cards.values.any { card -> (card.tiles.keys + card.custom_tiles.keys).any { it.tileOrigin == tile.tileOrigin } }

private fun Widget.withRefs(change: (ElementRef) -> ElementRef): Widget = copy(
    background = background?.let { it.copy(element = it.element?.let(change)) },
    measure = measure?.let { it.copy(ref = it.ref?.let(change)) },
    media = media?.let { it.copy(ref = it.ref?.let(change)) },
    game = game?.let { it.copy(ref = it.ref?.let(change)) },
    weather = weather?.let { it.copy(ref = it.ref?.let(change)) },
    chess = chess?.let { it.copy(ref = it.ref?.let(change)) },
    clock = clock?.let { it.copy(ref = it.ref?.let(change)) },
    air = air?.let { it.copy(ref = it.ref?.let(change)) },
    flight = flight?.let { it.copy(ref = it.ref?.let(change)) },
    scene = scene?.let { it.copy(ref = it.ref?.let(change)) },
    program = program?.withRef(change),
    drawn = drawn?.let { it.copy(ref = it.ref?.let(change)) },
)

private fun Layout.withTiles(change: (Widget) -> Widget) = copy(row = row.map(change), detail = detail.map(change))

private fun Layout.unnamed() = Layout(row = row, detail = detail).withTiles { tile ->
    tile.copy(id = "").withRefs { ElementRef(element = if (it.element.startsWith(TILE_PREFIX)) it.element.tileOrigin else it.element) }
}

/** The same tiles in the same places; the ids of places, the devices of refs and which copy of a tile it is may differ. */
fun Layout.looksLike(other: Layout): Boolean = unnamed() == other.unnamed()

/** The id of the saved card that shows what `layout` shows, or was last put on show as it. */
fun AccountContent.savedAs(layout: Layout): String? =
    saved_cards.entries.firstOrNull { (_, card) -> listOfNotNull(card.layout, card.used).any { it.looksLike(layout) } }?.key

/** What a card on show is saved as when it is in no saved card yet. */
data class KeptCard(val id: String, val name: String)

/** `name`, or `name 2` and on when a saved card has it. */
fun AccountContent.freeCardName(name: String): String {
    val taken = saved_cards.values.map { it.name }.toSet()
    return (sequenceOf(name) + generateSequence(2) { it + 1 }.map { "$name $it" }).first { it !in taken }
}

/**
 * Before the agent's first change of a card laid out by hand: its look as it is stays as a set of its own under `kept`,
 * unless another saved card or a pack shows it already. [tileRefusal] refuses the result at the limit, as for [bringing].
 */
fun AccountContent.keepingHandMade(card: String, kept: String, now: Instant): AccountContent {
    val saved = saved_cards[card] ?: return this
    val byAgent = saved.corrected || saved.makeup != CardMakeup.CARD_MAKEUP_UNSPECIFIED
    val layout = saved.layout ?: return this
    if (byAgent || layout.row.isEmpty() && layout.detail.isEmpty()) return this
    val others = copy(saved_cards = saved_cards - card)
    if (others.savedAs(layout) != null || packs.mapNotNull { it.layout }.any(layout::looksLike)) return this
    val set = saved.storedTiles.mapValues { (tile, held) -> storedTile(tile)?.takeIf { it.runsAs(held) }?.let(held::setAs) ?: held }
    val name = freeCardName(saved.name).take(SAVED_CARD_NAME_MAX_CHARS)
    val own = SavedCard(name = name, layout = layout, made_at = now.toWire()).withStoredTiles(set)
    return copy(saved_cards = saved_cards + (kept to own))
}

/** The tiles a saved card brought or dropped, as they were, for [takingBack]. */
class ReplacedTiles internal constructor(
    internal val touched: Set<String>,
    internal val before: Map<String, StoredTile>,
    internal val after: Map<String, StoredTile>,
)

/** `content` holds everything but the card on show: the caller writes `layout` to the scope in the same edit. */
class BroughtCard(val content: AccountContent, val layout: Layout, val replaced: ReplacedTiles)

/**
 * Puts saved card `card` on show in the main card, or in `room`. `shown` is what the scope's own card shows now, null for a
 * room that inherits: it is saved as `kept` when it looks like no saved card and none of `readySets`, which [tileRefusal]
 * refuses at the limit. `bind` names the device of a ref, by its element, whose device left the account.
 */
fun AccountContent.bringing(
    card: String,
    room: RoomId?,
    shown: Layout?,
    kept: KeptCard,
    now: Instant,
    readySets: List<Layout> = emptyList(),
    bind: (element: String) -> ByteString = { ByteString.EMPTY },
): BroughtCard {
    if (card !in saved_cards) return BroughtCard(this, shown ?: main_card?.layout ?: Layout(), ReplacedTiles(emptySet(), emptyMap(), emptyMap()))
    val keeping = keepingShown(shown, kept, now, readySets)
    val saved = keeping.saved_cards.getValue(card)
    val brought = keeping.putOnShow(saved, room, bind)
    val used = saved.copy(used = brought.layout)
    val content = brought.content.copy(saved_cards = brought.content.saved_cards + (card to used))
    return BroughtCard(content, brought.layout, brought.replaced)
}

/** [bringing] for a ready set, which is no saved card: a layout with no programs of its own. */
fun AccountContent.bringing(
    set: Layout,
    room: RoomId?,
    shown: Layout?,
    kept: KeptCard,
    now: Instant,
    readySets: List<Layout> = emptyList(),
    bind: (element: String) -> ByteString = { ByteString.EMPTY },
): BroughtCard = keepingShown(shown, kept, now, readySets).putOnShow(SavedCard(layout = set), room, bind)

private fun AccountContent.keepingShown(shown: Layout?, kept: KeptCard, now: Instant, readySets: List<Layout>): AccountContent {
    if (shown == null || shown.row.isEmpty() && shown.detail.isEmpty()) return this
    val saved = savedAs(shown)
    return when {
        saved != null -> withSettingsIn(saved, shown)
        readySets.any(shown::looksLike) -> this
        else -> keeping(kept, shown, now)
    }
}

private fun AccountContent.putOnShow(set: SavedCard, room: RoomId?, bind: (element: String) -> ByteString): BroughtCard {
    val beside = shownBeside(room)
    val arriving = arriving(set, beside)
    val renamed = arriving.entries.associate { (tile, arrival) -> tile to arrival.first }
    val incoming = arriving.values.toMap()
    val layout = (set.layout ?: Layout()).withTiles { rebound(it.renaming(renamed), bind) }
    val held = storedTiles
    val after = held.filterKeys { it in beside || !heldBySet(it) } + incoming
    val touched = (held.keys + after.keys).filter { held[it] != after[it] }.toSet()
    val remembered = renamed.mapNotNull { (tile, id) -> tile_states[tile]?.takeIf { id !in tile_states }?.let { id to it } }
    val content = withStoredTiles(after).copy(tile_states = tile_states + remembered)
    return BroughtCard(content, layout, ReplacedTiles(touched, held.filterKeys { it in touched }, after.filterKeys { it in touched }))
}

/** By tile of `card`: the id it comes on show under, and the program there. */
private fun AccountContent.arriving(card: SavedCard, beside: Set<String>) = card.storedTiles.entries.associate { (tile, held) ->
    val live = storedTile(tile)
    val id = if (live != null && !live.runsAs(held) && tile in beside) copyId(tile, held) else tile
    tile to (id to (storedTile(id)?.takeIf { it.runsAs(held) } ?: held.withAnswersOf(tile_setups[id])))
}

/** What the owner told the tile itself outlives the card; its look is that of the card. */
private fun StoredTile.withAnswersOf(own: TileSetup?): StoredTile {
    if (this !is StoredTile.New || own == null) return this
    return copy(setup = own.copy(knobs = setup.knobs, choices = setup.choices, living = setup.living))
}

private fun Widget.renaming(renamed: Map<String, String>) = withRefs { ref ->
    val to = renamed[ref.element.removePrefix(TILE_PREFIX)]
    if (to == null || !ref.element.startsWith(TILE_PREFIX)) ref else ref.copy(element = TILE_PREFIX + to)
}

private fun AccountContent.rebound(tile: Widget, bind: (String) -> ByteString): Widget {
    val held = devices.map { it.device_id }.toSet()
    fun gone(device: ByteString) = device.size > 0 && device !in held
    return tile.withRefs { if (gone(it.device)) it.copy(device = bind(it.element)) else it }.copy(
        computer = tile.computer?.let { if (gone(it.device)) it.copy(device = bind(it.elements.firstOrNull().orEmpty())) else it },
        battery = tile.battery?.let { battery ->
            battery.copy(
                devices = battery.devices.map { if (gone(it)) bind("battery") else it }.filter { it.size > 0 }.distinct(),
                accessories = battery.accessories.filterNot { gone(it.device) },
            )
        },
    )
}

/** `shown` as a saved card of its own, with the programs of its tiles; what is on show stays. */
fun AccountContent.keeping(kept: KeptCard, shown: Layout, now: Instant): AccountContent {
    val card = SavedCard(
        name = kept.name.take(SAVED_CARD_NAME_MAX_CHARS),
        layout = shown,
        made_at = now.toWire(),
    ).withStoredTiles(storedTiles.filterKeys { it in shown.customTiles })
    return copy(saved_cards = saved_cards + (kept.id to card))
}

/** What the user set on the tiles while the card was on show goes with it, onto a program the agent has changed since too. */
private fun AccountContent.withSettingsIn(card: String, shown: Layout): AccountContent {
    val saved = saved_cards.getValue(card)
    val onShow = shown.customTiles.mapNotNull { id -> storedTile(id)?.let { id to it } }.toMap()
    val set = saved.storedTiles.mapValues { (tile, held) ->
        val live = onShow[tile] ?: onShow.entries.firstOrNull { it.key.tileOrigin == tile.tileOrigin }?.value
        if (live == null) held else held.tunedAs(live)
    }
    return copy(saved_cards = saved_cards + (card to saved.withStoredTiles(set)))
}

/** The custom tiles a change of the main card, or of `room`, leaves alone: those of the other cards and those open without a card. */
private fun AccountContent.shownBeside(room: RoomId?): Set<String> {
    val cards: List<Card> = if (room == null) {
        room_cards.values.toList()
    } else {
        listOfNotNull(main_card) + room_cards.filterKeys { it != room.bytes.hex() }.values
    }
    val open = open_tiles.values.filter { it.rooms.isNotEmpty() }.mapNotNull { it.widget?.programTile }
    return cards.mapNotNull(Card::layout).flatMap { it.customTiles }.toSet() + open
}

/**
 * A program changed since it was written stays, and so does one that a card or a saved card without its own has come to draw.
 * [left] holds the cards as the taking back leaves them; [room] is the one whose card was put on show, null for the main one.
 */
fun AccountContent.takingBack(replaced: ReplacedTiles, room: RoomId? = null, left: AccountContent = this): AccountContent {
    val beside = left.shownBeside(room)
    val anywhere = left.shownBeside(null) + left.main_card?.layout?.customTiles.orEmpty()
    val borrowed = left.saved_cards.values.flatMapTo(HashSet()) { card ->
        card.layout?.customTiles.orEmpty().filterNot { it in card.tiles || it in card.custom_tiles }
    }
    val held = storedTiles
    val back = replaced.touched.filterTo(HashSet()) { tile ->
        held[tile] == replaced.after[tile] && when (tile) {
            !in replaced.before -> tile !in anywhere && tile !in borrowed
            in replaced.after -> tile !in beside && tile !in borrowed
            else -> true
        }
    }
    return withStoredTiles(held - back + replaced.before.filterKeys { it in back })
}

fun AccountContent.withCardRenamed(card: String, name: String): AccountContent {
    val saved = saved_cards[card] ?: return this
    return copy(saved_cards = saved_cards + (card to saved.copy(name = name.trim().take(SAVED_CARD_NAME_MAX_CHARS))))
}

/** With the card go the request for its change and what its tiles remember, unless a tile is held elsewhere. */
fun AccountContent.withoutSavedCard(card: String): AccountContent {
    val saved = saved_cards[card] ?: return copy(tile_wishes = tile_wishes - card)
    val left = copy(saved_cards = saved_cards - card, tile_wishes = tile_wishes - card)
    val origins = saved.storedTiles.keys.map { it.tileOrigin }.toSet()
    fun forgotten(held: Set<String>) = held.filter { it.tileOrigin in origins && it !in tileIds && !left.heldBySet(it) }.toSet()
    return left.copy(tile_states = tile_states - forgotten(tile_states.keys), tile_setups = tile_setups - forgotten(tile_setups.keys))
}

private fun TileProgram.setLike(other: TileProgram) = setAs(other) == this

private fun SavedCard.body() = listOf(
    layout,
    tiles.mapValues { it.value.untuned() },
    custom_tiles.mapValues { it.value.copy(tone = "") },
    plan,
    makeup,
    made_at,
    theme,
    corrected,
)

/** Puts `after` into every saved card that holds `before`, the program it takes the place of on the card. */
fun AccountContent.writtenToSets(tile: String, before: StoredTile?, after: StoredTile): AccountContent {
    if (before == null) return this
    val written = saved_cards.mapValues { (_, card) ->
        val held = card.storedTiles
        val next = held.mapValues { (id, one) -> if (id.tileOrigin == tile.tileOrigin && one.runsAs(before)) after else one }
        if (next == held) card else card.withStoredTiles(next)
    }
    return if (written == saved_cards) this else copy(saved_cards = written)
}

/**
 * How a saved card one device changed merges over what another wrote since `base`: the body of the card moves as one, what
 * the user set on each of its tiles goes apart from it.
 */
fun mergeSavedCard(base: SavedCard, mine: SavedCard, newest: SavedCard): SavedCard {
    val made = if (mine.body() == base.body()) newest else mine
    val tiles = made.tiles.mapValues { (tile, program) ->
        val before = base.tiles[tile]
        val set = mine.tiles[tile]?.takeIf { before == null || !it.setLike(before) } ?: newest.tiles[tile]
        if (set == null) program else program.setAs(set)
    }
    val custom = made.custom_tiles.mapValues { (id, tile) ->
        val set = mine.custom_tiles[id]?.takeIf { it.tone != base.custom_tiles[id]?.tone } ?: newest.custom_tiles[id]
        if (set == null) tile else tile.copy(tone = set.tone)
    }
    return made.copy(
        name = if (mine.name == base.name) newest.name else mine.name,
        tiles = tiles,
        custom_tiles = custom,
        tile_setups = pickEntries(base.tile_setups, mine.tile_setups, newest.tile_setups).filterKeys { it in made.custom_tiles },
        used = if (mine.used == base.used) newest.used else mine.used,
        unknownFields = newest.unknownFields,
    )
}

internal fun savedCardRefusal(before: AccountContent, after: AccountContent): String? {
    val changed = after.saved_cards.filter { (id, card) -> before.saved_cards[id] != card }.values
    return when {
        changed.any { it.isTooLarge() } -> "card_too_large"
        after.saved_cards.size > SAVED_CARDS_MAX && after.saved_cards.keys.any { it !in before.saved_cards } -> "cards_full"
        else -> null
    }
}

private fun SavedCard.isTooLarge() = storedTiles.size > SAVED_CARD_TILES_MAX || name.length > SAVED_CARD_NAME_MAX_CHARS ||
    plan.length > SAVED_CARD_PLAN_MAX_CHARS || SavedCard.ADAPTER.encodedSize(this) > SAVED_CARD_MAX_BYTES
