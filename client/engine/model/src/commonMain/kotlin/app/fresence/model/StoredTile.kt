package app.fresence.model

import app.fresence.protocol.TILE_DRAFTS_MAX
import com.squareup.wire.Instant
import fresence.content.v1.CustomTile
import fresence.content.v1.SavedCard
import fresence.content.v1.TileDraft
import fresence.content.v1.TileProgram
import fresence.content.v1.TileSetup
import fresence.content.v1.TileVersion

private const val STAMP_CHARS = 16

/** A program as the account holds it, with what the owner set on it. */
sealed interface StoredTile {
    val name: String
    val request: String

    /** One without `api`, in `tiles` and `tile_drafts`; what the owner set is inside the program. */
    data class Old(val program: TileProgram) : StoredTile {
        override val name get() = program.name
        override val request get() = program.request
    }

    /**
     * One of `api: 2`, in `custom_tiles` and `tile_versions`, its setup in `tile_setups`. Platforms pack equal code into
     * different bytes, so a program that is only moved keeps the bytes of [CustomTile.code] it came with.
     */
    data class New(val tile: CustomTile, val setup: TileSetup = TileSetup()) : StoredTile {
        override val name get() = tile.name
        override val request get() = tile.request
    }
}

fun StoredTile.runsAs(other: StoredTile): Boolean = when (this) {
    is StoredTile.Old -> other is StoredTile.Old && program.code == other.program.code && program.source == other.program.source
    is StoredTile.New -> other is StoredTile.New && tile.code == other.tile.code && tile.source == other.tile.source
}

/** The program without what the owner sets on the card. */
fun StoredTile.untuned(): StoredTile = when (this) {
    is StoredTile.Old -> StoredTile.Old(program.untuned())
    is StoredTile.New -> StoredTile.New(tile.copy(tone = ""))
}

/** This program with what the owner set on `other`; a program of the other format leaves it as it is. */
internal fun StoredTile.setAs(other: StoredTile): StoredTile = when (this) {
    is StoredTile.Old -> if (other is StoredTile.Old) StoredTile.Old(program.setAs(other.program)) else this
    is StoredTile.New -> if (other is StoredTile.New) StoredTile.New(tile.copy(tone = other.tile.tone), other.setup) else this
}

/** [setAs] but for the devices of its inputs. */
internal fun StoredTile.tunedAs(other: StoredTile): StoredTile = when (val set = setAs(other)) {
    is StoredTile.Old -> if (this is StoredTile.Old) StoredTile.Old(set.program.copy(choices = program.choices)) else set
    is StoredTile.New -> if (this is StoredTile.New) set.copy(setup = set.setup.copy(choices = setup.choices)) else set
}

internal fun TileProgram.setAs(other: TileProgram) = copy(knobs = other.knobs, living = other.living, tone = other.tone, choices = other.choices)

private fun stored(old: Map<String, TileProgram>, new: Map<String, CustomTile>, setups: Map<String, TileSetup>): Map<String, StoredTile> =
    old.mapValues { StoredTile.Old(it.value) } + new.mapValues { (id, tile) -> StoredTile.New(tile, setups[id] ?: TileSetup()) }

private fun Map<String, StoredTile>.old() = entries.mapNotNull { (id, held) -> (held as? StoredTile.Old)?.let { id to it.program } }.toMap()

private fun Map<String, StoredTile>.new() = entries.mapNotNull { (id, held) -> (held as? StoredTile.New)?.let { id to it.tile } }.toMap()

private fun Map<String, StoredTile>.setups() = entries.mapNotNull { (id, held) -> (held as? StoredTile.New)?.let { id to it.setup } }.toMap()

/** The ids of the programs the account holds, of either format. */
val AccountContent.tileIds: Set<String> get() = tiles.keys + custom_tiles.keys

/** An id two devices left in both formats at once is that of the new one. */
val AccountContent.storedTiles: Map<String, StoredTile> get() = stored(tiles, custom_tiles, tile_setups)

fun AccountContent.storedTile(tile: String): StoredTile? =
    custom_tiles[tile]?.let { StoredTile.New(it, tile_setups[tile] ?: TileSetup()) } ?: tiles[tile]?.let(StoredTile::Old)

private val lookDeclaration = Regex("""\bsource\s*\(\s*\{\s*["']?look["']?\s*:""")

private val TileProgram.isLookOfBuiltin get() = lookDeclaration.containsMatchIn(source)

private fun AccountContent.placedInOldFormat(tile: String): Boolean {
    val placed = storedTile(tile) as? StoredTile.Old ?: return false
    return !placed.program.isLookOfBuiltin
}

private fun AccountContent.isMadeAgain(tile: String) = heldVersions(tile).any { it.stored is StoredTile.New }

fun AccountContent.isOldTile(tile: String) = placedInOldFormat(tile) && !isMadeAgain(tile)

fun AccountContent.isRemadeNotPlaced(tile: String) = placedInOldFormat(tile) && isMadeAgain(tile)

/** [heldVersions] without the old format once the tile is made again: one of them on the card would pass for not placed yet. */
fun AccountContent.versionsToChoose(tile: String): List<HeldVersion> {
    val held = heldVersions(tile)
    if (!isMadeAgain(tile)) return held
    return held.filterNot { version -> (version.stored as? StoredTile.Old)?.program?.isLookOfBuiltin == false }
}

/** The account with `held` as all its programs; the setup of one that leaves stays for the saved card that has it. */
internal fun AccountContent.withStoredTiles(held: Map<String, StoredTile>): AccountContent {
    val written = held.setups().filter { (id, setup) -> id in tile_setups || setup != TileSetup() }
    return copy(tiles = held.old(), custom_tiles = held.new(), tile_setups = tile_setups + written)
}

/** Puts the program in the place of the one under this id, whatever its format was. */
fun AccountContent.withStoredTile(tile: String, stored: StoredTile): AccountContent = withStoredTiles(storedTiles + (tile to stored))

val SavedCard.storedTiles: Map<String, StoredTile> get() = stored(tiles, custom_tiles, tile_setups)

fun SavedCard.withStoredTiles(held: Map<String, StoredTile>): SavedCard =
    copy(tiles = held.old(), custom_tiles = held.new(), tile_setups = held.setups().filterValues { it != TileSetup() })

/** A version the agent put. Two devices may store one number at once, so `number` goes on past a repeated one. */
class HeldVersion internal constructor(
    val number: Int,
    val note: String,
    val putAt: Instant?,
    val stored: StoredTile,
    internal val key: String,
    internal val storedNumber: Int,
)

/** The versions of the tile in both formats, oldest first. */
fun AccountContent.heldVersions(tile: String): List<HeldVersion> {
    val old = tileVersions(tile).map { (number, draft) ->
        HeldVersion(number, draft.note, draft.put_at, StoredTile.Old(draft.program ?: TileProgram()), draftKey(tile, number), number)
    }
    val new = tile_versions.entries.filter { it.key.substringBeforeLast('/') == tile }.mapNotNull { (key, version) ->
        version.tile?.let { HeldVersion(version.number, version.note, version.put_at, StoredTile.New(it), key, version.number) }
    }
    val inOrder = (old + new).sortedWith(compareBy<HeldVersion> { it.storedNumber }.thenBy(byTime) { it.putAt }.thenBy { it.key })
    return inOrder.runningFold(null as HeldVersion?) { last, version ->
        val number = maxOf(version.storedNumber, (last?.number ?: 0) + 1)
        HeldVersion(number, version.note, version.putAt, version.stored, version.key, version.storedNumber)
    }.filterNotNull()
}

/** A version to store. `stamp` is 16 random hex digits, drawn before the edit: an edit may run twice. */
class NewVersion(val stored: StoredTile, val note: String, val putAt: Instant?, val stamp: String)

/**
 * Adds the next version of the tile, or rewrites the one it `replaces`; the oldest versions of all tiles make room for a new one.
 * What the card shows becomes a version first when none holds it, as with a tile that came with a whole card.
 */
fun AccountContent.withVersion(tile: String, version: NewVersion, replaces: Int? = null): AccountContent {
    val versions = heldVersions(tile)
    val replaced = versions.firstOrNull { it.number == replaces }
    if (replaced != null) {
        val left = copy(tile_drafts = tile_drafts - replaced.key, tile_versions = tile_versions - replaced.key)
        return left.holding(tile, left.freeNumber(tile, replaced.storedNumber), version)
    }
    val placed = storedTile(tile)?.untuned()
        ?.takeIf { on -> versions.none { it.stored.untuned() == on } && version.stored.untuned() != on }
    val kept = if (placed == null) this else withNext(tile, NewVersion(placed, "", version.putAt, placed.stamp()))
    return kept.withNext(tile, version)
}

private fun AccountContent.freeNumber(tile: String, wanted: Int) = generateSequence(wanted) { it + 1 }.first { draftKey(tile, it) !in tile_drafts }

// By the program, so two devices that keep the same one at once store one version.
private fun StoredTile.stamp(): String = when (this) {
    is StoredTile.Old -> ""
    is StoredTile.New -> CustomTile.ADAPTER.encodeByteString(tile).sha256().hex().take(STAMP_CHARS)
}

private fun AccountContent.withNext(tile: String, version: NewVersion): AccountContent {
    val next = (heldVersions(tile).lastOrNull()?.number ?: 0) + 1
    val newest = (tile_drafts.map { it.key to it.value.put_at } + tile_versions.map { it.key to it.value.put_at })
        .sortedByDescending { (_, at) -> at?.getEpochSecond() ?: 0 }
        .take(TILE_DRAFTS_MAX - 1)
        .mapTo(HashSet()) { it.first }
    val kept = copy(tile_drafts = tile_drafts.filterKeys { it in newest }, tile_versions = tile_versions.filterKeys { it in newest })
    return kept.holding(tile, next, version)
}

private fun AccountContent.holding(tile: String, number: Int, version: NewVersion): AccountContent = when (val stored = version.stored) {
    is StoredTile.Old -> {
        val draft = TileDraft(program = stored.program, note = version.note, put_at = version.putAt)
        copy(tile_drafts = tile_drafts + (draftKey(tile, number) to draft))
    }

    is StoredTile.New -> {
        val held = TileVersion(tile = stored.tile, note = version.note, put_at = version.putAt, number = number)
        copy(tile_versions = tile_versions + ("$tile/${version.stamp}" to held))
    }
}
