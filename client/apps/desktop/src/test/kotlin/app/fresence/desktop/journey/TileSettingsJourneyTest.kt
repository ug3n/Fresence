package app.fresence.desktop.journey

import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isSelected
import app.fresence.desktop.tileagent.DRAWS
import app.fresence.model.scene.ownTileRef
import fresence.content.v1.Widget
import java.util.concurrent.CompletableFuture
import kotlin.io.path.exists
import kotlin.test.Test

private const val CHANGED = "tile({ api: 2, name: \"Cups\", sample: {}, render: () => ({ plate: \"#102030\", nodes: [] }) });"
private val KeepMine = hasText("Keep mine") and hasClickAction()
private val Versions = hasText("Versions") and hasClickAction()
private val Remove = hasText("Remove") and hasClickAction()
private val ReviewLine = hasText("Review the command") and hasClickAction()
private val Allow = hasText("Allow and add") and hasClickAction()
private val AllowTheAgent = hasText("Allow") and hasClickAction()
private val NotNow = hasText("Cancel") and hasClickAction()
private val UndoOfTheTile = hasContentDescription("Undo") and hasClickAction()
private val SetsTab = hasText("Sets") and hasClickAction()
private val MadeSet = hasContentDescription("Tea") and hasClickAction()
private val TakeTileOffTheField = hasContentDescription("Don't change this tile") and hasClickAction()

private fun version(number: Int) = hasTestTag("tile-version-$number")

class TileSettingsJourneyTest {
    @Test
    fun aTileChangedInTheFieldKeepsItsVersionsAndAsksBeforeItGoes() = journey("the settings of a tile on the card", computer("ann")) { (ann) ->
        val agent = UsersAgent(ann)
        val tile = ann.usesACardMadeFor(agent)
        ann.choosesTheOwnTileOnTheCard()
        val run = agent.runs(ann.asksTheAgentItStarts("greener cups"))
        run.draws(null, tile, CHANGED)
        ann.seesTheVersionOnTheCard(tile, 1)
        ann.seesTheAgentLeave()
        ann.seesTheVersionOnTheCard(tile, 2)
        ann.takesTheChangeBack()
        ann.seesTheVersionOnTheCard(tile, 1)
        ann.opensTheVersions()
        ann.seesTheVersionMarked(1)
        ann.picksTwiceInARow(2)
        ann.seesTheVersionOnTheCard(tile, 2)
        ann.picksTwiceInARow(1)
        ann.seesTheVersionOnTheCard(tile, 1)
        ann.seesTheVersionMarked(1)
        ann.leavesTheVersionsBySystemBack()
        ann.removesTheTile(tile)
    }

    @Test
    fun aBuiltInTileChosenOnTheCardIsRemadeFromTheField() = journey("a built-in tile remade from the field", computer("ann")) { (ann) ->
        val agent = UsersAgent(ann)
        ann.usesACardMadeFor(agent)
        val clock = ann.firstTile()
        val typed = "with a red hand"
        ann.typesInTheAskField(typed)
        ann.choosesTheFirstTileOfTheCard()
        ann.seesTheTileInTheField()
        ann.takesTheTileOffTheField()
        ann.choosesTheFirstTileOfTheCard()
        ann.choosesTheFirstTileOfTheCard()
        ann.seesTheTileInTheField()
        ann.seesInTheAskField(typed)
        val run = agent.runs(ann.asksTheAgentItStarts(typed))
        val (tile, wish) = ann.wishes().entries.single { "my way:" in it.value.text }
        check(wish.text.endsWith("my way: $typed")) { wish.text }
        run.namesATile(tile)
        run.draws(null, tile, DRAWS)
        ann.seesTheAgentLeave()
        ann.seesTheNewTileBesideTheFirst(tile, clock)
    }

    @Test
    fun aSetOpenedOnTheCardIsKeptOutOrPutOn() = journey("a saved set opened on the card", computer("ann")) { (ann) ->
        val agent = UsersAgent(ann)
        val card = ann.isOfferedACardMadeBy(agent)
        val mine = ann.mainLayout()
        ann.keepsItsOwnCard()
        ann.opensTheSetOnTheCard()
        ann.keepsItsOwnCard()
        ann.await("own card as it was") { ann.mainLayout() == mine }
        ann.opensTheSetOnTheCard()
        ann.usesTheMadeCard()
        ann.await("main card of the set") { ann.mainLayout() == ann.savedCards()[card]?.layout }
    }

    @Test
    fun theShellLineOfANewVersionRunsOnlyOnceAllowed() = journey("a version with a shell line", computer("ann")) { (ann) ->
        val agent = UsersAgent(ann)
        val tile = ann.usesACardMadeFor(agent)
        val ran = ann.agentFolder.resolve("ran")
        ann.choosesTheOwnTileOnTheCard()
        val run = agent.runs(ann.asksTheAgentItStarts("count the cups"))
        val answer = run.startsDrawing(tile, CHANGED, "source({ shell: 'touch $ran; echo 41' });")
        ann.seesTheQuestionOfTheAgent()
        ann.leavesTheLineForLater()
        check("did not allow" in ann.hearsBack(answer)) { "the agent was not told: ${answer.join()}" }
        ann.seesTheAgentLeave()
        ann.seesTheSettingsOfTheTile()
        ann.opensTheReviewOfTheLine()
        check(!ran.exists()) { "the line ran before it was allowed" }
        ann.allowsTheLine()
        ann.await("the allowed line run") { ran.exists() }
    }

    @Test
    fun aTileIsNotCalledDoneBeforeItsLineRanAndTheAgentSawItsOutput() = journey("an agent waiting with a line", computer("ann")) { (ann) ->
        val agent = UsersAgent(ann)
        val tile = ann.usesACardMadeFor(agent)
        ann.choosesTheOwnTileOnTheCard()
        val run = agent.runs(ann.asksTheAgentItStarts("count the cups"))
        val answer = run.startsDrawing(tile, CHANGED, "source({ shell: 'echo cups=41' });")
        ann.seesTheQuestionOfTheAgent()
        check(!answer.isDone) { "the call did not wait for the user: ${answer.join()}" }
        ann.allowsTheAgent()
        val told = ann.hearsBack(answer)
        check("\"cups\":41" in told) { "the agent did not get the output: $told" }
    }
}

private fun Device.isOfferedACardMadeBy(agent: UsersAgent, program: String = DRAWS): String {
    installsAnAgentThatStaysAtWork()
    opensTheApp()
    servesAnAgent()
    opensTheEditor()
    asksInTheEditor("a quiet evening with tea")
    val card = wishes().keys.single()
    agent.namesACard(card)
    agent.draws(card, "main", program)
    agent.puts(card, "Tea")
    isOfferedTheMadeCard()
    return card
}

internal fun Device.usesACardMadeFor(agent: UsersAgent, program: String = DRAWS): String {
    val card = isOfferedACardMadeBy(agent, program)
    usesTheMadeCard()
    await("main card of the set") { mainLayout() == savedCards()[card]?.layout }
    stopsSeeing("Keep mine")
    return "$card-main"
}

private fun Device.versionOnCard(tile: String) = engine { customTiles.view.value.tiles.singleOrNull { it.id == tile }?.onCard }

private fun Device.seesTheVersionOnTheCard(tile: String, number: Int) = step("sees version $number on the card") {
    await("version $number on the card") { versionOnCard(tile) == number }
}

private fun Device.takesTheChangeBack() = step("takes the change of the tile back") { press(UndoOfTheTile) }

private fun Device.seesTheSettingsOfTheTile() = step("sees the settings of the tile") { await("the settings") { shows(Remove) } }

private fun Device.opensTheVersions() = step("opens the versions") { press(Versions) }

private fun Device.seesTheVersionMarked(number: Int) = step("sees version $number marked") {
    await("version $number marked") { shows(version(number) and isSelected()) }
}

private fun Device.picksTwiceInARow(number: Int) = step("picks version $number twice in a row") { clicksTwice(version(number)) }

private fun Device.leavesTheVersionsBySystemBack() = step("leaves the versions by the system back") {
    goesBack()
    await("the settings of the tile again") { !shows(version(1)) && shows(Versions) }
}

private fun Device.removesTheTile(tile: String) = step("removes the tile") {
    press(Remove)
    await("the question") { count(hasText("Remove Cups?")) == 1 }
    press(Remove and hasAnyAncestor(isDialog()))
    await("a card without the tile") {
        mainLayout()?.let { layout -> (layout.row + layout.detail).none { it.ownTileRef?.element?.endsWith(tile) == true } } == true
    }
}

private fun Device.takesTheTileOffTheField() = step("takes the tile off the field") {
    press(TakeTileOffTheField)
    await("a field about the card") { !shows(TileInTheField) }
}

private fun Device.firstTile() = mainLayout()?.row?.firstOrNull()

private fun Device.seesTheNewTileBesideTheFirst(tile: String, first: Widget?) = step("sees the new tile beside the first one") {
    await("both on the card") {
        firstTile()?.copy(id = "") == first && mainLayout()?.let { it.row + it.detail }.orEmpty().any { it.ownTileRef?.element?.endsWith(tile) == true }
    }
}

private fun Device.keepsItsOwnCard() = step("keeps its own card") {
    press(KeepMine)
    await("no offer") { !shows(KeepMine) }
}

private fun Device.opensTheSetOnTheCard() = step("opens the saved set on the card") {
    if (!shows(MadeSet)) press(SetsTab)
    press(MadeSet)
    isOfferedTheMadeCard()
}

private fun Device.leavesTheLineForLater() = step("leaves the line asked about at once for later") {
    press(NotNow)
    await("no question") { !shows(Allow) }
}

private fun Device.seesTheQuestionOfTheAgent() = step("sees the question of the waiting agent") {
    await("the question about the line") { shows(AllowTheAgent) }
}

private fun Device.allowsTheAgent() = step("allows the line the agent waits with") { press(AllowTheAgent) }

private fun Device.hearsBack(answer: CompletableFuture<String>): String {
    step("answers the agent's call") { await("the answer") { answer.isDone } }
    return answer.join()
}

private fun Device.opensTheReviewOfTheLine() = step("opens the review of the line") {
    press(ReviewLine)
    await("the question about the line") { shows(Allow) }
}

private fun Device.allowsTheLine() = step("allows the line") { press(Allow) }
