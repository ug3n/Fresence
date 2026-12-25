package app.fresence.model

import fresence.content.v1.Card
import fresence.content.v1.Incognito
import fresence.content.v1.IntegrationKey
import fresence.content.v1.PersonSettings
import fresence.content.v1.PrivateContent
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okio.ByteString
import okio.ByteString.Companion.decodeHex
import java.io.File
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import fresence.content.v1.AccountContent as ContentBlob

// Runs every protocol/tests/cases/account/*.json: three states of one blob in, the merged state out.
class AccountVectorsTest {
    private val dir = File("../../../protocol/tests/cases/account")

    @Test
    fun everyVectorMergesToItsExpectedState() {
        val files = dir.listFiles { file -> file.extension == "json" }.orEmpty().sorted()
        assertTrue(files.count { it.name.startsWith("content--") } >= 10, "content vectors in ${dir.absolutePath}")
        assertTrue(files.count { it.name.startsWith("private--") } >= 10, "private vectors in ${dir.absolutePath}")
        val failures = files.mapNotNull { file ->
            runCatching { run(Json.parseToJsonElement(file.readText()).jsonObject) }.exceptionOrNull()?.let { "${file.name}: ${it.message}" }
        }
        assertEquals(emptyList(), failures)
    }

    private fun run(vector: JsonObject) {
        val (base, mine, theirs, expect) = listOf("base", "mine", "theirs", "expect").map { vector.getValue(it).jsonObject }
        when (val blob = vector.text("blob")) {
            "content" -> assertEquals(contentOf(expect), mergeContentBlob(contentOf(base), contentOf(mine), contentOf(theirs)))
            "private" -> assertEquals(privateOf(expect), mergePrivateBlob(privateOf(base), privateOf(mine), privateOf(theirs)))
            else -> error("unknown blob $blob")
        }
    }

    private fun contentOf(o: JsonObject) = ContentBlob(
        main_card = o["main_card"]?.jsonObject?.let(::card),
        room_cards = o["room_cards"]?.jsonObject?.mapValues { card(it.value.jsonObject) }.orEmpty(),
        settings = o["chess_user"]?.jsonPrimitive?.content?.let { PersonSettings(chess_user = it) },
        packs_hidden = o.list("packs_hidden").map { it.jsonPrimitive.content },
        room_incognito = o["room_incognito"]?.jsonObject?.mapValues { Incognito(note = it.value.jsonPrimitive.content) }.orEmpty(),
        slot_secret = o.bytes("slot_secret"),
        name_secret = o.bytes("name_secret"),
    )

    private fun privateOf(o: JsonObject) = PrivateContent(
        feedback_devices = o["feedback_devices"]?.jsonObject?.mapValues { it.value.jsonPrimitive.content }.orEmpty(),
        feedback_seen = o["feedback_seen"]?.jsonObject?.mapValues { Instant.parse(it.value.jsonPrimitive.content) }.orEmpty(),
        keys = o.list("keys").map { key(it.jsonObject) },
    )

    private fun card(o: JsonObject) = Card(name = o.text("name"))

    private fun key(o: JsonObject) = IntegrationKey(
        provider = o.text("provider"),
        key = o.text("key"),
    )

    private fun JsonObject.flag(field: String): Boolean = this[field]?.jsonPrimitive?.booleanOrNull ?: false

    private fun JsonObject.text(field: String): String = getValue(field).jsonPrimitive.content

    private fun JsonObject.list(field: String): JsonArray = this[field]?.jsonArray ?: JsonArray(emptyList())

    private fun JsonObject.bytes(field: String): ByteString = this[field]?.jsonPrimitive?.content?.decodeHex() ?: ByteString.EMPTY
}
