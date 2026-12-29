package app.fresence.client.identity

import app.fresence.client.crypto.Argon2id
import app.fresence.client.crypto.ChainState
import app.fresence.client.crypto.MlsCrypto
import app.fresence.client.crypto.RefusalNames
import app.fresence.client.crypto.SigningKey
import app.fresence.client.crypto.accountIdOf
import app.fresence.client.crypto.deviceId
import app.fresence.client.crypto.linkHash
import app.fresence.client.crypto.sha256
import app.fresence.client.crypto.signLink
import app.fresence.client.crypto.signingKey
import app.fresence.client.rpc.LimitPasses
import app.fresence.client.rpc.Session
import app.fresence.client.rpc.isIoOutcome
import app.fresence.client.rpc.limitKind
import app.fresence.client.rpc.provesNotStored
import app.fresence.client.rpc.retryConflicts
import app.fresence.client.runtime.Backoff
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.RandomSource
import app.fresence.client.runtime.Reconnect
import app.fresence.client.runtime.Serial
import app.fresence.client.runtime.ServerClock
import app.fresence.client.runtime.UNREACHABLE_CAP
import app.fresence.client.runtime.catchNonCancel
import app.fresence.client.runtime.confirmed
import app.fresence.client.store.KeyStore
import app.fresence.client.store.SyncStore
import app.fresence.mls.GroupExtension
import app.fresence.model.AccountId
import app.fresence.model.ClientError
import app.fresence.model.DeviceId
import app.fresence.model.GoneReason
import app.fresence.model.REASON_PROVISION_EXPIRED
import app.fresence.model.REASON_PROVISION_WRONG_SIDE
import app.fresence.model.wire
import fresence.errors.v1.ErrorReason
import fresence.identity.v1.AccountServiceClient
import fresence.identity.v1.AddDevice
import fresence.identity.v1.AppendLinkRequest
import fresence.identity.v1.Close
import fresence.identity.v1.Device
import fresence.identity.v1.Genesis
import fresence.identity.v1.GetChainRequest
import fresence.identity.v1.Link
import fresence.identity.v1.RevokeDevice
import fresence.identity.v1.SignedLink
import fresence.local.v1.AccountSetup
import fresence.local.v1.Keys
import fresence.rooms.v1.CreateGroupRequest
import fresence.rooms.v1.RoomServiceClient
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okio.ByteString
import okio.ByteString.Companion.toByteString
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private const val MAX_ACTIVE_DEVICES = 10
private val REASON_GROUP_EXISTS = ErrorReason.ERROR_REASON_GROUP_EXISTS.wire
private val ACTIVATION_WINDOW = 5.minutes
private val SETTLE_WINDOW = 30.seconds
private val UPKEEP_FIRST = 1.seconds
private val UPKEEP_CAP = 1.minutes
private val REFUSED_CAP = 5.minutes

// The extension kind of fresence_group, shared with client/rooms.
const val GROUP_EXTENSION_KIND: UShort = 0xF2E0u
const val GROUP_KIND_ROOM: Byte = 0
const val GROUP_KIND_ACCOUNT: Byte = 1

private val ACCOUNT_GROUP_PREFIX = "fresence/account-group".encodeToByteArray()

// Reasons that depend on this device alone, so a sibling that still holds the group can repair it; any other reason is a
// rule every honest device applies the same way.
private val DEVICE_LOCAL_REASONS = setOf("behind_log", "state_unreadable", "commit_unprocessable", "stalled_no_progress")

// The server recomputes this id to recognise the account group, so the derivation is part of the protocol.
fun accountGroupId(account: AccountId): ByteArray = sha256(ACCOUNT_GROUP_PREFIX + account.bytes.toByteArray())

fun accountGroupExtension(account: AccountId): GroupExtension = GroupExtension(
    GROUP_EXTENSION_KIND,
    byteArrayOf(GROUP_KIND_ACCOUNT) + account.bytes.toByteArray(),
)

internal class JoinRequest(val code: ProvisionCode, val key: SigningKey)

// The account lifecycle of this device: genesis, pairing in both directions, revocation, close, and the upkeep of its MLS
// side (account group, KeyPackages, missing own leaves, revoked leaves). Account data rides on application messages of the
// account group and is not held here.
class Identity(
    private val env: CoreEnv,
    private val accounts: AccountServiceClient,
    private val rooms: RoomServiceClient,
    private val session: Session,
    private val keys: KeyStore,
    sync: SyncStore,
    private val random: RandomSource,
    private val origin: String,
    private val openCrypto: (AccountId, SigningKey) -> MlsCrypto,
    private val host: AccountGroupHost,
    private val argon2: Argon2id,
    private val reconnect: Reconnect,
    serverClock: ServerClock,
    private val removed: GoneReason?,
) {
    val chains = HeldChains(env, sync, ::fetchChain)
    val expected = ExpectedIdentity(chains)

    private val mutableState = MutableStateFlow(initial())
    val state: StateFlow<IdentityState> = mutableState.asStateFlow()

    private val provisioning = Provisioning(accounts, session, random, serverClock, origin, env.linkPoll, ::appendAddDevice, env::confirmed)
    private val bound = MutableStateFlow<Bound?>(null)
    private var watch: Job? = null
    private val forming = Serial()
    private val upkeepDue = Channel<Unit>(Channel.CONFLATED)
    private val linked = Channel<DeviceId>(Channel.UNLIMITED)

    private class Bound(val crypto: MlsCrypto, val keyPackages: KeyPackageUpkeep, val upkeep: GroupUpkeep)

    val crypto: MlsCrypto get() = checkNotNull(bound.value) { "no account on this device" }.crypto

    val upkeep: GroupUpkeep get() = checkNotNull(bound.value) { "no account on this device" }.upkeep

    @OptIn(ExperimentalCoroutinesApi::class)
    val reloads: Flow<Int> = bound.filterNotNull().flatMapLatest { it.crypto.reloads }

    @OptIn(ExperimentalCoroutinesApi::class)
    val holdsExpired: Flow<Int> = bound.filterNotNull().flatMapLatest { it.upkeep.holdsExpired }.filter { it > 0 }

    // Returns after one try at bringing the chain, the account group and KeyPackages in order; a failed one is run again.
    suspend fun start() {
        val account = (mutableState.value as? IdentityState.Ready)?.account ?: return
        bind(account, keys.signingKey())
        watchChain(account)
        if (!triedUpkeep(account)) upkeepDue.trySend(Unit)
    }

    fun close() {
        watch?.cancel()
    }

    // Set while the account this device created is not set up to the end; a kill can leave it so after any step.
    val unfinishedSetup: AccountSetup? get() = keys.state.value.unfinished_setup

    // Called again after a failure, it goes on with the account keys.pb already holds.
    suspend fun createAccount(name: String): AccountId = forming.run("create_account") {
        beginAccountAttempt()
        if (unfinishedSetup == null) register(name) else keys.edit { it.copy(unfinished_setup = AccountSetup(name = name)) }
        val account = AccountId(keys.state.value.account_id)
        val key = keys.signingKey()
        chains.refresh(account)
        bind(account, key)
        finishSetup()
        enter(account, key)
        account
    }

    // The account group and the first KeyPackages of a created account; what an earlier try did is passed over.
    suspend fun finishSetup() {
        val account = AccountId(keys.state.value.account_id)
        val held = checkNotNull(bound.value)
        val group = accountGroupId(account)
        host.committing(group) {
            if (held.crypto.cursor(group) == null) {
                registerAccountGroup(group)
                held.crypto.createGroup(group, listOf(accountGroupExtension(account)), listOf(host.heldRow(group)))
            }
        }
        held.keyPackages.publishInitial()
    }

    suspend fun setupDone() {
        keys.edit { it.copy(unfinished_setup = null) }
    }

    private suspend fun register(name: String) {
        val key = SigningKey.generate(random)
        val genesis = signLink(Link(genesis = Genesis(device = Device(sign_key = key.publicKey))), key)
        val account = accountIdOf(genesis)
        val response = session.callPublic { accounts.createAccountWithProof(genesis, argon2, env.dispatchers.default) }
        if (AccountId(response.account_id) != account) throw ClientError.Failed("account_id_mismatch")
        keys.edit { Keys(server = origin, account_id = account.bytes, device_seed = key.seed.toByteString(), unfinished_setup = AccountSetup(name = name)) }
    }

    // The server reserves the id of an account group for its account, so one that exists is an earlier try of this one.
    private suspend fun registerAccountGroup(group: ByteArray) {
        try {
            session.call { rooms.CreateGroup().execute(CreateGroupRequest(group_id = group.toByteString())) }
        } catch (e: ClientError.Failed) {
            if (e.reason != REASON_GROUP_EXISTS) throw e
        }
    }

    // A new device shows its QR: its key is stored before the code is shown and the account is learnt from the Offer.
    suspend fun showNewDeviceCode(): Shown {
        // pairingKey writes keys.pb, which an account being formed is writing too.
        val key = forming.run("pairing_key") {
            beginAccountAttempt()
            pairingKey()
        }
        return provisioning.showNew(key.publicKey)
    }

    internal suspend fun awaitOffer(shown: Shown): Offer = provisioning.awaitOffer(shown)

    suspend fun withdrawCode(code: ProvisionCode) = provisioning.withdraw(code)

    // An Offer means the other device confirmed the code, so from here the pairing runs to its end. A device that made an
    // account of its own meanwhile keeps it and withdraws the code: false.
    internal suspend fun acceptOffer(shown: Shown, offer: Offer, joined: suspend () -> Unit): Boolean = forming.run("accept_offer") {
        val key = keys.signingKey()
        val shownKey = mutableState.value is IdentityState.NoAccount && key.publicKey == shown.code.subject
        // The server keeps a key to the first account that took it, so another account needs a code with a fresh one.
        val taken = keys.state.value.account_id.let { it.size != 0 && it != offer.account }
        val free = shownKey && !taken
        if (free) {
            provisioning.join(shown, offer, key) { account ->
                activateAfterAddition(account, key)
                joined()
            }
        } else {
            if (shownKey) freshKey()
            withdrawCode(shown.code)
            if (shownKey) throw ClientError.Failed("device_taken")
        }
        free
    }

    suspend fun showAccountCode(): Shown = provisioning.showLive(ready().account)

    internal suspend fun awaitJoin(shown: Shown): Join = provisioning.awaitJoin(shown)

    suspend fun watchCode(shown: Shown): Nothing = provisioning.watch(shown.code)

    internal suspend fun admit(shown: Shown, join: Join, onReady: suspend () -> Unit, staying: Staying) =
        provisioning.admit(shown.code, shown.key, join, onReady, staying)

    internal fun scannedAccountCode(text: String): ProvisionCode {
        val code = parseProvisionCode(text)
        if (code.shownBy != Side.LIVE) throw ClientError.InvalidCode(REASON_PROVISION_WRONG_SIDE)
        if (code.server != origin) throw ClientError.InvalidCode("other_server")
        val own = (state.value as? IdentityState.Ready)?.account?.bytes
        if (code.subject == own) throw ClientError.Failed(ErrorReason.ERROR_REASON_ACCOUNT_EXISTS.wire)
        return code
    }

    suspend fun refuseSpentCode(code: ProvisionCode) = provisioning.refuseSpent(code)

    internal suspend fun requestJoin(text: String, posting: () -> Unit): JoinRequest {
        val code = scannedAccountCode(text)
        val key = forming.run("join_key") {
            beginAccountAttempt()
            joinKey(AccountId(code.subject))
        }
        provisioning.sendJoin(code, key, posting)
        return JoinRequest(code, key)
    }

    internal suspend fun completeJoin(request: JoinRequest, admitted: () -> Unit, joined: suspend () -> Unit) {
        val account = AccountId(request.code.subject)
        val device = DeviceId(request.key.publicKey)
        withTimeoutOrNull(PROVISION_WINDOW) {
            while (true) {
                chains.refresh(account)
                if (chains.held(account)?.isActive(device) == true) break
                try {
                    provisioning.refuseWithdrawn(request.code)
                } catch (e: ClientError) {
                    if (e != ClientError.Offline) throw e
                }
                delay(env.linkPoll)
            }
        } ?: throw ClientError.InvalidCode(REASON_PROVISION_EXPIRED)
        admitted()
        forming.run("join_by_code") {
            if (mutableState.value !is IdentityState.NoAccount || keys.signingKey().publicKey != request.key.publicKey) {
                provisioning.withdraw(request.code)
                throw ClientError.Failed(ErrorReason.ERROR_REASON_ACCOUNT_EXISTS.wire)
            }
            keys.edit { it.copy(account_id = account.bytes) }
            val held = bind(account, request.key)
            throughOffline(env.linkPoll) { held.keyPackages.publishInitial() }
            enter(account, request.key)
            joined()
            catchNonCancel({ e -> env.log.info("join_ready_not_sent", cause = e) }) {
                throughOffline(env.linkPoll) { provisioning.reportReady(request.code, request.key) }
            }
        }
    }

    // A live device scans the QR of a new device; returns after the new device reported Ready and onReady added its leaves.
    suspend fun addByNewCode(text: String, staying: Staying, onReady: suspend () -> Unit) {
        val code = parseProvisionCode(text)
        if (code.shownBy != Side.NEW) throw ClientError.InvalidCode(REASON_PROVISION_WRONG_SIDE)
        if (code.server != origin) throw ClientError.InvalidCode("other_server")
        provisioning.scanNew(code, ready().account, onReady, staying)
    }

    // A linked device publishes its KeyPackages after the append and nothing announces them, so a group that lacks its leaf
    // is tended again until it has one.
    suspend fun placeLinkedDevices(rooms: () -> Collection<ByteString>, tend: suspend (ByteString) -> Unit): Unit = coroutineScope {
        for (device in linked) launch { placeUntilHeld(device, rooms, tend) }
    }

    private suspend fun placeUntilHeld(device: DeviceId, rooms: () -> Collection<ByteString>, tend: suspend (ByteString) -> Unit) {
        val backoff = Backoff(UPKEEP_FIRST, REFUSED_CAP)
        while (true) {
            val since = reconnect.count.value
            val account = (mutableState.value as? IdentityState.Ready)?.account ?: return
            if (chains.held(account)?.revoked(device) == true) return
            val placed = catchNonCancel({ e -> unplaced(e) }) {
                if (chains.held(account)?.isActive(device) != true) chains.refresh(account)
                val groups = rooms() + accountGroupId(account).toByteString()
                val had = groups.map { group ->
                    catchNonCancel({ e -> unplaced(e) }) {
                        val lacking = lacks(group, device)
                        if (lacking) tend(group)
                        !lacking
                    }
                }
                had.all { it } && chains.held(account)?.isActive(device) == true
            }
            if (placed == true) return
            reconnect.backOff(backoff, since)
        }
    }

    private suspend fun lacks(group: ByteString, device: DeviceId): Boolean {
        val id = group.toByteArray()
        return crypto.held(id) && crypto.members(id).none { it.key.toByteString() == device.bytes }
    }

    private fun unplaced(e: Throwable?): Boolean {
        env.log.info("identity_linked_device_unplaced", cause = e)
        return false
    }

    suspend fun revoke(device: DeviceId) {
        appendOwn(leaving = device == keys.deviceId()) { seq, prev -> Link(seq = seq, prev = prev, revoke_device = RevokeDevice(device_id = device.bytes)) }
    }

    suspend fun closeAccount(beforeEachTry: suspend () -> Unit = {}) {
        appendOwn(leaving = true, beforeEachTry) { seq, prev -> Link(seq = seq, prev = prev, close = Close()) }
    }

    // A refusal is an answer too.
    suspend fun serverAnswers(): Boolean {
        val account = ready().account
        return try {
            chains.refresh(account) != ChainOutcome.NO_ANSWER
        } catch (e: ClientError) {
            e != ClientError.Offline
        }
    }

    suspend fun chain(account: AccountId): ChainState? {
        chains.refresh(account)
        return chains.held(account)
    }

    // Reads whether the account group is broken on this device and whether any own device could repair it.
    suspend fun refreshAccountSync() {
        val ready = mutableState.value as? IdentityState.Ready ?: return
        val held = bound.value ?: return
        val reason = held.crypto.broken(accountGroupId(ready.account))
        val sync = if (reason == null) {
            AccountSync.Working
        } else {
            val name = RefusalNames.of(reason)
            val alone = (chains.held(ready.account)?.activeDevices()?.size ?: 1) <= 1
            AccountSync.Broken(name, pairNewAccount = alone || name !in DEVICE_LOCAL_REASONS)
        }
        mutableState.update { if (it is IdentityState.Ready && it.account == ready.account) it.copy(sync = sync) else it }
    }

    // Own devices missing from the account group are added, revoked leaves removed, and the KeyPackage stock topped up.
    suspend fun connect() {
        val ready = mutableState.value as? IdentityState.Ready ?: return
        val held = bound.value ?: return
        val group = accountGroupId(ready.account)
        held.keyPackages.topUp()
        host.committing(group) {
            held.upkeep.removeRevokedLeaves(group)
            addOwnDevices(held.upkeep, group)
        }
        refreshAccountSync()
    }

    // A refused add waits out its own hold, and the rest of the pass is not its business. A rate limit keeps the commit
    // staged or claimed nothing, and the upkeep runs again.
    private suspend fun addOwnDevices(upkeep: GroupUpkeep, group: ByteArray) {
        try {
            upkeep.addMissingOwnDevices(group)
        } catch (e: ClientError) {
            if (!e.dropsCommit() || e.limitKind()?.passes == LimitPasses.AfterWait) throw e
            env.log.info("identity_add_refused", cause = e)
        }
    }

    private suspend fun appendAddDevice(deviceKey: ByteString, coSig: ByteString) {
        val account = ready().account
        if (!verifiesCoSig(account, deviceKey, coSig)) throw ClientError.InvalidCode(ErrorReason.ERROR_REASON_CO_SIG.wire)
        retryConflicts { attempt ->
            if (attempt > 0 && chains.refresh(account) == ChainOutcome.NO_ANSWER) throw ClientError.Offline
            val chain = checkNotNull(chains.held(account))
            // A repeat after a lost answer finds its own link already there.
            if (chain.isActive(DeviceId(deviceKey))) return@retryConflicts
            if (chain.activeCount >= MAX_ACTIVE_DEVICES) throw ClientError.Failed("device_limit")
            val (seq, head) = chain.head()
            append(account, Link(seq = seq + 1, prev = head, add_device = AddDevice(device = Device(sign_key = deviceKey), co_sig = coSig)))
        }
        linked.trySend(DeviceId(deviceKey))
    }

    private suspend fun appendOwn(leaving: Boolean, beforeEachTry: suspend () -> Unit = {}, build: (seq: Long, prev: ByteString) -> Link) {
        val account = ready().account
        retryConflicts { attempt ->
            if (attempt > 0) chains.refresh(account)
            beforeEachTry()
            val (seq, head) = checkNotNull(chains.held(account)).head()
            append(account, build(seq + 1, head), leaving)
        }
    }

    // A link that takes this device out of the account is not given up on while its outcome is unknown: the device could
    // only learn of it later from the chain, after it told the user that it failed.
    private suspend fun append(account: AccountId, link: Link, leaving: Boolean = false) {
        val signed = signLink(link, keys.signingKey())
        try {
            send(account, signed)
        } catch (e: ClientError) {
            if (e == ClientError.NotSent) throw ClientError.Offline
            if (e is ClientError.UpgradeRequired) throw e
            if (leaving) {
                sendUntilSettled(account, link.seq, signed, e)
            } else if (!stored(account, link.seq, signed)) {
                throw e
            }
        }
        chains.accept(account, signed)
    }

    private suspend fun send(account: AccountId, link: SignedLink) {
        session.writePublic { accounts.AppendLink().execute(AppendLinkRequest(account_id = account.bytes, signed_link = link)) }
    }

    // A link is bound to its seq and prev, so sending the same bytes again either stores it or gets a refusal.
    private suspend fun sendUntilSettled(account: AccountId, seq: Long, link: SignedLink, failure: ClientError) {
        var last = failure
        val backoff = Backoff(UPKEEP_FIRST, UPKEEP_CAP)
        while (true) {
            val since = reconnect.count.value
            if (chainAnswers(account)) {
                val there = chains.held(account)?.hashAt(seq)
                if (there == linkHash(link.link)) return
                if (there != null || last.provesNotStored()) throw last
            }
            reconnect.backOff(backoff, since)
            try {
                return send(account, link)
            } catch (e: ClientError) {
                if (e is ClientError.UpgradeRequired) throw e
                // An unsent repeat says nothing about the copies sent before it.
                if (e != ClientError.NotSent) last = e
            }
        }
    }

    // Neither a lost answer nor a refusal proves the link was not stored: OkHttp may send a request again and get the
    // refusal of the copy. The chain does.
    private suspend fun stored(account: AccountId, seq: Long, link: SignedLink): Boolean {
        val backoff = Backoff(UPKEEP_FIRST, UPKEEP_CAP)
        env.pace.race(SETTLE_WINDOW) {
            var answered = false
            while (!answered) {
                val since = reconnect.count.value
                answered = chainAnswers(account)
                if (!answered) reconnect.backOff(backoff, since)
            }
        }
        return chains.held(account)?.hashAt(seq) == linkHash(link.link)
    }

    private suspend fun chainAnswers(account: AccountId): Boolean = catchNonCancel({ e ->
        env.log.warn("identity_link_unsettled", cause = e)
        false
    }) { chains.refresh(account) != ChainOutcome.NO_ANSWER }

    // The device reads the chain until its key is active, then publishes its KeyPackages; nothing of an interrupted pairing
    // is resumed, the old device adds the leaves when it connects.
    private suspend fun activateAfterAddition(account: AccountId, key: SigningKey): AccountId {
        val device = DeviceId(key.publicKey)
        val active = withTimeoutOrNull(ACTIVATION_WINDOW) {
            while (true) {
                chains.refresh(account)
                if (chains.held(account)?.isActive(device) == true) break
                delay(env.linkPoll)
            }
            true
        }
        if (active != true) throw ClientError.InvalidCode(REASON_PROVISION_EXPIRED)
        keys.edit { it.copy(account_id = account.bytes) }
        bind(account, key)
        activate(account, key)
        return account
    }

    private suspend fun activate(account: AccountId, key: SigningKey) {
        checkNotNull(bound.value).keyPackages.publishInitial()
        enter(account, key)
    }

    private fun enter(account: AccountId, key: SigningKey) {
        mutableState.value = IdentityState.Ready(account, DeviceId(key.publicKey), emptyMap())
        publishChains()
        watchChain(account)
    }

    private fun bind(account: AccountId, key: SigningKey): Bound {
        val crypto = openCrypto(account, key)
        val self = DeviceId(key.publicKey)
        return Bound(
            crypto,
            KeyPackageUpkeep(crypto, accounts, session, env.clock),
            GroupUpkeep(crypto, accounts, session, chains, expected, host, account, self, env.pace),
        ).also { bound.value = it }
    }

    // The upkeep runs beside the collector: waiting for the server must not hold back a revocation or a close.
    private fun watchChain(account: AccountId) {
        watch?.cancel()
        val upkeep = upkeep
        var upkept = chains.held(account)
        watch = env.scope.launch {
            launch { for (due in upkeepDue) upkeepUntilDone(account) }
            launch { upkeep.wakeWhenDue { upkeepDue.trySend(Unit) } }
            launch { askAgainWhileRefused(account) }
            chains.heads.collect { heads ->
                publishChains()
                if (!goneByChain(account) && heads[account] != upkept) {
                    upkept = heads[account]
                    upkeepDue.trySend(Unit)
                }
            }
        }
    }

    private fun goneByChain(account: AccountId): Boolean {
        val chain = chains.held(account) ?: return false
        val self = DeviceId(keys.signingKey().publicKey)
        when {
            chain.revoked(self) -> setGone(GoneReason.DeviceRevoked)
            chain.closed -> setGone(closeReason(chain, self))
            else -> return false
        }
        return true
    }

    // The server's refusal proves nothing, the signed chain does; a halted session brings no notice that would read it,
    // so until the chain proves it the device reads the chain and signs in again. A new signal of the network cuts the
    // pause but does not restart its growth: a server that signs in and then refuses would be asked without end.
    private suspend fun askAgainWhileRefused(account: AccountId) {
        val backoff = Backoff(UPKEEP_FIRST, REFUSED_CAP)
        var acceptedAt = env.pace.now()
        while (true) {
            val refusal = session.halted.filterIsInstance<ClientError.Gone>().first()
            env.log.warn("identity_server_refused", "reason" to refusal.why)
            if (env.pace.now() - acceptedAt > REFUSED_CAP) backoff.reset()
            var chainOpenLogged = false
            while (session.halted.value is ClientError.Gone) {
                val since = reconnect.count.value
                val outcome = catchNonCancel({ e ->
                    env.log.warn("identity_refused_chain_unread", cause = e)
                    ChainOutcome.NO_ANSWER
                }) { chains.refresh(account) }
                if (outcome != ChainOutcome.NO_ANSWER) {
                    if (goneByChain(account)) return
                    if (!chainOpenLogged) env.log.warn("identity_refused_chain_open", "reason" to refusal.why, "status" to outcome)
                    chainOpenLogged = true
                }
                reconnect.wait(backoff.next(), since)
                session.signInAgain()
            }
            acceptedAt = env.pace.now()
        }
    }

    private suspend fun upkeepUntilDone(account: AccountId) {
        val backoff = Backoff(UPKEEP_FIRST, UNREACHABLE_CAP)
        while (true) {
            val since = reconnect.count.value
            if (triedUpkeep(account)) return
            reconnect.backOff(backoff, since)
        }
    }

    private suspend fun triedUpkeep(account: AccountId): Boolean = catchNonCancel({ e ->
        if (e.isIoOutcome()) env.log.warn("identity_upkeep_failed", cause = e) else env.log.error("identity_upkeep_failed", cause = e)
        false
    }) {
        chains.refresh(account)
        connect()
        true
    }

    private fun publishChains() {
        mutableState.update { if (it is IdentityState.Ready) it.copy(chains = chains.all()) else it }
    }

    private fun closeReason(chain: ChainState, self: DeviceId): GoneReason =
        if (chain.closedBy == self) GoneReason.AccountDeletedHere else GoneReason.AccountClosed

    private fun setGone(why: GoneReason) {
        mutableState.update { if (it is IdentityState.Ready) IdentityState.Gone(why) else it }
    }

    private suspend fun pairingKey(): SigningKey {
        val stored = unfinishedLinkKey() ?: return freshKey()
        val joined = keys.state.value.account_id
        return if (joined.size == 0 || stillIn(AccountId(joined), stored)) stored else freshKey()
    }

    private suspend fun stillIn(account: AccountId, key: SigningKey): Boolean {
        catchNonCancel({ e -> env.log.info("identity_link_unsettled", cause = e) }) { chains.refresh(account) }
        return chains.held(account)?.let { !it.closed && it.isActive(DeviceId(key.publicKey)) } == true
    }

    // An account that refused a key keeps its co-signature, so a join offers a stored key again only to the account that has it.
    private suspend fun joinKey(account: AccountId): SigningKey {
        val stored = unfinishedLinkKey() ?: return freshKey()
        if (chains.refresh(account) == ChainOutcome.NO_ANSWER) throw ClientError.Offline
        return if (chains.held(account)?.isActive(DeviceId(stored.publicKey)) == true) stored else freshKey()
    }

    private fun unfinishedLinkKey(): SigningKey? =
        keys.state.value.takeIf { it.device_seed.size != 0 && it.server == origin && it.unfinished_setup == null }?.signingKey()

    private suspend fun freshKey(): SigningKey =
        SigningKey.generate(random).also { key -> keys.edit { Keys(server = origin, device_seed = key.seed.toByteString()) } }

    private suspend fun fetchChain(account: AccountId): ChainAnswer = try {
        ChainAnswer.Links(session.callPublic { accounts.GetChain().execute(GetChainRequest(account_id = account.bytes)).links })
    } catch (e: ClientError.NotFound) {
        ChainAnswer.NotFound
    } catch (e: ClientError.Offline) {
        ChainAnswer.NoAnswer
    }

    private fun initial(): IdentityState {
        if (removed != null) return IdentityState.Gone(removed)
        val stored = keys.state.value
        if (stored.account_id.size == 0) return IdentityState.NoAccount
        val account = AccountId(stored.account_id)
        val own = chains.held(account)
        val device = keys.deviceId()
        return when {
            own?.revoked(device) == true -> IdentityState.Gone(GoneReason.DeviceRevoked)
            own?.closed == true -> IdentityState.Gone(closeReason(own, device))
            else -> IdentityState.Ready(account, device, chains.all())
        }
    }

    private fun ready(): IdentityState.Ready = mutableState.value.requireReady()

    private fun beginAccountAttempt() {
        if (mutableState.value !is IdentityState.NoAccount) throw ClientError.Failed(ErrorReason.ERROR_REASON_ACCOUNT_EXISTS.wire)
        session.forgetRefusal()
    }
}
