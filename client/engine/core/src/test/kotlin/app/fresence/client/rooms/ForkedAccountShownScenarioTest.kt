package app.fresence.client.rooms

import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.TestPace
import app.fresence.client.awaitModel
import app.fresence.client.scenario
import app.fresence.client.showDeviceCode
import app.fresence.model.AccountId
import app.fresence.model.RoomId
import app.fresence.model.RoomView
import com.squareup.wire.GrpcCall
import fresence.identity.v1.AccountServiceClient
import fresence.identity.v1.AppendLinkRequest
import fresence.identity.v1.AppendLinkResponse
import fresence.identity.v1.GetChainRequest
import fresence.identity.v1.GetChainResponse
import fresence.identity.v1.SignedLink
import org.junit.ClassRule
import java.io.IOException
import kotlin.test.Test
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds

// Captures a signed link instead of appending it: a second branch of the chain, signed by the account's own key.
private class OtherBranch {
    @Volatile
    var capturing = false

    @Volatile
    var link: SignedLink? = null

    fun wrap(real: AccountServiceClient): AccountServiceClient = object : AccountServiceClient by real {
        override fun AppendLink(): GrpcCall<AppendLinkRequest, AppendLinkResponse> {
            val call = real.AppendLink()
            return object : GrpcCall<AppendLinkRequest, AppendLinkResponse> by call {
                override suspend fun execute(request: AppendLinkRequest): AppendLinkResponse {
                    if (!capturing) return call.execute(request)
                    link = request.signed_link
                    throw IOException("captured")
                }
            }
        }
    }
}

private class ForkingServer {
    @Volatile
    var branch: Pair<AccountId, SignedLink>? = null

    fun wrap(real: AccountServiceClient): AccountServiceClient = object : AccountServiceClient by real {
        override fun GetChain(): GrpcCall<GetChainRequest, GetChainResponse> {
            val call = real.GetChain()
            return object : GrpcCall<GetChainRequest, GetChainResponse> by call {
                override suspend fun execute(request: GetChainRequest): GetChainResponse {
                    val answer = call.execute(request)
                    val (account, link) = branch ?: return answer
                    if (request.account_id != account.bytes) return answer
                    return answer.copy(links = answer.links.take(1) + link)
                }
            }
        }
    }
}

private suspend fun TestDevice.account(): AccountId = checkNotNull(awaitModel { it.me != null }.me).account

private suspend fun TestDevice.awaitRoom(what: String, room: RoomId, predicate: (RoomView) -> Boolean) =
    awaitModel(what, 30.seconds) { m -> m.rooms.any { it.id == room && predicate(it) } }

class ForkedAccountShownScenarioTest {
    @Test
    fun aMemberWhoseChainTheServerForkedIsShownForkedAlsoAfterARestart() = scenario {
        try {
            val other = OtherBranch()
            val server = ForkingServer()
            val ann = harness.device("Ann", wrapAccountService = server::wrap).also { it.createAccount("Ann") }
            val bob = harness.device("Bob", wrapAccountService = other::wrap).also { it.createAccount("Bob") }
            val room = ann.createRoom("Dinner")
            bob.join(ann.invite(room, 1, 1.days))
            bob.awaitRoom("Bob is in", room) { !it.joining }
            ann.rooms.refresh()
            val him = bob.account()

            other.capturing = true
            runCatching { bob.addDevice(harness.device("lost").showDeviceCode()) }
            other.capturing = false
            harness.device("laptop").joinAccountOf(bob)
            ann.identity.chain(him)
            server.branch = him to checkNotNull(other.link)
            ann.identity.chain(him)
            server.branch = null

            ann.awaitRoom("Ann sees Bob forked", room) { view -> view.members.any { it.account == him && it.forked } }
            ann.stop()
            harness.device("Ann", home = ann.home).awaitRoom("still forked after a restart", room) { view ->
                view.members.any { it.account == him && it.forked }
            }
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
