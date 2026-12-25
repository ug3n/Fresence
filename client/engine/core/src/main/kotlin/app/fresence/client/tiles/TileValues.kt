package app.fresence.client.tiles

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

/** A google.protobuf.Struct as Wire holds it. */
internal fun Map<String, *>?.toJson(): JsonObject = JsonObject(orEmpty().mapValues { (_, value) -> jsonOf(value) })

internal fun JsonObject.toStruct(): Map<String, *> = mapValues { (_, value) -> structOf(value) }

/** One order of keys at every depth, however the object was put together. */
internal fun JsonObject.sortedByKey(): JsonObject = JsonObject(keys.sorted().associateWith { sortedByKey(getValue(it)) })

private fun sortedByKey(value: JsonElement): JsonElement = when (value) {
    is JsonObject -> value.sortedByKey()
    is JsonArray -> JsonArray(value.map(::sortedByKey))
    is JsonPrimitive -> value
}

private fun jsonOf(value: Any?): JsonElement = when (value) {
    is Map<*, *> -> JsonObject(value.entries.associate { (key, held) -> key.toString() to jsonOf(held) })
    is List<*> -> JsonArray(value.map(::jsonOf))
    is String -> JsonPrimitive(value)
    is Boolean -> JsonPrimitive(value)
    is Number -> JsonPrimitive(value)
    else -> JsonNull
}

private fun structOf(value: JsonElement): Any? = when (value) {
    is JsonObject -> value.toStruct()
    is JsonArray -> value.map(::structOf)
    is JsonNull -> null
    is JsonPrimitive -> if (value.isString) value.content else value.booleanOrNull ?: value.doubleOrNull
}
