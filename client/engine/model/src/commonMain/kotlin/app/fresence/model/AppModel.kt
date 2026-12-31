package app.fresence.model

import app.fresence.model.scene.LookLapse
import fresence.content.v1.Card
import fresence.content.v1.Content
import fresence.content.v1.DeviceKind
import fresence.content.v1.Element
import fresence.content.v1.Incognito
import fresence.content.v1.Value
import fresence.local.v1.Config
import fresence.media.v1.Kind
import kotlinx.coroutines.flow.StateFlow
import okio.ByteString
import okio.Source
import kotlin.time.Duration
import kotlin.time.Instant

typealias MediaKind = Kind

// The element id of a value a local program pushed is this and its name.
const val PUSHED_PREFIX = "set_"

// Of a deletion that waits for the server. It can be cancelled up to SENT, and SENT falls back to WAITING while no room was
// left and the close is known not to be stored.
enum class AccountLeaving { CHECKING, WAITING, SENT }

data class AppModel(
    val session: SessionState,
    val me: Me?,
    val rooms: List<RoomView>,
    val roomsLoaded: Boolean,
    val removedFrom: Map<RoomId, RoomName>,
    val people: Map<AccountId, PersonView>,
    val cards: Map<RoomId, Map<AccountId, MemberCard>>,
    val media: MediaState,
    val config: Config,
    val catalog: CatalogState,
    val unpublished: Set<RoomId>,
    val feed: Map<RoomId, List<FeedEntry>>,
    val feedSyncedAt: Map<RoomId, Instant>,
    val roomlessReadings: Map<DeviceId, Map<ElementId, Element>>,
    val connection: Connection,
    val syncedAt: Instant?,
    val pending: List<PendingWrite>,
    val server: String,
    val serverLeaving: Boolean,
    val serverMoved: Boolean,
    // The account is gone and its files are still on the device: the host builds the next Core, which erases them.
    val erasing: Boolean,
    // Values local programs pushed on this device, by name.
    val pushed: Map<String, Value>,
    val serverNotice: ServerNoticeView? = null,
    val roomlessBehind: Set<LookLapse> = emptySet(),
    val accountLeaving: AccountLeaving? = null,
    // What the account's other devices sent this one for its tiles; no room gets it.
    val readingsElsewhere: Map<DeviceId, Map<ElementId, Element>> = emptyMap(),
) {
    companion object {
        fun initial(config: Config) = AppModel(
            session = SessionState.NoAccount,
            me = null,
            rooms = emptyList(),
            roomsLoaded = true,
            removedFrom = emptyMap(),
            people = emptyMap(),
            cards = emptyMap(),
            media = MediaState(),
            config = config,
            catalog = CatalogState(),
            unpublished = emptySet(),
            feed = emptyMap(),
            feedSyncedAt = emptyMap(),
            roomlessReadings = emptyMap(),
            connection = Connection.Connected,
            syncedAt = null,
            pending = emptyList(),
            server = "",
            serverLeaving = false,
            serverMoved = false,
            erasing = false,
            pushed = emptyMap(),
        )
    }
}

// Plain text of the server's operator, not content of any account.
data class ServerNoticeView(val id: NoticeId, val text: String, val sentAt: Instant, val endsAt: Instant, val read: Boolean)

// One live op of a room's feed, ordered by seq with the account's own queued ops last. seq and receivedAt are the
// server's for the change that last replaced the slot; firstSeq and firstReceivedAt are those of the op that
// created it. A pending entry is an own op the server has not delivered back yet: its numbers are zero and its
// times are the moment it was made. A forwarded entry came from another member and not from its author.
data class FeedEntry(
    val author: AccountId,
    val slot: ByteString,
    val seq: Long,
    val firstSeq: Long,
    val receivedAt: Instant,
    val firstReceivedAt: Instant,
    val content: Content,
    val pending: Boolean,
    val forwarded: Boolean = false,
)

sealed interface SessionState {
    data object NoAccount : SessionState
    data object Starting : SessionState
    data object Online : SessionState
    data class Offline(val since: Instant) : SessionState
    data class UpgradeRequired(val minVersion: String) : SessionState
    data class Gone(val why: GoneReason) : SessionState

    data object Refused : SessionState
}

// devices: active devices from the chain, names and kinds from the account content.
data class Me(
    val account: AccountId,
    val device: DeviceId,
    val devices: List<DeviceView>,
    val content: AccountContent,
    val contentSeq: Long,
    val incognito: Incognito?,
    val syncBroken: SyncBroken? = null,
    // As this device's own stream was last told; online is claimed only while that stream is up.
    val presence: Map<DeviceId, DevicePresenceView> = emptyMap(),
) {
    val avatar: Avatar? get() = avatarOf(content.avatarIn())
}

data class DevicePresenceView(val online: Boolean, val lastSeen: Instant? = null)

// The account group is refused on this device. pairNewAccount: no own device can repair it, so a new account is offered.
data class SyncBroken(val reason: String, val pairNewAccount: Boolean)

data class DeviceView(val id: DeviceId, val name: DeviceName, val kind: DeviceKind)

// joining: a member by the log that still waits for the keys of the room. refused: the joiner's Welcome was refused, a new link is needed.
// diverged: the stored refusal name of a room whose members did not process the same history; it keeps working.
// inviter: who made the invite this device joined by; null in a room it did not join by one.
// mayInvite: the policy of the room lets this account add people.
data class RoomView(
    val id: RoomId,
    val name: RoomName,
    val members: List<MemberView>,
    val invites: List<InviteView>,
    val updateNeeded: Boolean,
    val joining: Boolean,
    val broken: String? = null,
    val refused: Boolean = false,
    val diverged: String? = null,
    val inviter: InviterView? = null,
    val refusalSeen: Boolean = false,
    val mayInvite: Boolean = true,
)

// name: the one from the invite link, unverified.
data class InviterView(val account: AccountId, val name: AccountName)

// gone: the chain of the account is closed or erased. admin: the role in the group's policy extension. forked: the server
// once answered a divergent chain for the account.
data class MemberView(val account: AccountId, val gone: Boolean, val sinceEpoch: Long = 0, val admin: Boolean = false, val forked: Boolean = false)

data class InviteView(val seq: InviteSeq, val expiresAt: Instant, val maxUses: Int, val uses: Int, val revoked: Boolean, val createdBy: AccountId)

// online and lastSeen are null while the stream has said nothing about the account; devices come from its chain.
data class PersonView(val account: AccountId, val online: Boolean?, val lastSeen: Instant?, val version: Long, val devices: List<DeviceView>)

// Raw: validity against observed_at + valid_for is decided by the viewer resolver on the UI clock. No entry in
// AppModel.cards means the member has published no card yet; sealed means a card exists but this device holds no key
// that opens it, card is then empty and seq is the seq of the sealed card.
data class MemberCard(
    val card: Card,
    val seq: Long,
    val elements: Map<DeviceId, Map<ElementId, Element>>,
    val sealed: Boolean = false,
    val refreshed: Map<ElementId, RefreshedFrom> = emptyMap(),
    val flights: Map<ElementId, FlightView> = emptyMap(),
    val behind: Set<LookLapse> = emptySet(),
)

data class CardKey(val room: RoomId, val account: AccountId)

enum class FlightPhase { Scheduled, InAir, Landing, Landed, LostSignal, Hidden }

// Keyed in MemberCard.flights by the flight tile's element id, recomputed every minute. eta counts from lastSeen;
// progress is the share of the great-circle distance flown, 0 before departure and 1 after landing.
data class FlightView(val phase: FlightPhase, val eta: Duration?, val lastSeen: Instant?, val progress: Float)

// A tile value in MemberCard.elements that a room member fetched for the owner, and when. An element id missing here
// holds the owner's own value.
data class RefreshedFrom(val account: AccountId, val at: Instant)

// files: the plaintext of a live post on this device by post id, an absolute path; unavailable: live posts the server no longer has.
// postIds: the post id of each upload sent since the process started, set before items list the post and kept after the
// upload row is gone.
data class MediaState(
    val uploads: List<UploadView> = emptyList(),
    val items: Map<RoomId, List<MediaItem>> = emptyMap(),
    val files: Map<MediaId, String> = emptyMap(),
    val unavailable: Set<MediaId> = emptySet(),
    val itemsRead: Boolean = false,
    val postIds: Map<UploadId, MediaId> = emptyMap(),
)

data class UploadView(val id: UploadId, val kind: MediaKind, val rooms: Set<RoomId>, val status: UploadStatus, val exchange: Boolean = false)

sealed interface UploadStatus {
    data object Queued : UploadStatus
    data class Uploading(val sent: Long, val total: Long) : UploadStatus
    data class Failed(val error: ClientError) : UploadStatus
}

data class MediaRef(val id: MediaId, val kind: MediaKind, val key: ByteString)

data class MediaItem(val ref: MediaRef, val owner: AccountId, val postedAt: Instant?, val expiresAt: Instant, val notifyAt: Instant?)

data class CatalogState(val updateOffer: String? = null)

data class InvitePreviewView(val server: String, val roomName: RoomName, val inviterName: AccountName)

sealed interface JoinResult {
    data class Joined(val room: RoomId) : JoinResult

    data object Remembered : JoinResult
}

// What keeps the device from the server: the network is down, the server does not answer, or the stream is being opened.
sealed interface Connection {
    data object Connected : Connection
    data object Connecting : Connection
    data object NoNetwork : Connection
    data class ServerDown(val since: Instant) : Connection
}

enum class PendingKind { Account, Avatar, Photo, Clip, Delete, Audience, Notify, Sticker, StickerRemoval, Join }

// Upload and Sticker rows address a post and a sticker; a removal by peeling carries no sticker id. A Join row holds the
// link and the room name from it, unverified; the Join row of a refused join stays Failed with the server's answer
// until cancelled.
sealed interface PendingTarget {
    data object Account : PendingTarget
    data class Avatar(val blob: ByteString) : PendingTarget
    data class Upload(val id: UploadId, val rooms: Set<RoomId>) : PendingTarget
    data class Media(val id: MediaId) : PendingTarget
    data class Sticker(val room: RoomId, val id: StickerId?) : PendingTarget
    data class Join(val link: String, val room: RoomId, val roomName: RoomName, val askedAt: Instant) : PendingTarget
}

sealed interface PendingState {
    data object Waiting : PendingState
    data class Sending(val progress: Float) : PendingState
    data class Held(val error: ClientError.Limit) : PendingState
    data class Failed(val error: ClientError) : PendingState
}

// One write the server does not have yet. Account edits of every kind, system ones included, are the one Account row.
data class PendingWrite(val kind: PendingKind, val target: PendingTarget, val state: PendingState)

data class CropRect(val left: Int, val top: Int, val size: Int, val referenceSide: Int? = null, val quarterTurns: Int = 0) {
    init {
        require(left >= 0 && top >= 0 && size > 0)
        require(referenceSide == null || referenceSide > 0)
        require(quarterTurns in 0..3)
    }

    fun inSource(width: Int, height: Int): CropRect {
        val side = referenceSide ?: return this
        val scale = maxOf(width, height).toDouble() / side
        val x = (left * scale).toInt().coerceIn(0, width - 1)
        val y = (top * scale).toInt().coerceIn(0, height - 1)
        return CropRect(x, y, (size * scale).toInt().coerceIn(1, minOf(width - x, height - y)), quarterTurns = quarterTurns)
    }
}

data class LocalFile(val path: String)

class MediaBytes(val source: Source)

enum class FeedbackStatus { Received, Planned, InProgress, Done, WontDo }

data class FeedbackReport(
    val code: String,
    val createdAt: Instant,
    val updatedAt: Instant,
    val kind: String,
    val title: String,
    val note: String?,
    val status: FeedbackStatus,
    val fixVersion: String?,
)

data class UpdateDownload(val received: Long, val total: Long?)

interface Updater {
    val download: StateFlow<UpdateDownload?>

    val running: Boolean get() = false

    // Downloads and installs the newest release and returns its version.
    suspend fun update(): String
}
