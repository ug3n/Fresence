package app.fresence.desktop.journey

import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isOff
import androidx.compose.ui.test.isOn
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.isToggleable
import app.fresence.desktop.tempDir
import app.fresence.desktop.tileagent.DRAWS
import fresence.content.v1.Widget
import java.util.concurrent.CompletableFuture
import kotlin.io.path.exists
import kotlin.test.Test

private const val CHANGED = "tile({ name: \"Cups\", sample: {}, render: () => ({ plate: \"#102030\", nodes: [] }) });"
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
private val TileInTheField = hasTestTag("ask-subject")
private val TakeTileOffTheField = hasContentDescription("Don't change this tile") and hasClickAction()

private val PlainLook = hasText("Return the plain look") and hasClickAction()
private const val BARS = "tile({ name: \"Bars\", sample: { rows: [{ name: 'Phone', kind: 'phone', level: 40, charging: false, stale: false }] }, " +
    "render: ({ data, w, h }) => data.rows.flatMap((row, i, all) => [" +
    "text(row.name.slice(0, 14) + ' ' + Math.round(row.level ?? 0) + '%', 12, i * h / all.length + 16, 12)," +
    "rect(12, (i + 1) * h / all.length - 8, (w - 24) * (row.level ?? 0) / 100, 4, 2, { fill: 'primary' })]) });"
private const val COMPUTER_ROW = "ann 50%"
private const val PHONE_ROW = "ann.phone 80%"
private const val MOUSE_ROW = "Logitech MX Ma 42%"
private val PhoneToggle = (hasText("ann.phone") or hasContentDescription("ann.phone")) and isToggleable()
private val ComputerToggle = (hasText("ann") or hasContentDescription("ann")) and isToggleable()
private val MouseToggle = (hasText("MX Master 3S", substring = true) or hasContentDescription("MX Master 3S", substring = true)) and isToggleable()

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
    fun aRemadeBatteryTileKeepsItsSettingsAndGoesBackToThePlainLook() {
        val powerSupply = tempDir("fresence-journey-power")
        val computer = computer("ann", powerSupply, Sensors(battery = 0.5f))
        journey("a battery tile with a look", computer, phone("ann.phone", sensors = Sensors(battery = 0.8f))) { (ann, phone) ->
            val agent = UsersAgent(ann)
            ann.installsAnAgentThatStaysAtWork()
            listOf(ann, phone).forEach(Device::opensTheApp)
            ann.showsACodeForANewDevice()
            phone.saysIAlreadyUseFresence()
            phone.scans(ann)
            ann.takesIn(phone)
            ann.goesBack()
            ann.servesAnAgent()
            ann.addsABatteryTileToItsCard()
            ann.opensTheBatteryTile()
            ann.turnsTheRow(PhoneToggle)
            ann.await("both devices on the tile") { ann.ownBatteryTile()?.battery?.devices?.size == 2 }
            val plain = checkNotNull(ann.ownBatteryTile())
            ann.seesTheTileInTheField()
            val run = agent.runs(ann.asksTheAgentItStarts("as bars"))
            val tile = ann.wishes().entries.single { "as bars" in it.value.text }.key
            run.namesATile(tile)
            run.draws(null, tile, BARS, "source({ look: 'battery' });")
            ann.seesTheAgentLeave()
            ann.seesTheLookOnTheBatteryTile(tile, plain)
            ann.seesTheLookWithTheRows(COMPUTER_ROW, PHONE_ROW)
            ann.opensTheBatteryTile()
            powerSupply.holdsAMouse()
            ann.asksForAMouse()
            ann.picksTheMouse()
            ann.seesTheLookWithTheRows(COMPUTER_ROW, PHONE_ROW, MOUSE_ROW)
            val withTheMouse = checkNotNull(ann.ownBatteryTile())
            ann.turnsTheRow(PhoneToggle)
            val withoutThePhone = withTheMouse.battery?.copy(devices = listOf(checkNotNull(ann.model.me).device.bytes))
            ann.await("the tile with the look and without the phone") {
                ann.ownBatteryTile()?.let { it.drawn == withTheMouse.drawn && it.battery == withoutThePhone } == true
            }
            val edited = checkNotNull(ann.ownBatteryTile())
            ann.seesTheLookWithTheRows(COMPUTER_ROW, MOUSE_ROW)
            ann.seesTheRowsOfTheSettings()
            ann.returnsThePlainLook()
            ann.await("the plain tile as it is set up now") { ann.ownBatteryTile() == edited.copy(drawn = null) }
            ann.seesTheRowsOfTheSettings()
        }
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

private fun Device.seesTheTileInTheField() = step("sees the chosen tile in the field") {
    await("the tile in the field") { shows(TileInTheField) }
}

private fun Device.takesTheTileOffTheField() = step("takes the tile off the field") {
    press(TakeTileOffTheField)
    await("a field about the card") { !shows(TileInTheField) }
}

private fun Device.firstTile() = mainLayout()?.row?.firstOrNull()

private fun Device.seesTheNewTileBesideTheFirst(tile: String, first: Widget?) = step("sees the new tile beside the first one") {
    await("both on the card") {
        firstTile()?.copy(id = "") == first && mainLayout()?.let { it.row + it.detail }.orEmpty().any { it.scene?.ref?.element?.endsWith(tile) == true }
    }
}

private fun Device.seesTheLookOnTheBatteryTile(tile: String, plain: Widget) = step("sees the look on the battery tile") {
    try {
        await("the same tile with a look") {
            ownBatteryTile()?.let { it.copy(drawn = null) == plain && it.drawn?.ref?.element?.endsWith(tile) == true } == true
        }
    } catch (e: ComposeTimeoutException) {
        throw AssertionError("${e.message}, $tile was not put on $plain; the main card has ${tilesOfTheMainCard()}", e)
    }
    check(ownBatteryTile()?.drawn?.ref?.device == model.me?.device?.bytes) { "no device draws the look" }
}

private fun Device.tilesOfTheMainCard() = mainLayout()?.let { it.row + it.detail }.orEmpty().filter { it.scene != null || it.battery != null }

private fun Device.returnsThePlainLook() = step("returns the plain look") { scrollsToAndPresses(PlainLook) }

private fun Device.turnsTheRow(toggle: SemanticsMatcher) = step("switches a row of the tile") { scrollsToAndPresses(toggle) }

private fun Device.seesTheRowsOfTheSettings() = step("sees the phone off and the other rows on in the settings") {
    await("the toggles") { shows(ComputerToggle and isOn()) && shows(PhoneToggle and isOff()) && shows(MouseToggle and isOn()) }
}

private fun Device.linesOfTheLook(): List<List<String>> = model.cards.values.mapNotNull { it[model.me?.account] }
    .flatMap { card -> card.elements[model.me?.device]?.values.orEmpty() }
    .flatMap { it.scene?.drawings.orEmpty() }
    .map { drawing -> drawing.scene?.nodes.orEmpty().mapNotNull { it.text?.text } }

private fun Device.seesTheLookWithTheRows(vararg rows: String) = step("sees the look with ${rows.toList()}") {
    try {
        await("the look with ${rows.toList()}") { linesOfTheLook().let { looks -> looks.isNotEmpty() && looks.all { it.sorted() == rows.sorted() } } }
    } catch (e: ComposeTimeoutException) {
        throw AssertionError("${e.message}, the look has ${linesOfTheLook()}", e)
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
