package app.fresence.client.identity

import app.fresence.client.crypto.ChainState
import app.fresence.client.crypto.ChainViolation
import app.fresence.client.crypto.accountIdOf
import app.fresence.client.crypto.openLink
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.store.SyncStore
import app.fresence.model.AccountId
import fresence.identity.v1.SignedLink
import fresence.local.v1.SyncCache
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

sealed interface ChainAnswer {
    data object NoAnswer : ChainAnswer

    data object NotFound : ChainAnswer

    class Links(val links: List<SignedLink>) : ChainAnswer
}

fun interface ChainSource {
    suspend fun fetch(account: AccountId): ChainAnswer
}

enum class ChainOutcome { KEPT, ADOPTED, FORKED, NO_ANSWER, INVALID, UNKNOWN }

interface ChainFacts {
    fun held(account: AccountId): ChainState?

    fun forked(account: AccountId): Boolean

    suspend fun refresh(account: AccountId): ChainOutcome
}

internal class Reconciled(val outcome: ChainOutcome, val chain: ChainState?)

// The first matching row applies.
internal fun reconcile(account: AccountId, held: ChainState?, answer: ChainAnswer): Reconciled {
    val keep = held?.takeIf { it.started }
    val absent = Reconciled(if (keep == null) ChainOutcome.UNKNOWN else ChainOutcome.KEPT, keep)
    val links = when (answer) {
        ChainAnswer.NoAnswer -> return Reconciled(ChainOutcome.NO_ANSWER, keep)
        ChainAnswer.NotFound -> return absent
        is ChainAnswer.Links -> answer.links
    }
    if (links.isEmpty()) return absent
    val candidate = try {
        ChainState.validate(links)
    } catch (e: ChainViolation) {
        return Reconciled(ChainOutcome.INVALID, keep)
    }
    if (accountIdOf(links.first()) != account) return Reconciled(ChainOutcome.INVALID, keep)
    if (keep == null) return Reconciled(ChainOutcome.ADOPTED, candidate)
    return compared(keep, candidate)
}

private fun compared(keep: ChainState, candidate: ChainState): Reconciled {
    val (heldSeq, heldHead) = keep.head()
    return when {
        candidate.seq > heldSeq -> if (candidate.hashAt(heldSeq) == heldHead) Reconciled(ChainOutcome.ADOPTED, candidate) else forked(keep)
        candidate.seq == heldSeq -> if (candidate.head().second == heldHead) Reconciled(ChainOutcome.KEPT, keep) else forked(keep)
        else -> keep.hashAt(candidate.seq).let { prefix ->
            if (prefix == null ||
                prefix == candidate.head().second
            ) {
                Reconciled(ChainOutcome.KEPT, keep)
            } else {
                forked(keep)
            }
        }
    }
}

private fun forked(held: ChainState) = Reconciled(ChainOutcome.FORKED, held)

// The longest valid started chain per account this device has seen, and the accounts whose server answer diverged from
// it. A fork mark is stored and never cleared: a later honest answer does not undo what the server once served.
class HeldChains(private val env: CoreEnv, private val sync: SyncStore, private val source: ChainSource) : ChainFacts {
    private val refreshing = Mutex()
    private val held = MutableStateFlow(sync.state.value.chains.associate { AccountId(it.account_id) to ChainState.fromCache(it) })
    private val mutableForks = MutableStateFlow(sync.state.value.forked_accounts.mapTo(mutableSetOf()) { AccountId(it) }.toSet())

    // Revocations and closes are read from it: a state, so a watcher that was not there misses none.
    val heads: StateFlow<Map<AccountId, ChainState>> = held.asStateFlow()

    val forks: StateFlow<Set<AccountId>> = mutableForks.asStateFlow()

    override fun held(account: AccountId): ChainState? = held.value[account]

    fun all(): Map<AccountId, ChainState> = held.value

    override fun forked(account: AccountId): Boolean = account in mutableForks.value

    override suspend fun refresh(account: AccountId): ChainOutcome = refreshing.withLock {
        val result = reconcile(account, held(account), source.fetch(account))
        when (result.outcome) {
            ChainOutcome.ADOPTED -> adopt(account, checkNotNull(result.chain))
            ChainOutcome.FORKED -> {
                markForked(account)
                env.log.error("identity_chain_forked", "account_id" to account.bytes.hex())
            }
            ChainOutcome.INVALID -> env.log.warn("chain_invalid", "account_id" to account.bytes.hex())
            ChainOutcome.KEPT, ChainOutcome.NO_ANSWER, ChainOutcome.UNKNOWN -> Unit
        }
        result.outcome
    }

    // The server accepted this link of this device, so it is held without asking for the chain back.
    suspend fun accept(account: AccountId, link: SignedLink) = refreshing.withLock {
        val chain = held(account)?.takeIf { it.head().second == openLink(link).prev } ?: return@withLock
        adopt(account, chain.append(link))
    }

    private suspend fun adopt(account: AccountId, chain: ChainState) {
        held.update { it + (account to chain) }
        persist { cache -> cache.copy(chains = cache.chains.filter { AccountId(it.account_id) != account } + chain.toCache()) }
    }

    private suspend fun markForked(account: AccountId) {
        val marked = mutableForks.updateAndGet { it + account }
        persist { cache -> cache.copy(forked_accounts = marked.map { it.bytes }) }
    }

    // A cancelled caller must not leave the cache behind what is already published; the write itself stays cancellable,
    // the store's own writer repeats it.
    private suspend fun persist(edit: (SyncCache) -> SyncCache) {
        withContext(NonCancellable) { sync.update(edit) }
        sync.flush()
    }
}
