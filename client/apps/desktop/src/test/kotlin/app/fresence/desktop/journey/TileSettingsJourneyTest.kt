package app.fresence.desktop.journey

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isSelected
import app.fresence.card.geometry.GridKind
import app.fresence.desktop.tileagent.DRAWS
import app.fresence.ui.editor.GRID_TAG
import kotlin.io.path.exists
import kotlin.test.Test

private const val CHANGED = "tile({ name: \"Cups\", sample: {}, render: () => ({ plate: \"#102030\", nodes: [] }) });"
private val KeepMine = hasText("Keep mine") and hasClickAction()
private val Versions = hasText("Versions") and hasClickAction()
private val Remove = hasText("Remove") and hasClickAction()
private val ReviewLine = hasText("Review the command") and hasClickAction()
private val Allow = hasText("Allow and add") and hasClickAction()
private val NotNow = hasText("Cancel") and hasClickAction()
private val UndoOfTheTile = hasContentDescription("Undo") and hasClickAction()
private val SetsTab = hasText("Sets") and hasClickAction()
private val MadeSet = hasContentDescription("Tea") and hasClickAction()
private val OwnLook = hasContentDescription("Remake with an agent") and hasClickAction()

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
    fun theOwnLookOfABuiltInTileKeepsWhatIsTyped() = journey("an own look with text in the field", computer("ann")) { (ann) ->
        ann.usesACardMadeFor(UsersAgent(ann))
        val typed = "with a red hand"
        ann.typesInTheAskField(typed)
        ann.choosesTheClockOnTheCard()
        ann.asksForAnOwnLook()
        ann.seesInTheAskField("my way: $typed")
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
        run.draws(null, tile, CHANGED, "source({ shell: 'touch $ran; echo 41' });")
        ann.seesTheSettingsOfTheTile()
        ann.seesTheAgentLeave()
        ann.leavesTheLineForLater()
        ann.seesTheSettingsOfTheTile()
        ann.opensTheReviewOfTheLine()
        check(!ran.exists()) { "the line ran before it was allowed" }
        ann.allowsTheLine()
        ann.await("the allowed line run") { ran.exists() }
    }
}

private fun Device.isOfferedACardMadeBy(agent: UsersAgent): String {
    installsAnAgentThatStaysAtWork()
    opensTheApp()
    servesAnAgent()
    opensTheEditor()
    asksInTheEditor("a quiet evening with tea")
    val card = wishes().keys.single()
    agent.namesACard(card)
    agent.draws(card, "main", DRAWS)
    agent.puts(card, "Tea")
    isOfferedTheMadeCard()
    return card
}

private fun Device.usesACardMadeFor(agent: UsersAgent): String {
    val card = isOfferedACardMadeBy(agent)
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
        mainLayout()?.let { layout -> (layout.row + layout.detail).none { it.scene?.ref?.element?.endsWith(tile) == true } } == true
    }
}

private fun Device.choosesTheClockOnTheCard() = step("chooses the clock on the card") {
    touches(hasTestTag("$GRID_TAG:${GridKind.ROW}")) { click(Offset(width / 8f, height / 2f)) }
}

private fun Device.asksForAnOwnLook() = step("asks for an own look") { scrollsToAndPresses(OwnLook) }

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

private fun Device.opensTheReviewOfTheLine() = step("opens the review of the line") {
    press(ReviewLine)
    await("the question about the line") { shows(Allow) }
}

private fun Device.allowsTheLine() = step("allows the line") { press(Allow) }
