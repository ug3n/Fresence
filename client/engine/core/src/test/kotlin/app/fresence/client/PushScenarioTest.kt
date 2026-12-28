package app.fresence.client

import app.fresence.client.delivery.StreamLink
import app.fresence.model.LocalFile
import app.fresence.model.MediaItem
import app.fresence.model.MediaKind
import app.fresence.model.RoomId
import com.squareup.wire.GrpcCall
import com.squareup.wire.GrpcStreamingCall
import fresence.delivery.v1.ChainNotice
import fresence.delivery.v1.ClearPushTargetRequest
import fresence.delivery.v1.ClearPushTargetResponse
import fresence.delivery.v1.DeliveryServiceClient
import fresence.delivery.v1.PushProvider
import fresence.delivery.v1.SetPushTargetRequest
import fresence.delivery.v1.SetPushTargetResponse
import fresence.delivery.v1.SubscribeRequest
import fresence.delivery.v1.SubscribeResponse
import fresence.identity.v1.AccountServiceClient
import fresence.identity.v1.GetChainRequest
import fresence.identity.v1.GetChainResponse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okio.ByteString.Companion.toByteString
import org.junit.ClassRule
import java.io.File
import java.io.IOException
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlin.time.measureTime

private val FCM = PushProvider.PUSH_PROVIDER_FCM
private const val CLEAR = "clear"
private val STRANGER = ByteArray(32) { 7 }.toByteString()
private const val HELD_DOWNLOAD_SECONDS = 30L

private class PushCalls(private val real: DeliveryServiceClient) : DeliveryServiceClient by real {
    val calls = Collections.synchronizedList(mutableListOf<String>())
    val times = Collections.synchronizedList(mutableListOf<Duration>())
    val failNext = AtomicInteger()

    override fun SetPushTarget(): GrpcCall<SetPushTargetRequest, SetPushTargetResponse> {
        val call = real.SetPushTarget()
        return object : GrpcCall<SetPushTargetRequest, SetPushTargetResponse> by call {
            override suspend fun execute(request: SetPushTargetRequest): SetPushTargetResponse {
                calls += request.token
                times += PushScenarioTest.harness.pace.now()
                if (failNext.getAndDecrement() > 0) throw IOException("temporarily unavailable")
                return call.execute(request)
            }
        }
    }

    override fun ClearPushTarget(): GrpcCall<ClearPushTargetRequest, ClearPushTargetResponse> {
        val call = real.ClearPushTarget()
        return object : GrpcCall<ClearPushTargetRequest, ClearPushTargetResponse> by call {
            override suspend fun execute(request: ClearPushTargetRequest): ClearPushTargetResponse {
                calls += CLEAR
                return call.execute(request)
            }
        }
    }
}

class PushScenarioTest {
    @Test
    fun aWishedTargetIsRetriedReplacedAndCleared() = scenario {
        lateinit var push: PushCalls
        val phone = harness.device("Phone", wrapFeedService = { PushCalls(it).also { rpc -> push = rpc } })
        phone.core.setPushTarget(FCM, "push-old")
        phone.createAccount("Anna")
        val device = checkNotNull(phone.awaitModel { it.me != null }.me).device
        harness.awaitOutside("registered target", AWAIT_CEILING, { harness.pushToken(device) }) { it == "push-old" }

        // A stream that connects cuts a retry wait short, so the waits are measured on a stream already connected.
        withTimeout(AWAIT_CEILING) { phone.delivery.state.first { it.link is StreamLink.Online } }
        push.failNext.set(2)
        phone.core.setPushTarget(FCM, "push-new")
        harness.awaitOutside("replaced target", AWAIT_CEILING, { harness.pushToken(device) }) { it == "push-new" }
        val (firstWait, secondWait) = push.times.takeLast(3).zipWithNext { a, b -> b - a }
        assertTrue(firstWait >= 500.milliseconds && secondWait >= 1.seconds, "$firstWait, $secondWait")

        phone.core.clearPushTarget()
        harness.awaitOutside("cleared target", AWAIT_CEILING, { harness.pushToken(device) }) { it.isEmpty() }
        assertEquals(listOf("push-old", "push-new", "push-new", "push-new", CLEAR), push.calls.toList())
    }

    @Test
    fun aWishSurvivesARestartAndIsNotSentAgainOnceSynced() = scenario {
        val phone = harness.device("Phone")
        phone.createAccount("Anna")
        val device = checkNotNull(phone.awaitModel { it.me != null }.me).device
        harness.setOffline(true)
        try {
            phone.core.setPushTarget(FCM, "push-offline")
            phone.stop()
        } finally {
            harness.setOffline(false)
        }
        assertEquals("", harness.pushToken(device))

        lateinit var second: PushCalls
        val back = harness.device("Phone", home = phone.home, wrapFeedService = { PushCalls(it).also { rpc -> second = rpc } })
        harness.awaitOutside("target after restart", AWAIT_CEILING, { harness.pushToken(device) }) { it == "push-offline" }
        withTimeout(AWAIT_CEILING) { back.core.stores.sync.state.first { it.push_target?.synced == true } }
        back.stop()

        lateinit var third: PushCalls
        val again = harness.device("Phone", home = phone.home, wrapFeedService = { PushCalls(it).also { rpc -> third = rpc } })
        withTimeout(AWAIT_CEILING) { again.delivery.state.first { it.link is StreamLink.Online } }
        assertEquals(listOf("push-offline"), second.calls.toList())
        assertEquals(emptyList(), third.calls.toList())
    }

    @Test
    fun aDeviceThatNeverWantedATargetSendsNothing() = scenario {
        lateinit var push: PushCalls
        val desktop = harness.device("Desktop", wrapFeedService = { PushCalls(it).also { rpc -> push = rpc } })
        desktop.createAccount("Anna")
        withTimeout(AWAIT_CEILING) { desktop.delivery.state.first { it.link is StreamLink.Online } }
        desktop.core.clearPushTarget()
        assertFails { harness.awaitOutside("a push target call", 2.seconds, { push.calls.size }) { it > 0 } }
        assertEquals(emptyList(), push.calls.toList())
    }

    @Test
    fun syncOnceReturnsWhilePhotosAreStillDownloading() = scenario {
        val sent = annPostsToSleepingBob(notify = false)
        val release = CountDownLatch(1)
        val back = harness.device("Bob", platform = "android", home = sent.bob.home, start = false, wrapMediaHttp = { held(it, release) })
        try {
            val took = measureTime { back.core.syncOnce(20.seconds) }
            assertTrue(took < 10.seconds, took.toString())
            assertEquals(0, back.log.events.count { it == "warn:sync_once_timed_out" })
            val media = back.awaitModel { it.media.items[sent.room].orEmpty().isNotEmpty() }.media
            assertEquals(listOf(sent.item.ref.id), media.items.getValue(sent.room).map { it.ref.id })
            assertFalse(sent.item.ref.id in media.files)
        } finally {
            release.countDown()
        }
    }

    @Test
    fun aWakeReturnsWithTheNotifiedPhotoOnDisk() = scenario {
        val sent = annPostsToSleepingBob(notify = true)
        val back = harness.device("Bob", platform = "android", home = sent.bob.home, start = false)
        back.core.syncOnce(20.seconds)
        val path = back.core.media.state.value.files[sent.item.ref.id]
        assertTrue(path != null && File(path).isFile, path)
    }

    @Test
    fun aSubscribeCutByAOneShotSyncLogsThatTheSyncStoppedWantingIt() = scenario {
        val sent = annPostsToSleepingBob(notify = false)
        val back = harness.device("Bob", platform = "android", home = sent.bob.home, start = false)

        back.core.syncOnce(20.seconds)

        back.log.awaitCount(3, "info:delivery_stream_wanted")
        val changes = back.log.fields("info:delivery_stream_wanted").map { listOf(it["wanted"], it["sync_once"], it["held"]) }
        assertEquals(listOf(listOf(false, false, false), listOf(true, true, false), listOf(false, false, false)), changes)
    }

    @Test
    fun aDownloadThatNeverFinishesDoesNotHoldTheWakePastItsTimeout() = scenario {
        val sent = annPostsToSleepingBob(notify = true)
        val release = CountDownLatch(1)
        val back = harness.device("Bob", platform = "android", home = sent.bob.home, start = false, wrapMediaHttp = { held(it, release) })
        try {
            val took = measureTime { back.core.syncOnce(5.seconds) }
            assertTrue(took < 7.seconds, took.toString())
            assertEquals(1, back.log.events.count { it == "info:sync_once_media_pending" })
            assertFalse(sent.item.ref.id in back.core.media.state.value.files)
        } finally {
            release.countDown()
        }
    }

    @Test
    fun aPostAnEarlierWakeCouldNotDownloadDoesNotHoldTheNextWake() = scenario {
        val sent = annPostsToSleepingBob(notify = true)
        val release = CountDownLatch(1)
        try {
            val first = harness.device("Bob", platform = "android", home = sent.bob.home, start = false, wrapMediaHttp = { held(it, release) })
            first.core.syncOnce(3.seconds)
            assertEquals(1, first.log.events.count { it == "info:sync_once_media_pending" })
            first.stop()

            val next = harness.device("Bob", platform = "android", home = sent.bob.home, start = false, wrapMediaHttp = { held(it, release) })
            val took = measureTime { next.core.syncOnce(10.seconds) }
            assertTrue(took < 5.seconds, took.toString())
            assertEquals(0, next.log.events.count { it == "info:sync_once_media_pending" })
        } finally {
            release.countDown()
        }
    }

    @Test
    fun aWakeSyncReturnsWithoutAQuietWindow() = scenario {
        val sent = annPostsToSleepingBob(notify = false)
        val back = harness.device("Bob", platform = "android", home = sent.bob.home, start = false)
        val before = back.core.stores.sync.state.value.synced_at
        val cursorAt = MutableStateFlow<TimeMark?>(null)
        val watch = launch(start = CoroutineStart.UNDISPATCHED) {
            back.core.stores.sync.state.first { it.synced_at != before }
            cursorAt.value = TimeSource.Monotonic.markNow()
        }
        back.core.syncOnce(20.seconds)
        val afterCursor = cursorAt.value?.elapsedNow() ?: Duration.ZERO
        watch.join()
        assertTrue(afterCursor < 300.milliseconds, afterCursor.toString())
    }

    @Test
    fun aWakeSyncThatOutrunsTheStreamStillMovesTheCursor() = scenario {
        val sent = annPostsToSleepingBob(notify = false)
        val back = harness.device(
            "Bob",
            platform = "android",
            home = sent.bob.home,
            start = false,
            wrapStream = ::noticingTheStranger,
            wrapAccountService = ::neverAnsweringForTheStranger,
        )
        val before = back.core.stores.sync.state.value.synced_at

        back.core.syncOnce(20.seconds)

        assertNotEquals(before, back.core.stores.sync.state.value.synced_at)
    }

    private fun noticingTheStranger(real: DeliveryServiceClient): DeliveryServiceClient = object : DeliveryServiceClient by real {
        override fun Subscribe(): GrpcStreamingCall<SubscribeRequest, SubscribeResponse> {
            val call = real.Subscribe()
            return object : GrpcStreamingCall<SubscribeRequest, SubscribeResponse> by call {
                override fun executeIn(scope: CoroutineScope): Pair<SendChannel<SubscribeRequest>, ReceiveChannel<SubscribeResponse>> {
                    val notices = Channel<SubscribeResponse>(Channel.UNLIMITED)
                    notices.trySend(SubscribeResponse(chain_notice = ChainNotice(account_id = STRANGER, seq = 1)))
                    return Channel<SubscribeRequest>(Channel.UNLIMITED) to notices
                }
            }
        }
    }

    private fun neverAnsweringForTheStranger(real: AccountServiceClient): AccountServiceClient = object : AccountServiceClient by real {
        override fun GetChain(): GrpcCall<GetChainRequest, GetChainResponse> {
            val call = real.GetChain()
            return object : GrpcCall<GetChainRequest, GetChainResponse> by call {
                override suspend fun execute(request: GetChainRequest): GetChainResponse =
                    if (request.account_id == STRANGER) awaitCancellation() else call.execute(request)
            }
        }
    }

    private class Sent(val bob: TestDevice, val room: RoomId, val item: MediaItem)

    private suspend fun annPostsToSleepingBob(notify: Boolean): Sent {
        val ann = harness.device("Anna")
        ann.createAccount("Anna")
        val room = ann.createRoom("Home")
        val bob = harness.device("Bob", platform = "android")
        bob.createAccount("Bob")
        bob.join(ann.invite(room, 1, 1.days))
        ann.awaitModel { m -> m.rooms.any { it.id == room && it.members.size == 2 } }
        bob.core.syncOnce(20.seconds)
        bob.awaitModel { m -> m.rooms.any { it.id == room && !it.joining } }
        bob.stop()
        val photo = File.createTempFile("push-photo", ".jpg").apply { deleteOnExit() }
        photo.writeBytes(byteArrayOf(-1, -40, -1, -64, 0, 17, 8, 1, -32, 2, -128, 3, 1, 34, 0, 2, 17, 1) + ByteArray(10_000))
        ann.post(LocalFile(photo.path), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = notify)
        val item = ann.awaitModel { it.media.items[room].orEmpty().size == 1 }.media.items.getValue(room).single()
        return Sent(bob, room, item)
    }

    private fun held(client: OkHttpClient, release: CountDownLatch): OkHttpClient = client.newBuilder().addInterceptor { chain ->
        if (chain.request().method == "GET") release.await(HELD_DOWNLOAD_SECONDS, TimeUnit.SECONDS)
        chain.proceed(chain.request())
    }.build()

    @Test
    fun coldSyncCatchesAPhotoAndArrivalWithoutChangingPresenceAndCloses() = scenario {
        val ann = harness.device("Anna")
        ann.createAccount("Anna")
        ann.core.setPresent(true)
        val room = ann.createRoom("Home")
        val bob = harness.device("Bob", platform = "android")
        bob.createAccount("Bob")
        bob.join(ann.invite(room, 1, 1.days))
        ann.awaitModel { m -> m.rooms.any { it.id == room && it.members.size == 2 } }
        bob.core.syncOnce(20.seconds)
        bob.awaitModel { m -> m.rooms.any { it.id == room && !it.joining } }
        val bobId = checkNotNull(bob.awaitModel { it.me != null }.me).account
        bob.stop()

        val photo = File.createTempFile("push-photo", ".jpg").apply { deleteOnExit() }
        photo.writeBytes(byteArrayOf(-1, -40, -1, -64, 0, 17, 8, 1, -32, 2, -128, 3, 1, 34, 0, 2, 17, 1) + ByteArray(10_000))
        ann.post(LocalFile(photo.path), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = true)
        val posted = ann.awaitModel { it.media.items[room].orEmpty().size == 1 }.media.items.getValue(room).single()

        val back = harness.device("Bob", platform = "android", home = bob.home, start = false)
        val online = MutableStateFlow(false)
        val watching = launch(start = CoroutineStart.UNDISPATCHED) {
            ann.model.collect { if (it.people[bobId]?.online == true) online.value = true }
        }
        val arrived = MutableStateFlow(false)
        val arrivals = launch(start = CoroutineStart.UNDISPATCHED) {
            back.core.postArrivals.collect { if (it.item.ref.id == posted.ref.id) arrived.value = true }
        }
        back.core.syncOnce(20.seconds)

        assertEquals(listOf(posted.ref.id), back.model.value.media.items.getValue(room).map { it.ref.id })
        withTimeout(AWAIT_CEILING) { arrived.first { it } }
        withTimeout(AWAIT_CEILING) { back.delivery.state.first { it.link == StreamLink.Idle } }
        assertFalse(online.value)
        assertFalse(ann.model.value.people[bobId]?.online == true)
        watching.cancelAndJoin()
        arrivals.cancelAndJoin()
    }

    @Test
    fun anOpenStreamIsANoopAndATimedOutSyncEndsQuietlyAndClosesItsStream() = scenario {
        val desktop = harness.device("Desktop")
        desktop.createAccount("Anna")
        withTimeout(AWAIT_CEILING) { desktop.delivery.state.first { it.link is StreamLink.Online } }
        val before = desktop.delivery.state.value.link
        desktop.core.syncOnce(1.seconds)
        assertTrue(before === desktop.delivery.state.value.link)

        val phone = harness.device("Phone", platform = "android")
        phone.createAccount("Bob")
        harness.setOffline(true)
        try {
            phone.core.syncOnce(1.seconds)
            assertEquals(1, phone.log.events.count { it == "warn:sync_once_timed_out" })
            withTimeout(AWAIT_CEILING) { phone.delivery.state.first { it.link == StreamLink.Idle } }
        } finally {
            harness.setOffline(false)
        }
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(pace = TestPace(), quick = true)
    }
}
