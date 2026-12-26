package app.fresence.client.delivery

import app.fresence.client.TestEpoch
import app.fresence.client.aesKey
import app.fresence.client.crypto.wireOf
import app.fresence.client.runtime.ServerClock
import app.fresence.client.store.AesGcmCipher
import app.fresence.client.store.FileStateStore
import app.fresence.client.store.SyncStore
import app.fresence.client.tempDir
import app.fresence.client.testEnv
import app.fresence.model.NoticeId
import app.fresence.model.ServerNoticeView
import fresence.delivery.v1.ServerNotice
import fresence.delivery.v1.SubscribeResponse
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.encodeUtf8
import java.io.File
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes

private val key = aesKey()

private fun wire(id: String, text: String = id, endsIn: Duration = 10.minutes) =
    ServerNotice(id = id.encodeUtf8(), text = text, sent_at = wireOf(TestEpoch), ends_at = wireOf(TestEpoch + endsIn))

private fun view(id: String, text: String = id, endsIn: Duration = 10.minutes, read: Boolean = false) =
    ServerNoticeView(NoticeId(id.encodeUtf8()), text, TestEpoch, TestEpoch + endsIn, read)

private class Device(private val test: TestScope, file: File) {
    private val env = test.testEnv()
    private var frames = Channel<SubscribeResponse>(Channel.UNLIMITED)
    val serverClock = ServerClock(env.clock)
    private val store = SyncStore(env, FileStateStore(file, AesGcmCipher("fresence/sync/v1".encodeToByteArray()) { key }, env.log))
    val notices = ServerNotices(env, store, serverClock)
    val shown: ServerNoticeView? get() = notices.live.value

    init {
        val stream = Stream(
            env = env,
            source = StreamSource { _, _ -> Channel<SubscribeResponse>(Channel.UNLIMITED).also { frames = it } },
            wanted = MutableStateFlow(true),
            flags = MutableStateFlow(PresenceFlags(present = true)),
            serverClock = serverClock,
            onFailure = {},
            apply = { it.server_notice?.let { notice -> notices.receive(notice) } },
            random = Random(7),
        )
        env.scope.launch { stream.run() }
        test.runCurrent()
    }

    fun receive(notice: ServerNotice) {
        frames.trySend(SubscribeResponse(server_notice = notice)).getOrThrow()
        test.runCurrent()
    }

    suspend fun markRead(id: String) {
        notices.markRead(NoticeId(id.encodeUtf8()))
        test.runCurrent()
    }

    suspend fun stop() = store.flush()
}

class ServerNoticesTest {
    private val file = File(tempDir(), "sync.pb")

    @Test
    fun aNoticeFrameIsShownUnread() = runTest {
        val device = Device(this, file)
        assertNull(device.shown)

        device.receive(wire("a", "Down on Friday"))

        assertEquals(view("a", "Down on Friday"), device.shown)
    }

    @Test
    fun aLaterNoticeReplacesTheShownOne() = runTest {
        val device = Device(this, file)
        device.receive(wire("a"))

        device.receive(wire("b", endsIn = 1.hours))

        assertEquals(view("b", endsIn = 1.hours), device.shown)
    }

    @Test
    fun anEmptyFrameClearsTheNoticeForGood() = runTest {
        val device = Device(this, file)
        device.receive(wire("a"))

        device.receive(ServerNotice())

        assertNull(device.shown)
        device.stop()
        assertNull(Device(this, file).shown)
    }

    @Test
    fun aNoticeLeavesAtItsEndWithNoFrame() = runTest {
        val device = Device(this, file)
        device.receive(wire("a"))

        advanceTimeBy(10.minutes - 1.milliseconds)
        runCurrent()
        assertEquals(view("a"), device.shown)

        advanceTimeBy(1.milliseconds)
        runCurrent()
        assertNull(device.shown)
    }

    @Test
    fun aNoticeThatEndedWhileTheAppWasClosedIsNotShownOnStart() = runTest {
        val device = Device(this, file)
        device.receive(wire("a"))
        device.stop()

        advanceTimeBy(10.minutes)

        assertNull(Device(this, file).shown)
    }

    @Test
    fun aNoticeEndsByTheServersTimeWhenTheDeviceClockIsBehind() = runTest {
        val device = Device(this, file)
        device.receive(wire("a"))

        device.serverClock.learn(TestEpoch + 10.minutes)
        runCurrent()

        assertNull(device.shown)
    }

    @Test
    fun theReadMarkSurvivesARestartAndTheSameNoticeSentAgain() = runTest {
        val device = Device(this, file)
        device.receive(wire("a"))

        device.markRead("a")
        assertEquals(view("a", read = true), device.shown)

        val restarted = Device(this, file)
        assertEquals(view("a", read = true), restarted.shown)

        restarted.receive(wire("a"))
        assertEquals(view("a", read = true), restarted.shown)
    }

    @Test
    fun aNewNoticeIsUnreadAfterTheLastOneWasRead() = runTest {
        val device = Device(this, file)
        device.receive(wire("a"))
        device.markRead("a")

        device.receive(wire("b"))

        assertEquals(view("b"), device.shown)
    }

    @Test
    fun markingAReplacedNoticeLeavesTheShownOneUnread() = runTest {
        val device = Device(this, file)
        device.receive(wire("a"))
        device.receive(wire("b"))

        device.markRead("a")

        assertEquals(view("b"), device.shown)
    }
}
