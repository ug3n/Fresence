package app.fresence.client.tiles

import app.fresence.model.scene.CardMakeup

/** What an agent or an AI app reads before it writes a tile. */
object TileGuide {
    val examples = listOf("coffee", "review", "gpu", "water", "trip")
    private val sourced = setOf("review", "gpu")

    /** For an agent, which has the tools of Fresence and sees its drawing. */
    fun text(): String = "${resource("guide.md")}\n${resource("agent.md")}"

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
