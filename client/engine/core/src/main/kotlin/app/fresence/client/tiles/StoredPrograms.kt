package app.fresence.client.tiles

import app.fresence.client.store.deflated
import app.fresence.client.store.inflated
import app.fresence.model.AccountContent
import app.fresence.model.StoredTile
import app.fresence.model.heldVersions
import app.fresence.model.programFits
import app.fresence.model.storedTile
import app.fresence.model.tileOrigin
import app.fresence.protocol.TILE_CODE_MAX_BYTES
import app.fresence.protocol.TILE_CODE_MAX_PACKED_BYTES
import app.fresence.protocol.TILE_CODE_MAX_UNPACKED_BYTES
import app.fresence.protocol.TILE_SOURCE_MAX_BYTES
import fresence.content.v1.CustomTile
import fresence.content.v1.FieldValue
import fresence.content.v1.InputChoice
import fresence.content.v1.TileChoice
import fresence.content.v1.TileOrigin
import fresence.content.v1.TileProgram
import fresence.content.v1.TileSetup
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8

private const val KEPT_CODES = 32

/** The `api` of a program in the new format, whose bounds are the wider ones. */
internal const val NEW_API = 2

private object UnpackedCodes {
    private val kept = MutableStateFlow<Map<ByteString, String>>(emptyMap())

    fun of(packed: ByteString): String = kept.value[packed] ?: unpacked(packed).also { code ->
        kept.update { held -> (if (held.size < KEPT_CODES) held else held - held.keys.first()) + (packed to code) }
    }

    private fun unpacked(packed: ByteString): String {
        if (packed.size > TILE_CODE_MAX_PACKED_BYTES) return ""
        return inflated(packed, TILE_CODE_MAX_UNPACKED_BYTES)?.utf8().orEmpty()
    }
}

/** Code that does not unpack is empty: the tile stays in the account and fails to start. */
fun StoredTile.program(): TileProgram = when (this) {
    is StoredTile.Old -> program

    is StoredTile.New -> TileProgram(
        name = tile.name,
        request = tile.request,
        code = UnpackedCodes.of(tile.code),
        knobs = setup.knobs.toStruct(),
        living = setup.living,
        tone = tile.tone,
        source = tile.source,
        choices = setup.choices.mapValues { (_, choice) -> TileChoice(from = choice.from, computer = choice.computer) },
    )
}

/** For a new program only: one the account holds goes through [setLike], which keeps its bytes. */
internal fun TileProgram.packed(answers: TileSetup = TileSetup()): StoredTile {
    val code = code
    return StoredTile.New(CustomTile(name = name, request = request, code = deflated { it.writeUtf8(code) }, source = source)).setLike(this, answers)
}

/** `answers` has to be the setup the account holds inside the edit, or an old goal comes back. */
internal fun StoredTile.setLike(set: TileProgram, answers: TileSetup): StoredTile = when (this) {
    is StoredTile.Old -> StoredTile.Old(program.copy(knobs = set.knobs, living = set.living, tone = set.tone, choices = set.choices))

    is StoredTile.New -> StoredTile.New(
        tile.copy(tone = set.tone),
        answers.copy(
            knobs = set.knobs.toFields(),
            living = set.living,
            choices = set.choices.mapValues { (_, choice) -> InputChoice(from = choice.from, computer = choice.computer) },
        ),
    )
}

/** A put program in the form its `api` is stored in. */
internal fun TileProgram.storedAs(api: Int?): StoredTile = if (api == null) StoredTile.Old(this) else packed()

/** Why the account has no place for a program of `api`. */
internal fun sizeRefusal(code: String, source: String, api: Int?): String? {
    val bytes = code.encodeUtf8()
    val fits = if (api == null) {
        bytes.size + source.encodeUtf8().size <= TILE_CODE_MAX_BYTES
    } else {
        programFits(deflated { it.write(bytes) }.size, bytes.size, source)
    }
    return when {
        fits -> null

        api == null -> "tile.js and source.js together are over $TILE_CODE_MAX_BYTES bytes"

        else ->
            "the program is too large: tile.js may have $TILE_CODE_MAX_UNPACKED_BYTES bytes and $TILE_CODE_MAX_PACKED_BYTES packed, " +
                "source.js $TILE_SOURCE_MAX_BYTES"
    }
}

/** Where a tile taken from another person came from, in whatever form the account still has it; null for the owner's own. */
internal fun AccountContent.originOf(tile: String): TileOrigin? {
    fun Map<String, CustomTile>.ofTile() = filterKeys { it.tileOrigin == tile.tileOrigin }.values
    val versions = tile_versions.filterKeys { it.substringBeforeLast('/').tileOrigin == tile.tileOrigin }.values
        .sortedByDescending { it.number }.mapNotNull { it.tile }
    val inSets = saved_cards.values.flatMap { it.custom_tiles.ofTile() }
    return (listOfNotNull(custom_tiles[tile]) + custom_tiles.ofTile() + versions + inSets).firstNotNullOfOrNull { it.origin }
}

/** The program as one of `tile`: without the origin of a taken tile it would count as the owner's own and reach the home network. */
internal fun StoredTile.keepingOrigin(held: AccountContent, tile: String): StoredTile = when (this) {
    is StoredTile.Old -> this
    is StoredTile.New -> if (this.tile.origin != null) this else copy(tile = this.tile.copy(origin = held.originOf(tile)))
}

/** The old format has no place for the origin of a taken tile. With `newOnly` it is left to looks of built-in tiles. */
internal fun AccountContent.formatRefusal(tile: String, declared: TileDeclaration, newOnly: Boolean): String? = when {
    declared.api != null -> null
    originOf(tile) != null -> "the tile was taken from another person: its program has to declare `api: 2`"
    newOnly && declared.lookOf == null -> "the program does not declare `api: 2`: write the tile anew in the form the guide teaches"
    else -> null
}

/** The setup of the tile the account holds. */
internal fun AccountContent.setupOf(tile: String): TileSetup = tile_setups[tile] ?: TileSetup()

/** The setup the stored program came with; an old one keeps what the owner set in the program. */
internal val StoredTile.ownSetup: TileSetup get() = (this as? StoredTile.New)?.setup ?: TileSetup()

/** The program of a version, or of the one on the card when no number is given. */
internal fun AccountContent.storedTile(tile: String, version: Int?): StoredTile? =
    if (version == null) storedTile(tile) else heldVersions(tile).firstOrNull { it.number == version }?.stored

private fun Map<String, FieldValue>.toStruct(): Map<String, *>? =
    mapNotNull { (id, value) -> (value.number ?: value.on ?: value.choice ?: value.text)?.let { id to it } }.toMap().ifEmpty { null }

private fun Map<String, *>?.toFields(): Map<String, FieldValue> = orEmpty().mapNotNull { (id, value) ->
    when (value) {
        is Number -> FieldValue(number = value.toDouble())
        is Boolean -> FieldValue(on = value)
        is String -> FieldValue(choice = value)
        else -> null
    }?.let { id to it }
}.toMap()
