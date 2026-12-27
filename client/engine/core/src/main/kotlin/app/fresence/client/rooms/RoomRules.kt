package app.fresence.client.rooms

import app.fresence.client.identity.Check
import app.fresence.client.identity.GROUP_EXTENSION_KIND
import app.fresence.client.identity.GROUP_KIND_ACCOUNT
import app.fresence.client.identity.GROUP_KIND_ROOM
import app.fresence.client.identity.LeafFacts
import app.fresence.mls.CommitView
import app.fresence.mls.GroupExtension
import app.fresence.mls.GroupRules
import app.fresence.mls.Leaf
import app.fresence.mls.ProposalKind
import app.fresence.mls.ProposalView
import app.fresence.mls.Refusal
import app.fresence.mls.Verdict
import app.fresence.mls.WelcomeView
import com.squareup.wire.ProtoAdapter
import com.squareup.wire.ProtoReader
import com.squareup.wire.ProtoWriter
import okio.Buffer
import okio.ByteString
import okio.ByteString.Companion.toByteString

const val ROOM_POLICY_KIND: UShort = 0xF2E1u

const val MAX_ACCOUNTS = 50
const val MAX_LEAVES = 500
const val MAX_LEAVES_PER_ACCOUNT = 10
private const val POLICY_VERSION = 1

enum class Role { ADMIN, MEMBER }

enum class InvitePolicy { ADMINS, MEMBERS }

data class PolicyMember(val account: ByteString, val role: Role, val sinceEpoch: Long)

data class RoomPolicy(
    val name: String,
    val members: List<PolicyMember>,
    val invitePolicy: InvitePolicy,
    val bans: List<ByteString>,
    val kicks: Map<ByteString, Long> = emptyMap(),
) {
    fun kickedAfter(account: ByteString, epoch: Long): Boolean = (kicks[account] ?: 0) > epoch

    fun kicking(account: ByteString, epoch: Long): RoomPolicy =
        copy(kicks = (kicks + (account to epoch)).entries.sortedByDescending { it.value }.take(MAX_LEAVES).associate { it.key to it.value })

    fun role(account: ByteString): Role? = members.firstOrNull { it.account == account }?.role

    // Membership is not stored: it is the set of accounts that hold leaves, passed to decode.
    fun encode(): ByteArray {
        val sink = Buffer()
        val out = ProtoWriter(sink)
        ProtoAdapter.UINT32.encodeWithTag(out, TAG_VERSION, POLICY_VERSION)
        ProtoAdapter.STRING.encodeWithTag(out, TAG_NAME, name)
        members.filter { it.role == Role.ADMIN }.forEach { ProtoAdapter.BYTES.encodeWithTag(out, TAG_ADMIN, it.account) }
        ProtoAdapter.UINT32.encodeWithTag(out, TAG_INVITE, invitePolicy.ordinal)
        bans.forEach { ProtoAdapter.BYTES.encodeWithTag(out, TAG_BAN, it) }
        members.forEach { ProtoAdapter.BYTES.encodeWithTag(out, TAG_SINCE, accountEpoch(it.account, it.sinceEpoch)) }
        kicks.forEach { (account, epoch) -> ProtoAdapter.BYTES.encodeWithTag(out, TAG_KICK, accountEpoch(account, epoch)) }
        return sink.readByteArray()
    }

    fun canonical(): RoomPolicy = copy(members = members.sortedBy { it.account }, bans = bans.sorted())

    companion object {
        // An account in the tree with no since entry gets UNKNOWN_SINCE, which no rule accepts as derived.
        const val UNKNOWN_SINCE = -1L

        fun decode(data: ByteArray, accounts: Collection<ByteString>): RoomPolicy? = try {
            PolicyFields().takeIf { it.read(data) }?.policy(accounts)
        } catch (e: java.io.IOException) {
            null
        } catch (e: IllegalStateException) {
            null
        }
    }
}

private class PolicyFields {
    private var version = 0
    private var name = ""
    private var invite = InvitePolicy.ADMINS
    private val admins = mutableSetOf<ByteString>()
    private val bans = mutableListOf<ByteString>()
    private val since = mutableMapOf<ByteString, Long>()
    private val kicks = mutableMapOf<ByteString, Long>()

    // False on an invite policy this build does not know.
    fun read(data: ByteArray): Boolean {
        val reader = ProtoReader(Buffer().write(data))
        val token = reader.beginMessage()
        while (true) {
            when (val tag = reader.nextTag()) {
                -1 -> break
                TAG_VERSION -> version = ProtoAdapter.UINT32.decode(reader)
                TAG_NAME -> name = ProtoAdapter.STRING.decode(reader)
                TAG_ADMIN -> admins += ProtoAdapter.BYTES.decode(reader)
                TAG_INVITE -> invite = InvitePolicy.entries.getOrNull(ProtoAdapter.UINT32.decode(reader)) ?: return false
                TAG_BAN -> bans += ProtoAdapter.BYTES.decode(reader)
                TAG_SINCE -> readAccountEpoch(ProtoAdapter.BYTES.decode(reader), since)
                TAG_KICK -> readAccountEpoch(ProtoAdapter.BYTES.decode(reader), kicks)
                else -> reader.readUnknownField(tag)
            }
        }
        reader.endMessageAndGetUnknownFields(token)
        return true
    }

    private fun readAccountEpoch(data: ByteString, into: MutableMap<ByteString, Long>) {
        val entry = ProtoReader(Buffer().write(data))
        val inner = entry.beginMessage()
        var account: ByteString? = null
        var epoch = RoomPolicy.UNKNOWN_SINCE
        while (true) {
            when (val field = entry.nextTag()) {
                -1 -> break
                1 -> account = ProtoAdapter.BYTES.decode(entry)
                2 -> epoch = ProtoAdapter.UINT64.decode(entry)
                else -> entry.readUnknownField(field)
            }
        }
        entry.endMessageAndGetUnknownFields(inner)
        account?.let { into[it] = epoch }
    }

    fun policy(accounts: Collection<ByteString>): RoomPolicy? {
        if (version < 1 || bans.size > MAX_LEAVES || kicks.size > MAX_LEAVES) return null
        val members = accounts.distinct().map {
            PolicyMember(it, if (it in admins) Role.ADMIN else Role.MEMBER, since[it] ?: RoomPolicy.UNKNOWN_SINCE)
        }
        return RoomPolicy(name, members, invite, bans, kicks)
    }
}

private const val TAG_VERSION = 1
private const val TAG_NAME = 2
private const val TAG_ADMIN = 3
private const val TAG_INVITE = 4
private const val TAG_BAN = 5
private const val TAG_SINCE = 6
private const val TAG_KICK = 7

private fun accountEpoch(account: ByteString, epoch: Long): ByteString {
    val entry = Buffer()
    val out = ProtoWriter(entry)
    ProtoAdapter.BYTES.encodeWithTag(out, 1, account)
    ProtoAdapter.UINT64.encodeWithTag(out, 2, epoch)
    return entry.readByteString()
}

fun roomGroupExtensions(policy: RoomPolicy): List<GroupExtension> = listOf(
    GroupExtension(GROUP_EXTENSION_KIND, byteArrayOf(GROUP_KIND_ROOM)),
    GroupExtension(ROOM_POLICY_KIND, policy.encode()),
)

private class Stop(val verdict: Verdict) : RuntimeException(null, null, false, false)

private fun refuse(code: Refusal): Nothing = throw Stop(Verdict.Refuse(code))

private fun ByteArray.account(): ByteString = toByteString()

private fun Leaf.owner(): ByteString = account.toByteString()

private fun guarded(block: () -> Unit): Verdict = try {
    block()
    Verdict.Accept
} catch (stop: Stop) {
    stop.verdict
}

private fun requireAdded(facts: LeafFacts, leaf: Leaf) {
    when (facts.added(leaf)) {
        Check.HOLDS -> Unit
        Check.REFUSED -> refuse(Refusal.UNKNOWN_DEVICE)
        Check.NEEDS_FRESH, Check.RETRY -> throw Stop(Verdict.Retry)
    }
}

private fun requireAllAdded(facts: LeafFacts, leaves: List<Leaf>) {
    val checks = leaves.map { facts.added(it) }
    if (Check.REFUSED in checks) refuse(Refusal.UNKNOWN_DEVICE)
    if (checks.any { it == Check.NEEDS_FRESH || it == Check.RETRY }) throw Stop(Verdict.Retry)
}

private fun requirePathLeaf(view: CommitView, committer: Leaf) {
    view.pathLeaf?.let { if (!it.account.contentEquals(committer.account) || !it.key.contentEquals(committer.key)) refuse(Refusal.UNKNOWN_DEVICE) }
}

private fun groupKind(extensions: List<GroupExtension>): ByteArray {
    val kinds = extensions.filter { it.kind == GROUP_EXTENSION_KIND }
    if (kinds.size != 1) refuse(Refusal.GROUP_KIND_MISMATCH)
    return kinds.single().data
}

private fun policyOf(extensions: List<GroupExtension>, required: List<UShort>, leaves: List<Leaf>): RoomPolicy {
    val found = extensions.filter { it.kind == ROOM_POLICY_KIND }
    if (found.size != 1 || ROOM_POLICY_KIND !in required) refuse(Refusal.INVARIANT_BROKEN)
    return RoomPolicy.decode(found.single().data, leaves.map { it.owner() }) ?: refuse(Refusal.INVARIANT_BROKEN)
}

private fun requireRoom(extensions: List<GroupExtension>) {
    if (!groupKind(extensions).contentEquals(byteArrayOf(GROUP_KIND_ROOM))) refuse(Refusal.GROUP_KIND_MISMATCH)
}

// The invariants after every commit and for a created or joined group.
private fun requireInvariants(policy: RoomPolicy, leaves: List<Leaf>) {
    val perAccount = leaves.groupingBy { it.owner() }.eachCount()
    if (policy.members.isNotEmpty() && policy.members.none { it.role == Role.ADMIN }) refuse(Refusal.INVARIANT_BROKEN)
    if (perAccount.size > MAX_ACCOUNTS || leaves.size > MAX_LEAVES || perAccount.values.any { it > MAX_LEAVES_PER_ACCOUNT }) refuse(Refusal.INVARIANT_BROKEN)
    if (policy.bans.any { it in perAccount }) refuse(Refusal.BANNED_ACCOUNT)
}

// The policy the rule table derives from a commit that leaves `present` accounts in the group and adds `added` ones at `epoch`.
fun derivedPolicy(before: RoomPolicy, present: Set<ByteString>, added: List<ByteString>, epoch: Long): RoomPolicy {
    val grown = before.members.filter { it.account in present } + added.filter { a -> before.members.none { it.account == a } }.distinct()
        .map { PolicyMember(it, Role.MEMBER, epoch) }
    return before.copy(members = withSuccession(grown))
}

private fun withSuccession(members: List<PolicyMember>): List<PolicyMember> {
    if (members.isEmpty() || members.any { it.role == Role.ADMIN }) return members
    val heir = members.minWith(compareBy<PolicyMember>({ it.sinceEpoch }, { it.account }))
    return members.map { if (it === heir) it.copy(role = Role.ADMIN) else it }
}

object RoomRules {
    // previous: the extensions of the group before the commit, as this device holds them.
    fun commit(previous: List<GroupExtension>, view: CommitView, facts: LeafFacts): Verdict = guarded {
        val before = policyOf(previous, listOf(ROOM_POLICY_KIND), view.members)
        requireRoom(view.extensions)
        requireSameExtensions(previous, view.extensions)

        val byIndex = view.members.associateBy { it.index }
        val committerIndex = view.committer ?: refuse(Refusal.AUTHOR_NOT_ALLOWED)
        val committer = byIndex[committerIndex] ?: refuse(Refusal.MALFORMED_VIEW)
        val addedLeaves = view.proposals.mapNotNull { (it.kind as? ProposalKind.Add)?.let { add -> Leaf(UInt.MAX_VALUE, add.account, add.key) } }
        requireAllAdded(facts, listOf(committer) + addedLeaves)
        requirePathLeaf(view, committer)

        val removed = view.proposals.mapNotNull { (it.kind as? ProposalKind.Remove)?.leaf }.toSet()
        val added = mutableListOf<ProposalKind.Add>()
        var adminChange = false
        for (proposal in view.proposals) {
            val authorIndex = if (proposal.inline) committerIndex else proposal.sender ?: refuse(Refusal.MALFORMED_VIEW)
            val author = byIndex[authorIndex] ?: refuse(Refusal.MALFORMED_VIEW)
            val role = before.role(author.owner()) ?: refuse(Refusal.AUTHOR_NOT_ALLOWED)
            when (val kind = proposal.kind) {
                is ProposalKind.Add -> {
                    authorizeAdd(before, author, role, kind, facts, byIndex.values.filter { it.index !in removed }.map { it.owner() }.toSet())
                    added += kind
                }
                is ProposalKind.Remove -> authorizeRemove(before, byIndex, removed, proposal, author, role, kind.leaf, facts)
                ProposalKind.GroupContextExtensions -> adminChange = adminChange || role == Role.ADMIN
                ProposalKind.Update -> refuse(Refusal.PROPOSAL_NOT_ALLOWED)
                else -> refuse(Refusal.UNSUPPORTED_PROPOSAL)
            }
        }

        val leaves = view.members.filter { it.index !in removed } + added.map { Leaf(UInt.MAX_VALUE, it.account, it.key) }
        val derived = derivedPolicy(before, leaves.map { it.owner() }.toSet(), added.map { it.account.account() }, view.epoch.toLong())
        val after = policyOf(view.extensions, view.requiredExtensions, leaves)
        requireDerived(after, derived, adminChange)
        requireInvariants(after, leaves)
    }

    private fun requireSameExtensions(previous: List<GroupExtension>, next: List<GroupExtension>) {
        val others = { list: List<GroupExtension> ->
            list.filter { it.kind != ROOM_POLICY_KIND }.map { it.kind to it.data.toByteString() }.sortedBy { it.first }
        }
        if (others(previous) != others(next)) refuse(Refusal.POLICY_MISMATCH)
    }

    private fun requireDerived(after: RoomPolicy, derived: RoomPolicy, adminChange: Boolean) {
        if (adminChange) {
            val same = after.members.associate { it.account to it.sinceEpoch } == derived.members.associate { it.account to it.sinceEpoch }
            if (!same || after.members.size != derived.members.size) refuse(Refusal.POLICY_MISMATCH)
        } else if (after.canonical() != derived.canonical()) {
            refuse(Refusal.POLICY_MISMATCH)
        }
    }

    private fun authorizeAdd(before: RoomPolicy, author: Leaf, role: Role, add: ProposalKind.Add, facts: LeafFacts, staying: Set<ByteString>) {
        requireAdded(facts, Leaf(UInt.MAX_VALUE, add.account, add.key))
        val target = add.account.account()
        if (target == author.owner()) return
        if (before.members.any { it.account == target } && target in staying) refuse(Refusal.PROPOSAL_NOT_ALLOWED)
        if (target in before.bans) refuse(Refusal.BANNED_ACCOUNT)
        if (role != Role.ADMIN && before.invitePolicy != InvitePolicy.MEMBERS) refuse(Refusal.AUTHOR_NOT_ALLOWED)
    }

    fun mayRemoveOther(role: Role?, target: ByteString, staying: List<Leaf>): Boolean = role == Role.ADMIN && staying.none { it.owner() == target }

    private fun authorizeRemove(
        before: RoomPolicy,
        byIndex: Map<UInt, Leaf>,
        removed: Set<UInt>,
        proposal: ProposalView,
        author: Leaf,
        role: Role,
        target: UInt,
        facts: LeafFacts,
    ) {
        val leaf = byIndex[target] ?: refuse(Refusal.MALFORMED_VIEW)
        val own = leaf.owner() == author.owner()
        if (!proposal.inline && target == author.index) return
        if (proposal.inline && own && target != author.index) return
        val gone = facts.gone(leaf)
        if (gone == Check.HOLDS) return
        if (!own && mayRemoveOther(role, leaf.owner(), byIndex.values.filter { it.index !in removed })) return
        val refusal = if (role == Role.ADMIN && !own) Refusal.PROPOSAL_NOT_ALLOWED else Refusal.AUTHOR_NOT_ALLOWED
        if (gone == Check.NEEDS_FRESH || gone == Check.RETRY) throw Stop(Verdict.Retry)
        refuse(refusal)
    }

    // signer: the rule for who may have sent the Welcome, supplied by the room code.
    fun welcome(own: Leaf, view: WelcomeView, facts: LeafFacts, signer: (Leaf) -> Check): Verdict = guarded {
        requireRoom(view.extensions)
        val policy = policyOf(view.extensions, view.requiredExtensions, view.members)
        if (!view.own.account.contentEquals(own.account) || !view.own.key.contentEquals(own.key)) refuse(Refusal.OWN_LEAF_MISMATCH)
        val signerCheck = signer(view.signer)
        if (signerCheck == Check.REFUSED) refuse(Refusal.WELCOME_SIGNER_MISMATCH)
        requireAllAdded(facts, view.members)
        if (signerCheck != Check.HOLDS) throw Stop(Verdict.Retry)
        requireInvariants(policy, view.members)
        if (policy.role(own.owner()) == null) refuse(Refusal.POLICY_MISMATCH)
        if (own.owner() in policy.bans) refuse(Refusal.BANNED_ACCOUNT)
        if (policy.members.any { it.sinceEpoch > view.epoch.toLong() }) refuse(Refusal.INVARIANT_BROKEN)
    }

    // The policy of a created room, checked before anything is stored.
    fun created(extensions: List<GroupExtension>, leaves: List<Leaf>, epoch: Long): Verdict = guarded {
        requireRoom(extensions)
        val policy = policyOf(extensions, listOf(ROOM_POLICY_KIND), leaves)
        if (policy.members.any { it.sinceEpoch != epoch }) refuse(Refusal.INVARIANT_BROKEN)
        requireInvariants(policy, leaves)
    }
}

// Account group: one account, its devices as leaves; Add and Remove of the account's devices, path-only commits.
object AccountRules {
    fun commit(account: ByteArray, view: CommitView, facts: LeafFacts): Verdict = guarded {
        requireAccount(account, view.extensions)
        val byIndex = view.members.associateBy { it.index }
        val committer = byIndex[view.committer ?: refuse(Refusal.AUTHOR_NOT_ALLOWED)] ?: refuse(Refusal.MALFORMED_VIEW)
        requireAdded(facts, committer)
        requirePathLeaf(view, committer)
        for (proposal in view.proposals) {
            when (val kind = proposal.kind) {
                is ProposalKind.Add -> {
                    if (!kind.account.contentEquals(account)) refuse(Refusal.AUTHOR_NOT_ALLOWED)
                    requireAdded(facts, Leaf(UInt.MAX_VALUE, kind.account, kind.key))
                }
                is ProposalKind.Remove -> {
                    val leaf = byIndex[kind.leaf] ?: refuse(Refusal.MALFORMED_VIEW)
                    if (!leaf.account.contentEquals(account)) refuse(Refusal.AUTHOR_NOT_ALLOWED)
                }
                ProposalKind.Update, ProposalKind.GroupContextExtensions -> refuse(Refusal.PROPOSAL_NOT_ALLOWED)
                else -> refuse(Refusal.UNSUPPORTED_PROPOSAL)
            }
        }
    }

    fun welcome(account: ByteArray, own: Leaf, view: WelcomeView, facts: LeafFacts): Verdict = guarded {
        requireAccount(account, view.extensions)
        if (!view.own.account.contentEquals(own.account) || !view.own.key.contentEquals(own.key)) refuse(Refusal.OWN_LEAF_MISMATCH)
        if (!view.signer.account.contentEquals(account)) refuse(Refusal.WELCOME_SIGNER_MISMATCH)
        requireAdded(facts, view.signer)
        view.members.forEach {
            if (!it.account.contentEquals(account)) refuse(Refusal.INVARIANT_BROKEN)
            requireAdded(facts, it)
        }
    }

    private fun requireAccount(account: ByteArray, extensions: List<GroupExtension>) {
        if (!groupKind(extensions).contentEquals(byteArrayOf(GROUP_KIND_ACCOUNT) + account)) refuse(Refusal.GROUP_KIND_MISMATCH)
    }
}

fun groupRules(onCommit: (CommitView) -> Verdict, onWelcome: (WelcomeView) -> Verdict, onApplication: (Leaf) -> Verdict = { Verdict.Accept }): GroupRules =
    object : GroupRules {
        override fun commit(commit: CommitView): Verdict = onCommit(commit)

        override fun welcome(welcome: WelcomeView): Verdict = onWelcome(welcome)

        override fun application(sender: Leaf): Verdict = onApplication(sender)
    }

fun applicationVerdict(facts: LeafFacts, sender: Leaf): Verdict = if (facts.message(sender) == Check.NEEDS_FRESH) Verdict.Retry else Verdict.Accept
