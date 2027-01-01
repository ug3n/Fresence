package app.fresence.desktop.journey

import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import app.fresence.model.scene.KnobValue
import app.fresence.model.scene.TileLook
import app.fresence.model.scene.TileSetup
import app.fresence.model.scene.TileSize
import kotlinx.coroutines.flow.first
import kotlin.test.Test

private const val PROGRAM = """tile({
  api: 2,
  name: "Cups",
  settings: { nick: { type: "text", label: "Nick", value: "anna" }, goal: { type: "number", label: "Goal", unit: "cups", max: 20 } },
  knobs: { mood: { label: "Mood", choices: ["calm", "high"], value: "calm" } },
  sample: {},
  record: { said: { type: "text", label: "Said" } },
  on: { log: { label: "log", add: ({ settings, knobs }) => ({ said: settings.nick + " " + knobs.mood }) } },
  render: ({ settings }) => [text("nick " + (settings.nick ?? "-"), 16, 16, 12), text("goal " + (settings.goal ?? "-"), 16, 48, 12)],
});"""

private const val TYPED_CHARS = 300
private const val KEPT_CHARS = 200

private fun field(label: String) = hasContentDescription(label) and hasSetTextAction()

class TileProgramSettingsJourneyTest {
    @Test
    fun theSettingsOfAProgramAreKeptAndDrawn() = journey("the settings of a program tile", computer("ann")) { (ann) ->
        val tile = ann.usesAProgramWithSettings(UsersAgent(ann))
        ann.seesDrawn("nick anna")
        ann.choosesTheOwnTileOnTheCard()

        ann.fillsIn("Goal", "99")
        ann.await("the most the program allows") { ann.setting(tile, "goal")?.number == 20.0 }
        ann.seesDrawn("goal 20")
        ann.fillsIn("Nick", "bob")
        ann.await("the nick kept") { ann.setting(tile, "nick")?.text == "bob" }
        ann.seesDrawn("nick bob")
        ann.addsByTheTileInAHighMood(tile)
        ann.await("what add read of the person") { ann.said(tile) == listOf("bob high") }

        ann.typesIn("Nick", "x".repeat(TYPED_CHARS))
        ann.letsGoOfTheOwnTile()
        ann.await("a long nick cut and kept on leaving") { ann.setting(tile, "nick")?.text == "x".repeat(KEPT_CHARS) }

        ann.choosesTheOwnTileOnTheCard()
        ann.fillsIn("Nick", "")
        ann.await("no nick of its own") { ann.setting(tile, "nick") == null }
        ann.seesDrawn("nick anna")
    }
}

private fun Device.usesAProgramWithSettings(agent: UsersAgent): String {
    installsAnAgentThatStaysAtWork()
    opensTheApp()
    servesAnAgent()
    opensTheEditor()
    asksInTheEditor("count the cups")
    val card = wishes().keys.single()
    agent.namesACard(card)
    agent.draws(card, "main", PROGRAM)
    agent.puts(card, "Cups")
    isOfferedTheMadeCard()
    usesTheMadeCard()
    await("main card of the set") { mainLayout() == savedCards()[card]?.layout }
    stopsSeeing("Keep mine")
    return "$card-main"
}

private fun Device.setting(tile: String, name: String) = model.me?.content?.tile_setups?.get(tile)?.settings?.get(name)

private fun Device.addsByTheTileInAHighMood(tile: String) = step("adds by the tile in a high mood") {
    engine {
        val setup = TileSetup(knobs = mapOf("mood" to KnobValue.Word("high")))
        customTiles.tuneTile(TileLook(tile, version = null, TileSize(2, 2), state = null, setup))
        customTiles.actOnTile(tile, "log")
    }
}

private fun Device.said(tile: String) = engine { tileJournal.records(tile).first().map { it.fields["said"]?.text } }

private fun Device.drawnLines(): List<String> = model.cards.values.mapNotNull { it[model.me?.account] }
    .flatMap { card -> card.elements[model.me?.device]?.values.orEmpty() }
    .flatMap { it.scene?.drawings.orEmpty() }
    .flatMap { drawing -> drawing.scene?.nodes.orEmpty().mapNotNull { it.text?.text } }

private fun Device.seesDrawn(line: String) = step("sees \"$line\" drawn on the card") {
    await("\"$line\" in the drawing") { line in drawnLines() }
}

private fun Device.typesIn(label: String, text: String) = step("types in \"$label\"") { replacesText(field(label), text) }

private fun Device.fillsIn(label: String, text: String) = step("fills in \"$label\"") { submitsText(field(label), text) }
