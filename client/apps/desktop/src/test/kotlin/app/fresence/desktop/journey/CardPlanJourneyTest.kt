package app.fresence.desktop.journey

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isOff
import androidx.compose.ui.test.isOn
import app.fresence.desktop.tileagent.DRAWS
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertTrue

private const val SONGS_PHRASE = "songs of the week"
private val Longest = "a kettle that whistles, ".repeat(60)
private val Draw = hasText("Draw") and hasClickAction()

class CardPlanJourneyTest {
    @Test
    fun aPlanIsStruckAndAddedToThenDrawnAfterItsRunEnded() = journey("a card plan drawn later", computer("ann")) { (ann) ->
        ann.installsAnAgentThatStaysAtWork()
        ann.opensTheApp()
        ann.servesAnAgent()
        val agent = UsersAgent(ann)
        ann.opensTheEditor()
        val secret = ann.asksTheAgentItStarts("a weekend card")
        val run = agent.runs(secret)
        val card = ann.wishes().keys.single()
        run.namesACard(card)
        run.draws(card, "main", DRAWS)
        val songs = "$card-songs"
        val answer = run.startsPlanning(card, plannedRow(), plannedDetail())
        ann.await("the plan on the grid") {
            check(!answer.isDone) { "the plan did not wait: ${answer.get()}" }
            ann.shows(planCell(songs))
        }
        ann.seesTheAgentLeave()

        ann.strikesOut("clock")
        ann.keeps("clock")
        ann.strikesOut(songs)
        ann.typesInTheAskField(Longest)
        ann.leavesTheEditor()
        ann.opensTheEditor()
        ann.seesStruckOut(songs)
        ann.press(Draw)

        val next = agent.runs(ann.seesTheAgentStartAgain(secret))
        val told = next.listsTiles(card)
        assertTrue("The user tapped Draw" in told, told)
        assertTrue("Struck out, do not make: $songs ($SONGS_PHRASE)" in told, told)
        assertTrue("They added: ${Longest.take(WORDS_KEPT).trim()}\n" in "$told\n", told)
        next.puts(card, "Weekend")
        ann.seesThePlaceOfTheCard()
        ann.seesTheAgentLeave()
        ann.isOfferedTheMadeCard()
        ann.usesTheMadeCard()
        ann.await("main card of the set") { ann.mainLayout() == ann.savedCards()[card]?.layout }
    }
}

private const val WORDS_KEPT = 1000

private fun planCell(id: String) = hasTestTag("plan-cell-$id")

private fun Device.strikesOut(cell: String) = step("strikes out $cell") {
    press(planCell(cell))
    seesStruckOut(cell)
}

private fun Device.keeps(cell: String) = step("keeps $cell") {
    press(planCell(cell))
    await("$cell kept") { shows(planCell(cell) and isOn()) }
}

private fun Device.seesStruckOut(cell: String) = await("$cell struck out") { shows(planCell(cell) and isOff()) }

private fun planned(kind: String, id: String?, col: Int, row: Int, cols: Int, rows: Int, phrase: String, source: String) = buildJsonObject {
    put("kind", kind)
    id?.let { put("id", it) }
    put("col", col)
    put("row", row)
    put("cols", cols)
    put("rows", rows)
    put("phrase", phrase)
    put("source", source)
}

private fun plannedRow() = buildJsonArray { add(planned("clock", null, 0, 0, 1, 1, "the time where I am", "this computer")) }

private fun plannedDetail() = buildJsonArray {
    add(planned("own", "main", 0, 0, 4, 2, "cups of tea today", "you tap the tile"))
    add(planned("own", "songs", 0, 2, 2, 2, SONGS_PHRASE, "your player"))
}
