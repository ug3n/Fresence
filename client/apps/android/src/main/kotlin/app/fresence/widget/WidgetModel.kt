package app.fresence.widget

import app.fresence.model.AccountId
import app.fresence.model.AppModel
import app.fresence.model.Avatar
import app.fresence.model.BatteryRow
import app.fresence.model.DeviceId
import app.fresence.model.MediaId
import app.fresence.model.MediaItem
import app.fresence.model.PersonCardView
import app.fresence.model.RoomId
import app.fresence.model.WidgetState
import app.fresence.model.WidgetView
import app.fresence.model.avatarIn
import app.fresence.model.cardFor
import app.fresence.model.resolveCard
import fresence.content.v1.DeviceKind
import fresence.content.v1.Element
import fresence.media.v1.Kind
import okio.ByteString
import kotlin.math.roundToInt
import kotlin.time.Instant
import fresence.content.v1.MediaKind as PlayerKind

internal sealed interface WidgetPresence {
    data object Online : WidgetPresence
    data class Hidden(val note: String, val until: Instant?) : WidgetPresence
    data class Offline(val seenAt: Instant?) : WidgetPresence
    data object Unknown : WidgetPresence
}

internal sealed interface WidgetActivity {
    data object None : WidgetActivity
    data class Playing(val game: String) : WidgetActivity
    data class Listening(val title: String, val artist: String?) : WidgetActivity
    data class Watching(val title: String) : WidgetActivity
}

internal data class WidgetPost(val item: MediaItem, val thumbhash: ByteString?, val file: String?)

internal data class WidgetCharge(val percent: Int, val charging: Boolean, val kind: DeviceKind)

internal fun List<BatteryRow>.phoneFirstCharge(): WidgetCharge? = filterNot { it.offline }
    .sortedBy { it.device.kind != DeviceKind.DEVICE_KIND_PHONE }
    .firstNotNullOfOrNull { row ->
        row.element?.element?.battery?.let { WidgetCharge((it.level.coerceIn(0f, 1f) * 100).roundToInt(), it.charging, row.device.kind) }
    }

// name is null for a member whose card this device cannot open or who has none.
internal data class WidgetMember(
    val account: AccountId,
    val name: String?,
    val sealed: Boolean,
    val isMe: Boolean,
    val presence: WidgetPresence,
    val dnd: Boolean,
    val activity: WidgetActivity,
    val art: String?,
    val gameStart: Instant?,
    val post: WidgetPost?,
    val avatar: Avatar? = null,
    val charge: WidgetCharge? = null,
) {
    val moon: Boolean get() = dnd && presence == WidgetPresence.Online
    val live: Boolean get() = activity != WidgetActivity.None || post != null
}

internal data class WidgetRoom(val id: RoomId, val name: String, val members: List<WidgetMember>) {
    val others: List<WidgetMember> = members.filterNot { it.isMe }
    val onlineCount: Int = members.count { it.presence == WidgetPresence.Online }
}

internal fun RoomId.key(): String = bytes.hex()

internal fun MediaId.key(): String = bytes.hex()

internal fun AccountId.key(): String = bytes.hex()

internal fun AppModel.widgetRooms(now: Instant): List<WidgetRoom> {
    if (me == null) return emptyList()
    return rooms.map { room ->
        val members = room.members.filterNot { it.gone }.map { widgetMember(room.id, it.account, now) }.sortedWith(MemberOrder)
        WidgetRoom(room.id, room.name.value, members)
    }
}

private val MemberOrder = compareBy<WidgetMember>({ !it.isMe }, { it.group })

private val WidgetMember.group: Int
    get() = when (presence) {
        WidgetPresence.Online, WidgetPresence.Unknown -> 0
        is WidgetPresence.Hidden -> 1
        is WidgetPresence.Offline -> 2
    }

private fun AppModel.widgetMember(room: RoomId, account: AccountId, now: Instant): WidgetMember {
    val own = me?.takeIf { it.account == account }
    val entry = cards[room]?.get(account)
    val readable = entry?.takeUnless { it.sealed }
    val card = if (own != null) cardFor(own.content, room) else readable?.card
    val active: Set<DeviceId> = (own?.devices ?: people[account]?.devices).orEmpty().map { it.id }.toSet()
    val view = card?.let { resolveCard(it, active, entry?.elements.orEmpty(), now, avatar = avatarIn(room, account), behind = entry?.behind.orEmpty()) }
    val person = people[account]
    val incognito = view?.sealed
    val presence = when {
        own != null -> WidgetPresence.Online
        incognito != null -> WidgetPresence.Hidden(incognito.note, incognito.until)
        person?.online == true -> WidgetPresence.Online
        person?.online == false -> WidgetPresence.Offline(person.lastSeen)
        else -> WidgetPresence.Unknown
    }
    val live = if (presence == WidgetPresence.Online) view.tiles().liveElements() else emptyList()
    val game = live.firstNotNullOfOrNull { it.game }
    val track = live.firstNotNullOfOrNull { element -> element.media?.takeIf { it.playing } }
    val activity = when {
        game != null -> WidgetActivity.Playing(game.name)
        track != null && track.kind == PlayerKind.MEDIA_KIND_VIDEO -> WidgetActivity.Watching(track.title)
        track != null -> WidgetActivity.Listening(track.title, track.artist.ifEmpty { null })
        else -> WidgetActivity.None
    }
    val gameArt = game?.art
    val art = listOfNotNull(gameArt?.hero, gameArt?.header_, gameArt?.cover, track?.art_url).firstOrNull { it.isNotEmpty() }
    return WidgetMember(
        avatar = view?.avatar,
        account = account,
        name = view?.name?.value?.ifBlank { null },
        sealed = own == null && readable == null,
        isMe = own != null,
        presence = presence,
        dnd = view?.dnd == true && presence == WidgetPresence.Online,
        activity = activity,
        art = art,
        gameStart = game?.started_at?.let { Instant.fromEpochSeconds(it.getEpochSecond(), it.getNano()) },
        post = postOf(room, account, entry?.elements.orEmpty().values.flatMap { it.values }, now).takeIf { presence !is WidgetPresence.Hidden },
        charge = view.takeIf { presence == WidgetPresence.Online }.tiles().flatMap(WidgetView::batteries).phoneFirstCharge(),
    )
}

private fun PersonCardView?.tiles(): List<WidgetView> = this?.let { it.row + it.detail }.orEmpty()

private fun List<WidgetView>.liveElements(): List<Element> = mapNotNull { it.state as? WidgetState.Shown }
    .filterNot { it.offline }
    .flatMap { shown -> shown.elements.values.filterNot { it.stale }.map { it.element } }

private fun AppModel.postOf(room: RoomId, account: AccountId, elements: List<Element>, now: Instant): WidgetPost? {
    val live = media.items[room].orEmpty().filter { it.owner == account && it.expiresAt > now }
    val item = live.filter { it.ref.kind == Kind.KIND_PHOTO }.maxByOrNull { it.freshness() }
        ?: live.filter { it.ref.kind == Kind.KIND_CLIP }.maxByOrNull { it.freshness() }
        ?: return null
    return WidgetPost(item, elements.thumbhashOf(item.ref.id), media.files[item.ref.id])
}

internal fun AppModel.thumbhashOf(room: RoomId, account: AccountId, media: MediaId): ByteString? =
    cards[room]?.get(account)?.elements.orEmpty().values.flatMap { it.values }.thumbhashOf(media)

private fun List<Element>.thumbhashOf(media: MediaId): ByteString? = firstNotNullOfOrNull { element ->
    element.photo?.takeIf { it.media_id == media.bytes }?.thumbhash
        ?: element.clip?.takeIf { it.media_id == media.bytes }?.thumbhash
}?.takeIf { it.size > 0 }

internal fun MediaItem.freshness(): Instant = postedAt ?: expiresAt

internal fun AppModel.isOffline(): Boolean = session is app.fresence.model.SessionState.Offline

internal fun AppModel.roomView(roomId: String?, now: Instant): WidgetRoom? {
    val all = widgetRooms(now)
    return if (roomId == null || widgetDemo(roomId) != null) all.firstOrNull() else all.find { it.id.key() == roomId }
}
