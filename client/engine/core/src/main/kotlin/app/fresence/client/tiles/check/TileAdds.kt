package app.fresence.client.tiles.check

import app.fresence.client.tiles.AddFault
import app.fresence.client.tiles.TileDeclaration
import app.fresence.client.tiles.TileLook
import app.fresence.client.tiles.fieldValue
import app.fresence.client.tiles.takes
import app.fresence.model.fits
import fresence.content.v1.TileRecord
import kotlinx.serialization.json.JsonObject

/** The first field of what `add` of [act] returned that the app would not store; [asked] is the one the person fills. */
internal fun TileDeclaration.addFault(act: String, returned: JsonObject, asked: String?): TileLook.BadAdd? =
    returned.entries.filter { it.key != asked }.firstNotNullOfOrNull { (name, json) ->
        val field = record[name]
        val value = field?.let { fieldValue(it.type, json) }
        val wrong = when {
            field == null -> AddFault.UNDECLARED
            value == null || !field.takes(value) -> AddFault.WRONG_TYPE
            !TileRecord(fields = mapOf(name to value)).fits() -> AddFault.TOO_LONG
            else -> null
        }
        wrong?.let { TileLook.BadAdd(act, name, it) }
    }
