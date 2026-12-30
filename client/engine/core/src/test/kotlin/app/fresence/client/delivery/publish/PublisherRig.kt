package app.fresence.client.delivery.publish

import app.fresence.client.RecordingLogger
import app.fresence.client.TestClock
import app.fresence.client.TestEpoch
import app.fresence.client.aesKey
import app.fresence.client.collect.PHOTO_PREFIX
import app.fresence.client.crypto.MlsCrypto
import app.fresence.client.crypto.SecureRandomSource
import app.fresence.client.crypto.SigningDeviceKey
import app.fresence.client.crypto.SigningKey
import app.fresence.client.crypto.wireDuration
import app.fresence.client.crypto.wireOf
import app.fresence.client.delivery.ContentStore
import app.fresence.client.delivery.ContentWriter
import app.fresence.client.delivery.OwnLogs
import app.fresence.client.delivery.SECTION_KEY
import app.fresence.client.delivery.objectKey
import app.fresence.client.delivery.put
import app.fresence.client.identity.IdentityState
import app.fresence.client.identity.PrivacyFlow
import app.fresence.client.pushed.PushedValues
import app.fresence.client.rooms.GatedRoomService
import app.fresence.client.rooms.InvitePolicy
import app.fresence.client.rooms.PolicyMember
import app.fresence.client.rooms.Role
import app.fresence.client.rooms.RoomEntry
import app.fresence.client.rooms.RoomPolicy
import app.fresence.client.rooms.RoomsState
import app.fresence.client.rpc.DeviceSigner
import app.fresence.client.rpc.Session
import app.fresence.client.rpc.TokenCache
import app.fresence.client.runtime.Reconnect
import app.fresence.client.runtime.ServerClock
import app.fresence.client.runtime.pause
import app.fresence.client.store.Stores
import app.fresence.client.tempDir
import app.fresence.client.testEnv
import app.fresence.model.AccountContent
import app.fresence.model.AccountId
import app.fresence.model.DeviceId
import app.fresence.model.RoomId
import app.fresence.model.scene.TileSize
import com.google.rpc.ErrorInfo
import com.google.rpc.Status
import com.squareup.wire.AnyMessage
import com.squareup.wire.GrpcCall
import com.squareup.wire.GrpcException
import com.squareup.wire.GrpcStatus
import fresence.content.v1.Card
import fresence.content.v1.Content
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.HideSettings
import fresence.content.v1.Incognito
import fresence.content.v1.Layout
import fresence.content.v1.Media
import fresence.content.v1.Num
import fresence.content.v1.Photo
import fresence.content.v1.Place
import fresence.content.v1.Scene
import fresence.content.v1.SceneNode
import fresence.content.v1.SceneText
import fresence.content.v1.SceneTile
import fresence.content.v1.SectionContent
import fresence.content.v1.TileProgram
import fresence.content.v1.Widget
import fresence.identity.v1.ChallengeRequest
import fresence.identity.v1.ChallengeResponse
import fresence.identity.v1.SessionServiceClient
import fresence.identity.v1.SignInRequest
import fresence.identity.v1.SignInResponse
import fresence.local.v1.ContentWrite
import fresence.rooms.v1.RoomServiceClient
import fresence.rooms.v1.SendMessageRequest
import fresence.rooms.v1.SendMessageResponse
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import java.lang.reflect.Proxy
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds

private val key = aesKey()
private val groupId = ByteArray(32) { 7 }
private val me = AccountId("alice".encodeToByteArray().copyOf(32).toByteString())
private val device = DeviceId("device".encodeUtf8())
private val SEND_TIME = 50.milliseconds

private val withTile = AccountContent(
    main_card = Card(layout = Layout(detail = listOf(Widget(place = Place(cols = 2, rows = 1), scene = SceneTile(ref = ElementRef(element = "tile_gpu")))))),
    tiles = mapOf("gpu" to TileProgram(code = "tile({})")),
)
private val drawing = Scene(
    version = 1,
    width = 152f,
    height = 72f,
    nodes = listOf(SceneNode(id = "load", text = SceneText(text = "55%", size = Num(value_ = 20f)))),
)

private fun refused(reason: String, status: GrpcStatus): GrpcException {
    val info = AnyMessage.pack(ErrorInfo(reason = reason, domain = "fresence"))
    return GrpcException(status, reason, Status(code = status.code, details = listOf(info)).encode(), null)
}

internal class PublisherRig(scope: TestScope) {
    val room = RoomId(groupId.toByteString())
    val problems = RecordingLogger()
    val env = scope.testEnv(problems)
    val log = mutableListOf<String>()
    var refusal: String? = null
    var refusalStatus = GrpcStatus.RESOURCE_EXHAUSTED
    var refusedContent: (Content) -> Boolean = { true }
    private var lastSent: ContentWrite? = null
    private var seq = 0L

    var sendTime = SEND_TIME
    val sentSections = mutableListOf<List<String>>()
    var drawingsSent = 0

    fun sectionIsStuck(): Boolean = publisher.stuck.of(room)

    fun queuedSections(): List<List<String>> = stores.outbox.state.value.writes.mapNotNull { sectionIds(it) }

    private fun sectionIds(row: ContentWrite): List<String>? = Content.ADAPTER.decode(row.content).section?.elements?.map { it.id }

    private fun drawingOf(row: ContentWrite) = Content.ADAPTER.decode(row.content).let { it.scene ?: it.scene_patch }

    fun drawingsQueued(): Int = stores.outbox.state.value.writes.count { drawingOf(it) != null }

    private val stores = Stores.open(env, tempDir(), key = { key })
    private val content = ContentStore(stores.mls, env.log)
    private val crypto = MlsCrypto.open(
        me.bytes.toByteArray(),
        SigningDeviceKey(SigningKey.generate(SecureRandomSource())),
        emptyList(),
        stores.mls,
        env.dispatchers.io,
    )

    private val roomService = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(RoomServiceClient::class.java)) { _, method, _ ->
        check(method.name == "SendMessage") { method.name }
        object : GrpcCall<SendMessageRequest, SendMessageResponse> by GrpcCall<SendMessageRequest, SendMessageResponse>({ SendMessageResponse() }) {
            override suspend fun execute(request: SendMessageRequest): SendMessageResponse {
                log += "sent"
                lastSent = stores.outbox.state.value.writes.lastOrNull()
                lastSent?.let(::sectionIds)?.let { sentSections += it }
                if (lastSent?.let(::drawingOf) != null) drawingsSent++
                env.pace.pause(sendTime)
                refusal?.takeIf { refusedContent(Content.ADAPTER.decode(checkNotNull(lastSent).content)) }?.let {
                    lastSent = null
                    throw refused(it, refusalStatus)
                }
                return SendMessageResponse()
            }
        }
    } as RoomServiceClient
    private val gated by lazy { GatedRoomService(roomService, stores.mls) }

    var duringSignIn: () -> Unit = {}

    private val sessions = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SessionServiceClient::class.java)) { _, method, _ ->
        when (method.name) {
            "Challenge" -> GrpcCall<ChallengeRequest, ChallengeResponse> { ChallengeResponse().also { duringSignIn() } }
            "SignIn" -> GrpcCall<SignInRequest, SignInResponse> { SignInResponse(token = "next", expires_at = wireOf(TestEpoch + 1.days)) }
            else -> error(method.name)
        }
    } as SessionServiceClient

    private val session = Session(
        env,
        sessions,
        stores.keys,
        "http://127.0.0.1:1",
        object : DeviceSigner {
            override val deviceId: ByteString = device.bytes

            override fun sign(message: ByteString): ByteString = message
        },
        TokenCache(env.clock as TestClock).apply { set("token", TestEpoch + 1.days) },
    )

    private val echo: suspend (Collection<ByteString>) -> Unit = {
        if (unreadRemoval && "sent" in log) crypto.deleteGroup(groupId)
        lastSent?.let { row ->
            val written = Content.ADAPTER.decode(row.content)
            val name = checkNotNull(objectKey(written))
            content.put(row.group, me, device, name, ++seq, env.clock.now(), written)
            stores.mls.writeRows(listOf(content.stageEcho(row.group, name, row.content)))
        }
    }

    var unreadPosts = emptySet<String>()
    var unreadableLog = false
    var catchUps = 0
    var duringRead: suspend () -> Unit = {}
    private val logs = OwnLogs { groups, posts ->
        if (posts.isNotEmpty()) {
            log += "read"
            duringRead()
        }
        if (posts.isEmpty()) catchUps++
        if (!unreadableLog) echo(groups)
        unreadPosts intersect posts
    }

    private val identity = MutableStateFlow<IdentityState>(IdentityState.Ready(me, device, emptyMap(), withTile))
    private val rooms = MutableStateFlow(
        RoomsState(
            mapOf(
                room to RoomEntry(
                    RoomPolicy("room", listOf(PolicyMember(me.bytes, Role.ADMIN, 0)), InvitePolicy.entries.first(), emptyList()),
                    broken = null,
                    joining = false,
                ),
            ),
        ),
    )
    private val serverClock = ServerClock(env.clock)

    val synced = MutableStateFlow(true)
    val writerReconnect = Reconnect()
    val writer =
        ContentWriter(env, gated, session, { crypto }, stores.outbox, logs, writerReconnect, content, { ByteString.of(1) }, { ByteString.of(2) }, serverClock)

    val publisher = Publisher(
        env,
        content,
        writer,
        logs,
        identity,
        rooms,
        stores,
        serverClock,
        PublishSignals(
            MutableStateFlow(true),
            synced,
            PrivacyFlow(env, identity),
            MutableStateFlow(true),
            MutableStateFlow<Card?>(null),
            MutableStateFlow(false),
            Reconnect(),
            MutableStateFlow(emptySet()),
        ),
        collector = null,
        PushedValues(env, stores.pushed, serverClock) { null },
        seams = { seam -> if (seam == PublishSeam.Planned) atPlanned() },
    )

    private var atPlanned: suspend () -> Unit = {}
    private var unreadRemoval = false

    fun takeOutOnceItIsPlanned() {
        atPlanned = { crypto.deleteGroup(groupId) }
    }

    fun shrinkOnceItIsPlanned() {
        atPlanned = { shrink() }
    }

    fun takeOutOnTheServer() {
        refusal = "device_removed"
        refusalStatus = GrpcStatus.PERMISSION_DENIED
        unreadRemoval = true
    }

    private val post = Element(id = "${PHOTO_PREFIX}one", photo = Photo(), observed_at = wireOf(serverClock.now()), valid_for = wireDuration(1.hours))

    suspend fun postPhoto() = publisher.submitMedia(post, setOf(room), null, null)

    private fun pinged() = wireOf(serverClock.now()).let { post.copy(observed_at = it, photo = Photo(notify_at = it)) }

    suspend fun pingPhoto() = publisher.submitMedia(pinged(), setOf(room), null, null)

    suspend fun showThePingInTheLog() {
        lastSent = null
        val section = Content(section = SectionContent(elements = listOf(pinged())))
        content.put(room.bytes, me, device, SECTION_KEY, ++seq, env.clock.now(), section)
    }

    fun photosSent(): List<Element> = checkNotNull(lastSent).let { Content.ADAPTER.decode(it.content) }.section?.elements.orEmpty().filter { it.id == post.id }

    fun photoRefusals(): List<String> = stores.outbox.state.value.media.flatMap { it.refusals }.map { checkNotNull(it.refusal).reason }

    fun movePhotoOutOfTheRoomOnceItIsPlanned() {
        atPlanned = {
            atPlanned = {}
            val elsewhere = RoomId(ByteString.of(9))
            publisher.moveMedia(post, setOf(elsewhere), { it.copy(rooms = listOf(elsewhere.bytes)) }, post, emptySet(), emptySet())
        }
    }

    suspend fun start() {
        crypto.createGroup(groupId)
        publisher.start()
        observe()
    }

    fun observe(name: String = "one") {
        val photo = Element(id = "refreshed:$name", photo = Photo(), observed_at = wireOf(serverClock.now()), valid_for = wireDuration(1.hours))
        publisher.put(photo, setOf(room))
    }

    fun hideAnApp() {
        identity.value = IdentityState.Ready(me, device, emptyMap(), withTile.copy(hide = HideSettings(apps = listOf("com.example"))))
    }

    fun goIncognito(on: Boolean = true) {
        identity.value = IdentityState.Ready(me, device, emptyMap(), withTile.copy(incognito = Incognito().takeIf { on }))
    }

    fun draw(life: Duration? = null) = publisher.submitScenes("gpu", mapOf(TileSize(2, 1) to drawing), Duration.ZERO, null, 0, null, life)

    fun grow() {
        val huge = Media(title = "x".repeat(64 * 1024))
        publisher.put(Element(id = "refreshed:huge", media = huge, observed_at = wireOf(serverClock.now()), valid_for = wireDuration(1.hours)), setOf(room))
    }

    fun shrink() = publisher.retarget(mapOf("refreshed:one" to setOf(room)))

    fun askAgain() {
        log += "asked"
        publisher.resend(room)
    }

    fun queueARepeat() {
        refusal = "unavailable"
        refusalStatus = GrpcStatus.UNAVAILABLE
        askAgain()
    }

    // What a restart leaves of a repeat: the row stays in the outbox, the request behind it was only in memory.
    suspend fun leaveARepeatFromTheLastRun() {
        val logged = publisher.ownSections().getValue(room)
        stores.outbox.edit { it.copy(writes = it.writes + ContentWrite(room.bytes, Content(section = logged).encodeByteString())) }
    }
}
