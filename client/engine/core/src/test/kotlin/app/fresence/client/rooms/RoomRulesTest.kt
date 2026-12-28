package app.fresence.client.rooms

import app.fresence.client.identity.Check
import app.fresence.client.identity.GROUP_KIND_ACCOUNT
import app.fresence.client.identity.GROUP_KIND_ROOM
import app.fresence.client.identity.LeafFacts
import app.fresence.mls.CommitView
import app.fresence.mls.GroupExtension
import app.fresence.mls.Leaf
import app.fresence.mls.ProposalKind
import app.fresence.mls.ProposalView
import app.fresence.mls.Refusal
import app.fresence.mls.Verdict
import app.fresence.mls.WelcomeView
import app.fresence.model.AccountId
import okio.ByteString
import okio.ByteString.Companion.toByteString
import kotlin.test.Test
import kotlin.test.assertEquals

private fun acct(n: Int) = ByteArray(32) { n.toByte() }

private fun key(n: Int, device: Int = 0) = ByteArray(32) { (n * 10 + device).toByte() }

private fun leaf(index: Int, account: Int, device: Int = 0) = Leaf(index.toUInt(), acct(account), key(account, device))

private fun member(account: Int, role: Role = Role.MEMBER, since: Long = account.toLong()) = PolicyMember(acct(account).toByteString(), role, since)

private class Facts(
    val unknown: Set<ByteString> = emptySet(),
    val gone: Set<ByteString> = emptySet(),
    val needsFresh: Boolean = false,
    val goneNeedsFresh: Boolean = false,
) : LeafFacts {
    override fun added(leaf: Leaf): Check = when {
        needsFresh -> Check.NEEDS_FRESH
        leaf.key.toByteString() in unknown -> Check.REFUSED
        else -> Check.HOLDS
    }

    override fun gone(leaf: Leaf) = when {
        leaf.key.toByteString() in gone -> Check.HOLDS
        goneNeedsFresh -> Check.NEEDS_FRESH
        else -> Check.REFUSED
    }

    override fun message(leaf: Leaf) = Check.HOLDS

    override fun missed() = emptySet<AccountId>()
}

private val base = RoomPolicy("room", listOf(member(1, Role.ADMIN), member(2), member(3)), InvitePolicy.ADMINS, emptyList())
private val baseLeaves = listOf(leaf(0, 1), leaf(1, 2), leaf(2, 3), leaf(3, 2, 1))
private const val EPOCH = 10L

private fun ref(sender: Int, kind: ProposalKind) = ProposalView(sender.toUInt(), false, kind)

private fun inline(kind: ProposalKind) = ProposalView(null, true, kind)

private fun remove(index: Int) = ProposalKind.Remove(index.toUInt())

private fun add(account: Int, device: Int = 0) = ProposalKind.Add(acct(account), key(account, device))

private val gce = ProposalKind.GroupContextExtensions

private fun commit(
    committer: Int,
    proposals: List<ProposalView>,
    after: RoomPolicy?,
    facts: LeafFacts = Facts(),
    members: List<Leaf> = baseLeaves,
    before: RoomPolicy = base,
    path: Leaf? = null,
    extensions: List<GroupExtension>? = null,
): Verdict {
    val shown = extensions ?: roomGroupExtensions(after ?: before)
    val view = CommitView(ByteArray(32), EPOCH.toULong(), committer.toUInt(), members, proposals, path, shown, listOf(ROOM_POLICY_KIND), false)
    return RoomRules.commit(roomGroupExtensions(before), view, facts)
}

private fun refused(code: Refusal) = Verdict.Refuse(code)

private fun RoomPolicy.without(account: Int) = copy(members = members.filter { it.account != acct(account).toByteString() })

class RoomRulesTest {
    @Test
    fun policyEncodingRoundTripsAndRejectsGarbage() {
        val policy = base.copy(bans = listOf(acct(9).toByteString())).kicking(acct(8).toByteString(), 4)
        val tree = policy.members.map { it.account }
        assertEquals(policy, RoomPolicy.decode(policy.encode(), tree))
        assertEquals(null, RoomPolicy.decode(policy.encode().copyOf(5), tree))
        assertEquals(null, RoomPolicy.decode(byteArrayOf(), tree))
    }

    @Test
    fun policyWithFieldsOfALaterVersionStillDecodes() {
        val tree = base.members.map { it.account }
        val later = base.encode() + byteArrayOf(0x78, 0x07, 0x82.toByte(), 0x01, 0x02, 0x0A, 0x0B)
        assertEquals(base, RoomPolicy.decode(later, tree))
    }

    @Test
    fun policyWithoutAVersionIsRejected() {
        assertEquals(null, RoomPolicy.decode(byteArrayOf(0x12, 0x01, 0x61), emptyList()))
    }

    @Test
    fun membershipIsTheTreeNotTheStoredPolicy() {
        val tree = base.members.map { it.account }
        assertEquals(tree.drop(1), RoomPolicy.decode(base.encode(), tree.drop(1))?.members?.map { it.account })
        assertEquals(Verdict.Accept, commit(0, listOf(ref(2, remove(2))), base))
    }

    @Test
    fun pathOnlyCommitByAnyMemberIsAccepted() {
        assertEquals(Verdict.Accept, commit(2, emptyList(), null, path = leaf(2, 3)))
    }

    @Test
    fun pathLeafOfAnotherKeyIsRefused() {
        assertEquals(refused(Refusal.UNKNOWN_DEVICE), commit(2, emptyList(), null, path = leaf(2, 4)))
    }

    @Test
    fun updateProposalIsRefused() {
        assertEquals(refused(Refusal.PROPOSAL_NOT_ALLOWED), commit(1, listOf(ref(1, ProposalKind.Update)), null))
    }

    @Test
    fun otherProposalTypesAreRefused() {
        for (kind in listOf(ProposalKind.PreSharedKey, ProposalKind.ReInit, ProposalKind.ExternalInit, ProposalKind.Other(0x99u))) {
            assertEquals(refused(Refusal.UNSUPPORTED_PROPOSAL), commit(1, listOf(inline(kind)), null))
        }
    }

    @Test
    fun adminAddsANewAccountWithItsMemberEntry() {
        val after = base.copy(members = base.members + member(4, since = EPOCH))
        assertEquals(Verdict.Accept, commit(0, listOf(inline(add(4)), inline(gce)), after))
    }

    @Test
    fun addWithoutTheMemberEntryIsAPolicyMismatch() {
        assertEquals(refused(Refusal.POLICY_MISMATCH), commit(0, listOf(inline(add(4)), inline(gce)), base))
    }

    @Test
    fun addWithAWrongSinceEpochIsAPolicyMismatch() {
        val after = base.copy(members = base.members + member(4, since = 3))
        assertEquals(refused(Refusal.POLICY_MISMATCH), commit(0, listOf(inline(add(4)), inline(gce)), after))
    }

    @Test
    fun memberAddsWhenTheInvitePolicyAllowsMembers() {
        val open = base.copy(invitePolicy = InvitePolicy.MEMBERS)
        val after = open.copy(members = open.members + member(4, since = EPOCH))
        assertEquals(Verdict.Accept, commit(1, listOf(inline(add(4)), inline(gce)), after, before = open))
    }

    @Test
    fun memberAddIsRefusedWhenOnlyAdminsInvite() {
        val after = base.copy(members = base.members + member(4, since = EPOCH))
        assertEquals(refused(Refusal.AUTHOR_NOT_ALLOWED), commit(1, listOf(inline(add(4)), inline(gce)), after))
    }

    @Test
    fun addOfABannedAccountIsRefused() {
        val banned = base.copy(bans = listOf(acct(4).toByteString()))
        val after = banned.copy(members = banned.members + member(4, since = EPOCH))
        assertEquals(refused(Refusal.BANNED_ACCOUNT), commit(0, listOf(inline(add(4)), inline(gce)), after, before = banned))
    }

    @Test
    fun addOfAnotherDeviceOfAnExistingMemberByAnotherMemberIsRefused() {
        assertEquals(refused(Refusal.PROPOSAL_NOT_ALLOWED), commit(0, listOf(inline(add(3, 1))), null))
    }

    @Test
    fun addOfAKeyTheChainDoesNotListIsRefused() {
        val facts = Facts(unknown = setOf(key(4).toByteString()))
        val after = base.copy(members = base.members + member(4, since = EPOCH))
        assertEquals(refused(Refusal.UNKNOWN_DEVICE), commit(0, listOf(inline(add(4)), inline(gce)), after, facts))
    }

    @Test
    fun addNeedingAFreshChainAsksForARetry() {
        assertEquals(Verdict.Retry, commit(0, emptyList(), null, Facts(needsFresh = true)))
    }

    @Test
    fun anyMemberAddsAnOwnDevice() {
        assertEquals(Verdict.Accept, commit(2, listOf(inline(add(3, 5))), null))
    }

    @Test
    fun ownDeviceAddOfAnotherAccountByANonAdminIsRefused() {
        assertEquals(refused(Refusal.PROPOSAL_NOT_ALLOWED), commit(2, listOf(inline(add(2, 7))), null))
    }

    @Test
    fun leaveByReferenceIsCommittedByAnotherMember() {
        assertEquals(Verdict.Accept, commit(0, listOf(ref(2, remove(2))), base.without(3)))
    }

    @Test
    fun leaveKeepsTheEntryWhileTheAccountHasAnotherLeaf() {
        assertEquals(Verdict.Accept, commit(0, listOf(ref(1, remove(1))), null))
    }

    @Test
    fun inlineRemoveOfAnOwnOtherDeviceIsAccepted() {
        assertEquals(Verdict.Accept, commit(1, listOf(inline(remove(3))), null))
    }

    @Test
    fun byReferenceRemoveOfAnotherAccountsLeafByAMemberIsRefused() {
        assertEquals(refused(Refusal.AUTHOR_NOT_ALLOWED), commit(1, listOf(ref(1, remove(2))), base.without(3)))
    }

    @Test
    fun aMembersRemoveOfAKeyWhoseRevocationTheHeldChainLacksWaitsForAFreshChainInsteadOfBreakingTheRoom() {
        val facts = Facts(goneNeedsFresh = true)
        assertEquals(Verdict.Retry, commit(2, listOf(inline(remove(3))), null, facts))
    }

    @Test
    fun anyMemberRemovesARevokedKey() {
        val facts = Facts(gone = setOf(key(2, 1).toByteString()))
        assertEquals(Verdict.Accept, commit(2, listOf(inline(remove(3))), null, facts))
    }

    @Test
    fun anyMemberRemovesAClosedAccountAndTheEntryGoes() {
        val facts = Facts(gone = setOf(key(3).toByteString()))
        assertEquals(Verdict.Accept, commit(1, listOf(inline(remove(2)), inline(gce)), base.without(3), facts))
    }

    @Test
    fun adminKickRemovesEveryLeafAndDropsTheEntry() {
        assertEquals(Verdict.Accept, commit(0, listOf(inline(remove(1)), inline(remove(3)), inline(gce)), base.without(2)))
    }

    @Test
    fun kickLeavingASiblingLeafIsRefused() {
        assertEquals(refused(Refusal.PROPOSAL_NOT_ALLOWED), commit(0, listOf(inline(remove(1)), inline(gce)), base.without(2)))
    }

    @Test
    fun nonAdminKickIsRefused() {
        assertEquals(refused(Refusal.AUTHOR_NOT_ALLOWED), commit(1, listOf(inline(remove(2)), inline(gce)), base.without(3)))
    }

    @Test
    fun kickWithBanAddsTheBanEntry() {
        val after = base.without(3).copy(bans = listOf(acct(3).toByteString()))
        assertEquals(Verdict.Accept, commit(0, listOf(inline(remove(2)), inline(gce)), after))
    }

    @Test
    fun banOfAnAccountThatKeepsALeafBreaksTheInvariant() {
        val after = base.copy(bans = listOf(acct(3).toByteString()))
        assertEquals(refused(Refusal.BANNED_ACCOUNT), commit(0, listOf(inline(gce)), after))
    }

    @Test
    fun adminChangesNameInviteBansAndRoles() {
        val after = base.copy(name = "new", invitePolicy = InvitePolicy.MEMBERS, members = listOf(member(1, Role.ADMIN), member(2, Role.ADMIN), member(3)))
        assertEquals(Verdict.Accept, commit(0, listOf(inline(gce)), after))
    }

    @Test
    fun adminPolicyChangeThatAltersASinceEpochIsRefused() {
        val after = base.copy(members = listOf(member(1, Role.ADMIN), member(2, since = 1), member(3)))
        assertEquals(refused(Refusal.POLICY_MISMATCH), commit(0, listOf(inline(gce)), after))
    }

    @Test
    fun memberRenamingTheRoomIsAPolicyMismatch() {
        assertEquals(refused(Refusal.POLICY_MISMATCH), commit(1, listOf(inline(gce)), base.copy(name = "mine")))
    }

    @Test
    fun adminChangeThatLeavesNoAdminBreaksTheInvariant() {
        val after = base.copy(members = base.members.map { it.copy(role = Role.MEMBER) })
        assertEquals(refused(Refusal.INVARIANT_BROKEN), commit(0, listOf(inline(gce)), after))
    }

    @Test
    fun lastAdminLeavingMakesTheOldestMemberAdmin() {
        val after = RoomPolicy("room", listOf(member(2, Role.ADMIN), member(3)), InvitePolicy.ADMINS, emptyList())
        val leaves = listOf(leaf(0, 1), leaf(1, 2), leaf(2, 3))
        assertEquals(Verdict.Accept, commit(1, listOf(ref(0, remove(0)), inline(gce)), after, members = leaves))
    }

    @Test
    fun successionPicksTheLowestAccountIdOnATie() {
        val tied = RoomPolicy("room", listOf(member(1, Role.ADMIN, 1), member(3, since = 2), member(2, since = 2)), InvitePolicy.ADMINS, emptyList())
        val leaves = listOf(leaf(0, 1), leaf(1, 2), leaf(2, 3))
        val wrong = tied.without(1).copy(members = listOf(member(3, Role.ADMIN, 2), member(2, since = 2)))
        val right = tied.without(1).copy(members = listOf(member(3, since = 2), member(2, Role.ADMIN, 2)))
        assertEquals(refused(Refusal.POLICY_MISMATCH), commit(1, listOf(ref(0, remove(0)), inline(gce)), wrong, before = tied, members = leaves))
        assertEquals(Verdict.Accept, commit(1, listOf(ref(0, remove(0)), inline(gce)), right, before = tied, members = leaves))
    }

    @Test
    fun successionNotAppliedIsAPolicyMismatch() {
        val after = RoomPolicy("room", listOf(member(2), member(3)), InvitePolicy.ADMINS, emptyList())
        val leaves = listOf(leaf(0, 1), leaf(1, 2), leaf(2, 3))
        assertEquals(refused(Refusal.POLICY_MISMATCH), commit(1, listOf(ref(0, remove(0)), inline(gce)), after, members = leaves))
    }

    @Test
    fun otherExtensionsMustStayByteEqual() {
        val changed = listOf(GroupExtension(0xF2E0u, byteArrayOf(GROUP_KIND_ROOM, 1)), GroupExtension(ROOM_POLICY_KIND, base.encode()))
        assertEquals(refused(Refusal.GROUP_KIND_MISMATCH), commit(1, emptyList(), null, extensions = changed))
    }

    @Test
    fun policyExtensionMissingOrDuplicatedBreaksTheInvariant() {
        val kind = GroupExtension(0xF2E0u, byteArrayOf(GROUP_KIND_ROOM))
        val policy = GroupExtension(ROOM_POLICY_KIND, base.encode())
        assertEquals(refused(Refusal.INVARIANT_BROKEN), commit(1, emptyList(), null, extensions = listOf(kind)))
        assertEquals(refused(Refusal.INVARIANT_BROKEN), commit(1, emptyList(), null, extensions = listOf(kind, policy, policy)))
    }

    @Test
    fun anAccountOverTenLeavesBreaksTheInvariant() {
        val leaves = baseLeaves + (4..13).map { leaf(it, 3, it) }
        val adds = (20..29).map { inline(add(3, it)) }
        val before = leaves.take(12)
        assertEquals(refused(Refusal.INVARIANT_BROKEN), commit(2, adds, null, members = before))
    }

    @Test
    fun fiftyOneAccountsBreakTheInvariant() {
        val accounts = (1..50).map { member(it, if (it == 1) Role.ADMIN else Role.MEMBER) }
        val full = RoomPolicy("room", accounts, InvitePolicy.ADMINS, emptyList())
        val leaves = (1..50).map { leaf(it - 1, it) }
        val after = full.copy(members = accounts + member(51, since = EPOCH))
        assertEquals(refused(Refusal.INVARIANT_BROKEN), commit(0, listOf(inline(add(51)), inline(gce)), after, members = leaves, before = full))
    }

    @Test
    fun aFullRoomTakesANewcomerInTheCommitThatCarriesAPendingLeave() {
        val accounts = (1..50).map { member(it, if (it == 1) Role.ADMIN else Role.MEMBER) }
        val full = RoomPolicy("room", accounts, InvitePolicy.ADMINS, emptyList())
        val leaves = (1..50).map { leaf(it - 1, it) }
        val after = full.without(50).let { it.copy(members = it.members + member(51, since = EPOCH)) }
        val proposals = listOf(ref(49, remove(49)), inline(add(51)), inline(gce))
        assertEquals(Verdict.Accept, commit(0, proposals, after, members = leaves, before = full))
    }

    @Test
    fun moreThanFiveHundredLeavesBreakTheInvariant() {
        val accounts = (1..50).map { member(it, if (it == 1) Role.ADMIN else Role.MEMBER) }
        val full = RoomPolicy("room", accounts, InvitePolicy.ADMINS, emptyList())
        val leaves = (1..50).flatMap { a -> (0 until 10).map { d -> leaf((a - 1) * 10 + d, a, d) } }
        assertEquals(refused(Refusal.INVARIANT_BROKEN), commit(0, listOf(inline(add(1, 99))), null, members = leaves, before = full))
    }

    @Test
    fun historicalAddStaysValidWhenCommitterAndKeyAreRevokedLater() {
        val after = base.copy(members = base.members + member(4, since = EPOCH))
        val revoked = Facts(gone = setOf(key(1).toByteString(), key(4).toByteString()))
        assertEquals(Verdict.Accept, commit(0, listOf(inline(add(4)), inline(gce)), after, revoked))
    }

    @Test
    fun simultaneousLeaveRevocationAndKickBuildOneValidCommit() {
        val facts = Facts(gone = setOf(key(2, 1).toByteString()))
        val proposals = listOf(ref(1, remove(1)), ref(1, remove(3)), inline(remove(2)), inline(gce))
        val after = base.without(3).without(2)
        assertEquals(Verdict.Accept, commit(0, proposals, after, facts))
    }

    @Test
    fun aRemoveNamedTwiceRemovesTheLeafOnce() {
        val proposals = listOf(inline(remove(3)), ref(3, remove(3)))
        assertEquals(Verdict.Accept, commit(1, proposals, null))
    }

    @Test
    fun everyAccountLeavingAtOnceSettlesInCommitsThatPassTheTable() {
        for (accounts in listOf(2, 5)) {
            var policy = RoomPolicy("room", (1..accounts).map { member(it, if (it == 1) Role.ADMIN else Role.MEMBER) }, InvitePolicy.ADMINS, emptyList())
            var leaves = (1..accounts).map { leaf(it - 1, it) }
            while (leaves.size > 1) {
                val committer = leaves.last()
                val leaving = leaves.dropLast(1)
                val proposals = leaving.map { ref(it.index.toInt(), remove(it.index.toInt())) }
                val rest = leaves - leaving.toSet()
                val keep = rest.map { it.account.toByteString() }.toSet()
                var members = policy.members.filter { it.account in keep }
                if (members.none { it.role == Role.ADMIN }) {
                    members =
                        members.map { if (it === members.minBy { m -> m.sinceEpoch }) it.copy(role = Role.ADMIN) else it }
                }
                val next = policy.copy(members = members)
                val verdict = commit(committer.index.toInt(), proposals + inline(gce), next, members = leaves, before = policy)
                assertEquals(Verdict.Accept, verdict, "accounts=$accounts")
                policy = next
                leaves = rest
            }
        }
    }

    @Test
    fun commitFromANonMemberSenderIsRefused() {
        val view = CommitView(ByteArray(32), EPOCH.toULong(), null, baseLeaves, emptyList(), null, roomGroupExtensions(base), listOf(ROOM_POLICY_KIND), false)
        assertEquals(refused(Refusal.AUTHOR_NOT_ALLOWED), RoomRules.commit(roomGroupExtensions(base), view, Facts()))
    }

    private fun welcome(
        policy: RoomPolicy = base,
        members: List<Leaf> = baseLeaves,
        own: Leaf = leaf(1, 2),
        signer: Check = Check.HOLDS,
        facts: LeafFacts = Facts(),
        extensions: List<GroupExtension> = roomGroupExtensions(policy),
    ): Verdict {
        val view = WelcomeView(ByteArray(32), EPOCH.toULong(), leaf(0, 1), own, members, extensions, listOf(ROOM_POLICY_KIND))
        return RoomRules.welcome(own, view, facts) { signer }
    }

    @Test
    fun welcomeOfAValidRoomIsAccepted() {
        assertEquals(Verdict.Accept, welcome())
    }

    @Test
    fun welcomeFromAnUnexpectedSignerIsRefused() {
        assertEquals(refused(Refusal.WELCOME_SIGNER_MISMATCH), welcome(signer = Check.REFUSED))
    }

    @Test
    fun welcomeWithAnotherOwnLeafIsRefused() {
        val view = WelcomeView(ByteArray(32), EPOCH.toULong(), leaf(0, 1), leaf(1, 2, 3), baseLeaves, roomGroupExtensions(base), listOf(ROOM_POLICY_KIND))
        assertEquals(refused(Refusal.OWN_LEAF_MISMATCH), RoomRules.welcome(leaf(1, 2), view, Facts()) { Check.HOLDS })
    }

    @Test
    fun welcomeOfAnAccountGroupIsNotARoom() {
        val account = listOf(GroupExtension(0xF2E0u, byteArrayOf(GROUP_KIND_ACCOUNT) + acct(2)))
        assertEquals(refused(Refusal.GROUP_KIND_MISMATCH), welcome(extensions = account))
    }

    @Test
    fun welcomeWithALeafTheChainDoesNotKnowIsRefused() {
        assertEquals(refused(Refusal.UNKNOWN_DEVICE), welcome(facts = Facts(unknown = setOf(key(3).toByteString()))))
    }

    @Test
    fun welcomeOfABannedOwnAccountIsRefused() {
        val banned = base.copy(bans = listOf(acct(2).toByteString()))
        assertEquals(refused(Refusal.BANNED_ACCOUNT), welcome(policy = banned))
    }

    @Test
    fun welcomeWhoseStoredPolicyNamesAnAccountWithoutLeavesIgnoresIt() {
        assertEquals(Verdict.Accept, welcome(policy = base.copy(members = base.members + member(9, Role.ADMIN))))
    }

    @Test
    fun createdRoomNeedsEverySinceEpochAtCreation() {
        val fresh = RoomPolicy("room", listOf(member(1, Role.ADMIN, 0)), InvitePolicy.ADMINS, emptyList())
        assertEquals(Verdict.Accept, RoomRules.created(roomGroupExtensions(fresh), listOf(leaf(0, 1)), 0))
        assertEquals(refused(Refusal.INVARIANT_BROKEN), RoomRules.created(roomGroupExtensions(fresh), listOf(leaf(0, 1)), 4))
    }

    private fun accountView(proposals: List<ProposalView>, extensions: List<GroupExtension> = accountExt(1), path: Leaf? = null, committer: UInt? = 0u) =
        CommitView(ByteArray(32), 3uL, committer, listOf(leaf(0, 1), leaf(1, 1, 1)), proposals, path, extensions, listOf(0xF2E0u.toUShort()), false)

    private fun accountExt(account: Int) = listOf(GroupExtension(0xF2E0u, byteArrayOf(GROUP_KIND_ACCOUNT) + acct(account)))

    @Test
    fun accountGroupAcceptsOwnDeviceAddRemoveAndPathOnlyCommits() {
        assertEquals(Verdict.Accept, AccountRules.commit(acct(1), accountView(listOf(inline(add(1, 2)))), Facts()))
        assertEquals(Verdict.Accept, AccountRules.commit(acct(1), accountView(listOf(inline(remove(1)))), Facts()))
        assertEquals(Verdict.Accept, AccountRules.commit(acct(1), accountView(emptyList(), path = leaf(0, 1)), Facts()))
    }

    @Test
    fun accountGroupRefusesAnotherAccountsDeviceAndEveryOtherProposal() {
        assertEquals(refused(Refusal.AUTHOR_NOT_ALLOWED), AccountRules.commit(acct(1), accountView(listOf(inline(add(2)))), Facts()))
        assertEquals(refused(Refusal.PROPOSAL_NOT_ALLOWED), AccountRules.commit(acct(1), accountView(listOf(inline(ProposalKind.Update))), Facts()))
        assertEquals(refused(Refusal.PROPOSAL_NOT_ALLOWED), AccountRules.commit(acct(1), accountView(listOf(inline(gce))), Facts()))
        assertEquals(refused(Refusal.UNSUPPORTED_PROPOSAL), AccountRules.commit(acct(1), accountView(listOf(inline(ProposalKind.ReInit))), Facts()))
    }

    @Test
    fun accountGroupRefusesAWrongKindOrAccount() {
        assertEquals(refused(Refusal.GROUP_KIND_MISMATCH), AccountRules.commit(acct(1), accountView(emptyList(), accountExt(2)), Facts()))
        assertEquals(refused(Refusal.GROUP_KIND_MISMATCH), AccountRules.commit(acct(1), accountView(emptyList(), roomGroupExtensions(base)), Facts()))
    }

    @Test
    fun accountGroupWelcomeNeedsASignerOfTheSameAccount() {
        val own = leaf(1, 1, 1)
        val good = WelcomeView(ByteArray(32), 3uL, leaf(0, 1), own, listOf(leaf(0, 1), own), accountExt(1), emptyList())
        assertEquals(Verdict.Accept, AccountRules.welcome(acct(1), own, good, Facts()))
        val foreign = WelcomeView(ByteArray(32), 3uL, leaf(0, 2), own, listOf(leaf(0, 2), own), accountExt(1), emptyList())
        assertEquals(refused(Refusal.WELCOME_SIGNER_MISMATCH), AccountRules.welcome(acct(1), own, foreign, Facts()))
    }
}
