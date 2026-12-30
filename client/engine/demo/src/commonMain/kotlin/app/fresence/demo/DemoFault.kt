package app.fresence.demo

import app.fresence.model.AccountContent
import app.fresence.model.AccountId
import app.fresence.model.Agent
import app.fresence.model.AppModel
import app.fresence.model.CatalogState
import app.fresence.model.ClientError
import app.fresence.model.Connection
import app.fresence.model.DeviceId
import app.fresence.model.InviteSeq
import app.fresence.model.JoinResult
import app.fresence.model.LocalFile
import app.fresence.model.MediaId
import app.fresence.model.MediaKind
import app.fresence.model.NoticeId
import app.fresence.model.PendingKind
import app.fresence.model.PendingState
import app.fresence.model.PendingTarget
import app.fresence.model.PendingWrite
import app.fresence.model.RoomId
import app.fresence.model.RoomName
import app.fresence.model.StickerId
import app.fresence.model.SyncBroken
import app.fresence.model.UpdateDownload
import app.fresence.model.Updater
import app.fresence.model.UploadId
import app.fresence.model.scene.CustomTiles
import app.fresence.model.stickerStacks
import app.fresence.ui.onboarding.sample.Sample
import fresence.content.v1.Sticker
import fresence.local.v1.Config
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import okio.ByteString
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

enum class DemoFault(val key: String) {
    OFFLINE("offline"),
    REJECT("reject"),
    NO_ROOMS("no-rooms"),
    ACCOUNT_WAIT("account-wait"),
    UPDATE("update"),
    CRASH("crash"),
    CLIP("clip"),
    SHARE("share"),
    AVATAR_LARGE("avatar-large"),
    SYNC_BROKEN("sync-broken"),
    STICKER_REFUSED("sticker-refused"),
    LIMIT_AFTER_WAIT("limit-after-wait"),
    LIMIT_WHEN_FREED("limit-when-freed"),
    LIMIT_NEVER("limit-never"),
    DIVERGED("diverged"),
    OWN_FORK("own-fork"),
    ;

    companion object {
        fun parse(text: String?): Set<DemoFault> = text.orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.mapTo(mutableSetOf()) { key ->
            entries.firstOrNull { it.key == key } ?: throw IllegalArgumentException("no demo fault \"$key\", use ${entries.joinToString { it.key }}")
        }
    }
}

const val DEMO_UPDATE_VERSION = "99.0.0"
private const val DEMO_JOIN_LINK = "https://fresence.example/j#waiting"
private val JoinWaitedFor = 5.minutes
private val LimitWait = 2.minutes
private const val UpdateSteps = 10
private val UpdateStepEvery = 300.milliseconds
private const val UPDATE_BYTES = 20_000_000L

internal fun AppModel.under(faults: Set<DemoFault>, now: Instant): AppModel {
    if (DemoFault.ACCOUNT_WAIT in faults) return AppModel.initial(config)
    var shaped = this
    if (DemoFault.NO_ROOMS in faults) shaped = shaped.withoutRooms(now)
    if (DemoFault.OFFLINE in faults) shaped = shaped.copy(connection = Connection.NoNetwork)
    if (DemoFault.UPDATE in faults) shaped = shaped.copy(catalog = CatalogState(updateOffer = DEMO_UPDATE_VERSION))
    if (DemoFault.SYNC_BROKEN in faults) shaped = shaped.withBrokenSync()
    if (DemoFault.STICKER_REFUSED in faults) shaped = shaped.withRefusedStickers()
    if (DemoFault.DIVERGED in faults) shaped = shaped.withDivergedRoom()
    if (DemoFault.OWN_FORK in faults) shaped = shaped.withFork { it == Sample.me }
    return shaped
}

private fun AppModel.withBrokenSync() = copy(
    me = me?.copy(syncBroken = SyncBroken("refused", pairNewAccount = true)),
    rooms = rooms.mapIndexed { index, room -> if (index == 0) room.copy(broken = "refused") else room },
)

private fun AppModel.withRefusedStickers(): AppModel {
    val refused = rooms.flatMap { room ->
        stickerStacks(room.id).values.flatMap { it.shown + it.waiting }.filter { it.author == Sample.me }.map { stuck ->
            PendingWrite(
                PendingKind.Sticker,
                PendingTarget.Sticker(room.id, StickerId(stuck.sticker.id)),
                PendingState.Failed(ClientError.Limit("room_log_quota", null)),
            )
        }
    }
    return copy(pending = pending + refused)
}

private fun AppModel.withDivergedRoom(): AppModel {
    val friend = rooms.first().members.first { it.account != Sample.me }.account
    return withFork { it == friend }.let { forked ->
        forked.copy(rooms = forked.rooms.mapIndexed { index, room -> if (index == 0) room.copy(diverged = "epoch_tag_mismatch") else room })
    }
}

private fun AppModel.withFork(of: (AccountId) -> Boolean) =
    copy(rooms = rooms.map { room -> room.copy(members = room.members.map { if (of(it.account)) it.copy(forked = true) else it }) })

private fun AppModel.withoutRooms(now: Instant): AppModel {
    val mine = cards.values.firstNotNullOfOrNull { it[Sample.me] }
    val room = rooms.firstOrNull()?.id ?: Sample.friends
    val waiting = PendingWrite(
        PendingKind.Join,
        PendingTarget.Join(DEMO_JOIN_LINK, Sample.weekend, RoomName("Lisbonne trip"), now - JoinWaitedFor),
        PendingState.Waiting,
    )
    return copy(
        rooms = emptyList(),
        cards = mine?.let { mapOf(room to mapOf(Sample.me to it)) }.orEmpty(),
        people = emptyMap(),
        feed = emptyMap(),
        feedSyncedAt = emptyMap(),
        media = media.copy(uploads = emptyList(), items = emptyMap()),
        config = config.copy(samples_gone = false),
        pending = pending + waiting,
    )
}

private class DemoUpdater(private val refusal: () -> ClientError?) : Updater {
    private val progress = MutableStateFlow<UpdateDownload?>(null)
    override val download: StateFlow<UpdateDownload?> = progress

    override suspend fun update(): String {
        refusal()?.let { throw it }
        for (step in 1..UpdateSteps) {
            progress.value = UpdateDownload(UPDATE_BYTES * step / UpdateSteps, UPDATE_BYTES)
            delay(UpdateStepEvery)
        }
        progress.value = null
        return DEMO_UPDATE_VERSION
    }
}

class FaultedAgent private constructor(private val sample: SampleAgent, private val faults: Set<DemoFault>) : Agent by sample {
    constructor(
        clock: DemoClock,
        model: AppModel,
        faults: Set<DemoFault>,
        servesAgent: Boolean,
        readFile: suspend (String) -> ByteArray? = { null },
        tileEngine: CustomTiles? = null,
    ) : this(SampleAgent(clock, model.under(faults, clock.now()), readFile, servesAgent = servesAgent, tileEngine = tileEngine).apply { placeCoffee() }, faults)

    init {
        if (DemoFault.LIMIT_WHEN_FREED in faults) sample.uploadRefusal = ClientError.Limit("media_quota", null)
    }

    private fun refusal(): ClientError? = when {
        DemoFault.OFFLINE in faults -> ClientError.Offline
        DemoFault.REJECT in faults -> ClientError.NotAllowed("demo_rejected")
        else -> null
    }

    private inline fun <T> write(block: () -> T): T {
        refusal()?.let { throw it }
        return block()
    }

    private inline fun <T> serverCall(block: () -> T): T = write {
        if (DemoFault.LIMIT_AFTER_WAIT in faults) throw ClientError.Limit("rate_limited", LimitWait)
        block()
    }

    private fun refuseUnder(fault: DemoFault, reason: String) {
        if (fault in faults) throw ClientError.Limit(reason, null)
    }

    override val updater: Updater? = if (DemoFault.UPDATE in faults) DemoUpdater(::refusal) else sample.updater

    fun advance(by: Duration) = sample.advance(by)

    override suspend fun createAccount(name: String) {
        if (DemoFault.ACCOUNT_WAIT in faults) awaitCancellation()
        sample.createAccount(name)
    }

    override suspend fun editAccount(basedOn: AccountContent?, edit: (AccountContent) -> AccountContent) = write { sample.editAccount(basedOn, edit) }

    override suspend fun editConfig(edit: (Config) -> Config) = write { sample.editConfig(edit) }

    override suspend fun rename(name: String) = write { sample.rename(name) }

    override suspend fun pickStarterSet(index: Int) = write { sample.pickStarterSet(index) }

    override suspend fun createRoom(name: String): RoomId = serverCall {
        refuseUnder(DemoFault.LIMIT_NEVER, "room_quota")
        sample.createRoom(name)
    }

    override suspend fun invite(room: RoomId, maxUses: Int, ttl: Duration): String = serverCall {
        refuseUnder(DemoFault.LIMIT_WHEN_FREED, "invite_quota")
        sample.invite(room, maxUses, ttl)
    }

    override suspend fun revokeInvite(room: RoomId, invite: InviteSeq) = serverCall { sample.revokeInvite(room, invite) }

    override suspend fun leave(room: RoomId) = serverCall { sample.leave(room) }

    override suspend fun kick(room: RoomId, account: AccountId) = serverCall { sample.kick(room, account) }

    override suspend fun setRoomName(room: RoomId, name: String) = serverCall { sample.setRoomName(room, name) }

    override suspend fun setAdmin(room: RoomId, account: AccountId, admin: Boolean) = serverCall { sample.setAdmin(room, account, admin) }

    override suspend fun dismissRemoval(room: RoomId) = write { sample.dismissRemoval(room) }

    override suspend fun dismissRefusal(room: RoomId) = write { sample.dismissRefusal(room) }

    override suspend fun join(link: String): JoinResult = write { sample.join(link) }

    override suspend fun deleteAccount() = write { sample.deleteAccount() }

    override suspend fun retryPending(write: PendingWrite) = write { sample.retryPending(write) }

    override suspend fun cancelPending(write: PendingWrite) = write { sample.cancelPending(write) }

    override suspend fun addIntegrationKey(provider: String, key: String) = write { sample.addIntegrationKey(provider, key) }

    override suspend fun removeIntegrationKey(provider: String) = write { sample.removeIntegrationKey(provider) }

    override suspend fun cancelUpload(id: UploadId) = write { sample.cancelUpload(id) }

    override suspend fun takeBackUpload(id: UploadId) = write { sample.takeBackUpload(id) }

    override suspend fun markNoticeRead(id: NoticeId) = write { sample.markNoticeRead(id) }

    override suspend fun stick(room: RoomId, owner: AccountId, sticker: Sticker): Sticker = write { sample.stick(room, owner, sticker) }

    override suspend fun askExchange(room: RoomId, owner: AccountId, question: Sticker, file: LocalFile): Sticker =
        write { sample.askExchange(room, owner, question, file) }

    override fun exchangeInFront(room: RoomId, owner: AccountId, id: StickerId, viewfinder: Boolean) = sample.exchangeInFront(room, owner, id, viewfinder)

    override suspend fun answerExchange(room: RoomId, owner: AccountId, id: StickerId, file: LocalFile): UploadId =
        write { sample.answerExchange(room, owner, id, file) }

    override suspend fun peel(room: RoomId, id: StickerId) = write { sample.peel(room, id) }

    override suspend fun tear(room: RoomId, owner: AccountId, id: StickerId) = write { sample.tear(room, owner, id) }

    override suspend fun setAvatar(room: RoomId?, image: ByteString) = write {
        if (DemoFault.AVATAR_LARGE in faults) throw ClientError.Limit("avatar_too_large", null)
        sample.setAvatar(room, image)
    }

    override suspend fun addDevice(code: String) = serverCall {
        refuseUnder(DemoFault.LIMIT_NEVER, "device_quota")
        sample.addDevice(code)
    }

    override suspend fun revokeDevice(device: DeviceId) = serverCall { sample.revokeDevice(device) }

    override suspend fun reconnectDevice(device: DeviceId) = write { sample.reconnectDevice(device) }

    override suspend fun post(file: LocalFile, kind: MediaKind, rooms: Set<RoomId>, ttl: Duration, notify: Boolean): UploadId = write {
        refuseUnder(DemoFault.LIMIT_NEVER, "media_too_large")
        sample.post(file, kind, rooms, ttl, notify)
    }

    override suspend fun postHeld(file: LocalFile, kind: MediaKind, rooms: Set<RoomId>, ttl: Duration, notify: Boolean): UploadId = write {
        refuseUnder(DemoFault.LIMIT_NEVER, "media_too_large")
        sample.postHeld(file, kind, rooms, ttl, notify)
    }

    override suspend fun releaseUpload(id: UploadId) = write { sample.releaseUpload(id) }

    override suspend fun sendTrimmed(id: UploadId, start: Duration, end: Duration, muted: Boolean) = write {
        sample.sendTrimmed(id, start, end, muted)
    }

    override suspend fun retryUpload(id: UploadId) = write { sample.retryUpload(id) }

    override suspend fun setMediaRooms(media: MediaId, rooms: Set<RoomId>) = write { sample.setMediaRooms(media, rooms) }

    override suspend fun deleteMedia(media: MediaId) = write { sample.deleteMedia(media) }

    override suspend fun notifyUpload(id: UploadId) = write { sample.notifyUpload(id) }
}
