package app.fresence.desktop.journey

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import kotlin.test.Test

private const val INVITE_CARD = "Invite friends"
private const val LINK_CARD = "Link a computer"
private val Look = hasText("Look") and hasClickAction()
private val FriendsSee = hasText("What friends see") and hasClickAction()
private val AppSettings = hasText("App") and hasClickAction()
private val Invite = hasText(INVITE_CARD) and hasClickAction()
private val Link = hasText(LINK_CARD) and hasClickAction()

class SettingsJourneyTest {
    @Test
    fun thePhoneRootOpensItsPagesAndAPhoneWithNoRoomInvitesFromACard() = journey("settings on a phone", phone("ann")) { (ann) ->
        ann.opensTheApp()
        ann.leavesItsFirstRoom()
        ann.opensSettings()
        ann.sees(INVITE_CARD)
        listOf(Look to "Stickers", FriendsSee to "Music", AppSettings to "Troubleshooting", Link to "Link a device").forEach { (row, content) ->
            ann.step("opens the page with $content") { ann.press(row) }
            ann.sees(content)
            ann.stopsSeeing(INVITE_CARD)
            ann.goesBack()
            ann.sees(INVITE_CARD)
        }

        ann.step("invites from the day-one card") { ann.press(Invite) }
        ann.closesTheInviteOfAPhone()
        ann.opensSettings()
        ann.sees("1 room")
        ann.sees(LINK_CARD)
        ann.stopsSeeing(INVITE_CARD)
    }

    @Test
    fun pagesBesideTheWideListHaveNoBackArrowOfTheirOwn() = journey("settings on a computer", computer("ann")) { (ann) ->
        ann.opensTheApp()
        ann.opensSettings()
        listOf(Look to "Stickers", FriendsSee to "Words", AppSettings to "Troubleshooting").forEach { (row, content) ->
            ann.step("opens the page with $content") { ann.press(row) }
            ann.sees(content)
            ann.step("sees only the back arrow of the list") { ann.await("one back arrow") { ann.texts().count { it == "Back" } == 1 } }
        }
    }
}

private fun Device.closesTheInviteOfAPhone() = step("closes the invite") {
    sees("Copy link")
    goesBack()
    stopsSeeing("Copy link")
}

private fun Device.leavesItsFirstRoom() = step("leaves its first room") {
    await("the first room") { model.rooms.isNotEmpty() }
    engine { leave(model.value.rooms.single().id) }
    await("no room") { model.rooms.isEmpty() }
}
