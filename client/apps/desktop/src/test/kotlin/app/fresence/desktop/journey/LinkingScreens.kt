package app.fresence.desktop.journey

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText

private val Devices = (hasText("Devices") or hasText("Link a computer") or hasText("Link your phone")) and hasClickAction()
private val LinkADevice = hasText("Link a device") and hasClickAction()
private val Link = hasText("Link") and hasClickAction()
private val Cancel = hasText("Cancel") and hasClickAction()
private val Done = hasText("Done") and hasClickAction()
private val LeaveAndJoin = hasText("Leave and join") and hasClickAction()
private val OtherDeviceOnline = hasText("Online") and hasClickAction()
private val RemoveDevice = hasText("Remove device") and hasClickAction()
private val ConfirmRemove = hasText("Remove") and hasClickAction()
private val StartOver = hasText("Start over") and hasClickAction()
private const val PICTURE = "link_picture:"
private const val PICTURES = 4

internal fun Device.opensDevices() = step("opens the devices in the settings") {
    opensSettings()
    press(Devices)
}

internal fun Device.linksADevice() = step("links a device") { press(LinkADevice) }

internal fun Device.scans(other: Device) = step("scans the code of $other") { pointsTheCameraAt(other) }

internal fun Device.seesThePicturesOf(other: Device) = step("sees the pictures of $other") {
    listOf(this, other).forEach { it.await("$PICTURES pictures") { it.tags(PICTURE).size == PICTURES } }
    if (tags(PICTURE) != other.tags(PICTURE)) throw AssertionError("$this shows ${tags(PICTURE)}, $other shows ${other.tags(PICTURE)}")
}

internal fun Device.confirms() = step("confirms the link") { press(Link) }

internal fun Device.refuses() = step("refuses the link") { press(Cancel) }

internal fun Device.leavesItsRoom(name: String) = step("is asked about $name and leaves it") {
    sees("Leave $name?")
    press(LeaveAndJoin)
}

internal fun Device.opensTheLinkOf(other: Device) = step("opens the link of $other") { opensALinkWithTheCode(readsTheCodeOf(other)) }

internal fun Device.showsACodeForANewDevice() {
    opensDevices()
    linksADevice()
}

internal fun Device.takesIn(joining: Device) {
    joining.seesThePicturesOf(this)
    confirms()
    finishesLinking()
    joining.sharesTheAccountOf(this)
    joining.finishesLinking()
}

internal fun Device.cancelsTheLeave() = step("cancels the leave") { press(Cancel) }

internal fun Device.finishesLinking() = step("finishes linking") { press(Done) }

internal fun Device.sharesTheAccountOf(other: Device) = step("shares the account of $other") {
    await("account of $other") { model.me != null && model.me?.account == other.model.me?.account }
    await("rooms of $other") { roomNames() == other.roomNames() }
}

internal fun Device.linksTheComputer(computer: Device) {
    linksADevice()
    scans(computer)
    seesThePicturesOf(computer)
    confirms()
    computer.finishesLinking()
    computer.sharesTheAccountOf(this)
    finishesLinking()
}

internal fun Device.removesItsOtherDevice() = step("removes its other device") {
    press(OtherDeviceOnline)
    press(RemoveDevice)
    press(ConfirmRemove)
    stopsSeeing("Online")
}

internal fun Device.startsOver() = step("starts over") {
    press(StartOver)
    await("an account of its own") { model.me?.content?.main_card != null && model.rooms.isNotEmpty() }
}
