package app.fresence.client

import app.fresence.client.crypto.instantOf
import app.fresence.client.delivery.DeliveryState
import app.fresence.client.delivery.Network
import app.fresence.client.delivery.StreamLink
import app.fresence.client.delivery.StreamPolicy
import app.fresence.client.delivery.feed.FeedView
import app.fresence.client.delivery.withoutOnlineDevices
import app.fresence.client.identity.IdentityState
import app.fresence.client.identity.toMe
import app.fresence.client.pushed.PushedValue
import app.fresence.client.rooms.RoomsState
import app.fresence.client.rooms.toViews
import app.fresence.client.rooms.withoutQueued
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.derived
import app.fresence.client.server.MovePhase
import app.fresence.model.AccountId
import app.fresence.model.AccountLeaving
import app.fresence.model.AppModel
import app.fresence.model.CatalogState
import app.fresence.model.ClientError
import app.fresence.model.DeviceId
import app.fresence.model.DeviceName
import app.fresence.model.DeviceView
import app.fresence.model.ElementId
import app.fresence.model.GoneReason
import app.fresence.model.Me
import app.fresence.model.MediaState
import app.fresence.model.MemberCard
import app.fresence.model.PendingWrite
import app.fresence.model.PersonView
import app.fresence.model.RoomId
import app.fresence.model.RoomName
import app.fresence.model.RoomView
import app.fresence.model.SessionState
import app.fresence.model.UploadView
import app.fresence.model.scene.LookValues
import fresence.content.v1.DeviceKind
import fresence.content.v1.Element
import fresence.content.v1.SectionContent
import fresence.local.v1.Config
import fresence.local.v1.MediaOp
import fresence.local.v1.Outbox
import fresence.local.v1.RemovalReason
import fresence.local.v1.SyncCache
import kotlinx.coroutines.flow.StateFlow
import okio.ByteString
import kotlin.time.Instant

internal class ModelAssembly(
    private val env: CoreEnv,
    private val origin: String,
    private val streamPolicy: StreamPolicy,
    private val config: StateFlow<Config>,
    private val outbox: StateFlow<Outbox>,
    sync: StateFlow<SyncCache>,
    private val shown: StateFlow<IdentityState>,
    private val forks: StateFlow<Set<AccountId>>,
    private val halted: StateFlow<ClientError?>,
    private val rooms: StateFlow<RoomsState>,
    private val rememberedJoins: StateFlow<List<PendingWrite>>,
    private val movePhase: StateFlow<MovePhase>,
    private val delivery: StateFlow<DeliveryState>,
    private val feed: StateFlow<FeedView>,
    private val cards: StateFlow<Map<RoomId, Map<AccountId, MemberCard>>>,
    private val media: StateFlow<MediaState>,
    private val uploadsOf: (Outbox) -> List<UploadView>,
    uploadSteps: List<StateFlow<*>>,
    private val sendingOp: StateFlow<MediaOp?>,
    private val catalog: StateFlow<CatalogState>,
    private val roomless: StateFlow<Map<ElementId, Element>>,
    private val roomlessBehind: StateFlow<Set<LookValues>>,
    private val readingsElsewhere: StateFlow<Map<DeviceId, Map<ElementId, Element>>>,
    private val unpublished: StateFlow<Set<RoomId>>,
    private val ownSections: () -> Map<RoomId, SectionContent>,
    private val sectionsElsewhere: () -> List<Map<ByteString, SectionContent>>,
    private val acceptedSections: StateFlow<Map<RoomId, SectionContent>>,
    private val firstTries: StateFlow<Set<String>>,
    private val fullGroups: StateFlow<Map<ByteString, ClientError>>,
    private val network: StateFlow<Network?>,
    private val pushed: StateFlow<Map<String, PushedValue>>,
    private val accountLeaving: StateFlow<AccountLeaving?>,
    private val holdsFiles: () -> Boolean,
    private val serverNow: () -> Instant,
) {
    private var last: AppModel? = null

    private val syncedAt: StateFlow<Instant?> = env.derived(sync) { sync.value.synced_at?.let(::instantOf) }

    private val sources: List<StateFlow<*>> = listOf(
        config, shown, halted, rooms, catalog, delivery, cards, media, feed, roomless, roomlessBehind, unpublished, network, syncedAt,
        outbox, rememberedJoins, sync, sendingOp, movePhase, pushed, forks, accountLeaving, acceptedSections, firstTries,
        fullGroups, readingsElsewhere, *uploadSteps.toTypedArray(),
    )

    val model: StateFlow<AppModel> = env.derived(*sources.toTypedArray(), compute = ::assemble)

    private fun <T> read(source: StateFlow<T>): T {
        check(sources.any { it === source }) { "model_source_unlisted" }
        return source.value
    }

    // Until the next Core has erased the files, the model stays as the account left it, so no screen empties first.
    private fun assemble(): AppModel {
        val why = read(shown).reasonToErase(holdsFiles(), read(config), read(movePhase))
        val next = when {
            why == null -> current()
            read(config).removed == RemovalReason.REMOVAL_REASON_UNSPECIFIED -> last ?: current()
            else -> (last ?: current()).copy(session = SessionState.Gone(why), erasing = true)
        }
        last = next
        return next
    }

    private fun current(): AppModel {
        val id = read(shown)
        val link = read(delivery)
        val halt = read(halted)
        val upgrade = halt as? ClientError.UpgradeRequired
        val ready = (id as? IdentityState.Ready)?.takeIf { upgrade == null }
        val state = when {
            upgrade != null -> SessionState.UpgradeRequired(upgrade.minVersion)
            id is IdentityState.Gone -> SessionState.Gone(id.why)
            ready != null && halt is ClientError.Gone -> SessionState.Refused
            ready != null -> sessionOf(link.link)
            else -> SessionState.NoAccount
        }
        val now = env.clock.now()
        val own = link.presence[ready?.account]?.let { if (link.link is StreamLink.Online) it else it.withoutOnlineDevices() }
        val me = ready?.toMe(ready.content, now)?.copy(presence = own?.devices.orEmpty())
        val feedView = read(feed)
        val box = read(outbox)
        val joins = read(rememberedJoins)
        val mediaState = read(media).copy(uploads = uploadsOf(box))
        return AppModel(
            session = state,
            me = me,
            rooms = ready?.let { read(rooms).withoutQueued(joins).toViews(it.account, it.chains, read(forks), now) }.orEmpty()
                .keeping(last?.rooms.orEmpty()),
            roomsLoaded = roomsAndPostsRead(ready, feedView, mediaState),
            removedFrom = ready?.let { read(rooms).removed.mapValues { RoomName(it.value) } }.orEmpty(),
            people = if (ready != null && me != null) peopleOf(ready, me, link) else emptyMap(),
            cards = read(cards).keeping(last?.cards.orEmpty()),
            media = mediaState,
            config = read(config),
            catalog = read(catalog),
            unpublished = read(unpublished),
            feed = feedView.entries,
            feedSyncedAt = feedView.syncedAt,
            roomlessReadings = roomlessOf(id, read(roomless)),
            roomlessBehind = read(roomlessBehind),
            readingsElsewhere = read(readingsElsewhere),
            connection = connectionOf(read(network), state, link.link is StreamLink.Online),
            syncedAt = read(syncedAt),
            pending = pendingNow(box, joins, feedView.queued, mediaState.uploads),
            pushed = read(pushed).mapValues { it.value.value },
            serverNotice = ready?.let { link.notice },
            accountLeaving = read(accountLeaving),
            server = origin,
            serverLeaving = read(movePhase) >= MovePhase.LEAVING,
            serverMoved = read(movePhase) == MovePhase.MOVED,
            erasing = false,
        )
    }

    private fun roomsAndPostsRead(ready: IdentityState.Ready?, feed: FeedView, media: MediaState) = ready == null || (feed.roomsRead && media.itemsRead)

    // A card drops the posts of devices not listed here, so an account is listed with or without presence from the stream.
    private fun peopleOf(id: IdentityState.Ready, me: Me, link: DeliveryState): Map<AccountId, PersonView> =
        (id.chains.keys + link.presence.keys).associateWith { account ->
            val presence = link.presence[account]
            val devices = if (account == id.account) {
                me.devices
            } else {
                id.chains[account]?.activeDevices().orEmpty().map {
                    DeviceView(DeviceId(it.sign_key), DeviceName(""), DeviceKind.DEVICE_KIND_UNSPECIFIED)
                }
            }
            PersonView(account, presence?.online, presence?.lastSeen, presence?.version ?: 0, devices)
        }

    private fun pendingNow(box: Outbox, joins: List<PendingWrite>, queued: List<PendingWrite>, uploads: List<UploadView>): List<PendingWrite> {
        val account = (shown.value as? IdentityState.Ready)?.account
        val members = rooms.value.rooms.filter { (_, entry) ->
            account != null && entry.policy?.members?.any { it.account == account.bytes } == true
        }.keys
        val posts = unconfirmedPostsOf(
            box,
            ownSections,
            members,
            serverNow(),
            read(acceptedSections),
            read(firstTries),
            halted.value,
            sectionsElsewhere,
        )
        return pendingOf(box, uploads, queued, joins, posts, sendingOp.value, WriteHolds(halted.value, read(fullGroups)))
    }

    private fun sessionOf(link: StreamLink): SessionState = when (link) {
        StreamLink.Idle -> if (streamPolicy == StreamPolicy.Always) SessionState.Starting else SessionState.Online
        StreamLink.Connecting -> SessionState.Starting
        is StreamLink.Online -> SessionState.Online
        is StreamLink.Backoff -> SessionState.Offline(link.since)
    }
}

private fun List<RoomView>.keeping(last: List<RoomView>): List<RoomView> {
    val held = last.associateBy { it.id }
    return map { view -> held[view.id]?.takeIf { it == view } ?: view }
}

private fun <K, V> Map<K, V>.keeping(last: Map<K, V>): Map<K, V> = mapValues { (key, value) -> last[key]?.takeIf { it == value } ?: value }

// Null while the Core itself dropped the account: a new code is on screen, or the device moves to another server.
internal fun IdentityState.reasonToErase(holdsFiles: Boolean, config: Config, move: MovePhase): GoneReason? =
    (this as? IdentityState.Gone)?.why?.takeIf { holdsFiles && !config.linking && move < MovePhase.LEAVING }

internal fun roomlessOf(id: IdentityState, readings: Map<ElementId, Element>): Map<DeviceId, Map<ElementId, Element>> =
    if (readings.isNotEmpty() && id !is IdentityState.Gone) {
        mapOf(((id as? IdentityState.Ready)?.device ?: DeviceId(ByteString.EMPTY)) to readings)
    } else {
        emptyMap()
    }
