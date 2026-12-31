package app.fresence.desktop.journey

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import app.fresence.ui.connection.CONNECTION_ICON_TAG
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val INVITE_CARD = "Invite friends"
private const val LINK_CARD = "Link a computer"
private val Look = hasText("Look") and hasClickAction()
private val FriendsSee = hasText("What friends see") and hasClickAction()
private val AppSettings = hasText("App") and hasClickAction()
private val Invite = hasText(INVITE_CARD) and hasClickAction()
private val Link = hasText(LINK_CARD) and hasClickAction()
private val Rooms = hasText("Rooms") and hasClickAction()
private val Gear = hasContentDescription("Settings") and hasClickAction()
private val ToCard = hasContentDescription("Your card") and hasClickAction()

class SettingsJourneyTest {
    @Test
    fun thePhoneRootOpensItsPagesAndAPhoneWithNoFriendsInvitesToItsFirstRoom() = journey("settings on a phone", phone("ann")) { (ann) ->
        ann.opensTheApp()
        ann.step("has the first room to itself") { ann.await("the first room") { ann.model.rooms.size == 1 } }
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
        ann.step("invited to the room it already had") { ann.await("one room") { ann.model.rooms.size == 1 } }
        ann.sees(LINK_CARD)
        ann.sees(INVITE_CARD)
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

    @Test
    fun theCardAndTheSettingsSwapUnderTheSpotOfTheGear() = journey("jumping between pages", computer("ann")) { (ann) ->
        ann.opensTheApp()
        ann.step("has its first room") { ann.await("the first room") { ann.model.rooms.size == 1 } }
        val gear = ann.centerOf(Gear)
        ann.opensSettings()
        ann.step("finds the way to its card where the gear was") { assertEquals(gear, ann.centerOf(ToCard)) }
        ann.step("jumps to its card") { ann.press(ToCard) }
        ann.sees("Tiles")
        ann.step("finds the way to the settings on the same spot") { assertEquals(gear, ann.centerOf(Gear)) }
        ann.step("jumps to the settings") { ann.press(Gear) }
        ann.sees("What friends see")
        ann.stopsSeeing("Tiles")
        ann.step("presses the spot twice in a hurry") { ann.clicksTwice(ToCard) }
        ann.sees("Tiles")
        ann.goesBack()
        ann.step("is home after one back") { assertEquals(gear, ann.centerOf(Gear)) }
        ann.stopsSeeing("Tiles")
        ann.stopsSeeing("What friends see")
    }

    @Test
    fun anOfflineRoomBesideTheListKeepsItsConnectionIconClearOfTheWayToTheCard() =
        journey("offline room in the settings", computer("ann"), phone("bob"), ownNetworks = true) { (ann, bob) ->
            listOf(ann, bob).forEach(Device::opensTheApp)
            ann.invitesAFriend()
            ann.givesTheInviteTo(bob)
            ann.closesTheInvite()
            bob.pastesTheInvite()
            bob.joins()
            ann.seesInTheRoom(bob)
            ann.opensSettings()
            ann.step("opens the rooms") { ann.press(Rooms) }
            ann.step("opens its room") { ann.press(hasText(ann.model.rooms.first().name.value) and hasClickAction()) }
            ann.losesTheNetwork()
            ann.step("shows the connection left of the way to the card") {
                assertTrue(ann.centerOf(hasTestTag(CONNECTION_ICON_TAG)).x + ann.widthOf(ToCard) <= ann.centerOf(ToCard).x)
            }
        }
}

private fun Device.closesTheInviteOfAPhone() = step("closes the invite") {
    sees("Copy link")
    goesBack()
    stopsSeeing("Copy link")
}
