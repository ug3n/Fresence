package app.fresence.client.identity

import app.fresence.client.crypto.ChainState
import app.fresence.mls.Leaf
import app.fresence.model.AccountId
import app.fresence.model.DeviceId
import okio.ByteString.Companion.toByteString

// added: the key belongs to the account (revoked later counts, a replay of an old Add
// stays valid); gone: the key is revoked or the account closed.
interface LeafFacts {
    fun added(leaf: Leaf): Check

    fun gone(leaf: Leaf): Check

    fun message(leaf: Leaf): Check

    fun missed(): Set<AccountId>
}

class IdentityLeafFacts(private val expected: ExpectedIdentity, private val chains: ChainFacts, private val fresh: Boolean) : LeafFacts {
    private val missed = LinkedHashSet<AccountId>()

    override fun added(leaf: Leaf): Check = expected.addedLeaf(leaf, fresh).also {
        if (it == Check.NEEDS_FRESH) missed += AccountId(leaf.account.toByteString())
    }

    override fun message(leaf: Leaf): Check = expected.message(leaf, fresh).also {
        if (it == Check.NEEDS_FRESH) missed += AccountId(leaf.account.toByteString())
    }

    override fun missed(): Set<AccountId> = missed

    override fun gone(leaf: Leaf): Check {
        val account = AccountId(leaf.account.toByteString())
        val chain = chains.held(account)
        if (chain != null && (chain.closed || chain.revoked(DeviceId(leaf.key.toByteString())))) return Check.HOLDS
        if (fresh) return Check.REFUSED
        missed += account
        return Check.NEEDS_FRESH
    }
}

enum class Check {
    HOLDS,
    REFUSED,

    // The held chain lacks the fact: fetch the chain and ask again with fresh = true.
    NEEDS_FRESH,

    // The fresh fetch had no answer: roll the processing back and retry it.
    RETRY,
}

// Expected identity per operation (RFC 9420 section 5.3.1), read from the held chains. Active means added, not
// revoked, account not closed and not forked.
class ExpectedIdentity(private val chains: ChainFacts) {
    fun claimed(requestedAccount: AccountId, requested: DeviceId, leaf: Leaf, fresh: Boolean): Check =
        if (leaf.account.toByteString() != requestedAccount.bytes || leaf.key.toByteString() != requested.bytes) {
            Check.REFUSED
        } else {
            fact(leaf, fresh, holds = active(leaf))
        }

    fun addedLeaf(leaf: Leaf, fresh: Boolean): Check = fact(leaf, fresh, allowForked = false) { true }

    fun signer(signer: Leaf, accountOfCase: AccountId, fresh: Boolean): Check =
        if (signer.account.toByteString() != accountOfCase.bytes) Check.REFUSED else fact(signer, fresh, holds = active(signer))

    fun updatePath(replaced: Leaf, path: Leaf): Check = if (replaced.account.contentEquals(path.account) &&
        replaced.key.contentEquals(path.key)
    ) {
        Check.HOLDS
    } else {
        Check.REFUSED
    }

    // A message from a revoked key or a closed account is dropped. An unknown account or key asks for a fresh chain.
    fun message(sender: Leaf, fresh: Boolean): Check {
        val chain = chains.held(AccountId(sender.account.toByteString()))
        val device = DeviceId(sender.key.toByteString())
        return when {
            chain == null || !chain.started || !chain.owns(device) -> if (fresh) Check.REFUSED else Check.NEEDS_FRESH
            chain.revoked(device) || chain.closed -> Check.REFUSED
            else -> Check.HOLDS
        }
    }

    suspend fun resolve(account: AccountId, check: (fresh: Boolean) -> Check): Check {
        val first = check(false)
        if (first != Check.NEEDS_FRESH) return first
        return when (chains.refresh(account)) {
            ChainOutcome.NO_ANSWER -> Check.RETRY
            else -> check(true)
        }
    }

    private fun active(chain: ChainState, device: DeviceId, account: AccountId): Boolean = chain.isActive(device) && !chain.closed && !chains.forked(account)

    private fun active(leaf: Leaf): (ChainState) -> Boolean {
        val account = AccountId(leaf.account.toByteString())
        val device = DeviceId(leaf.key.toByteString())
        return { chain -> active(chain, device, account) }
    }

    private fun fact(leaf: Leaf, fresh: Boolean, allowForked: Boolean = true, holds: (ChainState) -> Boolean): Check {
        val account = AccountId(leaf.account.toByteString())
        if (!allowForked && chains.forked(account)) return Check.REFUSED
        val chain = chains.held(account)
        return when {
            chain == null || !chain.started || !chain.owns(DeviceId(leaf.key.toByteString())) -> if (fresh) Check.REFUSED else Check.NEEDS_FRESH
            holds(chain) -> Check.HOLDS
            else -> Check.REFUSED
        }
    }
}
