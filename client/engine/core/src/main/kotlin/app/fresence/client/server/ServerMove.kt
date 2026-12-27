package app.fresence.client.server

import app.fresence.client.delivery.Delivery
import app.fresence.client.identity.Identity
import app.fresence.client.identity.IdentityState
import app.fresence.client.identity.Staying
import app.fresence.client.identity.parseProvisionCode
import app.fresence.client.rooms.RememberedJoins
import app.fresence.client.rooms.RoomEntry
import app.fresence.client.rooms.Rooms
import app.fresence.client.rooms.usable
import app.fresence.client.rpc.TokenCache
import app.fresence.client.rpc.buildHttp
import app.fresence.client.rpc.shutDown
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.catchNonCancel
import app.fresence.client.store.Stores
import app.fresence.model.AccountId
import app.fresence.model.ClientError
import app.fresence.model.REASON_ACCOUNT_IN_USE
import app.fresence.model.REASON_SERVER_MOVING
import app.fresence.model.parseInviteLink
import com.squareup.wire.GrpcClient
import fresence.health.v1.CheckRequest
import fresence.health.v1.CheckResponse
import fresence.health.v1.HealthServiceClient
import fresence.local.v1.ServerChoice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toJavaDuration

private val PROBE_TIMEOUT = 10.seconds
private val DROP_TIMEOUT = 3.seconds

enum class MovePhase { STAYING, PROBING, LEAVING, MOVED }

// Takes a device whose account nobody else knows yet to another server. It commits the choice and drops the account;
// the host then erases the account files and builds the next Core, which reads the choice. A Core that finds the account
// left still there starts out MOVED, so the host erases it then.
class ServerMove(
    private val env: CoreEnv,
    private val stores: Stores,
    private val origin: String,
    private val default: String,
    private val userAgent: String,
    private val identity: Identity,
    private val rooms: Rooms,
    private val joins: RememberedJoins,
    private val delivery: Delivery,
    private val accountName: () -> String,
) {
    private val cleartext = default.startsWith("http://")
    private val running = MutableStateFlow(0)
    private val mutablePhase = MutableStateFlow(if (stores.holdsLeftAccount()) MovePhase.MOVED else MovePhase.STAYING)

    val phase: StateFlow<MovePhase> = mutablePhase.asStateFlow()

    // Work that writes the account files: a move cancels it and waits it out, so nothing lands after they are erased.
    suspend fun <T> staying(block: suspend () -> T): T {
        running.update { it + 1 }
        try {
            if (mutablePhase.value >= MovePhase.LEAVING) throw ClientError.Failed(REASON_SERVER_MOVING)
            return coroutineScope {
                val work = async { block() }
                val stop = launch {
                    mutablePhase.first { it >= MovePhase.LEAVING }
                    work.cancel()
                }
                try {
                    work.await()
                } catch (e: CancellationException) {
                    ensureActive()
                    throw ClientError.Failed(REASON_SERVER_MOVING)
                } finally {
                    stop.cancel()
                }
            }
        } finally {
            running.update { it - 1 }
        }
    }

    suspend fun use(address: String) {
        val target = serverOrigin(address, cleartext)
        if (target == origin || mutablePhase.value == MovePhase.MOVED) return
        if (!move(target, ServerChoice())) throw ClientError.NotAllowed(REASON_ACCOUNT_IN_USE)
    }

    suspend fun movesForInvite(link: String): Boolean = follow(parseInviteLink(link).server, ServerChoice(invite = link))

    suspend fun movesForDeviceCode(code: String): Boolean = follow(parseProvisionCode(code).server, ServerChoice(device_code = code))

    suspend fun arrive() {
        val choice = withContext(env.dispatchers.io) { stores.serverChoice() }
        if (choice.invite.isEmpty() && choice.device_code.isEmpty()) return
        if (identity.state.value !is IdentityState.Ready) return
        if (choice.invite.isNotEmpty() && parseInviteLink(choice.invite).server.trimEnd('/') == origin) joins.remember(choice.invite)
        if (choice.device_code.isNotEmpty() && parseProvisionCode(choice.device_code).server == origin) {
            env.scope.launch(env.dispatchers.default) {
                catchNonCancel({ e -> env.log.info("server_device_link_failed", cause = e) }) {
                    identity.addByNewCode(choice.device_code, Staying { staying(it) }) { rooms.refresh() }
                }
            }
        }
        save(ServerChoice(origin = choice.origin))
    }

    private suspend fun follow(server: String, pending: ServerChoice): Boolean =
        server.trimEnd('/') != origin && mutablePhase.value != MovePhase.MOVED && move(serverOrigin(server, cleartext), pending)

    // False when the account here is in use and so stays.
    private suspend fun move(target: String, pending: ServerChoice): Boolean {
        if (!mutablePhase.compareAndSet(MovePhase.STAYING, MovePhase.PROBING)) throw ClientError.Failed(REASON_SERVER_MOVING)
        try {
            if (!untouched()) return false
            probe(target)
            if (!untouched()) return false
            withContext(NonCancellable) {
                mutablePhase.value = MovePhase.LEAVING
                running.first { it == 0 }
                keepAccountName()
                // Saving commits the move: a restart redoes only what comes after.
                save(pending.copy(origin = if (target == default) "" else target, left_account = stores.keys.state.value.account_id))
                drop()
                env.log.info("server_moved", "own" to (target != default))
                mutablePhase.value = MovePhase.MOVED
            }
            return true
        } finally {
            mutablePhase.update { if (it == MovePhase.MOVED) it else MovePhase.STAYING }
        }
    }

    private suspend fun untouched(): Boolean {
        val account = (identity.state.value as? IdentityState.Ready)?.account ?: return true
        rooms.loaded.first { it }
        val devices = identity.chains.held(account)?.activeDevices()?.size ?: 1
        return devices <= 1 && stores.outbox.state.value.joins.isEmpty() && rooms.state.value.rooms.values.all { it.aloneWith(account) }
    }

    private fun RoomEntry.aloneWith(account: AccountId): Boolean = !joining && broken == null &&
        invites.none { it.usable(env.clock.now()) } && policy?.members.orEmpty().all { it.account == account.bytes }

    private suspend fun probe(target: String) {
        val http = buildHttp(target, userAgent, TokenCache(env.clock))
        try {
            val calls = http.newBuilder().callTimeout(PROBE_TIMEOUT.toJavaDuration()).build()
            val health = GrpcClient.Builder().callFactory(calls).baseUrl(target).build().create(HealthServiceClient::class)
            val reply = catchNonCancel({ throw ClientError.Offline }) { health.Check().execute(CheckRequest()) }
            if (reply.status != CheckResponse.Status.STATUS_SERVING) throw ClientError.Offline
        } finally {
            shutDown(env.dispatchers.io, http)
        }
    }

    private suspend fun keepAccountName() {
        val name = accountName()
        if (name.isNotEmpty()) stores.config.edit { it.copy(generated_name = name, chosen_name = "") }
    }

    // Best effort: the old server may be down, and an account left there holds nothing anyone else reads.
    private suspend fun drop() {
        if (identity.state.value !is IdentityState.Ready) return
        delivery.close()
        identity.close()
        withTimeoutOrNull(DROP_TIMEOUT) {
            catchNonCancel({ e -> env.log.info("server_old_account_left", cause = e) }) {
                rooms.leaveAll(guard = null)
                identity.closeAccount()
            }
        }
    }

    private suspend fun save(choice: ServerChoice) = withContext(env.dispatchers.io) { stores.server.save(ServerChoice.ADAPTER.encode(choice)) }
}
