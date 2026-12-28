package app.fresence.widget

import app.fresence.model.AccountContent
import app.fresence.model.AccountId
import app.fresence.model.AppModel
import app.fresence.model.DeviceId
import app.fresence.model.DeviceName
import app.fresence.model.DeviceView
import app.fresence.model.ElementId
import app.fresence.model.Me
import app.fresence.model.MediaId
import app.fresence.model.MediaItem
import app.fresence.model.MediaRef
import app.fresence.model.MediaState
import app.fresence.model.MemberCard
import app.fresence.model.MemberView
import app.fresence.model.PersonView
import app.fresence.model.RoomId
import app.fresence.model.RoomName
import app.fresence.model.RoomView
import app.fresence.model.SessionState
import fresence.content.v1.Card
import fresence.content.v1.Device
import fresence.content.v1.DeviceKind
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Game
import fresence.content.v1.GameArt
import fresence.content.v1.GameTile
import fresence.content.v1.Incognito
import fresence.content.v1.Layout
import fresence.content.v1.PhotosTile
import fresence.content.v1.TileShape
import fresence.content.v1.Widget
import fresence.local.v1.Config
import fresence.media.v1.Kind
import okio.ByteString
import okio.ByteString.Companion.toByteString
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

internal val now = Instant.parse("2026-10-04T12:00:00Z")

internal object FixedClock : Clock {
    override fun now(): Instant = app.fresence.widget.now
}

private fun bytes(seed: Int): ByteString = Cast.bytes(seed)

private fun wire(at: Instant): java.time.Instant = java.time.Instant.ofEpochSecond(at.epochSeconds)

internal object Cast {
    fun bytes(seed: Int): ByteString = ByteArray(32) { (seed + it).toByte() }.toByteString()

    val me = AccountId(bytes(1))
    val myDevice = DeviceId(bytes(2))
    val theo = AccountId(bytes(10))
    val theoPc = DeviceId(bytes(11))
    val jonas = AccountId(bytes(20))
    val jonasPhone = DeviceId(bytes(21))
    val maya = AccountId(bytes(30))
    val mayaPhone = DeviceId(bytes(31))
    val mira = AccountId(bytes(40))
    val friends = RoomId(bytes(100))
    val weekend = RoomId(bytes(101))
}

private fun device(id: DeviceId, name: String) = Device(device_id = id.bytes, name = name, kind = DeviceKind.DEVICE_KIND_PHONE)

private fun card(name: String, device: Device, row: List<Widget> = emptyList(), incognito: Incognito? = null) =
    Card(name = name, devices = listOf(device), incognito = incognito, layout = Layout(row = row))

private fun game(at: Instant) = Element(
    id = "game",
    observed_at = wire(at),
    valid_for = java.time.Duration.ofSeconds(15),
    game = Game(name = "Bottlefield 6", started_at = wire(at - 67.minutes), art = GameArt(header_ = "https://art.example/header.jpg")),
)

private fun mediaItem(seed: Int, kind: Kind, owner: AccountId, postedAgo: Duration, left: Duration) =
    MediaItem(MediaRef(MediaId(bytes(seed)), kind, bytes(seed + 1)), owner, now - postedAgo, now + left, null)

private fun person(account: AccountId, device: DeviceId, online: Boolean, lastSeen: Instant?) =
    PersonView(account, online, lastSeen, 1, listOf(DeviceView(device, DeviceName("Phone"), DeviceKind.DEVICE_KIND_PHONE)))

internal val model: AppModel = run {
    val theoCard = card(
        "Theo",
        device(Cast.theoPc, "PC"),
        row = listOf(Widget(game = GameTile(ref = ElementRef(element = "game")))),
    )
    val jonasCard = card("Jonas", device(Cast.jonasPhone, "Phone"), incognito = Incognito(note = "In class", until = wire(now + 50.minutes)))
    val mayaCard = card("Maya", device(Cast.mayaPhone, "Phone"), row = listOf(Widget(shape = TileShape.TILE_SHAPE_CLOVER, photos = PhotosTile())))
    val content = AccountContent(main_card = Card(name = "Nika"), devices = listOf(device(Cast.myDevice, "Mine")))
    val members = mapOf(
        Cast.theo to MemberCard(theoCard, 1, mapOf(Cast.theoPc to mapOf(ElementId("game") to game(now)))),
        Cast.jonas to MemberCard(jonasCard, 1, emptyMap()),
        Cast.maya to MemberCard(mayaCard, 1, emptyMap()),
    )
    fun member(account: AccountId, gone: Boolean = false) = MemberView(account, gone, 0)
    fun room(id: RoomId, name: String, vararg others: MemberView) = RoomView(
        id,
        RoomName(name),
        listOf(member(Cast.me)) + others,
        emptyList(),
        false,
        false,
    )
    AppModel.initial(Config()).copy(
        session = SessionState.Online,
        me = Me(Cast.me, Cast.myDevice, listOf(DeviceView(Cast.myDevice, DeviceName("Mine"), DeviceKind.DEVICE_KIND_PHONE)), content, 1, null),
        rooms = listOf(
            room(Cast.friends, "Friends", member(Cast.jonas), member(Cast.theo), member(Cast.maya), member(Cast.mira, gone = true)),
            room(Cast.weekend, "Weekend", member(Cast.maya)),
        ),
        people = mapOf(
            Cast.theo to person(Cast.theo, Cast.theoPc, true, now - 5.seconds),
            Cast.jonas to person(Cast.jonas, Cast.jonasPhone, true, now - 8.seconds),
            Cast.maya to person(Cast.maya, Cast.mayaPhone, true, now - 2.seconds),
        ),
        cards = mapOf(Cast.friends to members, Cast.weekend to members.filterKeys { it == Cast.maya }),
        media = MediaState(
            items = mapOf(
                Cast.friends to listOf(
                    mediaItem(50, Kind.KIND_PHOTO, Cast.maya, 90.minutes, 6.hours),
                    mediaItem(52, Kind.KIND_PHOTO, Cast.maya, 30.minutes, 9.hours),
                    mediaItem(54, Kind.KIND_CLIP, Cast.maya, 12.minutes, 18.hours),
                    mediaItem(56, Kind.KIND_PHOTO, Cast.me, 20.minutes, 10.hours),
                    mediaItem(58, Kind.KIND_PHOTO, Cast.jonas, 20.minutes, 10.hours),
                    mediaItem(60, Kind.KIND_PHOTO, Cast.theo, 5.hours, (-1).minutes),
                ),
            ),
        ),
    )
}
