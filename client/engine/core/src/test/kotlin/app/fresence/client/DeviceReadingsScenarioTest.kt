package app.fresence.client

import app.fresence.client.collect.CollectRequest
import app.fresence.client.collect.Collector
import app.fresence.client.collect.Readings
import app.fresence.client.collect.hideRulesOf
import app.fresence.client.delivery.ContentStore
import app.fresence.client.identity.accountGroupId
import app.fresence.client.tiles.packed
import app.fresence.model.AccountId
import app.fresence.model.DeviceId
import app.fresence.model.RoomId
import app.fresence.model.StoredTile
import app.fresence.model.scene.TileTrouble
import app.fresence.model.withStoredTile
import fresence.content.v1.Accessory
import fresence.content.v1.Battery
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.HideSettings
import fresence.content.v1.Incognito
import fresence.content.v1.Layout
import fresence.content.v1.Media
import fresence.content.v1.Place
import fresence.content.v1.SceneTile
import fresence.content.v1.Steps
import fresence.content.v1.TileChoice
import fresence.content.v1.TileProgram
import fresence.content.v1.Widget
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.junit.ClassRule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private const val VIEW = "tile({ sample: { walk: { steps: 0 } }, render: ({ data }) => [text(data.walk.steps + ' steps', 0, 0, 12)] });"
private const val SOURCE = "source({ needs: { walk: { app: 'steps' } } });"

private class Sensors(vararg held: Element) : Collector {
    @Volatile
    private var held = held.toList()

    @Volatile
    var asked = emptySet<String>()
        private set

    override val changes = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    override suspend fun collect(request: CollectRequest): Readings {
        asked = request.wanted
        val hidden = hideRulesOf(request.hide)
        return Readings.of(*held.filterNot { it.media?.let(hidden::hidesMedia) == true }.toTypedArray())
    }

    override fun incognitoStarted(at: Instant) = Unit

    fun read(vararg next: Element) {
        held = next.toList()
        changes.tryEmit(Unit)
    }
}

private const val TRACK_VIEW = "tile({ sample: { song: { title: 'Song' } }, render: ({ data }) => " +
    "[text(data.song && data.song.title || 'silence', 0, 0, 12)] });"
private const val TRACK_SOURCE = "source({ needs: { song: { app: 'media' } } });"

private fun track(title: String) = Element(id = "media", media = Media(title = title, player = "player"))

private fun steps(count: Int) = Element(id = "steps", steps = Steps(count = count))

private suspend fun TestDevice.account(): AccountId = checkNotNull(awaitModel { it.me != null }.me).account

private suspend fun TestDevice.deviceId(): DeviceId = checkNotNull(awaitModel { it.me != null }.me).device

private suspend fun TestDevice.givenBy(device: DeviceId): Set<String> = ContentStore(core.stores.mls, RecordingLogger())
    .all(accountGroupId(account()).toByteString())
    .filter { it.device == device }.mapNotNullTo(HashSet()) { it.content.reading?.element?.id }

private fun widget(tile: String, drawer: ByteString) =
    Widget(place = Place(cols = 2, rows = 1), scene = SceneTile(ref = ElementRef(element = "tile_$tile", device = drawer)))

class DeviceReadingsScenarioTest {
    private class Stage(val phone: TestDevice, val laptop: TestDevice, val friend: TestDevice, val room: RoomId, val walked: Sensors) {
        suspend fun place(tile: String, view: String, source: String, input: String, reading: String, form: (TileProgram) -> StoredTile = StoredTile::Old) {
            val from = TileChoice(from = listOf(ElementRef(element = reading, device = phone.deviceId().bytes)))
            val stored = form(TileProgram(code = view, source = source, choices = mapOf(input to from)))
            val layout = Layout(detail = listOf(widget(tile, laptop.deviceId().bytes)))
            laptop.editAccount(null) {
                it.copy(main_card = it.main_card?.copy(layout = layout), tiles = emptyMap(), custom_tiles = emptyMap()).withStoredTile(tile, stored)
            }
        }

        suspend fun friendSees(text: String) = laptop.account().let { author ->
            friend.awaitModel("the friend to see $text", 30.seconds) { m ->
                val scenes = m.cards[room]?.get(author)?.elements.orEmpty().values.flatMap { it.values }.mapNotNull { it.scene }
                scenes.any { sizes -> sizes.drawings.any { drawing -> drawing.scene?.nodes.orEmpty().any { it.text?.text == text } } }
            }
        }

        suspend fun friendSeesNoDrawing() = laptop.account().let { author ->
            friend.awaitModel("the friend to see no drawing", 30.seconds) { m ->
                m.cards[room]?.get(author)?.elements.orEmpty().values.flatMap { it.values }.none { it.scene != null }
            }
        }

        suspend fun laptopHolds(vararg readings: String) {
            val from = phone.deviceId()
            val expected = setOf<String>(*readings)
            assertEquals(expected, laptop.awaitPasses(pass = {}, probe = { laptop.givenBy(from) }, done = { it == expected }))
        }
    }

    private suspend fun stage(vararg held: Element): Stage {
        val walked = Sensors(*held)
        val phone = harness.device("Phone", platform = "android", collector = walked).also { it.createAccount("Ann") }
        val laptop = harness.device("Laptop", collector = Sensors())
        laptop.joinAccountOf(phone)
        listOf(phone, laptop).forEach { it.core.setPresent(true) }
        val friend = harness.device("Bob").also { it.createAccount("Bob") }
        val room = phone.createRoom("Friends")
        friend.joinAndWait(phone.invite(room, maxUses = 1, ttl = 1.days))
        laptop.awaitModel("the room", 30.seconds) { it.rooms.any { joined -> joined.id == room && !joined.joining } }
        return Stage(phone, laptop, friend, room, walked)
    }

    @Test
    fun theLaptopSaysThatThePhoneHasNotDrawnOnlyWhereADrawingCanCome() = scenario {
        try {
            val stage = stage(steps(4200))
            val laptop = stage.laptop
            val drawer = stage.phone.deviceId().bytes
            laptop.awaitModel("the phone on the card of the account", 30.seconds) { model ->
                model.me?.content?.let { it.main_card != null && it.devices.any { device -> device.device_id == drawer } } == true
            }
            stage.phone.stop()
            suspend fun laptopWaitsFor(expected: ByteString?) = withTimeout(30.seconds) {
                laptop.core.customTiles.view.first { view ->
                    view.tiles.any { it.id == "walk" && (it.trouble as TileTrouble.AwaitsDrawing?)?.drawer?.device_id == expected }
                }
            }

            val layout = Layout(detail = listOf(widget("walk", drawer)))
            val program = TileProgram(code = VIEW, source = SOURCE)
            laptop.editAccount(null) { it.copy(main_card = it.main_card?.copy(layout = layout), tiles = mapOf("walk" to program)) }
            laptopWaitsFor(drawer)

            laptop.editAccount(null) { it.copy(incognito = Incognito()) }
            laptopWaitsFor(null)
            laptop.editAccount(null) { it.copy(incognito = null) }
            laptopWaitsFor(drawer)

            harness.device("Phone", home = stage.phone.home, platform = "android", collector = Sensors(steps(4200))).core.setPresent(true)
            laptopWaitsFor(null)
        } finally {
            harness.stopDevices()
        }
    }

    @Test
    fun aTileOfTheNewApiTakesTheReadingOfAnotherOwnDevice() = scenario {
        try {
            val stage = stage(steps(4200))
            stage.place("walk", VIEW, SOURCE, "walk", "steps") { it.packed() }

            stage.friendSees("4200 steps")
            stage.laptopHolds("steps")
        } finally {
            harness.stopDevices()
        }
    }

    @Test
    fun aTileTakesTheReadingOfAnotherOwnDeviceAndOnlyWhileItIsPlaced() = scenario {
        try {
            val stage = stage(steps(4200))
            stage.place("walk", VIEW, SOURCE, "walk", "steps")

            stage.friendSees("4200 steps")
            stage.laptopHolds("steps")
            assertEquals(true, "steps" in stage.walked.asked, "the phone's own card has no steps")
            val ofPhone = ContentStore(stage.friend.core.stores.mls, RecordingLogger()).all(stage.room.bytes)
                .flatMap { written -> written.content.section?.elements.orEmpty().map { it.id } + listOfNotNull(written.content.reading?.element?.id) }
            assertEquals(emptyList(), ofPhone.filter { it == "steps" }, "the room got the value itself")

            stage.laptop.editAccount(null) { it.copy(main_card = it.main_card?.copy(layout = Layout())) }
            stage.laptopHolds()
        } finally {
            harness.stopDevices()
        }
    }

    @Test
    fun aChosenAccessoryReachesTheOwnDeviceThatDrawsAndNoRoom() = scenario {
        try {
            val buds = Element(id = "accessory:01:battery", accessory = Accessory(name = "Buds", kind = "headphones", battery = Battery(level = 0.3f)))
            val stage = stage(buds)
            val source = "source({ needs: { power: { app: 'battery', from: 'many', accessories: true } } });"
            val view = "tile({ sample: { power: [] }, render: ({ data }) => [text(data.power.map(row => row.name + ' ' + row.level).join(), 0, 0, 12)] });"
            stage.place("worn", view, source, "power", buds.id)

            stage.friendSees("Buds 30")
            stage.laptopHolds(buds.id)
            val sentToRoom = ContentStore(stage.friend.core.stores.mls, RecordingLogger()).all(stage.room.bytes)
                .flatMap { written -> written.content.section?.elements.orEmpty().map { it.id } + listOfNotNull(written.content.reading?.element?.id) }
            assertEquals(emptyList(), sentToRoom.filter { it == buds.id }, "the room got the value itself")

            stage.laptop.editAccount(null) { it.copy(main_card = it.main_card?.copy(layout = Layout())) }
            stage.laptopHolds()
        } finally {
            harness.stopDevices()
        }
    }

    @Test
    fun theReadingOfADeviceThatLeftIsDropped() = scenario {
        try {
            val stage = stage(steps(4200))
            stage.place("walk", VIEW, SOURCE, "walk", "steps")
            stage.laptopHolds("steps")

            stage.laptop.revokeDevice(stage.phone.deviceId())
            stage.laptopHolds()
        } finally {
            harness.stopDevices()
        }
    }

    @Test
    fun incognitoTakesBackWhatWasSentAndSendsNothingNew() = scenario {
        try {
            val stage = stage(steps(4200))
            stage.place("walk", VIEW, SOURCE, "walk", "steps")
            stage.friendSees("4200 steps")

            stage.laptop.editAccount(null) { it.copy(incognito = Incognito()) }
            stage.laptopHolds()
            stage.walked.read(steps(9000))
            stage.friendSeesNoDrawing()
            stage.laptopHolds()

            stage.laptop.editAccount(null) { it.copy(incognito = null) }
            stage.friendSees("9000 steps")
        } finally {
            harness.stopDevices()
        }
    }

    @Test
    fun aRoomUnderIncognitoGetsNoDrawingOfAnotherDevicesReading() = scenario {
        try {
            val stage = stage(steps(4200))
            stage.place("walk", VIEW, SOURCE, "walk", "steps")
            stage.friendSees("4200 steps")

            stage.laptop.editAccount(null) { it.copy(room_incognito = mapOf(stage.room.bytes.hex() to Incognito())) }
            stage.friendSeesNoDrawing()
            stage.laptopHolds("steps")
        } finally {
            harness.stopDevices()
        }
    }

    @Test
    fun aTrackHiddenAfterItWasSentLeavesTheNextDrawing() = scenario {
        try {
            val stage = stage(track("Secret Song"))
            stage.place("song", TRACK_VIEW, TRACK_SOURCE, "song", "media")
            stage.friendSees("Secret Song")

            stage.laptop.editAccount(null) { it.copy(hide = HideSettings(rules = listOf("secret"))) }
            stage.friendSees("silence")
            stage.laptopHolds()
        } finally {
            harness.stopDevices()
        }
    }

    @Test
    fun aHiddenTrackLeavesTheDrawingWhileTheDeviceThatSentItIsOff() = scenario {
        try {
            val stage = stage(track("Secret Song"))
            stage.place("song", TRACK_VIEW, TRACK_SOURCE, "song", "media")
            stage.friendSees("Secret Song")
            stage.phone.stop()

            stage.laptop.editAccount(null) { it.copy(hide = HideSettings(rules = listOf("secret"))) }
            stage.friendSees("silence")
        } finally {
            harness.stopDevices()
        }
    }

    @Test
    fun aSourceSwitchedOffTakesItsReadingBack() = scenario {
        try {
            val stage = stage(steps(4200))
            stage.place("walk", VIEW, SOURCE, "walk", "steps")
            stage.laptopHolds("steps")

            stage.walked.read()
            stage.laptopHolds()
        } finally {
            harness.stopDevices()
        }
    }

    @Test
    fun aDeviceThatNeverPlayedAnythingSaysSo() = scenario {
        try {
            val stage = stage()
            stage.place("song", TRACK_VIEW, TRACK_SOURCE, "song", "media")

            stage.friendSees("silence")
            stage.laptopHolds()
        } finally {
            harness.stopDevices()
        }
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(pace = TestPace(), quick = true)
    }
}
