package app.fresence.desktop.journey

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import app.fresence.desktop.tileagent.Answer
import app.fresence.model.scene.TileAgentState
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.net.InetAddress
import java.net.Socket
import java.net.URI

private val EditCard = hasText("Edit card") and hasClickAction()
private val Gallery = hasText("Make your own")
private val CardPill = hasText("Card") and hasClickAction()
private val Use = hasText("Use") and hasClickAction()
private val Undo = hasText("Undo") and hasClickAction()
private const val SOCKET_TIMEOUT_MS = 20_000

internal fun Device.opensTheEditor() = step("opens the card editor") {
    rightClicks(hasText(checkNotNull(model.me?.content?.main_card?.name)))
    press(EditCard)
}

internal fun Device.opensTheCardFactory() = step("opens the card factory") {
    pressInTheList(Gallery, Gallery)
    press(CardPill)
}

internal fun Device.servesAnAgent() = step("serves the user's own agent") {
    engine { checkNotNull(customTiles.tileAgentHost).connect() }
    await("served endpoint") { engine { customTiles.tileAgentHost?.state?.value } is TileAgentState.Serving }
}

internal fun Device.usesTwiceInARow() = step("presses Use twice in a row") { clicksTwice(Use) }

internal fun Device.undoes() = step("takes the set back") { press(Undo) }

internal fun Device.wishes() = model.me?.content?.tile_wishes.orEmpty()

internal fun Device.savedCards() = model.me?.content?.saved_cards.orEmpty()

internal fun Device.mainLayout() = model.me?.content?.main_card?.layout

internal class UsersAgent(private val computer: Device) {
    private val serving get() = computer.engine { customTiles.tileAgentHost!!.state.value as TileAgentState.Serving }

    fun looks() = call("tile_wishes") {}

    fun draws(card: String, tile: String, code: String, source: String? = null) = call("tile_put") {
        put("id", tile)
        put("card", card)
        put("size", "4x2")
        put("code", code)
        source?.let { put("source", it) }
    }

    fun puts(card: String, name: String?, tile: String = "main", row: Boolean = true) = call("card_put") {
        put("id", card)
        name?.let { put("name", it) }
        put("plan", "what the card shows")
        put("row", buildJsonArray { if (row) add(cell("clock", null, cols = 1, rows = 1)) })
        put("detail", buildJsonArray { add(cell("own", tile, cols = 4, rows = 2)) })
    }

    private fun cell(kind: String, id: String?, cols: Int, rows: Int) = buildJsonObject {
        put("kind", kind)
        id?.let { put("id", it) }
        put("col", 0)
        put("row", 0)
        put("cols", cols)
        put("rows", rows)
    }

    private fun call(tool: String, arguments: JsonObjectBuilder.() -> Unit): String = computer.step("serves $tool to the agent") {
        val body = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", 1)
            put("method", "tools/call")
            put(
                "params",
                buildJsonObject {
                    put("name", tool)
                    put("arguments", buildJsonObject(arguments))
                },
            )
        }.toString()
        val result = post(body)
        val text = result.getValue("content").jsonArray.mapNotNull { it.jsonObject["text"]?.jsonPrimitive?.content }.joinToString("\n")
        check(result["isError"] != JsonPrimitive(true)) { "$tool: $text" }
        text
    }

    private fun post(body: String): JsonObject {
        val port = URI(serving.url).port
        val bytes = body.encodeToByteArray()
        val head = listOf(
            "POST /mcp HTTP/1.1",
            "Host: 127.0.0.1:$port",
            "Authorization: Bearer ${serving.token}",
            "Content-Type: application/json",
            "Content-Length: ${bytes.size}",
            "Mcp-Session-Id: journey",
            "Connection: close",
        ).joinToString("\r\n", postfix = "\r\n\r\n")
        val raw = Socket(InetAddress.getByName("127.0.0.1"), port).use {
            it.soTimeout = SOCKET_TIMEOUT_MS
            it.getOutputStream().write(head.encodeToByteArray() + bytes)
            it.getInputStream().readBytes().decodeToString()
        }
        return Answer(raw.substringAfter(" ").take(3).toInt(), raw.substringAfter("\r\n\r\n"), raw.substringBefore("\r\n\r\n")).result
    }
}
