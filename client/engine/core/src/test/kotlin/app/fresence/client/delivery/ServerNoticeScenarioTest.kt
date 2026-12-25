package app.fresence.client.delivery

import app.fresence.client.NextHarness
import app.fresence.client.TestEpoch
import app.fresence.client.TestPace
import app.fresence.client.awaitModel
import app.fresence.client.crypto.wireOf
import app.fresence.client.scenario
import app.fresence.client.store.Stores
import app.fresence.model.NoticeId
import app.fresence.model.ServerNoticeView
import app.fresence.model.SessionState
import com.squareup.wire.GrpcStreamingCall
import fresence.delivery.v1.DeliveryServiceClient
import fresence.delivery.v1.ServerNotice
import fresence.delivery.v1.SubscribeRequest
import fresence.delivery.v1.SubscribeResponse
import fresence.local.v1.RemovalReason
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.launch
import okio.ByteString.Companion.encodeUtf8
import org.junit.ClassRule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

private class ReplacedNoticeFrames(@Volatile var notice: ServerNotice?) {
    fun wrap(real: DeliveryServiceClient): DeliveryServiceClient = object : DeliveryServiceClient by real {
        override fun Subscribe(): GrpcStreamingCall<SubscribeRequest, SubscribeResponse> {
            val call = real.Subscribe()
            return object : GrpcStreamingCall<SubscribeRequest, SubscribeResponse> by call {
                override fun executeIn(scope: CoroutineScope): Pair<SendChannel<SubscribeRequest>, ReceiveChannel<SubscribeResponse>> {
                    val (requests, responses) = call.executeIn(scope)
                    val passed = Channel<SubscribeResponse>(Channel.UNLIMITED)
                    scope.launch {
                        for (message in responses) {
                            if (message.server_notice == null) {
                                passed.send(message)
                            } else {
                                notice?.let { passed.send(SubscribeResponse(server_notice = it)) }
                            }
                        }
                        passed.close()
                    }
                    return requests to passed
                }
            }
        }
    }
}

class ServerNoticeScenarioTest {
    @Test
    fun theOwnersNoticeStaysReadAcrossARestartAndLeavesWithTheAccount() = scenario {
        val id = "maintenance".encodeUtf8()
        val farFuture = Instant.fromEpochSeconds(4_000_000_000)
        val wire = ServerNotice(id = id, text = "Down on Friday", sent_at = wireOf(TestEpoch), ends_at = wireOf(farFuture))
        val unread = ServerNoticeView(NoticeId(id), wire.text, TestEpoch, farFuture, read = false)
        val frames = ReplacedNoticeFrames(wire)
        try {
            val ann = harness.device("Ann", wrapStream = frames::wrap).also { it.createAccount("Ann") }
            assertEquals(unread, ann.awaitModel("the notice") { it.serverNotice != null }.serverNotice)

            ann.markNoticeRead(NoticeId(id))
            ann.awaitModel("the notice read") { it.serverNotice == unread.copy(read = true) }

            ann.stop()
            frames.notice = null
            val restarted = harness.device("Ann", home = ann.home, wrapStream = frames::wrap)
            restarted.awaitModel("the kept notice", 1.minutes) { it.session == SessionState.Online && it.serverNotice == unread.copy(read = true) }

            restarted.deleteAccount()
            restarted.awaitModel("signed out") { it.session is SessionState.Gone }
            restarted.editConfig { it.copy(removed = RemovalReason.REMOVAL_REASON_UNSPECIFIED) }

            restarted.stop()
            Stores.eraseAccount(ann.home.dir, ann.home.mediaDir)
            val next = harness.device("Ann", home = ann.home, wrapStream = frames::wrap).also { it.createAccount("Ann") }
            assertNull(next.awaitModel("the next account online") { it.session == SessionState.Online }.serverNotice)
        } finally {
            harness.stopDevices()
        }
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(pace = TestPace(), quick = true)
    }
}
