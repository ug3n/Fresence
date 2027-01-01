package app.fresence.client.tiles

import app.fresence.client.store.bundledBytes
import app.fresence.model.scene.CardMakeup
import fresence.content.v1.CanvasOp
import fresence.content.v1.Outline
import fresence.content.v1.TileArt

private const val STYLES_HEAD = """## Styles

`style: "<id>"` in `tile({ ... })` takes the helpers of a style pack. An id that is not listed here is refused. A tile keeps
the version it was written with."""

/** The chapters are a part of released packs and stay as they are. */
private const val STYLES_IN_NEW_API = "The short programs in the chapters show only the call of the helper: " +
    "yours has `api: 2` and `facts` too, and counts in `record`."

/** A released `styles/<id>@<version>` folder is never changed or dropped: tiles that stand name it. */
internal object TileStyles {
    val ids: List<String> by lazy { resource("styles.txt").lines().filter(String::isNotEmpty) }

    fun chapters(newApi: Boolean): String =
        ids.joinToString("\n", prefix = "${if (newApi) "$STYLES_HEAD $STYLES_IN_NEW_API" else STYLES_HEAD}\n\n") { resource("styles/$it/style.md") }

    private val kits by lazy { ids.associateWith { lazy { resource("styles/$it/kit.js") } } }

    /** The body of a function that gives the pack's helpers by name. */
    fun kit(style: String): String? = kits[style]?.value

    private val arts by lazy { ids.associateWith { lazy { readArt(it) } } }

    fun art(style: String): PackArt? = arts[style]?.value

    private fun readArt(style: String): PackArt? = bundledBytes("tiles/styles/$style/art.pb")?.let { PackArt(style, TileArt.ADAPTER.decode(it)) }

    fun samples(style: String): List<StyleSample> = StyleSheet.entries.mapNotNull { sheet ->
        bundledBytes("tiles/styles/$style/samples/${sheet.file}.webp")?.let { StyleSample(style, sheet, it) }
    }
}

enum class StyleSheet(internal val file: String, internal val shows: String) {
    LOOKS("looks", "accepted tiles"),
    SUBJECTS("subjects", "other subjects drawn by the same hand"),
}

class StyleSample(style: String, val sheet: StyleSheet, val webp: ByteArray) {
    val label = "Style sample of $style: ${sheet.shows}. Take the line, the lettering and the density. " +
        "Do not take the scene, the subject or the words: those come from the user's request."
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
        val id = known(style)
        return "Card style: $id. A new tile writes `style: \"$id\"` in tile({ ... }), unless the user asks for another look."
    }

    fun samples(cardStyle: String?): List<StyleSample> = TileStyles.samples(known(cardStyle))

    private fun known(style: String?): String = style?.takeIf { it in TileStyles.ids } ?: EMPTY_CARD_STYLE

    private fun taught(name: String, newApi: Boolean): String = resource(if (newApi) "api2/$name" else name)

    /** For an agent, which has the tools of Fresence and sees its drawing. */
    fun text(newApi: Boolean = TileApi.open): String = "${taught("guide.md", newApi)}\n${resource("agent.md")}\n${TileStyles.chapters(newApi)}"

    /** For a chat, which only answers and is often a small model: `widget` lays the tile out, the chat names the subject. */
    fun chatText(newApi: Boolean = TileApi.open): String = taught("chat.md", newApi).trimEnd()

    fun example(name: String, newApi: Boolean = TileApi.open): String? = name.takeIf { it in examples }?.let { taught("examples/$it.js", newApi) }

    /** The source part of an example, empty when it has none. */
    fun exampleSource(name: String, newApi: Boolean = TileApi.open): String = if (name in sourced) taught("examples/$name.source.js", newApi) else ""

    /** How a whole card is made; the caller lists the built-in tiles where `{kinds}` stands. */
    fun card(makeup: CardMakeup, newApi: Boolean = TileApi.open): String {
        val suffix = when (makeup) {
            CardMakeup.MIX -> ""
            CardMakeup.OWN -> "-own"
        }
        val plan = if (newApi) "api2/card-plan.md" else "card-plan$suffix.md"
        return "${taught("card-format$suffix.md", newApi)}${resource(plan)}"
    }
}
