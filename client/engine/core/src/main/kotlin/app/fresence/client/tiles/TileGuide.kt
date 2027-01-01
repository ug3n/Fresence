package app.fresence.client.tiles

import app.fresence.client.store.bundledBytes
import app.fresence.model.scene.CardMakeup
import fresence.content.v1.CanvasOp
import fresence.content.v1.Outline
import fresence.content.v1.TileArt
import kotlinx.serialization.json.JsonPrimitive

private const val STYLES_HEAD = """## Styles

`style: "<id>"` in `tile({ ... })` takes the helpers of a style pack. An id that is not listed here is refused. A tile keeps
the version it was written with."""

/** A released `styles/<id>@<version>` folder is never changed or dropped: tiles that stand name it. */
internal object TileStyles {
    val ids: List<String> by lazy { resource("styles.txt").lines().filter(String::isNotEmpty) }

    fun chapters(): String = ids.joinToString("\n", prefix = "$STYLES_HEAD\n\n") { resource("styles/$it/style.md") }

    fun script(): String = ids.joinToString("", prefix = "const __packs = {\n", postfix = "};") {
        "${JsonPrimitive(it)}: () => {\n${resource("styles/$it/kit.js")}\n},\n"
    }

    private val arts by lazy { ids.associateWith { lazy { readArt(it) } } }

    fun art(style: String): PackArt? = arts[style]?.value

    private fun readArt(style: String): PackArt? = bundledBytes("tiles/styles/$style/art.pb")?.let { PackArt(style, TileArt.ADAPTER.decode(it)) }
}

/** Drawings a pack ships ready, one per canvas of `art` and named by its id: a run places them without drawing them. */
internal class PackArt(val style: String, art: TileArt) {
    val outlines: List<Outline> = art.outlines
    val drawings: Map<String, List<CanvasOp>> =
        art.sizes.flatMap { it.scene?.nodes.orEmpty() }.mapNotNull { node -> node.canvas?.let { node.id to it.ops } }.toMap()
}

/** What an agent or an AI app reads before it writes a tile. */
object TileGuide {
    val examples = listOf("coffee", "review", "gpu", "water", "trip")
    private val sourced = setOf("review", "gpu")
    private const val EMPTY_CARD_STYLE = "material@1"

    /** The style packs of this build, as `Layout.style` names them. */
    val styles: List<String> get() = TileStyles.ids

    /** What the agent is told before a new tile of a card whose `Layout.style` is `style`. */
    fun cardStyle(style: String?): String {
        val id = style?.takeIf { it in TileStyles.ids } ?: EMPTY_CARD_STYLE
        return "Card style: $id. A new tile writes `style: \"$id\"` in tile({ ... }), unless the user asks for another look."
    }

    /** For an agent, which has the tools of Fresence and sees its drawing. */
    fun text(): String = "${resource("guide.md")}\n${resource("agent.md")}\n${TileStyles.chapters()}"

    /** For a chat, which only answers and is often a small model: `widget` lays the tile out, the chat names the subject. */
    fun chatText(): String = resource("chat.md").trimEnd()

    fun example(name: String): String? = name.takeIf { it in examples }?.let { resource("examples/$it.js") }

    /** The source part of an example, empty when it has none. */
    fun exampleSource(name: String): String = if (name in sourced) resource("examples/$name.source.js") else ""

    /** How a whole card is made; the caller lists the built-in tiles where `{kinds}` stands. */
    fun card(makeup: CardMakeup): String {
        val suffix = when (makeup) {
            CardMakeup.MIX -> ""
            CardMakeup.OWN -> "-own"
        }
        return "${resource("card-format$suffix.md")}${resource("card-plan$suffix.md")}"
    }
}
