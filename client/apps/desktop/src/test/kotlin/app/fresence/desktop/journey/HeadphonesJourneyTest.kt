package app.fresence.desktop.journey

import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import app.fresence.model.ElementId
import app.fresence.model.RoomId
import app.fresence.model.isAccessoryBattery
import fresence.content.v1.BatteryTile
import fresence.content.v1.Card
import fresence.content.v1.Element
import fresence.content.v1.Layout
import fresence.content.v1.Place
import fresence.content.v1.Widget
import kotlin.test.Test
import kotlin.time.Duration.Companion.days

private const val TILE = "w-battery"
private const val LONG_NAME = "Sony WH-1000XM5 Wireless Noise Cancelling Headphones of Ann"
private const val DENIED = "Access to nearby devices is not allowed"
private const val NONE_PAIRED = "No headphones to add"

private val AddHeadphones = hasText("Add headphones") and hasClickAction()
private val Offer = hasText(LONG_NAME) and hasClickAction()
private val Headphones = hasText(LONG_NAME, substring = true) and isToggleable()
private val BatteryOnTheGrid = SemanticsMatcher("the battery tile in the editor") { node ->
    node.config.any { it.key.name == "DrawnTileId" && it.value == TILE }
}

private fun Device.roomNamed(name: String): RoomId = model.rooms.first { it.name.value == name }.id

private fun Device.sharesARoomNamed(name: String, friend: Device) = step("shares the room $name with $friend") {
    engine { createRoom(name) }
    await("room $name") { name in roomNames() }
    val room = roomNamed(name)
    val link = engine { invite(room, maxUses = 1, ttl = 1.days) }
    friend.engine { join(link) }
    await("$friend in $name") { model.rooms.first { it.id == room }.members.size == 2 }
}

private fun Device.wearsABatteryTileOnEveryCard(room: RoomId) = step("has a battery tile on the card for all rooms and for one") {
    val phone = checkNotNull(model.me).device.bytes
    val tile = Widget(id = TILE, place = Place(col = 0, row = 0, cols = 2, rows = 2), battery = BatteryTile(devices = listOf(phone)))
    val layout = Layout(detail = listOf(tile))
    engine {
        editAccount(null) {
            it.copy(
                main_card = (it.main_card ?: Card()).copy(layout = layout),
                room_cards = mapOf(room.bytes.hex() to Card(layout = layout)),
            )
        }
    }
}

private fun Device.opensTheBatteryTileOf(scope: String) = step("opens the battery tile of the card for $scope") {
    press(hasText(scope) and hasClickAction())
    touches(BatteryOnTheGrid) { click() }
    await("panel of the tile") { shows(AddHeadphones) }
}

private fun Device.asksForHeadphones() = step("asks for headphones") { scrollsToAndPresses(AddHeadphones) }

private fun Device.lists(room: RoomId?): List<String> {
    val content = checkNotNull(model.me).content
    val card = if (room == null) content.main_card else content.room_cards[room.bytes.hex()]
    return card?.layout?.detail.orEmpty().flatMap { it.battery?.accessories.orEmpty() }.map { it.element }
}

private fun Device.elementsOf(owner: Device, room: RoomId): Map<ElementId, Element> {
    val person = model.cards[room]?.get(checkNotNull(owner.model.me).account) ?: return emptyMap()
    return person.elements[checkNotNull(owner.model.me).device].orEmpty()
}

private fun Device.headphonesOf(owner: Device, room: RoomId): List<Element> =
    elementsOf(owner, room).filterKeys { isAccessoryBattery(it.value) }.values.toList()

private fun Device.seesTheHeadphonesOnlyInTheRoom(owner: Device, listing: RoomId, other: RoomId) =
    step("sees the headphones of $owner only where the card lists them") {
        await("headphones in the room that lists them") { headphonesOf(owner, listing).singleOrNull()?.accessory?.name == LONG_NAME }
        await("charge of the phone in the other room") { ElementId("battery") in elementsOf(owner, other) }
        await("nothing of the headphones in the other room") { headphonesOf(owner, other).isEmpty() }
    }

class HeadphonesJourneyTest {
    @Test
    fun headphonesAddedOnOneRoomCardReachThatRoomOnlyAndStayAfterARestart() {
        val headphones = PairedHeadphones()
        journey("headphones on a battery tile", phone("ann", headphones = headphones), computer("bob")) { (ann, bob) ->
            listOf(ann, bob).forEach(Device::opensTheApp)
            ann.isCalled("Ann")
            bob.isCalled("Bob")
            val home = ann.model.rooms.first().id
            ann.hasFriend(bob)
            ann.sharesARoomNamed("Work", bob)
            val work = ann.roomNamed("Work")
            ann.wearsABatteryTileOnEveryCard(home)
            ann.opensTheEditor()
            val listing = ann.model.rooms.first { it.id == home }.name.value
            ann.opensTheBatteryTileOf(listing)

            headphones.allowed = false
            ann.asksForHeadphones()
            ann.sees(DENIED)

            headphones.allowed = true
            ann.asksForHeadphones()
            ann.sees(NONE_PAIRED)
            ann.stopsSeeing(DENIED)

            headphones.paired = listOf(LONG_NAME)
            ann.asksForHeadphones()
            ann.step("picks the headphones") { ann.scrollsToAndPresses(Offer) }
            ann.step("has them listed on the card of that room alone") {
                ann.await("listed") { ann.lists(home) == headphones.ids.toList() && ann.lists(null).isEmpty() }
            }
            bob.seesTheHeadphonesOnlyInTheRoom(ann, listing = home, other = work)

            headphones.disconnects(ann.clock.now())
            bob.step("sees since when they are away") {
                bob.await("time they were last seen") { bob.headphonesOf(ann, home).single().accessory?.seen_at != null }
            }

            ann.restartsTheApp()
            ann.opensTheEditor()
            ann.opensTheBatteryTileOf(listing)
            ann.step("still has them on the tile") { ann.await("toggle") { ann.shows(Headphones) } }
            bob.seesTheHeadphonesOnlyInTheRoom(ann, listing = home, other = work)

            ann.step("takes them off the tile") { ann.scrollsToAndPresses(Headphones) }
            bob.step("stops getting them") {
                bob.await("no headphones in the room") { ann.lists(home).isEmpty() && bob.headphonesOf(ann, home).isEmpty() }
            }
        }
    }
}
