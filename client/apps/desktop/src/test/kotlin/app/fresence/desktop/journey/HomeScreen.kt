package app.fresence.desktop.journey

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import app.fresence.model.avatarIn
import kotlin.time.Duration.Companion.days

private val Rename = hasContentDescription("Change name")
private val RenameOnTheCard = hasContentDescription("Rename") and hasClickAction()
private val ChangePhoto = hasContentDescription("Change photo") and hasClickAction()
private val SaveCrop = hasText("Save") and hasClickAction()
private val NameSetting = hasText("Name") and hasClickAction()
private val Back = hasContentDescription("Back") and hasClickAction()
private val HaveAccount = hasText("Sign in") and hasClickAction()
private val Settings = hasContentDescription("Settings") and hasClickAction()
private val DeleteAccount = hasText("Delete account") and hasClickAction()
private val ConfirmDelete = hasText("Delete") and hasClickAction()
private val CancelDeletion = hasText("Cancel") and hasClickAction()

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

internal fun Device.renamesOnItsCard(name: String) = step("renames itself $name on its card") {
    holdsItsCard()
    press(RenameOnTheCard)
    type(name)
    await("name $name") { model.me?.content?.main_card?.name == name }
}

internal fun Device.changesThePhotoOnItsCard() = step("changes the photo on its card") {
    choosesNext(somePhoto())
    holdsItsCard()
    press(ChangePhoto)
    press(SaveCrop)
    await("closed crop") { !shows(SaveCrop) }
}

internal fun Device.seesThePhotoOfPerson(friend: Device) = step("sees the profile photo of $friend") {
    val account = checkNotNull(friend.model.me).account
    await("profile photo of $friend") { model.rooms.any { model.avatarIn(it.id, account) != null } }
}

internal fun Device.seesTheProfilePhotosOfOthers(count: Int) = step("sees the profile photos of $count others") {
    await("$count profile photos") {
        val me = model.me?.account
        model.rooms.any { room -> room.members.count { it.account != me && model.avatarIn(room.id, it.account) != null } == count }
    }
}

internal fun Device.saysIAlreadyUseFresence() = step("says it already uses Fresence") { press(HaveAccount) }

internal fun Device.opensSettings() = step("opens the settings") { press(Settings) }

internal fun Device.asksToDeleteItsAccount() = step("asks to delete its account") {
    opensSettings()
    press(DeleteAccount)
}

internal fun Device.confirmsTheDeletion() = step("confirms the deletion") { press(ConfirmDelete) }

internal fun Device.cancelsTheDeletion() = step("cancels the deletion") {
    press(CancelDeletion)
    sees("Leaves every room")
}

private fun Device.ownName() = model.me?.content?.main_card?.name

internal fun Device.hasFriend(friend: Device) = step("has $friend in its room") {
    val room = model.rooms.first().id
    if (friend.ownName() == ownName()) friend.engine { rename("$friend by another name") }
    val link = engine { invite(room, maxUses = 1, ttl = 1.days) }
    friend.engine { join(link) }
    listOf(this, friend).forEach { device ->
        device.await("room of both") {
            val both = listOf(this, friend).map { it.model.me?.account }
            device.model.rooms.any { it.id == room && !it.joining && it.members.map { member -> member.account }.containsAll(both) }
        }
    }
}

internal fun Device.hasRoom(name: String) = step("has a room $name") {
    engine { createRoom(name) }
    await("room $name") { name in roomNames() }
}

internal fun Device.roomNames(): Set<String> = model.rooms.filterNot { it.joining }.map { it.name.value }.toSet()
