package app.fresence.ui.onboarding.sample

import app.fresence.model.AccountContent
import app.fresence.model.AccountId
import app.fresence.model.AccountName
import app.fresence.model.AppModel
import app.fresence.model.ClientError
import app.fresence.model.DeviceId
import app.fresence.model.DeviceName
import app.fresence.model.DevicePresenceView
import app.fresence.model.DeviceView
import app.fresence.model.ElementId
import app.fresence.model.InviteSeq
import app.fresence.model.InviteView
import app.fresence.model.InviterView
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
import app.fresence.model.UploadId
import app.fresence.model.UploadStatus
import app.fresence.model.UploadView
import app.fresence.model.cardFor
import app.fresence.model.incognitoInEffect
import app.fresence.model.withFallback
import fresence.content.v1.Card
import fresence.content.v1.Color
import fresence.content.v1.DeviceKind
import fresence.content.v1.Element
import fresence.content.v1.Form
import fresence.content.v1.HideSettings
import fresence.content.v1.Layout
import fresence.content.v1.Pack
import fresence.content.v1.PersonSettings
import fresence.content.v1.WeatherPlace
import fresence.local.v1.Command
import fresence.local.v1.Config
import fresence.media.v1.Kind
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

private const val SAMPLE_CONTENT_SEQ = 7L

fun sampleConfig() = Config(
    players = listOf("spotify"),
    samples_gone = true,
    detect_dnd = true,
    steps_source = true,
    collect_interval_s = 30,
    commands = listOf(Command(id = "vpn", command = "vpn-status", interval_s = 60, timeout_s = 5, label = "VPN")),
)

// By position, not random: a pin from outside the app must still find its tile after the demo card is rebuilt.
internal fun Layout.withSampleIds(): Layout = copy(
    row = row.mapIndexed { i, tile -> tile.copy(id = tile.id.ifEmpty { "row$i" }) },
    detail = detail.mapIndexed { i, tile -> tile.copy(id = tile.id.ifEmpty { "detail$i" }) },
)

fun sampleContent(now: Instant): AccountContent {
    val devices = listOf(
        deviceEntry(Sample.desktop, "Work PC", DeviceKind.DEVICE_KIND_DESKTOP),
        deviceEntry(Sample.phone, "Pixel", DeviceKind.DEVICE_KIND_PHONE),
    )
    val main = Card(
        name = Sample.ME_NAME,
        layout = Layout(
            row = listOf(
                mediaTile(place(0, 0, 2, 1)),
                computerTile(Sample.desktop, listOf("cpu", "memory"), place(2, 0, 2, 1)),
            ),
            detail = listOf(
                batteryTile(Sample.phone, place(0, 0, 1, 1), Look(Color.COLOR_PRIMARY_CONTAINER)),
                measure("steps", place(1, 0, 3, 1), Look(Color.COLOR_TERTIARY_CONTAINER, form = Form.FORM_RING)),
                weatherTile(place(0, 1, 2, 2), Look(Color.COLOR_SECONDARY_CONTAINER, form = Form.FORM_SKY)),
                photosTile(place(2, 1, 2, 2)),
                textTile("Back at six", "Calls until then", place(0, 3, 2, 1)),
                measure("cmd_vpn", place(2, 3, 1, 1), Look(form = Form.FORM_CHIP, label = "VPN")),
                measure("sleep", place(3, 3, 1, 1), Look(form = Form.FORM_RING, label = "Sleep")),
            ),
        ),
    )
    val weekend = Card(
        layout = Layout(
            row = listOf(batteryTile(Sample.phone, place(0, 0, 1, 1)), measure("app", place(1, 0, 2, 1), Look(form = Form.FORM_TEXT))),
            detail = listOf(clockTile(place(0, 0, 2, 1))),
        ),
    )
    val coder = Pack(
        id = "coder",
        name = "Coder",
        layout = Layout(
            row = listOf(mediaTile(place(0, 0, 2, 1)), measure("uptime", place(2, 0, 2, 1), Look(form = Form.FORM_TEXT, icon = "power_settings_new"))),
            detail = listOf(
                measure("memory", place(0, 0, 1, 1), Look(form = Form.FORM_RING)),
                measure("disk", place(1, 0, 2, 1), Look(form = Form.FORM_FIGURE)),
            ),
        ),
    )
    return AccountContent(
        name_secret = sampleBytes(450),
        main_card = main.copy(layout = main.layout?.withSampleIds()),
        room_cards = mapOf(Sample.weekend.bytes.hex() to weekend.copy(layout = weekend.layout?.withSampleIds())),
        packs = listOf(coder),
        devices = devices,
        settings = PersonSettings(
            weather_place = WeatherPlace(name = "Londinium", area = "Britannia", lat_e4 = 515_072, lon_e4 = -1_276),
            chess_user = "pawnstorm",
            media_ttl = wire(8.hours),
            photo_ttl = wire(8.hours),
            clip_ttl = wire(1.days),
            notify_friends = true,
        ),
        hide = HideSettings(apps = listOf("Settings")),
        feedback_devices = mapOf("P9WD" to "Work PC"),
    )
}

fun ownCard(content: AccountContent, room: RoomId, seq: Long, elements: Map<DeviceId, Map<ElementId, Element>>): MemberCard =
    MemberCard(cardFor(content, room).withFallback(), seq, elements)

fun Map<DeviceId, List<Element>>.byId(): Map<DeviceId, Map<ElementId, Element>> = mapValues { (_, list) -> list.associateBy { ElementId(it.id) } }

fun deviceViews(content: AccountContent, active: List<DeviceView>): List<DeviceView> =
    active.map { d -> content.devices.firstOrNull { it.device_id == d.id.bytes }?.let { DeviceView(d.id, DeviceName(it.name), it.kind) } ?: d }

fun inviteView(seq: Long, now: Instant, left: Duration, maxUses: Int, by: AccountId, uses: Int = 0) =
    InviteView(InviteSeq(seq), now + left, maxUses, uses, false, by)

fun mediaItems(cards: Map<RoomId, Map<AccountId, MemberCard>>, now: Instant): Map<RoomId, List<MediaItem>> = cards.mapValues { (_, members) ->
    members.flatMap { (owner, card) ->
        card.elements.values.flatMap { it.values }.mapNotNull { element -> mediaItem(owner, element, now) }
    }.sortedWith(compareByDescending<MediaItem> { it.postedAt }.thenBy { it.ref.id.bytes })
}.filterValues { it.isNotEmpty() }

private fun mediaItem(owner: AccountId, element: Element, now: Instant): MediaItem? {
    val photo = element.photo
    val clip = element.clip
    val item = when {
        photo != null -> {
            val ref = MediaRef(MediaId(photo.media_id), Kind.KIND_PHOTO, photo.key)
            MediaItem(ref, owner, photo.posted_at?.instant(), photo.expires_at.instantOrEpoch(), photo.notify_at?.instant())
        }
        clip != null -> {
            val ref = MediaRef(MediaId(clip.media_id), Kind.KIND_CLIP, clip.key)
            MediaItem(ref, owner, clip.posted_at?.instant(), clip.expires_at.instantOrEpoch(), clip.notify_at?.instant())
        }
        else -> return null
    }
    return item.takeIf { it.expiresAt > now }
}

private fun com.squareup.wire.Instant?.instantOrEpoch(): Instant = this?.instant() ?: Instant.fromEpochSeconds(0)

private fun member(account: AccountId, gone: Boolean = false) = MemberView(account, gone, admin = account == Sample.me)

private fun friendsRoom(now: Instant) = RoomView(
    id = Sample.friends,
    name = RoomName("Friends"),
    members = listOf(
        member(Sample.me),
        member(Sample.theo),
        member(Sample.maya),
        member(Sample.jonas),
        member(Sample.ilya),
        member(Sample.nora),
        member(Sample.mira, gone = true),
    ),
    invites = listOf(
        inviteView(1, now, 23.hours, maxUses = 5, by = Sample.maya, uses = 2),
        inviteView(2, now, 2.days, maxUses = 1, by = Sample.me),
        inviteView(4, now, (-1).hours, maxUses = 1, by = Sample.theo),
    ),
    updateNeeded = false,
    joining = false,
)

private fun sampleRooms(now: Instant): List<RoomView> = listOf(
    friendsRoom(now),
    RoomView(
        id = Sample.weekend,
        name = RoomName("Weekend"),
        members = listOf(member(Sample.me), member(Sample.maya)),
        invites = emptyList(),
        updateNeeded = false,
        joining = false,
    ),
    RoomView(
        id = Sample.office,
        name = RoomName("Office"),
        members = listOf(member(Sample.me), member(Sample.anton), member(Sample.lena)),
        invites = emptyList(),
        updateNeeded = false,
        joining = false,
    ),
    RoomView(
        id = Sample.bookClub,
        name = RoomName("Book club"),
        members = listOf(member(Sample.me), member(Sample.sasha)),
        invites = emptyList(),
        updateNeeded = false,
        joining = true,
        inviter = InviterView(Sample.sasha, AccountName("Sasha")),
    ),
    RoomView(
        id = Sample.oldCrew,
        name = RoomName("Old crew"),
        members = listOf(member(Sample.me), member(Sample.pavel)),
        invites = emptyList(),
        updateNeeded = true,
        joining = false,
    ),
)

fun sampleModel(now: Instant, config: Config = sampleConfig()): AppModel {
    val content = sampleContent(now)
    val theo = theo(now)
    val maya = maya(now)
    val mayaWeekend = maya(now, small = true)
    val jonas = jonas(now)
    val ilya = ilya(now)
    val nora = nora(now)
    val anton = anton(now)
    val lena = lena(now)
    val friendsMembers = listOf(theo, maya, jonas, ilya, nora)

    fun mine(room: RoomId, photo: Boolean) = ownCard(content, room, SAMPLE_CONTENT_SEQ, myElements(now, photo).byId())

    fun theirs(member: Member, room: RoomId) = member.memberCard()

    val cards = mapOf(
        Sample.friends to (listOf(Sample.me to mine(Sample.friends, true)) + friendsMembers.map { it.account to theirs(it, Sample.friends) }).toMap(),
        Sample.weekend to mapOf(Sample.me to mine(Sample.weekend, true), Sample.maya to theirs(mayaWeekend, Sample.weekend)),
        Sample.office to mapOf(Sample.me to mine(Sample.office, false), Sample.anton to anton.memberCard(), Sample.lena to lena.memberCard()),
    )
    val everyone = friendsMembers + anton + lena
    val people = everyone.associate { it.account to it.person() } + mapOf(
        Sample.sasha to PersonView(Sample.sasha, true, now, 1, emptyList()),
        Sample.pavel to PersonView(Sample.pavel, false, now - 2.days, 1, emptyList()),
    )

    val rooms = sampleRooms(now)
    val chain = listOf(
        DeviceView(Sample.desktop, DeviceName(""), DeviceKind.DEVICE_KIND_DESKTOP),
        DeviceView(Sample.phone, DeviceName(""), DeviceKind.DEVICE_KIND_PHONE),
    )
    val devices = deviceViews(content, chain)
    val uploads = listOf(
        UploadView(UploadId("up-queued"), Kind.KIND_PHOTO, setOf(Sample.friends), UploadStatus.Queued),
        UploadView(UploadId("up-sending"), Kind.KIND_CLIP, setOf(Sample.friends, Sample.weekend), UploadStatus.Uploading(3_200_000, 8_000_000)),
        UploadView(UploadId("up-failed"), Kind.KIND_PHOTO, setOf(Sample.weekend), UploadStatus.Failed(ClientError.Offline)),
    )
    val feeds = rooms.associate { room ->
        val notes = if (room.id == Sample.friends) sampleStickerFeed(now) else emptyList()
        room.id to notes
    }
    return AppModel.initial(config).copy(
        session = SessionState.Online,
        me = Me(
            account = Sample.me,
            device = Sample.desktop,
            devices = devices,
            content = content,
            contentSeq = SAMPLE_CONTENT_SEQ,
            incognito = incognitoInEffect(content, now),
            presence = listOf(Sample.desktop, Sample.phone).associateWith { DevicePresenceView(online = true) },
        ),
        rooms = rooms,
        people = people,
        cards = cards,
        feed = feeds,
        feedSyncedAt = feeds.keys.associateWith { now },
        media = MediaState(uploads = uploads, items = mediaItems(cards, now)),
    )
}

fun regularModel(now: Instant, config: Config = sampleConfig()): AppModel {
    val sample = sampleModel(now, config)
    val rooms = sample.rooms.filterNot { it.joining || it.updateNeeded }.map { room ->
        room.copy(
            members = room.members.filterNot { it.gone },
            invites = room.invites.filter { it.expiresAt > now },
        )
    }
    val members = rooms.flatMap { room -> room.members.map { it.account } }.toSet()
    return sample.copy(rooms = rooms, people = sample.people.filterKeys { it in members }, media = sample.media.copy(uploads = emptyList()))
}

enum class DemoScenario(val model: (Instant) -> AppModel) {
    REGULAR({ regularModel(it) }),
    EDGE({ sampleModel(it) }),
}
