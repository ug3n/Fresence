package app.fresence.desktop.journey

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import app.fresence.model.AccountContent
import app.fresence.model.RoomView
import app.fresence.model.looksLike
import fresence.content.v1.Card
import fresence.content.v1.ElementRef
import fresence.content.v1.Layout
import fresence.content.v1.Place
import fresence.content.v1.SavedCard
import fresence.content.v1.SceneTile
import fresence.content.v1.TextTile
import fresence.content.v1.TileProgram
import fresence.content.v1.Widget
import kotlin.test.Test

private val Sets = (hasText("Choose a pack") or hasContentDescription("Choose a pack")) and hasClickAction()
private val Use = hasText("Use") and hasClickAction()

private fun words(text: String) = Layout(
    row = listOf(Widget(id = "w-$text", place = Place(col = 0, row = 0, cols = 4, rows = 1), text = TextTile(text = text))),
)

private fun drawn(tile: String) = Layout(
    row = listOf(Widget(id = "d-$tile", place = Place(col = 0, row = 0, cols = 2, rows = 1), scene = SceneTile(ref = ElementRef(element = "tile_$tile")))),
)

private fun setOf(name: String, tile: String) =
    SavedCard(name = name, layout = drawn(tile), tiles = mapOf(tile to TileProgram(name = name, code = "tile({ render: () => null })")))

private val mainByHand = words("main by hand")
private val roomByHand = words("room by hand")
private val tokyo = setOf("Tokyo", "tower")
private val lamp = setOf("Lamp", "lamp")

private val Device.content: AccountContent get() = checkNotNull(model.me).content
private val Device.room: RoomView get() = model.rooms.first()

private fun Device.mainShows(layout: Layout) = content.main_card?.layout?.looksLike(layout) == true

private fun Device.roomShows(layout: Layout) = content.room_cards[room.id.bytes.hex()]?.layout?.looksLike(layout) == true

private fun Device.holds(layout: Layout) = content.saved_cards.values.any { it.layout?.looksLike(layout) == true }

private fun Device.hasCardsByHandAndTwoSets() = step("has cards laid out by hand and two sets") {
    val shown = room.id.bytes.hex()
    engine {
        editAccount(null) {
            it.copy(
                main_card = (it.main_card ?: Card()).copy(layout = mainByHand),
                room_cards = mapOf(shown to Card(layout = roomByHand)),
                saved_cards = mapOf("tokyo" to tokyo, "lamp" to lamp),
            )
        }
    }
    await("cards by hand") { mainShows(mainByHand) && roomShows(roomByHand) }
}

private fun Device.editsTheCardOf(scope: String) = step("edits the card of $scope") { press(hasText(scope) and hasClickAction()) }

private fun Device.usesTheSet(name: String) = step("uses the set $name") {
    press(Sets)
    press(hasContentDescription(name) and hasClickAction())
    press(Use)
}

private fun Device.seesThat(what: String, check: Device.() -> Boolean) = step("sees that $what") { await(what) { check() } }

class CardScopeJourneyTest {
    @Test
    fun aSetUsedInARoomAndInAllRoomsKeepsEveryCardLaidOutByHand() = journey("sets in a room and in all rooms", computer("ann")) { (ann) ->
        ann.opensTheApp()
        ann.isCalled("Ann")
        ann.hasCardsByHandAndTwoSets()
        ann.opensTheEditor()

        ann.editsTheCardOf(ann.room.name.value)
        ann.sees("room by hand")
        ann.usesTheSet("Tokyo")
        ann.stopsSeeing("room by hand")
        ann.seesThat("the room alone shows Tokyo") { roomShows(drawn("tower")) && mainShows(mainByHand) && holds(roomByHand) }

        ann.editsTheCardOf("All rooms")
        ann.sees("main by hand")
        ann.usesTheSet("Tokyo")
        ann.stopsSeeing("main by hand")
        ann.seesThat("both show Tokyo") { roomShows(drawn("tower")) && mainShows(drawn("tower")) && holds(mainByHand) && holds(roomByHand) }

        ann.usesTheSet("Lamp")
        ann.seesThat("all rooms show Lamp and the room shows Tokyo") { mainShows(drawn("lamp")) && roomShows(drawn("tower")) }

        ann.step("gets a correction of Lamp") {
            ann.engine {
                editAccount(null) { it.copy(saved_cards = it.saved_cards + ("lamp" to it.saved_cards.getValue("lamp").copy(layout = drawn("tower")))) }
            }
        }
        ann.goesBack()
        ann.opensTheEditor()
        ann.seesThat("nothing by hand is lost") { mainShows(drawn("lamp")) && holds(mainByHand) && holds(roomByHand) && content.saved_cards.size == 4 }
    }

    @Test
    fun aSetUsedOfflineOutlivesAnEditOfTheOldCardOnThePhone() =
        journey("a set used offline against an edit on the phone", computer("ann"), phone("ann.phone")) { (ann, phone) ->
            listOf(ann, phone).forEach(Device::opensTheApp)
            ann.isCalled("Ann")
            ann.hasCardsByHandAndTwoSets()
            ann.opensDevices()
            ann.linksADevice()
            phone.saysIAlreadyUseFresence()
            phone.scans(ann)
            phone.seesThePicturesOf(ann)
            ann.confirms()
            phone.finishesLinking()
            phone.sharesTheAccountOf(ann)
            ann.finishesLinking()
            ann.step("closes the settings") { ann.press(hasContentDescription("Back") and hasClickAction()) }
            phone.seesThat("the sets arrived") { mainShows(mainByHand) && content.saved_cards.size == 2 }
            ann.opensTheEditor()
            ann.editsTheCardOf("All rooms")

            ann.losesTheNetwork()
            ann.usesTheSet("Tokyo")
            ann.seesThat("all rooms show Tokyo offline") { mainShows(drawn("tower")) }
            phone.step("edits the old card") {
                phone.engine { editAccount(null) { it.copy(main_card = it.main_card?.copy(layout = words("main by hand").renamed("on the phone"))) } }
            }
            ann.getsTheNetworkBack()

            for (device in listOf(ann, phone)) {
                device.seesThat("Tokyo is on show and the card by hand is kept") { mainShows(drawn("tower")) && holds(mainByHand) }
            }
        }
}

private fun Layout.renamed(text: String) = copy(row = row.map { it.copy(text = TextTile(text = text)) })
