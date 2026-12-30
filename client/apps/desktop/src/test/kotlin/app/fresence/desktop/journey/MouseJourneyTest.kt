package app.fresence.desktop.journey

import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isOn
import app.fresence.desktop.tempDir
import app.fresence.model.isAccessoryBattery
import fresence.content.v1.Element
import fresence.content.v1.Widget
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test

private const val LONG_NAME = "Logitech MX Master 3S Wireless Performance Mouse of Ann"
private const val NONE_FOUND = "No wireless mouse found"

private val EditCard = hasText("Edit card") and hasClickAction()
private val SystemTab = hasContentDescription("System") and hasClickAction()
private val BatterySample = hasText("Battery") and hasClickAction()
private val AddMouse = hasText("Add a mouse") and hasClickAction()
private val Offer = hasText(LONG_NAME) and hasClickAction()
private val MouseOnTheTile = (hasText(LONG_NAME, substring = true) or hasContentDescription(LONG_NAME, substring = true)) and isOn()

private fun Path.write(path: String, text: String) {
    val file = resolve(path)
    Files.createDirectories(file.parent)
    Files.writeString(file, text + "\n")
}

internal fun Path.holdsAMouse() = mapOf(
    "scope" to "Device",
    "model_name" to LONG_NAME,
    "serial_number" to "c5-47-aa-bb",
    "capacity" to "42",
    "online" to "1",
    "device/input/input13/capabilities/rel" to "1943",
).forEach { (file, value) -> write("some_battery_0/$file", value) }

private fun Path.fallsAsleep() = write("some_battery_0/online", "0")

internal fun Device.ownBatteryTile(): Widget? = model.me?.content?.main_card?.layout?.detail?.firstOrNull { it.battery != null }

internal fun Device.addsABatteryTileToItsCard() = step("adds a battery tile to its card") {
    rightClicks(hasText(checkNotNull(model.me?.content?.main_card?.name)))
    press(EditCard)
    press(SystemTab)
    pressTheFirstOf(BatterySample)
    await("saved tile") { ownBatteryTile() != null }
}

internal fun Device.opensTheBatteryTile() = step("opens the battery tile") {
    if (!shows(AddMouse)) {
        val id = checkNotNull(ownBatteryTile()).id
        val tile = SemanticsMatcher("the battery tile in the editor") { node ->
            node.config.any { it.key.name == "DrawnTileId" && it.value == id }
        }
        touches(tile) { click() }
    }
    await("panel of the tile") { shows(AddMouse) }
}

internal fun Device.asksForAMouse() = step("asks for a mouse") { scrollsToAndPresses(AddMouse) }

internal fun Device.picksTheMouse() = step("picks the mouse") { scrollsToAndPresses(Offer) }

private fun Device.miceOf(owner: Device): List<Element> {
    val room = model.rooms.first().id
    val person = model.cards[room]?.get(checkNotNull(owner.model.me).account) ?: return emptyList()
    return person.elements[checkNotNull(owner.model.me).device].orEmpty().filterKeys { isAccessoryBattery(it.value) }.values.toList()
}

private fun Device.seesTheChargeOfTheMouse(owner: Device) = step("sees the charge of the mouse of $owner") {
    await("mouse with its charge") {
        val mouse = miceOf(owner).singleOrNull()?.accessory
        mouse?.name == LONG_NAME && mouse.battery?.level == 0.42f
    }
}

private fun Device.readsItsSensorsEverySecond() = step("reads its sensors every second") {
    engine { editConfig { it.copy(collect_interval_s = 1) } }
}

class MouseJourneyTest {
    @Test
    fun aMouseAddedOnAComputersBatteryTileReachesAFriendAndStaysAfterARestart() {
        val powerSupply = tempDir("fresence-journey-power")
        journey("mouse on a battery tile", computer("ann", powerSupply), computer("bob")) { (ann, bob) ->
            listOf(ann, bob).forEach(Device::opensTheApp)
            ann.isCalled("Ann")
            bob.isCalled("Bob")
            ann.hasFriend(bob)
            ann.addsABatteryTileToItsCard()
            ann.opensTheBatteryTile()

            ann.asksForAMouse()
            ann.sees(NONE_FOUND)

            powerSupply.holdsAMouse()
            ann.asksForAMouse()
            ann.picksTheMouse()
            ann.stopsSeeing(NONE_FOUND)
            bob.seesTheChargeOfTheMouse(ann)

            ann.restartsTheApp()
            ann.opensTheEditor()
            ann.opensTheBatteryTile()
            ann.step("still has the mouse on the tile") { ann.await("toggle") { ann.shows(MouseOnTheTile) } }
            bob.seesTheChargeOfTheMouse(ann)

            ann.readsItsSensorsEverySecond()
            powerSupply.fallsAsleep()
            bob.step("sees since when the mouse is away") {
                bob.await("time it was last seen") { bob.miceOf(ann).singleOrNull()?.accessory?.seen_at != null }
            }
        }
    }
}
