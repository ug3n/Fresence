package app.fresence.model

import fresence.content.v1.Pack
import fresence.content.v1.Sticker
import fresence.local.v1.Config
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import okio.ByteString
import kotlin.time.Duration

interface ModelSource {
    val model: StateFlow<AppModel>
}

interface AccountEditing : ModelSource {
    suspend fun createAccount(name: String)
    suspend fun deleteAccount()

    // Waits for the server for as long as it takes; AppModel.accountLeaving tells how far it is. The deletion itself is
    // never stored: an app closed before SENT forgets it. One closed after SENT and before the account is closed starts
    // with the account, without the rooms whose leave may have reached the server; a leave that never did is forgotten.
    // Throws NotAllowed(deletion_cancelled) once cancelled. `code` is the code of the account this device joins next: the
    // account stays when the code is dead before SENT, with NotAllowed(deletion_expired) in its last minute and
    // InvalidCode(provision_expired | provision_withdrawn | provision_used) after, and with Failed(account_exists) for a
    // code of this very account. With a code the deletion also waits for server time newer than the call. A call without a
    // code joins a deletion that waits, one with a code is refused with NotAllowed(deletion_waiting).
    suspend fun deleteAccountOnceOnline(code: String? = null)

    // True when it ended the deletion. False with none waiting and from AccountLeaving.SENT on, which `model` may show later.
    fun cancelAccountDeletion(): Boolean

    // The only way to set the own name. A device with no account card yet keeps it, on disk, for the card to be made.
    suspend fun rename(name: String)

    // Dresses the own card in a ready set, by its place in the list. Before the card exists the pick is kept as the name is.
    suspend fun pickStarterSet(index: Int)

    // Moves a device with an untouched account, or none, to the server at address; AppModel.serverMoved then asks the
    // host to start over. Cancelling stops it only until AppModel.serverLeaving. Changes nothing when it throws: Offline
    // when no server answers there, Failed(server_address | server_insecure) for the address,
    // NotAllowed(account_in_use) for a used account.
    suspend fun useServer(address: String)

    // Kept on this device by notice id; an id that is not the current notice changes nothing.
    suspend fun markNoticeRead(id: NoticeId)

    // Status, incognito, cards, packs, names, settings, hide rules and feedback ids. editConfig returns once the config
    // is on disk.
    suspend fun editAccount(basedOn: AccountContent?, edit: (AccountContent) -> AccountContent)
    suspend fun editConfig(edit: (Config) -> Config)
}

interface PendingWrites : ModelSource {
    // A failed row is sent again. Cancelling an account edit shows the stored version again; a post or a join cancelled
    // never reaches the server. Delete, lifetime and sticker rows cannot be cancelled and throw NotAllowed.
    suspend fun retryPending(write: PendingWrite)
    suspend fun cancelPending(write: PendingWrite)
}

enum class LinkCodeSide { NewDevice, Account }

sealed interface AccountCodeStep {
    data class Code(val code: String) : AccountCodeStep

    // Nothing is added until confirm; cancelling the collection refuses the request.
    class Request(val check: String, val confirm: () -> Unit) : AccountCodeStep
}

interface DeviceLinking : ModelSource {
    // Collecting is the pairing of this device: it emits the code to show and then waits for the other device. A cancelled
    // collection withdraws the code unless the other device had already confirmed it.
    fun newDeviceCode(): Flow<String>
    suspend fun addDevice(code: String)

    // Completes once a confirmed device is added with its leaves.
    fun accountCode(): Flow<AccountCodeStep>

    // Emits the check both screens compare and completes when joined. A cancelled collection withdraws the request unless
    // the account had already confirmed it.
    fun joinByCode(code: String): Flow<String>

    // Never asks the server. Throws InvalidCode for a malformed code and for an account's code of another server.
    fun linkCodeSide(code: String): LinkCodeSide
    suspend fun revokeDevice(device: DeviceId)

    // For another own device that stopped getting account changes: gives it the account group anew. Throws Failed for this
    // device and for one the account does not have.
    suspend fun reconnectDevice(device: DeviceId)
}

// Provider keys: the state never carries key text. Adding asks the provider once and throws when it rejects the key.
interface IntegrationKeyring : ModelSource {
    val integrations: StateFlow<IntegrationsState>
    suspend fun addIntegrationKey(provider: String, key: String)
    suspend fun removeIntegrationKey(provider: String)
}

interface RoomAdmin : ModelSource {
    suspend fun createRoom(name: String): RoomId
    suspend fun invite(room: RoomId, maxUses: Int, ttl: Duration): String
    suspend fun revokeInvite(room: RoomId, invite: InviteSeq)
    fun previewInvite(link: String): InvitePreviewView
    suspend fun join(link: String): JoinResult
    suspend fun cancelJoin(link: String)
    suspend fun leave(room: RoomId)
    suspend fun kick(room: RoomId, account: AccountId)
    suspend fun setRoomName(room: RoomId, name: String)
    suspend fun setAdmin(room: RoomId, account: AccountId, admin: Boolean)
    suspend fun dismissRemoval(room: RoomId)
    suspend fun dismissRefusal(room: RoomId)
}

interface StickerBoard : ModelSource {
    // Takes the paper and items from the editor and returns the sticker with the id and time this device stamped.
    suspend fun stick(room: RoomId, owner: AccountId, sticker: Sticker): Sticker

    // Queues the photo with the question in the sticker; the room sees the exchange once the photo is uploaded.
    suspend fun askExchange(room: RoomId, owner: AccountId, question: Sticker, file: LocalFile): Sticker

    // The exchange lies on top of an open pile: it starts the time after which this device ends it. Nothing is sent.
    fun exchangeInFront(room: RoomId, owner: AccountId, id: StickerId, viewfinder: Boolean)

    // Queues the photo as the answer to the exchange on the own card; both photos open once it is uploaded.
    suspend fun answerExchange(room: RoomId, owner: AccountId, id: StickerId, file: LocalFile): UploadId

    suspend fun peel(room: RoomId, id: StickerId)
    suspend fun tear(room: RoomId, owner: AccountId, id: StickerId)
}

interface AvatarEditing : ModelSource {
    suspend fun setAvatar(room: RoomId?, image: ByteString)
    suspend fun avatarPreview(path: String): ByteArray
    suspend fun avatar(path: String, crop: CropRect): ByteArray
}

interface MediaPosting : ModelSource {
    suspend fun post(file: LocalFile, kind: MediaKind, rooms: Set<RoomId>, ttl: Duration, notify: Boolean): UploadId

    // A post that is kept but neither sent nor listed in `uploads` until releaseUpload. A core start releases it.
    suspend fun postHeld(file: LocalFile, kind: MediaKind, rooms: Set<RoomId>, ttl: Duration, notify: Boolean): UploadId
    suspend fun releaseUpload(id: UploadId)

    // Releases a held clip cut to the given part. The part is stored with the upload, so the whole clip never goes out, also after a restart.
    suspend fun sendTrimmed(id: UploadId, start: Duration, end: Duration, muted: Boolean)
    suspend fun retryUpload(id: UploadId)
    suspend fun cancelUpload(id: UploadId)

    suspend fun takeBackUpload(id: UploadId)
    suspend fun setMediaRooms(media: MediaId, rooms: Set<RoomId>)
    suspend fun deleteMedia(media: MediaId)
    suspend fun notifyUpload(id: UploadId)
    suspend fun openMedia(item: MediaRef): MediaBytes
    fun mediaOnScreen(ids: Set<MediaId>)
}

interface CardTiles : ModelSource {
    // Friends' live tiles on these cards refresh while the app is in the foreground.
    fun cardsOnScreen(cards: Set<CardKey>)

    // Flight form lookups in the bundled tables: the ICAO callsign of an IATA flight number, null for an unknown airline.
    fun flightCallsign(number: String): String?
    fun knownAirport(code: String): Boolean

    suspend fun openPack(code: String): Pack
}

interface FeedbackReader : ModelSource {
    suspend fun feedback(): List<FeedbackReport>
}

interface AppUpdates : ModelSource {
    // Null on Play builds and in the demo.
    val updater: Updater?
}
