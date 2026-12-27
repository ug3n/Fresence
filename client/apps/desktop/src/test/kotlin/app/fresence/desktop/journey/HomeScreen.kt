package app.fresence.desktop.journey

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import kotlin.time.Duration.Companion.days

private val Rename = hasContentDescription("Change name")
private val NameSetting = hasText("Name") and hasClickAction()
private val Back = hasContentDescription("Back") and hasClickAction()
private val HaveAccount = hasText("I already use Fresence") and hasClickAction()
private val Settings = hasContentDescription("Settings") and hasClickAction()

internal fun Device.isCalled(name: String) = step("is called $name") {
    press(Rename)
    type(name)
    await("name $name") { model.me?.content?.main_card?.name == name }
}

internal fun Device.renamesInTheSettings(name: String) = step("renames itself $name in the settings") {
    opensSettings()
    press(NameSetting)
    type(name)
    await("name $name") { model.me?.content?.main_card?.name == name }
    press(Back)
}

internal fun Device.saysIAlreadyUseFresence() = step("says it already uses Fresence") { press(HaveAccount) }

internal fun Device.opensSettings() = step("opens the settings") { press(Settings) }

internal fun Device.hasFriend(friend: Device) = step("has $friend in its room") {
    val room = model.rooms.first().id
    val link = engine { invite(room, maxUses = 1, ttl = 1.days) }
    friend.engine { join(link) }
    listOf(this, friend).forEach { device ->
        device.await("room of both") { device.model.rooms.any { it.id == room && !it.joining && it.members.size == 2 } }
    }
}

internal fun Device.hasRoom(name: String) = step("has a room $name") {
    engine { createRoom(name) }
    await("room $name") { name in roomNames() }
}

internal fun Device.roomNames(): Set<String> = model.rooms.filterNot { it.joining }.map { it.name.value }.toSet()
