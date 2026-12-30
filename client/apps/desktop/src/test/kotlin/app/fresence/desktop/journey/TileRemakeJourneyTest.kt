package app.fresence.desktop.journey

import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isOff
import androidx.compose.ui.test.isOn
import androidx.compose.ui.test.isToggleable
import app.fresence.desktop.tempDir
import fresence.content.v1.Widget
import kotlin.test.Test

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

class TileRemakeJourneyTest {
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
