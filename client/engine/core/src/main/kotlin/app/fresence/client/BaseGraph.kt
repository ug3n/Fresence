package app.fresence.client

import app.fresence.client.crypto.SecureRandomSource
import app.fresence.client.delivery.ContentStore
import app.fresence.client.delivery.StreamPolicy
import app.fresence.client.delivery.initialOffset
import app.fresence.client.integrations.standardKeyProviders
import app.fresence.client.rpc.KeyStoreSigner
import app.fresence.client.rpc.NetworkPool
import app.fresence.client.rpc.Session
import app.fresence.client.rpc.TokenCache
import app.fresence.client.rpc.buildGrpc
import app.fresence.client.rpc.buildHttp
import app.fresence.client.rpc.buildStreamGrpc
import app.fresence.client.rpc.mediaHttp
import app.fresence.client.rpc.publicHttp
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.Reconnect
import app.fresence.client.runtime.ServerClock
import app.fresence.client.server.origin
import app.fresence.client.store.Stores
import fresence.catalog.v1.PackServiceClient
import fresence.delivery.v1.DeliveryServiceClient
import fresence.identity.v1.AccountServiceClient
import fresence.identity.v1.SessionServiceClient
import fresence.media.v1.MediaServiceClient
import fresence.rooms.v1.RoomServiceClient
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

internal class BaseGraph(val env: CoreEnv, val stores: Stores, val platform: CorePlatform, val test: CoreGraph) {
    val origin = stores.origin(platform.origin)
    val userAgent = "${platform.name}/${platform.version}"
    private val tokens = TokenCache(env.clock)
    val http = buildHttp(origin, userAgent, tokens, test.readTimeout)
    val pool = NetworkPool(http)
    private val answeredCalls = MutableStateFlow(0)
    val answers: StateFlow<Int> = answeredCalls
    val grpc = buildGrpc(http, origin, pool) { answeredCalls.update { it + 1 } }
    private val streamGrpc = buildStreamGrpc(http, origin, pool)
    val mediaHttp = mediaHttp(http)
    val streamPolicy = if (platform.name == "android") StreamPolicy.WhilePresent else StreamPolicy.Always
    val session = Session(env, test.wrapSessionService(grpc.create(SessionServiceClient::class)), stores.keys, origin, KeyStoreSigner(stores.keys), tokens)
    val random = SecureRandomSource()
    val reconnect = Reconnect(env.pace)
    val contentStore = ContentStore(stores.mls, env.log)
    val serverClock = ServerClock(env.clock, initialOffset(stores.sync.state.value.server_time_offset))

    val roomService = test.wrapRoomService(grpc.create(RoomServiceClient::class))
    val accountService = test.wrapAccountService(grpc.create(AccountServiceClient::class))
    val feedService = test.wrapFeedService(grpc.create(DeliveryServiceClient::class))
    val deliveryService = grpc.create(DeliveryServiceClient::class)
    val streamService = test.wrapStream(streamGrpc.create(DeliveryServiceClient::class))
    val mediaService = test.wrapMediaService(grpc.create(MediaServiceClient::class))
    val wrappedMediaHttp = test.wrapMediaHttp(mediaHttp)
    val packService = grpc.create(PackServiceClient::class)

    val publicHttp = publicHttp(http)
    val providers = test.keyProviders ?: standardKeyProviders(publicHttp)
}
