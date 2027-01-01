package app.fresence.demo

import app.fresence.demo.tiles.EngineTiles
import app.fresence.model.AccountCodeStep
import app.fresence.model.AccountContent
import app.fresence.model.AccountId
import app.fresence.model.AccountName
import app.fresence.model.Agent
import app.fresence.model.AppModel
import app.fresence.model.CardKey
import app.fresence.model.ClientError
import app.fresence.model.CropRect
import app.fresence.model.DeviceId
import app.fresence.model.DeviceName
import app.fresence.model.DevicePresenceView
import app.fresence.model.DeviceView
import app.fresence.model.EXCHANGE_MAX_LIFE
import app.fresence.model.ElementId
import app.fresence.model.FeedEntry
import app.fresence.model.FeedbackReport
import app.fresence.model.FeedbackStatus
import app.fresence.model.GoneReason
import app.fresence.model.IntegrationsState
import app.fresence.model.InvitePreviewView
import app.fresence.model.InviteSeq
import app.fresence.model.InviteView
import app.fresence.model.InviterView
import app.fresence.model.JoinResult
import app.fresence.model.LinkCodeSide
import app.fresence.model.LocalFile
import app.fresence.model.MAX_INVITE_USES
import app.fresence.model.Me
import app.fresence.model.MediaBytes
import app.fresence.model.MediaId
import app.fresence.model.MediaKind
import app.fresence.model.MediaRef
import app.fresence.model.MemberCard
import app.fresence.model.MemberView
import app.fresence.model.NoticeId
import app.fresence.model.OwnKeyView
import app.fresence.model.PendingKind
import app.fresence.model.PendingState
import app.fresence.model.PendingTarget
import app.fresence.model.PendingWrite
import app.fresence.model.PersonView
import app.fresence.model.REASON_PROVISION_WRONG_SIDE
import app.fresence.model.REASON_ROOM_NOT_FOUND
import app.fresence.model.RoomId
import app.fresence.model.RoomName
import app.fresence.model.RoomView
import app.fresence.model.STICKER_ID_BYTES
import app.fresence.model.SessionState
import app.fresence.model.StickerId
import app.fresence.model.Updater
import app.fresence.model.UploadId
import app.fresence.model.UploadStatus
import app.fresence.model.avatarIn
import app.fresence.model.avatarOf
import app.fresence.model.full
import app.fresence.model.idOr
import app.fresence.model.incognitoInEffect
import app.fresence.model.isValid
import app.fresence.model.named
import app.fresence.model.parseInviteLink
import app.fresence.model.scene.CustomCards
import app.fresence.model.scene.CustomTiles
import app.fresence.model.scene.TILE_PREFIX
import app.fresence.model.scene.TileAgentStatus
import app.fresence.model.scene.TileAgentView
import app.fresence.model.stickerStacks
import app.fresence.model.tiles.NoTileJournal
import app.fresence.model.tiles.TileJournal
import app.fresence.model.toLink
import app.fresence.model.toWire
import app.fresence.model.with
import app.fresence.model.withAvatar
import app.fresence.protocol.CARD_DETAIL_GRID_ROWS
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.SampleImages
import app.fresence.ui.onboarding.sample.Stamp
import app.fresence.ui.onboarding.sample.byId
import app.fresence.ui.onboarding.sample.clipElement
import app.fresence.ui.onboarding.sample.deviceEntry
import app.fresence.ui.onboarding.sample.deviceViews
import app.fresence.ui.onboarding.sample.mediaItems
import app.fresence.ui.onboarding.sample.myElements
import app.fresence.ui.onboarding.sample.newcomer
import app.fresence.ui.onboarding.sample.noteEntry
import app.fresence.ui.onboarding.sample.ownCard
import app.fresence.ui.onboarding.sample.photoElement
import app.fresence.ui.onboarding.sample.place
import app.fresence.ui.onboarding.sample.ref
import app.fresence.ui.onboarding.sample.sampleBytes
import app.fresence.ui.onboarding.sample.sampleImageOf
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.onboarding.sample.sampleStickerId
import app.fresence.ui.onboarding.sample.wire
import app.fresence.ui.onboarding.sample.writeSampleFile
import app.fresence.ui.resources.Res
import app.fresence.uikit.attempt
import fresence.content.v1.Card
import fresence.content.v1.Content
import fresence.content.v1.DeviceKind
import fresence.content.v1.Element
import fresence.content.v1.Exchange
import fresence.content.v1.Hidden
import fresence.content.v1.Layout
import fresence.content.v1.Pack
import fresence.content.v1.Photo
import fresence.content.v1.SceneTile
import fresence.content.v1.Sticker
import fresence.content.v1.TileProgram
import fresence.content.v1.WeatherPlace
import fresence.content.v1.Widget
import fresence.local.v1.CatVisit
import fresence.local.v1.Config
import fresence.local.v1.RoomCat
import fresence.media.v1.Kind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okio.Buffer
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import org.jetbrains.compose.resources.decodeToImageBitmap
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private const val FIRST_FRESH_SEED = 1000
private val KEYS_DELAY = 3.seconds
private val KNOWN_AIRPORTS = setOf("SVO", "DME", "VKO", "LED", "GOJ", "OPO", "LIS", "JFK", "LHR", "CDG", "FRA", "AMS", "IST", "QVO", "QED", "QOJ", "QIN")

private val samplePlaces = listOf(
    WeatherPlace(name = "Londinium", area = "Britannia", lat_e4 = 515_072, lon_e4 = -1_276),
    WeatherPlace(name = "Lundy", area = "England, United Kingdom", lat_e4 = 511_781, lon_e4 = -46_700),
)

private class Posted(val bytes: ByteArray?, val path: String)

private class PostedMedia(private val readFile: suspend (String) -> ByteArray?) {
    private val posted = mutableMapOf<MediaId, Posted>()

    suspend fun keep(media: MediaId, picked: LocalFile, kind: MediaKind) {
        posted[media] = own(picked, kind)
    }

    fun bytes(media: MediaId): ByteArray? = posted[media]?.bytes

    fun path(media: MediaId): String? = posted[media]?.path

    suspend fun withPicture(element: Element, file: LocalFile): Element {
        val sample = element.photo ?: return element
        val bytes = readFile(file.path) ?: return element
        val picture = attempt { bytes.decodeToImageBitmap() }.getOrElse { throw ClientError.Failed("image_unreadable") }
        return element.copy(photo = sample.copy(width = picture.width, height = picture.height))
    }

    private suspend fun own(picked: LocalFile, kind: MediaKind): Posted {
        val bytes = readFile(picked.path) ?: return Posted(null, picked.path)
        // A browser object URL lives as long as the page and carries the clip's trim as its fragment.
        if (picked.path.startsWith("blob:")) return Posted(bytes, picked.path)
        val name = "posted-" + bytes.toByteString().sha256().hex() + if (kind == Kind.KIND_CLIP) ".mp4" else ""
        return Posted(bytes, writeSampleFile(name, bytes) ?: picked.path)
    }
}

private class Arrival(val since: Instant, val inviter: AccountId, val inviterName: String)

private fun Config.afterCat(now: Instant): Config = copy(room_cat = room_cat ?: RoomCat(visits = listOf(CatVisit(at = now.toWire()))))

class SampleAgent(
    private val clock: DemoClock,
    initial: AppModel = sampleModel(clock.now()),
    private val readFile: suspend (String) -> ByteArray? = { null },
    agentScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    servesAgent: Boolean = true,
    agentConnected: Boolean = false,
    tileEngine: CustomTiles? = null,
    private val starterLayouts: suspend (DeviceId) -> List<Layout> = { emptyList() },
) : Agent {
    private val state = MutableStateFlow(initial.copy(config = initial.config.afterCat(clock.now())).withSceneTiles(clock.now()))
    private val keys = MutableStateFlow(sampleIntegrations(initial, clock.now()))
    private val arrivals = mutableMapOf<RoomId, Arrival>()
    private val roomsJoinedByInvite = mutableSetOf<RoomId>()
    private val fileScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val requestedFiles = mutableSetOf<MediaId>()
    private val postedMedia = PostedMedia(readFile)
    private var counter = 0

    var offline = false
        set(value) {
            field = value
            if (!value) change { m -> m.copy(feed = m.feed.mapValues { (_, entries) -> entries.map { it.copy(pending = false) } }) }
        }

    private data class HeldUpload(val me: Me, val kind: MediaKind, val element: Element, val rooms: Set<RoomId>)

    private val heldUploads = mutableMapOf<UploadId, HeldUpload>()

    // Posted with postHeld and not released: not listed and in no room.
    private val parked = mutableMapOf<UploadId, HeldUpload>()

    var uploadsHeld = false
        set(value) {
            field = value
            if (!value) heldUploads.toMap().forEach { (id, held) -> finishUpload(id, held) }
        }

    var uploadRefusal: ClientError? = null

    override val model: StateFlow<AppModel> = state

    override val integrations: StateFlow<IntegrationsState> = keys

    override val updater: Updater? = null

    fun advance(by: Duration) {
        clock.advance(by)
        val now = clock.now()
        arrivals.filterValues { now - it.since >= KEYS_DELAY }.forEach { (room, arrival) ->
            arrivals.remove(room)
            admit(room, arrival, now)
        }
        change { m ->
            m.copy(
                me = m.me?.let { it.copy(incognito = incognitoInEffect(it.content, now)) },
                media = m.media.copy(items = mediaItems(m.cards, now)),
            )
        }
    }

    fun renewReports() = change { it.withLiveReports(clock.now()) }

    override suspend fun createAccount(name: String) {
        if (state.value.session != SessionState.NoAccount) throw ClientError.Failed("account_exists")
        val trimmed = name.trim()
        if (trimmed.isEmpty()) throw ClientError.Failed("name_empty")
        val account = AccountId(sampleBytes(nextSeed()))
        val device = DeviceId(sampleBytes(nextSeed()))
        val content = AccountContent(
            name_secret = sampleBytes(nextSeed()),
            main_card = Card(name = state.value.config.chosen_name.ifEmpty { trimmed }, layout = starterLayout(device, state.value.config.chosen_set)),
            devices = listOf(deviceEntry(device, THIS_DEVICE, DeviceKind.DEVICE_KIND_PHONE)),
        )
        change {
            it.copy(
                session = SessionState.Online,
                me = Me(account, device, listOf(DeviceView(device, DeviceName(THIS_DEVICE), DeviceKind.DEVICE_KIND_PHONE)), content, 1, null),
                roomlessReadings = mapOf(device to thisDeviceReadings(clock.now())),
            )
        }
    }

    override fun newDeviceCode(): Flow<String> = flow {
        val device = fresence.identity.v1.Device(sign_key = sampleBytes(nextSeed()))
        emit(fresence.identity.v1.DeviceCode(server = Sample.SERVER, device = device).toLink())
    }

    override suspend fun addDevice(code: String) {
        signedIn()
        val parsed = parseDeviceCode(code)
        val device = DeviceId(parsed.device?.sign_key ?: throw ClientError.InvalidCode(REASON_PROVISION_WRONG_SIDE))
        if (parsed.server != Sample.SERVER) throw ClientError.InvalidCode("other_server")
        joinedBy(device)
    }

    override fun accountCode(): Flow<AccountCodeStep> = channelFlow {
        signedIn()
        send(AccountCodeStep.Code(fresence.identity.v1.DeviceCode(server = Sample.SERVER).toLink()))
        val confirmed = CompletableDeferred<Unit>()
        val device = DeviceId(sampleBytes(nextSeed()))
        send(AccountCodeStep.Request(sampleBytes(nextSeed()).base64Url()) { confirmed.complete(Unit) })
        confirmed.await()
        joinedBy(device)
    }

    override fun joinByCode(code: String): Flow<String> = flow {
        if (linkCodeSide(code) != LinkCodeSide.Account) throw ClientError.InvalidCode(REASON_PROVISION_WRONG_SIDE)
        if (state.value.session != SessionState.NoAccount) throw ClientError.Failed("account_exists")
        emit(sampleBytes(nextSeed()).base64Url())
        createAccount(Sample.ME_NAME)
    }

    override fun linkCodeSide(code: String): LinkCodeSide {
        val parsed = parseDeviceCode(code)
        if (parsed.device != null) return LinkCodeSide.NewDevice
        if (parsed.server != Sample.SERVER) throw ClientError.InvalidCode("other_server")
        return LinkCodeSide.Account
    }

    private fun joinedBy(device: DeviceId) {
        val me = signedIn()
        if (me.devices.any { it.id == device }) return
        val view = DeviceView(device, DeviceName(NEW_DEVICE), DeviceKind.DEVICE_KIND_PHONE)
        val joined = me.copy(devices = me.devices + view, presence = me.presence + (device to DevicePresenceView(online = true)))
        applyContent(joined, me.content.copy(devices = me.content.devices + deviceEntry(device, NEW_DEVICE, view.kind)))
    }

    override suspend fun revokeDevice(device: DeviceId) {
        val me = signedIn()
        if (me.devices.none { it.id == device }) throw ClientError.Failed("revoke_target")
        if (me.devices.size == 1) throw ClientError.Failed("last_device")
        if (device == me.device) {
            change { it.copy(session = SessionState.Gone(GoneReason.DeviceRevoked)) }
        } else {
            change { it.copy(me = me.copy(devices = me.devices.filterNot { d -> d.id == device })) }
        }
    }

    override suspend fun reconnectDevice(device: DeviceId) {
        val me = signedIn()
        if (device == me.device || me.devices.none { it.id == device }) throw ClientError.Failed("reconnect_target")
    }

    override suspend fun deleteAccount() {
        signedIn()
        change { AppModel.initial(it.config).copy(session = SessionState.Gone(GoneReason.AccountDeletedHere)) }
    }

    override suspend fun deleteAccountOnceOnline(code: String?) = deleteAccount()

    override fun cancelAccountDeletion() = false

    override suspend fun useServer(address: String): Unit = throw ClientError.Offline

    private suspend fun starterLayout(device: DeviceId, index: Int): Layout = starterLayouts(device).let { it.getOrNull(index) ?: it.firstOrNull() ?: Layout() }

    override suspend fun pickStarterSet(index: Int) {
        editConfig { it.copy(chosen_set = index) }
        val me = state.value.me ?: return
        val picked = starterLayouts(me.device).getOrNull(index) ?: return
        editAccount(null) { it.copy(main_card = it.main_card?.copy(layout = picked)) }
    }

    override suspend fun rename(name: String) {
        if (state.value.me?.content?.main_card == null) {
            editConfig { it.copy(chosen_name = name) }
        } else {
            editAccount(null) { it.named(name) }
        }
    }

    override suspend fun editAccount(basedOn: AccountContent?, edit: (AccountContent) -> AccountContent) {
        val me = signedIn()
        val content = edit(me.content)
        if (content != me.content) applyContent(me, content)
    }

    override suspend fun setAvatar(room: RoomId?, image: ByteString) {
        if (image.size > 0 && avatarOf(image) == null) throw ClientError.Failed("avatar_invalid")
        val me = signedIn()
        if (room != null) room(room)
        val content = me.content.withAvatar(room, image)
        if (content == me.content) return
        change { it.copy(me = me.copy(content = content)) }
        syncAvatars()
    }

    private fun syncAvatars() {
        val now = clock.now()
        change { m ->
            val me = m.me ?: return@change m
            val feed = m.feed.toMutableMap()
            for (room in m.rooms.filterNot { it.joining }) {
                if (room.members.none { it.account == me.account && !it.gone }) continue
                val entries = feed[room.id].orEmpty()
                val own = entries.firstOrNull { it.author == me.account && it.content.avatar != null }
                val image = me.content.avatarIn(room.id)
                if (own?.content?.avatar?.image == image || own == null && image.size == 0) continue
                val remaining = entries.filterNot { it.author == me.account && it.content.avatar != null }
                feed[room.id] = if (image.size == 0) remaining else remaining + avatarEntry(me.account, image, nextFeedSeq(entries), now)
            }
            m.copy(feed = feed)
        }
    }

    override suspend fun retryPending(write: PendingWrite) {
        when (val target = write.target) {
            is PendingTarget.Upload -> retryUpload(target.id)
            is PendingTarget.Sticker -> change { it.copy(pending = it.pending - write) }
            else -> Unit
        }
    }

    override suspend fun cancelPending(write: PendingWrite) {
        when (val target = write.target) {
            is PendingTarget.Upload -> cancelUpload(target.id)
            is PendingTarget.Media -> throw ClientError.NotAllowed("pending_not_cancellable")
            is PendingTarget.Sticker -> {
                val me = signedIn().account
                target.id?.let { id -> editFeed(target.room) { entries -> entries.filterNot { it.author == me && it.slot == id.bytes } } }
                change { it.copy(pending = it.pending - write) }
            }
            else -> Unit
        }
    }

    fun publishShort(rooms: Set<RoomId>) {
        change { it.copy(unpublished = rooms) }
    }

    override suspend fun editConfig(edit: (Config) -> Config) {
        change { it.copy(config = edit(it.config)) }
    }

    override suspend fun createRoom(name: String): RoomId {
        val me = signedIn()
        val trimmed = name.trim()
        if (trimmed.isEmpty()) throw ClientError.Failed("name_empty")
        val id = RoomId(sampleBytes(nextSeed()))
        val room = RoomView(
            id = id,
            name = RoomName(trimmed),
            members = listOf(MemberView(me.account, false, 1, admin = true)),
            invites = emptyList(),
            updateNeeded = false,
            joining = false,
        )
        change { m ->
            m.copy(
                rooms = m.rooms + room,
                cards = m.cards + (id to mapOf(me.account to ownCardFor(m, me, id))),
                roomlessReadings = emptyMap(),
            )
        }
        syncAvatars()
        return id
    }

    override suspend fun invite(room: RoomId, maxUses: Int, ttl: Duration): String {
        val me = signedIn()
        val target = room(room)
        if (maxUses !in 1..MAX_INVITE_USES || ttl <= Duration.ZERO) throw ClientError.Failed("invite_options")
        val seq = (target.invites.maxOfOrNull { it.seq.value } ?: 0) + 1
        changeRoom(room) { it.copy(invites = it.invites + InviteView(InviteSeq(seq), clock.now() + ttl, maxUses, 0, false, me.account)) }
        return demoInviteLink(Sample.SERVER, room.bytes, seq, target.name.value, me.content.main_card?.name.orEmpty())
    }

    override suspend fun revokeInvite(room: RoomId, invite: InviteSeq) {
        signedIn()
        val target = room(room)
        if (target.invites.none { it.seq == invite }) throw ClientError.Failed("invite_missing")
        changeRoom(room) { r -> r.copy(invites = r.invites.map { if (it.seq == invite) it.copy(revoked = true) else it }) }
    }

    override fun previewInvite(link: String): InvitePreviewView {
        val parsed = parseInviteLink(link)
        val room = RoomId(parsed.group_id)
        val seq = parsed.seq()
        val own = state.value.rooms.firstOrNull { it.id == room }?.invites?.firstOrNull { it.seq.value == seq }
        if (own != null && (own.revoked || own.expiresAt <= clock.now() || own.uses >= own.maxUses)) throw ClientError.NotFound("invite_gone")
        return InvitePreviewView(parsed.server, RoomName(parsed.room_name), AccountName(parsed.inviter_name))
    }

    override suspend fun join(link: String): JoinResult {
        val me = signedIn()
        val preview = previewInvite(link)
        val parsed = parseInviteLink(link)
        if (parsed.server != Sample.SERVER) throw ClientError.InvalidCode("other_server")
        val id = RoomId(parsed.group_id)
        if (state.value.rooms.any { it.id == id }) return JoinResult.Joined(id)
        val inviter = AccountId("inviter:${preview.inviterName.value}".encodeUtf8().sha256())
        val now = clock.now()
        arrivals[id] = Arrival(now, inviter, preview.inviterName.value)
        roomsJoinedByInvite += id
        val room = RoomView(
            id = id,
            name = preview.roomName,
            members = listOf(MemberView(me.account, false, 0), MemberView(inviter, false, 1, admin = true)),
            invites = emptyList(),
            updateNeeded = false,
            joining = true,
            inviter = InviterView(inviter, preview.inviterName),
        )
        change { it.copy(rooms = it.rooms + room, people = it.people + (inviter to PersonView(inviter, true, now, 1, emptyList()))) }
        return JoinResult.Joined(id)
    }

    override suspend fun cancelJoin(link: String) = Unit

    override suspend fun leave(room: RoomId) {
        signedIn()
        room(room)
        arrivals.remove(room)
        roomsJoinedByInvite -= room
        change { m ->
            val cards = m.cards - room
            m.copy(
                rooms = m.rooms.filterNot { it.id == room },
                cards = cards,
                feed = m.feed - room,
                media = m.media.copy(
                    items = mediaItems(cards, clock.now()),
                    uploads = m.media.uploads.map { it.copy(rooms = it.rooms - room) }.filter { it.rooms.isNotEmpty() },
                ),
            )
        }
    }

    override suspend fun dismissRemoval(room: RoomId) = change { it.copy(removedFrom = it.removedFrom - room) }

    override suspend fun dismissRefusal(room: RoomId) = change { model ->
        model.copy(rooms = model.rooms.map { if (it.id == room && it.refused) it.copy(refusalSeen = true) else it })
    }

    override suspend fun markNoticeRead(id: NoticeId) = change { model ->
        model.copy(serverNotice = model.serverNotice?.let { if (it.id == id) it.copy(read = true) else it })
    }

    override suspend fun kick(room: RoomId, account: AccountId) {
        val me = signedIn()
        room(room)
        if (account == me.account) throw ClientError.Failed("kick_self")
        changeRoom(room) { it.copy(members = it.members.filterNot { m -> m.account == account }) }
        change { m ->
            val cards = m.cards + (room to m.cards[room].orEmpty() - account)
            m.copy(
                cards = cards,
                feed = m.feed + (room to m.feed[room].orEmpty().filterNot { it.author == account }),
                media = m.media.copy(items = mediaItems(cards, clock.now())),
            )
        }
    }

    override suspend fun setRoomName(room: RoomId, name: String) {
        signedIn()
        room(room)
        if (room in roomsJoinedByInvite) throw ClientError.NotAllowed("not_admin")
        val trimmed = name.trim()
        if (trimmed.isEmpty()) throw ClientError.Failed("name_empty")
        changeRoom(room) { it.copy(name = RoomName(trimmed)) }
    }

    override suspend fun setAdmin(room: RoomId, account: AccountId, admin: Boolean) {
        signedIn()
        room(room)
        if (room in roomsJoinedByInvite) throw ClientError.NotAllowed("not_admin")
        changeRoom(room) { it.copy(members = it.members.map { m -> if (m.account == account) m.copy(admin = admin) else m }) }
    }

    override suspend fun stick(room: RoomId, owner: AccountId, sticker: Sticker): Sticker = place(room, owner, sticker, null)

    override suspend fun askExchange(room: RoomId, owner: AccountId, question: Sticker, file: LocalFile): Sticker = place(room, owner, question, file)

    private suspend fun place(room: RoomId, owner: AccountId, sticker: Sticker, asked: LocalFile?): Sticker {
        val me = signedIn()
        if (owner == me.account) throw ClientError.NotAllowed("sticker_on_self")
        if (room(room).members.none { it.account == owner }) throw ClientError.NotAllowed("sticker_not_member")
        if (state.value.stickerStacks(room)[owner]?.full == true) throw ClientError.Limit("sticker_stack_full", null)
        val now = clock.now()
        val made = sticker.copy(id = sticker.idOr { sampleStickerId(nextSeed()) }, made_at = now.toWire())
        if (!made.isValid()) throw ClientError.Failed("sticker_invalid")
        val photo = asked?.let { samplePhoto(it, now) }
        editFeed(room) { entries ->
            val entry = noteEntry(me.account, owner, made, nextFeedSeq(entries), now)
            entries + (photo?.let { entry.askingWith(it, now) } ?: entry)
        }
        return made
    }

    private suspend fun samplePhoto(file: LocalFile, now: Instant): Photo {
        val seed = nextSeed()
        val image = SampleImages.photos[seed % SampleImages.photos.size]
        val photo = checkNotNull(postedMedia.withPicture(photoElement(Stamp(now), now, seed, image, Duration.ZERO, EXCHANGE_MAX_LIFE), file).photo)
        val id = MediaId(photo.media_id)
        postedMedia.keep(id, file, Kind.KIND_PHOTO)
        // As on a device: the own photo of an exchange is at hand from the start.
        postedMedia.path(id)?.let { path -> change { m -> m.copy(media = m.media.copy(files = m.media.files + (id to path))) } }
        return photo
    }

    override fun exchangeInFront(room: RoomId, owner: AccountId, id: StickerId, viewfinder: Boolean) = Unit

    override suspend fun answerExchange(room: RoomId, owner: AccountId, id: StickerId, file: LocalFile): UploadId {
        signedIn()
        room(room)
        throw ClientError.NotFound("sticker")
    }

    override suspend fun peel(room: RoomId, id: StickerId) {
        val me = signedIn().account
        val stack = state.value.stickerStacks(room)[me]
        val stuck = stack?.let { it.shown + it.waiting }.orEmpty().firstOrNull { it.sticker.id == id.bytes } ?: throw ClientError.NotFound("sticker")
        editFeed(room) { it.hiding(me, stuck.author, id.bytes, clock.now(), ::nextSeed) }
    }

    private fun editFeed(room: RoomId, edit: (List<FeedEntry>) -> List<FeedEntry>) =
        change { m -> m.copy(feed = m.feed + (room to edit(m.feed[room].orEmpty()))) }

    private fun change(edit: (AppModel) -> AppModel) = state.update(edit)

    override suspend fun tear(room: RoomId, owner: AccountId, id: StickerId) {
        val me = signedIn().account
        val stack = state.value.stickerStacks(room)[owner] ?: throw ClientError.NotFound("sticker")
        if (owner == me) {
            if (stack.shown.lastOrNull()?.sticker?.id != id.bytes) throw ClientError.NotAllowed("sticker_not_top")
            return peel(room, id)
        }
        val mine = (stack.shown + stack.waiting).firstOrNull { it.sticker.id == id.bytes } ?: throw ClientError.NotFound("sticker")
        if (mine.author != me) throw ClientError.NotAllowed("sticker_not_author")
        if (mine in stack.shown && stack.shown.last() != mine) throw ClientError.NotAllowed("sticker_not_top")
        editFeed(room) { entries -> entries.filterNot { it.author == me && it.slot == id.bytes } }
    }

    override suspend fun avatarPreview(path: String): ByteArray = pickedImage(path)

    override suspend fun avatar(path: String, crop: CropRect): ByteArray = pickedImage(path)

    private suspend fun pickedImage(path: String): ByteArray = readFile(path)?.takeIf { it.isNotEmpty() } ?: Res.readBytes("files/demo_avatar.webp")

    override suspend fun post(file: LocalFile, kind: MediaKind, rooms: Set<RoomId>, ttl: Duration, notify: Boolean): UploadId {
        val (id, upload) = drafted(file, kind, rooms, ttl, notify)
        send(id, upload)
        return id
    }

    override suspend fun postHeld(file: LocalFile, kind: MediaKind, rooms: Set<RoomId>, ttl: Duration, notify: Boolean): UploadId {
        val (id, upload) = drafted(file, kind, rooms, ttl, notify)
        parked[id] = upload
        return id
    }

    override suspend fun releaseUpload(id: UploadId) {
        parked.remove(id)?.let { send(id, it) }
    }

    override suspend fun sendTrimmed(id: UploadId, start: Duration, end: Duration, muted: Boolean) = releaseUpload(id)

    private suspend fun drafted(file: LocalFile, kind: MediaKind, rooms: Set<RoomId>, ttl: Duration, notify: Boolean): Pair<UploadId, HeldUpload> {
        val me = signedIn()
        if (file.path.isBlank() || kind == Kind.KIND_UNSPECIFIED || rooms.isEmpty() || ttl <= Duration.ZERO) throw ClientError.Failed("post_options")
        if (rooms.map { room(it) }.any { it.joining || it.updateNeeded }) throw ClientError.NotAllowed("room_not_ready")
        val seed = nextSeed()
        val now = clock.now()
        val element = postedMedia.withPicture(samplePost(kind, seed, now, ttl, notify), file)
        val media = MediaId(checkNotNull(element.photo?.media_id ?: element.clip?.media_id))
        postedMedia.keep(media, file, kind)
        return UploadId("up-$seed") to HeldUpload(me, kind, element, rooms)
    }

    private fun send(id: UploadId, upload: HeldUpload) {
        val (me, kind, element, rooms) = upload
        val media = MediaId(checkNotNull(element.photo?.media_id ?: element.clip?.media_id))
        change { it.copy(media = it.media.copy(postIds = it.media.postIds + (id to media))) }
        val refusal = uploadRefusal
        when {
            refusal != null -> holdRefused(id, kind, rooms, refusal)
            uploadsHeld -> {
                heldUploads[id] = upload
                changeUploads { it + app.fresence.model.UploadView(id, kind, rooms, UploadStatus.Queued) }
            }
            else -> placeOwn(me, me.device, element, rooms)
        }
    }

    private fun holdRefused(id: UploadId, kind: MediaKind, rooms: Set<RoomId>, refusal: ClientError) {
        changeUploads { it + app.fresence.model.UploadView(id, kind, rooms, UploadStatus.Failed(refusal)) }
        val row = if (kind == Kind.KIND_CLIP) PendingKind.Clip else PendingKind.Photo
        val state = if (refusal is ClientError.Limit) PendingState.Held(refusal) else PendingState.Failed(refusal)
        change { it.copy(pending = it.pending + PendingWrite(row, PendingTarget.Upload(id, rooms), state)) }
    }

    private fun finishUpload(id: UploadId, held: HeldUpload) {
        heldUploads.remove(id)
        placeOwn(held.me, held.me.device, held.element, held.rooms)
        changeUploads { list -> list.filterNot { it.id == id } }
    }

    private fun placeOwn(me: Me, device: DeviceId, element: Element, rooms: Set<RoomId>) {
        change { m ->
            val cards = m.cards.mapValues { (room, members) ->
                if (room !in rooms) return@mapValues members
                val own = members[me.account] ?: ownCardFor(m, me, room)
                val mine = own.elements[device].orEmpty() + (ElementId(element.id) to element)
                members + (me.account to own.copy(elements = own.elements + (device to mine)))
            }
            m.copy(cards = cards, media = m.media.copy(items = mediaItems(cards, clock.now())))
        }
    }

    override suspend fun retryUpload(id: UploadId) {
        val upload = state.value.media.uploads.firstOrNull { it.id == id } ?: return
        if (uploadRefusal != null) return
        if (upload.status is UploadStatus.Failed) changeUploads { list -> list.map { if (it.id == id) it.copy(status = UploadStatus.Queued) else it } }
    }

    override suspend fun takeBackUpload(id: UploadId) {
        if (id in parked || state.value.media.uploads.any { it.id == id }) return cancelUpload(id)
        try {
            state.value.media.postIds[id]?.let { deleteMedia(it) }
        } catch (_: ClientError.NotFound) {
            return
        }
    }

    override suspend fun cancelUpload(id: UploadId) {
        if (parked.remove(id) != null) return
        if (state.value.media.uploads.none { it.id == id }) return
        heldUploads.remove(id)
        changeUploads { list -> list.filterNot { it.id == id } }
        change { m -> m.copy(pending = m.pending.filterNot { (it.target as? PendingTarget.Upload)?.id == id }) }
    }

    override suspend fun notifyUpload(id: UploadId) {
        val waiting = if (id in parked) parked else heldUploads
        val held = waiting[id]
        val at = wire(clock.now())
        if (held == null) {
            state.value.media.postIds[id]?.let { media -> editMedia(media) { it.notifying(at) } }
        } else {
            waiting[id] = held.copy(element = held.element.notifying(at))
        }
    }

    override suspend fun setMediaRooms(media: MediaId, rooms: Set<RoomId>) {
        if (rooms.isEmpty()) return deleteMedia(media)
        if (rooms.map { room(it) }.any { it.joining || it.updateNeeded }) throw ClientError.NotAllowed("room_not_ready")
        val me = signedIn()
        val (device, element) = state.value.cards.values.firstNotNullOfOrNull { members ->
            members[me.account]?.elements?.firstNotNullOfOrNull { (device, byId) ->
                byId.values.firstOrNull { it.photo?.media_id == media.bytes || it.clip?.media_id == media.bytes }?.let { device to it }
            }
        } ?: throw ClientError.NotFound("media")
        editMedia(media) { null }
        placeOwn(me, device, element, rooms)
    }

    override suspend fun deleteMedia(media: MediaId) = editMedia(media) { null }

    override suspend fun openMedia(item: MediaRef): MediaBytes {
        val bytes = postedMedia.bytes(item.id) ?: sampleBytes(item)
        return MediaBytes(Buffer().apply { write(bytes) })
    }

    private suspend fun sampleBytes(item: MediaRef): ByteArray {
        if (state.value.media.items.values.none { items -> items.any { it.ref.id == item.id } }) throw ClientError.NotFound("media")
        return Res.readBytes("files/${sampleImageOf(item.id, item.kind).file}")
    }

    override fun mediaOnScreen(ids: Set<MediaId>) {
        val refs = state.value.media.items.values.flatten().map { it.ref }.filter { it.id in ids && it.id !in state.value.media.files }
        for (ref in refs.distinctBy { it.id }) {
            if (!requestedFiles.add(ref.id)) continue
            fileScope.launch {
                val path = postedMedia.path(ref.id) ?: sampleFile(ref) ?: return@launch
                change { m -> m.copy(media = m.media.copy(files = m.media.files + (ref.id to path))) }
            }
        }
    }

    override fun cardsOnScreen(cards: Set<CardKey>) = Unit

    override fun flightCallsign(number: String): String? = number.takeIf { it.uppercase().startsWith("SU") }?.let { "AFL" + it.drop(2) }

    override fun knownAirport(code: String): Boolean = code.trim().uppercase() in KNOWN_AIRPORTS

    override suspend fun searchPlaces(query: String): List<WeatherPlace> =
        samplePlaces.filter { query.trim().length > 1 && it.name.startsWith(query.trim(), ignoreCase = true) }

    override suspend fun addIntegrationKey(provider: String, key: String) {
        val clean = key.trim()
        if (clean.isEmpty() || clean.any { it.isWhitespace() }) throw ClientError.Failed("key_invalid")
        if (clean == SAMPLE_REJECTED_KEY) throw ClientError.Failed("key_rejected")
        val now = clock.now()
        keys.update { held ->
            val added = OwnKeyView(provider, clean.takeLast(SAMPLE_KEY_TAIL.length), now)
            held.copy(own = held.own.filter { it.provider != provider } + added)
        }
    }

    override suspend fun removeIntegrationKey(provider: String) {
        keys.update { held -> held.copy(own = held.own.filter { it.provider != provider }) }
    }

    override suspend fun openPack(code: String): Pack = parsePackCode(code)

    override suspend fun feedback(): List<FeedbackReport> = sampleFeedback(clock.now())

    private fun nextSeed(): Int = FIRST_FRESH_SEED + counter++

    private val linkedAgent = initial.me?.takeIf { agentConnected }?.let { TileAgentView(AGENT_CLIENT, it.device, TileAgentStatus.LISTENING) }

    private val readyTiles: SampleTiles = object : SampleTiles(clock, agentScope, servesAgent, linkedAgent) {
        override fun agentView(status: TileAgentStatus) = TileAgentView(AGENT_CLIENT, checkNotNull(state.value.me).device, status)

        override fun keepTile(tile: String, name: String?) {
            val me = state.value.me ?: return
            val tiles = if (name == null) me.content.tiles - tile else me.content.tiles + (tile to TileProgram(name = name))
            if (tiles != me.content.tiles) change { it.copy(me = me.copy(content = me.content.copy(tiles = tiles))) }
        }

        override fun showTile(tile: String, element: Element?) = change { m ->
            val me = m.me ?: return@change m
            val id = ElementId(TILE_PREFIX + tile)
            fun Map<ElementId, Element>.shown() = if (element == null) this - id else this + (id to element)
            m.copy(
                cards = m.cards.mapValues { (_, members) ->
                    val own = members[me.account] ?: return@mapValues members
                    members + (me.account to own.copy(elements = own.elements + (me.device to own.elements[me.device].orEmpty().shown())))
                },
                roomlessReadings = m.roomlessReadings + (me.device to m.roomlessReadings[me.device].orEmpty().shown()),
            )
        }
    }

    override val tileJournal: TileJournal = NoTileJournal

    override val customCards: CustomCards = CustomCards.None

    override val customTiles: CustomTiles = if (tileEngine == null) {
        readyTiles
    } else {
        EngineTiles(readyTiles, tileEngine, agentScope, clock, readyTiles::keepTile, readyTiles::showTile)
    }

    /** A counter of the demo account in place of the last row of its card; tests and renders keep the plain card. */
    fun placeCoffee() {
        if (state.value.me?.content?.main_card == null) return
        val tile = readyTiles.placedCoffee()
        val me = checkNotNull(state.value.me)
        val card = checkNotNull(me.content.main_card)
        val layout = card.layout ?: Layout()
        val bottom = CARD_DETAIL_GRID_ROWS - 1
        val kept = layout.detail.filter { (it.place?.row ?: 0) + (it.place?.rows ?: 0) <= bottom }
        val widget = Widget(scene = SceneTile(ref = tile), place = place(0, bottom, 4, 1))
        val content = me.content.copy(main_card = card.copy(layout = layout.copy(detail = kept + widget)))
        change { m ->
            m.copy(
                me = me.copy(content = content),
                cards = m.cards.mapValues { (room, members) ->
                    val own = members[me.account] ?: return@mapValues members
                    members + (me.account to ownCard(content, room, me.contentSeq, own.elements))
                },
            )
        }
    }

    private fun signedIn(): Me {
        (state.value.session as? SessionState.Gone)?.let { throw ClientError.Gone(it.why) }
        return state.value.me ?: throw ClientError.NotAllowed("no_account")
    }

    private fun room(id: RoomId): RoomView = state.value.rooms.firstOrNull { it.id == id } ?: throw ClientError.NotFound(REASON_ROOM_NOT_FOUND)

    private fun changeRoom(id: RoomId, change: (RoomView) -> RoomView) = change { m -> m.copy(rooms = m.rooms.map { if (it.id == id) change(it) else it }) }

    private fun changeUploads(change: (List<app.fresence.model.UploadView>) -> List<app.fresence.model.UploadView>) =
        change { m -> m.copy(media = m.media.copy(uploads = change(m.media.uploads))) }

    private fun ownCardFor(m: AppModel, me: Me, room: RoomId) = ownCard(me.content, room, me.contentSeq, ownElements(m, me))

    private fun applyContent(me: Me, content: AccountContent) {
        val now = clock.now()
        val seq = me.contentSeq + 1
        change { m ->
            m.copy(
                me = me.copy(
                    devices = deviceViews(content, me.devices),
                    content = content,
                    contentSeq = seq,
                    incognito = incognitoInEffect(content, now),
                ),
                cards = m.cards.mapValues { (room, members) ->
                    members[me.account]?.let { own -> members + (me.account to ownCard(content, room, seq, own.elements)) } ?: members
                },
            )
        }
    }

    private fun admit(room: RoomId, arrival: Arrival, now: Instant) {
        val newcomer = newcomer(now, arrival.inviter, arrival.inviterName)
        change { m ->
            val me = m.me ?: return@change m
            val cards = m.cards + (room to mapOf(me.account to ownCardFor(m, me, room), arrival.inviter to newcomer.memberCard()))
            m.copy(
                rooms = m.rooms.map { if (it.id == room) it.copy(joining = false) else it },
                people = m.people + (arrival.inviter to newcomer.person()),
                cards = cards,
                roomlessReadings = emptyMap(),
            )
        }
        syncAvatars()
    }

    private fun editMedia(media: MediaId, transform: (Element) -> Element?) {
        val me = signedIn()
        if (state.value.cards.values.none { it[me.account]?.holds(media) == true }) throw ClientError.NotFound("media")
        change { m ->
            val cards = m.cards.mapValues { (_, members) ->
                members[me.account]?.let { own -> members + (me.account to own.editing(media, transform)) } ?: members
            }
            m.copy(cards = cards, media = m.media.copy(items = mediaItems(cards, clock.now())))
        }
    }
}

private fun Element.shows(media: MediaId) = photo?.media_id == media.bytes || clip?.media_id == media.bytes

private fun MemberCard.holds(media: MediaId) = elements.values.any { byId -> byId.values.any { it.shows(media) } }

private fun MemberCard.editing(media: MediaId, transform: (Element) -> Element?) = copy(
    elements = elements.mapValues { (_, byId) ->
        byId.mapNotNull { (id, element) -> (if (element.shows(media)) transform(element) else element)?.let { id to it } }.toMap()
    },
)

private fun samplePost(kind: MediaKind, seed: Int, now: Instant, ttl: Duration, notify: Boolean): Element {
    val stamp = Stamp(now)
    if (kind == Kind.KIND_PHOTO) {
        val image = SampleImages.photos[seed % SampleImages.photos.size]
        return photoElement(stamp, now, seed, image, Duration.ZERO, ttl, notifyAgo = Duration.ZERO.takeIf { notify })
    }
    val clip = clipElement(stamp, now, seed, Duration.ZERO, ttl)
    return if (notify) clip.copy(clip = clip.clip?.copy(notify_at = wire(now))) else clip
}

private suspend fun sampleFile(ref: MediaRef): String? {
    val name = ref.id.bytes.hex() + if (ref.kind == Kind.KIND_CLIP) ".mp4" else ""
    return writeSampleFile(name, Res.readBytes("files/${sampleImageOf(ref.id, ref.kind).file}"))
}

private fun thisDeviceReadings(now: Instant): Map<ElementId, Element> {
    val mine = myElements(now, photoInRoom = false)
    val playing = mine.getValue(Sample.desktop).filter { it.id == "media" }
    return (mine.getValue(Sample.phone) + playing).associateBy { ElementId(it.id) }
}

private fun Element.notifying(at: com.squareup.wire.Instant) = copy(
    photo = photo?.copy(notify_at = photo?.notify_at ?: at),
    clip = clip?.copy(notify_at = clip?.notify_at ?: at),
)

private fun ownElements(m: AppModel, me: Me) = (m.cards.values.firstNotNullOfOrNull { it[me.account] }?.elements ?: m.roomlessReadings)
    .mapValues { (_, byId) -> byId.filterKeys { !it.value.startsWith("photo:") && !it.value.startsWith("clip:") } }

private fun nextFeedSeq(entries: List<FeedEntry>): Long = (entries.maxOfOrNull { it.seq } ?: 0) + 1

private fun FeedEntry.askingWith(photo: Photo, now: Instant): FeedEntry =
    copy(content = Content(note = content.note?.copy(exchange = Exchange(photo), ends_at = (now + EXCHANGE_MAX_LIFE).toWire())))

private fun List<FeedEntry>.hiding(me: AccountId, author: AccountId, sticker: ByteString, now: Instant, nextSeed: () -> Int): List<FeedEntry> {
    val own = firstOrNull { it.author == me && it.content.hidden != null }
    val hidden = (own?.content?.hidden ?: Hidden()).with(author, sticker) ?: throw ClientError.Limit("hidden_full", null)
    val seq = nextFeedSeq(this)
    val entry = own?.copy(seq = seq, receivedAt = now, content = Content(hidden = hidden))
        ?: FeedEntry(me, sampleBytes(nextSeed()).substring(0, STICKER_ID_BYTES), seq, seq, now, now, Content(hidden = hidden), pending = false)
    return filter { it !== own } + entry
}

private const val THIS_DEVICE = "This device"
private const val NEW_DEVICE = "New device"

fun sampleFeedback(now: Instant): List<FeedbackReport> = listOf(
    FeedbackReport("R2NB", now - 1.hours, now - 1.hours, "bug", "Closed when I opened a room from the widget", null, FeedbackStatus.Received, null),
    FeedbackReport(
        "P9WD",
        now - 2.days,
        now - 3.hours,
        "bug",
        "Photo does not open full screen after rotating the phone",
        "Caught it, thanks. Looks like it breaks on the orientation change.",
        FeedbackStatus.InProgress,
        null,
    ),
    FeedbackReport(
        "K7QX",
        now - 18.days,
        now - 1.days,
        "bug",
        "A card has not updated for 20 minutes, though the friend is online",
        "The agent lost the connection after the laptop slept. Fixed, the update is out.",
        FeedbackStatus.Done,
        "0.11.0",
    ),
    FeedbackReport("M4TR", now - 27.days, now - 20.days, "idea", "Show how much is left until the end of the track", null, FeedbackStatus.Planned, null),
    FeedbackReport(
        "H3ZC",
        now - 200.days,
        now - 190.days,
        "idea",
        "A darker theme for the home screen widget",
        "The widget takes its colors from the wallpaper, a separate theme would fight with them.",
        FeedbackStatus.WontDo,
        null,
    ),
)
