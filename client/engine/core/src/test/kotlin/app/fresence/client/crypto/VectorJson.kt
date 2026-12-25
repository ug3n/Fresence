package app.fresence.client.crypto

import app.fresence.client.vectorText
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okio.ByteString
import okio.ByteString.Companion.decodeBase64

internal fun vectors(name: String): List<JsonObject> = Json.parseToJsonElement(vectorText(name)).jsonArray.map { it.jsonObject }

internal fun JsonObject.objects(field: String): List<JsonObject> = get(field)?.jsonArray?.map { it.jsonObject } ?: emptyList()

internal fun JsonObject.text(field: String): String = getValue(field).jsonPrimitive.content

internal fun b64(text: String): ByteString = text.decodeBase64() ?: error("not base64url: $text")

internal fun JsonObject.bytes(field: String): ByteString = b64(text(field))
