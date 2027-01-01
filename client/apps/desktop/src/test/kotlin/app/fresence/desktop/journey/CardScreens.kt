package app.fresence.desktop.journey

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isNotEnabled
import androidx.compose.ui.test.isPopup
import app.fresence.card.geometry.GridKind
import app.fresence.desktop.os.HostOs
import app.fresence.desktop.tileagent.AgentLaunch
import app.fresence.desktop.tileagent.AgentProgram
import app.fresence.desktop.tileagent.AgentSearch
import app.fresence.desktop.tileagent.Answer
import app.fresence.desktop.tileagent.SECRET_ENV
import app.fresence.desktop.tileagent.WISHES_TOOL
import app.fresence.model.scene.TileAgentState
import app.fresence.model.scene.TileRun
import app.fresence.ui.editor.GRID_TAG
import kotlinx.serialization.json.JsonArray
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
import kotlinx.serialization.json.putJsonObject
import org.jetbrains.skia.Image
import java.net.InetAddress
import java.net.Socket
import java.net.URI
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import kotlin.io.encoding.Base64
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteIfExists
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.assertEquals

private val EditCard = hasText("Edit card") and hasClickAction()
private val Use = hasText("Use") and hasClickAction()
private val Undo = hasText("Undo") and hasClickAction()
private val UndoOfATile = hasContentDescription("Undo") and hasClickAction()
private val RemoveTile = hasContentDescription("Remove") and hasClickAction()
private val KeepMine = hasText("Keep mine") and hasClickAction()
private val Send = hasContentDescription("Send") and hasClickAction()
private val InAskField = hasAnyAncestor(hasTestTag("ask-field"))
private val AddPhoto = hasContentDescription("Photo for the style", substring = true) and hasClickAction() and InAskField
private val TakePhotoOff = hasContentDescription("Remove", substring = true) and hasClickAction() and InAskField
private val AskMenu = hasTestTag("ask-menu")
internal val AskInput = hasSetTextAction() and InAskField
internal val TileInTheField = hasTestTag("ask-subject")
private const val SOCKET_TIMEOUT_MS = 20_000
private const val HTTP_OK = 200
private const val FRAMES_OF_A_TURNED_PANEL = 30

internal fun Device.opensTheEditor() = step("opens the card editor") {
    rightClicks(hasText(checkNotNull(model.me?.content?.main_card?.name)))
    press(EditCard)
}

internal fun Device.servesAnAgent() = step("serves the user's own agent") {
    engine { checkNotNull(customTiles.tileAgentHost).connect() }
    awaitsTheServedEndpoint()
}

/** A start of the app serves the endpoint after the home screen is shown. */
private fun Device.awaitsTheServedEndpoint() = await("served endpoint") { engine { customTiles.tileAgentHost?.state?.value } is TileAgentState.Serving }

private const val JOURNEY_AGENT = "journey-agent"

internal fun journeyAgentSearch(folder: Path) = AgentSearch(
    listOf(AgentProgram(JOURNEY_AGENT, "Helper", AgentLaunch(setOf(HostOs.current), arguments = { _, _, _ -> emptyList() }))),
    HostOs.current,
    folder.resolve("home"),
    mapOf("PATH" to folder.resolve("bin").toString()),
)

internal fun Device.installsAnAgentThatStaysAtWork() = step("installs an agent program that stays at work") {
    val program = agentFolder.resolve("bin").createDirectories().resolve(JOURNEY_AGENT)
    program.writeText(
        """
        #!/bin/sh
        cat > /dev/null
        rm -f '$agentLeaves'
        mkfifo '$agentLeaves'
        printf '%s' "${'$'}$SECRET_ENV" > '$agentSecret.new'
        mv '$agentSecret.new' '$agentSecret'
        cat '$agentLeaves' > /dev/null
        """.trimIndent() + "\n",
    )
    program.toFile().setExecutable(true)
}

internal const val AGENT_SIGN = "agent_sign"

internal val Device.agentSecret get() = agentFolder.resolve("secret")
private val Device.agentLeaves get() = agentFolder.resolve("leaves")

private fun Device.noRun() = engine { customTiles.tileAgentHost!!.run.value } !is TileRun.Drawing

/** The secret of the run the request starts, for [UsersAgent.runs]. */
internal fun Device.asksTheAgentItStarts(request: String): String {
    await("the last run over") { noRun() }
    agentSecret.deleteIfExists()
    asksInTheEditor(request)
    await("the agent started") { agentSecret.exists() }
    return agentSecret.readText()
}

/** The secret of the run the app started by itself, after the one that had `before`. */
internal fun Device.seesTheAgentStartAgain(before: String): String {
    await("the agent started again") { agentSecret.exists() && agentSecret.readText() != before }
    return agentSecret.readText()
}

internal fun Device.seesTheSign(words: String) = step("sees the sign \"$words\"") {
    await("the sign") { shows(hasTestTag(AGENT_SIGN) and hasContentDescription(words)) }
}

internal fun Device.seesTheAgentLeave() = step("sees the agent program end") {
    agentLeaves.writeText("")
    await("the run over") { noRun() }
}

internal fun Device.addsAPhotoToTheRequest(file: String) {
    val before = photosOfTheRequest()
    choosesNext(file)
    step("adds a photo to the request") {
        press(AskInput)
        press(AddPhoto)
        await("one more photo") { photosOfTheRequest() == before + 1 }
    }
}

internal fun Device.photosOfTheRequest() = count(TakePhotoOff)

internal fun Device.asksInTheEditor(request: String) = step("sends a request in the field") {
    typesInTheAskField(request)
    val before = wishes()
    press(Send)
    await("asked wish") { wishes().any { (id, wish) -> wish.made_at != before[id]?.made_at } }
}

internal fun Device.cannotSend() = step("cannot send") { await("Send that is off") { shows(Send and isNotEnabled()) } }

internal fun Device.opensTheChoiceOfAgents() = step("opens the choice of agents") {
    press(hasText("Helper") and hasClickAction() and InAskField)
    await("the choice of agents") { shows(AskMenu) }
}

internal fun Device.pressesTheAgentInTheChoice() = step("presses the agent") {
    press(hasContentDescription("Helper") and hasClickAction() and hasAnyAncestor(AskMenu))
}

internal fun Device.closesTheChoiceOfAgents() = step("closes the choice of agents") {
    pressesEscapeIn(isPopup())
    await("no choice of agents") { !shows(AskMenu) }
}

internal fun Device.choosesTheOwnTileOnTheCard() = step("chooses the own tile on the card") {
    touches(hasTestTag("$GRID_TAG:${GridKind.DETAIL}")) { click(Offset(width / 2f, height / 4f)) }
}

internal fun Device.letsGoOfTheOwnTile() = step("presses the chosen own tile again") {
    touches(hasTestTag("$GRID_TAG:${GridKind.DETAIL}")) { click(Offset(width / 2f, height / 4f)) }
}

internal fun Device.seesTheTileInTheField() = step("sees the chosen tile in the field") {
    await("the tile in the field") { shows(TileInTheField) }
}

internal fun Device.typesInTheAskField(text: String) = step("types in the field") { replacesText(AskInput, text) }

internal fun Device.seesInTheAskField(text: String) = step("sees \"$text\" in the field") {
    await("\"$text\" in the field") { count(hasText(text, substring = true) and InAskField) > 0 }
}

internal fun Device.seesThePlaceOfTheCard() = step("sees the place of the card") {
    await("a place for the card") { count(hasTestTag("ask-made")) > 0 }
}

internal fun Device.seesNoPlaceForATile() = step("sees no place for a tile") {
    var frames = 0
    await("a screen that has settled") { frames++ >= FRAMES_OF_A_TURNED_PANEL }
    assertEquals(0, count(hasTestTag("asked_tile")), "a request of no kind holds a place among the own tiles")
}

internal fun Device.isOfferedTheMadeCard() = step("is offered the made card") {
    await("offer") { shows(KeepMine) && shows(Use) }
}

internal fun Device.usesTheMadeCard() = step("uses the made card") { press(Use) }

internal fun Device.usesTwiceInARow() = step("presses Use twice in a row") { clicksTwice(Use) }

internal fun Device.undoes() = step("takes the set back") { press(Undo) }

internal fun Device.choosesTheFirstTileOfTheCard() = step("chooses the first tile of the card") {
    touches(hasTestTag("$GRID_TAG:${GridKind.ROW}")) { click(Offset(width / 8f, height / 2f)) }
}

internal fun Device.removesTheChosenTile() = step("removes the chosen tile") { press(RemoveTile) }

internal fun Device.takesTheTileBack() = step("takes the removed tile back") { press(UndoOfATile) }

internal fun Device.wishes() = model.me?.content?.tile_wishes.orEmpty()

internal fun Device.savedCards() = model.me?.content?.saved_cards.orEmpty()

internal fun Device.mainLayout() = model.me?.content?.main_card?.layout

internal class UsersAgent(private val computer: Device, private val secret: String? = null, private val address: String? = null) {
    /** The same calls as the program the app started with `secret` makes them. */
    fun runs(secret: String) = UsersAgent(computer, secret)

    private val serving get(): TileAgentState.Serving {
        computer.awaitsTheServedEndpoint()
        return computer.engine { customTiles.tileAgentHost!!.state.value as TileAgentState.Serving }
    }

    fun introducesItself(name: String) = computer.step("serves the agent that calls itself $name") {
        val answer = request("initialize") { putJsonObject("clientInfo") { put("name", name) } }
        check(answer.status == HTTP_OK) { "initialize: ${answer.status}" }
    }

    fun statusOfAPing() = request("ping") {}.status

    fun readsTheGuide() = call("tile_guide") {}

    fun waitingWishes() = call(WISHES_TOOL) {}

    fun namesACard(card: String) = call("request_kind") {
        put("id", card)
        put("kind", "card")
    }

    fun namesATile(tile: String) = call("request_kind") {
        put("id", tile)
        put("kind", "tile")
    }

    fun widthsOfThePicturesWith(card: String): List<Int> = answerOf("request_kind") {
        put("id", card)
        put("kind", "card")
    }.strings("data").map { picture -> Image.makeFromEncoded(Base64.decode(picture)).use { it.width } }

    fun draws(card: String?, tile: String, code: String, source: String? = null) = call("tile_put") {
        put("id", tile)
        card?.let { put("card", it) }
        put("size", "4x2")
        put("code", code)
        source?.let { put("source", it) }
    }

    /** For a call that waits for the user: the journey goes on acting while it is out. */
    fun startsDrawing(tile: String, code: String, source: String): CompletableFuture<String> = CompletableFuture.supplyAsync { draws(null, tile, code, source) }

    fun startsPlanning(card: String, row: JsonArray, detail: JsonArray): CompletableFuture<String> = startsCalling("plan_put") {
        put("id", card)
        put("main", "main")
        put("row", row)
        put("detail", detail)
    }

    fun startsAsking(id: String, questions: JsonArray): CompletableFuture<String> = startsCalling("ask") {
        put("id", id)
        put("questions", questions)
    }

    private fun startsCalling(tool: String, arguments: JsonObjectBuilder.() -> Unit): CompletableFuture<String> = CompletableFuture.supplyAsync {
        request("tools/call") {
            put("name", tool)
            put("arguments", buildJsonObject(arguments))
        }.body
    }

    fun listsTiles(card: String) = call("tile_list") { put("id", card) }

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

    private fun call(tool: String, arguments: JsonObjectBuilder.() -> Unit) = answerOf(tool, arguments).strings("text").joinToString("\n")

    private fun answerOf(tool: String, arguments: JsonObjectBuilder.() -> Unit): JsonObject = computer.step("serves $tool to the agent") {
        val result = request("tools/call") {
            put("name", tool)
            put("arguments", buildJsonObject(arguments))
        }.result
        check(result["isError"] != JsonPrimitive(true)) { "$tool: ${result.strings("text")}" }
        result
    }

    private fun JsonObject.strings(key: String) = getValue("content").jsonArray.mapNotNull { it.jsonObject[key]?.jsonPrimitive?.content }

    private fun request(method: String, params: JsonObjectBuilder.() -> Unit): Answer {
        val body = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", 1)
            put("method", method)
            put("params", buildJsonObject(params))
        }.toString()
        val port = URI(address ?: serving.url).port
        val bytes = body.encodeToByteArray()
        val head = listOf(
            "POST /mcp HTTP/1.1",
            "Host: 127.0.0.1:$port",
            "Authorization: Bearer ${secret ?: serving.token}",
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
        return Answer(raw.substringAfter(" ").take(3).toInt(), raw.substringAfter("\r\n\r\n"), raw.substringBefore("\r\n\r\n"))
    }
}
