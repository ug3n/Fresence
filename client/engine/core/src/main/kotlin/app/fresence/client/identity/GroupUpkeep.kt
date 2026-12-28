package app.fresence.client.identity

import app.fresence.client.crypto.Committed
import app.fresence.client.crypto.MlsCrypto
import app.fresence.client.crypto.sha256
import app.fresence.client.crypto.wireOf
import app.fresence.client.rpc.LimitOwner
import app.fresence.client.rpc.LimitPasses
import app.fresence.client.rpc.RefusedWrites
import app.fresence.client.rpc.Session
import app.fresence.client.rpc.clears
import app.fresence.client.rpc.limitKind
import app.fresence.client.runtime.CoreClock
import app.fresence.client.runtime.Logger
import app.fresence.client.runtime.Pace
import app.fresence.client.store.RowWrite
import app.fresence.mls.CommitIntent
import app.fresence.mls.Leaf
import app.fresence.model.AccountId
import app.fresence.model.ClientError
import app.fresence.model.DeviceId
import app.fresence.model.wire
import fresence.errors.v1.ErrorReason
import fresence.identity.v1.AccountServiceClient
import fresence.identity.v1.ClaimKeyPackagesRequest
import fresence.identity.v1.DeleteStaleKeyPackagesRequest
import fresence.identity.v1.PublishKeyPackagesRequest
import fresence.rooms.v1.DeviceRef
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import okio.ByteString
import okio.ByteString.Companion.toByteString
import kotlin.time.Duration.Companion.days

private const val INITIAL_KEY_PACKAGES = 64
private const val MIN_KEY_PACKAGES = 32
private val REASON_KEY_PACKAGE_QUOTA = ErrorReason.ERROR_REASON_KEY_PACKAGE_QUOTA.wire
private val REASON_MALFORMED = ErrorReason.ERROR_REASON_MALFORMED.wire
internal const val REASON_COMMIT_REFUSED = "room_commit_refused"
private val KEY_PACKAGE_REPLACE_AFTER = 30.days

class Addressed(val device: DeviceId, val account: ByteArray, val keyPackageRef: ByteArray)

// The commit of a group goes to the DS here. stage gives the rows that persist the request in the write that makes the
// commit; send posts that stored request and may run again until the log shows the commit. True: the DS has it. False: the
// DS refused it as stale (epoch_moved) and the caller clears the pending commit in the crate with unstage rows, one write.
// A refusal that building again cannot pass is thrown; sendOrClear is how a caller handles all three.
interface CommitTransport {
    fun stage(groupId: ByteArray, welcomeFor: List<Addressed>, removed: List<DeviceRef>): (Committed) -> List<RowWrite>

    suspend fun send(groupId: ByteArray): Boolean

    fun unstage(groupId: ByteArray): List<RowWrite>
}

// A rate limit keeps the commit staged, and the next pass sends it again.
internal fun ClientError.waitsOut(): Boolean = this is ClientError.Limit && clears() && limitKind()?.passes == LimitPasses.AfterWait

// Any other limit drops it, or it would stop every later commit of the group, a removal included; so does a malformed
// one, which is a Welcome to a device revoked since its KeyPackage was claimed. The DS stored nothing of either, and a
// commit the readers' rules refuse never reached it.
internal fun ClientError.dropsCommit(): Boolean =
    !waitsOut() && (limitKind() != null || this is ClientError.Failed && reason in setOf(REASON_MALFORMED, REASON_COMMIT_REFUSED))

// False: stale, and the caller builds the commit again.
internal suspend fun CommitTransport.sendOrClear(crypto: MlsCrypto, group: ByteArray): Boolean {
    val sent = try {
        send(group)
    } catch (e: ClientError) {
        if (e.dropsCommit()) crypto.clearPendingCommit(group, unstage(group))
        throw e
    }
    if (!sent) crypto.clearPendingCommit(group, unstage(group))
    return sent
}

// A commit an earlier call staged and the DS now drops is not the failure of the call that found it.
internal suspend fun CommitTransport.sendStaged(crypto: MlsCrypto, group: ByteArray, log: Logger) {
    try {
        sendOrClear(crypto, group)
    } catch (e: ClientError) {
        if (!e.dropsCommit()) throw e
        log.info("rooms_staged_commit_dropped", cause = e)
    }
}

interface AccountGroupHost : CommitTransport {
    suspend fun committing(group: ByteArray, block: suspend () -> Unit)

    fun heldRow(group: ByteArray): RowWrite
}

class KeyPackageUpkeep(private val crypto: MlsCrypto, private val accounts: AccountServiceClient, private val session: Session, private val clock: CoreClock) {
    // A device publishes 64 when its key becomes active and keeps at least 32 published while online. The stock of a resumed
    // setup can be full of packages that came without a last resort, so then the last resort goes alone.
    suspend fun publishInitial() {
        try {
            publish(INITIAL_KEY_PACKAGES, withLastResort = true)
        } catch (e: ClientError.Limit) {
            if (e.reason != REASON_KEY_PACKAGE_QUOTA) throw e
            publish(0, withLastResort = true)
        }
    }

    suspend fun replaceStale() {
        val cutoff = clock.now() - KEY_PACKAGE_REPLACE_AFTER
        val response = session.call {
            accounts.DeleteStaleKeyPackages().execute(DeleteStaleKeyPackagesRequest(created_before = wireOf(cutoff)))
        }
        if (response.deleted > 0) publish(response.deleted, withLastResort = true)
    }

    suspend fun topUp(): Int {
        replaceStale()
        val stock = try {
            publish(1)
        } catch (e: ClientError.Limit) {
            return INITIAL_KEY_PACKAGES
        }
        return if (stock >= MIN_KEY_PACKAGES) stock else publish(INITIAL_KEY_PACKAGES - stock)
    }

    private suspend fun publish(count: Int, withLastResort: Boolean = false): Int {
        val made = crypto.keyPackages(count)
        val lastResort = if (withLastResort) crypto.lastResortKeyPackage().toByteString() else ByteString.EMPTY
        val response = session.call {
            accounts.PublishKeyPackages().execute(
                PublishKeyPackagesRequest(key_packages = made.map { it.toByteString() }, last_resort_key_package = lastResort),
            )
        }
        return response.stock
    }
}

class Claimed(val device: DeviceId, val keyPackage: ByteArray, val leaf: Leaf)

private data class HeldAdd(val device: DeviceId, val group: ByteString?)

// Own devices missing from a group are added from claimed KeyPackages, and leaves of revoked keys or closed accounts are
// removed, in any group this device holds. Every claimed KeyPackage is checked against the requested device before use.
class GroupUpkeep(
    private val crypto: MlsCrypto,
    private val accounts: AccountServiceClient,
    private val session: Session,
    private val chains: HeldChains,
    private val expected: ExpectedIdentity,
    private val transport: CommitTransport,
    private val account: AccountId,
    private val self: DeviceId,
    pace: Pace,
) {
    // A refused add would claim one more KeyPackage of the device on every pass, so the device waits before the claim.
    private val refusedAdds = RefusedWrites<HeldAdd>(pace)

    private val expiredHolds = MutableStateFlow(0)
    val holdsExpired: StateFlow<Int> = expiredHolds.asStateFlow()

    // refusedAdds hands each expiry to one consumer, so whoever else skipped an add follows holdsExpired.
    suspend fun wakeWhenDue(wake: () -> Unit) = refusedAdds.wakeWhenDue {
        expiredHolds.update { it + 1 }
        wake()
    }

    suspend fun claim(groupId: ByteArray, target: AccountId, devices: List<DeviceId>): List<Claimed> {
        val wanted = devices.filterNot { held(groupId, it) }
        if (wanted.isEmpty()) return emptyList()
        val response = session.call {
            accounts.ClaimKeyPackages().execute(ClaimKeyPackagesRequest(account_id = target.bytes, device_ids = wanted.map { it.bytes }))
        }
        return response.key_packages.mapNotNull { served ->
            val requested = DeviceId(served.device_id)
            val leaf = crypto.keyPackageLeaf(served.key_package.toByteArray())
            val verdict = expected.resolve(target) { fresh -> expected.claimed(target, requested, leaf, fresh) }
            if (requested in wanted && verdict == Check.HOLDS) Claimed(requested, served.key_package.toByteArray(), leaf) else null
        }
    }

    // Returns how many devices the commit added; an adder that lost the epoch race finds the leaf there on the next pass.
    suspend fun missingOwnDevices(groupId: ByteArray): List<Claimed> {
        if (!crypto.held(groupId) || crypto.commitTag(groupId) != null) return emptyList()
        val chain = chains.held(account) ?: return emptyList()
        if (chain.gone || chains.forked(account)) return emptyList()
        val present = crypto.members(groupId).map { it.key.toByteString() }.toSet()
        val missing = chain.activeDevices().map { DeviceId(it.sign_key) }.filter { it != self && it.bytes !in present }
        return claim(groupId, account, missing)
    }

    // Only for groups without a policy extension; a room commit goes through Rooms, the one builder of its policy.
    suspend fun addMissingOwnDevices(groupId: ByteArray): Int {
        val claimed = missingOwnDevices(groupId)
        if (claimed.isEmpty()) return 0
        return aloneOnRefusal(claimed) { add(groupId, it) }
    }

    // A refusal does not name the device, so after one each goes alone. One commit is accepted per call.
    suspend fun <T> aloneOnRefusal(claimed: List<Claimed>, add: suspend (List<Claimed>) -> T): T {
        val batches = if (claimed.size > 1) listOf(claimed) + claimed.map { listOf(it) } else listOf(claimed)
        var refusal: ClientError? = null
        for (batch in batches) {
            try {
                return add(batch)
            } catch (e: ClientError) {
                if (!e.dropsCommit()) throw e
                refusal = e
            }
        }
        throw checkNotNull(refusal)
    }

    private suspend fun add(groupId: ByteArray, claimed: List<Claimed>): Int {
        val addressed = claimed.map { Addressed(it.device, account.bytes.toByteArray(), sha256(it.keyPackage)) }
        val accepted = adding(groupId, claimed) { commitAndSend(groupId, add = claimed.map { it.keyPackage }, welcomeFor = addressed) }
        return if (accepted) claimed.size else 0
    }

    // send posts a commit that adds the claimed devices and is false when the DS refused it as stale.
    suspend fun adding(groupId: ByteArray, claimed: List<Claimed>, send: suspend () -> Boolean): Boolean {
        val accepted = try {
            send()
        } catch (e: ClientError) {
            if (e.dropsCommit()) claimed.singleOrNull()?.let { hold(groupId, it.device, e) }
            throw e
        }
        if (accepted) claimed.forEach { release(groupId, it.device) }
        return accepted
    }

    // A limit on Welcomes to the device follows it into every group; other refusals hold it only in this one.
    private fun hold(groupId: ByteArray, device: DeviceId, refusal: ClientError) {
        val group = groupId.toByteString().takeIf { refusal.limitKind()?.owner != LimitOwner.Recipient }
        refusedAdds.refuse(HeldAdd(device, group), Unit, refusal)
    }

    private fun held(groupId: ByteArray, device: DeviceId): Boolean =
        refusedAdds.holds(HeldAdd(device, null), Unit) || refusedAdds.holds(HeldAdd(device, groupId.toByteString()), Unit)

    private fun release(groupId: ByteArray, device: DeviceId) {
        refusedAdds.accepted(HeldAdd(device, null))
        refusedAdds.accepted(HeldAdd(device, groupId.toByteString()))
    }

    // A commit of nothing but the path, for groups without a policy extension; a room renews through Rooms.
    suspend fun renewLeaf(groupId: ByteArray) {
        if (!crypto.held(groupId) || crypto.commitTag(groupId) != null) return
        commitAndSend(groupId)
    }

    // Revoked keys and closed accounts leave on sight, on the chain notice or the next connect.
    suspend fun removeRevokedLeaves(groupId: ByteArray): Int {
        if (!crypto.held(groupId) || crypto.commitTag(groupId) != null) return 0
        val own = crypto.ownLeaf(groupId)
        val gone = crypto.members(groupId).filter { it.index != own && leftTheChain(it) }
        if (gone.isEmpty()) return 0
        return if (commitAndSend(groupId, remove = gone)) gone.size else 0
    }

    fun isOtherOwnDevice(device: DeviceId): Boolean = device != self && chains.held(account)?.activeDevices().orEmpty().any { it.sign_key == device.bytes }

    suspend fun holdsLeafOf(groupId: ByteArray, device: DeviceId): Boolean = leavesOf(groupId, device).isNotEmpty()

    // False: the DS refused the commit as stale and the leaf is still there.
    suspend fun removeLeafOf(groupId: ByteArray, device: DeviceId): Boolean {
        // The person asked to reconnect it, so the add that follows is tried now.
        release(groupId, device)
        val leaves = leavesOf(groupId, device)
        return leaves.isEmpty() || commitAndSend(groupId, remove = leaves)
    }

    private suspend fun leavesOf(groupId: ByteArray, device: DeviceId): List<Leaf> =
        crypto.members(groupId).filter { it.account.toByteString() == account.bytes && it.key.toByteString() == device.bytes }

    private suspend fun commitAndSend(
        groupId: ByteArray,
        add: List<ByteArray> = emptyList(),
        remove: List<Leaf> = emptyList(),
        welcomeFor: List<Addressed> = emptyList(),
    ): Boolean {
        val removed = remove.map { DeviceRef(it.account.toByteString(), it.key.toByteString()) }
        val intent = CommitIntent(add = add, remove = remove.map { it.index }, extensions = null, updatePath = true)
        crypto.commit(groupId, intent, rows = transport.stage(groupId, welcomeFor, removed))
        return transport.sendOrClear(crypto, groupId)
    }

    fun leftTheChain(leaf: Leaf): Boolean = IdentityLeafFacts(expected, chains, false).gone(leaf) == Check.HOLDS
}
