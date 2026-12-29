package app.fresence.client.delivery

import app.fresence.client.crypto.durationOf
import app.fresence.client.crypto.instantOf
import app.fresence.client.crypto.wireDuration
import app.fresence.client.crypto.wireOf
import app.fresence.client.identity.ChainOutcome
import app.fresence.client.identity.Identity
import app.fresence.client.identity.IdentityState
import app.fresence.client.rooms.Rooms
import app.fresence.client.rpc.NetworkPool
import app.fresence.client.rpc.Session
import app.fresence.client.rpc.namedWait
import app.fresence.client.rpc.tellingLost
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.Reconnect
import app.fresence.client.runtime.ServerClock
import app.fresence.client.runtime.catchNonCancel
import app.fresence.client.runtime.launchOwned
import app.fresence.client.runtime.pause
import app.fresence.client.store.SyncStore
import app.fresence.model.AccountId
import app.fresence.model.ClientError
import app.fresence.model.DeviceId
import app.fresence.model.DevicePresenceView
import app.fresence.model.ServerNoticeView
import fresence.delivery.v1.DeliveryServiceClient
import fresence.delivery.v1.SetPresenceRequest
import fresence.delivery.v1.SubscribeResponse
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import okio.ByteString
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val LEAF_CHECK = 1.hours

// Android keeps the network it left for a while, so an answer on its way still has time to come.
private val LEFT_NETWORK_GRACE = 5.seconds

data class Presence(val online: Boolean, val lastSeen: Instant?, val version: Long, val devices: Map<DeviceId, DevicePresenceView> = emptyMap())

internal fun Presence.withoutOnlineDevices() = copy(devices = devices.mapValues { it.value.copy(online = false) })

data class DeliveryState(val link: StreamLink = StreamLink.Idle, val presence: Map<AccountId, Presence> = emptyMap(), val notice: ServerNoticeView? = null)

// `handle` tells apart two networks of the same kind, so that a move between them is a change too. 0: the platform names none.
data class Network(val available: Boolean, val metered: Boolean, val handle: Long = 0) {
    internal fun replaces(last: Network, afterAGap: Boolean) = if (handle == 0L) afterAGap else handle != last.handle
}

// Every heartbeat is answered, changed flags or not: the server ends a stream that stops calling.
internal suspend fun reportPresence(
    link: Flow<StreamLink>,
    flags: Flow<PresenceFlags>,
    heartbeats: Flow<Long>,
    onFailure: (Exception) -> Unit,
    send: suspend (PresenceFlags) -> Unit,
) {
    var anchor: StreamLink.Online? = null
    var sent = PresenceFlags(present = false)
    var answered = 0L
    combine(link, flags, heartbeats, ::Triple).collect { (link, now, beats) ->
        if (link !is StreamLink.Online) {
            anchor = null
        } else {
            if (link !== anchor) {
                anchor = link
                sent = link.flags
            }
            if (now != sent || beats != answered) {
                answered = beats
                catchNonCancel({ e -> onFailure(e) }) {
                    send(now)
                    sent = now
                }
            }
        }
    }
}

// The realtime side: holds the stream, turns a log notice into a pass over the groups (which hands application messages to
// the content intake through Rooms) and tells the server whether the user is present.
class Delivery internal constructor(
    private val env: CoreEnv,
    private val rpc: DeliveryServiceClient,
    streamRpc: DeliveryServiceClient,
    private val session: Session,
    private val identity: Identity,
    private val rooms: Rooms,
    private val sync: SyncStore,
    private val serverClock: ServerClock,
    policy: StreamPolicy,
    random: Random,
    answers: StateFlow<Int>,
    private val pool: NetworkPool,
    private val reconnect: Reconnect = Reconnect(),
) {
    private val jobs = SupervisorJob(env.scope.coroutineContext[Job])
    private val active = MutableStateFlow(false)
    private val syncing = MutableStateFlow(false)
    private val reported = MutableStateFlow<Network?>(null)
    private val lastAvailable = MutableStateFlow<Network?>(null)
    private val hold = StreamHold(policy)
    private val held = combine(hold.holds, active) { holds, enabled -> holds && enabled }
        .stateIn(env.scope, SharingStarted.Eagerly, false)
    private val mutablePresence = MutableStateFlow<Map<AccountId, Presence>>(emptyMap())
    private val flags: StateFlow<PresenceFlags> = hold.present.map { PresenceFlags(it) }
        .stateIn(env.scope, SharingStarted.Eagerly, PresenceFlags(hold.present.value))
    private val stream = Stream(
        env = env,
        source = StreamSource { scope, request ->
            mutablePresence.update { map -> map.mapValues { it.value.withoutOnlineDevices() } }
            session.call {
                val (requests, responses) = streamRpc.Subscribe().executeIn(scope)
                requests.send(request)
                requests.close()
                responses
            }
        },
        wanted = combine(held, syncing, identity.state, session.halted) { holds, once, id, halted ->
            Wanted(holds, once, id is IdentityState.Ready, halted != null)
        }
            .distinctUntilChangedBy { it.wanted }
            .onEach(::logWanted)
            .map { it.wanted }
            .stateIn(env.scope, SharingStarted.Eagerly, false),
        flags = flags,
        serverClock = serverClock,
        onFailure = session::streamFailed,
        apply = ::apply,
        random = random,
        answers = answers,
    )
    private val retries = NoticeRetries(env, reconnect, random, rooms.stale, ::redo)
    internal val notices = ServerNotices(env, sync, serverClock)

    val state: StateFlow<DeliveryState> = combine(stream.link, mutablePresence, notices.live, ::DeliveryState)
        .stateIn(env.scope, SharingStarted.Eagerly, DeliveryState(notice = notices.live.value))

    internal val present: StateFlow<Boolean> get() = hold.present

    fun setPresent(present: Boolean) = hold.setPresent(present)

    internal suspend fun awaitOnline(): StreamLink = stream.link.first { it is StreamLink.Online }

    internal suspend fun awaitRetries(): Boolean = retries.awaitIdle()

    internal suspend fun <T : Any> syncOnce(timeout: Duration, afterPass: suspend () -> T): T? {
        val until = env.clock.monotonic() + timeout
        while (!syncing.compareAndSet(false, true)) {
            withTimeoutOrNull(until - env.clock.monotonic()) { syncing.first { !it } } ?: return null
        }
        try {
            if (held.value && stream.link.value is StreamLink.Online) {
                withTimeoutOrNull(until - env.clock.monotonic()) { pass() }
                return null
            }
            val finished = withTimeoutOrNull(until - env.clock.monotonic()) {
                awaitOnline()
                pass()
                afterPass()
            }
            if (finished == null) env.log.warn("sync_once_timed_out", "wait_ms" to timeout.inWholeMilliseconds)
            return finished
        } finally {
            syncing.value = false
        }
    }

    fun setNetwork(network: Network) {
        val previous = reported.getAndUpdate { network }
        if (previous == network || !network.available) return
        val carrier = lastAvailable.getAndUpdate { network }
        val moved = carrier != null && network.replaces(carrier, afterAGap = previous?.available == false)
        env.log.info("delivery_network_wake", "metered" to network.metered, "moved" to moved)
        if (moved) {
            val left = pool.renew()
            launch {
                delay(LEFT_NETWORK_GRACE)
                pool.cancelCalls(left)
            }
            session.networkChanged()
            stream.networkChanged()
        } else {
            stream.wake()
        }
        reconnect.signal()
    }

    internal fun activate() {
        active.value = true
    }

    internal fun start(passive: Boolean = false) {
        if (!passive) activate()
        launch { hold.run() }
        launch { stream.run() }
        launch { sendPresenceFlags() }
        launch { retries.run() }
        launch { renewLeaves() }
        launch {
            stream.link.filterIsInstance<StreamLink.Online>().collect {
                retries.renewAll()
                pass()
            }
        }
        launch { stream.link.filterIsInstance<StreamLink.Online>().collect { reconnect.signal() } }
        // A stream that stays up brings no pass, and a room or a join request skipped for a held add waits for one.
        launch { identity.holdsExpired.collect { if (stream.link.value is StreamLink.Online) pass() } }
    }

    fun close() {
        jobs.cancel()
    }

    // The stream only says that it was cancelled; this says which input stopped or started wanting it.
    private class Wanted(val held: Boolean, val syncOnce: Boolean, val ready: Boolean, val halted: Boolean) {
        val wanted = (held || syncOnce) && ready && !halted
    }

    private fun logWanted(now: Wanted) = env.log.info(
        "delivery_stream_wanted",
        "wanted" to now.wanted,
        "held" to now.held,
        "sync_once" to now.syncOnce,
        "ready" to now.ready,
        "halted" to now.halted,
    )

    private fun launch(block: suspend () -> Unit) = env.launchOwned(jobs, block)

    // A stream that stays up sees no pass, so a quiet group is looked at on a clock of its own.
    private suspend fun renewLeaves() {
        while (true) {
            env.pace.pause(LEAF_CHECK)
            if (stream.link.value !is StreamLink.Online) continue
            catchNonCancel({ e -> env.log.info("delivery_leaf_renewal_failed", cause = e) }) { rooms.renewDueLeaves() }
        }
    }

    private suspend fun pass() {
        catchNonCancel({ e ->
            env.log.info("delivery_pass_failed", cause = e)
            retries.add(Missed.Pass, e.namedWait())
        }) { catchUp()?.let { retries.add(Missed.Pass, it.namedWait()) } ?: markSynced() }
    }

    private suspend fun catchUp(): ClientError? {
        val unanswered = rooms.refresh()
        identity.refreshAccountSync()
        return unanswered
    }

    private suspend fun redo(missed: Missed) {
        when (missed) {
            is Missed.Group -> rooms.retend(missed.id)
            is Missed.Chain -> if (identity.chains.refresh(missed.account) == ChainOutcome.NO_ANSWER) throw ClientError.Offline
            Missed.Pass -> catchUp()?.let { throw it }
        }
    }

    // A lost connection and a halting account are the stream's: it ends, and the next one replays the notices. Any other
    // failure belongs to what the notice names.
    private suspend fun contained(missed: Missed, notice: suspend () -> Unit) {
        tellingLost({ e, lost ->
            if (lost || e is ClientError.Gone || e is ClientError.UpgradeRequired) throw e
            env.log.warn("delivery_notice_failed", *missed.logFields(), cause = e)
            retries.add(missed, e.namedWait())
        }) { notice() }
    }

    private suspend fun logNotice(group: ByteString, seq: Long) {
        val missed = Missed.Group(group)
        retries.renew(missed)
        if (!retries.waiting(missed)) contained(Missed.Pass) { rooms.onGroupLog(group.toByteArray(), seq) }
    }

    // The server not answering keeps the stream: a chain notice is redone alone.
    private suspend fun chainNotice(account: AccountId) {
        val missed = Missed.Chain(account)
        contained(missed) { if (identity.chains.refresh(account) == ChainOutcome.NO_ANSWER) retries.add(missed, null) }
    }

    private suspend fun sendPresenceFlags() = reportPresence(
        stream.link,
        flags,
        stream.heartbeats,
        { e -> env.log.info("delivery_presence_not_sent", cause = e) },
    ) { now -> session.call { rpc.SetPresence().execute(SetPresenceRequest(present = now.present)) } }

    private suspend fun apply(message: SubscribeResponse) {
        val log = message.group_log
        val chain = message.chain_notice
        val presence = message.presence
        val heartbeat = message.heartbeat
        val notice = message.server_notice
        when {
            log != null -> logNotice(log.group_id, log.seq)
            message.join_request != null -> contained(Missed.Pass) { rooms.onJoinRequest()?.let { retries.add(Missed.Pass, it.namedWait()) } }
            chain != null -> chainNotice(AccountId(chain.account_id))
            presence != null -> learnPresence(presence)
            notice != null -> notices.receive(notice)
            heartbeat?.server_time != null -> storeServerOffset()
        }
        markSynced()
    }

    private suspend fun markSynced() {
        val now = wireOf(serverClock.now())
        sync.update { it.copy(synced_at = now) }
    }

    private fun learnPresence(update: fresence.delivery.v1.Presence) {
        val account = AccountId(update.account_id)
        val devices = update.devices.associate { DeviceId(it.device_id) to DevicePresenceView(it.online, it.last_seen?.let(::instantOf)) }
        val view = Presence(update.online, update.last_seen?.let(::instantOf), update.version, devices)
        mutablePresence.update { map -> if ((map[account]?.version ?: 0L) > view.version) map else map + (account to view) }
    }

    private suspend fun storeServerOffset() {
        val offset = serverClock.offset
        sync.update { it.copy(server_time_offset = wireDuration(offset)) }
    }
}

internal fun initialOffset(wire: com.squareup.wire.Duration?): Duration? = wire?.let(::durationOf)
