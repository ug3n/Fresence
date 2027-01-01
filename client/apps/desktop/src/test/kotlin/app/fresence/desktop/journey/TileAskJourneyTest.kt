package app.fresence.desktop.journey

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isNotEnabled
import kotlinx.coroutines.flow.first
import kotlin.test.Test

private const val ASKING_TILE = """tile({
  api: 2,
  name: "Phrase",
  sample: {},
  record: { said: { type: "text", label: "Phrase of the day", hint: "What was said" } },
  on: { phrase: { label: "+ phrase", ask: "said", add: () => ({}) } },
  render: () => ({ plate: "secondaryContainer", tap: "phrase", nodes: [text("Say it", 16, 64, 20)] }),
});"""

private val Cell = hasContentDescription("Say it", substring = true) and hasClickAction()
private val Field = hasContentDescription("Phrase of the day") and hasSetTextAction()
private val Done = hasContentDescription("Done") and hasClickAction()
private const val CHILD = "Почему у моря нет крышки"
private val Longest = "я".repeat(200)

class TileAskJourneyTest {
    @Test
    fun aPhraseIsTypedInTheGrownTileAndAWayOutAddsNothing() = journey("a phrase asked by a tile", computer("ann")) { (ann) ->
        ann.installsAnAgentThatStaysAtWork()
        ann.opensTheApp()
        val tile = ann.usesAnAskingTile(UsersAgent(ann))

        ann.opensTheQuestion()
        ann.await("Done that is off") { ann.shows(Done and isNotEnabled()) }
        ann.type("   ")
        ann.seesTheQuestion()
        ann.type(Longest + "я")
        ann.sees("No more than 200 characters")
        ann.goesBack()
        ann.seesNoQuestion()

        ann.opensTheQuestion()
        ann.replacesText(Field, "half a phra")
        ann.goesBack()
        ann.seesNoQuestion()
        ann.opensTheQuestion()
        ann.replacesText(Field, "half a phra")
        ann.pressesEscapeIn(Field)
        ann.seesNoQuestion()
        ann.goesBackAsTheTileGrows()
        ann.seesTheRecords(tile)

        ann.opensTheQuestion()
        ann.type(CHILD)
        ann.seesNoQuestion()
        ann.seesTheRecords(tile, CHILD)

        ann.opensTheQuestion()
        ann.replacesText(Field, Longest)
        ann.press(Done)
        ann.seesNoQuestion()
        ann.seesTheRecords(tile, CHILD, Longest)
    }
}

private fun Device.usesAnAskingTile(agent: UsersAgent): String {
    servesAnAgent()
    opensTheEditor()
    asksInTheEditor("a phrase of the day")
    val card = wishes().keys.single()
    agent.namesACard(card)
    agent.draws(card, "main", ASKING_TILE)
    agent.puts(card, "Phrase")
    isOfferedTheMadeCard()
    usesTheMadeCard()
    await("main card of the set") { mainLayout() == savedCards()[card]?.layout }
    leavesTheEditor()
    return engine { customTiles.view.value.tiles.single().id }
}

private fun Device.opensTheQuestion() = step("taps the tile that asks") {
    press(Cell)
    seesTheQuestion()
}

private fun Device.seesTheQuestion() = await("the question of the tile") { shows(Field) }

private fun Device.seesNoQuestion() = step("sees no question") { await("no question") { !shows(Field) } }

private fun Device.goesBackAsTheTileGrows() = step("goes back while the tile still grows") {
    onFrames {
        press(Cell)
        await("the question of the tile") { shows(Field) }
        goesBack()
    }
    seesNoQuestion()
}

private fun Device.seesTheRecords(tile: String, vararg said: String) = step("has ${said.size} phrases") {
    await("${said.size} phrases") { phrases(tile) == said.toList() }
}

private fun Device.phrases(tile: String) = engine { tileJournal.records(tile).first().sortedBy { it.at }.map { it.fields["said"]?.text } }
