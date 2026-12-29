package app.fresence.client.crypto

import app.fresence.client.runtime.Backoff
import app.fresence.client.runtime.Pace
import app.fresence.client.runtime.catchNonCancel
import app.fresence.client.store.MlsStore
import app.fresence.client.store.RowWrite
import app.fresence.mls.Changes
import app.fresence.mls.CommitIntent
import app.fresence.mls.DeviceKey
import app.fresence.mls.GroupExtension
import app.fresence.mls.GroupRules
import app.fresence.mls.Leaf
import app.fresence.mls.MlsDevice
import app.fresence.mls.MlsException
import app.fresence.mls.Processed
import app.fresence.mls.ProposalView
import app.fresence.mls.Record
import app.fresence.mls.Refusal
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import okio.ByteString
import okio.ByteString.Companion.toByteString
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private val RELOAD_FIRST = 1.seconds
private val RELOAD_CAP = 1.minutes

class Committed(val commit: ByteArray, val welcome: ByteArray?, val epoch: Long)

class GroupView(val epoch: Long, val members: List<Leaf>, val extensions: List<GroupExtension>, val ownLeaf: UInt, val proposals: List<ProposalView>)

// Empty lists for a group the device does not hold.
class Standing(val broken: Refusal?, val members: List<Leaf>, val extensions: List<GroupExtension>)

// `sends` counts the application messages of this device in the epoch, this one included when it is one.
class Outgoing(val wire: ByteArray, val epoch: Long, val sends: Long)

class MlsStateLost(cause: Throwable) : IllegalStateException("MLS state write failed and the device is not loaded from disk again yet", cause)

class SigningDeviceKey(private val key: SigningKey) : DeviceKey {
    override fun publicKey(): ByteArray = key.publicKey.toByteArray()

    override fun sign(payload: ByteArray): ByteArray = key.sign(payload)
}

// The only holder of the MlsDevice. A call that yields network bytes writes its Changes to the store and
// returns the bytes after that: sending bytes whose Changes were not written cannot be expressed here.
// A failed write leaves memory ahead of disk, so the next call drops the device and loads it from disk again;
// loads are spaced by a backoff that only a successful write resets.
class MlsCrypto private constructor(
    private val load: (List<Record>) -> MlsDevice,
    records: List<Record>,
    private val store: MlsStore,
    private val io: CoroutineDispatcher,
    private val pace: Pace,
) {
    private val disk = io.limitedParallelism(1)
    private var device = load(records)
    private var stored = records.isNotEmpty()
    private var lost: Throwable? = null
    private val standings = HashMap<ByteString, Standing>()
    private val reloadBackoff = Backoff(RELOAD_FIRST, RELOAD_CAP)
    private var reloadNotBefore = Duration.ZERO
    private val mutableReloads = MutableStateFlow(0)

    val reloads: StateFlow<Int> = mutableReloads.asStateFlow()

    suspend fun keyPackages(count: Int): List<ByteArray> = durable(null) {
        val made = device.keyPackages(count.toUInt())
        made.changes to made.keyPackages
    }

    suspend fun lastResortKeyPackage(): ByteArray = durable(null) {
        val made = device.lastResortKeyPackage()
        made.changes to made.keyPackages.single()
    }

    suspend fun createGroup(groupId: ByteArray, extensions: List<GroupExtension> = emptyList(), rows: List<RowWrite> = emptyList()) =
        durable(groupId, { _: Unit -> rows }) {
            device.createGroup(groupId, extensions)
            device.takeChanges() to Unit
        }

    suspend fun deleteGroup(groupId: ByteArray, reason: Refusal? = null, rows: List<RowWrite> = emptyList()) = durable(groupId, { _: Unit -> rows }) {
        device.deleteGroup(groupId, reason)
        device.takeChanges() to Unit
    }

    suspend fun skip(groupId: ByteArray, seq: Long) = durable(groupId) {
        device.skip(groupId, seq.toULong())
        device.takeChanges() to Unit
    }

    suspend fun commit(
        groupId: ByteArray,
        intent: CommitIntent,
        tag: ByteArray = ByteArray(0),
        rules: GroupRules? = null,
        rows: (Committed) -> List<RowWrite> = {
            emptyList()
        },
    ): Committed = durable(groupId, rows) {
        val made = device.commit(groupId, intent, tag, rules)
        made.changes to Committed(made.commit, made.welcome, device.epoch(groupId).toLong())
    }

    suspend fun clearPendingCommit(groupId: ByteArray, rows: List<RowWrite> = emptyList()) = durable(groupId, { _: Unit -> rows }) {
        device.clearPendingCommit(groupId)
        device.takeChanges() to Unit
    }

    suspend fun send(groupId: ByteArray, plaintext: ByteArray, supersedes: ByteArray? = null, rows: (Outgoing) -> List<RowWrite> = { emptyList() }): Outgoing =
        durable(groupId, rows) {
            val sent = device.send(groupId, plaintext, supersedes)
            sent.changes to Outgoing(sent.wire, sent.epoch.toLong(), device.epochSends(groupId).toLong())
        }

    suspend fun proposeLeave(groupId: ByteArray): Outgoing = durable(groupId) {
        val sent = device.proposeLeave(groupId)
        sent.changes to Outgoing(sent.wire, sent.epoch.toLong(), device.epochSends(groupId).toLong())
    }

    suspend fun resendable(groupId: ByteArray, wire: ByteArray, sends: Long): Boolean = read { device.resendable(groupId, wire, sends.toULong()) }

    suspend fun holdsSent(groupId: ByteArray, wire: ByteArray): Boolean = read { device.holdsSent(groupId, wire) }

    // `wire` is read on the MLS thread, so the record and the rows go for the send that is held by then.
    suspend fun discard(groupId: ByteArray, rows: List<RowWrite>, wire: () -> ByteArray?) = durable(
        groupId,
        { found: Boolean -> if (found) rows else emptyList() },
    ) {
        val held = wire()
        if (held != null) device.discard(groupId, held)
        device.takeChanges() to (held != null)
    }

    // The rows computed from the outcome are written in the same file write as the cursor move the outcome made.
    suspend fun process(
        groupId: ByteArray,
        seq: Long,
        wire: ByteArray,
        rules: GroupRules,
        rows: (Processed, leaves: () -> List<Leaf>) -> List<RowWrite> = { _, _ -> emptyList() },
    ): Processed = durable(groupId, { outcome: Processed -> rows(outcome) { device.members(groupId) } }, { it !is Processed.Application }) {
        val outcome = device.process(groupId, seq.toULong(), wire, rules)
        device.takeChanges() to outcome
    }

    suspend fun join(welcome: ByteArray, cursor: Long, rules: GroupRules, rows: () -> List<RowWrite> = { emptyList() }): ByteArray {
        val written = { _: ByteArray -> rows() }
        return durable(null, written) {
            val groupId = device.join(welcome, cursor.toULong(), rules)
            device.takeChanges() to groupId
        }
    }

    suspend fun view(groupId: ByteArray): GroupView = read {
        GroupView(
            device.epoch(groupId).toLong(),
            device.members(groupId),
            device.extensions(groupId),
            device.ownLeaf(groupId),
            device.pendingProposals(groupId),
        )
    }

    suspend fun epoch(groupId: ByteArray): ULong = read { device.epoch(groupId) }

    suspend fun members(groupId: ByteArray): List<Leaf> = read { device.members(groupId) }

    suspend fun extensions(groupId: ByteArray): List<GroupExtension> = read { device.extensions(groupId) }

    suspend fun pendingProposals(groupId: ByteArray): List<ProposalView> = read { device.pendingProposals(groupId) }

    suspend fun cursor(groupId: ByteArray): Long? = read { device.cursor(groupId)?.toLong() }

    suspend fun epochSends(groupId: ByteArray): Long = read { device.epochSends(groupId).toLong() }

    suspend fun broken(groupId: ByteArray): Refusal? = read { device.broken(groupId) }

    // Each getter of the device reads the whole group from its records, so what a publish asks about every room is held
    // until a call changes that group.
    suspend fun standing(groupId: ByteArray): Standing = read {
        standings.getOrPut(groupId.toByteString()) {
            val broken = device.broken(groupId)
            try {
                Standing(broken, device.members(groupId), device.extensions(groupId))
            } catch (e: MlsException.UnknownGroup) {
                Standing(broken, emptyList(), emptyList())
            }
        }
    }

    suspend fun held(groupId: ByteArray): Boolean = read { device.broken(groupId) == null && device.cursor(groupId) != null }

    suspend fun commitTag(groupId: ByteArray): ByteArray? = read { device.commitTag(groupId) }

    suspend fun ownLeaf(groupId: ByteArray): UInt = read { device.ownLeaf(groupId) }

    suspend fun keyPackageLeaf(keyPackage: ByteArray): Leaf = read { device.keyPackageLeaf(keyPackage) }

    private suspend fun <T> durable(
        groupId: ByteArray?,
        rows: (T) -> List<RowWrite> = { emptyList() },
        changesStanding: (T) -> Boolean = { true },
        call: () -> Pair<Changes, T>,
    ): T = withContext(disk) {
        reloadIfLost()
        var changed = true
        val (changes, result) = try {
            call().also { (_, result) -> changed = changesStanding(result) }
        } finally {
            if (changed) dropStanding(groupId)
        }
        catchNonCancel({ e ->
            lost = e
            throw MlsStateLost(e)
        }) {
            val written = rows(result)
            store.apply(changes, written)
            if (changes.put.isNotEmpty()) stored = true
            if (changes.put.isNotEmpty() || changes.deleted.isNotEmpty() || written.isNotEmpty()) {
                reloadBackoff.reset()
                reloadNotBefore = Duration.ZERO
            }
        }
        result
    }

    private fun dropStanding(groupId: ByteArray?) {
        if (groupId == null) standings.clear() else standings -= groupId.toByteString()
    }

    private suspend fun <T> read(call: () -> T): T = withContext(disk) {
        reloadIfLost()
        call()
    }

    private suspend fun reloadIfLost() {
        val cause = lost ?: return
        val now = pace.now()
        if (now < reloadNotBefore) throw MlsStateLost(cause)
        reloadNotBefore = now + reloadBackoff.next()
        catchNonCancel({ e -> throw MlsStateLost(e) }) {
            val records = store.records()
            // A missing mls.db reads as no records and would open as an empty device.
            check(records.isNotEmpty() || !stored) { "mls.db holds no records" }
            val loaded = load(records)
            device.close()
            device = loaded
            standings.clear()
        }
        lost = null
        mutableReloads.update { it + 1 }
    }

    companion object {
        fun open(
            accountId: ByteArray,
            key: DeviceKey,
            extensionKinds: List<UShort>,
            store: MlsStore,
            io: CoroutineDispatcher,
            pace: Pace = Pace.Real,
        ): MlsCrypto = MlsCrypto({ MlsDevice.open(accountId, key, extensionKinds, it) }, store.records(), store, io, pace)
    }
}
