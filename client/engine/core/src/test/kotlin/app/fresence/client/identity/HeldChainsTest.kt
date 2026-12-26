package app.fresence.client.identity

import app.fresence.client.RecordingLogger
import app.fresence.client.TestClock
import app.fresence.client.aesKey
import app.fresence.client.crypto.ChainState
import app.fresence.client.crypto.SecureRandomSource
import app.fresence.client.crypto.SigningKey
import app.fresence.client.crypto.accountIdOf
import app.fresence.client.crypto.coSignAdd
import app.fresence.client.crypto.linkHash
import app.fresence.client.crypto.signLink
import app.fresence.client.runtime.CoreDispatchers
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.store.AesGcmCipher
import app.fresence.client.store.FileStateStore
import app.fresence.client.store.SyncStore
import app.fresence.client.tempDir
import app.fresence.client.testDispatcher
import app.fresence.client.testEnv
import app.fresence.mls.Leaf
import app.fresence.model.AccountId
import app.fresence.model.DeviceId
import fresence.identity.v1.AddDevice
import fresence.identity.v1.Close
import fresence.identity.v1.Device
import fresence.identity.v1.Genesis
import fresence.identity.v1.Link
import fresence.identity.v1.RevokeDevice
import fresence.identity.v1.SignedLink
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import java.io.File
import java.util.concurrent.CountDownLatch
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private val random = SecureRandomSource()

private class Account(val admin: SigningKey = SigningKey.generate(random)) {
    val genesis: SignedLink = signLink(Link(genesis = Genesis(device = Device(sign_key = admin.publicKey))), admin)
    val id: AccountId = accountIdOf(genesis)
    val links = mutableListOf(genesis)

    fun add(key: SigningKey): Account = also {
        append {
            Link(
                seq = it.size.toLong(),
                prev = linkHash(it.last().link),
                add_device = AddDevice(device = Device(sign_key = key.publicKey), co_sig = coSignAdd(id, key)),
            )
        }
    }

    fun revoke(key: SigningKey): Account = also {
        append { Link(seq = it.size.toLong(), prev = linkHash(it.last().link), revoke_device = RevokeDevice(device_id = key.publicKey)) }
    }

    fun close(): Account = also { append { Link(seq = it.size.toLong(), prev = linkHash(it.last().link), close = Close()) } }

    fun startingFrom(prefix: List<SignedLink>): Account = also {
        links.clear()
        links += prefix
    }

    fun chain(upTo: Int = links.size): ChainState = ChainState.validate(links.take(upTo))

    private fun append(build: (List<SignedLink>) -> Link) {
        links += signLink(build(links), admin)
    }
}

private class FakeChains(var held: ChainState? = null, var fork: Boolean = false, var served: ChainState? = null, var answers: Boolean = true) : ChainFacts {
    var refreshes = 0

    override fun held(account: AccountId): ChainState? = held

    override fun forked(account: AccountId): Boolean = fork

    override suspend fun refresh(account: AccountId): ChainOutcome {
        refreshes++
        if (!answers) return ChainOutcome.NO_ANSWER
        served?.let { held = it }
        return ChainOutcome.ADOPTED
    }
}

private class ParkingDispatcher(private val real: CoroutineDispatcher) : CoroutineDispatcher() {
    var parking = false
    val parked = mutableListOf<Runnable>()

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        if (parking) parked += block else real.dispatch(context, block)
    }

    fun release() {
        parking = false
        parked.forEach { real.dispatch(EmptyCoroutineContext, it) }
        parked.clear()
    }
}

class HeldChainsTest {
    private val b = SigningKey.generate(random)

    @Test
    fun aCallerCancelledWhileAnAdoptedChainIsWrittenStillLeavesTheChangeAnnounced() = runTest {
        val dispatcher = testDispatcher()
        val disk = ParkingDispatcher(dispatcher)
        val env = CoreEnv(backgroundScope + dispatcher, CoreDispatchers(dispatcher, disk), TestClock(testScheduler), RecordingLogger())
        val key = aesKey()
        val sync = SyncStore(env, FileStateStore(File(tempDir(), "sync.pb"), AesGcmCipher { key }, env.log))
        val a = Account().add(b)
        val chains = HeldChains(env, sync) { ChainAnswer.Links(a.links) }
        val announced = mutableListOf<Long?>()
        backgroundScope.launch(dispatcher) { chains.heads.collect { announced += it[a.id]?.seq } }
        runCurrent()
        disk.parking = true
        val caller = launch(dispatcher) { chains.refresh(a.id) }
        runCurrent()
        assertEquals(1, disk.parked.size)

        caller.cancel()
        disk.release()
        runCurrent()

        assertEquals(ChainOutcome.KEPT, chains.refresh(a.id))
        runCurrent()
        assertEquals(listOf(null, a.chain().seq), announced)
    }

    @Test
    fun aCallerCancelledWhileAnotherWriteHoldsTheCacheStillLeavesTheAdoptedChainInIt() = runTest {
        val env = testEnv()
        val key = aesKey()
        val sync = SyncStore(env, FileStateStore(File(tempDir(), "sync.pb"), AesGcmCipher { key }, env.log))
        val a = Account().add(b)
        val chains = HeldChains(env, sync) { ChainAnswer.Links(a.links) }
        val entered = CountDownLatch(1)
        val leave = CountDownLatch(1)
        val other = launch(Dispatchers.Default) {
            sync.update {
                entered.countDown()
                leave.await()
                it
            }
        }
        entered.await()
        val caller = launch { chains.refresh(a.id) }
        runCurrent()

        caller.cancel()
        leave.countDown()
        other.join()
        runCurrent()

        assertEquals(listOf(a.chain().toCache()), sync.state.value.chains)
    }

    @Test
    fun manyAdoptionsInsideASectionTheChangeCollectorWaitsForDoNotHang() = runTest {
        val env = testEnv()
        val key = aesKey()
        val sync = SyncStore(env, FileStateStore(File(tempDir(), "sync.pb"), AesGcmCipher { key }, env.log))
        val accounts = List(20) { Account() }.associateBy { it.id }
        val chains = HeldChains(env, sync) { id -> ChainAnswer.Links(accounts.getValue(id).links) }
        val section = Mutex()
        backgroundScope.launch { chains.heads.collect { section.withLock { } } }
        yield()

        section.withLock {
            accounts.keys.forEach { assertEquals(ChainOutcome.ADOPTED, chains.refresh(it)) }
        }
    }

    @Test
    fun aForkMarkIsStillThereAfterARestartWhenTheServerAnswersHonestlyAgain() = runTest {
        val env = testEnv()
        val key = aesKey()
        val file = File(tempDir(), "sync.pb")
        fun store() = SyncStore(env, FileStateStore(file, AesGcmCipher { key }, env.log))
        val a = Account().add(b)
        val branch = Account(a.admin).startingFrom(a.links.take(1)).add(SigningKey.generate(random))
        var served = a.links.toList()
        val before = HeldChains(env, store()) { ChainAnswer.Links(served) }
        assertEquals(ChainOutcome.ADOPTED, before.refresh(a.id))
        served = branch.links
        assertEquals(ChainOutcome.FORKED, before.refresh(a.id))

        val after = HeldChains(env, store()) { ChainAnswer.Links(a.links) }

        assertTrue(after.forked(a.id))
        assertEquals(ChainOutcome.KEPT, after.refresh(a.id))
        assertTrue(after.forked(a.id))
    }

    @Test
    fun noAnswerKeepsTheHeldChain() {
        val a = Account().add(b)
        assertEquals(ChainOutcome.NO_ANSWER, reconcile(a.id, a.chain(), ChainAnswer.NoAnswer).outcome)
    }

    @Test
    fun serverAnswersNotFoundForAnAdminsChainTheHeldChainIsKept() {
        val a = Account().add(b)
        val result = reconcile(a.id, a.chain(), ChainAnswer.NotFound)
        assertEquals(ChainOutcome.KEPT, result.outcome)
        assertEquals(a.chain().head(), result.chain?.head())
    }

    @Test
    fun notFoundWithNoHeldChainValidatesNoKey() {
        val a = Account()
        assertEquals(ChainOutcome.UNKNOWN, reconcile(a.id, null, ChainAnswer.NotFound).outcome)
        assertEquals(ChainOutcome.UNKNOWN, reconcile(a.id, ChainState.empty(), ChainAnswer.Links(emptyList())).outcome)
    }

    @Test
    fun invalidAnswerIsKeptOutAndTheHeldChainStays() {
        val a = Account().add(b)
        val broken = a.links.dropLast(1) + a.links.last().copy(sig = a.links.first().sig)
        val result = reconcile(a.id, a.chain(1), ChainAnswer.Links(broken))
        assertEquals(ChainOutcome.INVALID, result.outcome)
        assertEquals(0, result.chain?.seq)
    }

    @Test
    fun genesisThatDoesNotHashToTheAccountIdIsInvalid() {
        val a = Account()
        val other = Account()
        assertEquals(ChainOutcome.INVALID, reconcile(a.id, null, ChainAnswer.Links(other.links)).outcome)
    }

    @Test
    fun equalAndPrefixAnswersKeepAndAnExtensionIsAdopted() {
        val a = Account().add(b)
        assertEquals(ChainOutcome.KEPT, reconcile(a.id, a.chain(), ChainAnswer.Links(a.links)).outcome)
        assertEquals(ChainOutcome.KEPT, reconcile(a.id, a.chain(), ChainAnswer.Links(a.links.take(1))).outcome)
        val adopted = reconcile(a.id, a.chain(1), ChainAnswer.Links(a.links))
        assertEquals(ChainOutcome.ADOPTED, adopted.outcome)
        assertEquals(1, adopted.chain?.seq)
        assertEquals(ChainOutcome.ADOPTED, reconcile(a.id, null, ChainAnswer.Links(a.links)).outcome)
    }

    @Test
    fun serverServesADivergentChainTheAccountIsForked() {
        val a = Account().add(b)
        val c = SigningKey.generate(random)
        val branch = Account(a.admin).startingFrom(a.links.take(1)).add(c)
        assertEquals(ChainOutcome.FORKED, reconcile(a.id, a.chain(), ChainAnswer.Links(branch.links)).outcome)
        val longer = branch.add(SigningKey.generate(random))
        assertEquals(ChainOutcome.FORKED, reconcile(a.id, a.chain(), ChainAnswer.Links(longer.links)).outcome)
    }

    @Test
    fun chainThatReAddsARevokedKeyIsRejected() {
        val a = Account().add(b).revoke(b)
        val again = Account(a.admin).startingFrom(a.links).add(b)
        assertEquals(ChainOutcome.INVALID, reconcile(a.id, a.chain(), ChainAnswer.Links(again.links)).outcome)
    }

    @Test
    fun aDivergentShorterChainIsForkedAlsoAfterTheHeldChainWasReloadedFromTheCache() {
        val a = Account().add(b)
        val longer = Account(a.admin).startingFrom(a.links.take(1)).add(b).revoke(b)
        val shorter = Account(a.admin).startingFrom(a.links.take(1)).add(SigningKey.generate(random))
        val reloaded = ChainState.fromCache(longer.chain().toCache())
        assertEquals(ChainOutcome.FORKED, reconcile(a.id, reloaded, ChainAnswer.Links(shorter.links)).outcome)
    }

    @Test
    fun everyOrderOfDeliveryOfTheChainStepsEndsWithTheSameHeldChain() {
        val c = SigningKey.generate(random)
        val a = Account().add(b).add(c).revoke(b)
        val full = a.chain()
        val steps = (1..a.links.size).map { n -> ChainAnswer.Links(a.links.take(n)) }
        val orders = listOf(listOf(0, 1, 2, 3), listOf(3, 0, 1, 2), listOf(2, 3, 1, 0), listOf(1, 3, 2, 0), listOf(3, 2, 1, 0), listOf(0, 3, 0, 2))
        for (order in orders) {
            var held: ChainState? = null
            for (i in order) {
                val r = reconcile(a.id, held, steps[i])
                assertTrue(r.outcome != ChainOutcome.FORKED && r.outcome != ChainOutcome.INVALID, "order $order step $i")
                held = r.chain
            }
            assertEquals(full.head(), held?.head(), "order $order")
        }
    }
}

class ExpectedIdentityTest {
    private val b = SigningKey.generate(random)
    private val c = SigningKey.generate(random)

    private fun leaf(account: AccountId, key: SigningKey) = Leaf(0u, account.bytes.toByteArray(), key.publicKey.toByteArray())

    private fun device(key: SigningKey) = DeviceId(key.publicKey)

    @Test
    fun claimedKeyPackageNamesTheRequestedDeviceOfTheAccount() = runTest {
        val a = Account().add(b).add(c)
        val facts = FakeChains(a.chain())
        val expected = ExpectedIdentity(facts)
        assertEquals(Check.HOLDS, expected.claimed(a.id, device(b), leaf(a.id, b), fresh = false))
        assertEquals(Check.REFUSED, expected.claimed(a.id, device(b), leaf(a.id, c), fresh = false))
        assertEquals(Check.REFUSED, expected.claimed(a.id, device(b), leaf(Account().id, b), fresh = false))
    }

    @Test
    fun claimedKeyOfARevokedDeviceOrClosedOrForkedAccountIsRefused() {
        val a = Account().add(b).revoke(b)
        assertEquals(Check.REFUSED, ExpectedIdentity(FakeChains(a.chain())).claimed(a.id, device(b), leaf(a.id, b), false))
        val closed = Account().add(b).close()
        assertEquals(Check.REFUSED, ExpectedIdentity(FakeChains(closed.chain())).claimed(closed.id, device(b), leaf(closed.id, b), false))
        val live = Account().add(b)
        assertEquals(Check.REFUSED, ExpectedIdentity(FakeChains(live.chain(), fork = true)).claimed(live.id, device(b), leaf(live.id, b), false))
    }

    @Test
    fun anAddedLeafOnlyNeedsTheKeyToBeAddedSoReplayDoesNotDependOnLaterRevocation() {
        val a = Account().add(b).revoke(b)
        val expected = ExpectedIdentity(FakeChains(a.chain()))
        assertEquals(Check.HOLDS, expected.addedLeaf(leaf(a.id, b), fresh = false))
        assertEquals(Check.REFUSED, ExpectedIdentity(FakeChains(a.chain(), fork = true)).addedLeaf(leaf(a.id, b), fresh = false))
    }

    @Test
    fun welcomeSignerMustBeActiveInTheAccountOfTheCase() {
        val a = Account().add(b).add(c).revoke(c)
        val expected = ExpectedIdentity(FakeChains(a.chain()))
        assertEquals(Check.HOLDS, expected.signer(leaf(a.id, b), a.id, false))
        assertEquals(Check.REFUSED, expected.signer(leaf(a.id, c), a.id, false))
        assertEquals(Check.REFUSED, expected.signer(leaf(a.id, b), Account().id, false))
    }

    @Test
    fun updatePathKeepsIdentityAndKey() {
        val a = Account().add(b)
        val expected = ExpectedIdentity(FakeChains(a.chain()))
        assertEquals(Check.HOLDS, expected.updatePath(leaf(a.id, b), leaf(a.id, b)))
        assertEquals(Check.REFUSED, expected.updatePath(leaf(a.id, b), leaf(a.id, c)))
    }

    @Test
    fun messageOfARevokedKeyOrClosedAccountIsDropped() {
        val revoked = Account().add(b).revoke(b)
        assertEquals(Check.REFUSED, ExpectedIdentity(FakeChains(revoked.chain())).message(leaf(revoked.id, b), false))
        val closed = Account().add(b).close()
        assertEquals(Check.REFUSED, ExpectedIdentity(FakeChains(closed.chain())).message(leaf(closed.id, b), false))
        val live = Account().add(b)
        assertEquals(Check.HOLDS, ExpectedIdentity(FakeChains(live.chain())).message(leaf(live.id, b), false))
    }

    @Test
    fun missingFactFetchesFreshAndMergesTheFact() = runTest {
        val a = Account().add(b)
        val facts = FakeChains(held = a.chain(1), served = a.chain())
        val expected = ExpectedIdentity(facts)
        val verdict = expected.resolve(a.id) { fresh -> expected.claimed(a.id, device(b), leaf(a.id, b), fresh) }
        assertEquals(Check.HOLDS, verdict)
        assertEquals(1, facts.refreshes)
    }

    @Test
    fun missingFactWithNoAnswerRetriesAndWithAnAnswerLackingItRefuses() = runTest {
        val a = Account()
        val silent = FakeChains(held = a.chain(), answers = false)
        val expectedSilent = ExpectedIdentity(silent)
        assertEquals(Check.RETRY, expectedSilent.resolve(a.id) { fresh -> expectedSilent.addedLeaf(leaf(a.id, b), fresh) })
        val answering = FakeChains(held = a.chain())
        val expectedAnswering = ExpectedIdentity(answering)
        assertEquals(Check.REFUSED, expectedAnswering.resolve(a.id) { fresh -> expectedAnswering.addedLeaf(leaf(a.id, b), fresh) })
        assertNotNull(answering.held)
    }

    @Test
    fun aWelcomeWhileTheSignersChainIsUnavailableIsRetriedAndAcceptedWhenTheChainArrives() = runTest {
        val a = Account().add(b)
        val facts = FakeChains(held = a.chain(1), served = a.chain(), answers = false)
        val expected = ExpectedIdentity(facts)
        assertEquals(Check.RETRY, expected.resolve(a.id) { fresh -> expected.signer(leaf(a.id, b), a.id, fresh) })
        facts.answers = true
        assertEquals(Check.HOLDS, expected.resolve(a.id) { fresh -> expected.signer(leaf(a.id, b), a.id, fresh) })
    }

    @Test
    fun aCounterfeitWelcomeSignedByARevokedSiblingAlreadyRemovedEverywhereIsRefused() = runTest {
        val a = Account().add(b).add(c).revoke(c)
        val expected = ExpectedIdentity(FakeChains(a.chain()))
        assertEquals(Check.REFUSED, expected.resolve(a.id) { fresh -> expected.signer(leaf(a.id, c), a.id, fresh) })
    }

    @Test
    fun aWelcomeWhoseSignerWasRevokedBeforeTheFetchIsRefusedAfterTheFreshChain() = runTest {
        val a = Account().add(b).add(c)
        val facts = FakeChains(held = a.chain(2), served = Account(a.admin).startingFrom(a.links).revoke(c).chain())
        val expected = ExpectedIdentity(facts)
        assertEquals(Check.REFUSED, expected.resolve(a.id) { fresh -> expected.signer(leaf(a.id, c), a.id, fresh) })
        assertEquals(1, facts.refreshes)
    }

    @Test
    fun aClosedAccountSignsNoWelcomeIsClaimedNoKeyPackageAndItsLeavesAreGone() {
        val a = Account().add(b).close()
        val expected = ExpectedIdentity(FakeChains(a.chain()))
        assertEquals(Check.REFUSED, expected.signer(leaf(a.id, b), a.id, false))
        assertEquals(Check.REFUSED, expected.claimed(a.id, device(b), leaf(a.id, b), false))
        assertEquals(Check.REFUSED, expected.message(leaf(a.id, b), false))
        assertEquals(Check.HOLDS, IdentityLeafFacts(expected, FakeChains(a.chain()), false).gone(leaf(a.id, b)))
        assertEquals(Check.NEEDS_FRESH, IdentityLeafFacts(expected, FakeChains(Account().add(b).chain()), false).gone(leaf(a.id, b)))
        assertEquals(Check.REFUSED, IdentityLeafFacts(expected, FakeChains(Account().add(b).chain()), true).gone(leaf(a.id, b)))
    }
}
