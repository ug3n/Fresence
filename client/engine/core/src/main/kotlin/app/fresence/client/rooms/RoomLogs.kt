package app.fresence.client.rooms

import app.fresence.client.crypto.MlsCrypto
import app.fresence.client.crypto.RefusalNames
import app.fresence.client.identity.ChainOutcome
import app.fresence.client.identity.Check
import app.fresence.client.identity.GROUP_EXTENSION_KIND
import app.fresence.client.identity.GROUP_KIND_ACCOUNT
import app.fresence.client.identity.Identity
import app.fresence.client.identity.IdentityLeafFacts
import app.fresence.client.identity.IdentityState
import app.fresence.client.identity.LeafFacts
import app.fresence.client.rpc.Session
import app.fresence.client.rpc.namedWait
import app.fresence.client.runtime.CoreEnv
import app.fresence.mls.CommitView
import app.fresence.mls.GroupExtension
import app.fresence.mls.GroupRules
import app.fresence.mls.Leaf
import app.fresence.mls.MlsException
import app.fresence.mls.Refusal
import app.fresence.mls.Verdict
import app.fresence.mls.WelcomeView
import app.fresence.model.AccountId
import app.fresence.model.ClientError
import fresence.rooms.v1.GetLogRequest
import fresence.rooms.v1.LogEntry
import fresence.rooms.v1.RoomServiceClient
import okio.ByteString
import okio.ByteString.Companion.toByteString

// Reads the log of a group: its pages from the server, the rules of its kind and the chains its leaves are checked against.
internal class RoomLogs(
    private val env: CoreEnv,
    private val rooms: RoomServiceClient,
    private val session: Session,
    private val identity: Identity,
    private val diverged: (id: ByteString, reason: String) -> Unit,
) {
    private val crypto: MlsCrypto get() = identity.crypto

    private val stalls = StallWatch()

    suspend fun of(group: ByteArray): RoomLog {
        val kind = crypto.extensions(group).firstOrNull { it.kind == GROUP_EXTENSION_KIND }?.data
        val rule = if (kind != null && kind.firstOrNull() == GROUP_KIND_ACCOUNT) {
            { _: List<GroupExtension>, view: CommitView, facts: LeafFacts -> AccountRules.commit(kind.copyOfRange(1, kind.size), view, facts) }
        } else {
            RoomRules::commit
        }
        val groupHex = group.toByteString().hex()
        return RoomLog(
            crypto,
            ::factsOf,
            ::refreshChains,
            rule,
            stalls,
            env.clock,
            { seq -> env.log.warn("room_commit_held", "group" to groupHex, "seq" to seq) },
            skipped = { seq, reason, cause ->
                val fields = arrayOf("group" to groupHex, "seq" to seq, "reason" to reason)
                if (reason == ROWS_FAILED) {
                    env.log.error("rooms_entry_skipped", *fields, cause = cause)
                } else {
                    env.log.warn("rooms_entry_skipped", *fields, cause = cause)
                }
            },
            refused = { seq, code, isDiverged ->
                val name = RefusalNames.of(code)
                env.log.warn("room_commit_refused", "group" to groupHex, "seq" to seq, "reason" to name, "diverged" to isDiverged)
                if (isDiverged) diverged(group.toByteString(), name)
            },
            own = (identity.state.value as? IdentityState.Ready)?.let { Leaf(0u, it.account.bytes.toByteArray(), it.device.bytes.toByteArray()) },
        )
    }

    fun factsOf(fresh: Boolean): LeafFacts = IdentityLeafFacts(identity.expected, identity.chains, fresh)

    fun welcomeVerdict(view: WelcomeView, own: Leaf, inviters: Set<ByteString>, fresh: Boolean, facts: LeafFacts): Verdict {
        val kind = view.extensions.firstOrNull { it.kind == GROUP_EXTENSION_KIND }?.data
        if (kind != null && kind.firstOrNull() == GROUP_KIND_ACCOUNT) return AccountRules.welcome(own.account, own, view, facts)
        return RoomRules.welcome(own, view, facts) { signer ->
            val account = signer.account.toByteString()
            if (account == own.account.toByteString() || account in inviters) identity.expected.signer(signer, AccountId(account), fresh) else Check.REFUSED
        }
    }

    suspend fun refreshChains(accounts: Set<AccountId>): Boolean = accounts.all { identity.chains.refresh(it) != ChainOutcome.NO_ANSWER }

    // Stages a commit of this device under the readers' rules (RFC 9420, section 12.4): one they refuse breaks the room on
    // every device once it is sent.
    suspend fun stageAccepted(group: ByteArray, held: List<GroupExtension>, stage: suspend (GroupRules) -> Unit) {
        for (fresh in listOf(false, true)) {
            val facts = factsOf(fresh)
            val rules = groupRules(
                onCommit = { RoomRules.commit(held, it, facts) },
                onWelcome = { Verdict.Refuse(Refusal.GROUP_KIND_MISMATCH) },
            )
            try {
                return stage(rules)
            } catch (e: MlsException.Retry) {
                if (!fresh && !refreshChains(facts.missed())) break
            } catch (e: MlsException.Refused) {
                env.log.warn("room_own_commit_refused", "group" to group.toByteString().hex(), "reason" to RefusalNames.of(e.code))
                throw ClientError.Failed(RoomReason.COMMIT_REFUSED)
            }
        }
        throw ClientError.Failed(RoomReason.BUSY)
    }

    // The pages of a refused fetch wait here and are applied only whole: applied one by one, they would leave a joiner above
    // cursor 0, where the expiry of entries from before its join breaks the room.
    private val partials = mutableMapOf<ByteString, Partial>()

    suspend fun fetch(id: ByteString, cursor: Long): Fetched {
        val partial = partials.remove(id)?.takeIf { it.cursor == cursor } ?: Partial(cursor)
        try {
            while (true) {
                val page = session.call { rooms.GetLog().execute(GetLogRequest(group_id = id, after_seq = partial.after)) }
                partial.entries += page.entries
                // An expiry between two pages passes the cursor without taking anything the earlier pages hold.
                if (page.expired_seq > partial.after) partial.expiredSeq = page.expired_seq
                val last = page.entries.lastOrNull()?.seq ?: break
                if (last >= page.head_seq) break
                partial.after = last
            }
        } catch (e: ClientError) {
            if (e.namedWait() != null) partials[id] = partial
            throw e
        }
        return Fetched(partial.entries, partial.expiredSeq)
    }

    fun drop(id: ByteString) {
        partials.remove(id)
    }

    private class Partial(val cursor: Long) {
        val entries = mutableListOf<LogEntry>()
        var expiredSeq = 0L
        var after = cursor
    }
}

internal class Fetched(val entries: List<LogEntry>, val expiredSeq: Long)
