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
import fresence.content.v1.Device
import fresence.content.v1.DeviceKind
import fresence.content.v1.Incognito
import fresence.content.v1.PrivateContent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.withTimeoutOrNull
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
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
    "account/main_card",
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

private fun mainCard(card: Card) = Content(account = AccountEntry(name = "main_card", content = AccountContent(main_card = card)))

// The queued rename is merged over the card of another own device while the next edit is on its way to the queue.
private class QueueMovesUnderAnEdit : AccountObjects {
    val written = mutableListOf<Content>()
    private var queued = mainCard(Card(name = "Anna"))

    override val unsentChanged: Flow<Any> = emptyFlow()

    override val changedGroups: Flow<ByteString> = emptyFlow()

    override fun logged(group: ByteString) = listOf(card)

    override fun unsent(group: ByteString) = mapOf(card.key to AccountWrite(queued, card.seq, Card(name = "Ann")))

    override suspend fun write(group: ByteArray, writes: List<AccountWrite>, queued: () -> Unit) {
        if (writes.single().madeOver != this.queued || this.queued == mainCard(Card(name = "Anna"))) {
            this.queued = mainCard(Card(name = "Anna", incognito = Incognito(note = "away")))
            throw QueueMoved()
        }
        written += writes.single().content
        queued()
    }
}

private fun listed(device: Device) = Content(
    account = AccountEntry(name = "devices", key = device.device_id.hex(), content = AccountContent(devices = listOf(device))),
)

private class Holding(vararg devices: Device) : AccountObjects {
    val written = mutableListOf<Content>()
    private val objects = listOf(card) + devices.map { LoggedObject("account/devices/${it.device_id.hex()}", seq = 8, listed(it)) }

    override val unsentChanged: Flow<Any> = flowOf(Unit)

    override val changedGroups: Flow<ByteString> = emptyFlow()

    override fun logged(group: ByteString) = objects

    override fun unsent(group: ByteString): Map<String, AccountWrite> = emptyMap()

    override suspend fun write(group: ByteArray, writes: List<AccountWrite>, queued: () -> Unit) {
        written += writes.map { it.content }
        queued()
    }
}

class AccountDataScenarioTest {
    @Test
    fun anUpdatedAppSaysItSendsReadingsAndKeepsTheNameItsDeviceWasGiven() = scenario {
        val phone = harness.device("phone").also { it.createAccount("Ann") }
        phone.awaitModel { it.me != null }
        val own = Device(device_id = "own".encodeUtf8(), name = "Pocket", kind = DeviceKind.DEVICE_KIND_PHONE)
        val other = Device(device_id = "other".encodeUtf8(), name = "Desk", kind = DeviceKind.DEVICE_KIND_DESKTOP)
        val objects = Holding(own, other)
        val scope = CoroutineScope(Job())
        val env = CoreEnv(scope, CoreDispatchers.Default, TestClock(TestCoroutineScheduler()), RecordingLogger())

        AccountData(env, phone.identity, objects, RandomSource { ByteArray(it) }, phone.core.stores.config)
            .listOwnDevice(own.copy(name = "Pixel 8"))
        scope.cancel()

        val id = own.device_id.hex()
        val sends = AccountEntry(name = "sends_readings", key = id, private_content = PrivateContent(sends_readings = mapOf(id to true)))
        assertEquals(listOf(Content(account = sends)), objects.written)
    }

    @Test
    fun anEditIsMadeAgainWhenTheQueuedOneUnderItTookAnotherDevicesChange() = scenario {
        val phone = harness.device("phone").also { it.createAccount("Ann") }
        phone.awaitModel { it.me != null }
        val objects = QueueMovesUnderAnEdit()
        val scope = CoroutineScope(Job())
        val env = CoreEnv(scope, CoreDispatchers.Default, TestClock(TestCoroutineScheduler()), RecordingLogger())

        AccountData(env, phone.identity, objects, RandomSource { ByteArray(it) }, phone.core.stores.config).rename("Annie")
        scope.cancel()

        assertEquals(listOf(mainCard(Card(name = "Annie", incognito = Incognito(note = "away")))), objects.written)
    }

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
