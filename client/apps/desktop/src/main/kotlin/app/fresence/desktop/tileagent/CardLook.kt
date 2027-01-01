package app.fresence.desktop.tileagent

import app.fresence.client.runtime.Logger
import app.fresence.client.tiles.TileBench
import app.fresence.model.AppModel
import app.fresence.model.incognitoInEffect
import app.fresence.model.scene.CanvasSlot
import app.fresence.model.scene.TILE_PREFIX
import app.fresence.model.scene.ownTileRef
import app.fresence.model.scene.programTile
import app.fresence.ui.model.cardOnShow
import fresence.content.v1.TileArt
import fresence.content.v1.Widget
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonArrayBuilder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

internal const val CARD_LOOK_TOOL = "card_look"

internal fun JsonArrayBuilder.cardLookTool() = tool(
    CARD_LOOK_TOOL,
    "The user's own card as it is on show now: a picture, light and dark, with the values on show, and the layout as " +
        "$CARD_PUT_TOOL takes it. You see these values, such as the track, the open app and the battery. " +
        "Photos and clips are placeholders. Reads only.",
) {}

private const val OWN_ELSEWHERE =
    "An own tile here belongs to this card: $CARD_PUT_TOOL does not take it into a card with another id, put its program there again."

internal class CardLook(
    private val bench: TileBench,
    private val log: Logger,
    private val model: () -> AppModel?,
    private val canvases: () -> Map<CanvasSlot, TileArt>,
) {
    suspend fun look(): ToolResult {
        val held = model()
        val content = held?.me?.content ?: return ToolResult("There is no card yet: the user has no account on this computer.", failed = true)
        val layout = content.main_card?.layout
        val strips = listOf("row" to layout?.row.orEmpty(), "detail" to layout?.detail.orEmpty())
        val widgets = strips.flatMap { it.second }
        if (widgets.isEmpty()) return ToolResult("The user's card is empty, it has no tiles.")
        val perRoom = widgets.mapNotNull { it.programTile }.distinct().filter { bench.drawsPerRoom(it) }.toSet()
        val now = bench.cards.now()
        val incognito = incognitoInEffect(content, now) != null
        val text = text(strips, perRoom, incognito)
        val picture = try {
            cardPicture(checkNotNull(cardOnShow(held, now, perRoom.mapTo(HashSet()) { TILE_PREFIX + it })), now, canvases())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.warn("card_picture_failed", cause = e)
            null
        }
        return ToolResult(text, image = picture)
    }

    private fun text(strips: List<Pair<String, List<Widget>>>, perRoom: Set<String>, incognito: Boolean): String {
        val placeholders = mutableListOf<String>()
        val grids = buildJsonObject {
            strips.forEach { (strip, widgets) ->
                val tiles = widgets.mapNotNull { widget ->
                    val tile = cardGrid("", listOf(widget)).firstOrNull()?.jsonObject
                    val name = when {
                        widget.photos != null -> "photos"
                        widget.programTile in perRoom -> "own tile ${widget.programTile}, drawn with friends' names"
                        tile == null -> "a tile $CARD_PUT_TOOL does not make"
                        else -> null
                    }
                    name?.let { placeholders += "$it, ${widget.spot()} in $strip" }
                    tile?.takeIf { name == null }?.withBareId()
                }
                put(strip, JsonArray(tiles))
            }
        }
        val hidden = if (incognito) "\nIncognito is on: the card hides everything, the picture has no values." else ""
        val held = if (placeholders.isEmpty()) "" else "\n\nPlaceholders, not shown to you:${placeholders.joinToString("") { "\n- $it" }}"
        val own = if (strips.any { strip -> strip.second.any { it.ownTileRef != null } }) "\n\n$OWN_ELSEWHERE" else ""
        return "The user's card as it is on show now.$hidden\n\nLayout, as $CARD_PUT_TOOL takes it:\n$grids$held$own"
    }

    private fun Widget.spot(): String = place?.let { "${it.cols}x${it.rows} at ${it.col},${it.row}" } ?: "unplaced"

    private fun JsonObject.withBareId(): JsonObject {
        val id = string("id") ?: return this
        return JsonObject(this + ("id" to JsonPrimitive(id.removePrefix(TILE_PREFIX))))
    }
}
