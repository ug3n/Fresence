package app.fresence.client.identity

import app.fresence.client.NextHarness
import app.fresence.client.RecordingLogger
import app.fresence.client.TestClock
import app.fresence.client.awaitModel
import app.fresence.client.runtime.CoreDispatchers
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.RandomSource
import app.fresence.client.scenario
import fresence.content.v1.AccountContent
import fresence.content.v1.AccountEntry
import fresence.content.v1.Card
import fresence.content.v1.Content
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.withTimeoutOrNull
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.junit.ClassRule
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

private val card = LoggedObject(
    "account/main_card/",
    seq = 7,
    Content(account = AccountEntry(name = "main_card", content = AccountContent(main_card = Card(name = "Ann")))),
)

private class CardArrivesDuringARead(private val account: ByteString) : AccountObjects {
    private val arrived = AtomicBoolean()
    private val firstRead = AtomicBoolean(true)
    private val readStarted = CompletableDeferred<Unit>()
    private val finishFirstRead = CountDownLatch(1)
    private val firstReadShown = CompletableDeferred<Unit>()
    private val cardAnnounced = CompletableDeferred<Unit>()

    override val unsentChanged: Flow<Any> = flow {
        emit(Unit)
        firstReadShown.complete(Unit)
    }

    override val changedGroups: Flow<ByteString> = flow {
        readStarted.await()
        arrived.set(true)
        emit(account)
        cardAnnounced.complete(Unit)
    }

    override fun logged(group: ByteString): List<LoggedObject> {
        val held = if (arrived.get()) listOf(card) else emptyList()
        if (firstRead.compareAndSet(true, false)) {
            readStarted.complete(Unit)
            check(finishFirstRead.await(10, TimeUnit.SECONDS)) { "the first read was never let go" }
        }
        return held
    }

    override fun unsent(group: ByteString): Map<String, AccountWrite> = emptyMap()

    override suspend fun write(group: ByteArray, writes: List<AccountWrite>, queued: () -> Unit) = error("nothing is written here")

    suspend fun endTheFirstReadLast() {
        reached(readStarted, "the first read never started")
        reached(cardAnnounced, "the card was never announced")
        finishFirstRead.countDown()
        reached(firstReadShown, "the first read's signal was never taken")
    }

    private suspend fun reached(step: CompletableDeferred<Unit>, otherwise: String) {
        checkNotNull(withTimeoutOrNull(3.seconds) { step.await() }) { otherwise }
    }
}

class AccountDataScenarioTest {
    @Test
    fun aCardThatArrivesDuringAnOlderReadStaysShown() = scenario {
        val phone = harness.device("phone").also { it.createAccount("Ann") }
        val account = checkNotNull(phone.awaitModel { it.me != null }.me).account
        val objects = CardArrivesDuringARead(accountGroupId(account).toByteString())
        val threads = Executors.newFixedThreadPool(4).asCoroutineDispatcher()
        val scope = CoroutineScope(Job() + threads)
        val env = CoreEnv(scope, CoreDispatchers.Default, TestClock(TestCoroutineScheduler()), RecordingLogger())

        val data = AccountData(env, phone.identity, objects, RandomSource { ByteArray(it) }, phone.core.stores.config)
        objects.endTheFirstReadLast()

        val shown = withTimeoutOrNull(5.seconds) { data.content.first { it.main_card != null } }
        scope.cancel()
        threads.close()
        assertEquals("Ann", shown?.main_card?.name)
    }

    companion object {
        @JvmField
        @ClassRule
        val harness = NextHarness()
    }
}
