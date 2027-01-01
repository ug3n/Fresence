package app.fresence.client.tiles

import app.fresence.client.store.deflated
import app.fresence.client.store.inflated
import app.fresence.model.StoredTile
import app.fresence.protocol.TILE_CODE_MAX_PACKED_BYTES
import app.fresence.protocol.TILE_CODE_MAX_UNPACKED_BYTES
import fresence.content.v1.CustomTile
import fresence.content.v1.FieldValue
import fresence.content.v1.InputChoice
import fresence.content.v1.TileChoice
import fresence.content.v1.TileProgram
import fresence.content.v1.TileSetup
import okio.ByteString

private const val KEPT_CODES = 32

private object UnpackedCodes {
    private val kept = object : LinkedHashMap<ByteString, String>(KEPT_CODES, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<ByteString, String>) = size > KEPT_CODES
    }

    fun of(packed: ByteString): String = synchronized(kept) { kept[packed] } ?: unpacked(packed).also { synchronized(kept) { kept[packed] = it } }

    private fun unpacked(packed: ByteString): String {
        if (packed.size > TILE_CODE_MAX_PACKED_BYTES) return ""
        return inflated(packed, TILE_CODE_MAX_UNPACKED_BYTES)?.utf8().orEmpty()
    }
}

/** Code that does not unpack is empty: the tile stays in the account and fails to start. */
internal fun StoredTile.program(): TileProgram = when (this) {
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
